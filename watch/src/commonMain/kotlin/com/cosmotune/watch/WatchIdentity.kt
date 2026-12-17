package com.cosmotune.watch

import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.ExternalIds
import com.cosmotune.watch.model.MyListEntry
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.ProviderRef
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProgress

private val imdbNumber = Regex("tt[0-9]+")

internal fun WatchKey.externalIds() = ExternalIds(
    tmdb = if (namespace == "tmdb") id.toIntOrNull()?.takeIf { it > 0 } else null,
    imdb = if (namespace == "imdb") id.takeIf(imdbNumber::matches) else null,
)

private fun TitleSummary.confirmed() = key.externalIds().merge(ids.copy(
    tmdb = ids.tmdb?.takeIf { it > 0 }, imdb = ids.imdb?.takeIf(imdbNumber::matches),
))

internal fun TitleType.keyFor(namespace: String, id: String): WatchKey =
    if (this == TitleType.FILM) WatchKey.film(namespace, id) else WatchKey.series(namespace, id)

/** An episode always inherits the *series* identity. Its own external IDs describe a different record. */
internal fun WatchKey.under(title: WatchKey): WatchKey = when {
    kind == WatchKey.Kind.EPISODE && title.kind == WatchKey.Kind.SERIES && season != null && episode != null ->
        WatchKey.episode(title.namespace, title.id, season!!, episode!!)
    kind == title.kind -> title
    else -> this
}

/** Aliases are typed. A movie and a series with the same numeric ID are unrelated. */
fun TitleSummary.aliasKeys(): Set<WatchKey> = buildSet {
    add(key)
    if (key.kind != WatchKey.Kind.SERIES && key.kind != WatchKey.Kind.FILM) return@buildSet
    val external = confirmed()
    external.tmdb?.let { add(type.keyFor("tmdb", it.toString())) }
    external.imdb?.let { add(type.keyFor("imdb", it)) }
    providerRefs.forEach { add(type.keyFor(it.pluginId, it.id)) }
}

internal fun ExternalIds.conflicts(other: ExternalIds): Boolean =
    tmdb != null && other.tmdb != null && tmdb != other.tmdb ||
        imdb != null && other.imdb != null && imdb != other.imdb

fun TitleSummary.sameTitleAs(other: TitleSummary): Boolean = type == other.type &&
    (key == other.key || !confirmed().conflicts(other.confirmed()) && aliasKeys().any(other.aliasKeys()::contains))

/** Older cards may have the provider's ID only in the key. Preserve that route when a public ID becomes known. */
internal fun TitleSummary.routes(): List<ProviderRef> {
    if (key.namespace == "tmdb" || key.namespace == "imdb" || providerRefs.any { it.pluginId == key.namespace && it.id == key.id }) return providerRefs
    if (key.kind != WatchKey.Kind.SERIES && key.kind != WatchKey.Kind.FILM) return providerRefs
    return providerRefs + ProviderRef(key.namespace, key.id, if (type == TitleType.FILM) "movie" else "series")
}

/** Keep the first display card, join only confirmed IDs and retain *all* ways to address it. */
internal fun TitleSummary.linked(other: TitleSummary? = null): TitleSummary {
    if (key.kind != WatchKey.Kind.SERIES && key.kind != WatchKey.Kind.FILM) return this
    val own = confirmed()
    val match = other?.takeIf { it.type == type && !own.conflicts(it.confirmed()) }
    val external = match?.let { own.merge(it.confirmed()) } ?: own
    val preferred = external.tmdb?.let { type.keyFor("tmdb", it.toString()) }
        ?: external.imdb?.let { type.keyFor("imdb", it) } ?: key
    val refs = if (preferred == key && match == null) providerRefs else (routes() + match?.routes().orEmpty()).distinct()
    val merged = external.merge(ids)
    return if (preferred == key && merged == ids && refs == providerRefs) this
        else copy(key = preferred, ids = merged, providerRefs = refs)
}

/**
 * A source that knows both IMDb and TMDB can arrive after the two single-ID cards. Join those groups at
 * the earliest slot, retaining interleaved source order. No title text, date or fuzzy matching is used.
 */
internal fun mergeWatchTitles(items: Iterable<TitleSummary>): List<TitleSummary> {
    val slots = mutableListOf<TitleSummary?>()
    val owner = mutableMapOf<WatchKey, Int>()
    for (item in items) {
        val matches = item.aliasKeys().mapNotNull(owner::get).distinct().sorted()
        var combined = item
        var index = slots.size
        for (slot in matches) {
            val card = slots[slot] ?: continue
            if (!card.sameTitleAs(combined)) continue
            if (card != combined) combined = if (index == slots.size) card.linked(combined) else combined.linked(card)
            index = minOf(index, slot)
            slots[slot] = null
        }
        if (index == slots.size) slots.add(combined) else slots[index] = combined
        for (alias in combined.aliasKeys()) owner[alias] = index
    }
    return slots.filterNotNull()
}

/** Episode-specific routes outrank the fallback series route of that provider. */
internal fun Episode.routesWith(series: List<ProviderRef>): List<ProviderRef> =
    (providerRefs + series).distinctBy { Triple(it.pluginId, it.id, it.type) }

/** Adapt only the request sent to the plugin. Player, progress and room keep the shared key. */
internal fun PlayTarget.forProvider(pluginId: String): PlayTarget = when (this) {
    is PlayTarget.Film -> providerRefs.firstOrNull { it.pluginId == pluginId }?.let {
        copy(key = WatchKey.film(pluginId, it.id))
    } ?: this
    is PlayTarget.EpisodeOf -> providerRefs.firstOrNull { it.pluginId == pluginId }?.let {
        copy(key = WatchKey.episode(pluginId, it.id, season, episode))
    } ?: this
    else -> this
}

/** A read-only index of a single profile, including older entries that predate provider references. */
internal class WatchLibrary(
    val entries: List<MyListEntry>,
    val stored: Map<String, WatchProgress>,
) {
    private val cards = buildMap<WatchKey, TitleSummary> {
        val all = this@WatchLibrary.entries.map { it.summary } + stored.values.mapNotNull { it.summary }.distinct()
        for (card in mergeWatchTitles(all)) {
            val linked = card.linked()
            for (alias in linked.aliasKeys()) put(alias, linked)
        }
    }
    fun card(key: WatchKey): TitleSummary? = cards[key.seriesKey ?: key]
    fun linked(summary: TitleSummary): TitleSummary = summary.linked(summary.aliasKeys().firstNotNullOfOrNull(cards::get))
    val list = entries.map { entry ->
        val card = card(entry.key) ?: entry.summary
        if (card == entry.summary) entry else entry.copy(key = card.key, summary = card)
    }.distinctBy { it.key }

    val positions = buildMap<WatchKey, WatchProgress> {
        for (place in stored.values) {
            val card = card(place.key)
            val key = card?.let { place.key.under(it.key) } ?: place.key
            if ((get(key)?.updatedAtMs ?: Long.MIN_VALUE) > place.updatedAtMs) continue
            put(key, if (place.summary == card && place.key == key) place else place.copy(key = key, summary = card ?: place.summary))
        }
    }
    fun progress(key: WatchKey): WatchProgress? = positions[card(key)?.let { key.under(it.key) } ?: key]
}
