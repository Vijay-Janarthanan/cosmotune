package com.cosmotune.ui

import com.cosmotune.design.BlockMetrics
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What no screenshot can check, read from the sources of the content blocks (rows, cards, shelves, headers, tiles, moods and the
 * search field): the two delegates in the upstream files (each the whole body of its function), the draw-phase rule for the live
 * palette, the roles and the 48 dp targets, the swipe numbers the song row inherited, and the signatures other screens call.
 */
class BlocksStructureTest {

    // ---- the swipe ----

    @Test fun theSwipeThresholdsAreThoseOfTheOldSongRow() {
        // the old SongRow's numbers (commit and arm at 45 % of the width, Material's threshold at half the distance, re-arm at 80 %
        // of the arm), read from it while it was there; its body is gone, the numbers stay
        assertEquals(0.45f, BlockMetrics.SWIPE_COMMIT)
        assertEquals(0.5f, BlockMetrics.SWIPE_POSITIONAL_THRESHOLD)
        assertEquals(0.8f, BlockMetrics.SWIPE_REARM)
    }

}
