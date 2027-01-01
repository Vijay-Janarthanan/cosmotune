package com.cosmotune.audio

import kotlinx.coroutines.*
import kotlin.test.*

class PlaybackRaceTest {
    @Test fun aMatchedHighResolutionStreamSurvivesSlowPreparation() = runBlocking {
        val matched = CompletableDeferred<Unit>()
        val start = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val ready = startPlaybackRace<Int>(this, listOf({ 0 }), listOf(
            { start.await(); matched.await(); 16 },
            { reportPlaybackMatch(true); matched.complete(Unit); release.await(); 24 }
        ), final = { it >= 16 }, losslessDepth = { it })!!
        assertEquals(0, ready.first)
        start.complete(Unit)
        matched.await()
        delay(650)
        release.complete(Unit)
        assertEquals(24, ready.upgrade?.await())
    }

    @Test fun noInventedHiResAndNoLostCdFallbackIfTheMatchedServiceFails() = runBlocking {
        for (offer in listOf(16, null)) {
            val gate = CompletableDeferred<Unit>()
            val ready = startPlaybackRace<Int>(this, listOf({ 0 }), listOf(
                { gate.await(); 16 },
                { reportPlaybackMatch(true); gate.await(); delay(5); offer }
            ), final = { it >= 16 }, losslessDepth = { it })!!
            gate.complete(Unit)
            assertEquals(16, ready.upgrade?.await())
        }
    }

    @Test fun aCdStreamCanStartAndStillUpgradeToAnInFlight24BitRecording() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val ready = startPlaybackRace<Int>(this, emptyList(), listOf({ 16 }, { gate.await(); 24 }),
            final = { it >= 16 }, losslessDepth = { it })!!
        assertEquals(16, ready.first)
        gate.complete(Unit)
        assertEquals(24, ready.upgrade?.await())
    }

    @Test fun aSecondCdOfferCannotDisplaceThePlayingCdStream() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val ready = startPlaybackRace<Int>(this, emptyList(), listOf({ 16 }, { gate.await(); 16 }),
            final = { it >= 16 }, losslessDepth = { it })!!
        gate.complete(Unit)
        assertNull(ready.upgrade?.await())
    }

    @Test fun aNearSimultaneous24BitOfferWinsWithoutHoldingUpTheStarter() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val ready = startPlaybackRace<Int>(this, listOf({ 0 }),
            listOf({ started.await(); 16 }, { started.await(); delay(25); 24 }),
            final = { it > 0 }, losslessDepth = { it })!!
        assertEquals(0, ready.first)
        started.complete(Unit)
        assertEquals(24, ready.upgrade?.await())
    }

    @Test fun aStalledHiResProviderCannotHoldTheCdUpgrade() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val ready = startPlaybackRace<Int>(this, listOf({ 0 }), listOf(
            { started.await(); 16 }, { try { awaitCancellation() } finally { cancelled.complete(Unit) } }
        ), final = { it > 0 }, losslessDepth = { it })!!
        started.complete(Unit)
        assertEquals(16, withTimeout(2_000) { ready.upgrade?.await() })
        withTimeout(1_000) { cancelled.await() }
    }

    @Test fun startsBeforeLosslessAndDoesNotRestartItsRequest() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        var requests = 0
        val answer = withTimeout(1500) {
            startPlaybackRace(this@runBlocking, listOf({ "Jio" }), listOf({
                requests++; gate.await(); "FLAC"
            }), { it == "FLAC" })
        }!!
        assertEquals("Jio", answer.first)
        gate.complete(Unit)
        assertEquals("FLAC", answer.upgrade?.await())
        assertEquals(1, requests)
    }

    @Test fun losslessFirstCancelsTheOtherRequest() = runBlocking {
        val cancelled = CompletableDeferred<Unit>()
        val ready = startPlaybackRace(this, listOf({ try { awaitCancellation() } finally { cancelled.complete(Unit) } }),
            listOf({ "FLAC" }), { it == "FLAC" })!!
        assertEquals("FLAC", ready.first)
        assertNull(ready.upgrade)
        withTimeout(1500) { cancelled.await() }
    }

    @Test fun skipsErrorsAndStopsUnusedDownloads() = runBlocking {
        val cancelled = CompletableDeferred<Unit>()
        val ready = startPlaybackRace(this, listOf({ error("absent") }, { "YT" }),
            listOf({ try { awaitCancellation() } finally { cancelled.complete(Unit) } }), { it == "FLAC" })!!
        assertEquals("YT", ready.first)
        ready.upgrade!!.cancelAndJoin()
        withTimeout(1500) { cancelled.await() }
    }

    @Test fun forwardsAlreadyCompletedUpgradeAndIgnoresMisses() = runBlocking {
        val ready = startPlaybackRace(this, listOf({ "YT" }), listOf({ null }, { "FLAC" }), { it == "FLAC" })!!
        assertTrue(ready.first == "FLAC" || ready.upgrade?.await() == "FLAC")
        assertNull(startPlaybackRace<String>(this, listOf({ null }), listOf({ null }), { true }))
    }
}
