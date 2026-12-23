package com.cosmotune.music.wear.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class WearEdgeFadeTest {
    private fun seenAt(height: Float): Float {
        val stops = edgeFadeStops(WEAR_FADE_TOP, WEAR_FADE_BOTTOM)
        val next = stops.indexOfFirst { it.first >= height }.coerceAtLeast(1)
        val (from, a) = stops[next - 1]
        val (to, b) = stops[next]
        return a + (b - a) * ((height - from) / (to - from)).coerceIn(0f, 1f)
    }

    /** The clock's lower edge is about 20 dp down: on the smallest round watch (192 dp) that is the largest share of the screen. */
    @Test fun aRowIsGoneBeforeItReachesTheClock() {
        for (dp in 0..20) assertEquals("a row $dp dp down", 0f, seenAt(dp / 192f), 0.001f)
    }

    @Test fun aListIsWholeBetweenItsFades() {
        assertEquals(1f, seenAt(0.2f), 0.001f)
        assertEquals(1f, seenAt(0.5f), 0.001f)
        assertEquals(1f, seenAt(0.9f), 0.001f)
    }
}
