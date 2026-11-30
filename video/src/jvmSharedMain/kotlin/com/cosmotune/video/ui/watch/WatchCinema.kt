package com.cosmotune.video.ui.watch

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import com.cosmotune.video.player.VideoPlayback
import com.cosmotune.video.player.VideoSurfaceProvider
import com.cosmotune.video.ui.player.PlayerLayout
import com.cosmotune.video.ui.player.VideoPlayerBox

/*
 * Video's full screen (the phone's full screen and the desktop's full window): the one player of Cosmotune, the same as Now
 * Playing's Cinema and Watch's full screen (com.cosmotune.ui.videoplayer.PlayerLayer, drawn by [VideoPlayerBox]).
 */

/**
 * Full screen for [playback] in [layout] ([PlayerLayout.FULLSCREEN] on the phone, [PlayerLayout.WINDOW] for the desktop's full
 * window): the title, captions, settings and More at the top; previous, back, play, ahead and next in the middle on the phone;
 * the seek bar cut into chapters; speed, lock and leaving full screen at the bottom right (the desktop's row in its window). The
 * controls hide 3 s after the last touch; the loading blob, the error with Try again and SponsorBlock's Skip sit over the
 * picture. [onExit] leaves; [onBoundsChanged] reports the picture's place (picture-in-picture's source rectangle).
 */
@Composable
internal fun WatchCinema(
    playback: VideoPlayback,
    surface: VideoSurfaceProvider?,
    title: String?,
    layout: PlayerLayout,
    onExit: () -> Unit,
    onBoundsChanged: (Rect) -> Unit,
    onEnterPip: (() -> Unit)? = null,
) {
    VideoPlayerBox(
        playback = playback, surface = surface, layout = layout, modifier = Modifier.fillMaxSize(), onToggleFullscreen = onExit,
        onEnterPip = onEnterPip, onBoundsChanged = onBoundsChanged, title = title, desktopFullWindow = layout == PlayerLayout.WINDOW,
    )
}
