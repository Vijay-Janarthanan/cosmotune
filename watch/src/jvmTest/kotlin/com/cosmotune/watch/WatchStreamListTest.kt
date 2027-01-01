package com.cosmotune.watch

import com.cosmotune.watch.model.AudioTrack
import com.cosmotune.watch.model.Container
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamProtocol
import com.cosmotune.watch.model.StreamSource
import com.cosmotune.watch.model.Subtitle
import com.cosmotune.watch.plugins.StreamGuess
import kotlin.test.Test
import kotlin.test.assertEquals

class WatchStreamListTest {
    @Test fun viewerPreferencesNeverInventMissingAudioOrUnknownResolutions() {
        val a = stream("one", 720).copy(audioLanguages = listOf("ta-IN"), defaultSubtitleLanguage = "eng")
        val b = a.copy(source = stream("two", 1080).source, height = 1080)
        val saved = WatchSourcePreferences("Tamil", 1080, "English", listOf("two", "one"))
        val choices = listOf(a, b, a.copy(height = 2160), a.copy(height = null))
        assertEquals(listOf(b, a), saved.filter().applyTo(choices))
        assertEquals(listOf(b, a) + choices.drop(2), saved.prioritize(choices))
        assertEquals(emptyList(), saved.filter().applyTo(listOf(a.copy(audioLanguages = listOf("en")))))
        assertEquals(choices, WatchStreamFilter().applyTo(choices))
        assertEquals(saved, saved.filter().preferences())
    }
    @Test fun qualityMenuCountsKeepOtherFiltersAndIncludeUnlabelledStreams() {
        val tamil = stream("home", 2160).copy(audioLanguages = listOf("ta-IN", "en"), sizeBytes = 900L)
        val unknown = tamil.copy(height = null)
        val streams = listOf(tamil, tamil.copy(height = 1080), unknown, stream("other", 1080),
            tamil.copy(audioLanguages = listOf("English")), tamil.copy(sizeBytes = 5L shl 30))
        val filter = WatchStreamFilter("1080p", "home", audioLanguage = "Tamil", under4GB = true)
        val counts = filter.qualityCounts(streams)
        assertEquals(linkedMapOf("4K" to 1, "1080p" to 1, "Unknown" to 1), counts)
        assertEquals(filter.copy(quality = null).applyTo(streams).size, counts.values.sum())
        assertEquals(listOf("4K", "1080p", "Unknown"), counts.keys.toList())
        assertEquals(0, filter.copy(audioLanguage = "Hindi").qualityCounts(streams).values.sum())
        assertEquals(emptyMap(), filter.qualityCounts(emptyList()))
    }

    @Test fun eachQualityCountMatchesWhatSelectingThatOptionWillShow() {
        val streams = listOf(stream("a", 720), stream("a", 720), stream("b", 1080), stream("b", null))
        val filter = WatchStreamFilter(quality = "1080p", providerId = "a", sort = WatchStreamSort.QUALITY)
        val counts = filter.qualityCounts(streams)
        assertEquals(mapOf("720p" to 2, "1080p" to 0, "Unknown" to 0), counts)
        counts.forEach { (label, count) -> assertEquals(filter.copy(quality = label).applyTo(streams).size, count) }
    }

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

    @Test fun audioAndSubtitlesUseTheCopiesOwnTrackMetadata() {
        val multi = stream("a", 1080).copy(
            audioLanguages = listOf("ta-IN", "tam", "und"),
            audioTracks = listOf(AudioTrack("1", "en_US", "English", channels = 2)),
            subtitles = listOf(Subtitle("cc", language = "eng", label = "English")),
            defaultSubtitleLanguage = "en-GB", sizeBytes = (4L shl 30) - 1,
        )
        val large = multi.copy(sizeBytes = 4L shl 30)
        val unknown = stream("b", null).copy(audioLanguages = listOf("und", ""), sizeBytes = 0)
        val copies = listOf(multi, large, unknown)
        assertEquals(listOf("Tamil", "English"), WatchStreamFilter.audioLanguages(copies))
        assertEquals(listOf("English"), WatchStreamFilter.subtitleLanguages(copies))
        assertEquals("Tamil + English · Stereo", multi.watchAudio)
        assertEquals("Audio unknown", unknown.watchAudio)
        val filter = WatchStreamFilter("1080p", "a", audioLanguage = "Tamil", subtitleLanguage = "en", under4GB = true)
        assertEquals(listOf(multi), filter.applyTo(copies))
        assertEquals(emptyList(), filter.copy(subtitleLanguage = "Tamil").applyTo(copies))
        assertEquals(listOf(multi), WatchStreamFilter(under4GB = true).applyTo(copies))
    }

    @Test fun stableSortKeepsResolverTiesAndLeavesUnknownMetadataLast() {
        val unknown = stream("a", null)
        val first = stream("b", 720).copy(sizeBytes = 2048)
        val second = stream("c", 720).copy(sizeBytes = 512)
        val uhd = stream("b", 2160).copy(sizeBytes = 2048, container = Container.MKV, hdr = "HDR10", videoCodec = "hevc")
        val streams = listOf(unknown, first, second, uhd)
        assertEquals(streams, WatchStreamFilter().applyTo(streams))
        assertEquals(listOf(uhd, first, second, unknown), WatchStreamFilter(sort = WatchStreamSort.QUALITY).applyTo(streams))
        assertEquals(listOf(second, first, uhd, unknown), WatchStreamFilter(sort = WatchStreamSort.SIZE).applyTo(streams))
        assertEquals("4K UHD", uhd.watchQuality)
        assertEquals("2160p · HDR10 · HEVC · MKV", uhd.watchVideo)
        assertEquals("Size unknown", unknown.watchSize)
        assertEquals("Not reported", unknown.watchVideo)
    }

    private fun stream(provider: String, height: Int?) = Stream(
        StreamSource(provider, "Provider", "P"), "Copy", url = "https://example.test/copy", protocol = StreamProtocol.PROGRESSIVE, height = height,
    )
}
