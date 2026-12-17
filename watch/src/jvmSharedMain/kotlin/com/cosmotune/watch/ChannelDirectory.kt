package com.cosmotune.watch

import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugin.BuiltInPlugins
import com.cosmotune.watch.plugin.WatchPlugin
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * One directory for filtering, counts and playback. Each alternate key points back to the visible row.
 * Stream identity hashes are rebuilt alongside the plugin lists, never persisted to the profile.
 */
internal class ChannelDirectory(val raw: Map<WatchKey, List<Channel>>, plugins: List<WatchPlugin>) {
    private val names = plugins.associate { it.id to it.displayName }
    private val channels = ChannelMerge.byName(raw.values.flatten(), plugins.mapNotNull { p ->
        (p as? ChannelIdentities)?.let { p.id to it }
    }.toMap())
    private val byKey = buildMap {
        for (channel in channels) {
            put(channel.key, channel)
            for (other in channel.also) put(other.key, channel)
        }
    }
    private val guideEnd = ConcurrentHashMap<WatchKey, Long>()
    @Volatile var guideIndexUntil = 0L
        private set

    operator fun get(key: WatchKey): Channel? = byKey[key]

    fun owners(channel: Channel): List<Channel> {
        val c = byKey[channel.key] ?: channel
        // Use the original, unmerged first listing. Its EPG id, server number and catch-up details are provider-specific.
        val first = raw[c.key]?.firstOrNull { it.pluginId == c.pluginId } ?: c
        return if (c.also.isEmpty()) listOf(first) else listOf(first) + c.also
    }

    fun favouriteKeys(stored: Set<String>): Set<WatchKey> = stored.mapTo(mutableSetOf()) {
        val key = WatchKey(it)
        byKey[key]?.key ?: key
    }

    fun noteGuide(channel: Channel, end: Long) {
        val key = byKey[channel.key]?.key ?: channel.key
        guideEnd.merge(key, end) { old, latest -> maxOf(old, latest) }
    }

    fun indexGuides(index: Map<String, Set<String>>, until: Long) {
        for (channel in channels) {
            if (channel.listings().any { own ->
                    val ids = index[own.pluginId]
                    ids != null && (own.epgId?.let { it in ids } == true || own.tvgId?.let { it in ids } == true)
                }) noteGuide(channel, until)
        }
        guideIndexUntil = until
    }

    private fun Channel.listings(): Sequence<Channel> = sequenceOf(this) + also.asSequence()

