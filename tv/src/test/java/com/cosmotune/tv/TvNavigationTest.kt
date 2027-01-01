package com.cosmotune.tv

import androidx.compose.ui.unit.dp
import com.cosmotune.music.ui.tv.TvDestination
import com.cosmotune.music.ui.tv.TvNavigation
import com.cosmotune.music.ui.tv.screens.tvArtistCopyWidth
import com.cosmotune.music.ui.tv.screens.tvExpandPodio
import com.cosmotune.music.ui.tv.theme.TvDimensions
import org.junit.Assert.*
import org.junit.Test

class TvNavigationTest {
    @Test fun selectingThePlayingEpisodeOrStationPreservesTheQueueAndPosition() {
        for (id in listOf("podio:episode:1", "podio:radio:2")) {
            assertTrue(tvExpandPodio(id, id, null, false))
            assertFalse(tvExpandPodio(id, id, 0L, false))
            assertFalse(tvExpandPodio(id, id, null, true))
            assertFalse(tvExpandPodio(id, "other", null, false))
        }
    }

    @Test fun artistActionsAndPortraitFitSideBySideBelowTabs() {
        for (width in listOf(480, 720, 960, 1280, 1920)) {
            val copy = tvArtistCopyWidth(width.dp)
            val buttons = 58.dp + 44.dp + 44.dp + 36.dp
            assertTrue(copy >= TvDimensions.SafeMarginHorizontal + buttons + 8.dp)
            val photoHeight = width.dp * (9f / 16 * 0.68f) - TvDimensions.ContentTop
            assertTrue(width.dp - copy >= photoHeight)
        }
    }

    @Test fun searchOverArtistAndAlbumUncoversResultsEvenWhenSearchIsAlreadySelected() {
        val nav = TvNavigation<String>()
        val pages = mutableListOf<String>()
        nav.select(TvDestination.SEARCH, pages::clear)
        val first = nav.searchRequest
        nav.pushed("artist result")
        pages.add("artist")
        nav.pushed("album cover")
        pages.add("album")
        val oldFocus = nav.current()

        nav.select(TvDestination.SEARCH, pages::clear)

        assertTrue(pages.isEmpty())
        assertEquals(TvDestination.SEARCH, nav.destination)
        assertEquals(first + 1, nav.searchRequest)
        assertFalse(oldFocus())
        assertNull(nav.popped())
    }

    @Test fun backReturnsOnlyToTheCardThatOpenedTheVisiblePage() {
        val nav = TvNavigation<String>()
        nav.pushed("artist")
        nav.pushed("album")
        assertEquals("album", nav.popped())
        assertEquals("artist", nav.popped())
        assertNull(nav.popped())
    }

    @Test fun delayedLauncherResumeCannotStealFocusAfterAnotherModeOrOverlay() {
        val nav = TvNavigation<String>()
        nav.select(TvDestination.WATCH) {}
        val resume = nav.current()
        assertTrue(resume())
        nav.select(TvDestination.READ) {}
        nav.select(TvDestination.WATCH) {}
        assertFalse(resume())
        val focus = nav.current()
        nav.changed()
        assertFalse(focus())
    }
}
