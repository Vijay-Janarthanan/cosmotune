package com.cosmotune.music.playback

import com.cosmotune.video.player.FakeVideoPlayerEngine
import org.junit.Assert.*
import org.junit.Test

class RoomPaceTest {
    private val pace = PartyFollow.Pace()

    @Test fun twoSettledReadingsSpeedUpWhenBehindThenRestoreWithoutSeeking() {
        assertNull(pace.update(1f, -800, 0))
        assertNull(pace.update(1f, -800, 2))
        assertEquals(1.03f, pace.update(1f, -800, 700))
        assertFalse(pace.ownPace(1.03f))
        assertNull(pace.update(1.03f, -650, 1400))
        assertEquals(1.02f, pace.update(1.03f, -350, 2100))
        assertEquals(1.01f, pace.update(1.02f, -140, 2800))
        assertEquals(1f, pace.update(1.01f, -50, 3500))
        assertNull(pace.update(1f, -120, 4200))
    }

    @Test fun aheadSlowsDownAndChangingDirectionNeedsAnotherReading() {
        assertNull(pace.update(1f, 420, 0))
        assertEquals(0.98f, pace.update(1f, 410, 700))
        assertEquals(1f, pace.update(0.98f, -350, 1400))
        assertEquals(1.02f, pace.update(1f, -350, 2100))
        assertEquals(1f, pace.update(1.02f, -1300, 2800))
    }

    @Test fun manualSpeedIsNeverOverwrittenOnPauseOrLeave() {
        assertTrue(pace.ownPace(1.25f))
        assertNull(pace.update(1.25f, 600, 0))
        assertNull(pace.update(1.25f, 600, 700))
        assertNull(pace.update(1f, 600, 1400))
        assertEquals(0.98f, pace.update(1f, 500, 2100))
        assertTrue(pace.ownPace(1.5f))
        assertNull(pace.reset(1.5f))
        assertNull(pace.reset(0.98f))
    }

    @Test fun videoHandoffRestoresThePreviousEngineAndLeavesManualSpeedAlone() {
        val follower = RoomVideoPace()
        val one = FakeVideoPlayerEngine()
        val two = FakeVideoPlayerEngine()
        follower.follow(one, 500, 0)
        follower.follow(one, 480, 700)
        assertEquals(0.98f, one.snapshot.value.speed, 0.001f)
        follower.follow(two, -910, 1400)
        assertEquals(1f, one.snapshot.value.speed, 0.001f)
        follower.follow(two, -920, 2100)
        assertEquals(1.03f, two.snapshot.value.speed, 0.001f)
        two.setSpeed(1.25f)
        follower.reset()
        assertEquals(1.25f, two.snapshot.value.speed, 0.001f)
    }

    @Test fun interruptionRestoresOnceAndResetsTheMeasurementWindow() {
        pace.update(1f, -240, 0)
        assertEquals(1.01f, pace.update(1f, -230, 700))
        assertEquals(1f, pace.reset(1.01f))
        assertNull(pace.reset(1f))
        assertNull(pace.update(1f, -230, 2200))
        assertEquals(1.01f, pace.update(1f, -220, 2900))
        assertEquals(1f, pace.update(1.01f, null, 3600))
    }
}
