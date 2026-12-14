package com.cosmotune.music.data.recommendations

import kotlin.test.*

class StationOrderTest {
    @Test fun learnedTasteOnlyNudgesTheStation() {
        val none = FloatArray(50)
        val taste = FloatArray(50) { if (it == 38) .125f else .08f }
        val order = LocalRecommendations.stationOrder(50, none, taste)
        assertTrue(order.indexOf(38) >= 34, "a small liking does not lift the 39th song to the top: ${order.indexOf(38)}")
        assertEquals((0 until 50).toList(), LocalRecommendations.stationOrder(50, none, FloatArray(50) { .1f }), "equal taste keeps the order")
    }

    @Test fun strongSignalsStillMoveASong() {
        val taste = FloatArray(20) { if (it == 2) -.15f else .1f }
        assertTrue(LocalRecommendations.stationOrder(20, FloatArray(20), taste).indexOf(2) > 4, "often skipped: later")
        val near = FloatArray(20) { if (it == 9) 1f else 0f }
        assertTrue(LocalRecommendations.stationOrder(20, near, FloatArray(20)).indexOf(9) < 7, "a sure match: earlier")
    }
}
