package com.cosmotune.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The one way a line that means 0 to 1 is pressed and dragged: every seek line, level and slider of the app.
 *
 * A mouse takes the line the moment its button goes down: the place under it is reported at once and followed until the button is
 * up, with no distance to cross first. A finger taps (on lifting) or takes the line by moving sideways, so an up and down movement
 * that starts on it still scrolls the page.
 *
 * [onMove] hears each place of a press that has the line. [onEnd] hears where it was let go, once, or null when it was taken away
 * (the line left the screen, the window lost the pointer); every press that was reported ends, so nothing can be left held. Both
 * are read when they are called: the page round the line may recompose as often as it likes, a new callback never cuts a press short.
 *
 * [side] is how far the touch area reaches past each end of the line (see [lineReach]).
 */
@Composable
fun Modifier.lineInput(onMove: (Float) -> Unit, onEnd: (Float?) -> Unit, side: Dp = 0.dp): Modifier {
    val move by rememberUpdatedState(onMove)
    val end by rememberUpdatedState(onEnd)
    return pointerInput(side) {
        val past = side.toPx()
        fun at(x: Float): Float = ((x - past) / (size.width - past * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var held = false
            var landed: Float? = null
            try {
                if (down.type == PointerType.Mouse) {
                    if (!currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
                    down.consume()
                    held = true
                    move(at(down.position.x))
                    landed = follow(down.id) { move(at(it)) }?.let(::at)
                } else {
                    val first = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    if (first != null) {
                        held = true
                        move(at(first.position.x))
                        landed = follow(first.id) { move(at(it)) }?.let(::at)
                    } else {
                        // Lifted where it landed: a tap. Anything else (the page took it to scroll) is not the line's.
                        val lifted = currentEvent.changes.firstOrNull { it.id == down.id }
                        if (lifted != null && !lifted.pressed && !lifted.isConsumed) {
                            lifted.consume()
                            held = true
                            landed = at(lifted.position.x)
                        }
                    }
                }
            } finally {
                if (held) end(landed)
            }
        }
    }
}

/** Follows one pointer, reporting its x, until it is up: where it was let go, or null when it went away. */
private suspend fun AwaitPointerEventScope.follow(id: PointerId, moved: (Float) -> Unit): Float? {
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == id } ?: return null
        change.consume()
        if (!change.pressed) return change.position.x
        moved(change.position.x)
    }
}

/**
 * Lets the touch area of a thin line reach past the line without taking more room on the page: [above] and [below] it, and [side]
 * past its ends. What comes after the line on the page keeps its own clicks, being over it; keep [above] small where buttons sit
 * right over the line.
 */
internal fun Modifier.lineReach(above: Dp = 6.dp, below: Dp = 14.dp, side: Dp = 0.dp): Modifier = layout { measurable, constraints ->
    val width = constraints.maxWidth
    val height = constraints.maxHeight
    val wide = width + side.roundToPx() * 2
    val tall = height + (above + below).roundToPx()
    val placeable = measurable.measure(constraints.copy(minWidth = wide, maxWidth = wide, minHeight = tall, maxHeight = tall))
    layout(width, height) { placeable.place(-side.roundToPx(), -above.roundToPx()) }
}
