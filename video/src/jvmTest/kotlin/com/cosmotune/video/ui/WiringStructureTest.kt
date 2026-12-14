package com.cosmotune.video.ui

import com.cosmotune.video.downloads.BatchKind
import com.cosmotune.video.downloads.DownloadBatchInfo
import com.cosmotune.video.downloads.FakeDownloadController
import com.cosmotune.video.downloads.DownloadQuality
import com.cosmotune.video.downloads.DownloadRequest
import com.cosmotune.video.downloads.SubtitlePick
import com.cosmotune.video.feed.FakeSubscriptionFeed
import com.cosmotune.video.graph.VideoGraph
import com.cosmotune.video.library.FakeVideoLibrary
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.music.VideoMusicBridge
import com.cosmotune.video.nav.VideoRoute
import com.cosmotune.video.player.FakeVideoPlayback
import com.cosmotune.media.segments.Branding
import com.cosmotune.media.segments.BrandingProvider
import com.cosmotune.media.segments.FakeBrandingProvider
import com.cosmotune.media.segments.FakeSegmentProvider
import com.cosmotune.media.segments.FakeVotesProvider
import com.cosmotune.video.settings.FakeVideoSettingsRepository
import com.cosmotune.video.settings.TitleCase
import com.cosmotune.video.shorts.FakeShortsFeed
import com.cosmotune.video.shorts.ShortsOrigin
import com.cosmotune.video.shorts.ShortsSeedCache
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.ui.actions.ActionToastKind
import com.cosmotune.video.ui.actions.DownloadAsk
import com.cosmotune.video.ui.actions.ShareVideo
import com.cosmotune.video.ui.actions.VideoActionHandler
import com.cosmotune.video.ui.actions.VideoActionsState
import com.cosmotune.video.ui.actions.downloadedIds
import com.cosmotune.video.ui.blocks.VideoAction
import com.cosmotune.video.ui.blocks.VideoSheetContext
import com.cosmotune.video.ui.branding.BrandingLookups
import com.cosmotune.video.ui.branding.shownTitle
import com.cosmotune.video.ui.shell.VideoNavigator
import com.cosmotune.video.ui.shorts.openShort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The wiring of plan task Y-16: the real pieces in the graph's slots (no fake left but the Shorts slot), what the graph needs besides
 * them (the store flush, the version, the region, the notification's queue buttons, the modes' audio, the feed's limit, the engines'
 * first 5 s of bandwidth), and the shared actions the pages build on: the action handler, the download ask and its host, the
 * branding helpers, the Shorts filter's callers, the comment and Shorts stubs and [openShort]. Source rules are read from the files;
 * the logic is run against the fakes of `:shared`.
 */
class WiringStructureTest {

    @AfterTest fun forget() {
        ShortsSeedCache.clear()
        BrandingLookups.clear()
    }

    // ---- The action handler --------------------------------------------------------------------------------------------------

    private class Bridge : VideoMusicBridge {
        val songs = mutableListOf<String>()
        override fun playAsSong(item: VideoItem) {
            songs += item.id
        }
    }

    private class Fixture {
        val playback = FakeVideoPlayback()
        val library = FakeVideoLibrary()
        val bridge = Bridge()
        val navigator = VideoNavigator()
        val state = VideoActionsState()
        val shared = mutableListOf<Pair<String, String>>()
        val graph = VideoGraph(
            source = FakeVideoSource(), library = library, settings = FakeVideoSettingsRepository(), segments = FakeSegmentProvider(),
            branding = FakeBrandingProvider(), votes = FakeVotesProvider(), feed = FakeSubscriptionFeed(), downloads = FakeDownloadController(),
            playback = playback, surface = null, music = bridge, metered = { false }, shorts = FakeShortsFeed(),
        )
        val handler = VideoActionHandler(graph, navigator, state, ShareVideo { title, url -> shared += title to url })
    }

