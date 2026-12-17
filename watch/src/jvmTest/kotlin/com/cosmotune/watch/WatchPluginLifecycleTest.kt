package com.cosmotune.watch

import com.cosmotune.watch.model.*
import com.cosmotune.watch.plugin.AddSourceResult
import com.cosmotune.watch.plugin.Capability
import com.cosmotune.watch.plugin.UserSourceSpec.NuvioScript
import com.cosmotune.watch.plugins.nuvio.NuvioPackages
import com.cosmotune.watch.plugins.nuvio.NuvioScriptPlugin
import com.cosmotune.watch.plugins.stremio.StremioClient
import com.cosmotune.watch.plugins.stremio.StremioPlugin
import com.cosmotune.watch.store.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse

class WatchPluginLifecycleTest {
    private val address = "https://scripts.example.org/repo/manifest.json"
    private val first = "module.exports.getStreams = () => []"
    private val next = "module.exports.getStreams = () => [{quality:'1080p',url:'https://cdn.example/movie.mp4'}]"

    private fun fixture(
        files: MutableMap<String, String> = mutableMapOf(),
        body: suspend (DefaultWatchRepository, WatchStore, MutableList<String>) -> Unit,
    ) = runBlocking {
        val dir = Files.createTempDirectory("watch-repository").toFile()
        val store = WatchStore(dir.resolve("watch.json"), UnsealedWatchFiles)
        val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
        val repository = DefaultWatchRepository(WatchConfig(OkHttpClient(), dir, dir.resolve("cache")), store,
            builtIns = { _, _ -> emptyList() }, scriptFetch = { url ->
                val path = url.substringAfterLast('/')
                requests.add(path)
                files.getValue(path)
            })
        try { body(repository, store, requests) }
        finally { repository.close(); dir.deleteRecursively() }
    }

    @Test fun refreshPreviewsTheDirectoryAndPreservesLocalChoicesAndARecoverablePin() {
        val files = mutableMapOf(
            "manifest.json" to """{"id":"official","name":"Scripts","version":"1","scrapers":[
                {"id":"one","name":"Old","filename":"one.js","version":"1","supportedTypes":["movie"]},
                {"id":"two","filename":"two.js"},{"id":"three","filename":"three.js"},{"id":"gone","filename":"gone.js"}
            ]}""",
            "one.js" to first, "two.js" to first, "three.js" to first, "gone.js" to first,
            "renamed.js" to next, "added.js" to next,
        )
        fixture(files) { repo, store, requests ->
            val original = repo.previewScriptRepository(address)
            assertEquals(listOf("manifest.json"), requests)
            assertTrue(store.state.value.scriptRepositories.isEmpty())
            val settings = buildJsonObject { put("token", "local-secret") }
            repo.applyScriptRepository(original, setOf("one", "two", "three", "gone"), listOf("cdn.example.org"), settings)
            val id = store.state.value.sources.first().id
            val off = store.state.value.sources[1].id
            repo.setPluginEnabled(off, false)
            val before = store.state.value
            fun versionTwo(hash: String) = """{"id":"official","name":"Scripts","version":"2","scrapers":[
                {"id":"one","name":"Renamed","filename":"renamed.js","version":"2","supportedTypes":["tv"],"idTypes":["imdb"],"sha256":"$hash"},
                {"id":"two","filename":"two.js","version":"2"},
                {"id":"three","filename":"three.js","enabled":false},
                {"id":"added","filename":"added.js"}
            ]}"""
            files["manifest.json"] = versionTwo("0".repeat(64))
            val mismatch = repo.previewScriptRepository(address)
            assertEquals(mapOf("one" to ScriptChange.CHANGED, "two" to ScriptChange.CHANGED, "three" to ScriptChange.DISABLED,
                "gone" to ScriptChange.REMOVED, "added" to ScriptChange.ADDED), mismatch.changes.associate { it.entry.id to it.change })
            assertFalse(mismatch.changes.single { it.entry.id == "two" }.selectable)
            assertEquals(before, store.state.value)
            assertFailsWith<IllegalArgumentException> { repo.applyScriptRepository(mismatch, setOf("one")) }
            assertEquals(before, store.state.value)
            files["manifest.json"] = versionTwo(NuvioPackages.sha256(next).uppercase())
            requests.clear()
            repo.applyScriptRepository(repo.previewScriptRepository(address), setOf("one"))
            assertEquals(listOf("manifest.json", "renamed.js"), requests)
            assertEquals(4, store.state.value.sources.size)
            assertEquals("2", repo.scriptRepositories.value.single().version)
            val installed = store.state.value.sources.first()
            val updated = installed.spec as NuvioScript
            assertEquals(id, installed.id)
            assertEquals("Renamed", installed.name)
            assertEquals("2", updated.entry?.version)
            assertEquals(listOf("imdb"), updated.entry?.idTypes)
            assertEquals(listOf("cdn.example.org"), updated.domains)
            assertEquals(settings, updated.settings)
            assertFalse(store.state.value.sources.single { it.id == off }.enabled)
            assertEquals(listOf(id), repo.activePlugins().filter { Capability.STREAMS in it.capabilities }.map { it.id })
            assertEquals(NuvioPackages.sha256(first), updated.previous?.sha256)
            val snapshot = SyncWatchPlugins.snapshot(store.state.value)
            assertFalse(snapshot.toString().contains("local-secret"))
            val other = SyncWatchPlugins.apply(WatchState(), snapshot, emptySet())
            assertEquals(address, other.scriptRepositories.single().url)
            val synced = other.sources.single { it.id == id }.spec as NuvioScript
            assertEquals(updated.entry, synced.entry)
            assertTrue(synced.settings.isEmpty())
            assertNull(synced.previous)
            assertEquals(updated.domains, synced.domains)
            val forged = JsonObject(snapshot.getValue(id) + ("repository" to JsonPrimitive("https://different.example.org/repo.json")))
            assertTrue(SyncWatchPlugins.apply(WatchState(), mapOf(id to forged), emptySet()).sources.isEmpty())
            assertFailsWith<IllegalArgumentException> { repo.applyScriptRepository(mismatch, setOf("one")) }
            assertTrue(repo.rollbackScript(id))
            val restored = store.state.value.sources.first().spec as NuvioScript
            assertEquals(NuvioPackages.sha256(first), restored.sha256)
            assertEquals("1", restored.entry?.version)
            assertEquals(settings, restored.settings)
            requests.clear()
            assertEquals(0, repo.updateScripts())
            assertTrue(requests.none { it.endsWith(".js") })
            assertEquals(restored, store.state.value.sources.first().spec)
        }
    }

