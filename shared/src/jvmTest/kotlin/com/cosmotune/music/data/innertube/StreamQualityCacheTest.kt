package com.cosmotune.music.data.innertube

import kotlinx.coroutines.runBlocking
import kotlin.test.*

class StreamQualityCacheTest {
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
