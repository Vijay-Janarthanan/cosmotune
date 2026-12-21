package com.cosmotune.ui.watch

import com.cosmotune.watch.ContinueItem
import com.cosmotune.watch.WatchGenre
import com.cosmotune.watch.WatchKind
import com.cosmotune.watch.WatchLanguage
import com.cosmotune.watch.WatchQuery
import com.cosmotune.watch.model.Episode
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
