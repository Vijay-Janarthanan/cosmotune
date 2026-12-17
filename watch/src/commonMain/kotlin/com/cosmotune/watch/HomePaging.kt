package com.cosmotune.watch

import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

/** Numbered APIs start at page one. Offset APIs count every record returned, including invalid ones. */
@Serializable
data class HomePosition(val offset: Int = 0, val page: Int = 1) {
    fun after(rawCount: Int) = HomePosition(offset + rawCount, page + 1)
}

data class HomePage(
    val items: List<TitleSummary>,
    val consumed: Int,
    val next: HomePosition?,
    val error: String? = null,
) {
    val exhausted get() = next == null

    companion object {
        fun offset(items: List<TitleSummary>, position: HomePosition, rawCount: Int = items.size, total: Int? = null, pageable: Boolean = true): HomePage {
            val next = position.after(rawCount).takeIf { pageable && rawCount > 0 && (total == null || it.offset < total) }
            return HomePage(items, rawCount, next)
        }

        fun failed(position: HomePosition, message: String) = HomePage(emptyList(), 0, position, message)
    }
}

val HomeFilter.titleType: TitleType? get() = when (this) {
    HomeFilter.FILMS -> TitleType.FILM
    HomeFilter.SERIES -> TitleType.SERIES
    else -> null
}

interface ProgressiveWatchHome {
    fun homeUpdates(filter: HomeFilter, previous: WatchHome? = null): Flow<WatchHome>
    suspend fun discoverShelves(pluginId: String, filter: HomeFilter, revision: Long): List<HomeRow>
}

/** A loader may be cancelled after an HTTP response or after waiting for a permit. Never commit it to another session. */
fun WatchRepository.checkSession(revision: Long) {
    if (sessionRevision.value != revision) throw CancellationException("Watch session changed")
}

/** Fetch until the display can advance. A provider that keeps repeating a page requires an explicit next action. */
suspend fun WatchRepository.loadShelf(
    row: HomeRow,
    filter: HomeFilter,
    revision: Long,
    refresh: Boolean = false,
): HomeRow {
    var position = if (refresh) HomePosition() else row.next ?: return row
    val replacing = refresh || row.retryRefresh
    var shown = if (replacing) emptyList() else row.items
    var consumed = if (refresh) 0 else row.consumed
    repeat(3) {
        checkSession(revision)
        val batch = try {
            homePage(row, filter, position, revision)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            HomePage.failed(position, "Couldn't load titles")
        }
        checkSession(revision)
        if (batch.error != null) {
            return row.copy(pending = false, deferred = false, error = batch.error,
                next = position, consumed = consumed, retryRefresh = replacing)
        }
        consumed += batch.consumed
        val filtered = batch.items.filter { filter.titleType == null || it.type == filter.titleType }
        val merged = WatchSearchRules.merge(listOf(shown + filtered))
        val next = batch.next?.takeIf { row.pageable && it != position }
        if (next == null || merged.size > shown.size || filtered.any { card -> shown.none { it.sameTitleAs(card) } }) {
            return row.copy(items = merged, consumed = consumed, next = next, deferred = false,
                pending = false, error = null, retryRefresh = false)
        }
        shown = merged
        position = next
    }
    return row.copy(next = position, consumed = consumed, deferred = false, pending = false,
        error = "No new titles on these pages", retryRefresh = replacing)
}

@Serializable
data class ShelfLayout(
    val pinned: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
    val order: List<String> = emptyList(),
) {
    fun arrange(rows: List<HomeRow>): List<HomeRow> {
        val rank = order.withIndex().associate { it.value to it.index }
        return rows.sortedWith(compareBy<HomeRow> { it.id !in pinned }.thenBy { rank[it.id] ?: Int.MAX_VALUE })
    }

    fun pin(id: String) = copy(pinned = if (id in pinned) pinned - id else pinned + id, hidden = hidden - id)
    fun hide(id: String) = copy(hidden = if (id in hidden) hidden - id else hidden + id, pinned = pinned - id)
    fun move(rows: List<HomeRow>, id: String, by: Int): ShelfLayout {
        val ids = arrange(rows).map { it.id }.toMutableList()
        val from = ids.indexOf(id)
        val to = from + by
        if (from < 0 || to !in ids.indices || (id in pinned) != (ids[to] in pinned)) return this
        ids.add(to, ids.removeAt(from))
        return copy(order = ids + order.filterNot { it in ids })
    }
}
