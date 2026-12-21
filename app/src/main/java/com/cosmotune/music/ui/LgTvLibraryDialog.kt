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

private fun Song.publicVideo(): Video? {
    val id = publicHandoffId(videoId) ?: return null
    if (title.isBlank()) return null
    return Video(id, title.trim().take(150), artist.take(100))
}

private fun Video.song() = Song(id, title, subtitle, "https://i.ytimg.com/vi/$id/hqdefault.jpg", isVideo = true)

private fun com.cosmotune.video.model.VideoItem.forTv(): Video? {
    if (isPaid || isPlaylistCard || isUpcoming || isLive || title.isBlank() || publicHandoffId(id) == null) return null
    return Video(id, title.trim().take(150), channelName.orEmpty().take(100))
}

@Composable
fun LgTvLibraryDialog(
    pair: TvLibrarySync.Pairing, playing: Song?, time: () -> Pair<Long, Long>,
    likes: List<Song>, playlists: List<LocalPlaylist>, hazeState: HazeState?,
    onResume: (Song, Long) -> Unit, onDone: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val library = remember(context) {
        if (com.cosmotune.design.AppModes.available(com.cosmotune.design.AppMode.VIDEO))
            com.cosmotune.video.graph.androidVideoGraph(context.applicationContext).library else null
    }
    val paused = library?.historyPaused?.collectAsState()?.value ?: true
    val options = remember(pair, paused) {
        buildList {
            add(Shelf("Receive only", emptyList()))
            playing?.publicVideo()?.let { add(Shelf("Now playing", listOf(it))) }
            if (library != null) {
                if (!paused) {
                    val resume = library.history.value.asSequence().filter { !it.isWatched && it.positionMs in 10000 until it.durationMs && it.durationMs <= 604800000L }
                        .mapNotNull { entry -> entry.item.forTv()?.copy(position = (entry.positionMs / 1000).toInt(), total = (entry.durationMs / 1000).toInt()) }
                        .firstOrNull()
                    if (resume != null) add(Shelf("Continue watching", listOf(resume)))
                }
                val later = library.watchLater.value.asSequence().mapNotNull { it.forTv() }.take(120).toList()
                if (later.isNotEmpty()) add(Shelf("Watch later", later))
            }
            fun include(name: String, songs: List<Song>) {
                val videos = songs.asSequence().mapNotNull { it.publicVideo() }.distinctBy { it.id }.take(120).toList()
                if (videos.isNotEmpty()) add(Shelf(name.take(70), videos))
            }
            include("Liked music", likes)
            playlists.forEach { include(it.title, it.songs) }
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
                    if (saved > 0) "$saved saved videos in your LG TV playlist." else "No saved videos on the TV.",
                    resume?.let { "Continue ${it.title} on this phone?" },
                ).joinToString(" ")
                else -> "Match this code to your own TV. Saved YouTube videos join your LG TV playlist and follow your sync settings. Choose what to share back, up to 120 tracks. The TV keeps one shared shelf."
            },
            confirmLabel = when { failed -> null; result == null -> "Sync once"; resume != null -> "Resume"; else -> null },
            onConfirm = {
                if (resume != null) {
                    onResume(resume.song(), resume.position * 1000L)
                    onDone()
                } else if (!busy && result == null) {
                    busy = true
                    val selected = options[choice]
                    val (position, duration) = time()
                    val outgoing = selected.copy(videos = selected.videos.mapIndexed { i, video ->
                        if (i == 0 && video.position == 0 && selected.name == "Now playing" && playing?.videoId == video.id &&
                            duration in 1L..604800000L && duration > position && position > 0L)
                            video.copy(position = (position / 1000).toInt(), total = (duration / 1000).toInt())
                        else video
                    })
                    scope.launch {
                        try {
                            val response = TvLibrarySync.exchange(pair, outgoing)
                            LocalPlaylistStore.mergeTvSaves(response.videos.filter { it.saved }.map { it.song() })
                            result = response
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                        finally { busy = false }
                    }
                }
            },
            dismissLabel = if (result == null && !failed) "Cancel" else "Done", onDismiss = onDone,
            confirmEnabled = !busy, dismissEnabled = !busy, busy = busy,
            extra = {
                if (result == null && !failed) Column(Modifier.selectableGroup()) {
                    options.forEachIndexed { index, shelf ->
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
