package com.cosmotune.ui.watch

import com.cosmotune.watch.FakeWatchRepository
import com.cosmotune.watch.HomeFilter
import com.cosmotune.watch.HomePage
import com.cosmotune.watch.HomePosition
import com.cosmotune.watch.HomeRow
import com.cosmotune.watch.WatchRepository
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugin.CatalogDef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

class WatchShelfStateTest {
    private val catalog = CatalogDef("test", "catalog", "Popular", TitleType.FILM)
    private val seed = HomeRow("plugin:test:catalog", "Popular", emptyList(), pluginId = "test", deferred = true, catalog = catalog)

    @Test fun filtersAndTabsOwnIndependentScrollAndPagingState() {
        val home = WatchHomeMemory(HomeFilter.ALL, 0)
        val films = WatchHomeMemory(HomeFilter.FILMS, 0)
        val drama = seed.copy(catalog = catalog.copy(extras = mapOf("genre" to "Drama")))
        val initial = home.shelf(seed)
        assertSame(initial, home.shelf(seed.copy()))
        assertNotSame(initial.rail, films.shelf(seed).rail)
        assertNotSame(initial.grid, home.shelf(drama).grid)
        assertNotSame(initial.rail, WatchHomeMemory(HomeFilter.ALL, 1).shelf(seed).rail)
    }

    @Test fun failedDeferredPageRemainsRetryableAndAnOldRevisionCannotAppend() = runBlocking<Unit> {
        val revision = MutableStateFlow(0L)
        var attempts = 0
        val source = object : WatchRepository by FakeWatchRepository() {
            override val sessionRevision = revision
            override suspend fun homePage(row: HomeRow, filter: HomeFilter, position: HomePosition, revision: Long): HomePage {
                if (++attempts == 1) return HomePage.failed(position, "Offline")
                val card = TitleSummary(WatchKey.film("test", "1"), TitleType.FILM, "Film")
                return HomePage.offset(listOf(card), position)
            }
        }
        val memory = WatchHomeMemory(HomeFilter.FILMS, revision.value)
        val shelf = memory.shelf(seed)
        shelf.request(source, memory, seed)
        assertNotNull(shelf.current(seed).error)
        assertEquals(HomePosition(), shelf.current(seed).next)
        shelf.request(source, memory, seed)
        assertEquals("Film", shelf.current(seed).items.single().name)
        revision.value++
        assertFailsWith<CancellationException> { shelf.request(source, memory, seed) }
        assertEquals(2, attempts)
        assertTrue(WatchHomeMemory(HomeFilter.FILMS, revision.value).shelf(seed).current(seed).items.isEmpty())
    }
}
