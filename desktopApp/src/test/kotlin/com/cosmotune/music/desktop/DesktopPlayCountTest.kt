package com.cosmotune.music.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** When a song that is heard counts as one more play on this computer. */
class DesktopPlayCountTest {
    private val minute = 60_000L
    private val count = DesktopPlayCount()

    /** Hears [song] (four minutes long) from its start to [toMs], a look every five seconds: how many plays that made. */
    private fun hear(song: String, toMs: Long = 4 * minute, fromMs: Long = 0L): Int =
        (fromMs..toMs step 5_000L).count { count.heard(song, it, 4 * minute) }

    @Test fun aSongHeardToItsEndIsOnePlay() = assertEquals(1, hear("a"))

    @Test fun aSongLeftEarlyIsNone() = assertEquals(0, hear("a", toMs = minute))

    @Test fun pausingAndGoingOnIsStillOnePlay() {
        assertEquals(1, hear("a", toMs = 3 * minute))
        assertEquals(0, hear("a", fromMs = 3 * minute))
    }

    @Test fun theSameSongLaterOnIsAnotherPlay() {
        assertEquals(1, hear("a"))
        assertEquals(1, hear("b"))
        assertEquals(1, hear("a"), "it was counted once a day before, until the app was started again")
    }

    @Test fun aSongOnRepeatCountsEachTime() {
        assertEquals(1, hear("a"))
        assertEquals(1, hear("a"))
    }

    @Test fun aVeryShortSongOnRepeatCountsEachTimeThoughItsStartIsMissed() {
        val looks = listOf(4_000L, 14_000L, 24_000L, 6_000L, 16_000L, 26_000L)
        assertEquals(2, looks.count { count.heard("short", it, 30_000L) })
    }

    @Test fun goingBackALittleIsNotAnotherPlay() {
        assertEquals(1, hear("a", toMs = 3 * minute))
        assertFalse(count.heard("a", 2 * minute - 20_000, 4 * minute))
        assertFalse(count.heard("a", 2 * minute + 5_000, 4 * minute))
    }

    @Test fun aLongMixCountsAfterThreeMinutes() {
        assertFalse(count.heard("mix", 2 * minute, 60 * minute))
        assertTrue(count.heard("mix", 3 * minute, 60 * minute))
    }
}
