package com.cosmotune.watch

import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugin.CatalogDef
import com.cosmotune.watch.plugin.Capability
import com.cosmotune.watch.plugin.PluginKind
import com.cosmotune.watch.plugin.WatchPlugin
import com.cosmotune.watch.store.UnsealedWatchFiles
import com.cosmotune.watch.store.WatchStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WatchHomeRowsTest {
    /** An add-on with seven catalogues, each answering three titles of its own. */
    private class ManyCatalogues : WatchPlugin {
        override val id = "many"
        override val kind = PluginKind.STREMIO_ADDON
        override val displayName = "Many"
        override val badge = "MANY"
        override val capabilities = setOf(Capability.CATALOG)
        val asked = mutableListOf<String>()
        override suspend fun catalogs() = (1..7).map { CatalogDef(id, "movie/c$it", "Catalogue $it", TitleType.FILM) }
        override suspend fun catalogPage(catalog: CatalogDef, skip: Int): List<TitleSummary> {
            asked += catalog.id
            return (1..3).map { TitleSummary(WatchKey.film(id, "${catalog.id}-$skip-$it"), TitleType.FILM, "${catalog.name} $it") }
        }
    }

    // Nothing leaves the test: the metadata rows and probes find no network and answer nothing.
    private val offline = OkHttpClient.Builder().addInterceptor(Interceptor { throw IOException("offline") }).build()

    private class Catalogue(
        override val id: String = "fixture",
        private val count: Int = 1,
        private val page: suspend (String, Int) -> List<String>,
    ) : WatchPlugin {
        override val kind = PluginKind.STREMIO_ADDON
        override val displayName = id
        override val badge = id
        override val capabilities = setOf(Capability.CATALOG)
        override suspend fun catalogs() = (1..count).map { CatalogDef(id, "$it", "Shelf $it", TitleType.FILM) }
        override suspend fun catalogPage(catalog: CatalogDef, skip: Int) = page(catalog.id, skip).map {
            TitleSummary(WatchKey.film(id, it), TitleType.FILM, it)
        }
    }

    private fun fixture(vararg plugins: WatchPlugin, block: suspend DefaultWatchRepository.() -> Unit) = runBlocking<Unit> {
        val root = Files.createTempDirectory("watch-home").toFile()
        val repo = DefaultWatchRepository(WatchConfig(offline, root, null),
            WatchStore(root.resolve("watch.json"), UnsealedWatchFiles), builtIns = { _, _ -> plugins.toList() })
        try { withTimeout(8_000) { repo.block() } } finally {
            repo.close()
            root.deleteRecursively()
        }
    }

    @Test fun rawPositionsSurviveDuplicateCardsAndARejectedAppend() {
        val offsets = mutableListOf<Int>()
        var fail = true
        val raw = listOf("A", "B", "A", "C", "C", "C", "C", "D", "E")
        fixture(Catalogue { _, skip ->
            offsets += skip
            if (skip == 4 && fail) { fail = false; throw IOException("offline") }
            raw.drop(skip).take(4)
        }) {
            val filter = HomeFilter.FILMS
            val first = home(filter).rows.single { it.pluginId == "fixture" }
            assertEquals(listOf("A", "B", "C"), first.items.map { it.name })
            assertEquals(4, first.consumed)
            val rejected = loadShelf(first, filter, sessionRevision.value)
            assertEquals(first.items, rejected.items)
            assertEquals(first.next, rejected.next)
            assertNotNull(rejected.error)
            val next = loadShelf(rejected, filter, sessionRevision.value)
            val last = loadShelf(next, filter, sessionRevision.value)
            assertEquals(listOf("A", "B", "C", "D", "E"), last.items.map { it.name })
            assertEquals(listOf(0, 4, 4, 8), offsets)
            assertNull(loadShelf(last, filter, sessionRevision.value).next)
        }
    }

    @Test fun aRepeatingProviderPausesAfterThreePagesAndCanContinue() {
        val offsets = mutableListOf<Int>()
        fixture(Catalogue { _, skip -> offsets += skip; listOf(if (skip < 4) "A" else "B") }) {
            val first = home(HomeFilter.FILMS).rows.single { it.pluginId == "fixture" }
            val held = loadShelf(first, HomeFilter.FILMS, sessionRevision.value)
            assertEquals(listOf(0, 1, 2, 3), offsets)
            assertNotNull(held.error)
            assertEquals(4, held.next?.offset)
            val next = loadShelf(held, HomeFilter.FILMS, sessionRevision.value)
            assertEquals(listOf("A", "B"), next.items.map { it.name })
            assertNull(next.error)
        }
    }

    @Test fun theFifthShelfCanBeFirstToHaveContent() =
        fixture(Catalogue(count = 6) { id, _ -> if (id == "5") listOf("Visible") else emptyList() }) {
            val result = home(HomeFilter.FILMS)
            assertFalse(result.empty)
            assertEquals("Visible", result.rows.first { it.items.isNotEmpty() }.items.single().name)
            assertTrue(result.rows.single { it.id == "plugin:fixture:6" }.deferred)
        }

    @Test fun oneReadyShelfIsPublishedBeforeAnotherSourceCanFinish() {
        val waiting = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val slow = Catalogue("slow") { _, _ -> waiting.complete(Unit); release.await(); error("failed") }
        val fast = Catalogue("fast") { _, _ -> waiting.await(); listOf("Ready") }
        fixture(slow, fast) {
            val early = homeUpdates(HomeFilter.FILMS).first { it.rows.any { row -> row.items.isNotEmpty() } }
            assertFalse(release.isCompleted)
            assertTrue(early.rows.first { it.pluginId == "slow" }.pending)
            assertEquals("Ready", early.rows.first { it.pluginId == "fast" }.items.single().name)
            release.complete(Unit)
        }
    }

    @Test fun failedRefreshKeepsTheLastGoodShelfAndRetriesOnlyIt() {
        var failed = false
        val calls = mutableListOf<String>()
        fixture(Catalogue(count = 2) { id, _ ->
            calls += id
            if (id == "1" && failed) throw IOException("offline")
            listOf("Card $id")
        }) {
            val previous = home(HomeFilter.FILMS)
            failed = true
            val row = homeUpdates(HomeFilter.FILMS, previous).last().rows.single { it.id == "plugin:fixture:1" }
            assertNotNull(row.error)
            assertEquals("Card 1", row.items.single().name)
            failed = false
            calls.clear()
            val ready = loadShelf(row, HomeFilter.FILMS, sessionRevision.value)
            assertEquals(listOf("1"), calls)
            assertNull(ready.error)
        }
    }

    @Test fun switchingViewerRejectsLatePagesAndSavedCardsWithTheSameShelfId() {
        val waiting = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var label = "Alice"
        fixture(Catalogue { _, offset ->
            val current = label
            if (offset == 2) { waiting.complete(Unit); release.await() }
            listOf("$current $offset")
        }) {
            val rev = sessionRevision.value
            val saved = home(HomeFilter.FILMS)
            val first = saved.rows.single { it.pluginId == "fixture" }
            val second = loadShelf(first, HomeFilter.FILMS, rev)
            assertEquals(listOf("Alice 0", "Alice 1"), second.items.map { it.name })
            val bob = assertNotNull(addProfile("Bob"))
            kotlinx.coroutines.coroutineScope {
                val late = async { loadShelf(second, HomeFilter.FILMS, rev) }
                waiting.await()
                assertTrue(selectProfile(bob))
                label = "Bob"
                release.complete(Unit)
                assertFailsWith<CancellationException> { late.await() }
            }
            val firstSnapshot = homeUpdates(HomeFilter.FILMS, saved).first()
            assertTrue(firstSnapshot.rows.flatMap { it.items }.isEmpty())
            val next = home(HomeFilter.FILMS).rows.single { it.pluginId == "fixture" }
            assertEquals(first.id, next.id)
            assertEquals("Bob 0", next.items.single().name)
            assertTrue(rev < sessionRevision.value)
        }
    }

    @Test fun shelfLayoutPersistsPerTabAndViewerWithoutChangingPlaybackOrder() =
        fixture(Catalogue("one", 3) { id, _ -> listOf(id) }, Catalogue("two") { _, _ -> listOf("Extra") }) {
            val before = activePlugins().map { it.id }
            val rows = home(HomeFilter.FILMS).rows.filter { it.pluginId == "one" }
            val layout = ShelfLayout().move(rows, rows.last().id, -1).pin(rows[1].id).hide(rows.first().id)
            setShelfLayout(HomeFilter.FILMS, layout, sessionRevision.value)
            val sources = WatchSourcePreferences("Tamil", 1080, "English", listOf("two", "one"))
            setSourcePreferences(sources, sessionRevision.value)
            assertEquals(rows[1].id, layout.arrange(rows).first().id)
            assertEquals(before, activePlugins().map { it.id })
            assertNull(preferences.value.shelves[HomeFilter.SERIES])
            val viewer = assertNotNull(addProfile("Second"))
            assertTrue(selectProfile(viewer))
            assertTrue(preferences.value.shelves.isEmpty())
            assertEquals(WatchSourcePreferences(), preferences.value.sources)
            assertTrue(selectProfile("default"))
            assertEquals(sources, preferences.value.sources)
            assertEquals(layout, preferences.value.shelves[HomeFilter.FILMS])
        }

    @Test fun everyCatalogueOfAnAddOnIsARowAndThoseAfterTheFirstFewLoadWhenAsked() = runBlocking {
        val root = Files.createTempDirectory("watch-rows").toFile()
        try {
            val plugin = ManyCatalogues()
            val repository = DefaultWatchRepository(WatchConfig(offline, root, root.resolve("cache")),
                WatchStore(root.resolve("watch.json"), UnsealedWatchFiles), builtIns = { _, _ -> listOf(plugin) })
            val rows = repository.home(HomeFilter.ALL).rows.filter { it.pluginId == "many" }
            assertEquals((1..7).map { "Catalogue $it" }, rows.map { it.title }, "all seven, in the add-on's order")
            assertTrue(rows.take(4).all { !it.deferred && it.items.size == 3 }, "the first four come with the home")
            assertTrue(rows.drop(4).all { it.deferred && it.items.isEmpty() }, "the rest wait to be scrolled to")
            assertEquals(4, plugin.asked.size, "the home did not wait for the others")
            assertFalse(repository.home(HomeFilter.ALL).empty)

            val later = repository.rowPage(rows[6].id, 0)
            assertEquals(listOf("Catalogue 7 1", "Catalogue 7 2", "Catalogue 7 3"), later.map { it.name })
        } finally {
            root.deleteRecursively()
        }
    }
}
