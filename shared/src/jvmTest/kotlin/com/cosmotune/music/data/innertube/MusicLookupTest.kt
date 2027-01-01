package com.cosmotune.music.data.innertube

import kotlin.test.*
import kotlinx.coroutines.*

class MusicLookupTest {
    @Test fun aWorkingSignedInRequestNeedsNoSecondLookup() = runBlocking {
        var calls = 0
        assertEquals("music", firstPlayableMusic(this, 50, { "music" }, { calls++; "other" }))
        assertEquals(0, calls)
    }

    @Test fun anAccountMissDoesNotSleepBeforeFallback() = runBlocking {
        val result = withTimeout(1_500) {
            firstPlayableMusic<String>(this, 10_000, { null }, { "ok" })
        }
        assertEquals("ok", result)
    }

    @Test fun aStalledRequestCannotBlockPlayableAudioAndIsCancelled() = runBlocking {
        val stopped = CompletableDeferred<Unit>()
        val result = withTimeout(2_000) {
            firstPlayableMusic<String>(this, 20, {
                try { awaitCancellation() } finally { stopped.complete(Unit) }
            }, { "ok" })
        }
        assertEquals("ok", result)
        assertTrue(stopped.isCompleted)
    }

    @Test fun aFastMissKeepsThePendingAccountRequestAlive() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val result = withTimeout(2_000) {
            firstPlayableMusic<String>(this, 20, { release.await(); "music" }, { release.complete(Unit); null })
        }
        assertEquals("music", result)
    }

    @Test fun aSessionChangeCancelsBothLookups() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var stopped = 0
        val task = launch {
            firstPlayableMusic<String>(this@runBlocking, 10,
                { try { awaitCancellation() } finally { stopped++ } },
                { try { started.complete(Unit); awaitCancellation() } finally { stopped++ } })
        }
        withTimeout(2_000) { started.await() }
        task.cancelAndJoin()
        yield()
        assertEquals(2, stopped)
    }

    @Test fun failedAccountStartsPauseOnlyUntilRecoveryOrAccountChange() {
        var time = 100L
        val policy = MusicAccountStarts { time }
        repeat(3) { policy.record(false) }
        assertFalse(policy.available())
        time += 30 * 60_000
        assertTrue(policy.available())
        repeat(2) { policy.record(false) }
        policy.record(true)
        policy.record(false)
        assertTrue(policy.available())
        repeat(2) { policy.record(false) }
        policy.reset()
        assertTrue(policy.available())
    }
}
