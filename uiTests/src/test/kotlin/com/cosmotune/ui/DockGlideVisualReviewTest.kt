package com.cosmotune.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.orbit.OrbitViewToggle
import com.cosmotune.ui.orbit.orbitLook
import org.junit.Rule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The pill under the chosen half glides: on its way it is wider than a half, and it comes to rest exactly under the new one. */
class DockGlideVisualReviewTest {
    @get:Rule val compose = createComposeRule()

    @Test fun thePillStretchesOnItsWayAndRestsUnderTheNewChoice() {
        var grid by mutableStateOf(true)
        var fill = androidx.compose.ui.graphics.Color.Unspecified
        compose.setContent { PodioTestTheme { Box(Modifier.size(120.dp, 60.dp)) {
            OrbitViewToggle(grid, { grid = it }, orbitLook(), Modifier.testTag("toggle"))
        } } }
        /** The pill's first and last lit pixel on a line near its top, clear of the icons. */
        fun pill(): IntRange {
            val map = compose.onNodeWithTag("toggle").captureToImage().toPixelMap()
            val y = map.height / 4
            if (fill == androidx.compose.ui.graphics.Color.Unspecified) fill = map[map.width / 4, y]
            val lit = (0 until map.width).filter { x -> val c = map[x, y]; kotlin.math.abs(c.red - fill.red) + kotlin.math.abs(c.green - fill.green) + kotlin.math.abs(c.blue - fill.blue) < 0.06f }
            return lit.first()..lit.last()
        }
        val rest = pill()
        compose.mainClock.autoAdvance = false
        grid = false
        val widths = (1..12).map { compose.mainClock.advanceTimeBy(16); pill() }
        assertTrue(widths.maxOf { it.last - it.first } > (rest.last - rest.first) * 1.2, "it stretches: $rest then $widths")
        compose.mainClock.advanceTimeBy(1_500)
        val end = pill()
        assertEquals((rest.last - rest.first).toDouble(), (end.last - end.first).toDouble(), 2.0, "the same size at rest")
        assertTrue(end.first >= rest.last, "it rests under the second half: $end")
    }
}
