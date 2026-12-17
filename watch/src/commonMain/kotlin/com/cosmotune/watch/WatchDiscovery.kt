package com.cosmotune.watch

import com.cosmotune.watch.model.MyListEntry
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.WatchProgress

/** Only the current profile's library and the already loaded catalogue participate. */
object WatchDiscovery {
    internal fun picks(
        rows: List<HomeRow>,
        history: Collection<WatchProgress>,
        saved: List<MyListEntry>,
        featured: TitleSummary?,
    ): HomeRow? {
        val signals = mergeWatchTitles(history.asSequence().filter { it.completed || it.positionMs >= 120_000 }
            .sortedByDescending { it.updatedAtMs }.mapNotNull { it.summary }
            .plus(saved.asSequence().map { it.summary }).take(40).asIterable()).take(20)
        if (signals.isEmpty()) return null
        val known = mutableSetOf<String>()
        fun remember(title: TitleSummary) {
            known += title.aliasKeys().map { it.value }
        }
        history.forEach {
            known += (it.key.seriesKey ?: it.key).value
            it.summary?.let(::remember)
        }
        saved.forEach { remember(it.summary) }
        featured?.let(::remember)
        val genres = signals.flatMap { it.genres }.filter(String::isNotBlank).groupingBy { it.lowercase() }.eachCount()
        val languages = signals.mapNotNull { it.originalLanguage }.filter(String::isNotBlank).groupingBy { it.lowercase() }.eachCount()
        val ranked = mergeWatchTitles(rows.flatMap { it.items }.distinct()).asSequence().mapNotNull { item ->
            if (item.aliasKeys().any { it.value in known }) return@mapNotNull null
            val genre = item.genres.distinct().sumOf { genres[it.lowercase()] ?: 0 }
            val language = languages[item.originalLanguage?.lowercase()] ?: 0
            if (genre + language == 0) return@mapNotNull null
            remember(item)
            item to (genre * 2 + language)
        }.sortedWith(compareByDescending<Pair<TitleSummary, Int>> { it.second }.thenByDescending { it.first.rating })
            .take(16).map { it.first }.toList()
        return if (ranked.size < 2) null else HomeRow("watch:for-you", "For you", ranked,
            subtitle = "Based on ${signals.first().name}", pageable = false)
    }

    /** Used only when the provider has no related titles. The caller supplies this viewer's loaded cards. */
    fun related(shown: TitleSummary, loaded: Sequence<TitleSummary>): List<TitleSummary> {
        val genres = shown.genres.map { it.lowercase() }.filter { it.isNotBlank() }.toSet()
        if (genres.isEmpty()) return emptyList()
        return mergeWatchTitles(loaded.filter { it.type == shown.type }.asIterable())
            .filterNot { it.sameTitleAs(shown) }
            .map { it to it.genres.count { g -> g.lowercase() in genres } }.filter { it.second > 0 }
            .sortedByDescending { it.second }.take(16).map { it.first }
    }

    /** While providers are answering, re-filter the visible catalogue locally with all active chips. */
    fun instant(query: WatchQuery, candidates: Sequence<TitleSummary>, year: Int): List<TitleSummary> {
        if (query.kind == WatchKind.LIVE || query.sources.isNotEmpty() || query.trimmed.length < 2) return emptyList()
        val words = WatchSearchRules.normaliseName(query.trimmed)
        if (words.isEmpty()) return emptyList()
        val checks = QueryAbility(answers = true)
        val matches = candidates.filter { WatchSearchRules.keeps(it, query, checks, year) }
            .filter { words in WatchSearchRules.normaliseName(it.name) }.take(120).toList()
        return WatchSearchRules.sort(mergeWatchTitles(matches.distinct()).take(40), query.sort, query.trimmed)
    }
}
