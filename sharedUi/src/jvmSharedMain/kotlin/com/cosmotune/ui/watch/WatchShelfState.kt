package com.cosmotune.ui.watch

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.cosmotune.cache.CacheCodec
import com.cosmotune.cache.FEED_FRESH_MS
import com.cosmotune.cache.PageCache
import com.cosmotune.watch.HomeFilter
import com.cosmotune.watch.HomeRow
import com.cosmotune.watch.ProgressiveWatchHome
import com.cosmotune.watch.ShelfLayout
import com.cosmotune.watch.WatchDiscovery
import com.cosmotune.watch.WatchHome
import com.cosmotune.watch.WatchRepository
import com.cosmotune.watch.checkSession
import com.cosmotune.watch.loadShelf
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.WatchKey
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.onEach

/** One tab in one repository session. Each filter combination has its own grid, card selection and offset. */
internal class WatchHomeMemory(val filter: HomeFilter, val revision: Long) {
    val page = LazyListState()
    var stage = 0
    val preview = MutableStateFlow<WatchHome?>(null)
    private val shelves = mutableMapOf<Pair<String, Map<String, String>>, ShelfMemory>()
    val filters = mutableStateMapOf<String, Map<String, String>>()
    private val recovered = mutableStateMapOf<String, List<HomeRow>>()
    val discovering = mutableStateMapOf<String, Boolean>()

    fun shelf(row: HomeRow) = shelves.getOrPut(row.id to row.catalog?.extras.orEmpty()) { ShelfMemory() }

    fun rows(home: WatchHome): List<HomeRow> = home.rows.flatMap { row ->
        val restored = row.pluginId?.let { recovered[it] }
        when {
            restored == null -> listOf(row)
            row.id.startsWith("source:") -> restored
            home.rows.any { it.id == "source:${row.pluginId}" } -> emptyList()
            else -> listOf(row)
        }
    }

    suspend fun retrySource(repository: WatchRepository, pluginId: String) {
        if (repository !is ProgressiveWatchHome || discovering[pluginId] == true) return
        discovering[pluginId] = true
        try {
            val rows = repository.discoverShelves(pluginId, filter, revision)
            repository.checkSession(revision)
            recovered[pluginId] = rows
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the previous cards and the retry action.
        } finally {
            discovering.remove(pluginId)
        }
    }

    fun loaded(home: WatchHome, layout: ShelfLayout) = rows(home).asSequence()
        .filterNot { it.id in layout.hidden }
        .flatMap { seed -> (shelves[seed.id to seed.catalog?.extras.orEmpty()]?.current(seed) ?: seed).items.asSequence() }
}

internal class ShelfMemory {
    val rail = LazyListState()
    val grid = LazyGridState()
    var selected: WatchKey? = null
    var selectedInGrid = false
    private var loaded by mutableStateOf<Pair<HomeRow, HomeRow>?>(null)
    var fetching by mutableStateOf(false)
        private set

    fun current(seed: HomeRow): HomeRow {
        val (before, after) = loaded ?: return seed
        if (before == seed) return after
        if (seed.pending) return after.copy(pending = true)
        if (seed.error != null && after.items.isNotEmpty()) return seed.copy(items = after.items)
        return seed
    }

    suspend fun request(repository: WatchRepository, memory: WatchHomeMemory, seed: HomeRow) {
        val row = current(seed)
        if (fetching || row.pending || row.next == null && !row.deferred) return
        fetching = true
        try {
            val result = repository.loadShelf(row, memory.filter, memory.revision, refresh = row.deferred)
            currentCoroutineContext().ensureActive()
            repository.checkSession(memory.revision)
            loaded = seed to result
        } finally {
            fetching = false
        }
    }
}

private data class HomeViewer(val profile: String, val revision: Long, val languages: List<String>)
private class ViewerTabs(val viewer: HomeViewer) {
    val selected = mutableStateOf(HomeFilter.ALL)
    val tabs = mutableMapOf<HomeFilter, WatchHomeMemory>()
}
private val homes = WeakHashMap<WatchRepository, ViewerTabs>()

@Composable
private fun viewerTabs(repository: WatchRepository): ViewerTabs {
    val profile by repository.activeProfile.collectAsState()
    val revision by repository.sessionRevision.collectAsState()
    val languages = repository.preferences.collectAsState().value.homeLanguages
    val viewer = HomeViewer(profile, revision, languages)
    return remember(repository, viewer) {
        synchronized(homes) {
            homes[repository]?.takeIf { it.viewer == viewer } ?: ViewerTabs(viewer).also { homes[repository] = it }
        }
    }
}

@Composable
internal fun rememberHomeFilter(repository: WatchRepository) = viewerTabs(repository).selected

@Composable
internal fun rememberHomeMemory(repository: WatchRepository, filter: HomeFilter): WatchHomeMemory {
    val owner = viewerTabs(repository)
    return owner.tabs.getOrPut(filter) { WatchHomeMemory(filter, owner.viewer.revision) }
}

@Composable
internal fun rememberRelatedTitles(shown: TitleSummary, actions: WatchActions): List<TitleSummary> {
    val repository = actions.repository
    val owner = viewerTabs(repository)
    val layouts = repository.preferences.collectAsState().value.shelves
    return remember(owner, shown, layouts) {
        val loaded = owner.tabs.values.asSequence().flatMap { tab ->
            val home = tab.preview.value ?: return@flatMap emptySequence()
            tab.loaded(home, layouts[tab.filter] ?: ShelfLayout())
        }
        WatchDiscovery.related(shown, loaded)
    }
}

/**
 * Only complete snapshots go to disk. A process copy belongs to the repository and revision, while
 * the persistent namespace is a digest of the installation, account sessions, profile and languages.
 */
internal fun watchHomeEntry(repository: WatchRepository, memory: WatchHomeMemory): com.cosmotune.cache.CachedLoad<WatchHome> {
    val pages = PageCache.of(repository, persistent = false)
    val disk = watchPages(repository)
    val diskKey = repository.homeCacheScope?.let { "watch:home:v4:$it:${memory.filter}" }
    val key = "watch:home:${memory.revision}:${repository.activeProfile.value}:${repository.preferences.value.homeLanguages}:${memory.filter}"
    val codec = CacheCodec.json(WatchHome.serializer())
    return pages.entry<WatchHome>(key, FEED_FRESH_MS) {
        repository.checkSession(memory.revision)
        val previous = pages.peek<WatchHome>(key)?.state?.value?.data ?: diskKey?.let { disk.readSaved(it, codec)?.second }
            ?.takeIf { it.cacheScope == repository.homeCacheScope && it.filter == memory.filter }
        repository.checkSession(memory.revision)
        memory.preview.value = previous
        val answer = if (repository is ProgressiveWatchHome) {
            repository.homeUpdates(memory.filter, previous).onEach {
                repository.checkSession(memory.revision)
                memory.preview.value = it
            }.last()
        } else repository.home(memory.filter)
        repository.checkSession(memory.revision)
        memory.preview.value = answer
        if (diskKey != null) disk.writeSaved(diskKey, answer.copy(continueWatching = emptyList()), codec)
        answer
    }
}
