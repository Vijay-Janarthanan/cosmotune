package com.cosmotune.music.desktop

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import com.cosmotune.music.data.model.Song

/** The root's names for Video's tray bridge, so the root itself names Video only on its hook-table lines. */
internal val DesktopTrayVideo = com.cosmotune.video.host.DesktopVideoTray

@Composable
internal fun rememberDesktopTrayVideo(musicPlaying: Boolean): State<com.cosmotune.video.host.DesktopVideoNow?> =
    com.cosmotune.video.host.rememberDesktopVideoNow(musicPlaying)

/** A video as the system's media controls take what plays: the same shape as a song, under an id no song has. */
internal fun com.cosmotune.video.host.DesktopVideoNow.asPlayback() = DesktopPlaybackState(
    song = Song(videoId = "video:$id", title = title, artist = channel, thumbnailUrl = thumbnailUrl),
    isPlaying = playing, positionMs = positionMs, positionSampledAtNanos = System.nanoTime(), seeks = jumps, durationMs = durationMs,
)
