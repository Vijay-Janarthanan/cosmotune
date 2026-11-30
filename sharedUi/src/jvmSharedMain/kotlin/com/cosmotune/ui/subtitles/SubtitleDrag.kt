package com.cosmotune.ui.subtitles

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.unit.IntSize

/**
 * Lets a subtitle be dragged up or down: [onDelta] gets each vertical step in pixels (down positive), [onEnd] when the finger lifts.
 * The drag lives on the subtitle's own bounds only, and shares the touch with whatever sits behind it (the player's taps and swipes),
 * so a tap on the words still shows the controls and a drag that starts on them moves them instead of changing the volume.
 */
fun Modifier.subtitleDrag(onDelta: (Float) -> Unit, onEnd: () -> Unit): Modifier = this then SubtitleDragElement(onDelta, onEnd)

private class SubtitleDragElement(val onDelta: (Float) -> Unit, val onEnd: () -> Unit) : ModifierNodeElement<SubtitleDragNode>() {
    override fun create() = SubtitleDragNode(onDelta, onEnd)
    override fun update(node: SubtitleDragNode) { node.onDelta = onDelta; node.onEnd = onEnd }
    override fun equals(other: Any?) = other is SubtitleDragElement && other.onDelta == onDelta && other.onEnd == onEnd
    override fun hashCode() = 31 * onDelta.hashCode() + onEnd.hashCode()
}

private class SubtitleDragNode(var onDelta: (Float) -> Unit, var onEnd: () -> Unit) : DelegatingNode(), PointerInputModifierNode {
    private val input = delegate(SuspendingPointerInputModifierNode {
        detectVerticalDragGestures(
            onDragStart = {},
            onDragEnd = { onEnd() },
            onDragCancel = { onEnd() },
            onVerticalDrag = { change, amount -> change.consume(); onDelta(amount) },
        )
    })

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) = input.onPointerEvent(pointerEvent, pass, bounds)
    override fun onCancelPointerInput() = input.onCancelPointerInput()
    override fun sharePointerInputWithSiblings() = true
}
