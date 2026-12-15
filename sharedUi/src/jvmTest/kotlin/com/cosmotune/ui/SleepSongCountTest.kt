package com.cosmotune.ui

import com.cosmotune.ui.sleep.SleepSongCount
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SleepSongCountTest {
    @Test fun theLastOfTheSongsArmsTheEndOfSongPause() {
        var armed = 0
        val count = SleepSongCount()
        count.start(3) { armed++ }
        assertEquals(3, count.left.value)
        count.songStarted { armed++ }            // the second song
        assertEquals(2, count.left.value)
        assertEquals(0, armed)
        count.songStarted { armed++ }            // the third and last: pause when it ends
        assertNull(count.left.value)
        assertEquals(1, armed)
        count.songStarted { armed++ }            // nothing counting any more
        assertEquals(1, armed)
    }

    @Test fun oneSongIsTheEndOfThisSong() {
        var armed = 0
        SleepSongCount().apply { start(1) { armed++ }; assertNull(left.value) }
        assertEquals(1, armed)
    }

    @Test fun clearingStopsTheCount() {
        val count = SleepSongCount()
        count.start(5) { }
        count.clear()
        assertNull(count.left.value)
    }
}
