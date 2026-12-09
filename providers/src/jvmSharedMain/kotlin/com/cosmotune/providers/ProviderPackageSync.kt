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

    /**
     * Each record is applied on its own; one that fails is logged, kept in [ProviderState.syncPending] and tried again by
     * [retryPending], never failing the others. Returns the ids of records this device kept its own, newer copy of: the caller
     * sends those back as local edits.
     */
    suspend fun write(upserts: Map<String, JsonObject>, deletes: Set<String>): Set<String> {
        val current = manager() ?: throw IllegalStateException("Provider packages are not loaded yet")
        val kept = mutableSetOf<String>()
        for ((id, data) in upserts) guarded(id) {
            SyncProviderPackages.readRepository(id, data)?.let { url ->
                if (current.store.state.value.repositories.none { it.address == url }) current.refreshRepository(url)
            }
        }
        for ((id, data) in upserts) {
            val record = SyncProviderPackages.readPackage(id, data) ?: continue
            val applied = guarded(id) { if (apply(current, record)) kept += id }
            current.store.update { old ->
                if (applied) old.copy(syncPending = old.syncPending - id) else old.copy(syncPending = old.syncPending + (id to data))
            }
        }
        for (id in deletes) guarded(id) {
            current.store.update { old -> old.copy(syncPending = old.syncPending - id) }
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
        return kept
    }

    /** Records that could not be applied when they arrived, tried again (from the update check). */
    suspend fun retryPending() {
        val current = manager() ?: return
        val pending = current.store.state.value.syncPending
        if (pending.isNotEmpty()) write(pending, emptySet())
    }

    /** Applies one record; true when this device keeps its own, newer copy instead. */
    private suspend fun apply(manager: ProviderManager, record: PackageRecord): Boolean {
        val installed = manager.store.state.value.installed.find { it.manifest.name == record.name }
        suspend fun installRecorded() = updater.installListed(manager, record.repository, record.name, record.sha256, record.approved,
            record.enabled, record.localNetwork, record.artwork, record.settingsReach)
        suspend fun switches() = manager.saveSwitches(record.name, record.enabled, record.localNetwork, record.artwork)
        var keptOwn = false
        when {
            installed == null -> if (!installRecorded()) installLatestWithin(manager, record)
            installed.sha256.equals(record.sha256, true) -> switches()
            ProviderManager.compareVersions(record.version, installed.manifest.version) > 0 -> {
                if (!installRecorded()) {
                    // The repository has moved on past the record's copy: this device's own check decides.
                    updater.check(manager, force = true, names = setOf(record.name))
                    switches()
                }
            }
            // The same version republished: the record's copy only if the repository lists it; otherwise this one is kept.
            ProviderManager.compareVersions(record.version, installed.manifest.version) == 0 ->
                if (!installRecorded()) { switches(); keptOwn = true }
            // Older than this device's copy: its switches are taken, and this device's newer copy goes back out.
            else -> { switches(); keptOwn = true }
        }
        val waiting = record.waiting ?: return keptOwn
        val now = manager.store.state.value.installed.find { it.manifest.name == record.name } ?: return keptOwn
        // Held here too unless this device already has that copy or something newer, or holds a newer one itself.
        if (waiting.sha256.equals(now.sha256, true) || ProviderManager.compareVersions(waiting.version, now.manifest.version) < 0) return keptOwn
        manager.store.update { old ->
            val mine = old.held[record.name]
            if (mine?.sha256 == waiting.sha256 || mine != null && ProviderManager.compareVersions(waiting.version, mine.version) < 0) old
            else old.copy(held = old.held + (record.name to waiting.copy(heldAtMs = System.currentTimeMillis())))
        }
        return keptOwn
    }

    /** A package this device does not have, whose recorded copy the repository no longer lists: its current copy, if it fits. */
    private suspend fun installLatestWithin(manager: ProviderManager, record: PackageRecord) {
        val entry = manager.repositories.fetch(record.repository).extensions.firstOrNull { it.identity == record.name } ?: return
        if (!updater.installListed(manager, record.repository, record.name, entry.sha256, record.approved,
                record.enabled, record.localNetwork, record.artwork, record.settingsReach))
            log("provider sync: ${record.name} is not listed as approved; left for review on this device")
    }

    private suspend fun guarded(id: String, block: suspend () -> Unit): Boolean =
        try { block(); true }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { log("provider sync: $id not applied (${error.javaClass.simpleName})"); false }

    companion object {
        /** The app's own providers, once they have loaded (at most 20 s after start). */
        fun forHub(updater: ProviderAutoUpdater, log: (String) -> Unit): ProviderPackageSync = ProviderPackageSync({
            withTimeoutOrNull(20_000) { ProviderHub.state.first { !it.loading } }?.manager
        }, updater, log)
    }
}
