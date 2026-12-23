package com.cosmotune.video.ui

import com.cosmotune.video.model.Kiosk
import com.cosmotune.video.model.ListItem
import com.cosmotune.video.model.Page
import com.cosmotune.video.model.PageToken
import com.cosmotune.video.model.SearchFilter
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.source.VideoSource
import com.cosmotune.video.source.VideoSourceError
import com.cosmotune.video.ui.home.HomeCache
import com.cosmotune.video.ui.home.HomeModel
import com.cosmotune.video.ui.home.KioskPhase
import com.cosmotune.video.ui.home.KioskPages
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Home of plan task Y-17: what the screen is made of, read from the source (there is no window and no Compose test harness here),
 * and what its data holder does, run against the fakes. The planner has its own test in `:shared`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HomeStructureTest {

    // ---- The screen -------------------------------------------------------------------------------------------------------

    @Test fun homeColumnsFillTheWidthFromTwoToFive() {
        fun columns(width: Float) = com.cosmotune.video.ui.home.homeColumns(androidx.compose.ui.unit.Dp(width))
        assertEquals(2, columns(840f))
        assertEquals(3, columns(1060f))
        assertEquals(4, columns(1420f))
        assertEquals(5, columns(1800f))
        assertEquals(5, columns(3000f), "never more than five")
    }

    // ---- HomeModel, run against the fakes ---------------------------------------------------------------------------------

    /** The fake source with the kiosk and the details calls under the test's hand. */
    private class ScriptedSource(val inner: FakeVideoSource = FakeVideoSource()) : VideoSource by inner {
        var kioskScript: (suspend (String, PageToken?) -> Page<VideoItem>)? = null
        val kioskCalls = mutableListOf<String>()

        override suspend fun kiosk(id: String, page: PageToken?): Page<VideoItem> {
            kioskCalls += "$id@${page?.value}"
            return kioskScript?.invoke(id, page) ?: inner.kiosk(id, page)
        }

        var searchScript: (suspend (String, SearchFilter, PageToken?) -> Page<ListItem>)? = null
        override suspend fun search(query: String, filter: SearchFilter, page: PageToken?): Page<ListItem> =
            searchScript?.invoke(query, filter, page) ?: inner.search(query, filter, page)
    }

    private fun clockOf(now: LongArray): () -> Long = { now[0] }

    @Test fun verificationStopsBackgroundWatchLookupsAndPreservesSuccessfulSuggestions() = runTest {
        val ids = FakeVideoSource.videos.take(8).map { it.id }
        val now = longArrayOf(1_000)
        val cache = HomeCache()
        val source = FakeVideoSource()
        val model = HomeModel(source, backgroundScope, cache, clockOf(now))
        model.loadRelated(ids) { false }
        runCurrent()
        assertTrue(source.calls.isEmpty(), "the player already requested verification")
        source.failNext(VideoSourceError.BotCheck("verification required"))
        model.loadRelated(ids)
        runCurrent()
        assertEquals(3, source.calls.size, "only the first parallel batch")
        assertEquals(2, model.related.size)
        val back = HomeModel(source, backgroundScope, cache, clockOf(now))
        back.loadRelated(ids)
        runCurrent()
        assertEquals(3, source.calls.size, "returning Home does not start more requests")
        assertEquals(model.related, back.related)
        now[0] += HomeCache.RELATED_RETRY_MS
        back.loadRelated(ids)
        runCurrent()
        assertEquals(ids.toSet(), back.related.keys)
        assertEquals(9, source.calls.size, "six missing suggestions after the retry interval")
    }

    @Test fun startOffersTheSourcesKiosksAndShowsThePreferredOne() = runTest {
        val source = FakeVideoSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        assertEquals(KioskPhase.LOADING, model.phase)
        assertNull(model.kiosks)
        model.start("|", "gaming")
        runCurrent()
        assertEquals(FakeVideoSource.KIOSKS, model.kiosks)
        assertEquals("gaming", model.selectedId)
        assertEquals(KioskPhase.READY, model.phase)
        assertEquals(FakeVideoSource.KIOSK_PAGE_SIZE, model.items.size)
        assertEquals(listOf("kiosks()", "kiosk(gaming)"), source.calls)
    }

    @Test fun loadMoreAppendsThePagesWithoutRepeatsAndStopsAtTheEnd() = runTest {
        val source = ScriptedSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        val video = FakeVideoSource.videos
        source.kioskScript = { _, page ->
            when (page?.value) {
                null -> Page(video.subList(0, 3), PageToken("p2"))
                "p2" -> Page(video.subList(2, 6), PageToken("p3"))   // video 3 comes again
                else -> Page(video.subList(6, 8), null)
            }
        }
        model.start("|", "music")
        runCurrent()
        assertEquals(video.subList(0, 3).map { it.id }, model.items.map { it.id })
        model.loadMore()
        assertTrue(model.loadingMore, "a card skeleton stands at the end while the page is on its way")
        model.loadMore()   // asked again while loading: no second request
        runCurrent()
        assertFalse(model.loadingMore)
        assertEquals(video.subList(0, 6).map { it.id }, model.items.map { it.id }, "the repeated video is shown once, in place")
        model.loadMore()
        runCurrent()
        assertEquals(video.subList(0, 8).map { it.id }, model.items.map { it.id })
        model.loadMore()
        runCurrent()
        assertEquals(listOf("music@null", "music@p2", "music@p3"), source.kioskCalls, "nothing is asked for after the last page")
    }

    @Test fun aFailedPageKeepsTheTokenForTheNextTry() = runTest {
        val source = ScriptedSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        var fail = false
        source.kioskScript = { _, page ->
            if (page != null && fail) throw VideoSourceError.Network("down", null)
            if (page == null) Page(FakeVideoSource.videos.take(3), PageToken("p2")) else Page(FakeVideoSource.videos.drop(3).take(2), null)
        }
        model.start("|", "music")
        runCurrent()
        fail = true
        model.loadMore()
        runCurrent()
        assertEquals(3, model.items.size, "the cards stay")
        assertEquals(KioskPhase.READY, model.phase)
        assertFalse(model.loadingMore)
        fail = false
        assertTrue(model.moreError)
        model.loadMore()
        runCurrent()
        assertEquals(3, model.items.size, "automatic scrolling does not hammer a failed page")
        model.retryMore()
        runCurrent()
        assertEquals(5, model.items.size, "explicit retry resumes the same continuation without clearing useful cards")
    }

    @Test fun anAnswerForAKioskTheUserLeftIsDropped() = runTest {
        val source = ScriptedSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        val gate = CompletableDeferred<Unit>()
        source.kioskScript = { id, page ->
            if (id == "music" && page == null && !gate.isCompleted) gate.await()
            Page(listOf(FakeVideoSource.videos[if (id == "music") 0 else 1]), null)
        }
        model.start("|", "music")
        runCurrent()
        assertEquals(KioskPhase.LOADING, model.phase)
        model.select("gaming")
        runCurrent()
        assertEquals(listOf("fakevideo02"), model.items.map { it.id })
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals("gaming", model.selectedId)
        assertEquals(listOf("fakevideo02"), model.items.map { it.id }, "the late answer of the first kiosk does not replace the cards")
    }

    @Test fun aFailureShowsTheErrorStateAndTryAgainRecovers() = runTest {
        val source = FakeVideoSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        source.failNext(VideoSourceError.Network("down", null))
        model.start("|", "music")
        runCurrent()
        assertEquals(KioskPhase.FAILED, model.phase, "the kiosks did not come")
        assertNull(model.kiosks)
        model.retry()
        runCurrent()
        assertEquals(KioskPhase.READY, model.phase)
        assertEquals("music", model.selectedId)
        // a kiosk page that fails: the chips are there, the cards are not
        val scripted = ScriptedSource()
        val second = HomeModel(scripted, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        var failures = 1
        scripted.kioskScript = { id, page -> if (failures-- > 0) throw VideoSourceError.Parsing("changed", null) else scripted.inner.kiosk(id, page) }
        second.start("|", "movies")
        runCurrent()
        assertEquals(KioskPhase.FAILED, second.phase)
        assertEquals(FakeVideoSource.KIOSKS, second.kiosks, "the chips stay")
        second.retry()
        runCurrent()
        assertEquals(KioskPhase.READY, second.phase)
        assertEquals("movies", second.selectedId)
    }

    @Test fun anEmptyFirstPageIsTheEmptyStateToo() = runTest {
        val source = ScriptedSource()
        source.kioskScript = { _, _ -> Page(emptyList(), null) }
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        model.start("|", "live")
        runCurrent()
        assertEquals(KioskPhase.READY, model.phase)
        assertTrue(model.empty, "nothing came: the empty state")
        assertFalse(model.exhausted, "never the end-of-list note on an empty page")
        assertEquals("live", model.selectedId, "when every chart is empty the one asked for stays")
    }

    @Test fun anEmptyChartGivesWayToTheNextOneWithVideos() = runTest {
        val source = ScriptedSource()
        // The site's Music and Movies charts come back with nothing and no next page.
        source.kioskScript = { id, page -> if (id == "music" || id == "movies") Page(emptyList(), null) else source.inner.kiosk(id, page) }
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        model.start("|", "music")
        runCurrent()
        assertEquals(KioskPhase.READY, model.phase)
        assertEquals("gaming", model.selectedId, "Home opens on the next chart that has videos")
        assertTrue(model.items.isNotEmpty())
        assertFalse(model.empty)
        assertEquals(listOf("music@null", "gaming@null"), source.kioskCalls)
        // A chip asks for its own chart only: Music stays empty and says so when a search has nothing either.
        source.searchScript = { _, _, _ -> Page(emptyList(), null) }
        model.select("music")
        runCurrent()
        assertEquals("music", model.selectedId)
        assertTrue(model.empty)
        // Back to All: it draws on the chart that has videos again, from what is already loaded.
        model.showAll()
        runCurrent()
        assertEquals("gaming", model.selectedId)
        assertFalse(model.empty)
        assertEquals(listOf("music@null", "gaming@null"), source.kioskCalls, "both answers were kept: nothing is asked again")
        // Coming back to Home shows the chart that has videos at once.
        val cache = HomeCache().apply {
            reset("|"); kiosks = FakeVideoSource.KIOSKS
            pages["music"] = KioskPages(emptyList(), null, 1_000)
            pages["gaming"] = KioskPages(FakeVideoSource.videos.take(3), null, 1_000)
        }
        val again = HomeModel(source, backgroundScope, cache, clockOf(longArrayOf(2_000)))
        again.restore("|", "music", emptyList())
        assertEquals("gaming", again.selectedId)
        assertEquals(3, again.items.size)
    }

    @Test fun aTopicWhoseChartIsRefusedOrEmptyIsFilledFromASearch() = runTest {
        for (refused in listOf(true, false)) {
            val source = ScriptedSource()
            // The charts service answers 403 to an app without an account, or a chart with nothing in it.
            source.kioskScript = { id, page ->
                if (id == "gaming") source.inner.kiosk(id, page)
                else if (refused) throw VideoSourceError.Parsing("403", null)
                else Page(emptyList(), null)
            }
            val asked = mutableListOf<String>()
            val found = FakeVideoSource.videos.take(4)
            source.searchScript = { query, filter, page ->
                asked += "$query|$filter|${page?.value}"
                if (page == null) Page(found.take(2).map { ListItem.Video(it) }, PageToken("more")) else Page(found.drop(2).map { ListItem.Video(it) }, null)
            }
            val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
            model.start("|", "gaming")
            runCurrent()
            assertTrue(asked.isEmpty(), "a chart with videos needs no search")
            model.select("music")
            runCurrent()
            assertEquals(KioskPhase.READY, model.phase)
            assertEquals("music", model.selectedId)
            assertEquals(found.take(2), model.items)
            assertFalse(model.initialError)
            // Its next page comes from the search too, never from the chart.
            model.loadMore()
            runCurrent()
            assertEquals(found, model.items)
            assertEquals(1, asked.map { it.substringBefore('|') }.toSet().size)
            assertEquals(listOf("VIDEOS|null", "VIDEOS|more"), asked.map { it.substringAfter('|') })
            assertEquals(1, source.kioskCalls.count { it.startsWith("music") })
        }
    }

    @Test fun aFailedChartIsAnErrorNotAFallback() = runTest {
        val source = ScriptedSource()
        source.kioskScript = { _, _ -> throw VideoSourceError.Network("offline", null) }
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        model.start("|", "music")
        runCurrent()
        assertEquals(KioskPhase.FAILED, model.phase)
        assertEquals(listOf("music@null"), source.kioskCalls, "a failure does not walk every chart")
        assertFalse(model.empty)
    }

    @Test fun repeatedKioskTokenStopsAndARefreshFailureKeepsLoadedCards() = runTest {
        val source = ScriptedSource()
        var fail = false
        source.kioskScript = { _, _ ->
            if (fail) throw VideoSourceError.Network("offline", null)
            Page(FakeVideoSource.videos.take(2), PageToken("repeat"))
        }
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        model.start("IN|ta", "music"); runCurrent()
        model.loadMore(); runCurrent()
        assertTrue(model.repeatedPage); assertTrue(model.exhausted)
        repeat(4) { model.loadMore() }; runCurrent()
        assertEquals(listOf("music@null", "music@repeat"), source.kioskCalls)
        fail = true; model.retry(); runCurrent()
        assertEquals(2, model.items.size); assertEquals(KioskPhase.READY, model.phase); assertTrue(model.initialError)
    }

    @Test fun restoreFillsTheStateFromTheCacheInTheFirstFrameWithoutStartingAnything() = runTest {
        val now = longArrayOf(1_000)
        val cache = HomeCache()
        val source = FakeVideoSource()
        val ids = listOf("fakevideo01", "fakevideo02")
        val first = HomeModel(source, backgroundScope, cache, clockOf(now))
        first.start("IN|ta", "gaming")
        first.loadRelated(ids)
        runCurrent()
        val calls = source.calls.size

        val back = HomeModel(source, backgroundScope, cache, clockOf(now))
        back.restore("IN|ta", "gaming", ids)
        assertEquals(KioskPhase.READY, back.phase)
        assertEquals("gaming", back.selectedId)
        assertEquals(first.items, back.items)
        assertEquals(FakeVideoSource.KIOSKS, back.kiosks)
        assertEquals(ids, back.related.keys.toList())
        runCurrent()
        assertEquals(calls, source.calls.size, "restoring asks for nothing")

        // nothing cached, or another region: restore leaves the placeholders
        val empty = HomeModel(source, backgroundScope, HomeCache(), clockOf(now))
        empty.restore("IN|ta", "gaming", ids)
        assertEquals(KioskPhase.LOADING, empty.phase)
        assertNull(empty.kiosks)
        assertTrue(empty.related.isEmpty())
        val later = longArrayOf(1_000 + HomeCache.PAGES_TTL_MS)
        // pages older than ten minutes are shown too, and start asks for the first page again behind them
        val stale = HomeModel(source, backgroundScope, cache, clockOf(later))
        stale.restore("IN|ta", "gaming", ids)
        assertEquals(KioskPhase.READY, stale.phase, "a return is never blank")
        assertEquals(first.items, stale.items)
        val before = source.calls.size
        stale.start("IN|ta", "gaming")
        assertEquals(KioskPhase.READY, stale.phase)
        runCurrent()
        assertEquals(before + 1, source.calls.size, "the stale first page is fetched again")
        val region = HomeModel(source, backgroundScope, cache, clockOf(now))
        region.restore("DE|de", "gaming", ids)
        assertEquals(KioskPhase.LOADING, region.phase, "another region has other charts")
        assertTrue(region.related.isEmpty())
    }

    @Test fun theKioskIsTheOnlyThingTheSourceIsAskedForAtStart() = runTest {
        val source = FakeVideoSource()
        val model = HomeModel(source, backgroundScope, HomeCache(), clockOf(longArrayOf(1_000)))
        model.start("|", "podcasts")
        runCurrent()
        assertEquals(setOf("kiosks", "kiosk"), source.calls.map { it.substringBefore("(") }.toSet())
        assertEquals(Kiosk("podcasts", "Podcasts"), model.kiosks?.first { it.id == model.selectedId })
    }

}
