package com.cosmotune.music.playback.recovery

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AudioDeliveryTest {
    @Test fun outputClockCanLie() {
        val watch = AudioDelivery()
        val ok = AudioDelivery.Action.Continue
        for (i in 1L..30L) assertEquals(ok, watch.sample("song", true, i*1000, i, i*1000))
        assertEquals(AudioDelivery.Action.Reopen(30_000), watch.sample("song", true, 42_000, 30, 42_000))
        assertEquals(ok, watch.sample("song", true, 30_000, 30, 43_000))
        assertEquals(AudioDelivery.Action.Stop, watch.sample("song", true, 43_000, 30, 56_000))
        assertTrue(AudioDelivery.shortEnd(30_000_000, 240_000_000))
        assertFalse(AudioDelivery.shortEnd(239_000_000, 240_000_000))
        assertFalse(AudioDelivery.shortEnd(30_000_000, null))
    }

    @Test fun earlyEndSharesTheSameRetryBudget() {
        val watch = AudioDelivery()
        watch.sample("song", true, 30_000, 100, 30_000)
        assertEquals(AudioDelivery.Action.Continue, watch.ended("other", 30_000, 240_000))
        assertEquals(AudioDelivery.Action.Reopen(30_000), watch.ended("song", 30_000, 240_000))
        assertEquals(AudioDelivery.Action.Stop, watch.ended("song", 30_000, 240_000))
        assertEquals(AudioDelivery.Action.Continue, watch.ended("song", 239_000, 240_000))
    }

    @Test fun aFinalClockJumpCannotCompleteAStalledListen() {
        val watch = AudioDelivery()
        watch.sample("song", true, 30_000, 100, 30_000)
        assertEquals(AudioDelivery.Action.Reopen(30_000), watch.ended("song", 240_000, 240_000, 100))
        watch.sample("song", true, 227_000, 200, 235_000)
        assertEquals(AudioDelivery.Action.Continue, watch.ended("song", 240_000, 240_000, 209))
        assertEquals(0, AudioDelivery.acceptedFrames(0, 4096, 8))
        assertEquals(0, AudioDelivery.acceptedFrames(-1, 4096, 8))
        assertEquals(120, AudioDelivery.acceptedFrames(961, 4096, 8))
        assertEquals(512, AudioDelivery.acceptedFrames(4096, 4096, 8))
    }

    @Test fun silentFramesPausedRemoteAndNewTracksAreHealthy() {
        val watch = AudioDelivery()
        val ok = AudioDelivery.Action.Continue
        assertEquals(ok, watch.sample("song", true, 1000, 1, 1000))
        assertEquals(ok, watch.sample("song", true, 20_000, 2, 20_000))
        assertEquals(ok, watch.sample("song", false, 40_000, 2, 40_000))
        assertEquals(ok, watch.sample("song", true, 41_000, 2, 41_000))
        assertEquals(ok, watch.sample("next", true, 0, 2, 60_000))
    }
}
