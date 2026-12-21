package com.cosmotune.ui.orbit

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReleaseLayoutTest {
    @Test fun coverDiscAndActionsFitFromCompactPhoneToWideView() {
        for (width in 224..1400) {
            val layout = releaseLayout(width.dp)
            val stage = layout.cover + 52.dp
            assertTrue(stage <= width.dp, "Cover and extended record at $width")
            val available = if (layout.wide) width.dp - stage - 28.dp - 32.dp else width.dp
            val secondary = 4 * 48 + 3 * 10
            val required = if (layout.separatePlay) secondary else secondary + 10 + 64
            assertTrue(available >= required.dp, "Playback actions at $width")
        }
    }

    @Test fun playHasItsOwnRowWhereAFullSetOfActionsWouldCrowdItOut() {
        assertTrue(releaseLayout(288.dp).separatePlay)
        assertFalse(releaseLayout(326.dp).separatePlay)
        assertFalse(releaseLayout(390.dp).wide)
        assertTrue(releaseLayout(560.dp).wide)
        assertTrue(releaseLayout(740.dp).wide)
    }
}
