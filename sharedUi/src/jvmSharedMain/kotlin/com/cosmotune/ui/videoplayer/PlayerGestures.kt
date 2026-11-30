package com.cosmotune.ui.videoplayer

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.isPrimaryPressed
import com.cosmotune.ui.fullscreen.FULL_SCREEN_HOLD_SPEED
import com.cosmotune.ui.fullscreen.FullScreenDevice
import com.cosmotune.ui.fullscreen.LevelKind
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/** How far a sideways swipe across the whole picture moves: two minutes, or the whole video when it is shorter. */
fun swipeSeekTarget(fromMs: Long, dxFraction: Float, durationMs: Long): Long =
    (fromMs + (dxFraction * minOf(SWIPE_SEEK_SPAN_MS, durationMs)).toLong()).coerceIn(0L, durationMs)

private const val SWIPE_SEEK_SPAN_MS = 120_000L

/** A vertical swipe past this share of the picture's height goes full screen (up) or collapses (down). */
private const val PAGE_SWIPE_SHARE = 0.15f
private const val PINCH_STEP = 1.12f

/**
 * The picture's gestures, on the layer's own box (Main pass, after its children): a press a control took is never seen here,
 * so the buttons, the seek bar and a subtitle that is dragged keep their own presses.
 *
 * Taps go by the pointer that made them ([pictureAction]): a touch waits a moment for a second tap (a skip on the sides) and
 * otherwise shows or hides the controls; a tap on the side of a skip that is going adds to it at once; a mouse click plays or
 * pauses at once and a double click goes full screen (the second click plays or pauses again, so the video is as it was). A
 * long press plays at 2x until the finger lifts.
 *
 * Drags (touch only, never while [locked]): on the page a swipe up goes full screen and a swipe down collapses; in full screen a
 * vertical drag on the left 40 % sets the brightness and on the right 40 % the volume ([device]), a swipe down in the middle
 * leaves, a sideways swipe seeks ([onSwipeSeek], shown on the seek bar through [scrub]), and a pinch fills or fits.
 */
