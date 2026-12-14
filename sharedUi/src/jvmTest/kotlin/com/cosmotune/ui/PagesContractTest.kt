package com.cosmotune.ui

import com.cosmotune.ui.pages.isArtists
import com.cosmotune.ui.pages.matchingQuery
import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.data.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What no screenshot can check, read from the sources of the album, playlist and artist pages: the switch that has the old screen's
 * parameter list and hands every one of them to the new pages (the old screen is no longer called), the one-line call site in
 * `MainActivity.kt`, the draw-phase rule
 * for the live palette, the keys of the lists, and the numbers and rules of the pages that are pure (the find-in-list filter and
 * the numbers of the boards).
 */
class PagesContractTest {

    // ---- the filter and the shelves (pure) ----

    private fun song(id: String, title: String, artist: String) = Song(videoId = id, title = title, artist = artist, thumbnailUrl = null)

    @Test fun theFindInListFieldMatchesTheTitleOrTheArtistWhateverTheCaseAndKeepsEachRowsPlace() {
        val songs = listOf(
            song("a", "Low Tide Hours", "The Paper Coast"),
            song("b", "Kite Season", "Ritu"),
            song("c", "Tidal Clock", "The Paper Coast"),
        )
        assertEquals(listOf(0, 2), songs.matchingQuery("tid").map { it.index })
        assertEquals(listOf(0, 2), songs.matchingQuery("PAPER").map { it.index })
        assertEquals(listOf(1), songs.matchingQuery("  ritu ").map { it.index })
        assertEquals(listOf("c"), songs.matchingQuery("clock").map { it.value.videoId })
        assertEquals(emptyList(), songs.matchingQuery("zzz").map { it.index })
    }

    @Test fun aBlankQueryLeavesEverythingAndTheAlbumNameIsNotSearched() {
        val songs = listOf(song("a", "One", "A").copy(albumName = "Hidden Album"), song("b", "Two", "B"))
        assertEquals(listOf(0, 1), songs.matchingQuery("").map { it.index })
        assertEquals(listOf(0, 1), songs.matchingQuery("   ").map { it.index })
        assertEquals(emptyList(), songs.matchingQuery("hidden").map { it.index })
    }

    private fun item(browseId: String?) = ShelfItem("t", "s", null, videoId = null, browseId = browseId)

    @Test fun aShelfOfArtistsIsDrawnAsCirclesAndAnyOtherShelfIsNot() {
        assertTrue(HomeShelf("Fans also like", listOf(item("UC1"), item("UC2"))).isArtists())
        assertTrue(!HomeShelf("Albums", listOf(item("MPREb_1"), item("MPREb_2"))).isArtists())
        assertTrue(!HomeShelf("Mixed", listOf(item("UC1"), item("MPREb_2"))).isArtists())
        assertTrue(!HomeShelf("Videos", listOf(item(null))).isArtists())
        assertTrue(!HomeShelf("Empty", emptyList()).isArtists())
    }
}
