package com.cosmotune.video.ui

import androidx.compose.ui.unit.IntSize
import com.cosmotune.video.library.FakeVideoLibrary
import com.cosmotune.video.model.PageToken
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.player.FakeVideoPlayback
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.VideoScale
import com.cosmotune.video.player.VideoUiError
import com.cosmotune.video.shorts.FakeShortsFeed
import com.cosmotune.video.shorts.ShortsFeed
import com.cosmotune.video.shorts.ShortsOrigin
import com.cosmotune.video.shorts.ShortsPage
import com.cosmotune.video.ui.shorts.HeartBurstCurve
import com.cosmotune.video.ui.shorts.ShortsController
import com.cosmotune.video.ui.shorts.ShortsQueue
import com.cosmotune.video.ui.shorts.ShortsSession
import com.cosmotune.video.ui.shorts.shortsScale
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The Shorts screens of plan task Y-31 (spec 5.0, 5.15): what cannot be seen without a window is pinned by reading the source (the
 * pager's keys and settled page, the surface, the playhead read only while drawing, solid glass, the stubs' signatures, the branch line
 * and the graph lines), and the logic is run on the fakes of `:shared` (the queue, the controller, the scale, the step gate, the heart's
 * curve, the grid's numbers).
 */
class ShortsStructureTest {
    private fun read(path: String) = VideoSourceContract.read(path)
    private val dir = "video/src/jvmSharedMain/kotlin/com/cosmotune/video/ui/shorts"
    private fun shorts(name: String) = read("$dir/$name.kt")

    @BeforeTest @AfterTest fun forget() = ShortsSession.reset()

    // ---- The queue -----------------------------------------------------------------------------------------------------------

    @Test fun aFailedLoadOffersTryAgainAndRetries() = runTest {
        var fail = true
        val inner = FakeShortsFeed()
        val feed = object : ShortsFeed {
            override suspend fun start(origin: ShortsOrigin, seed: List<VideoItem>): ShortsPage =
                if (fail) throw IllegalStateException("offline") else inner.start(origin, seed)
            override suspend fun more(origin: ShortsOrigin, token: PageToken): ShortsPage = inner.more(origin, token)
        }
        val queue = ShortsQueue(feed, ShortsOrigin.Subscriptions, emptyList())
        queue.start()
        assertTrue(queue.failed)
        assertEquals(1, queue.pageCount, "the failure page with Try again")
        assertFalse(queue.wantsMore(0), "no automatic retry")
        fail = false
        queue.more()
        assertFalse(queue.failed)
        assertEquals(FakeShortsFeed.PAGE_SIZE, queue.items.size)
    }

    /** A source whose first pages are empty but say there is more: the charts refused it and nothing was watched yet. */
    private class EmptyAtFirst(private val empty: Int, private val shorts: List<VideoItem>) : ShortsFeed {
        var asked = 0
        private fun page(): ShortsPage = if (asked++ < empty) ShortsPage(emptyList(), PageToken("p$asked")) else ShortsPage(shorts, PageToken("p$asked"))
        override suspend fun start(origin: ShortsOrigin, seed: List<VideoItem>): ShortsPage = page()
        override suspend fun more(origin: ShortsOrigin, token: PageToken): ShortsPage = page()
    }

    @Test fun anEmptyFirstPageWithMoreToComeGoesOnToTheShorts() = runTest {
        val shorts = FakeShortsFeed().start(ShortsOrigin.Subscriptions, emptyList()).items
        val feed = EmptyAtFirst(2, shorts)
        val queue = ShortsQueue(feed, ShortsOrigin.Subscriptions, emptyList())
        queue.start()
        assertEquals(shorts, queue.items, "nothing on screen changes with an empty page, so nobody else would ask again")
        assertEquals(3, feed.asked, "and it stops at the first page that has Shorts")
    }

    @Test fun aSourceThatOnlyEverSendsEmptyPagesEndsInsteadOfLoadingForever() = runTest {
        val feed = EmptyAtFirst(Int.MAX_VALUE, emptyList())
        val queue = ShortsQueue(feed, ShortsOrigin.Subscriptions, emptyList())
        queue.start()
        assertTrue(queue.ended)
        assertTrue(feed.asked < 10, "asked ${feed.asked} times")
    }

    /** A source that sends the given pages one after the other, and then says there is no more. */
    private class PageByPage(private val pages: List<List<VideoItem>>) : ShortsFeed {
        var asked = 0
        private fun page(): ShortsPage = pages[asked++].let { ShortsPage(it, if (asked < pages.size) PageToken("p$asked") else null) }
        override suspend fun start(origin: ShortsOrigin, seed: List<VideoItem>) = page()
        override suspend fun more(origin: ShortsOrigin, token: PageToken) = page()
    }

    private val manyShorts = FakeShortsFeed().start().let { first -> (0 until 40).map { first.first().copy(id = "short%06d".format(it)) } }
    private fun FakeShortsFeed.start(): List<VideoItem> = kotlinx.coroutines.runBlocking { start(ShortsOrigin.Subscriptions, emptyList()).items }

    @Test fun aPageOfShortsAlreadyInTheQueueIsPassedOver() = runTest {
        val feed = PageByPage(listOf(manyShorts.take(10), manyShorts.take(10), manyShorts.subList(10, 20)))
        val queue = ShortsQueue(feed, ShortsOrigin.Subscriptions, emptyList())
        queue.start()
        queue.more()
        assertEquals(manyShorts.take(20), queue.items)
    }

    @Test fun shortPagesAreFollowedUntilEnoughStandAhead() = runTest {
        val feed = PageByPage(listOf(manyShorts.take(10), manyShorts.subList(10, 11), manyShorts.subList(11, 12), manyShorts.subList(12, 30), manyShorts.subList(30, 40)))
        val queue = ShortsQueue(feed, ShortsOrigin.Subscriptions, emptyList())
        queue.start()
        queue.fill { 9 }
        assertEquals(manyShorts.take(30), queue.items)
        assertEquals(4, feed.asked, "and no further than it needs")
    }

    // ---- Small pure pieces ----------------------------------------------------------------------------------------------------

    @Test fun pagingAndReturningFromTheBrowserDoNotRetryABlockedShort() {
        val playback = FakeVideoPlayback()
        val controller = ShortsController(playback, FakeVideoLibrary(), {}, {}, {})
        controller.onSettled("fakeshort01", null)
        playback.update { it.copy(status = PlayerStatus.ERROR, playing = false, error = VideoUiError.BOT) }
        controller.onSettled("fakeshort01", "fakeshort02")
        controller.onForeground(false)
        controller.onForeground(true)
        assertEquals(listOf("play(fakeshort01)", "onUiVisible(false)", "onUiVisible(true)"), playback.calls)
        assertEquals(VideoUiError.BOT, playback.state.value.error)
        controller.onSettled("fakeshort02", "fakeshort03")
        assertEquals("play(fakeshort02)", playback.calls.last())
    }

    @Test fun aVideoWithinFivePercentOfTheScreensShapeFillsItElseFits() {
        val phone = IntSize(1080, 2340)                                   // 9:19.5
        assertEquals(VideoScale.FIT, shortsScale(9f / 16f, phone), "a 9:16 Short on a tall phone: whole, with bars")
        assertEquals(VideoScale.FILL, shortsScale(1080f / 2340f * 1.04f, phone), "within 5 %")
        assertEquals(VideoScale.FILL, shortsScale(9f / 16f, IntSize(900, 1600)))
        assertEquals(VideoScale.FIT, shortsScale(16f / 9f, phone), "a landscape video in the pager")
        assertEquals(VideoScale.FIT, shortsScale(9f / 16f, IntSize.Zero))
    }

    @Test fun theHeartGrowsSettlesAndFades() {
        assertEquals(0.6f, HeartBurstCurve.scale(0f, reduced = false), 1e-4f)
        assertEquals(1.2f, HeartBurstCurve.scale(0.4f, reduced = false), 1e-4f)
        assertEquals(1f, HeartBurstCurve.scale(0.6f, reduced = false), 1e-4f)
        assertEquals(1f, HeartBurstCurve.scale(1f, reduced = false), 1e-4f)
        assertEquals(0f, HeartBurstCurve.alpha(0f, reduced = false), 1e-4f)
        assertEquals(1f, HeartBurstCurve.alpha(0.3f, reduced = false), 1e-4f)
        assertEquals(0f, HeartBurstCurve.alpha(1f, reduced = false), 1e-4f)
        assertEquals(1f, HeartBurstCurve.scale(0.2f, reduced = true), "reduced motion: no scale")
        assertEquals(0.5f, HeartBurstCurve.alpha(0.5f, reduced = true), 1e-4f)
    }

}
