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
        val signals = history.asSequence().filter { it.completed || it.positionMs >= 120_000 }
            .sortedByDescending { it.updatedAtMs }.mapNotNull { it.summary }
            .plus(saved.asSequence().map { it.summary }).distinctBy { it.key }.take(20).toList()
        if (signals.isEmpty()) return null
        val known = mutableSetOf<String>()
        fun remember(title: TitleSummary) {
            known += title.key.value
            title.ids.imdb?.takeIf { it.isNotBlank() }?.let { known += it }
        }
        history.forEach {
            known += (it.key.seriesKey ?: it.key).value
            it.summary?.let(::remember)
        }
        saved.forEach { remember(it.summary) }
        featured?.let(::remember)
        val genres = signals.flatMap { it.genres }.filter(String::isNotBlank).groupingBy { it.lowercase() }.eachCount()
        val languages = signals.mapNotNull { it.originalLanguage }.filter(String::isNotBlank).groupingBy { it.lowercase() }.eachCount()
        val ranked = rows.asSequence().flatMap { it.items.asSequence() }.mapNotNull { item ->
            if (item.key.value in known || item.ids.imdb in known) return@mapNotNull null
            val genre = item.genres.distinct().sumOf { genres[it.lowercase()] ?: 0 }
            val language = languages[item.originalLanguage?.lowercase()] ?: 0
            if (genre + language == 0) return@mapNotNull null
            remember(item)
            item to (genre * 2 + language)
        }.sortedWith(compareByDescending<Pair<TitleSummary, Int>> { it.second }.thenByDescending { it.first.rating })
            .take(16).map { it.first }.toList()
        return if (ranked.size < 2) null else HomeRow("watch:for-you", "For you", ranked,
            subtitle = "From your watch history and My list", pageable = false)
    }

    /** While providers are answering, re-filter the visible catalogue locally with all active chips. */
    fun instant(query: WatchQuery, candidates: Sequence<TitleSummary>, year: Int): List<TitleSummary> {
        if (query.kind == WatchKind.LIVE || query.sources.isNotEmpty() || query.trimmed.length < 2) return emptyList()
        val words = WatchSearchRules.normaliseName(query.trimmed)
        if (words.isEmpty()) return emptyList()
        val checks = QueryAbility(answers = true)
        val matches = candidates.filter { WatchSearchRules.keeps(it, query, checks, year) }
            .filter { words in WatchSearchRules.normaliseName(it.name) }.distinctBy { it.key }.take(40).toList()
        return WatchSearchRules.sort(matches, query.sort, query.trimmed)
    }
}
