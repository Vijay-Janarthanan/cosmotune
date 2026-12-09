package com.cosmotune.providers

import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class ProviderAutoUpdatesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun eachHeldUpdateIsAnnouncedOnceOnThisDevice() = ProviderUpdateFixture(temporary.newFolder()).use { f -> runBlocking {
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            f.list(entries = arrayOf(f.publish(version = "2.0.0", hosts = listOf("a.example", "b.example"))))
            val notices = mutableListOf<Pair<String, String>>()
            var scripts = 0
            ProviderAutoUpdates.runOnce(manager, ProviderAutoUpdater(), scripts = { scripts++ }) { title, text -> notices += title to text }
            assertEquals(listOf("Provider update waiting for your OK" to
                "fixture 2.0.0 wants to reach b.example. Open Sources > Provider packages to review it."), notices)
            assertEquals(1, scripts)
            ProviderAutoUpdates.runOnce(manager, ProviderAutoUpdater(), scripts = {}) { title, text -> notices += title to text }
            assertEquals(1, notices.size)
            assertEquals(setOf(manager.store.state.value.held.getValue("fixture").sha256), manager.store.state.value.noticed)
        }
    } }

    @Test fun aFailingScriptCheckDoesNotStopPackages() = ProviderUpdateFixture(temporary.newFolder()).use { f -> runBlocking {
        val v1 = f.publish(version = "1.0.0"); val registry = f.list(entries = arrayOf(v1))
        f.manager().use { manager ->
            f.install(manager, registry, v1)
            f.list(entries = arrayOf(f.publish(version = "1.1.0")))
            ProviderAutoUpdates.runOnce(manager, ProviderAutoUpdater(), scripts = { error("offline") }) { _, _ -> }
            assertEquals("1.1.0", manager.store.state.value.installed.single().manifest.version)
        }
    } }
}
