package com.cosmotune.music.data.ytsync

import com.cosmotune.music.data.DebugLog
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.spotify.LocalPlaylist
import com.cosmotune.music.data.spotify.LocalPlaylistStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the device playlists that are switched on in step with their YouTube Music playlists, both ways, by video id (see
 * [PlaylistMirror]). Runs when the app starts signed in, after signing in, a few seconds after an edit to a tied playlist, when
 * the switch is turned on, and every ten minutes (which is also the retry after a failure, told to the person once through
 * [YtMirrorStatus]). Songs that are files on this device have no YouTube Music id and stay out of the exchange.
 */
object YtPlaylistMirrorRunner {
    private const val TAG = "YtMirror"
    private val one = Mutex()

    fun isYouTubeIdPublic(id: String) = YtMirrorSync.isYouTubeId(id)

    /** What the sync watches in a tied playlist: change this and it runs again. */
    private fun signature(list: List<LocalPlaylist>): List<List<Any?>> =
        list.filter { it.link?.enabled == true }.map { listOf(it.id, it.title, it.songs.map(Song::videoId), it.link?.playlistId) }

    @OptIn(FlowPreview::class)
    fun start(scope: CoroutineScope, signedIn: StateFlow<Boolean>) {
        val ticks = flow { while (true) { emit(Unit); delay(YtMirrorSync.RETRY_MS) } }
        scope.launch {
            combine(signedIn, LocalPlaylistStore.playlists.map(::signature).distinctUntilChanged(), ticks) { on, _, _ -> on }
                .debounce(4_000)
                .collect { on -> if (on) syncAll() }
        }
    }

    /** One pass over every tied playlist; one failing never stops the rest. */
    suspend fun syncAll() {
        for (playlist in LocalPlaylistStore.playlists.value.filter { it.link?.enabled == true }) {
            try { sync(playlist.id) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { DebugLog.w(TAG, "Playlist sync did not finish", failure); YtMirrorStatus.failed(playlist.id) }
        }
    }

    /** Syncs [id] now; returns a short reason when it did not run, null when it did. Failures are thrown. */
    suspend fun sync(id: String): String? = one.withLock {
        val playlist = LocalPlaylistStore.getPlaylist(id) ?: return@withLock null
        val link = playlist.link?.takeIf { it.enabled } ?: return@withLock null
        val outcome = YtMirrorSync.run(playlist.title, playlist.songs, link, System.currentTimeMillis())
        if (outcome.skipped != null) { YtMirrorStatus.failed(id); return@withLock outcome.skipped }
        // The playlist was edited while this ran: leave it, the edit starts the next pass.
        val current = LocalPlaylistStore.getPlaylist(id) ?: return@withLock null
        if (current.songs != playlist.songs || current.title != playlist.title) return@withLock null
        LocalPlaylistStore.applyMirrored(id, outcome.title, outcome.songs, outcome.link)
        YtMirrorStatus.succeeded(id)
        null
    }

    /** Saves a device playlist to the account as a private playlist and ties them; returns whether it worked. */
    suspend fun saveToYouTubeMusic(playlist: LocalPlaylist): Boolean {
        val link = YtMirrorSync.save(playlist.title, playlist.songs, System.currentTimeMillis()) ?: return false
        LocalPlaylistStore.setLink(playlist.id, link)
        return true
    }

    /** The switch on a tied playlist. Turning it on runs a sync straight away. */
    suspend fun setEnabled(id: String, on: Boolean) {
        val link = LocalPlaylistStore.getPlaylist(id)?.link ?: return
        LocalPlaylistStore.setLink(id, link.copy(enabled = on))
        if (on) try { sync(id) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { YtMirrorStatus.failed(id) }
        else YtMirrorStatus.succeeded(id)
    }
}
