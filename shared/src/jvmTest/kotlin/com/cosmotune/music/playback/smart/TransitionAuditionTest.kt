package com.cosmotune.music.playback.smart

import kotlin.test.*

class TransitionAuditionTest {
    @Test fun orderedPairOnlyAndConstantPower() {
        val join = TransitionAudition.Join("a", "b")
        val earlier = TransitionAudition.Edit(join, TransitionAudition.Choice.EARLIER)
        assertTrue(earlier.plan(234_000, 240_000).shouldStart)
        assertFalse(earlier.copy(choice = TransitionAudition.Choice.LATER).plan(234_000, 240_000).shouldStart)
        assertFalse(earlier.copy(choice = TransitionAudition.Choice.CUT).plan(240_000, 240_000).shouldStart)
        for (i in 0L..9000L step 100) {
            val a = earlier.outgoingGain(i)
            val b = earlier.incomingGain(i)
            assertEquals(1f, a*a + b*b, .001f)
        }
        TransitionAudition.choose(join, earlier.choice)
        assertNull(TransitionAudition.forPair("b", "a"))
        assertEquals(earlier, TransitionAudition.forPair("a", "b"))
        TransitionAudition.movedTo("a", "c")
        assertNull(TransitionAudition.forPair("a", "b"))
        assertFalse(TransitionAudition.Join("podio:episode:a", "b").valid)
    }
}
