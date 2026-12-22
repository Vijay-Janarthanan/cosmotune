package com.cosmotune.ui.watch

import com.cosmotune.watch.ContinueItem
import com.cosmotune.watch.GuideRow
import com.cosmotune.watch.NextUp
import com.cosmotune.watch.WatchStreamFilter
import com.cosmotune.watch.WatchGenre
import com.cosmotune.watch.WatchKind
import com.cosmotune.watch.WatchLanguage
import com.cosmotune.watch.WatchQuery
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.EpgProgramme
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamProtocol
import com.cosmotune.watch.model.StreamSource
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProgress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class WatchDiscoveryUiTest {
    @Test fun onlyUnstartedPlayableFeaturesOpenTheSourcePicker() {
        val episode = Episode(WatchKey.tmdbEpisode(4, 2, 1), WatchKey.tmdbSeries(4), 2, 1, "Harbour")
        val next = NextUp(episode, null, resume = false)
        assertEquals(FeatureAction.SOURCES, featuredAction(TitleType.FILM, false, null))
        assertEquals(FeatureAction.RESUME, featuredAction(TitleType.FILM, true, null))
        assertEquals(FeatureAction.EPISODES, featuredAction(TitleType.SERIES, false, null))
        assertEquals(FeatureAction.EPISODES, featuredAction(TitleType.SERIES, false, next.copy(upcoming = true)))
        assertEquals(FeatureAction.SOURCES, featuredAction(TitleType.SERIES, false, next))
        assertEquals(FeatureAction.RESUME, featuredAction(TitleType.SERIES, false, next.copy(resume = true)))
        assertEquals(FeatureAction.REPLAY, featuredAction(TitleType.SERIES, false, next.copy(watchAgain = true)))
    }

    @Test fun theGuideUsesRealBoundariesAndPreservesGapsAndFutureProgrammes() {
        val channel = Channel(WatchKey.channel("test", "stream"), "test", "Station")
        val a = EpgProgramme("stream", 100, 200, "First")
        val b = EpgProgramme("stream", 300, 400, "Second")
        val row = GuideRow(channel, listOf(b, a.copy(startMs = 250, stopMs = 250), a))
        assertEquals(a, row.nowAndNext(100).now)
        assertEquals(b, row.nowAndNext(125).next)
        assertEquals(null, row.nowAndNext(200).now)
        assertEquals(b, row.nowAndNext(200).next)
        assertEquals(b, row.nowAndNext(300).now)
        assertEquals(null, row.nowAndNext(400).next)
    }

    @Test fun matchingCountsAndOfferTextOnlyUseReportedStreamData() {
        val source = StreamSource("home", "Home media", "Home")
        val copy = Stream(source, "1080p", url = "file:///video", protocol = StreamProtocol.LOCAL_FILE,
            height = 1080, sizeBytes = 2L shl 30, audioLanguages = listOf("ta"))
        val copies = listOf(copy, copy.copy(height = 2160, audioLanguages = listOf("en")))
        val filter = WatchStreamFilter(audioLanguage = "Tamil", quality = "4K")
        assertEquals(mapOf("1080p" to 1, "4K" to 0), filter.qualityCounts(copies))
        assertEquals(emptyList(), filter.applyTo(copies))
        assertEquals("Tamil · 2.0 GB", sourceHeadline(copy, includeQuality = false))
        assertEquals("1080p · Tamil · 2.0 GB", sourceHeadline(copy, includeQuality = true))
        assertEquals("Audio unknown", sourceHeadline(copy.copy(sizeBytes = null, audioLanguages = emptyList()), false))
    }

    @Test fun stageProtectsBlackLetteringWithoutWashingOutColouredLogos() {
        fun ink(vararg pixels: Int) = stageInk(com.cosmotune.music.ui.graphics.imageBitmapOf(pixels, pixels.size, 1))
        assertEquals(StageInk.LIGHT, ink(0, 0xff000000.toInt(), 0xff202020.toInt(), 0))
        assertEquals(StageInk.ORIGINAL, ink(0, 0xffff4500.toInt(), 0xffffffff.toInt(), 0))
        assertEquals(StageInk.TEXT, ink(0, 0, 0))
        assertEquals(StageInk.TEXT, ink(0xff101010.toInt(), 0xff020202.toInt()))
    }

    @Test fun plexBrowserFallbackIsOnlyForFailedFreeLookupsWithNoPlayableCopy() {
        val failure = setOf(com.cosmotune.watch.plugin.BuiltInPlugins.PLEX)
        assertEquals("https://watch.plex.tv/search?q=One%20%26%20Two", plexSearchFallback("One & Two", failure, false))
        assertEquals(null, plexSearchFallback("Film", failure, true))
        assertEquals(null, plexSearchFallback("Film", setOf("my-personal-library"), false))
    }

    @Test fun browseAndSearchAreIndependentAndScopedToTheActiveViewerAndProviders() {
        val repository = Any()
        fun memory(kind: WatchKind? = null, viewer: String = "one", source: String = "movies", revision: Long = 1) =
            WatchSearchMemory.of(repository, viewer, listOf(source), revision, kind)
        val search = memory().apply { text.value = "harbour" }
        val browse = memory(WatchKind.ALL).apply {
            kind.value = WatchKind.FILMS
            language.value = WatchLanguage.TAMIL
            genre.value = WatchGenre.DRAMA
        }
        val query = WatchQuery(kind = browse.kind.value, language = browse.language.value, genre = browse.genre.value)
        val grid = browse.grid(query)
        assertEquals("", browse.text.value)
        assertEquals("harbour", memory().text.value)
        assertSame(search, memory())
        assertSame(browse, memory(WatchKind.ALL))
        assertSame(grid, memory(WatchKind.ALL).grid(query))
        assertNotSame(grid, browse.grid(query.copy(kind = WatchKind.SERIES)))
        assertEquals(WatchKind.SERIES, memory(WatchKind.SERIES).kind.value)
        assertEquals("", memory(viewer = "two").text.value)
        val changed = memory(source = "new")
        assertNotSame(search, changed)
        assertNotSame(changed, memory(source = "new", revision = 2))
    }

    @Test fun missingProviderFieldsNeverInventScoresDurationsOrEpisodeNames() {
        val film = TitleSummary(WatchKey.tmdbFilm(3), TitleType.FILM, "Film", rating = Double.NaN, runtimeMin = 0)
        assertEquals("Film", stageLine(film, wide = true))
        val full = film.copy(year = 2020, runtimeMin = 112, originalLanguage = "ta", genres = listOf("Drama", "Comedy"))
        assertEquals("2020 · Film · Tamil", posterLine(full))
        assertEquals(listOf("2020", "1h 52m", "Tamil", "Drama", "Comedy"), stageLine(full, wide = true).split("·").map { it.trim() })
        assertFalse(stageLine(full, wide = false).contains("Drama"))
        val series = TitleSummary(WatchKey.tmdbSeries(4), TitleType.SERIES, "Series", runtimeMin = 48)
        assertEquals("S2 E1", stageLine(series, wide = false, episode = "S2 E1"))
        val episode = Episode(WatchKey.tmdbEpisode(4, 2, 1), series.key, 2, 1, "")
        val progress = WatchProgress(episode.key, 5_000, 0, 1, series, "High water")
        assertEquals("S2 E1 · High water", resumeLine(ContinueItem(progress, series, episode)))
        assertEquals("S2 E1", resumeLine(ContinueItem(progress.copy(episodeName = null), series, episode)))
    }
}
