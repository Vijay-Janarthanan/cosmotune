package com.cosmotune.ui.fullscreen

import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import com.cosmotune.ui.theme.LocalCosmoShell

/*
 * The full-screen window of Cosmotune's one player (com.cosmotune.ui.videoplayer.PlayerLayer draws the controls in it), and the
 * fill-or-fit choice it remembers, shared by Now Playing's Cinema, Video's full screen and Watch's full screen.
 */

/**
 * The host's window over the whole app for the full-screen player: [content] fills it, edge to edge into the camera cutout, with
 * the system bars hidden (Android: a dialog window; the desktop: the window's own full screen). Back and Escape call the first
 * argument (leave). The second asks the phone to hold landscape (a wide film); false leaves the rotation free.
 */
typealias FullScreenWindowHost = @Composable (onExit: () -> Unit, landscape: Boolean, content: @Composable () -> Unit) -> Unit

/** The app's [FullScreenWindowHost]; null (tests, previews) draws the player where it is composed. */
val LocalFullScreenWindow = staticCompositionLocalOf<FullScreenWindowHost?> { null }

/** [content] in the host's full window ([LocalFullScreenWindow]), or in place where there is none. */
@Composable
fun FullScreenWindow(onExit: () -> Unit, landscape: Boolean = false, content: @Composable () -> Unit) {
    val host = LocalFullScreenWindow.current
    if (host != null) host(onExit, landscape, content) else Box(Modifier.fillMaxSize()) { content() }
}

/**
 * Whether the full-screen picture fills the screen (cut top and bottom) or keeps its own shape (the default), remembered in the
 * look settings ([com.cosmotune.settings.CosmoLookSettings.fullScreenFill]) for all three players; without them, for this visit.
 */
@Composable
fun rememberFullScreenFill(musicVideo: Boolean = false): Pair<Boolean, (Boolean) -> Unit> {
    val settings = LocalCosmoShell.current?.settings
    if (settings != null) {
        if (musicVideo) {
            val fill by settings.musicVideoFill.collectAsState()
            return fill to settings::setMusicVideoFill
        }
        val fill by settings.fullScreenFill.collectAsState()
        return fill to settings::setFullScreenFill
    }
    var local by rememberSaveable { mutableStateOf(false) }
    return local to { local = it }
}

/**
 * A two-finger pinch on the box: spread ([fill] true) or pinch in (false). A single finger passes through untouched, so a tap,
 * a double tap or a drag still reaches what is under it.
 */
@Composable
fun Modifier.pinchToFill(onPinch: (fill: Boolean) -> Unit): Modifier {
    // Read when the fingers lift: a page that redraws mid-pinch does not lose it.
    val pinched by rememberUpdatedState(onPinch)
    return pointerInput(Unit) { pinches { pinched(it) } }
}

private suspend fun PointerInputScope.pinches(onPinch: (fill: Boolean) -> Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        var zoom = 1f
        var pinched = false
        do {
            val event = awaitPointerEvent()
            if (event.changes.count { it.pressed } >= 2) {
                pinched = true
                zoom *= event.calculateZoom()
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        } while (event.changes.any { it.pressed })
        if (pinched && zoom > PINCH_STEP) onPinch(true)
        else if (pinched && zoom < 1f / PINCH_STEP) onPinch(false)
    }
}

private const val PINCH_STEP = 1.12f
