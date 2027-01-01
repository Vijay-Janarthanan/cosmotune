package com.cosmotune.ui.watch

import com.cosmotune.watch.FakeWatchRepository
import com.cosmotune.watch.NextUp
import com.cosmotune.watch.WatchRepository
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WatchPlayNavigationTest {
    @Test fun lateEpisodeLookupCannotCoverSearchOrANewerChoice() = runBlocking {
        val pending = CompletableDeferred<NextUp?>()
        val slow = TitleSummary(WatchKey.tmdbSeries(1), TitleType.SERIES, "First")
        val fast = TitleSummary(WatchKey.tmdbSeries(2), TitleType.SERIES, "Second")
        val repository = object : WatchRepository by FakeWatchRepository() {
            override suspend fun nextUp(summary: TitleSummary): NextUp? =
                if (summary == slow) pending.await() else null
        }
        val actions = WatchActions(repository, this)
        try {
            WatchNav.go(WatchTab.HOME)
            actions.play(slow)
            yield()
            WatchNav.tapSearch()
            pending.complete(null)
            yield()
            assertEquals(WatchTab.SEARCH, WatchNav.tab.value)
            assertTrue(WatchNav.stack.value.isEmpty())
            actions.play(slow)
            actions.play(fast)
            yield()
            assertEquals(fast, (WatchNav.stack.value.single() as WatchRoute.Page).summary)
        } finally {
            pending.cancel()
            WatchNav.go(WatchTab.HOME)
        }
    }
}