internal fun Modifier.pictureGestures(
    layout: PlayerLayerLayout,
    locked: () -> Boolean,
    spec: () -> PlayerSpec,
    device: FullScreenDevice?,
    feedback: LayerFeedback,
    scrub: PlayerScrub,
    onAction: (PictureAction, ahead: Boolean) -> Unit,
    onSwipeSeek: (Long) -> Unit,
    onSwipeSeekActive: (Boolean) -> Unit,
): Modifier = this
    .pointerInput(layout) {
        var lastMouseUp = 0L
        var lastMousePos = Offset.Zero
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            val kind = if (down.type == PointerType.Mouse) PointerKind.MOUSE else PointerKind.TOUCH
            val width = size.width.coerceAtLeast(1).toFloat()
            fun act(tap: PictureTap, at: Offset) {
                val action = pictureAction(kind, tap, at.x / width, layout, locked())
                onAction(action, at.x / width > 0.5f)
            }
            if (kind == PointerKind.MOUSE) {
                if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                val up = waitForUpOrCancellation() ?: return@awaitEachGesture
                val double = up.uptimeMillis - lastMouseUp < viewConfiguration.doubleTapTimeoutMillis &&
                    (up.position - lastMousePos).getDistance() < viewConfiguration.touchSlop * 2
                if (double && !locked()) {
                    // The first click played or paused: put that back, then go in or out of full screen.
                    onAction(PictureAction.PLAY_PAUSE, false)
                    act(PictureTap.DOUBLE, up.position)
                    lastMouseUp = 0L
                } else {
                    act(PictureTap.SINGLE, up.position)
                    lastMouseUp = up.uptimeMillis
                    lastMousePos = up.position
                }
                return@awaitEachGesture
            }
            // A touch: a long press holds 2x until it lifts.
            var up: PointerInputChange? = null
            val released = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { up = waitForUpOrCancellation(); true }
            if (released == null) {
                val s = spec()
                val speed = s.speed
                if (!locked() && speed != null && s.live == null) {
                    val before = speed.get()
                    speed.set(FULL_SCREEN_HOLD_SPEED)
                    feedback.holding = true
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        speed.set(before)
                        feedback.holding = false
                    }
                }
                return@awaitEachGesture
            }
            val first = up ?: return@awaitEachGesture
            val now = System.nanoTime() / 1_000_000
            if (!locked() && continuesSkipRun(feedback.run, first.position.x / width, now)) {
                onAction(if (first.position.x / width > 0.5f) PictureAction.SKIP_AHEAD else PictureAction.SKIP_BACK, first.position.x / width > 0.5f)
                return@awaitEachGesture
            }
            // Wait a moment for a second tap: a double tap on a side skips; none, and the tap shows or hides the controls.
            val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown(requireUnconsumed = true) }
            if (second == null) { act(PictureTap.SINGLE, first.position); return@awaitEachGesture }
            val secondUp = waitForUpOrCancellation()
            if (secondUp == null) act(PictureTap.SINGLE, first.position) else act(PictureTap.DOUBLE, secondUp.position)
        }
    }
    // After the taps: a drag is taken here first, which cancels the tap above.
    .pointerInput(layout, device) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = true)
            if (down.type == PointerType.Mouse || locked()) return@awaitEachGesture
            val width = size.width.coerceAtLeast(1).toFloat()
            val height = size.height.coerceAtLeast(1).toFloat()
            val zone = swipeZone(down.position.x / width, spec().swipeEdge)
            var mode = 0 // 0 none, 1 vertical, 2 sideways, 3 pinch
            var level: LevelKind? = null
            var speedDrag: com.cosmotune.ui.fullscreen.FullScreenSpeed? = null
            var startLevel = 0f
            var from = 0L
            var dy = 0f
            var zoom = 1f
            var target: Long? = null
            try {
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.count { it.pressed }
                    if (pressed == 0) break
                    if (pressed >= 2 && layout == PlayerLayerLayout.FULL && (mode == 0 || mode == 3)) {
                        mode = 3
                        zoom *= event.calculateZoom()
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                        continue
                    }
                    if (mode == 3) continue
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    val moveX = change.position.x - down.position.x
                    val moveY = change.position.y - down.position.y
                    if (mode == 0) {
                        val s = spec()
                        if (abs(moveY) > viewConfiguration.touchSlop && abs(moveY) > abs(moveX)) {
                            mode = 1
                            val speed = s.speed
                            if (layout == PlayerLayerLayout.FULL && zone == TapZone.MIDDLE && s.swipeSpeed && speed != null && s.live == null) {
                                speedDrag = speed
                                startLevel = speed.get()
                                feedback.speedShown = startLevel
                            } else if (layout == PlayerLayerLayout.FULL && device != null && zone != TapZone.MIDDLE) {
                                val kind = if (zone == TapZone.LEFT) LevelKind.BRIGHTNESS else LevelKind.VOLUME
                                val l = if (kind == LevelKind.BRIGHTNESS) device.brightness else device.volume
                                if (l != null) {
                                    level = kind
                                    startLevel = l.get()
                                    feedback.meterLevel.floatValue = startLevel
                                    feedback.meter = kind
                                }
                            }
                        } else if (layout == PlayerLayerLayout.FULL && s.durationMs > 0 && s.live == null &&
                            abs(moveX) > viewConfiguration.touchSlop * 2 && abs(moveX) > abs(moveY) * 2) {
                            mode = 2
                            from = s.position()
                            onSwipeSeekActive(true)
                        }
                    }
                    when (mode) {
                        1 -> {
                            change.consume()
                            dy = moveY
                            speedDrag?.let { sp ->
                                val next = swipedSpeed(startLevel, moveY, height)
                                if (next != feedback.speedShown) { feedback.speedShown = next; sp.set(next) }
                            }
                            level?.let { kind ->
                                val next = (startLevel - moveY / height).coerceIn(0f, 1f)
                                feedback.meterLevel.floatValue = next
                                (if (kind == LevelKind.BRIGHTNESS) device?.brightness else device?.volume)?.set(next)
                            }
                        }
                        2 -> {
                            change.consume()
                            val s = spec()
                            val t = swipeSeekTarget(from, moveX / width, s.durationMs)
                            target = t
                            scrub.drag.value = (t.toFloat() / s.durationMs).coerceIn(0f, 1f)
                        }
                    }
                }
            } finally {
                feedback.meter = null
                feedback.speedShown = null
                if (mode == 2) {
                    scrub.drag.value = null
                    onSwipeSeekActive(false)
                }
            }
            val s = spec()
            when (mode) {
                3 -> s.fill?.let { f -> if (zoom > PINCH_STEP && !f.on) f.onChange(true) else if (zoom < 1f / PINCH_STEP && f.on) f.onChange(false) }
                2 -> target?.let(onSwipeSeek)
                1 -> if (level == null && speedDrag == null) {
                    when {
                        layout == PlayerLayerLayout.PAGE && dy < -height * PAGE_SWIPE_SHARE -> s.onFullScreen?.invoke()
                        layout == PlayerLayerLayout.PAGE && dy > height * PAGE_SWIPE_SHARE -> s.onCollapse?.invoke()
                        layout == PlayerLayerLayout.FULL && dy > height * PAGE_SWIPE_SHARE -> s.onFullScreen?.invoke()
                    }
                }
            }
        }
    }
