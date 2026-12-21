package com.cosmotune.music.data.innertube

import kotlinx.coroutines.runBlocking
import kotlin.test.*

class StreamQualityCacheTest {
    @Test fun recentLinkIsRetiredBeforeItsDeclaredExpiry() {
        val request = StreamResolver.PlaybackRequest("expiring-track", 128, false)
        val now = 1_800_000_000_000L
        val stream = StreamResolver.Stream("https://example.org/song?expire=1800000061", 128, "audio/webm", null)
        try {
            StreamResolver.remember(request, stream)
            assertEquals(stream, StreamResolver.recentStream(request, now))
            assertNull(StreamResolver.recentStream(request, now + 1_000))
            assertNull(StreamResolver.recentStream(request, now), "An expired entry must be evicted")
        } finally {
            StreamResolver.forgetResolved(request.videoId)
        }
    }

    @Test fun movingBetweenNetworksAndPremiumModesRestoresTheMatchingSelection() = runBlocking {
        val id = "cache-test"
        val oldLimit = StreamResolver.maxKbps
        val oldPremium = StreamResolver.premiumAudio
        try {
            val profiles = listOf(96 to false, 256 to true, 256 to false)
            for ((index, profile) in profiles.withIndex()) {
                val (limit, premium) = profile
                StreamResolver.remember(StreamResolver.PlaybackRequest(id, limit, premium),
                    StreamResolver.Stream("https://example.org/$index", limit, "audio/webm", index.toDouble()))
            }
            for ((index, profile) in profiles.withIndex()) {
                StreamResolver.maxKbps = { profile.first }
                StreamResolver.premiumAudio = { profile.second }
                assertEquals("https://example.org/$index", StreamResolver.resolve(id))
                assertEquals(index.toDouble(), StreamResolver.loudnessDbFor(id))
            }
            StreamResolver.onSessionChanged()
            assertNull(StreamResolver.loudnessDbFor(id))
        } finally {
            StreamResolver.maxKbps = oldLimit
            StreamResolver.premiumAudio = oldPremium
            StreamResolver.forgetResolved(id)
        }
    }
}
