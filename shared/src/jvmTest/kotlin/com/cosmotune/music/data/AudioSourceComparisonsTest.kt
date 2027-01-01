package com.cosmotune.music.data

import com.cosmotune.music.data.sources.*
import kotlin.test.*

class AudioSourceComparisonsTest {
    @Test fun anotherUpgradeDoesNotWaitForADeezerOutage() = kotlinx.coroutines.runBlocking {
        val target = TrackMatcher.Target("alternate upgrade", "performer")
        val ticket = AudioSourceComparisons.start(target, "deezer", "Deezer")
        AudioSourceComparisons.finish(ticket, AudioSourceComparisons.Status.SERVICE_UNAVAILABLE,
            httpStatus = 503, retryAtMs = System.currentTimeMillis() + 30_000)
        val result = kotlinx.coroutines.withTimeout(1_500L) {
            AudioSourceComparisons.upgradeWhenAvailable(target, listOf("deezer", "tidal"), { it }) { candidates ->
                assertEquals(listOf("tidal"), candidates)
                candidates.single()
            }
        }
        assertEquals("tidal", result)
    }

    @Test fun anUpgradeRetriesOnlyAfterTheServicesQuietPeriod() = kotlinx.coroutines.runBlocking {
        val target = TrackMatcher.Target("background recovery", "performer")
        val ticket = AudioSourceComparisons.start(target, "deezer", "Deezer")
        val resume = System.currentTimeMillis() + 120
        AudioSourceComparisons.finish(ticket, AudioSourceComparisons.Status.SERVICE_UNAVAILABLE,
            httpStatus = 503, retryAtMs = resume)
        var calls = 0
        val result = AudioSourceComparisons.upgradeWhenAvailable(target, listOf("deezer"), { it }) {
            calls++
            assertTrue(System.currentTimeMillis() >= resume)
            it.single()
        }
        assertEquals(1, calls)
        assertEquals("deezer", result)
    }

    @Test fun deferredUpgradesWaitOnlyForTheSameRecordingAndProvider() {
        val target = TrackMatcher.Target("late retry", "performer")
        val busy = AudioSourceComparisons.start(target, "sflx-deezer", "Deezer")
        AudioSourceComparisons.finish(busy, AudioSourceComparisons.Status.SERVICE_UNAVAILABLE,
            httpStatus = 503, retryAtMs = 40_000)
        fun waitFor(id: String, now: Long) = AudioSourceComparisons.upgradeWaitMs(target, id, now)
        assertEquals(29_000L, waitFor("sflx-deezer", 11_000L))
        assertEquals(0L, waitFor("sflx-qobuz-web", 11_000L))
        assertEquals(0L, waitFor("sflx-deezer", 50_000L))
        assertEquals(0L, AudioSourceComparisons.upgradeWaitMs(target.copy(title = "another"), "sflx-deezer", 11_000))
        val fresh = AudioSourceComparisons.start(target, "sflx-deezer", "Deezer")
        AudioSourceComparisons.finish(fresh, AudioSourceComparisons.Status.ACCESS_REQUIRED, httpStatus = 403)
        assertEquals(0L, waitFor("sflx-deezer", 11_000L))
    }

    @Test fun temporaryOutagesHaveAnAccurateWaitAndDoNotAskForSignIn() {
        val target = TrackMatcher.Target("cooldown", "Artist")
        val ticket = AudioSourceComparisons.start(target, "provider", "Provider")
        val busy = object : java.io.IOException("HTTP 503"), SourceRetry {
            override val retryAtMs = 91_000L
        }
        AudioSourceComparisons.failed(ticket, busy)
        val offer = AudioSourceComparisons.state.value.getValue(AudioSourceComparisons.key(target)).offers.single()
        assertEquals(AudioSourceComparisons.Status.SERVICE_UNAVAILABLE, offer.status)
        assertEquals(91_000L, offer.retryAtMs)
        assertTrue("90s" in AudioSourceComparisons.explanation(offer, null, false, 1000L))
        assertTrue("ended" in AudioSourceComparisons.explanation(offer, null, false, 91_000L))
    }