    @Test fun directScriptUpdatesSkipSwitchedOffSourcesAndRollbackUsesLocalBytes() {
        val files = mutableMapOf("one.js" to first)
        fixture(files) { repo, store, requests ->
            val url = address.replace("manifest.json", "one.js")
            assertIs<AddSourceResult.Failed>(repo.addUserSource(NuvioScript(url, emptyList(), sha256 = "0".repeat(64))))
            val id = assertIs<AddSourceResult.Added>(repo.addUserSource(NuvioScript(url, emptyList()))).plugin.id
            repo.setPluginEnabled(id, false)
            files["one.js"] = next
            requests.clear()
            assertEquals(0, repo.updateScripts())
            assertTrue(requests.isEmpty())
            repo.setPluginEnabled(id, true)
            assertEquals(1, repo.updateScripts())
            files.clear()
            assertTrue(repo.rollbackScript(id))
            assertEquals(NuvioPackages.sha256(first), (store.state.value.sources.single().spec as NuvioScript).sha256)
            assertEquals(0, repo.updateScripts())
            assertEquals(listOf("one.js"), requests)
        }
    }

    @Test fun anUnversionedScriptCannotChangeBetweenThePreviewAndApply() {
        val files = mutableMapOf("one.js" to first,
            "manifest.json" to """{"scrapers":[{"id":"one","filename":"one.js"},{"id":"new","filename":"not-selected.js"}]}""")
        fixture(files) { repo, store, requests ->
            repo.applyScriptRepository(repo.previewScriptRepository(address), setOf("one"))
            val initial = store.state.value
            files["one.js"] = next
            requests.clear()
            val preview = repo.previewScriptRepository(address)
            assertEquals(listOf("manifest.json", "one.js"), requests)
            assertEquals(ScriptChange.CHANGED, preview.changes.first().change)
            files["one.js"] = "$next // changed again"
            assertFailsWith<IllegalArgumentException> { repo.applyScriptRepository(preview, setOf("one")) }
            assertEquals(initial, store.state.value)
            files["one.js"] = next
            repo.applyScriptRepository(preview, setOf("one"))
            assertEquals(NuvioPackages.sha256(next), (store.state.value.sources.single().spec as NuvioScript).sha256)
        }
    }

