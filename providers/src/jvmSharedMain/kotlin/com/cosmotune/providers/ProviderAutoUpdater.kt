package com.cosmotune.providers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What one package's update check came to. */
sealed interface UpdateOutcome {
    data class Updated(val from: String, val to: String) : UpdateOutcome
    data class Held(val version: String, val asks: List<String>) : UpdateOutcome
    data object Current : UpdateOutcome
    data class Failed(val reason: String) : UpdateOutcome
}

/**
 * Keeps installed packages current on this device. Each package installed from a repository is checked against its listing; a new
 * copy that asks for nothing beyond the installed one ([SyncProviderPackages.asks]) is installed with no tap, and one that asks for
 * more is held in [ProviderState.held] for the owner's OK. Every copy is checked against the listed fingerprint, as a manual install is.
 */
class ProviderAutoUpdater(private val log: (String) -> Unit = {}, private val now: () -> Long = System::currentTimeMillis) {
    private val running = Mutex()

    /**
     * Checks every package installed from a repository (or only [names]); nothing when "Update automatically" is off here,
     * unless [force].
     */
    suspend fun check(manager: ProviderManager, force: Boolean = false, names: Set<String>? = null): Map<String, UpdateOutcome> = running.withLock {
        val state = manager.store.state.value
        if (!state.autoUpdate && !force) return@withLock emptyMap()
        val out = LinkedHashMap<String, UpdateOutcome>()
        state.installed.filter { it.repositoryUrl != null && (names == null || it.manifest.name in names) }.groupBy { it.repositoryUrl!! }.forEach { (repository, packages) ->
            val index = try { index(manager, repository) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                packages.forEach { item ->
                    log("provider update: ${item.manifest.name} failed: couldn't reach the repository (${error.javaClass.simpleName})")
                    out[item.manifest.name] = UpdateOutcome.Failed(REPOSITORY_FAILED)
                }
                return@forEach
            }
            packages.forEach { item -> out[item.manifest.name] = checkOne(manager, repository, index, item) }
        }
        val checkedAt = now()
        manager.store.update { old ->
            // A hold the repository no longer offers (withdrawn, or settled by an install) cannot be approved: it goes.
            val withdrawn = out.filterValues { it == UpdateOutcome.Current || it == UpdateOutcome.Failed(NO_LISTING) }.keys
            old.copy(held = old.held - withdrawn,
                updateStatus = old.updateStatus.filterKeys { name -> old.installed.any { it.manifest.name == name } } +
                out.mapValues { (name, outcome) ->
                    val before = old.updateStatus[name] ?: ProviderUpdateStatus()
                    when (outcome) {
                        is UpdateOutcome.Updated -> before.copy(checkedAtMs = checkedAt, updatedAtMs = checkedAt, updatedTo = outcome.to, failure = null)
                        is UpdateOutcome.Failed -> before.copy(checkedAtMs = checkedAt, failure = outcome.reason)
                        else -> before.copy(checkedAtMs = checkedAt, failure = null)
                    }
                })
        }
        out
    }

    private suspend fun checkOne(manager: ProviderManager, repository: String, index: ProviderRepositoryIndex, item: ProviderInstall): UpdateOutcome {
        val name = item.manifest.name
        val entry = index.extensions.firstOrNull { it.identity == name }
        if (entry == null) {
            log("provider update: $name is no longer listed")
            return UpdateOutcome.Failed(NO_LISTING)
        }
        if (entry.statusAgainst(item) != ProviderListingStatus.UPDATE) {
            log("provider update: $name ${item.manifest.version} up to date")
            return UpdateOutcome.Current
        }
        return try {
            val review = manager.repositories.download(entry)
            val asks = SyncProviderPackages.asks(item.manifest, review.manifest)
            if (asks.isEmpty()) {
                try { manager.trust(review, repository, expectedSha = item.sha256) } catch (error: Exception) { manager.discard(review); throw error }
                log("provider update: $name ${item.manifest.version} -> ${review.manifest.version}")
                UpdateOutcome.Updated(item.manifest.version, review.manifest.version)
            } else {
                manager.discard(review)
                val p = review.manifest.permissions
                val reach = SyncProviderPackages.settingsReach(review.manifest)
                manager.store.update { old ->
                    if (old.held[name]?.sha256 == review.sha256) old
                    else old.copy(held = old.held + (name to ProviderHeldUpdate(review.manifest.version, review.sha256, asks,
                         p.network.map { it.trim().lowercase() }.distinct().sorted(), p.allowHttp, p.storage, p.file, now(), reach)))
                }
                log("provider update: $name ${review.manifest.version} held: ${asks.joinToString(", ")}")
                UpdateOutcome.Held(review.manifest.version, asks)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            log("provider update: $name failed: ${error.javaClass.simpleName}")
            UpdateOutcome.Failed(DOWNLOAD_FAILED)
        }
    }

    /**
     * Installs the copy of [name] whose fingerprint is [sha256] from [repository], if the listing still has it and it stays within
     * [approved]; then applies the switches. False when the listing has no such copy or the copy asks for more than was approved.
     */
    suspend fun installListed(manager: ProviderManager, repository: String, name: String, sha256: String, approved: ProviderPermissions,
        enabled: Boolean?, localNetwork: Boolean?, artwork: Boolean?, approvedReach: Collection<String> = emptyList()): Boolean {
        val before = manager.store.state.value.installed.find { it.manifest.name == name }?.sha256
        val entry = index(manager, repository).extensions.firstOrNull { it.identity == name && it.sha256.equals(sha256, true) } ?: return false
        val review = manager.repositories.download(entry)
        if (!SyncProviderPackages.fits(approved, review.manifest, approvedReach)) {
            manager.discard(review)
            log("provider sync: $name ${review.manifest.version} asks for more than was approved; not installed")
            return false
        }
        val installed = try { manager.trust(review, repository, allowArtwork = artwork, expectedSha = before) }
            catch (error: Exception) { manager.discard(review); throw error }
        manager.saveSwitches(name, enabled ?: installed.enabled, localNetwork ?: installed.allowLocalNetwork, artwork ?: installed.allowArtwork)
        log("provider sync: installed $name ${review.manifest.version}")
        return true
    }

    /**
     * The held update of [name], downloaded and checked against its fingerprint, for the owner to review. Throws when the repository
     * no longer offers that copy: something else is never reviewed in its place.
     */
    suspend fun downloadHeld(manager: ProviderManager, name: String): ProviderPackageReview {
        val state = manager.store.state.value
        val held = checkNotNull(state.held[name]) { "No update is waiting for $name" }
        val repository = checkNotNull(state.installed.find { it.manifest.name == name }?.repositoryUrl) { "$name was not installed from a repository" }
        fun listed(index: ProviderRepositoryIndex?) = index?.extensions?.firstOrNull { it.identity == name && it.sha256.equals(held.sha256, true) }
        val entry = listed(state.repositories.find { it.address == repository }?.index) ?: listed(index(manager, repository))
            ?: error("This update is no longer offered. The next check finds the current one.")
        return manager.repositories.download(entry)
    }

    /** A saved repository is refreshed (Sources shows the new listing); one that was removed is only read. */
    private suspend fun index(manager: ProviderManager, repository: String): ProviderRepositoryIndex =
        if (manager.store.state.value.repositories.any { it.address == repository }) manager.refreshRepository(repository)
        else manager.repositories.fetch(repository)

    companion object {
        private const val NO_LISTING = "Package no longer listed in its repository. The installed copy was kept."
        const val REPOSITORY_FAILED = "Couldn't reach the repository"
        const val DOWNLOAD_FAILED = "Couldn't download the update"
    }
}