    @Test fun upstreamFailuresDoNotRecommendAnotherLogin() {
        val target = TrackMatcher.Target("upstream", "Artist")
        val ticket = AudioSourceComparisons.start(target, "source", "Provider")
        AudioSourceComparisons.failed(ticket, IllegalStateException("Provider could not resolve this recording (upstream_failure), HTTP 400"))
        val offer = AudioSourceComparisons.state.value.getValue(AudioSourceComparisons.key(target)).offers.single()
        assertEquals(AudioSourceComparisons.Status.SERVICE_UNAVAILABLE, offer.status)
        assertEquals(400, offer.httpStatus)
    }

    @Test fun accessFailureIsUsefulWithoutRetainingAnExceptionOrSecretUrl() {
        val target = TrackMatcher.Target("private-failure", "Artist")
        val ticket = AudioSourceComparisons.start(target, "source", "Provider")
        AudioSourceComparisons.failed(ticket, IllegalStateException("HTTP 403 https://private.example/token=secret"))
        AudioSourceComparisons.finish(ticket, AudioSourceComparisons.Status.NO_MATCH)
        val report = AudioSourceComparisons.state.value.getValue(AudioSourceComparisons.key(target))
        assertEquals(AudioSourceComparisons.Status.ACCESS_REQUIRED, report.offers.single().status)
        assertFalse(report.toString().contains("secret"))
    }

    @Test fun aLateLookupCannotOverwriteANewerAttemptForTheSameSource() {
        val target = TrackMatcher.Target("comparison-generation", "Artist")
        val old = AudioSourceComparisons.start(target, "source", "Provider")
        val fresh = AudioSourceComparisons.start(target, "source", "Provider")
        AudioSourceComparisons.finish(fresh, AudioSourceComparisons.Status.AVAILABLE, listOf(StreamFormat("flac", bitDepth = 24)))
        AudioSourceComparisons.finish(old, AudioSourceComparisons.Status.NO_MATCH)
        val offer = AudioSourceComparisons.state.value.getValue(AudioSourceComparisons.key(target)).offers.single()
        assertEquals(AudioSourceComparisons.Status.AVAILABLE, offer.status)
        assertEquals(24, offer.formats.single().bitDepth)
    }

    @Test fun reportsAreBoundedAndRecordingEditionsRemainSeparate() {
        repeat(30) { AudioSourceComparisons.start(TrackMatcher.Target("bounded-$it", "Artist"), "source", "Provider") }
        assertTrue(AudioSourceComparisons.state.value.size <= 12)
        val album = TrackMatcher.Target("Song", "Artist", album = "Original")
        assertNotEquals(AudioSourceComparisons.key(album), AudioSourceComparisons.key(album.copy(album = "Live")))
        assertNotEquals(AudioSourceComparisons.key(album), AudioSourceComparisons.key(album.copy(isExplicit = true)))
    }

    @Test fun losslessDepthAndRateWinButDifferentLossyCodecsAreNotRankedByBitrate() {
        assertTrue(StreamQualityPolicy.better(StreamFormat("flac", sampleRateHz = 96000, bitDepth = 24), StreamFormat("alac", sampleRateHz = 44100, bitDepth = 16)))
        assertFalse(StreamQualityPolicy.better(StreamFormat("flac", sampleRateHz = 44100, bitDepth = 16), StreamFormat("flac", sampleRateHz = 96000, bitDepth = 24)))
        assertTrue(StreamQualityPolicy.better(StreamFormat("aac", 320), StreamFormat("mp4", 128)))
        assertFalse(StreamQualityPolicy.better(StreamFormat("mp3", 320), StreamFormat("opus", 160)))
        assertFalse(NerdStats.isDolbyAtmosMime("audio/eac3"))
        assertTrue(NerdStats.isDolbyAtmosMime("audio/eac3-joc"))
    }
}
