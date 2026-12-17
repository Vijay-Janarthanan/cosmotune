package com.cosmotune.watch

import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugin.BuiltInPlugins
import java.util.Locale

/** Exact provider keys and public addresses take precedence over compatible names. Never fold a webcam into TV. */
object ChannelMerge {
    /** Ignore punctuation but retain vowel signs and other combining marks in regional channel names. */
    fun nameKey(name: String): String = name.lowercase().filter {
        it.isLetterOrDigit() || it == '+' || (it.code > 127 && when (it.category) {
            CharCategory.NON_SPACING_MARK, CharCategory.COMBINING_SPACING_MARK, CharCategory.ENCLOSING_MARK -> true
            else -> false
        })
    }

    fun byName(channels: List<Channel>, identities: Map<String, ChannelIdentities> = emptyMap()): List<Channel> {
        // A bridge listing may share different streams with two earlier rows. Union both before the weaker name pass.
        val parent = IntArray(channels.size) { it }
        fun root(index: Int): Int {
            var i = index
            while (parent[i] != i) {
                parent[i] = parent[parent[i]]
                i = parent[i]
            }
            return i
        }
        fun join(a: Int, b: Int?) {
            if (b == null) return
            val i = root(a)
            val j = root(b)
            parent[maxOf(i, j)] = minOf(i, j)
        }
        val keys = HashMap<WatchKey, Int>()
        val addresses = HashMap<Long, Int>()
        for ((index, c) in channels.withIndex()) {
            join(index, keys.putIfAbsent(c.key, index))
            if (c.pluginId == BuiltInPlugins.WEBCAMS) continue
            for (hash in identities[c.pluginId]?.urlHashes?.get(c.key).orEmpty()) {
                join(index, addresses.putIfAbsent(hash, index))
            }
        }
        val exact = LinkedHashMap<Int, MutableList<Channel>>()
        channels.forEachIndexed { index, c -> exact.getOrPut(root(index)) { mutableListOf() } += normalised(c) }
        val groups = mutableListOf<MutableList<Channel>>()
        val byName = HashMap<String, MutableList<MutableList<Channel>>>()
        for (list in exact.values) {
            val names = list.map { nameKey(it.name) }.distinct().filter { it.isNotEmpty() }
            val match = if (list.first().pluginId == BuiltInPlugins.WEBCAMS) null else
                names.firstNotNullOfOrNull { name ->
                    byName[name]?.firstOrNull { group ->
                        group.all { a -> list.all { b -> a.pluginId != b.pluginId && agrees(a, b) } }
                    }
                }
            val group = if (match == null) list.also { groups.add(it) } else match.apply { addAll(list) }
            if (group.first().pluginId != BuiltInPlugins.WEBCAMS) for (name in names) {
                val matches = byName.getOrPut(name) { mutableListOf() }
                if (matches.none { it === group }) matches.add(group)
            }
        }
        return groups.map { group ->
            val first = group.first()
            if (group.size == 1) first else first.copy(
                also = group.drop(1),
                logoUrl = group.firstNotNullOfOrNull { it.logoUrl },
                number = group.firstNotNullOfOrNull { it.number },
                countries = group.flatMap { it.countries }.distinct(),
                languages = group.flatMap { it.languages }.distinct(),
                categories = group.flatMap { it.categories }.distinctBy { it.lowercase() }
                    .filterNot { it.equals("General", true) }.ifEmpty { listOf("General") },
                labels = group.flatMap { it.labels }.distinct(),
                maxHeight = group.maxOf { it.maxHeight },
                hasGuide = group.any { it.hasGuide },
            )
        }
    }

    private val places by lazy {
        buildMap {
            for (country in Locale.getISOCountries()) {
                val locale = Locale("", country)
                val id = if (country == "GB") "uk" else country.lowercase()
                put(locale.getDisplayCountry(Locale.ENGLISH).lowercase(), id)
                put(country.lowercase(), id)
            }
            put("usa", "us")
            put("uk", "uk")
            put("korea", "kr")
            put("czech republic", "cz")
            put("macau", "mo")
            put("hong kong", "hk")
            put("kosovo", "xk")
            put("turkey", "tr")
            put("türkiye", "tr")
        }
    }

    internal fun country(code: String): String = code.trim().lowercase().let { places[it] ?: it }
    private val languages by lazy {
        buildMap {
            for (id in Locale.getISOLanguages()) {
                val locale = Locale(id)
                put(id, id)
                put(locale.getDisplayLanguage(Locale.ENGLISH).lowercase(), id)
                runCatching { locale.getISO3Language().lowercase() }.getOrNull()?.takeIf { it.isNotBlank() }?.let { put(it, id) }
            }
        }
    }
    internal fun language(code: String): String {
        val lower = code.trim().lowercase()
        return languages[lower] ?: LanguageCodes.normalise(lower)
    }

    private fun normalised(c: Channel): Channel {
        // Some public M3U lists use group-title for a country. Preserve it as geography, not a genre.
        val countries = c.countries.map(::country).filter { it.isNotBlank() }.toMutableSet()
        val langs = c.languages.map(::language).filter { it.isNotBlank() }.toMutableSet()
        val categories = mutableListOf<String>()
        for (raw in c.categories) {
            val value = raw.trim()
            var key = value.lowercase()
            if (key.isEmpty()) continue
            if (c.pluginId == BuiltInPlugins.WEBCAMS) {
                categories += value
                continue
            }
            val region = places[key.removePrefix("vod ").substringAfterLast(" / ")]
            if (region != null) {
                if (countries.isEmpty()) countries += region
                continue
            }
            // Free-TV partitions genres by language, e.g. "VOD Movies (EN)" or "News (AR)".
            val suffix = key.substringAfterLast(" (", "").removeSuffix(")")
            if (suffix.length == 2 && key.endsWith(")") && suffix in languages) {
                langs += suffix
                key = key.substringBeforeLast(" (").removePrefix("vod ")
            }
            if (key.endsWith(" news")) {
                languages[key.removeSuffix(" news")]?.let {
                    langs += it
                    key = "news"
                }
            }
            categories += when (key) {
                "movie", "movies", "film", "films" -> "Movies"
                "sport", "sports" -> "Sports"
                "kids", "children", "children's" -> "Kids"
                "documentaries" -> "Documentary"
                "news", "general", "music", "entertainment", "religious", "family", "comedy", "education" -> key.replaceFirstChar(Char::titlecase)
                else -> if (key == value.lowercase()) value else key.replaceFirstChar(Char::titlecase)
            }
            if (key.endsWith(" news") || key.startsWith("news (")) categories += "News"
        }
        val genres = categories.distinctBy { it.lowercase() }.ifEmpty { listOf("General") }
        if (c.categories == genres && c.languages == langs.toList() && c.countries == countries.toList()) return c
        return c.copy(categories = genres, languages = langs.toList(), countries = countries.toList())
    }

    private fun agrees(a: Channel, b: Channel): Boolean =
        a.countries.isEmpty() || b.countries.isEmpty() || a.countries.any { it in b.countries }
}
