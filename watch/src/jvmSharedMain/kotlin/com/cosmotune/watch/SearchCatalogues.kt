package com.cosmotune.watch

import com.cosmotune.watch.model.TitleSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** A cursor is the provider's page number or raw record offset, never the displayed card count. */
internal data class SearchPage(val items: List<TitleSummary>, val next: Int? = null)
internal class SearchFeed(val id: String, val name: String, val first: Int = 0, val read: suspend (Int) -> SearchPage)
internal class SearchPlan(val ability: QueryAbility, val feeds: List<SearchFeed>)

internal suspend fun List<SearchFeed>.firstResults(): List<TitleSummary> = coroutineScope {
    val permits = Semaphore(4)
    val results = map { feed -> async {
        permits.withPermit {
            try { Result.success(feed.read(feed.first).items) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Result.failure(e) }
        }
    } }.awaitAll()
    if (results.isNotEmpty() && results.none { it.isSuccess }) throw results.first().exceptionOrNull()!!
    WatchSearchRules.merge(results.mapNotNull { it.getOrNull() })
}

internal suspend fun loadSearchPage(
    previous: SearchCatalogue,
    feed: SearchFeed,
    query: WatchQuery,
    year: Int,
    ability: QueryAbility,
    timeoutMs: Long,
    report: (Throwable) -> Unit,
): SearchCatalogue {
    val cursor = previous.next ?: return previous
    val page = try {
        withTimeoutOrNull(timeoutMs) { feed.read(cursor) }
            ?: return previous.copy(problem = "Timed out")
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (e: Exception) {
        report(e)
        return previous.copy(problem = "Couldn’t load")
    }
    val kept = page.items.filter { WatchSearchRules.keeps(it, query, ability, year) }
    return previous.copy(
        titles = WatchSearchRules.merge(listOf(previous.titles + kept)),
        next = page.next?.takeIf { it > cursor }, problem = null, answered = true,
    )
}

internal fun WatchFound.withCatalogues(pages: List<SearchCatalogue>): WatchFound {
    val grouped = pages.groupBy { it.source }
    val bySource = grouped.values.map { group -> WatchSearchRules.merge(group.map { it.titles }) }
    return copy(
        titles = WatchSearchRules.sort(WatchSearchRules.merge(bySource), query.sort, query.trimmed),
        answered = grouped.count { (_, group) -> group.any { it.answered } },
        failed = grouped.count { (_, group) -> group.any { it.problem != null } },
        catalogues = pages,
    )
}
