package com.cosmotune.music.ui

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.cosmotune.music.auth.EncryptedPrefs
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.spotify.LocalPlaylist
import com.cosmotune.music.data.spotify.LocalPlaylistStore
import com.cosmotune.remote.TvLibrarySync
import com.cosmotune.remote.TvLibrarySync.Shelf
import com.cosmotune.remote.TvLibrarySync.Video
import com.cosmotune.video.library.VideoLibrary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal class LgDevice(
    val device: TvLibrarySync.Device, val source: String, val name: String, private val owner: String,
) {
    fun matches(current: String?) = current != null && owner == current
}

/** A single local, account-scoped link. Never put the pairing material in cloud settings. */
internal object LgAutoSync {
    private const val STORE = "cosmotune_lg_link"
    val paired = MutableStateFlow<LgDevice?>(null)
    val status = MutableStateFlow("")
    val resume = MutableStateFlow<Video?>(null)
    val refresh = MutableStateFlow(0)
    private var initialized = false

    @Synchronized fun read(context: Context): LgDevice? {
        if (context.getSharedPreferences(STORE, Context.MODE_PRIVATE).all.isEmpty()) return null
        val prefs = EncryptedPrefs.secureOnly(context, STORE)
        val device = TvLibrarySync.restore(prefs.getString("device", null) ?: return null) ?: return null
        return LgDevice(device, prefs.getString("source", null) ?: return null,
            prefs.getString("name", null) ?: return null, prefs.getString("owner", null) ?: return null)
    }

    @Synchronized fun load(context: Context) {
        if (initialized) return
        paired.value = runCatching { read(context) }.getOrNull()
        initialized = true
    }

    @Synchronized fun save(context: Context, device: TvLibrarySync.Device, source: String, name: String, owner: String) {
        check(EncryptedPrefs.secureOnly(context, STORE).edit().putString("device", device.pack())
            .putString("source", source).putString("name", name).putString("owner", owner).commit())
        initialized = true
        resume.value = null
        paired.value = LgDevice(device, source, name, owner)
    }

    @Synchronized fun forget(context: Context) {
        check(EncryptedPrefs.secureOnly(context, STORE).edit().clear().commit())
        initialized = true
        paired.value = null
        resume.value = null
        status.value = ""
    }
}

internal fun lgVideos(context: Context): VideoLibrary? =
    if (com.cosmotune.design.AppModes.available(com.cosmotune.design.AppMode.VIDEO))
        com.cosmotune.video.graph.androidVideoGraph(context.applicationContext).library else null

// Use stable IDs, even for duplicate or renamed playlists. Null means unavailable,
// and is different from an available shelf that the user has now emptied.
internal fun lgShelf(
    source: String, playing: Song?, time: () -> Pair<Long, Long>, library: VideoLibrary?,
    likes: List<Song>?, playlists: List<LocalPlaylist>,
): Shelf? {
    fun songs(name: String, values: List<Song>) = Shelf(name.take(70),
        values.asSequence().mapNotNull { it.publicVideo() }.distinctBy { it.id }.take(120).toList())
    return when (source) {
        "receive" -> Shelf("", emptyList())
        "playing" -> {
            val video = playing?.publicVideo() ?: return null
            val (position, duration) = time()
            val item = if (duration in 1..604800000L && position in 1 until duration)
                video.copy(position = (position / 1000).toInt(), total = (duration / 1000).toInt()) else video
            Shelf("Now playing", listOf(item))
        }
        "history" -> {
            if (library == null || library.historyPaused.value) return null
            val item = library.history.value.asSequence()
                .filter { !it.isWatched && it.positionMs in 10000 until it.durationMs && it.durationMs <= 604800000L }
                .mapNotNull { e -> e.item.forTv()?.copy(position = (e.positionMs / 1000).toInt(), total = (e.durationMs / 1000).toInt()) }
                .firstOrNull()
            Shelf("Continue watching", listOfNotNull(item))
        }
        "later" -> library?.let { Shelf("Watch later", it.watchLater.value.asSequence().mapNotNull { v -> v.forTv() }.take(120).toList()) }
        "likes" -> likes?.let { songs("Liked music", it) }
        else -> playlists.firstOrNull { "playlist/" + it.id == source }?.let { songs(it.title, it.songs) }
    }
}

@Composable
internal fun LgSyncWhileOpen(
    owner: String?, playing: Song?, time: () -> Pair<Long, Long>, likes: List<Song>?, playlists: List<LocalPlaylist>,
) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val paired by LgAutoSync.paired.collectAsState()
    val refresh by LgAutoSync.refresh.collectAsState()
    LaunchedEffect(context) { withContext(Dispatchers.IO) { LgAutoSync.load(context) } }
    val link = paired ?: return
    val snapshot by rememberUpdatedState<(VideoLibrary?) -> Shelf?> { library ->
        lgShelf(link.source, playing, time, library, likes, playlists)
    }
    LaunchedEffect(lifecycle, owner, link, refresh) {
        if (!link.matches(owner)) {
            LgAutoSync.resume.value = null
            LgAutoSync.status.value = "Paused · Switch back to the paired account"
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val library = if (link.source in setOf("history", "later")) lgVideos(context) else null
            // The TV polls the one-time ticket before reopening the port for paired requests.
            if (refresh == 0) delay(1200)
            var interval = 30_000L
            while (isActive && LgAutoSync.paired.value === link) {
                try {
                    val shelf = snapshot(library)
                    val reply = TvLibrarySync.sync(link.device, shelf ?: Shelf("", emptyList()))
                    currentCoroutineContext().ensureActive()
                    if (LgAutoSync.paired.value !== link) break
                    LocalPlaylistStore.mergeTvSaves(reply.videos.filter { it.saved }.map { it.song() })
                    LgAutoSync.resume.value = reply.videos.firstOrNull { it.position > 0 && it.position < it.total - 5 }
                    LgAutoSync.status.value = if (shelf != null) "Auto sync on · " + shelf.name.ifBlank { link.name }
                        else "Receiving only · Selected shelf unavailable"
                    interval = 30_000L
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) {
                    LgAutoSync.status.value = "Waiting for LG TV on this Wi-Fi"
                    interval = (interval * 2).coerceAtMost(120_000L)
                }
                delay(interval)
            }
        }
    }
}
