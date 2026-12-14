package com.cosmotune.ui

import com.cosmotune.ui.kit.KitArt
import com.cosmotune.ui.kit.collapseFraction
import kotlin.test.Test
import kotlin.test.assertEquals

/** The mode-agnostic kit (`com.cosmotune.ui.kit`): what every mode is rebuilt on, pinned where a window is not needed. */
class KitContractTest {

    @Test fun theLargeTitleCollapsesOverTheFirstItemAndStaysCollapsedPastIt() {
        assertEquals(0f, collapseFraction(0, 0, 100f))
        assertEquals(0.5f, collapseFraction(0, 50, 100f))
        assertEquals(1f, collapseFraction(0, 500, 100f))
        assertEquals(1f, collapseFraction(3, 0, 100f))
    }

    @Test fun theArtShapesKeepTheirRatios() {
        assertEquals(1f, KitArt.SQUARE.ratio)
        assertEquals(16f / 9f, KitArt.WIDE.ratio)
        assertEquals(2f / 3f, KitArt.POSTER.ratio)
    }

}
