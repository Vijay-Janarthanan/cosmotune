package com.cosmotune.watch

import com.cosmotune.watch.meta.TmdbMetadata
import com.cosmotune.watch.model.*
import com.cosmotune.watch.plugin.*
import com.cosmotune.watch.plugins.stremio.*
import com.cosmotune.watch.store.UnsealedWatchFiles
import com.cosmotune.watch.store.WatchStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*

class WatchDiscovery48Test {
    private open class Provider(override val id: String) : WatchPlugin {
        override val displayName = id
        override val badge = id
        override val kind = PluginKind.PLEX_FREE
        override val capabilities = setOf(Capability.CATALOG, Capability.SEARCH, Capability.STREAMS)
    }

    private fun repository(vararg sources: WatchPlugin, timeout: Long = 2_000): DefaultWatchRepository {
        val directory = Files.createTempDirectory("watch-discovery").toFile().also { it.deleteOnExit() }
        return DefaultWatchRepository(WatchConfig(OkHttpClient(), directory, null, tmdbKey = null, timeoutMs = timeout),
            WatchStore(File(directory, "watch.json"), UnsealedWatchFiles), builtIns = { _, _ -> sources.toList() })
    }

    @Test fun aSlowManifestCannotHoldAnUnrelatedCatalogue() = runBlocking<Unit> {
        val delivered = CompletableDeferred<Unit>()
        val fast = object : Provider("fast") {
            override suspend fun find(query: WatchQuery, currentYear: Int) =
                listOf(TitleSummary(WatchKey.tmdbFilm(4), TitleType.FILM, "Four"))
        }
        val late = object : Provider("late") {
            override suspend fun queryAbility(query: WatchQuery, currentYear: Int): QueryAbility {
                delivered.await()
                error("Offline")
            }
        }
        val repo = repository(late, fast)
        val query = WatchQuery("four", WatchKind.FILMS, sources = setOf("fast", "late"))
        val updates = repo.findAsAnswered(query, 2026).onEach { if (it.titles.isNotEmpty()) delivered.complete(Unit) }.toList()
        assertEquals(0, updates.first().failed)
        assertEquals("Four", updates.first().titles.single().name)
        assertEquals(1, updates.last().failed)
        assertEquals(1, updates.last().answered)
        assertFalse(updates.last().error)
        assertTrue(repo.find(query.copy(sources = setOf("late")), 2026).error)
    }

    @Test fun onlyFailedPageRetriesAndUsesItsRawCursorAndExtras() = runBlocking<Unit> {
        TestServer().use { s ->
            s.json("/manifest.json", """{"id":"local","name":"Local","resources":["catalog"],"types":["movie"],"catalogs":[
                {"type":"movie","id":"paged","name":"Paged","extra":[{"name":"search"},{"name":"genre"},{"name":"skip"}]},
                {"type":"movie","id":"single","name":"Single","extra":[{"name":"search"},{"name":"genre"}]},
                {"type":"movie","id":"bad","name":"Missing token","extra":[{"name":"genre"},{"name":"search"},{"name":"other","isRequired":true}]}
            ]}""")
            val tries = AtomicInteger()
            fun movie(i: Int) = """{"id":"tt$i","type":"movie","name":"Item $i","genres":["Action"]}"""
            s.json("/catalog/movie/single/", """{"metas":[${movie(3)}]}""")
            s.on("/catalog/movie/paged/") { req ->
                val path = req.path.orEmpty()
                when {
                    "skip=3" !in path -> MockResponse().setBody("""{"metas":[${movie(1)},${movie(1)},${movie(2)}]}""")
                    tries.getAndIncrement() == 0 -> MockResponse().setResponseCode(503)
                    else -> MockResponse().setBody("""{"metas":[${movie(4)}]}""")
                }
            }
            val plugin = StremioPlugin("local", "Local", "L", StremioClient(s.http(), s.url("/manifest.json")), setOf(Capability.CATALOG, Capability.SEARCH))
            val repo = repository(plugin)
            val q = WatchQuery("item", WatchKind.FILMS, genre = WatchGenre.ACTION, sources = setOf("local"))
            val first = repo.find(q, 2026)
            assertEquals(3, first.titles.size)
            assertEquals(2, first.catalogues.size)
            val page = first.catalogues.single { it.next != null }
            assertEquals(3, page.next)
            val failed = repo.moreSearch(first, page, 2026)
            assertEquals(1, failed.failed)
            assertEquals(first.titles, failed.titles)
            val retry = failed.catalogues.single { it.problem != null }
            assertEquals(3, retry.next)
            val final = repo.moreSearch(failed, retry, 2026)
            assertEquals(4, final.titles.size)
            assertEquals(0, final.failed)
            assertEquals(1, s.paths().count { "/single/" in it })
            assertTrue(s.paths().none { "/bad/" in it })
            assertEquals(2, s.paths().count { "skip=3" in it && "search=item" in it && "genre=Action" in it })
            val changed = repo.addProfile("Next viewer")!!
            repo.selectProfile(changed)
            assertFailsWith<IllegalArgumentException> { repo.moreSearch(first, page, 2026) }
        }
    }

    @Test fun tmdbUsesResponsePagingAndDoesNotCacheFailureAsNoTitles() = runBlocking<Unit> {
        TestServer().use { s ->
            s.on("/search/movie") { request ->
                val page = request.requestUrl!!.queryParameter("page")!!.toInt()
                if (page == 3) MockResponse().setResponseCode(503)
                else MockResponse().setBody("""{"total_pages":3,"results":[{"id":$page,"title":"Item $page"},{}]}""")
            }
            val provider = TmdbMetadata(s.http(), "test", baseUrl = s.base)
            val feed = provider.searchFeeds(WatchQuery("item", WatchKind.FILMS), 2026).single()
            val first = feed.read(feed.first)
            assertEquals(1, first.items.size)
            assertEquals(2, first.next)
            assertEquals(3, feed.read(2).next)
            assertFails { feed.read(3) }
        }
    }

    @Test fun aSelectiveRetryKeepsWorkingCopiesWithoutContactingOtherProviders() = runBlocking<Unit> {
        class Source(id: String) : Provider(id) {
            var calls = 0
            override suspend fun streams(target: PlayTarget): List<Stream> {
                calls++
                if (id == "timeout" && calls == 1) delay(4_000)
                if (id == "failure" && calls == 1) error("Unavailable")
                return listOf(Stream(StreamSource(id,id,id), "HD", url = "https://$id.example/video", protocol = StreamProtocol.HLS))
            }
        }
        val fast = Source("fast")
        val slow = Source("timeout")
        val failure = Source("failure")
        val repo = repository(fast, slow, failure, timeout = 250)
        val film = PlayTarget.Film(WatchKey.tmdbFilm(603), ExternalIds(tmdb = 603, imdb = "tt0133093"), "The Matrix", 1999, 136)
        val first = repo.sources(film).last()
        assertEquals(setOf("failure"), first.errors.keys)
        assertEquals(setOf("timeout"), first.timedOut)
        val states = repo.retrySources(first, setOf("timeout")).toList()
        assertEquals(first.streams, states.first().streams)
        assertEquals(2, states.last().streams.size)
        assertEquals(setOf("failure"), states.last().errors.keys)
        assertEquals(1, fast.calls)
        assertEquals(1, failure.calls)
        assertEquals(2, slow.calls)
    }
}
