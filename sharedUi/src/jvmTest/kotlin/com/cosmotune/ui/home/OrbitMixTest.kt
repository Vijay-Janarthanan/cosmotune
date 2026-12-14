package com.cosmotune.ui.home

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertTrue

class OrbitMixTest {
    /** A cover is 52 dp; the mix stands under the greeting and over its own name, and turns a whole circle while music plays. */
    @Test fun noCoverEverLeavesTheMix() {
        val size = 204.dp
        val height = size + 124.dp
        for (width in listOf(320.dp, 360.dp, 400.dp, 800.dp)) for (far in listOf(true, false)) {
            val orbit = mixOrbit(size, width, height, far)
            assertTrue(orbit.height + 26.dp <= height / 2, "$width far=$far: ${orbit.height} down leaves the mix's height")
            assertTrue(orbit.width + 26.dp <= width / 2 || width < size + 120.dp, "$width far=$far: ${orbit.width} across leaves the page")
            assertTrue(orbit.height >= size / 2 + 26.dp, "$width far=$far: the covers keep off the disc")
        }
    }
}
