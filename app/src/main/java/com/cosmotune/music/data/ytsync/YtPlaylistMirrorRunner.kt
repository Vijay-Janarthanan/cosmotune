package com.cosmotune.music.data.ytsync

import com.cosmotune.music.data.DebugLog
import com.cosmotune.music.data.YtMusicRepository
import com.cosmotune.music.data.model.PlaylistPrivacy
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.spotify.LocalPlaylist
import com.cosmotune.music.data.spotify.LocalPlaylistStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Keeps the device playlists that are switched on in step with their YouTube Music playlists, both ways, by video id (see
 * [PlaylistMirror]). Runs when the app starts signed in, after signing in, a few seconds after an edit to a tied playlist, and
 * when the switch is turned on. Songs that are files on this device have no YouTube Music id and stay out of the exchange.
 */
object YtPlaylistMirrorRunner {
    private const val TAG = "YtMirror"
    private val one = Mutex()

    /** A video id as YouTube Music writes it; anything else on a playlist (a local file) is the device's own. */
    fun isYouTubeIdPublic(id: String) = isYouTubeId(id)

    internal fun isYouTubeId(id: String) = id.length == 11 && id.all { it.isLetterOrDigit() || it == '_' || it == '-' }

    /** What the sync watches in a tied playlist: change this and it runs again. */
    private fun signature(list: List<LocalPlaylist>): List<List<Any?>> =
        list.filter { it.link?.enabled == true }.map { listOf(it.id, it.title, it.songs.map(Song::videoId), it.link?.playlistId) }

    @OptIn(FlowPreview::class)
    fun start(scope: CoroutineScope, signedIn: StateFlow<Boolean>) {
        scope.launch {
            combine(signedIn, LocalPlaylistStore.playlists.map(::signature).distinctUntilChanged()) { on, _ -> on }
                .debounce(4_000)
                .collect { on -> if (on) syncAll() }
        }
    }

    /** One pass over every tied playlist; one failing never stops the rest. */
    suspend fun syncAll() {
        for (playlist in LocalPlaylistStore.playlists.value.filter { it.link?.enabled == true }) {
            try { sync(playlist.id) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { DebugLog.w(TAG, "Playlist sync did not finish", failure) }
        }
    }

    /** Syncs [id] now; returns a short reason when it did not run, null when it did. */
    suspend fun sync(id: String): String? = one.withLock {
        val playlist = LocalPlaylistStore.getPlaylist(id) ?: return@withLock null
        val link = playlist.link?.takeIf { it.enabled } ?: return@withLock null
        val remote = YtMusicMirrorRemote(link.playlistId)
        val ids = playlist.songs.map { it.videoId }.filter(::isYouTubeId)
        val now = System.currentTimeMillis()
        val result = PlaylistMirror.sync(link.base, MirrorSide(playlist.title, ids, link.localChangedMs), remote, now)
        if (result.skipped != null) return@withLock result.skipped
        // The playlist was edited while this ran: leave it, the edit starts the next pass.
        val current = LocalPlaylistStore.getPlaylist(id) ?: return@withLock null
        if (current.songs != playlist.songs || current.title != playlist.title) return@withLock null
        val known = remote.songs + playlist.songs.associateBy { it.videoId }
        val merged = result.ids.mapNotNull(known::get)
        // Songs only this device has stay where they were, after the ones that are on YouTube Music.
        val deviceOnly = playlist.songs.filterNot { isYouTubeId(it.videoId) }
        LocalPlaylistStore.applyMirrored(id, result.title, merged + deviceOnly, link.copy(base = result.base, localChangedMs = 0, syncedAtMs = now))
        null
    }

    /** Saves a device playlist to the account as a private playlist and ties them; returns whether it worked. */
    suspend fun saveToYouTubeMusic(playlist: LocalPlaylist): Boolean {
        val ids = playlist.songs.map { it.videoId }.filter(::isYouTubeId).distinct()
        val created = YtMusicRepository.createPlaylist(playlist.title.ifBlank { "Playlist" }, PlaylistPrivacy.PRIVATE, ids).getOrNull() ?: return false
        LocalPlaylistStore.setLink(playlist.id, YtMirrorLink(created, enabled = true, base = MirrorBase(playlist.title, ids), syncedAtMs = System.currentTimeMillis()))
        return true
    }

    /** The switch on a tied playlist. Turning it on runs a sync straight away. */
    suspend fun setEnabled(id: String, on: Boolean) {
        val link = LocalPlaylistStore.getPlaylist(id)?.link ?: return
        LocalPlaylistStore.setLink(id, link.copy(enabled = on))
        if (on) sync(id)
    }
}
