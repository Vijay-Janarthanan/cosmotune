package com.cosmotune.providers

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class ProviderPackageSyncTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun withFixture(block: suspend (ProviderUpdateFixture) -> Unit) =
        ProviderUpdateFixture(temporary.newFolder()).use { runBlocking { block(it) } }

    private fun sync(manager: ProviderManager) = ProviderPackageSync({ manager }, ProviderAutoUpdater())

    /** The records a device holding [entry] from [registry] would send, with [change] applied to its state first. */
    private suspend fun recordsFrom(f: ProviderUpdateFixture, registry: String, entry: ProviderRepositoryEntry,
        change: (ProviderState) -> ProviderState = { it }): Map<String, JsonObject> = f.manager().use { other ->
        f.install(other, registry, entry)
        other.store.update(change)
        sync(other).snapshot()
    }

    @Test fun snapshotThrowsUntilProvidersLoad() = runBlocking<Unit> {
        assertFailsWith<IllegalStateException> { ProviderPackageSync({ null }, ProviderAutoUpdater()).snapshot() }
    }

    @Test fun missingPackageIsInstalledFromItsRepository() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        val records = recordsFrom(f, registry, v1) { s -> s.copy(installed = s.installed.map { it.copy(allowArtwork = false, allowLocalNetwork = true) }) }
        f.manager().use { manager ->
            sync(manager).write(records, emptySet())
            val installed = manager.store.state.value.installed.single()
            assertEquals(v1.sha256, installed.sha256); assertEquals(registry, installed.repositoryUrl)
            assertFalse(installed.allowArtwork); assertTrue(installed.allowLocalNetwork); assertTrue(installed.enabled)
            assertTrue(manager.store.state.value.repositories.any { it.address == registry })
        }
    }

    @Test fun sameCopyOnlyAppliesSwitches() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        val records = recordsFrom(f, registry, v1) { s -> s.copy(installed = s.installed.map { it.copy(enabled = false, allowArtwork = false) }) }
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            val before = f.downloads.get()
            sync(manager).write(records, emptySet())
            val installed = manager.store.state.value.installed.single()
            assertFalse(installed.enabled); assertFalse(installed.allowArtwork)
            assertEquals(before, f.downloads.get())
        }
    }

    @Test fun newerRecordInstallsThatExactCopy() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            val v2 = f.publish(version = "2.0.0"); f.list(entries = arrayOf(v2))
            sync(manager).write(recordsFrom(f, registry, v2), emptySet())
            assertEquals(v2.sha256, manager.store.state.value.installed.single().sha256)
        }
    }

    @Test fun olderRecordKeepsThisCopyButTakesItsSwitchesAndIsSentBack() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val v2 = f.publish(version = "2.0.0")
        val registry = f.list(entries = arrayOf(v1))
        val old = recordsFrom(f, registry, v1) { s -> s.copy(installed = s.installed.map { it.copy(enabled = false) }) }
        f.list(entries = arrayOf(v2))
        f.manager().use { manager ->
            f.install(manager, registry, v2)
            val kept = sync(manager).write(old, emptySet())
            val installed = manager.store.state.value.installed.single()
            assertEquals("2.0.0", installed.manifest.version); assertFalse(installed.enabled)
            assertEquals(setOf("pkg-fixture"), kept)
        }
    }

    @Test fun aRecordThatFailedIsRetried() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        val records = recordsFrom(f, registry, v1)
        f.manager().use { manager ->
            val sync = sync(manager)
            f.failing += "/registry.json"
            sync.write(records, emptySet())
            assertTrue(manager.store.state.value.installed.isEmpty())
            assertEquals(setOf("pkg-fixture"), manager.store.state.value.syncPending.keys)
            f.failing.clear()
            sync.retryPending()
            assertEquals(v1.sha256, manager.store.state.value.installed.single().sha256)
            assertTrue(manager.store.state.value.syncPending.isEmpty())
        }
    }

    @Test fun aCopyNoRecordNamesNeedsApprovalForSettingsThatReachWebsites() = withFixture { f ->
        val v2 = f.publish(version = "2.0.0"); val registry = f.list(entries = arrayOf(v2))
        val records = recordsFrom(f, registry, v2)
        f.list(entries = arrayOf(f.publish(version = "3.0.0", grantsNetworkSetting = true)))
        f.manager().use { manager ->
            sync(manager).write(records, emptySet())
            assertTrue(manager.store.state.value.installed.isEmpty())
        }
    }

    @Test fun anOlderWaitingCopyDoesNotReplaceANewerHeldOne() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        val older = ProviderHeldUpdate("2.0.0", "b".repeat(64), listOf("reach b.example"), listOf("a.example", "b.example"))
        val records = recordsFrom(f, registry, v1) { it.copy(held = mapOf("fixture" to older)) }
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            val newer = ProviderHeldUpdate("3.0.0", "c".repeat(64), listOf("reach c.example"), listOf("a.example", "c.example"))
            manager.store.update { it.copy(held = mapOf("fixture" to newer)) }
            sync(manager).write(records, emptySet())
            assertEquals("3.0.0", manager.store.state.value.held.getValue("fixture").version)
        }
    }

    @Test fun recordWhoseCopyIsGoneFallsBackToUpdateCheck() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val v2 = f.publish(version = "2.0.0")
        val registry = f.list(entries = arrayOf(v2))
        val records = recordsFrom(f, registry, v2)
        f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            f.list(entries = arrayOf(f.publish(version = "3.0.0")))
            sync(manager).write(records, emptySet())
            assertEquals("3.0.0", manager.store.state.value.installed.single().manifest.version)
        }
        f.manager().use { manager ->
            f.list(entries = arrayOf(v1)); f.install(manager, registry, v1)
            f.list(entries = arrayOf(f.publish(version = "3.0.0", hosts = listOf("a.example", "c.example"), tag = "wide")))
            sync(manager).write(records, emptySet())
            assertEquals("1.0.0", manager.store.state.value.installed.single().manifest.version)
            assertEquals("3.0.0", manager.store.state.value.held.getValue("fixture").version)
        }
    }

    @Test fun mismatchedFingerprintNeverInstalls() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        val records = recordsFrom(f, registry, v1)
        // The listing still names v1's fingerprint, but the server now serves other bytes at its address.
        f.files[v1.downloadUrl.substringAfter(f.url("/").removeSuffix("/"))] = "not the package".toByteArray()
        f.manager().use { manager ->
            sync(manager).write(records, emptySet())
            assertTrue(manager.store.state.value.installed.isEmpty())
        }
    }

    @Test fun heldThenApprovedRecordInstallsHere() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val v2 = f.publish(version = "2.0.0", hosts = listOf("a.example", "b.example"))
        val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            val held = ProviderHeldUpdate("2.0.0", v2.sha256, listOf("reach b.example"), listOf("a.example", "b.example"))
            sync(manager).write(recordsFrom(f, registry, v1) { it.copy(held = mapOf("fixture" to held)) }, emptySet())
            assertEquals(v2.sha256, manager.store.state.value.held.getValue("fixture").sha256)
            assertEquals("1.0.0", manager.store.state.value.installed.single().manifest.version)
            // Approved on the other device: the record now names v2 and its wider permissions.
            f.list(entries = arrayOf(v2))
            sync(manager).write(recordsFrom(f, registry, v2), emptySet())
            assertEquals(v2.sha256, manager.store.state.value.installed.single().sha256)
            assertTrue(manager.store.state.value.held.isEmpty())
        }
    }

    @Test fun deleteRemovesRepositoryPackagesButNotFileImports() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        val local = f.publish(name = "local", version = "1.0.0")
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            manager.trust(manager.repositories.download(local))
            sync(manager).write(emptyMap(), setOf("pkg-fixture", "pkg-local", SyncProviderPackages.repositoryId(registry)))
            assertEquals(listOf("local"), manager.store.state.value.installed.map { it.manifest.name })
            assertTrue(manager.store.state.value.repositories.isEmpty())
        }
    }

    @Test fun afterWriteSnapshotEqualsReceivedRecord() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val v2 = f.publish(version = "2.0.0", http = true)
        val registry = f.list(entries = arrayOf(v1))
        val held = ProviderHeldUpdate("2.0.0", v2.sha256, listOf("use plain web connections"), listOf("a.example"), http = true)
        val records = recordsFrom(f, registry, v1) { s -> s.copy(held = mapOf("fixture" to held),
            installed = s.installed.map { it.copy(allowLocalNetwork = true) }) }
        f.manager().use { manager ->
            val sync = sync(manager)
            sync.write(records, emptySet())
            assertEquals(records, sync.snapshot())
        }
    }
}
