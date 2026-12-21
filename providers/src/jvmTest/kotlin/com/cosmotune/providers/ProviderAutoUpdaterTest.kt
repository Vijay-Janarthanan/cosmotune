package com.cosmotune.providers

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class ProviderAutoUpdaterTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun withFixture(block: suspend (ProviderUpdateFixture) -> Unit) =
        ProviderUpdateFixture(temporary.newFolder()).use { runBlocking { block(it) } }

    @Test fun updateAskingNothingNewInstalls() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            val v2 = f.publish(version = "2.0.0"); f.list(entries = arrayOf(v2))
            val outcome = ProviderAutoUpdater().check(manager)
            assertEquals(UpdateOutcome.Updated("1.0.0", "2.0.0"), outcome["fixture"])
            val installed = manager.store.state.value.installed.single()
            assertEquals("2.0.0", installed.manifest.version); assertEquals(v2.sha256, installed.sha256); assertEquals(registry, installed.repositoryUrl)
            val status = manager.store.state.value.updateStatus.getValue("fixture")
            assertEquals("2.0.0", status.updatedTo); assertTrue(status.updatedAtMs > 0); assertNull(status.failure)
        }
    }

    @Test fun updateAskingMoreIsHeldNotInstalled() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            val v2 = f.publish(version = "2.0.0", hosts = listOf("a.example", "b.example")); f.list(entries = arrayOf(v2))
            assertEquals(UpdateOutcome.Held("2.0.0", listOf("reach b.example")), ProviderAutoUpdater().check(manager)["fixture"])
            assertEquals("1.0.0", manager.store.state.value.installed.single().manifest.version)
            val held = manager.store.state.value.held.getValue("fixture")
            assertEquals(listOf("reach b.example"), held.asks); assertEquals(v2.sha256, held.sha256)
            assertEquals(listOf("a.example", "b.example"), held.network)
            assertTrue(java.io.File(manager.store.root, "staging").listFiles().orEmpty().none { it.name.startsWith("review-") })
        }
    }

    @Test fun heldUpdateIsNotHeldTwice() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            f.list(entries = arrayOf(f.publish(version = "2.0.0", http = true)))
            val updater = ProviderAutoUpdater()
            updater.check(manager)
            val first = manager.store.state.value.held.getValue("fixture")
            updater.check(manager)
            assertEquals(first, manager.store.state.value.held.getValue("fixture"))
        }
    }

    @Test fun heldUpdateDownloadsExactlyTheHeldCopy() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            val v2 = f.publish(version = "2.0.0", http = true); f.list(entries = arrayOf(v2))
            val updater = ProviderAutoUpdater()
            updater.check(manager)
            val review = updater.downloadHeld(manager, "fixture")
            assertEquals(v2.sha256, review.sha256); manager.discard(review)
            // The repository moved on: the held copy is no longer offered, so nothing else is reviewed in its place.
            f.list(entries = arrayOf(f.publish(version = "3.0.0", http = true)))
            manager.store.update { s -> s.copy(repositories = s.repositories.map { it.copy(index = null) }) }
            assertFailsWith<IllegalStateException> { updater.downloadHeld(manager, "fixture") }
        }
    }

    @Test fun heldIsClearedWhenNoLongerOffered() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            f.list(entries = arrayOf(f.publish(version = "2.0.0", http = true)))
            val updater = ProviderAutoUpdater()
            updater.check(manager)
            assertTrue("fixture" in manager.store.state.value.held)
            f.list(entries = arrayOf(v1))
            updater.check(manager)
            assertTrue(manager.store.state.value.held.isEmpty())
        }
    }

    @Test fun aWithdrawnPackageIsNotReportedCurrentOrOfferedForApproval() = withFixture { f ->
        val first = f.publish(version = "1.0.0")
        val registry = f.list(entries = arrayOf(first))
        f.manager().use { manager ->
            f.install(manager, registry, first)
            val updater = ProviderAutoUpdater()
            f.list(entries = arrayOf(f.publish(version = "2.0.0", http = true)))
            updater.check(manager)
            assertTrue("fixture" in manager.store.state.value.held)
            f.list(entries = arrayOf(f.publish(name = "another", version = "1.0.0")))
            val outcome = updater.check(manager, force = true).getValue("fixture")
            assertTrue(outcome is UpdateOutcome.Failed)
            val state = manager.store.state.value
            assertTrue("fixture" !in state.held)
            assertTrue(state.updateStatus["fixture"]?.failure?.contains("listed") == true)
            assertEquals("1.0.0", state.installed.single().manifest.version)
        }
    }

    @Test fun removingAPackageClearsItsHeldUpdate() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            f.list(entries = arrayOf(f.publish(version = "2.0.0", http = true)))
            ProviderAutoUpdater().check(manager)
            manager.remove("fixture")
            assertTrue(manager.store.state.value.held.isEmpty())
        }
    }

    @Test fun anUpdateDoesNotReviveAPackageRemovedMeanwhile() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            val v2 = f.publish(version = "2.0.0"); f.list(entries = arrayOf(v2))
            val review = manager.repositories.download(v2)
            manager.remove("fixture")
            assertFailsWith<IllegalStateException> { manager.trust(review, registry, expectedSha = v1.sha256) }
            assertTrue(manager.store.state.value.installed.isEmpty())
            assertTrue(java.io.File(manager.store.root, "staging").listFiles().orEmpty().none { it.name.startsWith("review-") })
        }
    }

    @Test fun approvingHeldClearsIt() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            val v2 = f.publish(version = "2.0.0", http = true); f.list(entries = arrayOf(v2))
            ProviderAutoUpdater().check(manager)
            assertTrue("fixture" in manager.store.state.value.held)
            manager.trust(manager.repositories.download(v2), registry)
            assertTrue(manager.store.state.value.held.isEmpty())
        }
    }

    @Test fun sameVersionNewBytesFollowsTheRule() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            val again = f.publish(version = "1.0.0", tag = "fixed"); f.list(entries = arrayOf(again))
            assertIs<UpdateOutcome.Updated>(ProviderAutoUpdater().check(manager)["fixture"])
            assertEquals(again.sha256, manager.store.state.value.installed.single().sha256)
        }
    }

    @Test fun oneRepositoryFailingDoesNotStopTheOthers() = withFixture { f ->
        val a1 = f.publish(name = "alpha", version = "1.0.0"); val repoA = f.list("/a.json", a1)
        val b1 = f.publish(name = "beta", version = "1.0.0"); val repoB = f.list("/b.json", b1)
        f.manager().use { manager ->
            f.install(manager, repoA, a1); f.install(manager, repoB, b1)
            f.failing += "/a.json"
            f.list("/b.json", f.publish(name = "beta", version = "1.1.0"))
            val outcome = ProviderAutoUpdater().check(manager)
            assertIs<UpdateOutcome.Failed>(outcome["alpha"]); assertIs<UpdateOutcome.Updated>(outcome["beta"])
            assertEquals("Couldn't reach the repository", manager.store.state.value.updateStatus.getValue("alpha").failure)
            assertEquals("1.1.0", manager.store.state.value.installed.first { it.manifest.name == "beta" }.manifest.version)
        }
    }

    @Test fun switchOffSkipsUnlessForced() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            f.list(entries = arrayOf(f.publish(version = "2.0.0")))
            manager.store.update { it.copy(autoUpdate = false) }
            assertTrue(ProviderAutoUpdater().check(manager).isEmpty())
            assertEquals("1.0.0", manager.store.state.value.installed.single().manifest.version)
            ProviderAutoUpdater().check(manager, force = true)
            assertEquals("2.0.0", manager.store.state.value.installed.single().manifest.version)
        }
    }

    @Test fun installListedRefusesMissingShaAndWiderCopies() = withFixture { f ->
        val v1 = f.publish(version = "1.0.0", hosts = listOf("a.example", "b.example")); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            val updater = ProviderAutoUpdater()
            assertFalse(updater.installListed(manager, registry, "fixture", "c".repeat(64), ProviderPermissions(listOf("a.example", "b.example")), true, false, true))
            assertFalse(updater.installListed(manager, registry, "fixture", v1.sha256, ProviderPermissions(listOf("a.example")), true, false, true))
            assertTrue(manager.store.state.value.installed.isEmpty())
            assertTrue(updater.installListed(manager, registry, "fixture", v1.sha256, ProviderPermissions(listOf("a.example", "b.example")),
                enabled = false, localNetwork = true, artwork = false))
            val installed = manager.store.state.value.installed.single()
            assertFalse(installed.enabled); assertTrue(installed.allowLocalNetwork); assertFalse(installed.allowArtwork)
        }
    }
}
