package com.cosmotune.providers

import kotlin.test.*
import kotlinx.serialization.json.*

class ProviderTrackRequestTest {
    private fun row(provider: String, quality: String, id: String = "qobuz:81402367", native: String = "81402367") =
        requireNotNull(ProviderCatalogue.track(provider, buildJsonObject {
            put("provider_id", provider)
            put("id", id)
            put(provider.removeSuffix("-web") + "_id", native)
            put("name", "Aria")
            put("audio_quality", quality)
        }))

    @Test fun libraryIdsStayQualifiedWhileRequestsUseNativeIds() {
        for (name in listOf("qobuz-web", "tidal-web", "deezer")) {
            val id = name.removeSuffix("-web") + ":81402367"
            val track = row(name, "24bit", id)
            assertTrue(track.song().videoId.endsWith("::$id"))
            assertTrue(ProviderTrackRequest.sameId(name, "81402367", track))
            assertFalse(ProviderTrackRequest.sameId(name, "81402367", row(name, "24bit", id, "1")))
            assertEquals("81402367", ProviderTrackRequest.nativeId(name, id))
            assertEquals("81402367", ProviderTrackRequest.nativeId(name, "81402367"))
        }
        for (other in listOf("tidal:123", "qobuz:abc", "qobuz:123:4", "qobuz:1/2", "qobuz:0")) {
            assertEquals(other, ProviderTrackRequest.nativeId("qobuz-web", other))
        }
        assertEquals("qobuz:123", ProviderTrackRequest.nativeId("custom", "qobuz:123"))
    }

    @Test fun packageDepthLabelsSurviveConversionWithoutPromotingLossyOrImmersiveAudio() {
        for ((provider, label) in listOf("qobuz-web" to "24bit/96kHz", "tidal-web" to "24bit", "apple-music" to "24-bit")) {
            val song = row(provider, label).song()
            assertEquals("LOSSLESS", song.sourceQuality)
            assertTrue(song.sourceHiRes)
        }
        for (label in listOf("FLAC", "16bit/44.1kHz")) {
            val song = row("deezer", label).song()
            assertEquals("LOSSLESS", song.sourceQuality)
            assertFalse(song.sourceHiRes)
        }
        for (label in listOf("AAC 24-bit", "MP3 192kbps", "24 kbps", "Atmos", "124bit", "24 bitrate")) {
            assertFalse(row("qobuz-web", label).song().sourceHiRes)
        }
        assertFalse(row("custom", "24bit").song().sourceHiRes)
    }

    @Test fun maximumQualityUnlessTheExactRecordingIsExplicitlyCdOnly() {
        val options = listOf("HI_RES", "LOSSLESS", "HI_RES_LOSSLESS").map { ProviderQuality(it, it, kind = "lossless") }
        val best = ProviderAudioQuality.choose(options, lossless = true)
        assertEquals("HI_RES_LOSSLESS", best)
        fun choose(label: String, key: String, available: List<ProviderQuality> = options) =
            ProviderTrackRequest.quality("qobuz-web", best, available, buildJsonObject { put(key, row("qobuz-web", label).raw) })
        for (key in listOf("web_metadata", "host_track")) {
            assertEquals("LOSSLESS", choose("16bit/44.1kHz", key))
            assertEquals(best, choose("24bit/96kHz", key))
            assertEquals(best, choose("FLAC", key))
            assertEquals(best, choose("16bit/44.1kHz", key, options.filter { it.id != "LOSSLESS" }))
        }
    }
}
