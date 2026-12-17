package com.cosmotune.watch

import com.cosmotune.watch.meta.TmdbMetadata
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.plugin.Capability
import com.cosmotune.watch.plugin.CatalogDef
import com.cosmotune.watch.plugin.PluginKind
import com.cosmotune.watch.plugin.UserSourceSpec
import com.cosmotune.watch.plugins.servers.PlexPlugin
import com.cosmotune.watch.plugins.servers.ServerSession
import com.cosmotune.watch.plugins.stremio.StremioClient
import com.cosmotune.watch.plugins.stremio.StremioPlugin
import com.cosmotune.watch.store.StoredSource
import com.cosmotune.watch.store.UnsealedWatchFiles
import com.cosmotune.watch.store.WatchStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse

class WatchProviderPagingTest {
    @Test fun twentyTmdbRecordsIncludingOneInvalidCardAdvanceToPageTwo() = runBlocking<Unit> {
        TestServer().use { server ->
            val valid = (1..19).joinToString(",") { """{"id":$it,"title":"Title $it"}""" }
            server.on("/discover/movie") { request ->
                val second = request.requestUrl?.queryParameter("page") == "2"
                MockResponse().setBody(if (second) """{"total_pages":2,"results":[{"id":21,"title":"Last"}]}"""
                    else """{"total_pages":2,"results":[$valid,{}]}""")
            }
            val provider = TmdbMetadata(server.http(), "test", baseUrl = server.base)
            val row = provider.shelves(TitleType.FILM, listOf("ta", "ta")).single { it.id.endsWith(":ta") }
            assertTrue(row.ranked && row.pageable)
            val first = provider.homeBatch(row.id, HomePosition())
            assertEquals(19, first.items.size)
            assertEquals(20, first.consumed)
            val last = provider.homeBatch(row.id, assertNotNull(first.next))
            assertEquals("Last", last.items.single().name)
            assertTrue(last.exhausted)
            assertEquals(listOf("1", "2"), server.requests.map { it.requestUrl?.queryParameter("page") })
        }
    }

    @Test fun stremioDoesNotPageFixedCataloguesAndRetainsOptionsAcrossPagedRequests() = runBlocking<Unit> {
        TestServer().use { server ->
            server.json("/manifest.json", """{"id":"fixture","resources":["catalog"],"types":["movie"],"catalogs":[
                {"type":"movie","id":"fixed"},
                {"type":"movie","id":"more","extra":[{"name":"genre","options":["Drama"]},{"name":"skip","isRequired":true}]},
                {"type":"movie","id":"region","extra":[{"name":"region","isRequired":true}]}
            ]}""")
            server.json("/catalog/movie/fixed.json", """{"metas":[{"id":"tt1","type":"movie","name":"A"}]}""")
            server.json("/catalog/movie/more/genre=Drama&skip=0.json", """{"metas":[{},{"id":"tt2","type":"movie","name":"B"}]}""")
            server.json("/catalog/movie/more/genre=Drama&skip=2.json", """{"metas":[]}""")
            val plugin = StremioPlugin("st", "Fixture", "ST", StremioClient(server.http(), server.url("/manifest.json")), setOf(Capability.CATALOG))
            val catalogs = plugin.catalogs()
            assertEquals(listOf("movie/fixed", "movie/more"), catalogs.map { it.id })
            assertTrue(plugin.catalogBatch(catalogs.first(), HomePosition()).exhausted)
            assertTrue(plugin.catalogPage(catalogs.first(), 1).isEmpty())
            assertEquals(1, server.paths().count { it.startsWith("/catalog/movie/fixed") })
            val more = catalogs.last().copy(extras = mapOf("genre" to "Drama"))
            val page = plugin.catalogBatch(more, HomePosition())
            assertEquals("B", page.items.single().name)
            assertEquals(2, page.consumed)
            assertTrue(plugin.catalogBatch(more, assertNotNull(page.next)).exhausted)
            assertFailsWith<IllegalArgumentException> {
                plugin.catalogBatch(more.copy(extras = mapOf("genre" to "Other")), HomePosition())
            }
        }
    }

