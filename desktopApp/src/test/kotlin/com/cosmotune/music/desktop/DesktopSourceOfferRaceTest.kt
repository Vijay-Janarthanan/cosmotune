package com.cosmotune.music.desktop

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopSourceOfferRaceTest {
    private val aac = DesktopStream("fixture:aac", DesktopStreamFormat(codec = "aac", kbps = 320))
    private val flac = DesktopStream("fixture:flac", DesktopStreamFormat(codec = "flac", bitDepth = 24, sampleRateHz = 48_000))
    private fun better(previous: DesktopStream?, next: DesktopStream) =
        if (previous?.format?.isLossless == true) previous else next

    @Test fun preloadedPlaybackKeepsAnAlreadyMatched24BitRequest() = runBlocking {
        val matched = CompletableDeferred<Unit>()
        val cd = DesktopStream("fixture:cd", DesktopStreamFormat(codec = "flac", bitDepth = 16, sampleRateHz = 44_100))
        val result = awaitSourceOffer(listOf(
            { matched.await(); cd },
            {
                com.cosmotune.audio.reportPlaybackMatch(true)
                matched.complete(Unit)
                kotlinx.coroutines.delay(50)
                flac
            },
        ), 2_000, { previous, next -> if (previous == flac) previous else next }, upgrading = true) { it.format.isLossless }
        assertEquals(flac, result)
    }

    @Test fun anUnfinishedHiResRequestDoesNotHoldUpFirstAudio() = runBlocking {
        val matched = CompletableDeferred<Unit>()
        val result = withTimeout(2_000) {
            awaitSourceOffer(listOf(
                { matched.await(); aac },
                {
                    com.cosmotune.audio.reportPlaybackMatch(true)
                    matched.complete(Unit)
                    awaitCancellation()
                },
            ), 10_000, ::better) { true }
        }
        assertEquals(aac, result)
    }

    @Test fun losslessArrivesEvenWhenAnotherProviderNeverAnswers() = runBlocking {
        val aacReturned = CompletableDeferred<Unit>()
        val stalledCancelled = CompletableDeferred<Unit>()
        val result = withTimeout(2_000) {
            awaitSourceOffer(listOf(
                { aacReturned.complete(Unit); aac },
                { aacReturned.await(); flac },
                { try { awaitCancellation() } finally { stalledCancelled.complete(Unit) } },
            ), 10_000, ::better) { it.format.isLossless }
        }
        assertEquals(flac, result)
        assertTrue(stalledCancelled.isCompleted)
    }

    @Test fun aDeadlineKeepsAnOfferThatAlreadyCompleted() = runBlocking {
        assertEquals(aac, awaitSourceOffer(listOf({ aac }, { awaitCancellation() }), 50, ::better) { false })
    }

    @Test fun anEmptyLookupHasNoOffer() = runBlocking {
        assertNull(awaitSourceOffer(emptyList(), 100, ::better) { true })
    }
    @Test fun bestFirstKeepsCollectingAfterAUsableCopy() = runBlocking {
        val first = CompletableDeferred<Unit>()
        val result = awaitSourceOffer(listOf(
            { first.complete(Unit); aac },
            { first.await(); flac },
        ), 2_000, ::better) { false }
        assertEquals(flac, result)
    }

}
