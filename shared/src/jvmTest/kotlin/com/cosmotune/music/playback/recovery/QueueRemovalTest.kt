package com.cosmotune.music.playback.recovery

import kotlin.test.*

class QueueRemovalTest {
    @Test fun clearJustOnceAfterRemovingLastPausedEpisode() {
        assertFalse(confirmedQueueRemoval(true, 1, "episode", false, true))
        assertFalse(confirmedQueueRemoval(true, 1, null, false, true))
        assertFalse(confirmedQueueRemoval(true, 0, null, true, true))
        assertFalse(confirmedQueueRemoval(false, 0, null, false, true))
        assertTrue(confirmedQueueRemoval(true, 0, null, false, true))
        assertFalse(confirmedQueueRemoval(true, 0, null, false, false))
    }
}