    @Test fun plexUsesTheRawRecordCountAndStopsAtTheServerTotal() = runBlocking<Unit> {
        TestServer().use { server ->
            server.on("/catalog") { request ->
                val offset = request.requestUrl?.queryParameter("X-Plex-Container-Start")
                val items = if (offset == "0") """{},{"type":"movie","ratingKey":"a","title":"A"}"""
                    else """{"type":"movie","ratingKey":"b","title":"B"}"""
                MockResponse().setBody("""{"MediaContainer":{"totalSize":3,"Metadata":[$items]}}""")
            }
            val plugin = PlexPlugin("plex-test", "Fixture", "PLX", PluginKind.PLEX_SERVER, server.http(), server.base, { "token" }, "client")
            val catalog = CatalogDef(plugin.id, "/catalog", "Films", TitleType.FILM)
            val first = plugin.catalogBatch(catalog, HomePosition())
            assertEquals(1, first.items.size)
            val last = plugin.catalogBatch(catalog, assertNotNull(first.next))
            assertEquals(listOf("0", "2"), server.requests.map { it.requestUrl?.queryParameter("X-Plex-Container-Start") })
            assertTrue(last.exhausted)
        }
    }

    @Test fun jellyfinChangingSignInOnTheSameServerAndLibraryStartsFresh() = runBlocking<Unit> {
        TestServer().use { server ->
            server.json("/manifest.json", """{"id":"offline","catalogs":[]}""")
            server.json("/System/Info/Public", """{"Id":"host"}""")
            server.json("/Users/AuthenticateByName", """{"AccessToken":"other","User":{"Id":"same-user-id"}}""")
            server.json("/Users/same-user-id/Views", """{"Items":[{"Id":"shared","CollectionType":"movies","Name":"Films"}]}""")
            server.on("/Users/same-user-id/Items") { request ->
                val account = if (request.getHeader("X-Emby-Token") == "shared") "One" else "Two"
                val offset = request.requestUrl?.queryParameter("StartIndex")
                val raw = if (offset == "0") """{},{"Type":"Movie","Id":"a","Name":"$account A"}"""
                    else """{"Type":"Movie","Id":"b","Name":"$account B"}"""
                MockResponse().setBody("""{"TotalRecordCount":3,"Items":[$raw]}""")
            }
            val root = Files.createTempDirectory("watch-signin").toFile()
            val store = WatchStore(root.resolve("watch.json"), UnsealedWatchFiles)
            val source = StoredSource("jf-test", UserSourceSpec.Jellyfin(server.base, "one", ""),
                ServerSession("shared", "same-user-id", serverId = "host"), addedAtMs = 1)
            store.update { it.copy(sources = listOf(source)) }
            val config = WatchConfig(OkHttpClient(), root, null, endpoints = Endpoints(cinemeta = server.url("/manifest.json")))
            val repo = DefaultWatchRepository(config, store, builtIns = { _, _ -> emptyList() })
            try {
                val revision = repo.sessionRevision.value
                val old = repo.home(HomeFilter.FILMS)
                assertEquals(2, old.rows.single().next?.offset)
                val full = repo.loadShelf(old.rows.single(), HomeFilter.FILMS, revision)
                assertEquals(listOf("One A", "One B"), full.items.map { it.name })
                assertNull(full.next)
                assertNull(repo.signInForProfile(source.id, "two", "test"))
                assertTrue(repo.sessionRevision.value > revision)
                assertNotEquals(old.cacheScope, repo.homeCacheScope)
                assertFailsWith<CancellationException> { repo.loadShelf(old.rows.single(), HomeFilter.FILMS, revision) }
                val initial = repo.homeUpdates(HomeFilter.FILMS, old).first()
                assertTrue(initial.rows.flatMap { it.items }.isEmpty())
                val fresh = repo.home(HomeFilter.FILMS)
                assertEquals(full.id, fresh.rows.single().id)
                assertEquals(listOf("Two A"), fresh.rows.single().items.map { it.name })
                val signedIn = repo.sessionRevision.value
                repo.useSharedSignIn(source.id)
                assertTrue(repo.sessionRevision.value > signedIn)
                assertEquals("One A", repo.home(HomeFilter.FILMS).rows.single().items.single().name)
            } finally {
                repo.close()
                root.deleteRecursively()
            }
        }
    }
}
