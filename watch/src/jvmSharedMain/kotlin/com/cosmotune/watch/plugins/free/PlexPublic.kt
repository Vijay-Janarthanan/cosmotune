package com.cosmotune.watch.plugins.free

import com.cosmotune.watch.HomePage
import com.cosmotune.watch.HomePosition
import com.cosmotune.watch.http.WatchHttp
import com.cosmotune.watch.http.child
import com.cosmotune.watch.http.str
import com.cosmotune.watch.meta.NameMatch
import com.cosmotune.watch.model.*
import com.cosmotune.watch.plugin.BuiltInPlugins
import com.cosmotune.watch.plugin.CatalogDef
import com.cosmotune.watch.plugin.WatchPlugin
import com.cosmotune.watch.plugins.servers.PlexPlugin
import com.cosmotune.watch.http.WatchHttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import java.io.IOException

internal class PlexFreeSource(
    private val native: WatchPlugin, private val vod: PlexPlugin, private val pages: PlexPublic,
    private val official: Boolean,
) : WatchPlugin {
    override val id = native.id
    override val kind = native.kind
    override val displayName = native.displayName
    override val badge = native.badge
    override val capabilities = native.capabilities
    @Volatile private var rejected = false
    private val gate = Mutex()

    private suspend fun usePages(retry: Boolean = false): Boolean {
        if (official) return true
        return gate.withLock {
            if (!rejected || retry) {
                if (retry && rejected) vod.retryGuest()
                rejected = try { vod.token(); false }
                catch (e: WatchHttpException) {
                    if (e.code !in setOf(401, 403, 404, 410, 429)) throw e
                    true
                }
            }
            rejected
        }
    }

    override suspend fun catalogs() = if (usePages(retry = true)) pages.catalogs() else native.catalogs()
    override suspend fun catalogPage(catalog: CatalogDef, skip: Int) = catalogBatch(catalog, HomePosition(skip)).items
    override suspend fun catalogBatch(catalog: CatalogDef, position: HomePosition) =
        if (usePages()) pages.batch(catalog, position) else native.catalogBatch(catalog, position)
    override suspend fun search(query: String, type: TitleType?) =
        if (usePages()) pages.search(query, type) else native.search(query, type)
    override suspend fun title(key: WatchKey) = if (usePages()) pages.title(key) else native.title(key)
    override suspend fun episodes(series: WatchKey, season: Int) =
        if (usePages()) emptyList() else native.episodes(series, season)
    override suspend fun streams(target: PlayTarget) = if (usePages()) pages.streams(target) else native.streams(target)
    override suspend fun channels() = if (usePages()) pages.channels() else native.channels()
    override suspend fun guide(channels: List<Channel>, fromMs: Long, toMs: Long) =
        if (usePages()) pages.guide(channels, fromMs, toMs) else native.guide(channels, fromMs, toMs)

    override suspend fun health(): String? {
        // The guide and on-demand service have independent availability.
        for (check in listOf<suspend () -> Boolean>({ channels().isNotEmpty() }, { catalogs().isNotEmpty() })) {
            try { if (check()) return null }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* try the other service */ }
        }
        return "Plex has no listings available here right now"
    }
}

/** Signed-out regional listings. The official web player owns playback, advertising and regional checks. */
internal class PlexPublic(private val http: WatchHttp, private val base: String) {
    private val id = BuiltInPlugins.PLEX
    private val films = Listing(30 * 60_000L) { tiles(page("/on-demand")) }
    private val live = Listing(10 * 60_000L) { lineup(page("/live-tv")) }
    private val slug = Regex("[a-zA-Z0-9_-]{1,200}")
    private val year = Regex("""\((\d{4})\)$""")

    // Cache the small projection only. Do not hold multi-megabyte HTML or page state on a TV.
    private class Listing<T>(val ttl: Long, val load: suspend () -> T) {
        private val mutex = Mutex()
        private var cached: Pair<Long, T>? = null
        private var retryAt = 0L
        suspend fun get(): T = mutex.withLock {
            val now = System.currentTimeMillis()
            cached?.let { if (now - it.first < ttl) return@withLock it.second }
            if (now < retryAt) throw IOException("Plex listings temporarily unavailable")
            try {
                withContext(Dispatchers.Default) { load() }.also { cached = now to it }
            } catch (e: IOException) {
                retryAt = now + 60_000
                throw e
            }
        }
    }

