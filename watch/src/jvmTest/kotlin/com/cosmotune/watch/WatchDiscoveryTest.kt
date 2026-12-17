package com.cosmotune.watch

import com.cosmotune.watch.model.*
import kotlin.test.*

class WatchDiscoveryTest {
    private fun film(id: Int, name: String, language: String = "ta", genres: List<String> = listOf("Drama")) =
        TitleSummary(WatchKey.tmdbFilm(id), TitleType.FILM, name, genres = genres,
            ids = ExternalIds(imdb = "tt$id"), originalLanguage = language)

    @Test fun localPicksUseThisViewersHistoryAndExcludeSavedFeaturedAndDuplicateEditions() {
        val seen = film(1, "River")
        val saved = film(2, "Moon")
        val similar = film(3, "Harbour")
        val related = film(4, "Road", "en")
        val featured = film(5, "Bridge")
        val items = listOf(related, seen.copy(key = WatchKey.film("imdb", "tt1")), saved, similar, featured,
            film(6, "Other", "en", listOf("Sport")), similar)
        val rows = listOf(HomeRow("popular", "Popular", items))
        val watched = WatchProgress(seen.key, 0, 0, 1, seen, watched = true)
        val picks = WatchDiscovery.picks(rows, listOf(watched), listOf(MyListEntry(saved.key, 1, saved)), featured)
        assertEquals(listOf(similar, related), picks?.items)
        assertNull(WatchDiscovery.picks(rows, emptyList(), emptyList(), null))
    }

    @Test fun relatedFallbackSkipsKnownAliasesAndRanksBySharedGenres() {
        val shown = film(1, "Moon", genres = listOf("Drama", "Comedy"))
        val alias = shown.copy(key = WatchKey.film("imdb", "tt1"))
        val closer = film(3, "Sun", genres = listOf("Comedy", "Drama"))
        val another = film(4, "Stars")
        val inputs = sequenceOf(another, alias, closer, film(5, "Unrelated", genres = listOf("Sport")))
        assertEquals(listOf(closer, another), WatchDiscovery.related(shown, inputs))
    }

    @Test fun instantResultsRespectFiltersAndLeaveLiveAndScopedQueriesToProviders() {
        val a = film(1, "Blue Moon")
        val b = film(2, "Moon")
        val pool = sequenceOf(a, b, a, film(3, "Moon", "en"))
        val q = WatchQuery("moon", language = WatchLanguage.TAMIL)
        assertEquals(listOf(b, a), WatchDiscovery.instant(q, pool, 2026))
        assertTrue(WatchDiscovery.instant(q.copy(kind = WatchKind.LIVE), pool, 2026).isEmpty())
        assertTrue(WatchDiscovery.instant(q.copy(sources = setOf("other")), pool, 2026).isEmpty())
    }
}
