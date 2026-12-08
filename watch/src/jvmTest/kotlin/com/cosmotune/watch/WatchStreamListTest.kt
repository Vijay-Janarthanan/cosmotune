package com.cosmotune.watch

import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamProtocol
import com.cosmotune.watch.model.StreamSource
import com.cosmotune.watch.plugins.StreamGuess
import kotlin.test.Test
import kotlin.test.assertEquals

class WatchStreamListTest {
    @Test fun pictureLabelsRequireAResolutionAndKeepSdHeightsDistinct() {
        assertEquals(null, StreamGuess.height("film 2480pbitrate 2000kbps"))
        assertEquals(480, StreamGuess.height("Film_480p_HDTV.mkv"))
        assertEquals(1440, StreamGuess.height("1440p60 HEVC"))
        assertEquals(1080, StreamGuess.height("AVC · 1920×1080"))
        val low = stream("a", 360)
        val high = stream("b", 480)
        assertEquals(listOf("360p", "480p"), WatchStreamFilter.qualities(listOf(low, high)))
        assertEquals(listOf(high), WatchStreamFilter(quality = "480p").applyTo(listOf(low, high)))
    }
    @Test fun filteringKeepsRankAndUsesProviderIdentity() {
        val first = stream("a", 1080)
        val second = stream("b", 1080)
        val third = stream("a", 720)
        val unknown = stream("b", null)
        val streams = listOf(first, second, third, unknown)
        assertEquals(listOf("1080p", "720p", "Unknown"), WatchStreamFilter.qualities(streams))
        assertEquals(listOf(first, second), WatchStreamFilter(quality = "1080p").applyTo(streams))
        assertEquals(listOf(first, third), WatchStreamFilter(providerId = "a").applyTo(streams))
        assertEquals(listOf(second), WatchStreamFilter("1080p", "b").applyTo(streams))
        assertEquals(emptyList(), WatchStreamFilter("720p", "b").applyTo(streams))
    }

    @Test fun metadataDistinguishesStreamDurationTitleRuntimeAndLive() {
        val source = stream("a", 1080)
        assertEquals("Size unknown · Duration unknown", source.watchMetadata())
        assertEquals("Size unknown · Title runtime 90 min", source.watchMetadata(titleRuntimeMin = 90))
        val measured = source.copy(sizeBytes = 1_610_612_736L, durationMs = 3_723_000L)
        assertEquals("1.5 GB · 1:02:03", measured.watchMetadata(titleRuntimeMin = 90))
        assertEquals("1.5 GB · 1:02:04", measured.watchMetadata(playingDurationMs = 3_724_000L))
        assertEquals("1.5 GB · Live", measured.copy(isLive = true).watchMetadata())
        val rich = measured.copy(hdr = "DV", videoCodec = "hevc", audioChannels = "5.1")
        assertEquals("1.5 GB · 1:02:03 · DV · HEVC · 5.1", rich.watchMetadata())
        assertEquals("1.5 GB · 1:02:03 · HEVC · 5.1", rich.copy(label = "2160p DV").watchMetadata(), "what the label already says is not said twice")
    }

    private fun stream(provider: String, height: Int?) = Stream(
        StreamSource(provider, "Provider", "P"), "Copy", url = "https://example.test/copy", protocol = StreamProtocol.PROGRESSIVE, height = height,
    )
}
