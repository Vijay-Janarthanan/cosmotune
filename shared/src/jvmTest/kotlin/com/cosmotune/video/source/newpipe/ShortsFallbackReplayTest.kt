package com.cosmotune.video.source.newpipe

import com.cosmotune.video.feed.FakeSubscriptionFeed
import com.cosmotune.video.feed.FeedState
import com.cosmotune.video.library.FakeVideoLibrary
import com.cosmotune.video.settings.FakeVideoSettingsRepository
import com.cosmotune.video.shorts.ShortsOrigin
import com.cosmotune.video.shorts.ShortsQueueEngine
import com.cosmotune.video.source.newpipe.fixtures.ReplayDownloader
import kotlinx.coroutines.runBlocking
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Home's Shorts queue on a new profile when the charts refuse it (the desktop's log: `403 POST charts.youtube.com/youtubei/v1/browse`):
 * no feed, no history, and the kiosk fails, so there are no kiosk channels either. The real adapter on the recorded "#shorts" search
 * (the `search_shorts` scenario, see [SearchReplayTest]) fills the queue instead, with the network off.
 */
class ShortsFallbackReplayTest {
    private val clock = 1_792_152_000_000L

    /**
     * The `search_shorts` recording, with every browse (the charts' kiosk) answered 403 as the site does today. The kiosk first
     * asks for a visitor id, which the site gives (a made-up one here), so the browse is really sent and really refused.
     */
    private class ChartsRefused(val replay: ReplayDownloader) : Downloader() {
        val refused = CopyOnWriteArrayList<String>()
        override fun execute(request: Request): Response {
            val path = request.url().substringBefore('?')
            if (path.endsWith("/youtubei/v1/visitor_id")) {
                return Response(200, "OK", mapOf("Content-Type" to listOf("application/json")), VISITOR, request.url())
            }
            if (path.endsWith("/browse")) {
                refused += request.url().substringBefore('?')
                return Response(403, "Forbidden", emptyMap(), "", request.url())
            }
            return replay.execute(request)
        }
    }

    private companion object {
        const val VISITOR = """{"responseContext":{"visitorData":"CgtUZXN0VmlzaXRvcg%3D%3D"}}"""
    }

    private class NoMusic : Downloader() {
        override fun execute(request: Request): Response = throw AssertionError("Music's downloader was asked for ${request.url()}")
    }

    private lateinit var downloader: ChartsRefused

    @BeforeTest
    fun setUp() {
        NewPipeHost.resetForTests()
        YoutubeParsingHelper.resetClientVersion()
        NewPipeHost.install(NoMusic())
        downloader = ChartsRefused(ReplayDownloader("search_shorts"))
        NewPipeHost.videoDownloader = downloader
    }

    @AfterTest
    fun tearDown() {
        NewPipeHost.resetForTests()
        YoutubeParsingHelper.resetClientVersion()
    }

    private fun engine() = ShortsQueueEngine(
        NewPipeVideoSource(clock = { clock }),
        FakeSubscriptionFeed(FeedState(emptyList(), null, emptyList(), false)),  // a new profile follows no one
        FakeVideoLibrary(),
        FakeVideoSettingsRepository(),
    )

    /** The Shorts of the recording's first two search pages (as in [SearchReplayTest]). */
    private val shorts = listOf(
        "RFmuTJI2rpc", "mvWpPHHSdyk", "PlHwu9V4cQw", "fdvLnu5joKY", "68biFsWOGbc", "i4nkt2O8N30", "R070nqMY-ZE", "ZWDjW9RQfOE",
        "JNdakbKpdUw", "y8kneKeNyCI", "rWKHckwXAYQ", "5erLpoUJdXI", "TWmnmBfaV9Q",
    )

    @Test
    fun aNewProfileWhoseChartsAreRefusedStillGetsAHomeQueueFromAShortsSearch() = runBlocking {
        val first = engine().start(ShortsOrigin.Home)

        assertEquals(shorts, first.items.map { it.id }, "the Shorts of the fallback search, in its order")
        assertTrue(first.items.all(ShortsQueueEngine::isQueueable))
        assertEquals(1, downloader.refused.size, "the kiosk is asked once; its channels are not asked for it again")
        assertTrue(downloader.replay.unexpected.isEmpty(), downloader.replay.unexpected.toString())
        val searches = downloader.replay.requests.filter { it.httpMethod() == "POST" && it.url().contains("/youtubei/v1/search") }
        assertTrue(String(assertNotNull(searches.first().dataToSend())).contains("#shorts"), "a search for #shorts")
        assertNotNull(first.next, "the search has more pages")
        Unit
    }

    @Test
    fun theFallbackSearchEndsWhenItsPagesBringNothingNew() = runBlocking {
        val engine = engine()
        val pages = mutableListOf(engine.start(ShortsOrigin.Home))
        while (pages.last().next != null) {
            assertTrue(pages.size < 10, "the queue ends")
            pages += engine.more(ShortsOrigin.Home, pages.last().next!!)
        }
        // the recording has two pages; the third request repeats the second, so its Shorts are all handed out already
        val ids = pages.flatMap { it.items }.map { it.id }
        assertEquals(shorts, ids)
        assertNull(pages.last().next)
        assertTrue(downloader.replay.unexpected.isEmpty(), downloader.replay.unexpected.toString())
    }
}
