package com.cosmotune.ui

import com.cosmotune.ui.watch.WatchNav
import com.cosmotune.ui.watch.WatchTab
import com.cosmotune.ui.watch.asSummary
import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.WatchKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What Watch's pages promise a person who presses things: nothing drawn as a button does nothing. */
class WatchPagesContractTest {

    @Test fun switchingLiveChannelsReplacesThePlayerAboveTheGuide() {
        val first = Channel(WatchKey.channel("test", "first"), "test", "First")
        val second = Channel(WatchKey.channel("test", "second"), "test", "Second")
        try {
            WatchNav.go(WatchTab.LIVE)
            WatchNav.playChannel(PlayTarget.Live(first), first.asSummary())
            WatchNav.playChannel(PlayTarget.Live(second), second.asSummary())
            assertEquals(1, WatchNav.stack.value.size)
            assertTrue(WatchNav.back())
            assertTrue(WatchNav.stack.value.isEmpty())
            assertEquals(WatchTab.LIVE, WatchNav.tab.value)
        } finally {
            WatchNav.go(WatchTab.HOME)
        }
    }

    // ---- the redesign (Video and Watch board, frames 6 to 12) ---------------------------------------------------------------

    @Test fun backFromPluginsReturnsToWatchSettings() {
        try {
            WatchNav.go(WatchTab.PLUGINS)
            assertTrue(WatchNav.back())
            assertEquals(WatchTab.SETTINGS, WatchNav.tab.value)
            assertTrue(WatchNav.back())
            assertEquals(WatchTab.HOME, WatchNav.tab.value)
        } finally {
            WatchNav.go(WatchTab.HOME)
        }
    }

    @Test fun theStageTurnsThroughTheFeaturedTitleAndWidePicturesOnly() {
        fun film(id: Int, art: String? = "https://example.test/$id.jpg") =
            com.cosmotune.watch.model.TitleSummary(WatchKey.tmdbFilm(id), com.cosmotune.watch.model.TitleType.FILM, "Film $id", 2020, backdropUrl = art)
        fun row(id: String, vararg items: com.cosmotune.watch.model.TitleSummary) = com.cosmotune.watch.HomeRow(id, id, items.toList())
        val rows = listOf(row("a", film(1), film(2, null), film(3), film(4)), row("b", film(3), film(5)), row("c", film(6), film(7)), row("d", film(8)))
        val home = com.cosmotune.watch.WatchHome(com.cosmotune.watch.Featured(film(1)), emptyList(), emptyList(), rows)
        val names = com.cosmotune.ui.watch.stageTitles(home).map { it.name }
        assertEquals(listOf("Film 1", "Film 3", "Film 5", "Film 6", "Film 7"), names, "the featured one once, none without a picture, five at most")
        assertTrue(com.cosmotune.ui.watch.stageTitles(home.copy(featured = null)).isEmpty(), "no stage when nothing is featured")
    }

    @Test fun playSaysWhichEpisodeItWillPlay() {
        val e = com.cosmotune.watch.model.Episode(WatchKey("e:tmdb:1:2:4"), WatchKey("s:tmdb:1"), 2, 4, "Low Water")
        val next = com.cosmotune.watch.NextUp(e, null, resume = true)
        assertEquals("Resume S2 E4", com.cosmotune.ui.watch.playLabel(true, next, null, null, seasons = 3))
        assertEquals("Resume episode 4", com.cosmotune.ui.watch.playLabel(true, next, null, null, seasons = 1))
        assertEquals("Play episode 4", com.cosmotune.ui.watch.playLabel(true, null, e, null, seasons = 1))
        assertEquals("Play", com.cosmotune.ui.watch.playLabel(false, null, null, null, seasons = 0))
    }

    @Test fun aPageFadingOutNeverTakesTheNextPagesClaimOnTheStatusBar() {
        val bar = com.cosmotune.music.ui.theme.PictureUnderStatusBar
        val first = Any(); val second = Any()
        bar.claim(first); bar.claim(second); bar.release(first)
        assertTrue(bar.shown, "the page that came in still has its picture there")
        bar.release(second)
        assertFalse(bar.shown)
    }

    @Test fun theClockStaysLightOverAPictureInEveryModeAndTheBandBehindItHasThePagesTint() {
        // The phone's mode host colours the bars for the theme's ground; over a picture the clock is light whatever the theme.
        val host = SourceContract.code(SourceContract.read("app/src/main/java/com/cosmotune/video/host/PhoneModeHost.kt"))
        val at = host.indexOf("SystemBarGlyphsOn(")
        assertTrue(at > 0 && "PictureUnderStatusBar.shown" in host.substring(maxOf(0, at - 400), at + 400), "the host asks whether a picture is there")
        // The band behind the clock is painted with the wash of the page on screen, else it is a paler strip over a tinted page.
        val tint = com.cosmotune.ui.orbit.TintUnderStatusBar
        val spec = com.cosmotune.ui.orbit.OrbitWashSpec(androidx.compose.ui.graphics.Color.Red, androidx.compose.ui.unit.Dp(620f), 0.55f, 0.22f, 0.33f)
        val first = Any(); val second = Any()
        tint.claim(first, spec); tint.claim(second, spec.copy(tail = 0.3f)); tint.release(first)
        assertEquals(0.3f, tint.wash?.tail, "a page fading out never clears the next one's")
        tint.release(second)
        assertEquals(null, tint.wash)
    }

    @Test fun whatPlayWillDoIsSaidUnderTheTitle() {
        val series = WatchKey("s:tmdb:1")
        val first = com.cosmotune.watch.model.Episode(WatchKey("e:tmdb:1:1:1"), series, 1, 1, "Pilot")
        assertEquals("Play Season 1, Episode 1, 24 episodes", com.cosmotune.ui.watch.playLine(true, null, first, null, 24))
        assertEquals(null, com.cosmotune.ui.watch.playLine(true, null, null, null, null))
    }

    @Test fun aPageGivesBackOnlyItsOwnColourBehindTheClock() {
        val ground = com.cosmotune.music.ui.theme.GroundUnderStatusBar
        val first = Any(); val second = Any()
        ground.claim(first, androidx.compose.ui.graphics.Color.White)
        ground.claim(second, androidx.compose.ui.graphics.Color.Black)
        ground.release(first)
        assertEquals(androidx.compose.ui.graphics.Color.Black, ground.colour)
        ground.release(second)
        assertEquals(null, ground.colour)
    }

    @Test fun aPagesTintRunsOnUnderTheClockWhereThePageStartsBelowIt() {
        assertEquals(120f, com.cosmotune.ui.orbit.washAbove(120f, 120), "a book's page starts under the clock")
        assertEquals(0f, com.cosmotune.ui.orbit.washAbove(0f, 120), "Watch's pages start at the window's top")
        assertEquals(0f, com.cosmotune.ui.orbit.washAbove(400f, 120), "further down something else is above the page")
        assertEquals(0f, com.cosmotune.ui.orbit.washAbove(-30f, 120))
    }
}
