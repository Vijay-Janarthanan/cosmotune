package com.cosmotune.video.ui

import com.cosmotune.video.model.ChannelPage
import com.cosmotune.video.model.ChannelTab
import com.cosmotune.video.model.Page
import com.cosmotune.video.model.PageToken
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.nav.VideoRoute
import com.cosmotune.video.player.FakeVideoPlayback
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.source.VideoSourceError
import com.cosmotune.video.ui.channel.AboutText
import com.cosmotune.video.ui.channel.ChannelModel
import com.cosmotune.video.ui.channel.ChannelSection
import com.cosmotune.video.ui.channel.ChannelSections
import com.cosmotune.video.ui.channel.Loaded
import com.cosmotune.video.ui.channel.ModelCache
import com.cosmotune.video.ui.channel.PagedItems
import com.cosmotune.video.ui.channel.PagedState
import com.cosmotune.video.ui.channel.ShareLinks
import com.cosmotune.video.ui.channel.videosOf
import com.cosmotune.video.ui.playlist.PlaylistModel
import com.cosmotune.video.ui.playlist.PlaylistText
import com.cosmotune.video.ui.playlist.ReorderMath
import com.cosmotune.video.ui.playlist.RowBounds
import com.cosmotune.video.ui.playlist.startPlaylist
import com.cosmotune.video.ui.shell.VideoNavigator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The channel and playlist pages (plan task Y-20, step 4). What no render can show is read from the source: where the live palette is read,
 * that every clickable has a role and every lazy item a key, where the numbers come from, that no text is a literal, and the three branch
 * lines of the nav host. The pieces of logic the pages are made of are run: the sections of a channel, the paged lists (against the
 * fake source), the model cache, the playlist's totals, the arithmetic of a drag, and what a tap on a row starts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChannelPlaylistStructureTest {

    /** The files the brief lists, and the helpers they are built from. */
    private val briefs = listOf("channel/ChannelPage", "channel/ChannelHeader", "channel/ChannelAbout", "playlist/PlaylistPage", "playlist/PlaylistHeader")
    private val helpers = listOf(
        "channel/ChannelModel", "channel/PageItems", "channel/Branded", "channel/ShareLinks", "channel/ChannelExtrasItems",
        "playlist/PlaylistModel", "playlist/PlaylistReorder", "playlist/PlaylistDialogs", "playlist/PlaylistExporter", "channel/ChannelElsewhere",
    )
    private val all = briefs + helpers

    // ---- The sections of a channel ------------------------------------------------------------------------------------------------

    @Test fun hideShortsTakesTheShortsTabAway() {
        val sections = ChannelSections.of(ChannelTab.entries, hideShorts = true)
        assertEquals(listOf(ChannelSection.VIDEOS, ChannelSection.LIVE, ChannelSection.PLAYLISTS, ChannelSection.ABOUT), sections)
        assertFalse(ChannelSection.SHORTS in sections)
        // a route that asks for the Shorts tab lands on the first tab that is there
        assertEquals(ChannelSection.VIDEOS, ChannelSections.resolve(ChannelSection.SHORTS, sections))
        assertEquals(ChannelSection.LIVE, ChannelSections.resolve(ChannelSection.LIVE, sections))
        assertEquals(ChannelSection.ABOUT, ChannelSections.resolve(ChannelSection.SHORTS, listOf(ChannelSection.ABOUT)))
    }

    @Test fun aSectionNameIsReadBackAndAWrongOneFallsBack() {
        for (section in ChannelSection.entries) assertEquals(section, ChannelSections.parse(section.name, ChannelSection.ABOUT))
        assertEquals(ChannelSection.LIVE, ChannelSections.parse("nonsense", ChannelSection.LIVE))
        assertEquals(ChannelSection.LIVE, ChannelSections.parse(null, ChannelSection.LIVE))
        for (tab in ChannelTab.entries) assertEquals(tab, ChannelSections.tabOf(ChannelSections.sectionOf(tab)))
        assertNull(ChannelSections.tabOf(ChannelSection.ABOUT))
    }

    @Test fun downloadTheLatestTakesTheOpenTabsUploadsAndTheVideosTabOtherwise() {
        assertEquals(ChannelTab.VIDEOS, ChannelSections.uploadsTab(ChannelSection.VIDEOS))
        assertEquals(ChannelTab.SHORTS, ChannelSections.uploadsTab(ChannelSection.SHORTS))
        assertEquals(ChannelTab.LIVE, ChannelSections.uploadsTab(ChannelSection.LIVE))
        assertEquals(ChannelTab.VIDEOS, ChannelSections.uploadsTab(ChannelSection.PLAYLISTS))
        assertEquals(ChannelTab.VIDEOS, ChannelSections.uploadsTab(ChannelSection.ABOUT))
    }

    // ---- A list in pages ---------------------------------------------------------------------------------------------------------

    private fun pageOf(items: IntRange, next: Int?): Page<Int> = Page(items.toList(), next?.let { PageToken("p:$it") })

    @Test fun aPagedListLoadsItsFirstPageOnceAndTheNextOnesOnDemand() = runTest {
        val asked = mutableListOf<String?>()
        val list = PagedItems(this) { token ->
            asked += token?.value
            when (token?.value) {
                null -> pageOf(1..3, 4)
                "p:4" -> pageOf(4..6, 7)
                else -> pageOf(7..8, null)
            }
        }
        assertEquals(PagedState.IDLE, list.state)
        list.start()
        list.start()
        assertEquals(PagedState.LOADING_FIRST, list.state)
        advanceUntilIdle()
        assertEquals(listOf<String?>(null), asked, "started twice, asked once")
        assertEquals(listOf(1, 2, 3), list.items)
        assertTrue(list.hasMore && list.state == PagedState.READY)
        list.loadMore()
        list.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(null, "p:4"), asked, "a page is asked for once however often the end calls")
        assertEquals((1..6).toList(), list.items)
        list.loadMore()
        advanceUntilIdle()
        assertEquals((1..8).toList(), list.items)
        assertFalse(list.hasMore)
        list.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(null, "p:4", "p:7"), asked, "nothing is asked after the last page")
    }

    @Test fun aFailedFirstPageCanBeRetriedAndALaterOneKeepsWhatIsLoaded() = runTest {
        var fail = true
        val list = PagedItems(this) { token ->
            if (fail) throw VideoSourceError.Network("offline", null)
            if (token == null) pageOf(1..2, 3) else pageOf(3..4, null)
        }
        list.start()
        advanceUntilIdle()
        assertEquals(PagedState.FAILED_FIRST, list.state)
        assertTrue(list.items.isEmpty() && list.error is VideoSourceError.Network)
        list.loadMore()
        advanceUntilIdle()
        assertEquals(PagedState.FAILED_FIRST, list.state, "no more is asked for while the first page is missing")
        fail = false
        list.retry()
        advanceUntilIdle()
        assertEquals(listOf(1, 2), list.items)
        fail = true
        list.loadMore()
        advanceUntilIdle()
        assertEquals(PagedState.FAILED_MORE, list.state)
        assertEquals(listOf(1, 2), list.items, "a failure keeps what was loaded")
        assertTrue(list.hasMore)
        fail = false
        list.retry()
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 3, 4), list.items)
        assertEquals(PagedState.READY, list.state)
    }

    @Test fun loadUntilReadsPagesUntilThereAreEnoughOrTheEndComes() = runTest {
        val list = PagedItems(this) { token ->
            val from = token?.value?.substringAfter(':')?.toInt() ?: 0
            Page((from until from + 10).toList(), if (from + 10 < 35) PageToken("p:${from + 10}") else null)
        }
        list.loadUntil(25)
        assertEquals(30, list.items.size, "three pages of ten hold 25")
        assertTrue(list.hasMore)
        list.loadUntil(1_000)
        assertEquals(40, list.items.size, "the fourth page is the last")
        assertFalse(list.hasMore)
        assertEquals(PagedState.READY, list.state)
    }

    @Test fun loadUntilStopsAtAFailureAndReturnsWhatIsLoaded() = runTest {
        var calls = 0
        val list = PagedItems(this) { token ->
            calls++
            if (calls == 3) throw VideoSourceError.Network("offline", null)
            val from = token?.value?.substringAfter(':')?.toInt() ?: 0
            Page((from until from + 10).toList(), PageToken("p:${from + 10}"))
        }
        list.loadUntil(100)
        assertEquals(20, list.items.size)
        assertEquals(PagedState.FAILED_MORE, list.state)
    }

    // ---- The models, against the fake source -------------------------------------------------------------------------------------

    @Test fun aChannelModelLoadsTheHeaderAndEachTabApart() = runTest {
        val model = ChannelModel(FakeVideoSource(), this, FakeVideoSource.CHANNEL_1)
        assertEquals(Loaded.Loading, model.header)
        model.start()
        model.start()
        advanceUntilIdle()
        val header = model.header as Loaded.Ready<ChannelPage>
        assertEquals(FakeVideoSource.CHANNEL_1, header.value.channel.id)
        assertEquals(ChannelTab.entries, header.value.tabs)
        val videos = model.tab(ChannelTab.VIDEOS)
        val shorts = model.tab(ChannelTab.SHORTS)
        assertSame(videos, model.tab(ChannelTab.VIDEOS), "one list for a tab")
        videos.start()
        shorts.start()
        advanceUntilIdle()
        assertEquals((1..6).map { "fakevideo0$it" }, videosOf(videos.items).map { it.id })
        assertTrue(videosOf(shorts.items).isNotEmpty() && videosOf(shorts.items).all { it.isShort }, "the Shorts tab is Shorts")
        assertEquals(PagedState.IDLE, model.tab(ChannelTab.LIVE).state, "a tab nobody opened was not loaded")
    }

    @Test fun uploadsReadsATabUntilItHoldsEnoughVideos() = runTest {
        val model = ChannelModel(FakeVideoSource(), this, FakeVideoSource.CHANNEL_1)
        val uploads = model.uploads(ChannelTab.VIDEOS, 50)
        assertEquals(6, uploads.size, "the fake channel has six uploads: the tab ends")
        assertTrue(uploads.none { it.isLive || it.isUpcoming })
        val shorts = model.uploads(ChannelTab.SHORTS, 3)
        assertTrue(shorts.size >= 3 && shorts.all { it.isShort })
    }

    @Test fun aPlaylistModelTakesItsHeaderFromTheFirstPageAndReadsEverythingOnDemand() = runTest {
        val model = PlaylistModel(FakeVideoSource(), this, FakeVideoSource.PLAYLIST_ID)
        assertNull(model.info)
        model.start()
        advanceUntilIdle()
        assertEquals("Thirty for the road", model.info!!.playlist.title)
        assertEquals("Thirty sample videos, for paging ten at a time.", model.info!!.description)
        assertEquals(10, model.videos.items.size)
        assertTrue(model.videos.hasMore)
        val everything = model.everything()
        assertEquals(30, everything.size)
        assertEquals(FakeVideoSource.playlistItems.map { it.id }, everything.map { it.id })
        assertFalse(model.videos.hasMore)
        assertEquals("Thirty for the road", model.info!!.playlist.title, "a later page does not replace the header")
    }

    @Test fun aPlaylistThatCouldNotBeReadIsNotKept() = runTest {
        val model = PlaylistModel(FakeVideoSource(), this, "PLnothere")
        model.start()
        advanceUntilIdle()
        assertEquals(PagedState.FAILED_FIRST, model.videos.state)
        assertNull(model.info)
        assertFalse(model.reusable)
    }

    // ---- The model cache ---------------------------------------------------------------------------------------------------------

    @Test fun aModelThatIsNotReusableIsMadeAgain() {
        val cache = ModelCache<StringBuilder>(capacity = 4, ttlMs = 10_000, clock = { 0L }, reusable = { it.isNotEmpty() })
        val owner = Any()
        val empty = cache.obtain("k", owner) { StringBuilder() }
        val next = cache.obtain("k", owner) { StringBuilder("made") }
        assertTrue(next !== empty && next.toString() == "made")
        assertSame(next, cache.obtain("k", owner) { StringBuilder("not made") })
    }

    // ---- The words and the arithmetic -------------------------------------------------------------------------------------------

    private fun item(id: String, durationSec: Long?, live: Boolean = false, upcoming: Boolean = false) =
        FakeVideoSource.videos[0].copy(id = id, durationSec = durationSec, isLive = live, isUpcoming = upcoming)

    @Test fun aPlaylistsTotalTimeIsTheSumWhenEveryDurationIsKnown() {
        assertEquals(3_600L + 125L, PlaylistText.totalSec(listOf(item("a", 3_600), item("b", 125))))
        assertNull(PlaylistText.totalSec(emptyList()), "nothing to add up")
        assertNull(PlaylistText.totalSec(listOf(item("a", 60), item("b", null))), "a duration is missing")
        assertNull(PlaylistText.totalSec(listOf(item("a", 60), item("b", 100, live = true))), "a live stream has no length")
        assertNull(PlaylistText.totalSec(listOf(item("a", 60), item("b", 100, upcoming = true))))
        assertEquals(FakeVideoSource.playlistItems.sumOf { it.durationSec!! }, PlaylistText.totalSec(FakeVideoSource.playlistItems))
    }

    @Test fun theOwnersInitialIsTheFirstLetterOrDigitInUpperCase() {
        assertEquals("N", PlaylistText.initial("Northern Signal"))
        assertEquals("2", PlaylistText.initial("  2 Cellos"))
        assertEquals("", PlaylistText.initial("   "))
        assertEquals("", PlaylistText.initial("***"))
    }

    @Test fun theJoinDateIsTheSourcesOwnSentenceOrOursMadeFromTheDate() {
        assertEquals("Joined 3 Mar 2015", AboutText.joined("Joined 3 Mar 2015", "Joined", "Joined Joined 3 Mar 2015"))
        assertEquals("Joined 3 Mar 2015", AboutText.joined("3 Mar 2015", "Joined", "Joined 3 Mar 2015"))
        assertEquals("Joined 2015", AboutText.joined("2015", "", "Joined 2015"))
    }

    @Test fun onlyWebAddressesOpenAndTheyAreShownWithoutTheirScheme() {
        assertTrue(AboutText.openable("https://example.com/a") && AboutText.openable("HTTP://example.com"))
        assertFalse(AboutText.openable("javascript:alert(1)") || AboutText.openable("file:///etc/passwd") || AboutText.openable("mailto:a@b.c") || AboutText.openable(""))
        assertEquals("example.com/a", AboutText.display("https://example.com/a/"))
        assertEquals("example.com", AboutText.display("http://example.com"))
    }

    @Test fun theSharedAddressesCarryTheIds() {
        assertEquals("https://www.youtube.com/channel/UCabc_-123", ShareLinks.channel("UCabc_-123"))
        assertEquals("https://www.youtube.com/playlist?list=PLabc", ShareLinks.playlist("PLabc"))
    }

    // ---- The drag ----------------------------------------------------------------------------------------------------------------

    @Test fun aHeldRowIsCarriedOntoTheRowItsMiddleLiesOver() {
        val rows = listOf(RowBounds(3, 0, 100), RowBounds(4, 100, 100), RowBounds(5, 200, 100), RowBounds(6, 300, 100))
        assertNull(ReorderMath.target(4, 150f, rows), "the middle is still over the row itself")
        assertEquals(5, ReorderMath.target(4, 200f, rows), "the middle has crossed into the next row")
        assertEquals(3, ReorderMath.target(4, 99.9f, rows), "and into the one above")
        assertEquals(6, ReorderMath.target(3, 399f, rows), "a long drag lands on the row under the finger")
        assertNull(ReorderMath.target(4, -5f, rows), "over none of the visible rows")
        assertNull(ReorderMath.target(4, 400f, rows), "the end of a row belongs to the next")
    }

    @Test fun theListScrollsFasterTheNearerAHeldRowIsToAnEdge() {
        // the visible part of the list is 100 to 900, the edge zone 50 deep, a step is at most 20
        fun step(top: Float) = ReorderMath.autoScroll(top, top + 100f, 100f, 900f, 50f, 20f)
        assertEquals(0f, step(400f))
        assertEquals(0f, ReorderMath.autoScroll(150f, 250f, 100f, 900f, 50f, 20f), "exactly on the edge of the zone")
        assertEquals(-10f, ReorderMath.autoScroll(125f, 225f, 100f, 900f, 50f, 20f))
        assertEquals(-20f, ReorderMath.autoScroll(100f, 200f, 100f, 900f, 50f, 20f), "at the edge: full speed up")
        assertEquals(-20f, ReorderMath.autoScroll(40f, 140f, 100f, 900f, 50f, 20f), "past the edge: no faster")
        assertEquals(10f, ReorderMath.autoScroll(775f, 875f, 100f, 900f, 50f, 20f))
        assertEquals(20f, ReorderMath.autoScroll(800f, 900f, 100f, 900f, 50f, 20f))
        assertEquals(0f, ReorderMath.autoScroll(0f, 100f, 100f, 900f, 0f, 20f), "no zone, no scrolling")
    }

    // ---- What a tap on a row starts ---------------------------------------------------------------------------------------------

    @Test fun aTapOnAVideoRowOpensTheWatchPageAndPlaysWithTheWholeListAsTheQueue() {
        val navigator = VideoNavigator()
        val playback = FakeVideoPlayback()
        val list = FakeVideoSource.playlistItems.take(5)
        var shorts = 0
        startPlaylist(list[2], list, navigator, playback) { _, _ -> shorts++ }
        assertEquals(VideoRoute.Watch(list[2].id), navigator.top)
        assertEquals(listOf("play(${list[2].id})"), playback.calls)
        assertEquals(list, playback.state.value.queue, "the whole list is the queue the controller cuts at the start")
        assertEquals(0, shorts)
    }

    @Test fun aShortInAPlaylistOpensThePagerInsteadAndStartsNoVideo() {
        val navigator = VideoNavigator()
        val playback = FakeVideoPlayback()
        val opened = mutableListOf<Pair<VideoItem, List<VideoItem>>>()
        val list = listOf(FakeVideoSource.videos[0], FakeVideoSource.shorts[0])
        startPlaylist(list[1], list, navigator, playback) { s, l -> opened += s to l }
        assertEquals(VideoRoute.Home, navigator.top)
        assertEquals(emptyList(), playback.calls)
        assertEquals(listOf(list[1] to list), opened)
    }

}