    // Read text fragments as JSON. No scripts, actions, playback URLs or credentials from the page are used.
    private suspend fun page(path: String): String {
        val html = http.getText(base + path, ttlMs = 0, maxBytes = 12L shl 20, staleOk = false)
        val prefix = "self.__next_f.push([1,"
        return buildString {
            var cursor = 0
            while (true) {
                val at = html.indexOf(prefix, cursor)
                if (at < 0) break
                val start = at + prefix.length
                val end = html.indexOf("])</script>", start)
                if (end < 0) break
                cursor = end + 2
                if (html.getOrNull(start) != '"') continue
                val fragment = try { http.json.parseToJsonElement(html.substring(start, end)) as? JsonPrimitive }
                    catch (_: IllegalArgumentException) { null }
                if (fragment != null) append(fragment.content)
            }
        }
    }

    /** Read a single object from a row of the page, respecting quoted braces and escapes. */
    private fun String.objectAt(start: Int): String? {
        var depth = 0
        var quoted = false
        var escaped = false
        for (i in start until length) {
            val c = this[i]
            when {
                escaped -> escaped = false
                quoted && c == '\\' -> escaped = true
                c == '"' -> quoted = !quoted
                quoted -> continue
                c == '{' -> depth++
                c == '}' && --depth == 0 -> return substring(start, i + 1)
            }
        }
        return null
    }