    @Test fun linkingAnOlderInstallKeepsItsPermissionsAndChecksTheDirectoryBeforeUpdating() {
        val files = mutableMapOf(
            "one.js" to first, "moved.js" to next,
            "manifest.json" to """{"scrapers":[{"id":"one","filename":"one.js"},
                {"id":"foreign","filename":"https://another.example.org/bad.js"},
                {"id":"local","filename":"https://localhost/blocked.js"},
                {"id":"query","filename":"script.js?token=x"}]}""",
        )
        fixture(files) { repo, store, requests ->
            val url = address.replace("manifest.json", "one.js")
            val id = assertIs<AddSourceResult.Added>(repo.addUserSource(NuvioScript(url, listOf("cdn.example.org"), "My name"))).plugin.id
            val preview = repo.previewScriptRepository(address)
            assertTrue(preview.changes.single().linkExisting)
            repo.applyScriptRepository(preview, setOf("one"))
            assertEquals(id, store.state.value.sources.single().id)
            files["manifest.json"] = """{"scrapers":[{"id":"one","filename":"moved.js","fileHash":"${NuvioPackages.sha256(next)}"}]}"""
            requests.clear()
            assertEquals(1, repo.updateScripts())
            assertEquals(listOf("manifest.json", "moved.js"), requests)
            val source = store.state.value.sources.single()
            assertEquals("My name", source.name)
            assertEquals(listOf("cdn.example.org"), (source.spec as NuvioScript).domains)
            files["manifest.json"] = """{"scrapers":[{"id":"one","enabled":false}]}"""
            requests.clear()
            assertEquals(0, repo.updateScripts())
            assertEquals(listOf("manifest.json"), requests)
            assertTrue(store.state.value.sources.single().enabled)
            assertTrue(repo.activePlugins().single().capabilities.isEmpty())
            repo.removeUserSource(id)
            repo.forgetScriptRepository(address)
            assertTrue(repo.scriptRepositories.value.isEmpty())
        }
    }

    @Test fun scriptsUseOnlySupportedIdsAndNumericQuality() {
        val root = Files.createTempDirectory("watch-route").toFile()
        try {
            val entry = WatchScriptEntry("fixture", "Fixture", "https://scripts.example.org/a.js", supportedTypes = listOf("movie"), idTypes = listOf("imdb"))
            val plugin = NuvioScriptPlugin("fixture", "Fixture", { error("No code should run") }, emptyList(), root, entry = entry)
            val film = PlayTarget.Film(WatchKey.film("server", "opaque"), ExternalIds(9, "tt123"), "Test")
            val args = assertNotNull(plugin.arguments(film))
            assertEquals("tt123", args["id"]?.jsonPrimitive?.content)
            assertFalse("tmdbId" in args)
            assertFalse(plugin.supportsStreams(film.copy(ids = ExternalIds())))
            assertFalse(plugin.supportsStreams(PlayTarget.EpisodeOf(WatchKey.tmdbEpisode(9, 1, 1), film.ids, "Test", 1, 1)))
            val legacy = NuvioScriptPlugin("legacy", "Legacy", { error("No code should run") }, emptyList(), root)
            assertFalse(legacy.supportsStreams(film.copy(ids = ExternalIds(imdb = "tt123"))))
            assertEquals("9", legacy.arguments(film)?.get("tmdbId")?.jsonPrimitive?.content)
            val copies = plugin.parseStreams(Json.parseToJsonElement("""[
                {"url":"https://cdn.example.org/one.mp4","quality":"1080p AVC"},
                {"url":"https://cdn.example.org/two.mp4","quality":"Auto"}]"""))
            assertEquals(1080, WatchStreamFilter("1080p").applyTo(copies).single().height)
            assertNull(WatchStreamFilter("Unknown").applyTo(copies).single().height)
        } finally { root.deleteRecursively() }
    }

    @Test fun retryReplacesManifestCapabilitiesAndRetainsTheLastGoodAnswerOnFailure() {
        TestServer().use { server ->
            server.json("/manifest.json", """{"id":"fixture","types":["movie"],"resources":["catalog"],"catalogs":[
                {"type":"movie","id":"list","extra":[{"name":"filter","isRequired":true,"options":["a","b"]},{"name":"search"}]}]}""")
            fixture { repo, store, _ ->
                val added = assertIs<AddSourceResult.Added>(repo.installFromLink(server.url("/manifest.json"))).plugin
                assertEquals(setOf(Capability.CATALOG, Capability.SEARCH), added.capabilities)
                val catalog = assertNotNull(store.state.value.sources.single().manifest).catalogs.single()
                assertEquals(listOf("filter"), catalog.requiredExtras)
                assertEquals(listOf("a", "b"), catalog.options["filter"])
                server.json("/manifest.json", """{"id":"fixture","version":"2","types":["movie"],"resources":["stream"]}""")
                repo.retryPlugin(added.id)
                assertEquals(setOf(Capability.STREAMS), repo.activePlugins().single().capabilities)
                assertEquals("2", store.state.value.sources.single().manifest?.version)
                server.on("/manifest.json") { MockResponse().setResponseCode(503) }
                repo.retryPlugin(added.id)
                val refreshed = repo.plugins.value.single { it.id == added.id }
                assertTrue(refreshed.error)
                assertEquals(setOf(Capability.STREAMS), refreshed.capabilities)
                assertTrue(server.paths().count { it == "/manifest.json" } >= 3)
            }
        }
    }