    fun browse(
        filter: ChannelFilter, stored: Set<String>, place: WatchPlace, health: Map<WatchKey, Boolean>, now: Long,
        withCounts: Boolean,
    ): Pair<List<Channel>, ChannelFacets> {
        val favourite = favouriteKeys(stored)
        val webcams = filter.webcams || filter.pluginId == BuiltInPlugins.WEBCAMS
        val country = filter.country?.let(ChannelMerge::country)
        val languages = (filter.languages + listOfNotNull(filter.language)).mapTo(mutableSetOf(), ChannelMerge::language)
        val query = filter.query?.trim()?.takeIf { it.isNotEmpty() }
        val needle = query?.let(ChannelMerge::nameKey)?.takeIf { it.isNotEmpty() }
        val countries = mutableMapOf<String, Int>()
        val langs = mutableMapOf<String, Int>()
        val categories = mutableMapOf<String, Int>()
        val providers = mutableMapOf<String, Int>()
        val result = mutableListOf<Channel>()
        fun MutableMap<String, Int>.count(id: String) { this[id] = (this[id] ?: 0) + 1 }
        for (c in channels) {
            if ((c.pluginId == BuiltInPlugins.WEBCAMS) != webcams) continue
            if (filter.favouritesOnly && c.key !in favourite) continue
            if (c.maxHeight < filter.minHeight) continue
            val working = health[c.key] ?: c.working
            if (filter.workingOnly && working != true) continue
            val guide = c.hasGuide || (guideEnd[c.key] ?: 0L) > now
            if (filter.guideOnly && !guide) continue
            if (query != null && c.listings().none { it.name.contains(query, true) ||
                    (needle != null && ChannelMerge.nameKey(it.name).contains(needle)) }) continue
            val inCountry = country == null || country in c.countries
            val speaks = languages.isEmpty() || c.languages.any { it in languages }
            val genre = filter.category == null || c.categories.any { it.equals(filter.category, true) }
            val provider = filter.pluginId == null || c.asListedBy(filter.pluginId) != null
            if (withCounts) {
                if (speaks && genre && provider) c.countries.forEach { countries.count(it) }
                if (inCountry && genre && provider) c.languages.forEach { langs.count(it) }
                if (inCountry && speaks && provider) c.categories.forEach { categories.count(it) }
                if (inCountry && speaks && genre) {
                    if (c.also.isEmpty()) providers.count(c.pluginId)
                    else c.listings().map { it.pluginId }.distinct().forEach { providers.count(it) }
                }
            }
            if (inCountry && speaks && genre && provider) {
                result += if (working == c.working && guide == c.hasGuide) c else c.copy(working = working, hasGuide = guide)
            }
        }
        fun facets(counts: Map<String, Int>, yours: (String) -> Boolean = { false }, name: (String) -> String): List<Facet> =
            counts.map { (id, count) -> Facet(id, name(id), count, yours(id)) }
                .sortedWith(compareBy({ !it.yours }, { -it.count }, { it.name }))
        if (!withCounts) {
            // Compute rank once per row, instead of rebuilding alternate lists on each comparison.
            val scores = result.associate { it.key to ChannelRank.popularity(owners(it)) }
            val local = result.associate { it.key to ChannelRank.local(it, place) }
            result.sortWith(compareBy({ it.key !in favourite }, { local[it.key] }, { -(scores[it.key] ?: 0) },
                { it.number ?: Int.MAX_VALUE }, { it.name.lowercase() }))
        }
        return result to ChannelFacets(
            facets(countries, place::isCountry) { Locale("", if (it == "uk") "GB" else it.uppercase()).getDisplayCountry(Locale.ENGLISH).ifBlank { it.uppercase() } },
            facets(langs, place::isLanguage) { Locale(it).getDisplayLanguage(Locale.ENGLISH).ifBlank { it } },
            facets(categories) { it }, result.size, facets(providers) { names[it] ?: it },
        )
    }
}

/** Play evidence belongs to the current profile. Keep only opaque fingerprints and forget stale observations. */
internal class LivePlaybackHealth {
    private data class Attempt(val profile: String, val channel: WatchKey, val copy: Long)
    private data class Observation(val at: Long, val playing: Boolean)
    private val recent = LinkedHashMap<Attempt, Observation>()

    @Synchronized fun record(profile: String, key: WatchKey, stream: Stream, working: Boolean, now: Long) {
        val attempt = Attempt(profile, key, channelUrlHash(stream.url))
        recent.remove(attempt)
        recent[attempt] = Observation(now, working)
        if (recent.size > 256) recent.remove(recent.keys.first())
    }

    @Synchronized fun results(profile: String, now: Long): Map<WatchKey, Boolean> {
        val result = mutableMapOf<WatchKey, Boolean>()
        for ((attempt, observation) in recent) {
            if (attempt.profile != profile || now - observation.at !in 0L..SHELF_LIFE_MS) continue
            result[attempt.channel] = observation.playing || result[attempt.channel] == true
        }
        return result
    }

    @Synchronized fun failedUrls(profile: String, key: WatchKey, now: Long): Set<Long> = recent
        .filter { (k,v) -> k.profile == profile && k.channel == key && !v.playing && now - v.at in 0L..RETRY_AFTER_MS }
        .keys.mapTo(mutableSetOf()) { it.copy }

    companion object {
        private const val SHELF_LIFE_MS = 6 * 60 * 60_000L
        private const val RETRY_AFTER_MS = 10 * 60_000L
    }
}
