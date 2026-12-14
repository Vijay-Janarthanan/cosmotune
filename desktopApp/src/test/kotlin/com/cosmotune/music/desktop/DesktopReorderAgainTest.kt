package com.cosmotune.music.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/** A list of sources that has been put in a new order can be put in another: the handles work on the list as it is now. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopReorderAgainTest {
    @Test fun aRowCanBeDraggedAgainAfterTheListTookItsNewOrder() {
        val names = DesktopLyricsClient.sources.take(3).map { it.name }
        var order by mutableStateOf(names)
        var height = 0
        val scene = ImageComposeScene(500, 600, Density(1f)) {
            Box(Modifier.width(500.dp).onSizeChanged { height = it.height }) {
                ReorderableSourceList(order, names.toSet(), onReorder = { order = it }, onToggle = {})
            }
        }
        var clock = 0L
        fun frame() { clock += 16; scene.render(clock * 1_000_000).close() }
        fun send(type: PointerEventType, at: Offset, down: Boolean) {
            scene.sendPointerEvent(type, at, timeMillis = clock, type = PointerType.Mouse, buttons = PointerButtons(isPrimaryPressed = down), button = if (type == PointerEventType.Move) null else PointerButton.Primary)
            frame()
        }
        /** Drags the first row one place down by its handle. */
        fun firstOneDown() {
            val row = height / 3f
            val x = 27f
            send(PointerEventType.Move, Offset(x, row / 2), false)
            send(PointerEventType.Press, Offset(x, row / 2), true)
            for (step in 1..10) send(PointerEventType.Move, Offset(x, row / 2 + row * step / 10f), true)
            send(PointerEventType.Release, Offset(x, row * 1.5f), false)
            repeat(3) { frame() }
        }
        try {
            repeat(3) { frame() }
            val (a, b, c) = names
            firstOneDown()
            assertEquals(listOf(b, a, c), order, "the first drag")
            firstOneDown()
            assertEquals(listOf(a, b, c), order, "the other row, back again")
            firstOneDown()
            assertEquals(listOf(b, a, c), order, "and the first row once more")
        } finally { scene.close() }
    }
}