    @Test fun customTypeOnlyUsesItsNativeVideoAndInlineCopies() = runBlocking<Unit> {
        TestServer().use { server ->
            server.json("/manifest.json", """{"id":"fixture","types":["animation"],"resources":["catalog","meta","stream"],
                "catalogs":[{"type":"animation","id":"featured"}]}""")
            server.json("/catalog/animation/featured.json", """{"metas":[{"id":"show","type":"animation","name":"Series"},
                {"id":"feature","type":"animation","name":"Film"}]}""")
            server.json("/meta/animation/show.json", """{"meta":{"id":"show","type":"animation","name":"Series","videos":[
                {"season":2,"episode":3,"id":"native:xyz","streams":[{"url":"https://cdn.example.org/ep.mp4"}]},
                {"season":2,"episode":4,"id":"native:abc"}]}}""")
            server.json("/meta/animation/feature.json", """{"meta":{"id":"feature","type":"animation","name":"Film",
                "behaviorHints":{"defaultVideoId":"chosen"},"videos":[{"id":"trailer"},{"id":"chosen"}]}}""")
            server.json("/stream/animation/chosen.json", """{"streams":[{"url":"https://cdn.example.org/movie.mp4"}]}""")
            server.json("/stream/animation/native:abc.json", """{"streams":[{"url":"https://cdn.example.org/next.mp4"}]}""")
            val plugin = StremioPlugin("fixture", "Fixture", "F", StremioClient(server.http(), server.url("/manifest.json")),
                setOf(Capability.CATALOG, Capability.META, Capability.STREAMS))
            val cards = plugin.catalogPage(plugin.catalogs().single())
            val show = assertNotNull(plugin.title(cards[0].key))
            val episodes = plugin.episodes(show.key, 2)
            assertEquals("native:xyz", episodes[0].providerRefs.single().videoId)
            val target = PlayTarget.EpisodeOf(WatchKey.tmdbEpisode(123, 2, 3), ExternalIds(123, "tt123"), "Series", 2, 3,
                providerRefs = episodes[0].providerRefs)
            assertEquals("https://cdn.example.org/ep.mp4", plugin.streams(target).single().url)
            assertEquals("https://cdn.example.org/next.mp4", plugin.streams(target.copy(key = episodes[1].key, episode = 4,
                providerRefs = show.summary.providerRefs)).single().url)
            val film = assertNotNull(plugin.title(cards[1].key)).summary
            assertEquals("chosen", film.providerRefs.single().videoId)
            assertEquals("https://cdn.example.org/movie.mp4", plugin.streams(PlayTarget.Film(film.key, film.ids, film.name)).single().url)
            assertTrue(server.paths().none { it.contains("/movie/") || it.contains("/series/") || it.contains("native:xyz") })
        }
    }

    @Test fun inlineOnlyEpisodesNeverShareAStreamWhenTheProviderOmitsVideoIds() = runBlocking<Unit> {
        TestServer().use { server ->
            server.json("/manifest.json", """{"id":"inline","types":["show"],"resources":["meta"]}""")
            server.json("/meta/show/xyz.json", """{"meta":{"id":"xyz","name":"Series","type":"show","videos":[
                {"season":1,"episode":1,"streams":[{"url":"https://cdn.example.org/one.mp4"}]},
                {"season":1,"episode":2,"streams":[{"url":"https://cdn.example.org/two.mp4"}]}]}}""")
            val plugin = StremioPlugin("inline", "Inline", "IN", StremioClient(server.http(), server.url("/manifest.json")),
                setOf(Capability.META))
            val key = WatchKey.series("inline", "xyz")
            val episodes = plugin.episodes(key, 1, ProviderRef("inline", "xyz", "show"))
            val urls = episodes.map { e ->
                val target = PlayTarget.EpisodeOf(e.key, ExternalIds(), "Series", 1, e.number, providerRefs = e.providerRefs)
                assertTrue(plugin.supportsStreams(target))
                plugin.streams(target).single().url
            }
            assertEquals(listOf("https://cdn.example.org/one.mp4", "https://cdn.example.org/two.mp4"), urls)
            assertTrue(server.paths().none { it.startsWith("/stream/") })
        }
    }
}
