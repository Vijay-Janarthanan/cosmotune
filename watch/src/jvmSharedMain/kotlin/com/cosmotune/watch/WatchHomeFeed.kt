package com.cosmotune.watch

import com.cosmotune.watch.meta.MetadataProvider
import com.cosmotune.watch.plugin.Capability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

private const val FIRST_SHELVES = 4

/**
 * Entries in [slots] have provider order, independent of completion order. Network calls never hold the
 * publication lock. The first response is local and every completed shelf can be drawn immediately.
 */
internal fun DefaultWatchRepository.loadHome(
    filter: HomeFilter,
    saved: WatchHome?,
    metadata: MetadataProvider,
    timeoutMs: Long,
    feature: suspend (List<HomeRow>) -> Featured?,
): Flow<WatchHome> = channelFlow {
    val revision = sessionRevision.value
    val namespace = homeCacheScope
    val previous = saved?.takeIf { it.cacheScope == namespace && it.filter == filter }
    val guard = launch {
        sessionRevision.first { it != revision }
        this@channelFlow.cancel("Watch session changed")
    }
    try {
        val settings = preferences.value
        val layout = settings.shelves[filter] ?: ShelfLayout()
        val sources = if (filter == HomeFilter.LIVE) emptyList() else activePlugins().filter { Capability.CATALOG in it.capabilities }
        val cached = previous?.rows.orEmpty().associateBy { it.id }
        val slots = sources.map { plugin ->
            cached.values.filter { it.pluginId == plugin.id && it.items.isNotEmpty() }
                .ifEmpty { listOf(HomeRow("source:${plugin.id}", plugin.displayName, emptyList(), pluginId = plugin.id, pending = true)) }
        }.toMutableList()
        val meta = if (filter == HomeFilter.LIVE) emptyList() else metadata.shelves(filter.titleType, settings.homeLanguages)
        slots.add(meta.map { cached[it.id] ?: it.copy(pending = true, deferred = false) })
        var live = previous?.liveNow.orEmpty()
        var featured = previous?.featured
        var picks = cached["watch:for-you"]
        val lock = Mutex()
        fun visible() = slots.flatten().filter { it.id !in layout.hidden && it.items.isNotEmpty() }
        suspend fun publish(done: Boolean = false, change: () -> Unit = {}) = lock.withLock {
            checkSession(revision)
            change()
            val going = continueWatching.value.filter { filter != HomeFilter.LIVE && (filter.titleType == null || it.summary.type == filter.titleType) }
            val rows = listOfNotNull(picks) + slots.flatten().filter { it.items.isNotEmpty() || it.deferred || it.pending || it.error != null }
            if (featured == null) {
                val titles = visible().flatMap { it.items }
                val pick = titles.firstOrNull { it.originalLanguage in settings.homeLanguages && it.backdropUrl != null }
                    ?: titles.firstOrNull { it.backdropUrl != null } ?: titles.firstOrNull()
                if (pick != null) featured = Featured(pick, listOfNotNull(pick.badge))
            }
            send(WatchHome(featured, going, live, rows, empty = done && rows.isEmpty() && live.isEmpty() && going.isEmpty(),
                cacheScope = namespace, filter = filter))
        }
        publish()

        suspend fun load(index: Int, definitions: List<HomeRow>) {
            val ordered = layout.arrange(definitions).filter { it.id !in layout.hidden }
            val eager = ordered.take(FIRST_SHELVES).mapTo(mutableSetOf()) { it.id }
            val fifth = ordered.getOrNull(FIRST_SHELVES)
            publish {
                slots[index] = definitions.map { definition ->
                    val old = cached[definition.id]?.takeIf { it.catalog == definition.catalog && it.items.isNotEmpty() }
                    if (definition.id in eager || definition.id == fifth?.id) (old ?: definition).copy(pending = true, deferred = false, error = null)
                    else old?.copy(deferred = true, error = null) ?: definition
                }
            }
            // Two permits per source leave room for a different provider under the global three-request limit.
            val own = Semaphore(2)
            suspend fun fetch(definition: HomeRow) = own.withPermit {
                val old = cached[definition.id]?.takeIf { it.catalog == definition.catalog }
                val loaded = loadShelf(old ?: definition, filter, revision, refresh = true)
                publish { slots[index] = slots[index].map { if (it.id == definition.id) loaded else it } }
            }
            coroutineScope {
                ordered.take(FIRST_SHELVES).forEach { definition -> launch { fetch(definition) } }
            }
            // An empty start must not strand a later catalogue. The remaining definitions are still
            // independently scrollable if the next one is empty as well.
            if (fifth != null) {
                if (lock.withLock { slots[index].none { it.id in eager && it.items.isNotEmpty() } }) fetch(fifth)
                else publish {
                    slots[index] = slots[index].map { if (it.id == fifth.id) it.copy(pending = false, deferred = true) else it }
                }
            }
        }

        val discovery = Semaphore(3)
        coroutineScope {
            if (filter == HomeFilter.LIVE || filter == HomeFilter.ALL) launch {
                val now = try {
                    withTimeoutOrNull(timeoutMs) {
                        if (filter == HomeFilter.LIVE) liveNow(30) else homeLivePreview()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) { null }
                if (now != null) publish { live = now }
            }
            sources.forEachIndexed { index, plugin ->
                launch {
                    val definitions = try {
                        discovery.withPermit { discoverShelves(plugin.id, filter, revision) }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (problem: Exception) {
                        publish {
                            val message = when ((problem as? com.cosmotune.watch.http.WatchHttpException)?.code) {
                                404, 410 -> "Catalogue unavailable from this source"
                                429 -> "Too many requests. Try again later."
                                else -> "Couldn't load catalogues"
                            }
                            val failure = HomeRow("source:${plugin.id}", plugin.displayName, emptyList(), pluginId = plugin.id,
                                pageable = false, error = message)
                            slots[index] = listOf(failure) + slots[index].filter { it.items.isNotEmpty() }
                        }
                        return@launch
                    }
                    load(index, definitions)
                }
            }
            if (meta.isNotEmpty()) launch { load(sources.size, meta) }
        }
        val rows = visible()
        val state = store.state.value
        picks = WatchDiscovery.picks(rows, state.progress.values, state.myList, featured?.summary)
        publish()
        val regional = rows.asSequence().filter { it.id.startsWith("tmdb:lang:") }.flatMap { it.items.asSequence() }
            .firstOrNull { it.backdropUrl != null }
        featured = if (regional != null) Featured(regional, progress = state.progress[regional.key.value]) else feature(rows)
        publish(done = true)
    } finally {
        guard.cancel()
    }
}
