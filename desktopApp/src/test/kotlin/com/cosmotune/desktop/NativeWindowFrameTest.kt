package com.cosmotune.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.components.NativeWindowFrame
import com.cosmotune.ui.theme.LocalWindowDensity
import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

class NativeWindowFrameTest {
    /** Needs a display. Test the OS component itself, since Compose bounds alone miss a misplaced native peer. */
    @Test fun panelFollowsZoomWithoutCoveringTheAdjacentColumn() {
        assumeTrue(System.getenv("COSMOTUNE_WINDOW_TEST") == "true" && !GraphicsEnvironment.isHeadless())
        val scale = mutableStateOf(0.90f)
        lateinit var window: ComposeWindow
        lateinit var panel: JPanel
        SwingUtilities.invokeAndWait {
            panel = JPanel()
            window = ComposeWindow().apply {
                isUndecorated = true
                isAutoRequestFocus = false
                setSize(680, 420)
                setContent {
                    val density = LocalDensity.current
                    CompositionLocalProvider(
                        LocalWindowDensity provides density,
                        LocalDensity provides Density(density.density * scale.value, density.fontScale),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            NativeWindowFrame(Modifier.offset(140.dp, 80.dp).size(400.dp, 225.dp)) {
                                SwingPanel(factory = { panel }, modifier = it)
                            }
                        }
                    }
                }
                isVisible = true
            }
        }
        try {
            for (factor in listOf(0.9f, 1f, 1.1f, 0.9f)) {
                SwingUtilities.invokeAndWait { scale.value = factor }
                val expected = listOf(140, 80, 400, 225).map { (it * factor).roundToInt() }
                var actual: List<Int> = emptyList()
                val deadline = System.nanoTime() + 8_000_000_000L
                do {
                    Thread.sleep(50)
                    SwingUtilities.invokeAndWait {
                        if (panel.isShowing) {
                            val rect = SwingUtilities.convertRectangle(panel, Rectangle(panel.size), window.contentPane)
                            actual = listOf(rect.x, rect.y, rect.width, rect.height)
                        }
                    }
                    val aligned = actual.size == 4 && expected.zip(actual).all { (a, b) -> abs(a - b) <= 1 }
                    if (aligned) break
                    assertTrue(System.nanoTime() < deadline, "Zoom $factor expected $expected, got $actual")
                } while (true)
            }
        } finally {
            SwingUtilities.invokeAndWait { window.dispose() }
        }
    }
}
