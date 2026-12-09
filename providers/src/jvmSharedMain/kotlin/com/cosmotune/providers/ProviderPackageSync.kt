package com.cosmotune.providers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/**
 * Provider packages on cloud sync's side (kind [SyncProviderPackages.KIND]): [snapshot] is what this device sends, [write] applies
 * what the account's other devices sent. A received package is installed only as the exact copy its record names (or, when the
 * repository has moved on, as this device's own update check allows), never beyond the permissions approved with it.
 */
class ProviderPackageSync(private val manager: suspend () -> ProviderManager?, private val updater: ProviderAutoUpdater,
    private val log: (String) -> Unit = {}) {

    /** Throws while providers are not loaded or their store could not be read: an empty answer would read as "everything removed". */
    suspend fun snapshot(): Map<String, JsonObject> {
        val current = manager() ?: throw IllegalStateException("Provider packages are not loaded yet")
        check(current.store.recoveryMessage == null) { "Provider packages could not be read" }
        return SyncProviderPackages.snapshot(current.store.state.value)
    }

    /** Each record is applied on its own; one that fails is logged and left for the next sync, never failing the others. */
    suspend fun write(upserts: Map<String, JsonObject>, deletes: Set<String>) {
        val current = manager() ?: throw IllegalStateException("Provider packages are not loaded yet")
        for ((id, data) in upserts) guarded(id) {
            SyncProviderPackages.readRepository(id, data)?.let { url ->
                if (current.store.state.value.repositories.none { it.address == url }) current.refreshRepository(url)
            }
        }
        for ((id, data) in upserts) guarded(id) {
            SyncProviderPackages.readPackage(id, data)?.let { apply(current, it) }
        }
        for (id in deletes) guarded(id) {
            when {
                id.startsWith("repo-") -> current.store.update { old ->
                    old.copy(repositories = old.repositories.filterNot { SyncProviderPackages.repositoryId(it.address) == id })
                }
                id.startsWith("pkg-") -> {
                    val name = id.removePrefix("pkg-")
                    // Only what came from a repository travels; a package imported from a file stays where it was imported.
                    if (current.store.state.value.installed.any { it.manifest.name == name && it.repositoryUrl != null }) {
                        current.remove(name, forgetConnection = false)
                        log("provider sync: removed $name")
                    }
                }
            }
        }
    }

    private suspend fun apply(manager: ProviderManager, record: PackageRecord) {
        val installed = manager.store.state.value.installed.find { it.manifest.name == record.name }
        when {
            installed == null -> {
                if (!updater.installListed(manager, record.repository, record.name, record.sha256, record.approved,
                        record.enabled, record.localNetwork, record.artwork)) installLatestWithin(manager, record)
            }
            installed.sha256.equals(record.sha256, true) ->
                manager.saveSwitches(record.name, record.enabled, record.localNetwork, record.artwork)
            ProviderManager.compareVersions(record.version, installed.manifest.version) > 0 -> {
                if (!updater.installListed(manager, record.repository, record.name, record.sha256, record.approved,
                        record.enabled, record.localNetwork, record.artwork)) {
                    // The repository has moved on past the record's copy: this device's own check decides.
                    updater.check(manager, force = true, names = setOf(record.name))
                    manager.saveSwitches(record.name, record.enabled, record.localNetwork, record.artwork)
                }
            }
            ProviderManager.compareVersions(record.version, installed.manifest.version) == 0 -> {
                // The same version republished: take the record's copy only if the repository lists it; otherwise keep this one.
                if (!updater.installListed(manager, record.repository, record.name, record.sha256, record.approved,
                        record.enabled, record.localNetwork, record.artwork))
                    manager.saveSwitches(record.name, record.enabled, record.localNetwork, record.artwork)
            }
            // Older than this device's copy: nothing; this device's own record goes out at the next sync.
            else -> Unit
        }
        val waiting = record.waiting ?: return
        val now = manager.store.state.value.installed.find { it.manifest.name == record.name } ?: return
        // Held here too unless this device already has that copy or something newer.
        if (waiting.sha256.equals(now.sha256, true) || ProviderManager.compareVersions(waiting.version, now.manifest.version) < 0) return
        manager.store.update { old ->
            if (old.held[record.name]?.sha256 == waiting.sha256) old
            else old.copy(held = old.held + (record.name to waiting.copy(heldAtMs = System.currentTimeMillis())))
        }
    }

    /** A package this device does not have, whose recorded copy the repository no longer lists: its current copy, if it fits. */
    private suspend fun installLatestWithin(manager: ProviderManager, record: PackageRecord) {
        val entry = manager.repositories.fetch(record.repository).extensions.firstOrNull { it.identity == record.name } ?: return
        if (!updater.installListed(manager, record.repository, record.name, entry.sha256, record.approved,
                record.enabled, record.localNetwork, record.artwork))
            log("provider sync: ${record.name} is not listed as approved; left for review on this device")
    }

    private suspend fun guarded(id: String, block: suspend () -> Unit) {
        try { block() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { log("provider sync: $id not applied (${error.javaClass.simpleName})") }
    }

    companion object {
        /** The app's own providers, once they have loaded (at most 20 s after start). */
        fun forHub(updater: ProviderAutoUpdater, log: (String) -> Unit): ProviderPackageSync = ProviderPackageSync({
            withTimeoutOrNull(20_000) { ProviderHub.state.first { !it.loading } }?.manager
        }, updater, log)
    }
}
