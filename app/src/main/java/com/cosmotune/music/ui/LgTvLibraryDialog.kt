package com.cosmotune.music.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.cosmotune.music.data.lyrics.publicHandoffId
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.spotify.LocalPlaylist
import com.cosmotune.music.data.spotify.LocalPlaylistStore
import com.cosmotune.remote.TvLibrarySync
import com.cosmotune.remote.TvLibrarySync.Shelf
import com.cosmotune.remote.TvLibrarySync.Video
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.sheets.CosmoDialogBody
import com.cosmotune.ui.sheets.CosmoDialogCard
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

fun scanLgTv(context: Context, accept: (TvLibrarySync.Pairing) -> Unit) {
    fun failed() = Toast.makeText(context, "Open Pair Android phone in Cosmotune on your LG TV and scan its new code.", Toast.LENGTH_LONG).show()
    runCatching {
        val options = com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE).build()
        com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(context, options).startScan()
            .addOnSuccessListener { result -> TvLibrarySync.parse(result.rawValue.orEmpty())?.let(accept) ?: failed() }
            .addOnFailureListener { failed() }
    }.onFailure { failed() }
}

internal fun Song.publicVideo(): Video? {
    val id = publicHandoffId(videoId) ?: return null
    if (title.isBlank()) return null
    return Video(id, title.trim().take(150), artist.take(100))
}

internal fun Video.song() = Song(id, title, subtitle, "https://i.ytimg.com/vi/$id/hqdefault.jpg", isVideo = true)

internal fun com.cosmotune.video.model.VideoItem.forTv(): Video? {
    if (isPaid || isPlaylistCard || isUpcoming || isLive || title.isBlank() || publicHandoffId(id) == null) return null
    return Video(id, title.trim().take(150), channelName.orEmpty().take(100))
}

@Composable
fun LgTvLibraryDialog(
    pair: TvLibrarySync.Pairing, owner: String?, playing: Song?, time: () -> Pair<Long, Long>,
    likes: List<Song>, playlists: List<LocalPlaylist>, hazeState: HazeState?,
    onResume: (Song, Long) -> Unit, onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val library = remember(context) { lgVideos(context) }
    val paused = library?.historyPaused?.collectAsState()?.value ?: true
    val options: List<Pair<String, Shelf>> = remember(pair, paused, owner) {
        buildList {
            add("receive" to Shelf("Receive only", emptyList()))
            fun option(source: String) {
                val shelf = lgShelf(source, playing, time, library, likes, playlists)
                if (shelf != null && shelf.videos.isNotEmpty()) add(source to shelf)
            }
            option("playing")
            option("history")
            option("later")
            option("likes")
            playlists.forEach { option("playlist/" + it.id) }
        }
    }
    var choice by remember(options) { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Shelf?>(null) }
    val resume = result?.videos?.firstOrNull { it.position > 0 && it.position < it.total - 5 }
    val saved = result?.videos?.count { it.saved } ?: 0
    CosmoDialogCard(onDismiss = { if (!busy) onDone() }, maxWidth = 480.dp, hazeState = hazeState) {
        CosmoDialogBody(
            overline = "LG webOS · ${pair.host}",
            title = if (result != null) "Library synced" else if (failed) "Pairing ended" else "Confirm ${pair.check}",
            message = when {
                failed -> "Check both devices are on the same Wi-Fi, then scan a new TV code."
                result != null -> listOfNotNull(
                    if (pair.automatic) "Auto sync is on while both apps are open." else null,
                    if (saved > 0) "$saved saved videos in your LG TV playlist." else "No saved videos on the TV.",
                    resume?.let { "Continue ${it.title} on this phone?" },
                ).joinToString(" ")
                pair.automatic && owner == null -> "Wait for your account to finish loading, then confirm the code."
                pair.automatic -> "Match the code on your TV. While both apps are open on this Wi-Fi, share the selected shelf and receive TV saves and progress. Choose Receive only to keep your library private. Disconnect in Account & sync."
                else -> "Match this code to your own TV. Saved YouTube videos join your LG TV playlist and follow your sync settings. Choose what to share back, up to 120 tracks. The TV keeps one shared shelf."
            },
            confirmLabel = when { failed -> null; result == null -> if (pair.automatic) "Pair & sync" else "Sync once"; resume != null -> "Resume"; else -> null },
            onConfirm = {
                if (resume != null) {
                    onResume(resume.song(), resume.position * 1000L)
                    onDone()
                } else if (!busy && result == null) {
                    busy = true
                    val (source, selected) = options[choice]
                    val outgoing = lgShelf(source, playing, time, library, likes, playlists)
                    scope.launch {
                        try {
                            val shelf = checkNotNull(outgoing)
                            val response = if (pair.automatic) {
                                val (received, device) = TvLibrarySync.connect(pair, shelf)
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    LgAutoSync.save(context, device, source, selected.name, checkNotNull(owner))
                                }
                                LgAutoSync.resume.value = received.videos.firstOrNull { it.position > 0 && it.position < it.total - 5 }
                                received
                            } else TvLibrarySync.exchange(pair, shelf)
                            LocalPlaylistStore.mergeTvSaves(response.videos.filter { it.saved }.map { it.song() })
                            result = response
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                        finally { busy = false }
                    }
                }
            },
            dismissLabel = if (result == null && !failed) "Cancel" else "Done", onDismiss = onDone,
            confirmEnabled = !busy && (!pair.automatic || owner != null), dismissEnabled = !busy, busy = busy,
            extra = {
                if (result == null && !failed) Column(Modifier.selectableGroup()) {
                    options.forEachIndexed { index, (_, shelf) ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                            selected = index == choice, enabled = !busy, role = Role.RadioButton, onClick = { choice = index },
                        ), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = index == choice, onClick = null)
                            Text("  " + shelf.name + if (index > 0) " · ${shelf.videos.size}" else "", style = orbitFonts().body, color = orbitLook().ink)
                        }
                    }
                }
            },
        )
    }
}

