package com.cosmotune.watch.plugins.nuvio

import com.cosmotune.watch.DefaultWatchRepository
import com.cosmotune.watch.ScriptChange
import com.cosmotune.watch.WatchRepositoryPreview
import com.cosmotune.watch.WatchScriptChange
import com.cosmotune.watch.WatchScriptEntry
import com.cosmotune.watch.WatchScriptRepository
import com.cosmotune.watch.WatchScriptRevision
import com.cosmotune.watch.WatchScriptUpdate
import com.cosmotune.watch.plugin.UserSourceSpec.NuvioScript
import com.cosmotune.watch.store.StoredSource
import com.cosmotune.watch.store.WatchState
import com.cosmotune.watch.store.WatchStore
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** Code is addressed by its digest. A single sealed store write selects an entire verified batch. */
internal class WatchScriptManager(
    private val store: WatchStore,
    private val root: File,
    private val fetch: suspend (String) -> String,
    private val now: () -> Long,
    private val update: suspend ((WatchState) -> WatchState) -> Unit,
) {
    private val lock = Mutex()
    private data class Offer(val source: StoredSource, val code: String, val digest: String)
    private val offers = ConcurrentHashMap<String, Offer>()
    private val StoredSource.script get() = spec as NuvioScript
    private fun current(id: String) = store.state.value.sources.find { it.id == id && it.spec is NuvioScript }
    private fun file(id: String, digest: String? = null): File {
        require(id.matches(Regex("js-[0-9a-f]{10}")))
        require(digest == null || digest.matches(Regex("[0-9a-f]{64}")))
        return File(root, "scripts/" + if (digest == null) "$id.js" else "$id-$digest.js")
    }

    private fun local(id: String, digest: String): String? =
        listOf(file(id, digest), file(id)).firstNotNullOfOrNull { candidate ->
            candidate.takeIf { it.isFile && it.length() in 1..512_000L }?.readText()?.takeIf { NuvioPackages.sha256(it) == digest }
        }

    fun plugin(source: StoredSource): NuvioScriptPlugin {
        val script = source.script
        val id = source.id
        return NuvioScriptPlugin(id, source.name ?: script.label.ifBlank { "Watch script" }, {
            withContext(Dispatchers.IO) {
                local(id, script.sha256) ?: NuvioPackages.load(file(id, script.sha256), script.scriptUrl, script.sha256, fetch)
            }
        }, script.domains, File(root, "script-data/$id"), script.settings, script.entry, script.unavailable == null) {
            // Keep the last version that actually returned a usable stream through subsequent bad updates.
            withContext(Dispatchers.IO) {
                val marker = File(root, "scripts/$id.working")
                try {
                    if (current(id)?.script?.sha256 == script.sha256 && (!marker.isFile || marker.readText() != script.sha256))
                        NuvioPackages.store(marker, script.sha256)
                } catch (_: java.io.IOException) { /* Playback can continue. */ }
            }
        }
    }

    suspend fun install(spec: NuvioScript): StoredSource = lock.withLock {
        require(spec.repositoryUrl == null && spec.entry == null) { "Preview the repository before installing this script" }
        val url = NuvioPackages.scriptUri(spec.scriptUrl).toString()
        val id = "js-" + DefaultWatchRepository.hash(url)
        require(current(id) == null && store.state.value.sources.none { (it.spec as? NuvioScript)?.scriptUrl == url }) {
            "This script is already installed"
        }
        val domains = NuvioPackages.validate(spec.domains, spec.settings)
        val code = NuvioPackages.download(url, fetch)
        val sha = NuvioPackages.verify(code, spec.sha256.takeIf(String::isNotBlank))
        NuvioPackages.store(file(id, sha), code)
        NuvioPackages.store(file(id), code)
        StoredSource(id, NuvioScript(url, domains, spec.label, sha, spec.settings), addedAtMs = now(), name = spec.label.ifBlank { "Watch script" })
    }

    suspend fun preview(url: String, checkBytes: Boolean = true): WatchRepositoryPreview {
        return withContext(Dispatchers.IO) {
            val directory = NuvioPackages.directory(url, fetch)
            val state = store.state.value
            val preview = compare(directory, state)
            if (!checkBytes) return@withContext preview
            // A script can change without a version bump. Check only previously authorized active entries.
            val requests = preview.changes.filter {
                it.installedId != null && it.selectable && !it.pinned && !it.linkExisting && it.entry.sha256 == null
            }
            val digests = requests.chunked(4).flatMap { batch ->
                batch.map { change ->
                    async {
                        val sha = try { NuvioPackages.sha256(NuvioPackages.download(change.entry.url, fetch)) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                        change.entry.id to sha
                    }
                }.awaitAll()
            }.toMap()
            compare(directory, state, digests)
        }
    }

    private fun compare(directory: WatchScriptRepository, state: WatchState, digests: Map<String, String?> = emptyMap()): WatchRepositoryPreview {
        val prior = state.scriptRepositories.firstOrNull { it.url == directory.url }
        require(prior?.id == null || prior.id == directory.id) { "The repository identity changed. Check its address." }
        val installed = state.sources.filter { (it.spec as? NuvioScript)?.repositoryUrl == directory.url }
        val standalone = state.sources.filter { it.spec is NuvioScript && it.script.repositoryUrl == null }
        val oldEntries = prior?.entries.orEmpty().associateBy { it.id }
        val ids = directory.entries.map { it.id }.toSet()
        val matched = mutableSetOf<String>()
        val changes = directory.entries.map { item ->
            val source = installed.find { it.script.entry?.id == item.id }
                ?: installed.singleOrNull { it.script.scriptUrl == item.url && it.script.entry?.id !in ids }
                ?: standalone.singleOrNull { it.script.scriptUrl == item.url && item.enabled }
            require(source == null || matched.add(source.id)) { "Multiple entries point to the same installed script" }
            val old = oldEntries[item.id] ?: source?.script?.entry
            val reviewed = digests[item.id]
            val change = when {
                !item.enabled -> ScriptChange.DISABLED
                old == null -> ScriptChange.ADDED
                reviewed != null && reviewed != source?.script?.sha256 -> ScriptChange.CHANGED
                item != old || source != null && (source.script.unavailable != null || source.script.entry != item) -> ScriptChange.CHANGED
                else -> ScriptChange.UNCHANGED
            }
            WatchScriptChange(item, change, source?.id, source?.name, source?.enabled ?: true, source?.script?.pinned == true,
                linkExisting = source != null && source.script.repositoryUrl == null,
                reviewedSha256 = reviewed, checkFailed = item.id in digests && reviewed == null)
        }
        val removed = (oldEntries.values + installed.mapNotNull { it.script.entry }).distinctBy { it.id }
            .filter { it.id !in ids }.mapNotNull { item ->
                val source = installed.find { it.script.entry?.id == item.id }
                if (source != null && source.id in matched) null
                else WatchScriptChange(item, ScriptChange.REMOVED, source?.id, source?.name, source?.enabled ?: true)
            }
        return WatchRepositoryPreview(directory, changes + removed, prior)
    }

    suspend fun apply(
        preview: WatchRepositoryPreview, selected: Set<String>, domains: List<String>, settings: JsonObject,
        automatic: Boolean = false,
    ): Int = lock.withLock {
        withContext(Dispatchers.IO) {
            val state = store.state.value
            val directory = preview.repository
            val digests = preview.changes.filter { it.reviewedSha256 != null || it.checkFailed }.associate { it.entry.id to it.reviewedSha256 }
            require(compare(directory, state, digests) == preview) { "The installed scripts changed. Refresh the preview." }
            val choices = preview.changes.filter { it.entry.id in selected }
            require(choices.size == selected.size && choices.all { it.selectable }) { "Choose only available scripts" }
            val allowed = if (choices.any { it.installedId == null }) NuvioPackages.validate(domains, settings) else emptyList()
            val replacements = mutableMapOf<String, StoredSource>()
            val originals = mutableMapOf<String, StoredSource?>()
            val staged = mutableListOf<StoredSource>()
            var changed = 0
            for (change in preview.changes) {
                val entry = change.entry
                val old = change.installedId?.let { id -> state.sources.firstOrNull { it.id == id } }
                if (entry.id !in selected) {
                    if (old == null) continue
                    val reason = when (change.change) {
                        ScriptChange.DISABLED -> "Disabled by repository"
                        ScriptChange.REMOVED -> "Removed from repository"
                        else -> null
                    }
                    if (reason != old.script.unavailable) {
                        originals[old.id] = old
                        replacements[old.id] = old.copy(spec = old.script.copy(unavailable = reason), updatedAtMs = now())
                    }
                    continue
                }
                val id = old?.id ?: "js-" + DefaultWatchRepository.hash(entry.url)
                require(id !in originals && state.sources.none {
                    (it.id == id && old == null) || (it.id != id && (it.spec as? NuvioScript)?.scriptUrl == entry.url)
                }) { "${entry.name} is already installed" }
                val spec = old?.script ?: NuvioScript(entry.url, allowed, settings = settings, repositoryUrl = directory.url)
                val origin = NuvioPackages.scriptUri(directory.url)
                val address = NuvioPackages.scriptUri(entry.url)
                require(address.host.equals(origin.host, true) && address.port == origin.port && address.path.endsWith(".js"))
                val expected = entry.sha256 ?: change.reviewedSha256
                val code = if (expected != null && spec.sha256 == expected) local(id, spec.sha256) else null
                val bytes = code ?: NuvioPackages.download(entry.url, fetch)
                val digest = NuvioPackages.verify(bytes, expected)
                val next = spec.copy(scriptUrl = entry.url, repositoryUrl = directory.url, entry = entry, sha256 = digest, pinned = false, unavailable = null,
                    previous = previous(old, digest))
                val name = spec.label.ifBlank { entry.name }
                if (old != null && old.spec == next && old.name == name) continue
                val replacement = old?.copy(spec = next, name = name, updatedAtMs = now())
                    ?: StoredSource(id, next, name = name, addedAtMs = now())
                originals[id] = old
                replacements[id] = replacement
                if (old == null || old.script.sha256 != digest) {
                    NuvioPackages.store(file(id, digest), bytes)
                    staged += replacement
                    changed++
                }
            }
            update { live ->
                require(live.scriptRepositories.find { it.url == directory.url } == preview.previous &&
                    originals.all { (id, old) -> live.sources.firstOrNull { it.id == id } == old }) {
                    "The installed scripts changed. Refresh the preview."
                }
                val additions = replacements.filterKeys { originals[it] == null }.values
                live.copy(
                    sources = live.sources.map { replacements[it.id] ?: it } + additions,
                    removed = live.removed - replacements.keys,
                    scriptRepositories = if (automatic) live.scriptRepositories
                        else live.scriptRepositories.filterNot { it.url == directory.url } + directory,
                )
            }
            staged.forEach { cache(it, originals[it.id]?.script) }
            changed
        }
    }

    /** Keep a verified copy before replacing the legacy file. Never displace a working backup with untried code. */
    private suspend fun previous(source: StoredSource?, digest: String): WatchScriptRevision? {
        if (source == null) return null
        val spec = source.script
        if (spec.sha256 == digest) return spec.previous
        val marker = File(root, "scripts/${source.id}.working")
        if (spec.previous != null && (!marker.isFile || marker.readText() != spec.sha256)) return spec.previous
        val code = local(source.id, spec.sha256) ?: return spec.previous
        NuvioPackages.store(file(source.id, spec.sha256), code)
        return WatchScriptRevision(spec.scriptUrl, spec.sha256, spec.entry, source.name)
    }

    /** The digest files remain authoritative even if writing this backward-compatible cache fails. */
    private suspend fun cache(source: StoredSource, old: NuvioScript?) {
        val spec = source.script
        try {
            local(source.id, spec.sha256)?.let { NuvioPackages.store(file(source.id), it) }
            val keep = setOf(spec.sha256, spec.previous?.sha256)
            listOfNotNull(old?.sha256, old?.previous?.sha256).filterNot(keep::contains).forEach { file(source.id, it).delete() }
        } catch (_: java.io.IOException) { /* The sealed store already selects a verified file. */ }
    }

    suspend fun check(id: String): WatchScriptUpdate? {
        val source = current(id) ?: return null
        val spec = source.script
        if (!source.enabled || spec.repositoryUrl != null) return null
        offers.remove(id)
        val code = NuvioPackages.download(spec.scriptUrl, fetch)
        val sha = NuvioPackages.sha256(code)
        if (sha != spec.sha256) offers[id] = Offer(source, code, sha)
        return WatchScriptUpdate(id, source.name ?: spec.label.ifBlank { "Watch script" }, spec.scriptUrl, spec.sha256, sha, code.toByteArray().size)
    }

    suspend fun accept(id: String, digest: String): Boolean = lock.withLock {
        val offer = offers[id]?.takeIf { it.digest == digest && it.source == current(id) } ?: return false
        if (!offers.remove(id, offer)) return false
        withContext(Dispatchers.IO) {
            NuvioPackages.store(file(id, digest), offer.code)
            val next = offer.source.script.copy(sha256 = digest, previous = previous(offer.source, digest), pinned = false)
            replace(offer.source, next, offer.source.name)
        }
    }

    suspend fun rollback(id: String): Boolean = lock.withLock {
        val source = current(id) ?: return false
        val prior = source.script.previous ?: return false
        withContext(Dispatchers.IO) {
            if (local(id, prior.sha256) == null) return@withContext false
            val next = source.script.copy(scriptUrl = prior.url, sha256 = prior.sha256, entry = prior.entry, pinned = true, previous = null)
            replace(source, next, prior.name)
        }
    }

    private suspend fun replace(old: StoredSource, next: NuvioScript, name: String?): Boolean {
        val replacement = old.copy(spec = next, name = name, updatedAtMs = now())
        var applied = false
        update { state ->
            if (old !in state.sources) state else {
                applied = true
                state.copy(sources = state.sources.map { if (it.id == old.id) replacement else it })
            }
        }
        if (applied) cache(replacement, old.script)
        return applied
    }

    suspend fun updateAll(log: (String) -> Unit): Int {
        var count = 0
        val enabled = store.state.value.sources.filter { it.enabled && (it.spec as? NuvioScript)?.pinned == false }
        for (source in enabled.filter { it.script.repositoryUrl == null }) {
            try {
                val offer = check(source.id) ?: continue
                if (offer.available && accept(source.id, offer.availableSha256)) count++
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { log("Watch script update failed for ${source.id} (${e.javaClass.simpleName})") }
        }
        for (url in enabled.mapNotNull { it.script.repositoryUrl }.distinct()) {
            try {
                val preview = preview(url, checkBytes = false)
                val selection = preview.changes.filter { it.selectable && it.installedId != null && !it.pinned && !it.linkExisting }
                    .map { it.entry.id }.toSet()
                count += apply(preview, selection, emptyList(), JsonObject(emptyMap()), automatic = true)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { log("Watch script repository update failed (${e.javaClass.simpleName})") }
        }
        return count
    }

    suspend fun forget(source: StoredSource) = lock.withLock {
        offers.remove(source.id)
        if (current(source.id) != null) return@withLock
        withContext(Dispatchers.IO) {
            val id = source.id
            if (id.matches(Regex("js-[0-9a-f]{10}"))) {
                val pattern = Regex("$id(?:-[0-9a-f]{64})?\\.js|$id\\.working")
                File(root, "scripts").listFiles()?.filter { it.isFile && pattern.matches(it.name) }?.forEach { it.delete() }
            }
        }
    }
}