    @Test fun playOnAShortPushesTheShortsRouteWithTheListsShortsAsItsSeed() {
        val f = Fixture()
        val short = FakeVideoSource.shorts[2]
        val list = listOf(FakeVideoSource.videos[0], FakeVideoSource.shorts[0], short, FakeVideoSource.videos[1], FakeVideoSource.shorts[5])
        f.handler.handle(short, VideoAction.Play, VideoSheetContext.DEFAULT, list = list)
        val route = assertIs<VideoRoute.Shorts>(f.navigator.top)
        assertEquals(ShortsOrigin.Related(short.id), route.origin)
        assertEquals(short.id, route.startVideoId)
        val seed = ShortsSeedCache.take(route.seedKey!!)
        assertEquals(listOf(FakeVideoSource.shorts[0], short, FakeVideoSource.shorts[5]), seed, "the list's Shorts, in order, videos left out")
        assertTrue(f.playback.calls.isEmpty(), "the pager plays it, not the handler")
    }

    @Test fun openShortPutsTheShortFirstWhenTheListDoesNotHoldIt() {
        val navigator = VideoNavigator()
        val short = FakeVideoSource.shorts[7]
        navigator.openShort(short, ShortsOrigin.Home, listOf(FakeVideoSource.shorts[1]))
        val route = assertIs<VideoRoute.Shorts>(navigator.top)
        assertEquals(ShortsOrigin.Home, route.origin)
        assertEquals(listOf(short, FakeVideoSource.shorts[1]), ShortsSeedCache.take(route.seedKey!!))
        navigator.openShort(short, ShortsOrigin.Subscriptions, emptyList())
        val again = assertIs<VideoRoute.Shorts>(navigator.top)
        assertEquals(listOf(short), ShortsSeedCache.take(again.seedKey!!), "a fresh key each time")
    }

    @Test fun playOnAVideoOpensItsWatchPageAndPlaysIt() {
        val f = Fixture()
        val video = FakeVideoSource.videos[3]
        f.handler.handle(video, VideoAction.Play, VideoSheetContext.DEFAULT)
        assertEquals(VideoRoute.Watch(video.id), f.navigator.top)
        assertEquals(listOf("play(${video.id})"), f.playback.calls)
        f.handler.play(FakeVideoSource.shorts[0])
        assertIs<VideoRoute.Shorts>(f.navigator.top, "a card's tap on a Short opens the pager too")
    }

    @Test fun playFromTheWatchPageReplacesItAndOpeningTheChannelPushes() {
        // The watch page's related rows and Up next call play(item, related): the new video takes the page's place.
        val f = Fixture()
        val (a, b, c) = FakeVideoSource.videos
        f.navigator.push(VideoRoute.Channel(FakeVideoSource.CHANNEL_1))
        f.handler.play(a)
        f.handler.play(b, listOf(b, c))
        assertEquals(VideoRoute.Watch(b.id), f.navigator.top)
        assertEquals(listOf("play(${a.id})", "play(${b.id})"), f.playback.calls, "the player plays the new video")
        f.handler.handle(b, VideoAction.OpenChannel, VideoSheetContext.DEFAULT)
        assertIs<VideoRoute.Channel>(f.navigator.top, "the channel opened from the watch page is pushed")
        assertTrue(f.navigator.pop())
        assertEquals(VideoRoute.Watch(b.id), f.navigator.top, "back from it comes to the watch page")
        assertTrue(f.navigator.pop())
        assertEquals(VideoRoute.Channel(FakeVideoSource.CHANNEL_1), f.navigator.top, "back from the watch page comes to where A was opened, not to A")
    }

    @Test fun playHandsTheCardsItemToThePlaybackNotOnlyItsId() {
        // Y-34: a premiere tapped on a card shows "Upcoming" because the playback knows the item the card showed
        val f = Fixture()
        val card = FakeVideoSource.videos[3].copy(title = "As the card showed it", isUpcoming = true, uploadedAtMs = FakeVideoSource.NOW_MS + 86_400_000L)
        f.handler.play(card)
        assertEquals(VideoRoute.Watch(card.id), f.navigator.top)
        assertEquals(card, f.playback.state.value.item, "the fake shows the item it was handed; by id it would show its own sample")
    }

