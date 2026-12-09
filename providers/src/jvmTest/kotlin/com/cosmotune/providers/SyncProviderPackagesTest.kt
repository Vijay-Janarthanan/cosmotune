package com.cosmotune.providers

import java.io.File
import kotlinx.serialization.json.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class SyncProviderPackagesTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun manifest(version: String = "1.0.0", hosts: List<String> = listOf("a.example"), http: Boolean = false,
        storage: Boolean = false, file: Boolean = false, settings: List<ProviderSetting> = emptyList()) =
        ProviderManifest("amz", version, type = listOf("metadata_provider"),
            permissions = ProviderPermissions(hosts, storage = storage, file = file, allowHttp = http), settings = settings)

    private fun install(m: ProviderManifest = manifest(), repo: String? = "https://repo.example/registry.json", sha: String = "a".repeat(64)) =
        ProviderInstall(m, sha, enabled = true, repositoryUrl = repo, installedAtMs = 1, allowLocalNetwork = false, allowArtwork = true)

    @Test fun samePermissionsFit() {
        assertEquals(emptyList<String>(), SyncProviderPackages.asks(manifest(), manifest(version = "2.0.0")))
    }

    @Test fun narrowerFits() {
        assertEquals(emptyList<String>(), SyncProviderPackages.asks(manifest(hosts = listOf("a.example", "b.example")), manifest(version = "2.0.0")))
    }

    @Test fun eachWideningIsNamed() {
        val old = manifest()
        assertEquals(listOf("reach api.example.com"), SyncProviderPackages.asks(old, manifest(hosts = listOf("a.example", "API.example.com"))))
        assertEquals(listOf("use plain web connections"), SyncProviderPackages.asks(old, manifest(http = true)))
        assertEquals(listOf("keep its own storage"), SyncProviderPackages.asks(old, manifest(storage = true)))
        assertEquals(listOf("keep files on this device"), SyncProviderPackages.asks(old, manifest(file = true)))
        assertEquals(listOf("reach websites you type in"),
            SyncProviderPackages.asks(old, manifest(settings = listOf(ProviderSetting("server", grantsNetwork = true)))))
        // An existing setting that already granted reach asks for nothing new.
        val granted = manifest(settings = listOf(ProviderSetting("server", grantsNetwork = true)))
        assertEquals(emptyList<String>(), SyncProviderPackages.asks(granted, granted.copy(version = "2.0.0")))
        assertEquals(emptyList<String>(), SyncProviderPackages.asks(manifest(hosts = listOf("API.example.com")), manifest(hosts = listOf("api.example.com"))))
    }

    @Test fun snapshotHasRepositoriesAndRepositoryPackagesOnly() {
        val fromFile = install(ProviderManifest("local", "1.0.0", type = listOf("metadata_provider")), repo = null)
        val state = ProviderState(installed = listOf(install(), fromFile),
            repositories = listOf(ProviderRepositoryConfig("https://repo.example/registry.json", "Repo")))
        val snapshot = SyncProviderPackages.snapshot(state)
        val repoId = SyncProviderPackages.repositoryId("https://repo.example/registry.json")
        assertTrue(repoId.matches(Regex("repo-[a-f0-9]{10}")))
        assertEquals(setOf("pkg-amz", repoId), snapshot.keys)
        assertEquals("https://repo.example/registry.json", SyncProviderPackages.readRepository(repoId, snapshot.getValue(repoId)))
        val record = assertNotNull(SyncProviderPackages.readPackage("pkg-amz", snapshot.getValue("pkg-amz")))
        assertEquals("1.0.0", record.version); assertEquals("a".repeat(64), record.sha256)
        assertEquals(listOf("a.example"), record.approved.network)
        assertTrue(record.enabled); assertFalse(record.localNetwork); assertTrue(record.artwork); assertNull(record.waiting)
    }

    @Test fun snapshotIsCanonical() {
        val one = ProviderState(installed = listOf(install(manifest(hosts = listOf("b.example", "a.example")))))
        val two = ProviderState(installed = listOf(install(manifest(hosts = listOf("a.example", "b.example")))))
        assertEquals(SyncProviderPackages.snapshot(one), SyncProviderPackages.snapshot(two))
        val network = SyncProviderPackages.snapshot(one).getValue("pkg-amz").getValue("network").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("a.example", "b.example"), network)
    }

    @Test fun heldUpdateTravelsAsWaiting() {
        val held = ProviderHeldUpdate("2.0.0", "b".repeat(64), listOf("reach b.example"), listOf("a.example", "b.example"),
            http = false, storage = false, file = false, heldAtMs = 5)
        val state = ProviderState(installed = listOf(install()), held = mapOf("amz" to held))
        val record = assertNotNull(SyncProviderPackages.readPackage("pkg-amz", SyncProviderPackages.snapshot(state).getValue("pkg-amz")))
        val waiting = assertNotNull(record.waiting)
        assertEquals("2.0.0", waiting.version); assertEquals("b".repeat(64), waiting.sha256)
        assertEquals(listOf("reach b.example"), waiting.asks); assertEquals(listOf("a.example", "b.example"), waiting.network)
    }

    @Test fun invalidRecordsAreIgnored() {
        val good = SyncProviderPackages.snapshot(ProviderState(installed = listOf(install()))).getValue("pkg-amz")
        fun with(key: String, value: JsonElement) = JsonObject(good + (key to value))
        assertNotNull(SyncProviderPackages.readPackage("pkg-amz", good))
        assertNull(SyncProviderPackages.readPackage("pkg-amz", with("sha256", JsonPrimitive("xyz"))))
        assertNull(SyncProviderPackages.readPackage("pkg-amz", with("repository", JsonPrimitive("http://repo.example/registry.json"))))
        assertNull(SyncProviderPackages.readPackage("pkg-Amz!", with("name", JsonPrimitive("Amz!"))))
        assertNull(SyncProviderPackages.readPackage("pkg-other", good))
        assertNull(SyncProviderPackages.readPackage("pkg-amz", with("network", JsonArray(List(201) { JsonPrimitive("h$it.example") }))))
        assertNull(SyncProviderPackages.readRepository("repo-x", buildJsonObject { put("kind", "repository"); put("url", "http://repo.example/r.json") }))
        assertNull(SyncProviderPackages.readRepository("repo-x", buildJsonObject { put("kind", "repository"); put("url", "https://r.example/" + "a".repeat(2048)) }))
    }

    @Test fun oldProviderStateFilesStillLoad() {
        val root = temporary.newFolder()
        val plain = object : ProviderFileProtection {
            override fun seal(bytes: ByteArray) = bytes
            override fun open(bytes: ByteArray) = bytes
        }
        File(root, "providers.json").writeText("""{"version":1,"installed":[],"repositories":[]}""")
        val state = ProviderStore(root, plain).state.value
        assertTrue(state.autoUpdate); assertTrue(state.held.isEmpty()); assertTrue(state.updateStatus.isEmpty()); assertTrue(state.noticed.isEmpty())
    }
}
