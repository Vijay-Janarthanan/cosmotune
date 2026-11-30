package com.cosmotune.music.data.ytsync

import com.cosmotune.music.data.YtMusicRepository
import com.cosmotune.music.data.model.PlaylistPrivacy
import com.cosmotune.music.data.model.Song
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** What one sync of a device playlist decided: its new name and songs, and its new tie. [skipped] is why it did not run. */
data class MirrorOutcome(val title: String, val songs: List<Song>, val link: YtMirrorLink, val skipped: String? = null)

/**
 * The part of keeping a device playlist in sync with YouTube Music that both the phone and the desktop share: which songs take
 * part (files on the device have no YouTube Music id and stay out), reading the account's copy, merging, and saving a device
 * playlist to the account.
 */
object YtMirrorSync {
    /** A video id as YouTube Music writes it; anything else on a playlist (a local file) is the device's own. */
    fun isYouTubeId(id: String) = id.length == 11 && id.all { it.isLetterOrDigit() || it == '_' || it == '-' }

    /** One sync of a playlist with [title] and [songs], tied by [link]; [remote] is the account's copy. Failures are thrown. */
    suspend fun run(title: String, songs: List<Song>, link: YtMirrorLink, nowMs: Long, remote: YtMusicMirrorRemote = YtMusicMirrorRemote(link.playlistId)): MirrorOutcome {
        val ids = songs.map { it.videoId }.filter(::isYouTubeId)
        val result = PlaylistMirror.sync(link.base, MirrorSide(title, ids, link.localChangedMs), remote, nowMs)
        if (result.skipped != null) return MirrorOutcome(title, songs, link, result.skipped)
        val known = remote.songs + songs.associateBy { it.videoId }
        val deviceOnly = songs.filterNot { isYouTubeId(it.videoId) }
        return MirrorOutcome(result.title, result.ids.mapNotNull(known::get) + deviceOnly, link.copy(base = result.base, localChangedMs = 0, syncedAtMs = nowMs))
    }

    /** Saves a device playlist to the account as a private playlist; returns the tie (switched on), or null when it failed. */
    suspend fun save(title: String, songs: List<Song>, nowMs: Long): YtMirrorLink? {
        val ids = songs.map { it.videoId }.filter(::isYouTubeId).distinct()
        val created = YtMusicRepository.createPlaylist(title.ifBlank { "Playlist" }, PlaylistPrivacy.PRIVATE, ids).getOrNull() ?: return null
        return YtMirrorLink(created, enabled = true, base = MirrorBase(title, ids), syncedAtMs = nowMs)
    }

    /** What the person is told when a sync could not finish. */
    const val FAILED_MESSAGE = "Couldn't sync with YouTube Music. Trying again later."

    /** How often a signed-in app looks again (also what retries a failed sync). */
    const val RETRY_MS = 10 * 60_000L
}

/** Which tied playlists could not be synced the last time, and a notice for the first failure of each streak. */
object YtMirrorStatus {
    private val failing = MutableStateFlow<Set<String>>(emptySet())
    val failed: StateFlow<Set<String>> = failing.asStateFlow()
    private val notices = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** [YtMirrorSync.FAILED_MESSAGE], once each time a playlist starts failing. */
    val notice: SharedFlow<String> = notices.asSharedFlow()

    fun succeeded(id: String) { failing.value = failing.value - id }

    fun failed(id: String) {
        val first = id !in failing.value
        failing.value = failing.value + id
        if (first) notices.tryEmit(YtMirrorSync.FAILED_MESSAGE)
    }
}