@Composable
internal fun LgConnectionDialog(
    owner: String?, hazeState: HazeState?, onResume: (Song, Long) -> Unit, onDone: () -> Unit,
) {
    val link by LgAutoSync.paired.collectAsState()
    val status by LgAutoSync.status.collectAsState()
    val recent by LgAutoSync.resume.collectAsState()
    val resume = recent?.takeIf { link?.matches(owner) == true }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    CosmoDialogCard(onDismiss = { if (!busy) onDone() }, maxWidth = 480.dp, hazeState = hazeState) {
        CosmoDialogBody(
            overline = "LG webOS",
            title = if (confirm) "Disconnect LG TV?" else "Automatic sync",
            message = if (confirm) "This phone will stop sharing. To remove the shelf on the TV, choose Disconnect phone there."
                else status + ". Keep both apps open on the same Wi-Fi. If the TV address has changed, disconnect and pair again.",
            confirmLabel = if (confirm) "Disconnect" else "Sync now",
            confirmEnabled = !busy && (confirm || link?.matches(owner) == true),
            onConfirm = {
                if (confirm) {
                    busy = true
                    scope.launch {
                        try {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { LgAutoSync.forget(context) }
                            onDone()
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { Toast.makeText(context, "Could not remove this pairing.", Toast.LENGTH_SHORT).show() }
                        finally { busy = false }
                    }
                } else {
                    LgAutoSync.status.value = "Connecting to LG TV"
                    LgAutoSync.refresh.value++
                }
            },
            dismissLabel = if (confirm) "Cancel" else "Done", dismissEnabled = !busy,
            onDismiss = { if (confirm) confirm = false else onDone() }, busy = busy,
            extra = {
                if (!confirm) {
                    if (resume != null) androidx.compose.material3.TextButton(onClick = {
                        onResume(resume.song(), resume.position * 1000L)
                        onDone()
                    }) { Text("Resume " + resume.title, color = orbitLook().ink) }
                    androidx.compose.material3.TextButton(onClick = { confirm = true }) {
                        Text("Disconnect LG TV", color = orbitLook().ink)
                    }
                }
            },
        )
    }
}
