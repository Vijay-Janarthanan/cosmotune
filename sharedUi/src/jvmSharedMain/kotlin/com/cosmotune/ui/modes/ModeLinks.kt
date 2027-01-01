package com.cosmotune.ui.modes

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import com.cosmotune.music.data.canvas.CanvasArtwork
import com.opencanvas.core.sync.CanvasSyncPolicy
import com.opencanvas.core.sync.SyncMap
import kotlin.math.roundToLong

/**
 * What Music may ask of the other modes (Video mode's spec, section 9). Music knows only this interface: the hosts of Video mode
 * (the phone's `PhoneModeHost`, the desktop's `rememberDesktopModeLinks`) implement it and provide it through [LocalModeLinks], so
 * Music never depends on the Video module.
 */
@Stable
interface ModeLinks {
    /**
     * "Watch the music video": the mode becomes Video and its watch page opens [videoId] (the music video OpenCanvas found for the
     * song [title] by [artist]) at [atVideoMs], the video's moment that matches the song's, or from where it was left when null.
     */
    fun watchMusicVideo(videoId: String, title: String, artist: String, atVideoMs: Long?)

    fun watchSongVideo(session: SongVideoSession, title: String, artist: String) {
        watchMusicVideo(session.videoId, title, artist, session.startMs)
    }
}

/** The music engine retains its recording, queue, order, shuffle and repeat settings while Video plays. */
class SongVideoTransport(
    val currentId: () -> String?,
    val pause: () -> Unit,
    val resume: (Long, Boolean) -> Unit,
)

val LocalSongVideoTransport = staticCompositionLocalOf<SongVideoTransport?> { null }

/** No player or Activity references are stored in the navigation state. */
data class SongVideoSession(
    val songId: String,
    val videoId: String,
    val map: SyncMap,
    val durationMs: Long,
    val previousMs: Long,
    val wasPlaying: Boolean,
) {
    val startMs: Long? get() = if (map.covers(previousMs)) musicVideoMomentMs(map, durationMs, previousMs) else null

    /** Scene gaps and repeated footage have no unique inverse. Never extrapolate across a cut. */
    fun mappedSongMs(videoMs: Long?): Long? {
        if (videoMs == null || videoMs < 0 || durationMs > 0 && videoMs >= durationMs) return null
        return map.segments.mapNotNull { part ->
            val song = part.songStartMs + ((videoMs - part.songStartMs - part.offsetMs) / part.rate).roundToLong()
            song.takeIf { it >= 0 && it in part }
        }.singleOrNull()
    }

    fun restore(transport: SongVideoTransport, videoMs: Long?, stopVideo: () -> Unit): Boolean {
        if (transport.currentId() != songId) return false
        stopVideo()
        transport.resume(mappedSongMs(videoMs) ?: previousMs, wasPlaying)
        return true
    }
}

/**
 * The links to the other modes, or null: provided by Video mode's hosts only while Video is available and the new look is on, so a
 * null means Music offers no way into Video.
 */
val LocalModeLinks: ProvidableCompositionLocal<ModeLinks?> = staticCompositionLocalOf { null }

/**
 * The action of the "Watch the music video" tool for [canvas], or null when the tool is not drawn: it needs [links] (Video is
 * available), the music video's id ([CanvasArtwork.videoId], which only OpenCanvas fills) and the song-to-video map
 * ([CanvasArtwork.syncMap], a music video that follows the song). The song's position is read by [songPositionMs] when the action
 * runs, never while composing.
 */
fun musicVideoLink(
    links: ModeLinks?,
    canvas: CanvasArtwork?,
    title: String,
    artist: String,
    songId: String? = null,
    timingMs: Long = 0L,
    wasPlaying: Boolean = true,
    transport: SongVideoTransport? = null,
    songPositionMs: () -> Long,
): (() -> Unit)? {
    if (links == null) return null
    val videoId = canvas?.videoId ?: return null
    val syncMap = com.cosmotune.listening.VideoTimings.apply(canvas.syncMap ?: return null, timingMs)
    val durationMs = canvas.videoDurationMs
    return {
        val position = songPositionMs()
        val session = SongVideoSession(songId.orEmpty(), videoId, syncMap, durationMs, position, wasPlaying)
        if (songId != null && transport != null && transport.currentId() == songId) {
            transport.pause()
            links.watchSongVideo(session, title, artist)
        } else links.watchMusicVideo(videoId, title, artist, session.startMs)
    }
}

/**
 * The music video's moment that matches the song's [songPositionMs] ([CanvasSyncPolicy.targetVideoMs]: the offset of the segment
 * in force there, or of the nearest one where the song has no picture), or null when the song is outside the video: before its
 * start, at or past its end ([videoDurationMs] when known, `<= 0` when not), or a map with no segment at all.
 */
fun musicVideoMomentMs(syncMap: SyncMap, videoDurationMs: Long, songPositionMs: Long): Long? {
    if (syncMap.isEmpty) return null
    val target = CanvasSyncPolicy(syncMap, videoDurationMs).targetVideoMs(songPositionMs.coerceAtLeast(0L))
    return target.takeIf { it >= 0L && (videoDurationMs <= 0L || it < videoDurationMs) }
}