    @Test fun theOtherActionsDoWhatTheSheetSays() {
        val f = Fixture()
        val video = FakeVideoSource.videos[4]
        f.handler.handle(video, VideoAction.AddToQueue, VideoSheetContext.DEFAULT)
        assertEquals("addToQueue(${video.id})", f.playback.calls.last())

        f.handler.handle(video, VideoAction.PlayAsSong, VideoSheetContext.DEFAULT)
        assertEquals("stop()", f.playback.calls.last(), "the video stops first")
        assertEquals(listOf(video.id), f.bridge.songs)

        f.handler.handle(video, VideoAction.WatchLater, VideoSheetContext.DEFAULT)
        assertEquals(listOf(video.id), f.library.watchLater.value.map { it.id })
        f.handler.handle(video, VideoAction.WatchLater, VideoSheetContext.DEFAULT)
        assertTrue(f.library.watchLater.value.isEmpty(), "a second tap takes it out")

        f.handler.handle(video, VideoAction.SaveToPlaylist, VideoSheetContext.DEFAULT)
        assertEquals(video, f.state.saveTarget)

        f.handler.handle(video, VideoAction.Share, VideoSheetContext.DEFAULT)
        assertEquals(listOf(video.title to "https://youtu.be/${video.id}"), f.shared)

        f.handler.handle(video, VideoAction.OpenChannel, VideoSheetContext.DEFAULT)
        assertEquals(VideoRoute.Channel(video.channelId!!), f.navigator.top)

        f.library.recordWatch(video, 30_000, 600_000)
        f.handler.handle(video, VideoAction.RemoveFromHistory, VideoSheetContext.HISTORY)
        assertTrue(f.library.history.value.none { it.item.id == video.id })

        val id = f.library.createPlaylist("Mine")
        f.library.addToPlaylist(id, video)
        f.handler.handle(video, VideoAction.RemoveFromPlaylist, VideoSheetContext.DEFAULT, playlistId = id)
        assertEquals(1, f.library.playlists.value.single().items.size, "only a row of your playlist removes")
        f.handler.handle(video, VideoAction.RemoveFromPlaylist, VideoSheetContext.YOUR_PLAYLIST, playlistId = id)
        assertTrue(f.library.playlists.value.single().items.isEmpty())
    }

    @Test fun aLiveStreamOrAPremiereHasNoSongAndNoDownload() {
        val f = Fixture()
        val live = FakeVideoSource.videos[10]
        val upcoming = FakeVideoSource.videos[11]
        assertTrue(live.isLive && upcoming.isUpcoming)
        for (item in listOf(live, upcoming)) {
            f.handler.handle(item, VideoAction.PlayAsSong, VideoSheetContext.DEFAULT)
            f.handler.handle(item, VideoAction.Download, VideoSheetContext.DEFAULT)
        }
        assertTrue(f.bridge.songs.isEmpty() && f.playback.calls.isEmpty())
        assertNull(f.state.downloadAsk)
    }

    @Test fun downloadsSetTheAskThatTheHostShows() {
        val f = Fixture()
        val video = FakeVideoSource.videos[0]
        f.handler.handle(video, VideoAction.Download, VideoSheetContext.DEFAULT)
        assertEquals(DownloadAsk.One(video), f.state.downloadAsk)
        val info = DownloadBatchInfo("PLfakeplaylist0000000001", BatchKind.PLAYLIST, "A playlist")
        f.handler.downloadBatch(info, FakeVideoSource.videos, latestPicker = false)
        val batch = assertIs<DownloadAsk.Batch>(f.state.downloadAsk)
        assertEquals(info, batch.info)
        assertFalse(batch.latestPicker)
        assertEquals(FakeVideoSource.videos.filter { !it.isLive && !it.isUpcoming }, batch.items, "live streams and premieres are left out")
        f.state.downloadAsk = null
        f.handler.downloadBatch(info, listOf(FakeVideoSource.videos[10]), latestPicker = true)
        assertNull(f.state.downloadAsk, "a batch with nothing to download asks nothing")
    }

    @Test fun aNewPlaylistIsMadeWithTheVideoInIt() {
        val library = FakeVideoLibrary()
        val video = FakeVideoSource.videos[2]
        val id = VideoActionHandler.createPlaylistWith(library, "  Road trip  ", video)
        val made = library.playlists.value.single()
        assertEquals(made.id, id)
        assertEquals("Road trip", made.name)
        assertEquals(listOf(video.id), made.items.map { it.id })
        assertNull(VideoActionHandler.createPlaylistWith(library, "   ", video), "a blank name makes nothing")
        assertEquals(1, library.playlists.value.size)
    }