    private fun tiles(data: String): List<TitleSummary> {
        val titles = linkedMapOf<WatchKey, TitleSummary>()
        var next = 0
        while (true) {
            val at = data.indexOf("{\"accessibilityLabel\":", next)
            if (at < 0) break
            val row = data.objectAt(at) ?: break
            next = at + row.length
            if (!row.contains("tv.plex.provider.vod-")) continue
            val tile = try { http.json.parseToJsonElement(row) } catch (_: IllegalArgumentException) { continue }
            if (tile.str("id")?.startsWith("tv.plex.provider.vod-") != true) continue
            val path = tile.child("link").str("url") ?: continue
            if (!slug.matches(path.substringAfterLast('/'))) continue
            val key = when (path.substringBeforeLast('/')) {
                "/movie" -> WatchKey.film(id, path)
                "/show" -> WatchKey.series(id, path)
                else -> continue
            }
            val name = tile.str("label")?.takeIf { it.isNotBlank() } ?: continue
            val type = if (key.kind == WatchKey.Kind.FILM) TitleType.FILM else TitleType.SERIES
            val release = year.find(tile.str("accessibilityLabel").orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            val poster = tile.child("image").str("url")?.takeIf { it.startsWith("https://") }
            titles[key] = TitleSummary(key, type, name, release, posterUrl = poster, origin = id, badge = "FREE · PLEX",
                providerRefs = listOf(ProviderRef(id, path, if (type == TitleType.FILM) "movie" else "show")))
        }
        if (titles.isEmpty()) throw IOException("No free Plex titles listed for this region")
        return titles.values.toList()
    }

    suspend fun catalogs() = films.get().map { it.type }.distinct().map {
        if (it == TitleType.FILM) CatalogDef(id, "web-films", "Free films on Plex", it, 30)
        else CatalogDef(id, "web-shows", "Free series on Plex", it, 30)
    }

    suspend fun batch(catalog: CatalogDef, position: HomePosition): HomePage {
        val matches = films.get().filter { it.type == catalog.type }
        return HomePage.offset(matches.drop(position.offset).take(catalog.pageSize), position, total = matches.size)
    }

    suspend fun search(query: String, type: TitleType?) = films.get().filter {
        (type == null || it.type == type) && it.name.contains(query.trim(), ignoreCase = true)
    }

    suspend fun title(key: WatchKey): Title? {
        val item = films.get().firstOrNull { it.key == key } ?: return null
        return Title(item, whereToWatch = listOf(WatchProvider("Plex", type = "ads", link = WEB + key.id)))
    }

    @Serializable private class Grid(val categories: List<Category> = emptyList())
    @Serializable private class Category(val title: String = "", val channels: List<Station> = emptyList())
    @Serializable private class Station(val id: String = "", val title: String = "", val slug: String = "",
        val thumb: String? = null, val airings: List<Airing> = emptyList())
    @Serializable private class Airing(val title: String = "", val data: Times? = null)
    @Serializable private class Times(val beginsAt: Long = 0, val endsAt: Long = 0)
    private class Lineup(val channels: List<Channel>, val guide: Map<String, List<EpgProgramme>>, val paths: Map<String, String>)

    private fun lineup(data: String): Lineup {
        val at = data.indexOf("{\"categories\":[{")
        val raw = if (at >= 0) data.objectAt(at) else null
        val grid = try { raw?.let { http.json.decodeFromString(Grid.serializer(), it) } }
            catch (_: IllegalArgumentException) { null }
        val channels = linkedMapOf<String, Channel>()
        val paths = mutableMapOf<String, String>()
        val guide = mutableMapOf<String, List<EpgProgramme>>()
        for (group in grid?.categories.orEmpty()) for (c in group.channels) {
            if (!slug.matches(c.slug) || !slug.matches(c.id) || c.title.isBlank()) continue
            val programs = c.airings.mapNotNull { a ->
                val t = a.data ?: return@mapNotNull null
                if (a.title.isBlank() || t.beginsAt <= 0 || t.endsAt !in t.beginsAt + 1..Long.MAX_VALUE / 1000) return@mapNotNull null
                EpgProgramme(c.id, t.beginsAt * 1000, t.endsAt * 1000, a.title)
            }
            if (programs.size > guide[c.id].orEmpty().size) guide[c.id] = programs
            val groups = (channels[c.id]?.categories.orEmpty() + group.title).filter(String::isNotBlank).distinct()
            channels[c.id] = Channel(WatchKey.channel(id, c.id), id, c.title, logoUrl = c.thumb?.takeIf { it.startsWith("https://") },
                categories = groups, epgId = c.id, hasGuide = guide[c.id].orEmpty().any { it.stopMs > System.currentTimeMillis() })
            paths[c.id] = "/live-tv/channel/" + c.slug
        }
        if (channels.isEmpty()) throw IOException("No live Plex channels listed for this region")
        return Lineup(channels.values.toList(), guide, paths)
    }

    suspend fun channels() = live.get().channels
    suspend fun guide(channels: List<Channel>, from: Long, to: Long): List<EpgProgramme> {
        val epg = live.get().guide
        return channels.filter { it.pluginId == id }.flatMap { epg[it.epgId].orEmpty() }.filter { it.startMs < to && it.stopMs > from }
    }

    suspend fun streams(target: PlayTarget): List<Stream> {
        val path = when (target) {
            is PlayTarget.Item -> return emptyList()
            is PlayTarget.Live -> {
                if (target.channel.pluginId != id) return emptyList()
                live.get().paths[target.channel.epgId]
            }
            is PlayTarget.Film -> match(target.key, target.providerRefs, target.name, target.year, TitleType.FILM)
            is PlayTarget.EpisodeOf -> match(target.key, target.providerRefs, target.seriesName, target.year, TitleType.SERIES)
        } ?: return emptyList()
        return listOfNotNull(PlexWeb.offer(WEB + path, target as? PlayTarget.EpisodeOf))
    }

    private suspend fun match(key: WatchKey, refs: List<ProviderRef>, name: String, year: Int?, type: TitleType): String? {
        val ref = refs.firstOrNull { it.pluginId == id }?.id ?: key.id.takeIf { key.namespace == id }
        return films.get().firstOrNull { it.type == type && if (ref != null) it.key.id == ref
            else year != null && it.year == year && NameMatch.same(it.name, name) }?.key?.id
    }

    companion object { private const val WEB = "https://watch.plex.tv" }
}
