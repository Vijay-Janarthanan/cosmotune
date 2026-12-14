package com.cosmotune.music.playback.smart

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PiecewiseResamplerTest {
    /** Averages the samples around each output sample, so a seam without the second either side would show. */
    private fun smooth(input: FloatArray, from: Double, to: Double): FloatArray = FloatArray((input.size * to / from).toInt()) { index ->
        val at = (index * from / to).toInt()
        val around = (at - 40).coerceAtLeast(0)..(at + 40).coerceAtMost(input.lastIndex)
        (around.sumOf { input[it].toDouble() } / around.count()).toFloat()
    }

    @Test fun piecesJoinIntoWhatTheWholeSongWouldGive() {
        for (seconds in listOf(1, 29, 32, 33, 62, 95)) {
            val song = FloatArray(seconds * 480 + 77) { kotlin.math.sin(it * .013f) + (it % 97) / 97f }
            val pieces = PiecewiseResampler(480, 110, ::smooth)
            var at = 0
            while (at < song.size) {
                val end = minOf(song.size, at + 1_152)
                assertTrue(pieces.add(song.copyOfRange(at, end)))
                at = end
            }
            assertContentEquals(smooth(song, 480.0, 110.0), pieces.finish(), "$seconds s")
        }
    }

    @Test fun nothingInOrAFailedFilterGivesNothing() {
        assertNull(PiecewiseResampler(480, 110, ::smooth).finish())
        assertFalse(PiecewiseResampler(10, 5) { _, _, _ -> null }.add(FloatArray(400)))
    }

    @Test fun onlyVeryLongRecordingsAreLeftOut() {
        assertFalse(AnalysisLimit.tooLong(14 * 60.0))
        assertTrue(AnalysisLimit.tooLong(60 * 60.0))
    }
}
