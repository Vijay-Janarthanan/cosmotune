package com.cosmotune.music.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackRecoveryTest {
    @Test fun returningToTheSameItemDoesNotReviveAnOldRetry() {
        val gate = PlaybackRecovery()
        val player = Any()
        val old = gate.begin(player, "first source")
        assertTrue(old(player, "first source"))
        assertFalse(old(player, "another source"))
        assertFalse(old(Any(), "first source"))
        gate.invalidate()
        gate.invalidate()
        assertFalse(old(player, "first source"))
    }

    @Test fun onlyTheMostRecentAttemptMaySeekOrChangeTheSource() {
        val gate = PlaybackRecovery()
        val player = Any()
        val first = gate.begin(player, "A")
        val next = gate.begin(player, "A")
        assertFalse(first(player, "A"))
        assertTrue(next(player, "A"))
        gate.invalidate()
        assertFalse(next(player, "A"))
    }
}
