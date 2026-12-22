package com.cosmotune.ui.theme

import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlayerSkyMotionTest {
    @Test fun aLongTrackStillMovesBothMoonsOnEveryFrame() {
        for (size in listOf(IntSize(390, 844), IntSize(1920, 1080))) {
            for (moon in 0..1) {
                val frames = (0..120).map { skyMoonOffset(size, moon, .4f + it / (240f * 120f)) }
                val steps = frames.zipWithNext { a, b -> (b - a).getDistance() }
                assertTrue(steps.all { it > 0f && it < 1f })
                assertTrue(steps.max() < steps.min() * 1.05f)
                assertEquals(skyMoonOffset(size, moon, 0f), skyMoonOffset(size, moon, -.1f))
                assertEquals(skyMoonOffset(size, moon, 1f), skyMoonOffset(size, moon, 1.1f))
                assertTrue((skyMoonOffset(size, moon, 1f) - skyMoonOffset(size, moon, 0f)).getDistance() < .001f)
            }
        }
    }
}
