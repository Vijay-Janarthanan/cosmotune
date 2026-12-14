package com.cosmotune.ui

import com.cosmotune.ui.search.SearchSectionKind
import com.cosmotune.ui.search.searchTop
import com.cosmotune.ui.search.tileColumns
import com.cosmotune.ui.search.searchSections
import com.cosmotune.music.data.model.BrowseItem
import com.cosmotune.music.data.model.BrowseType
import com.cosmotune.music.data.model.SearchFilter
import com.cosmotune.music.data.model.SearchResult
import com.cosmotune.music.data.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What cannot be seen without a window, pinned by reading the source (there is no Compose UI test harness here and none is to be
 * added): the seam of the three entry switches (Search, Explore, a mood's page: upstream's parameter lists, each body the one new
 * call), the six call sites in the roots, the old Search screen's behaviour that the new one copied (the old screen itself is
 * gone), and the rules the new pages were written under.
 */
class SearchContractTest {
    private val dir = "sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/search"
    private fun search(name: String): String = SourceContract.read("$dir/$name.kt")

    // ---- the pure part: which sections a result page has ----

    private fun track(id: String) = SearchResult.Track(Song(videoId = id, title = id, artist = "a", thumbnailUrl = null))
    private fun browse(id: String, type: BrowseType) = SearchResult.Browse(BrowseItem(id, id, "", null, type))

    @Test fun allSplitsTheResultsIntoSongsArtistsAlbumsPlaylistsAndTheRestAndDropsEmptyOnes() {
        val rows = listOf(
            SearchResult.TopTrack(Song(videoId = "top", title = "top", artist = "a", thumbnailUrl = null)),
            track("t1"), browse("ar1", BrowseType.ARTIST), browse("al1", BrowseType.ALBUM), track("t2"),
            browse("pl1", BrowseType.PLAYLIST), browse("x", BrowseType.OTHER),
        )
        val sections = searchSections(rows, SearchFilter.ALL)
        assertEquals(
            listOf(SearchSectionKind.SONGS, SearchSectionKind.ARTISTS, SearchSectionKind.ALBUMS, SearchSectionKind.PLAYLISTS, SearchSectionKind.MORE),
            sections.map { it.kind },
        )
        assertEquals(2, sections.first().rows.size, "the promoted top track has its own tile: it is not among the songs")
        assertEquals(listOf(SearchSectionKind.ARTISTS), searchSections(listOf(browse("ar1", BrowseType.ARTIST)), SearchFilter.ALL).map { it.kind })
        assertTrue(searchSections(emptyList(), SearchFilter.ALL).isEmpty())
    }

    @Test fun aFilterShowsItsRowsAsOneSectionWithoutAHeading() {
        val rows = listOf(track("t1"), track("t2"), browse("ar1", BrowseType.ARTIST))
        for (filter in SearchFilter.entries.filter { it != SearchFilter.ALL }) {
            val sections = searchSections(rows, filter)
            assertEquals(1, sections.size)
            assertEquals(SearchSectionKind.PLAIN, sections.single().kind)
            assertEquals(null, sections.single().kind.title, "no heading")
            assertEquals(rows, sections.single().rows)
        }
    }

    @Test fun everySectionKindButThePlainOneHasAHeadingFromTheStrings() {
        for (kind in SearchSectionKind.entries) assertEquals(kind != SearchSectionKind.PLAIN, kind.title != null, "$kind")
    }

    // ---- the tiles ----

    @Test fun thePhoneHasTwoTilesToARowAndAWidePageAsManyAsFitUpToSix() {
        assertEquals(2, tileColumns(360f, 16f))
        assertEquals(2, tileColumns(599f, 16f))
        assertEquals(3, tileColumns(700f, 28f), "never fewer than three once wide")
        assertEquals(4, tileColumns(960f, 28f))
        assertEquals(6, tileColumns(3000f, 28f))
    }

    // ---- the top result ----

    @Test fun theTopResultIsThePromotedCardOfAllAndLeavesItsSection() {
        val artist = browse("ar1", BrowseType.ARTIST)
        val rows = listOf(artist, track("t1"), browse("ar2", BrowseType.ARTIST))
        assertEquals(artist, searchTop(rows, SearchFilter.ALL), "an artist card at the head is the top result")
        assertEquals(null, searchTop(rows, SearchFilter.ARTISTS), "a filtered page has none")
        assertEquals(listOf("ar2"), searchSections(rows, SearchFilter.ALL, artist).first { it.kind == SearchSectionKind.ARTISTS }.rows.map { (it as SearchResult.Browse).item.browseId })
        val top = SearchResult.TopTrack(Song(videoId = "top", title = "top", artist = "a", thumbnailUrl = null))
        assertEquals(top, searchTop(listOf(top, track("t1")), SearchFilter.ALL))
        assertEquals(null, searchTop(listOf(track("t1")), SearchFilter.ALL), "a page that leads with a plain song has no card")
    }

}