    @Test fun aToastShowsAgainForASecondCopyAndOnlyItsOwnTimerClearsIt() {
        val state = VideoActionsState()
        state.showToast(ActionToastKind.LINK_COPIED)
        val first = state.toast!!
        state.showToast(ActionToastKind.LINK_COPIED)
        val second = state.toast!!
        assertTrue(first != second, "a second copy is a new toast")
        state.clearToast(first)
        assertEquals(second, state.toast, "the first toast's timer does not clear the second")
        state.clearToast(second)
        assertNull(state.toast)
    }

    @Test fun theDownloadedIdsAreTheFinishedOnes() {
        val downloads = FakeDownloadController()
        val request = DownloadRequest(DownloadQuality.Auto, SubtitlePick(false, null))
        downloads.enqueue(FakeVideoSource.videos[0], request)
        downloads.enqueue(FakeVideoSource.videos[1], request)
        downloads.runUntilIdle()
        downloads.enqueue(FakeVideoSource.videos[2], request)
        assertEquals(setOf(FakeVideoSource.videos[0].id, FakeVideoSource.videos[1].id), downloadedIds(downloads.downloads.value))
        assertEquals(emptySet(), downloadedIds(emptyList()))
    }

    // ---- Branding ----------------------------------------------------------------------------------------------------------

    private class GatedProvider(private val branding: Branding?) : BrandingProvider {
        val gate = CompletableDeferred<Unit>()
        var inFlight = 0
        var most = 0
        val asked = mutableListOf<String>()
        override suspend fun branding(videoId: String, durationMs: Long?): Branding? {
            asked += videoId
            inFlight += 1
            most = maxOf(most, inFlight)
            gate.await()
            inFlight -= 1
            return branding
        }
    }

    @Test fun brandingAsksAtMostFourAtOnceAndEachVideoOnce() = runTest {
        val provider = GatedProvider(Branding("A better title", 12_000, "https://dearrow-thumb.ajay.app/api/v1/getThumbnail?videoID=x&time=12"))
        val ids = (1..10).map { "fakevideo%02d".format(it) }
        val jobs = ids.map { id -> launch { BrandingLookups.lookup(provider, id, null) { true } } }
        runCurrent()
        assertEquals(BrandingLookups.MAX_IN_FLIGHT, provider.inFlight, "four lookups run, the others wait")
        assertEquals(4, BrandingLookups.MAX_IN_FLIGHT)
        provider.gate.complete(Unit)
        jobs.forEach { it.join() }
        assertEquals(4, provider.most)
        assertEquals(ids, provider.asked)
        BrandingLookups.lookup(provider, ids[0], null) { error("the picture was tried already") }
        assertEquals(10, provider.asked.size, "a cached answer asks nothing")
        val known = BrandingLookups.state(ids[0])
        assertTrue(known.known && known.pictureOk == true && known.branding?.title == "A better title")
        assertTrue(known.complete(checkPicture = true))
        assertFalse(BrandingLookups.state("fakevideo99").known)
    }

    @Test fun aFailedLookupIsNoneAndAFailedPictureFallsBack() = runTest {
        val failing = object : BrandingProvider {
            override suspend fun branding(videoId: String, durationMs: Long?): Branding? = throw IllegalStateException("offline")
        }
        BrandingLookups.lookup(failing, "fakevideo01", null) { true }
        assertTrue(BrandingLookups.state("fakevideo01").known)
        assertNull(BrandingLookups.state("fakevideo01").branding)
        val provider = FakeBrandingProvider(Branding(null, 3_000, "https://dearrow-thumb.ajay.app/api/v1/getThumbnail?videoID=y&time=3"))
        BrandingLookups.lookup(provider, "fakevideo02", null) { false }
        assertEquals(false, BrandingLookups.state("fakevideo02").pictureOk, "a 204 or an error: the original picture stays")
    }

    @Test fun theTitleShownIsDeArrowsCasedOrTheOriginal() {
        assertEquals("THE ORIGINAL", shownTitle("THE ORIGINAL", "a better one", on = false, TitleCase.SENTENCE), "off: the original as it is")
        assertEquals("A better one", shownTitle("x", ">A better one", on = true, TitleCase.AS_GIVEN), "the marker goes")
        assertEquals("The original title", shownTitle("THE ORIGINAL TITLE", null, on = true, TitleCase.SENTENCE), "on: the original is cased too")
        assertEquals("Odd >title", shownTitle("Odd >title", null, on = true, TitleCase.AS_GIVEN), "as given: the original is left alone")
    }

}
