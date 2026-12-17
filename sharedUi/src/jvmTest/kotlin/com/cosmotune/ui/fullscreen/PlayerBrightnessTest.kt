package com.cosmotune.ui.fullscreen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlayerBrightnessTest {
    @Test fun normalizedAndExtendedRanges() {
        assertEquals(0.16f, PlayerBrightness.system(0.16f, 655))
        assertEquals(0.5f, PlayerBrightness.system(-1f, 2048), 0.001f)
        assertEquals(0.5f, PlayerBrightness.system(null, 512), 0.001f)
        assertEquals(1f, PlayerBrightness.system(Float.NaN, 255))
        assertEquals(0.5f, PlayerBrightness.system(null, -1))
    }

    @Test fun memoryExpiresWithoutChangingSystemBrightness() {
        val adjustment = PlayerBrightness(0.74f, 10L)
        assertEquals(0.74f, adjustment.activeLevel(7_200_009L))
        assertNull(adjustment.activeLevel(7_200_010L))
        assertNull(adjustment.activeLevel(9L))
    }
}
