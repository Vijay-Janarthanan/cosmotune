package com.cosmotune.watch.plugins.stremio

import com.cosmotune.watch.http.child
import com.cosmotune.watch.http.double
import com.cosmotune.watch.http.int
import com.cosmotune.watch.http.list
import com.cosmotune.watch.http.long
import com.cosmotune.watch.http.str
import com.cosmotune.watch.http.strings
import com.cosmotune.watch.http.yearOf
import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.EpgProgramme
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.ExternalIds
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.ProviderRef
import com.cosmotune.watch.model.Season
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamProtocol
import com.cosmotune.watch.model.StreamSource
import com.cosmotune.watch.model.Subtitle
import com.cosmotune.watch.model.SubtitleOrigin
import com.cosmotune.watch.model.Title
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProvider
import com.cosmotune.watch.plugin.CatalogDef
import com.cosmotune.watch.plugin.Capability
import com.cosmotune.watch.plugin.PluginKind
import com.cosmotune.watch.plugin.WatchPlugin
import com.cosmotune.watch.plugins.StreamGuess
import com.cosmotune.watch.plugins.SourceAddress
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import com.cosmotune.watch.FilterSupport
import com.cosmotune.watch.SearchFeed
import com.cosmotune.watch.SearchPage
import com.cosmotune.watch.firstResults
import com.cosmotune.watch.QueryAbility
import com.cosmotune.watch.WatchKind
import com.cosmotune.watch.WatchQuery
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException

/**
 * A Stremio-protocol add-on as a Watch plugin: the built-in Public Domain Movies, OpenSubtitles and WatchHub, Cinemeta, and
 * every add-on the user installs by its manifest URL. Torrent offers are resolved by the optional local playback bridge.
 */
class StremioPlugin(
    override val id: String,
    override val displayName: String,
    override val badge: String,
    val client: StremioClient,
    capabilities: Set<Capability>,
    override val kind: PluginKind = PluginKind.STREMIO_ADDON,
    /** WatchHub: streams are places a title streams elsewhere, never played. */
    private val whereToWatchOnly: Boolean = false,
    private val subtitleOrigin: SubtitleOrigin = SubtitleOrigin.ADDON,
    private val torrentsEnabled: () -> Boolean = { false },
    initialManifest: StremioManifest? = null,
    private val onManifest: (suspend (StremioManifest) -> Unit)? = null,
) : WatchPlugin {
    private val lock = Mutex()
    @Volatile private var cached: StremioManifest? = initialManifest
    private val configured = capabilities
    override val capabilities: Set<Capability>
        get() = if (onManifest == null) configured else cached?.capabilities.orEmpty()
    private val source = StreamSource(id, displayName, badge)
    // Key-only callers can still open a catalogue result. The durable reference travels with the card.
    private val nativeRefs = java.util.Collections.synchronizedMap(object : LinkedHashMap<WatchKey, ProviderRef>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WatchKey, ProviderRef>?) = size > 1024
    })
    // Signed URLs and headers do not belong in the title, library or sync payloads.
    private data class VideoKey(val ref: ProviderRef, val season: Int?, val episode: Int?)
    private data class InlineVideo(val fetched: Long, val streams: List<JsonElement>)
    private val inline = java.util.Collections.synchronizedMap(object : LinkedHashMap<VideoKey, InlineVideo>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<VideoKey, InlineVideo>?) = size > 256
    })
    private fun embedded(ref: ProviderRef, key: WatchKey): List<JsonElement> =
        inline[VideoKey(ref, key.season, key.episode)]?.takeIf { System.currentTimeMillis() - it.fetched in 0L until 600_000L }?.streams.orEmpty()

    suspend fun manifest(): StremioManifest = lock.withLock {
        cached ?: client.manifest().also { onManifest?.invoke(it); cached = it }
    }

    override suspend fun health(): String? = try {
        lock.withLock {
            val fresh = client.manifest(ttlMs = 0)
            onManifest?.invoke(fresh)
            cached = fresh
            nativeRefs.clear()
            inline.clear()
        }
        null
    } catch (e: CancellationException) { throw e }
    catch (e: Exception) { e.message ?: "Not responding" }

    override suspend fun catalogs(): List<CatalogDef> {
        if (Capability.CATALOG !in capabilities) return emptyList()
        // Every list that needs nothing but paging, of any kind but live TV (which is Live TV's): "movie", "series", and the kinds an
        // add-on names itself ("other", "anime"), whose titles are films or series it tells apart only on their pages.
        return manifest().catalogs.filter { c -> c.requiredExtras.all { it == "skip" } && c.type !in LIVE_TYPES }
            .map {
                val kind = when (it.type) { "movie" -> TitleType.FILM; "series" -> TitleType.SERIES; else -> null }
                CatalogDef(id, "${it.type}/${it.id}", it.name, kind, pageSize = 100, anyKind = kind == null,
                    options = it.options.filterKeys { key -> key != "skip" && key != "search" && key in it.extras })
            }
    }

    override suspend fun catalogPage(catalog: CatalogDef, skip: Int): List<TitleSummary> =
        catalogBatch(catalog, com.cosmotune.watch.HomePosition(skip)).items

    override suspend fun catalogBatch(catalog: CatalogDef, position: com.cosmotune.watch.HomePosition): com.cosmotune.watch.HomePage {
        val def = manifest().catalogs.firstOrNull { "${it.type}/${it.id}" == catalog.id }
            ?: return com.cosmotune.watch.HomePage(emptyList(), 0, null)
        if ("skip" !in def.extras && position.offset > 0) return com.cosmotune.watch.HomePage(emptyList(), 0, null)
        val extra = if (position.offset > 0 || "skip" in def.requiredExtras)
            catalog.extras + ("skip" to position.offset.toString()) else catalog.extras
        require(accepts(def, extra)) { "Unsupported catalogue options" }
        val raw = client.catalog(def.type, def.id, extra)
        val items = raw.mapNotNull { summaryOf(it, def.type, def.type !in KNOWN_TYPES) }
        val pageable = "skip" in def.extras && accepts(def, extra + ("skip" to (position.offset + raw.size).toString()))
        return com.cosmotune.watch.HomePage.offset(items, position, raw.size, pageable = pageable)
    }

    override suspend fun search(query: String, type: TitleType?): List<TitleSummary> {
        val kind = when (type) { TitleType.FILM -> WatchKind.FILMS; TitleType.SERIES -> WatchKind.SERIES; null -> WatchKind.ALL }
        return if (query.isBlank()) emptyList() else find(WatchQuery(query, kind), 0)
    }

    override suspend fun queryAbility(query: WatchQuery, currentYear: Int): QueryAbility =
        if (Capability.SEARCH !in capabilities && Capability.CATALOG !in capabilities) QueryAbility.SILENT
        else queryPlan(manifest(), query, currentYear).ability

    override suspend fun find(query: WatchQuery, currentYear: Int): List<TitleSummary> =
        searchFeeds(query, currentYear).firstResults()

    internal suspend fun searchFeeds(query: WatchQuery, year: Int): List<SearchFeed> {
        if (Capability.CATALOG !in capabilities && Capability.SEARCH !in capabilities) return emptyList()
        val plan = queryPlan(manifest(), query, year)
        return plan.asks.distinct().map { ask ->
            val c = ask.catalog
            val title = listOfNotNull(c.name, c.type, ask.extra["genre"]).joinToString(" · ")
            SearchFeed("${c.type.length}:${c.type}/${c.id.length}:${c.id}/${ask.extra["genre"].orEmpty()}", title) { offset ->
                val extra = if (offset > 0 || "skip" in c.requiredExtras) ask.extra + ("skip" to offset.toString()) else ask.extra
                require(accepts(c, extra)) { "Unsupported catalogue options" }
                val raw = client.catalog(c.type, c.id, extra)
                val next = (offset + raw.size).takeIf {
                    raw.isNotEmpty() && "skip" in c.extras && accepts(c, extra + ("skip" to it.toString()))
                }
                SearchPage(raw.mapNotNull { summaryOf(it, c.type, c.type !in KNOWN_TYPES) }, next)
            }
        }.distinctBy { it.id }
    }
    override suspend fun title(key: WatchKey): Title? = metaRef(key)?.let { title(key, it) }

    override suspend fun title(key: WatchKey, ref: ProviderRef): Title? {
        val (type, meta) = metadata(key, ref) ?: return null
        // The add-on's own titles may be of a kind it names itself ("other"); a page shows whether it is a series.
        val summary = summaryOf(meta, ref.type, anyKind = key.namespace == id || type !in KNOWN_TYPES) ?: return null
        val videos = meta.list("videos")
        val seasons = videos.mapNotNull { coordinates(it)?.first }.distinct().sortedWith(compareBy({ it == 0 }, { it }))
            .map { n -> Season(summary.key, n, if (n == 0) "Specials" else "Season $n", videos.count { coordinates(it)?.first == n }) }
        val links = meta.list("links")
        return Title(summary, seasons = seasons,
            cast = (meta.strings("cast").ifEmpty { links.filter { it.str("category") == "Cast" }.mapNotNull { it.str("name") } })
                .map { com.cosmotune.watch.model.Person(it) },
            crew = meta.strings("director").map { com.cosmotune.watch.model.Person(it, "Director") },
            trailers = meta.list("trailers").mapNotNull { t -> t.str("source")?.let { com.cosmotune.watch.model.Trailer("Trailer", it) } },
            firstYear = summary.year)
    }

    override suspend fun episodes(series: WatchKey, season: Int): List<Episode> =
        metaRef(series)?.let { episodes(series, season, it) }.orEmpty()

    override suspend fun episodes(series: WatchKey, season: Int, ref: ProviderRef): List<Episode> {
        val (type, meta) = metadata(series, ref) ?: return emptyList()
        return meta.list("videos").filter { coordinates(it)?.first == season }.mapNotNull { v ->
            val n = coordinates(v)?.second ?: return@mapNotNull null
            val key = WatchKey.episode(series.namespace, series.id, season, n)
            val video = ref.copy(type = type, videoId = v.str("id"))
            rememberVideo(key, video, v)
            Episode(key, series, season, n, v.str("title") ?: v.str("name") ?: "Episode $n",
                v.str("overview") ?: v.str("description"), v.str("thumbnail"), v.str("released")?.take(10),
                providerRefs = listOf(video))
        }.distinctBy { it.key }.sortedBy { it.number }
    }

    override fun supportsStreams(target: PlayTarget): Boolean {
        if (whereToWatchOnly) return false
        val ref = reference(target) ?: return false
        if (embedded(ref, target.key).isNotEmpty()) return true
        val m = cached ?: return Capability.STREAMS in capabilities || Capability.META in capabilities && owns(target)
        if (owns(target) && m.supports("meta", ref.type, ref.id)) return true
        return Capability.STREAMS in capabilities && m.supports("stream", ref.type, ref.videoId ?: ref.id)
    }

    override suspend fun streams(target: PlayTarget): List<Stream> {
        if (!supportsStreams(target)) return emptyList()
        val ref = streamRef(target) ?: return emptyList()
        val type = ref.type
        val streamId = ref.videoId ?: ref.id
        val embedded = embedded(ref, target.key)
        if (embedded.isNotEmpty()) mapStreams(type, embedded).takeIf { it.isNotEmpty() }?.let { return it }
        if (!manifest().supports("stream", type, streamId)) return emptyList()
        // An anime add-on that numbers episodes from the series' first (S1 E15, not S2 E3) is asked again that way when it has nothing.
        val absolute = (target as? PlayTarget.EpisodeOf)?.absoluteEpisode?.takeIf { type == "series" && streamId.startsWith("tt") && streamId.count { it == ':' } == 2 }
        val raw = client.streams(type, streamId).ifEmpty {
            if (absolute == null) emptyList() else runCatching { client.streams(type, "${streamId.substringBefore(':')}:1:$absolute") }.getOrDefault(emptyList())
        }
        return mapStreams(type, raw)
    }

    private fun mapStreams(type: String, raw: List<JsonElement>): List<Stream> {
        val mapped = raw.mapNotNull { streamOf(it, type in LIVE_TYPES) }
        if (!torrentsEnabled() && mapped.none { it.isPlayable } && type !in LIVE_TYPES &&
            raw.any { BundledTorrentPlayback.magnet(it.str("infoHash")) != null }) error(BundledTorrentPlayback.DISABLED)
        return mapped
    }

    override suspend fun whereToWatch(target: PlayTarget): List<WatchProvider> {
        if (!whereToWatchOnly) return emptyList()
        val ref = streamRef(target) ?: return emptyList()
        val type = ref.type
        val streamId = ref.videoId ?: ref.id
        if (!manifest().supports("stream", type, streamId)) return emptyList()
        return client.streams(type, streamId).mapNotNull { s ->
            val link = s.str("externalUrl") ?: return@mapNotNull null
            if (!link.startsWith("https://") && !link.startsWith("http://")) return@mapNotNull null
            WatchProvider(s.str("name")?.lineSequence()?.firstOrNull()?.trim() ?: "Elsewhere", type = "flatrate", link = link)
        }
    }

    override suspend fun subtitles(target: PlayTarget, stream: Stream?): List<Subtitle> {
        if (Capability.SUBTITLES !in capabilities) return emptyList()
        val ref = streamRef(target) ?: return emptyList()
        val type = ref.type
        val subId = ref.videoId ?: ref.id
        if (!manifest().supports("subtitles", type, subId)) return emptyList()
        val extra = buildMap {
            stream?.filename?.let { put("filename", it) }
            stream?.sizeBytes?.let { put("videoSize", it.toString()) }
        }
        return client.subtitles(type, subId, extra).mapNotNull { s ->
            val url = s.str("url")?.takeIf(StreamGuess::playableScheme) ?: return@mapNotNull null
            val lang = s.str("lang") ?: "und"
            Subtitle("$id:${s.str("id") ?: url.hashCode()}", url, lang, s.str("label") ?: languageName(lang),
                url.substringBefore('?').substringAfterLast('.', "").lowercase().takeIf { it in setOf("srt", "vtt", "ass", "ssa", "ttml") } ?: "srt",
                subtitleOrigin, provider = displayName)
        }
    }

    override suspend fun channels(): List<Channel> {
        if (Capability.LIVE !in capabilities) return emptyList()
        val manifest = manifest()
        return manifest.catalogs.filter { it.type in LIVE_TYPES && it.requiredExtras.isEmpty() }.flatMap { c ->
            runCatching { client.catalog(c.type, c.id) }.getOrDefault(emptyList()).mapNotNull { m ->
                val mid = m.str("id") ?: return@mapNotNull null
                Channel(WatchKey.channel(id, mid), id, m.str("name") ?: mid, logoUrl = m.str("logo") ?: m.str("poster"),
                    categories = m.strings("genres").ifEmpty { listOf(c.name) },
                    epgId = mid.takeIf { manifest.epgProvider })
            }
        }
    }

    override suspend fun guide(channels: List<Channel>, fromMs: Long, toMs: Long): List<EpgProgramme> {
        if (channels.isEmpty() || toMs <= fromMs) return emptyList()
        val manifest = manifest()
        if (!manifest.epgProvider) return emptyList()
        val ids = channels.map { it.key.id }.toSet()
        val programmes = ArrayList<EpgProgramme>()
        fun read(channelId: String, meta: JsonElement) {
            for (video in meta.list("videos")) {
                val start = video.str("startTime")?.let(::programmeTime) ?: continue
                val stop = video.str("endTime")?.let(::programmeTime) ?: continue
                val title = video.str("title")?.takeIf { it.isNotBlank() } ?: continue
                if (stop > start && stop > fromMs && start < toMs) {
                    programmes += EpgProgramme(channelId, start, stop, title,
                        description = video.str("overview"), categories = video.strings("genres"))
                }
            }
        }
        // A single channel's details can answer without reading the entire guide catalogue.
        if (channels.size == 1) {
            val channelId = ids.single()
            val type = LIVE_TYPES.firstOrNull { manifest.supports("meta", it, channelId) }
            if (type != null) guideAnswer { client.meta(type, channelId, ttlMs = 5 * 60_000L) }?.let { read(channelId, it) }
            if (programmes.isNotEmpty()) return programmes.distinctBy { it.startMs }
        }
        val fromDay = Instant.ofEpochMilli(fromMs).atOffset(ZoneOffset.UTC).toLocalDate()
        val lastDay = Instant.ofEpochMilli(toMs - 1L).atOffset(ZoneOffset.UTC).toLocalDate()
        val days = generateSequence(fromDay) { it.plusDays(1) }.take(3).takeWhile { it <= lastDay }.toList()
        val guideCatalogs = manifest.catalogs.filter { it.type in LIVE_TYPES && "date" in it.extras &&
            it.requiredExtras.all { extra -> extra == "date" || extra == "skip" } }.take(4)
        for (day in days) {
            val remaining = ids.toMutableSet()
            for (catalog in guideCatalogs) {
                var skip = 0
                for (pageIndex in 0 until 6) {
                    if (remaining.isEmpty() || (pageIndex > 0 && "skip" !in catalog.extras)) break
                    val page = guideAnswer { client.guidePage(catalog, day.toString(), skip) }.orEmpty()
                    if (page.isEmpty()) break
                    for (meta in page) {
                        val channelId = meta.str("id") ?: continue
                        if (channelId !in remaining) continue
                        val before = programmes.size
                        read(channelId, meta)
                        if (before != programmes.size) remaining.remove(channelId)
                    }
                    skip += page.size
                }
                if (remaining.isEmpty()) break
            }
        }
        return programmes.distinctBy { it.epgId to it.startMs }
    }

    private suspend fun <T> guideAnswer(fetch: suspend () -> T): T? = try { fetch() }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) { null }

    private fun programmeTime(value: String): Long? = runCatching { Instant.parse(value).toEpochMilli() }.getOrNull()

    // ── Mapping ──────────────────────────────────────────────────────────

    /**
     * The title [meta] describes. Its kind is the add-on's "movie" or "series"; with [anyKind] (a list or page of a kind the add-on
     * names itself, such as "other"), a title of another kind is a series when it lists episodes and a film otherwise. Live TV's
     * kinds are never titles.
     */
    fun summaryOf(meta: JsonElement, expectedType: String? = null, anyKind: Boolean = false): TitleSummary? {
        val metaId = meta.str("id") ?: meta.str("imdb_id") ?: return null
        val stated = meta.str("type") ?: expectedType
        val type = if (meta.list("videos").any { coordinates(it) != null }) TitleType.SERIES
            else when {
                stated == "movie" -> TitleType.FILM
                stated == "series" -> TitleType.SERIES
                anyKind && stated !in LIVE_TYPES -> TitleType.FILM
                else -> return null
            }
        val imdb = metaId.takeIf { IMDB.matches(it) } ?: meta.str("imdb_id")?.takeIf(IMDB::matches)
        val namespace = if (IMDB.matches(metaId)) "imdb" else id
        val key = if (type == TitleType.FILM) WatchKey.film(namespace, metaId) else WatchKey.series(namespace, metaId)
        val name = meta.str("name") ?: return null
        val nativeType = expectedType ?: stated ?: if (type == TitleType.SERIES) "series" else "movie"
        val video = if (type == TitleType.FILM) filmVideo(meta) else null
        val ref = ProviderRef(id, metaId, nativeType, video?.str("id") ?: meta.child("behaviorHints").str("defaultVideoId").takeIf { type == TitleType.FILM })
        rememberVideo(key, ref, video ?: meta)
        return TitleSummary(key, type, name, yearOf(meta.str("releaseInfo") ?: meta.str("year") ?: meta.str("released")),
            posterUrl = meta.str("poster"), backdropUrl = meta.str("background"), logoUrl = meta.str("logo"),
            rating = meta.double("imdbRating"), overview = meta.str("description"),
            genres = meta.strings("genres").ifEmpty { meta.strings("genre") },
            runtimeMin = meta.str("runtime")?.let { Regex("(\\d+)").find(it)?.value?.toIntOrNull() },
            ids = ExternalIds(imdb = imdb, tmdb = meta.int("moviedb_id")), origin = id, providerRefs = listOf(ref))
    }

    fun streamOf(s: JsonElement, live: Boolean = false): Stream? {
        val name = s.str("name")
        val description = s.str("description") ?: s.str("title")
        val hints = s.child("behaviorHints")
        val headers = hints.child("proxyHeaders").child("request")?.let { h -> (h as? kotlinx.serialization.json.JsonObject)?.mapNotNull { (k, v) -> v.let { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }?.let { k to it } }?.toMap() }.orEmpty()
        val label = name?.lineSequence()?.joinToString(" ")?.trim()?.ifBlank { null } ?: displayName
        val url = s.str("url")
        val normalized = url?.let { SourceAddress.parse(it, headers) }
        val ytId = s.str("ytId")
        val external = s.str("externalUrl")
        val magnet = if (!live && torrentsEnabled()) BundledTorrentPlayback.magnet(s.str("infoHash")) else null
        val index = s.int("fileIdx")?.takeIf { it in 0 until Int.MAX_VALUE }
        val (address, protocol) = when {
            normalized != null -> normalized.url to StreamGuess.protocol(normalized.url)
            ytId != null && ytId.matches(Regex("[A-Za-z0-9_-]{11}")) -> "https://www.youtube.com/watch?v=$ytId" to StreamProtocol.YOUTUBE
            magnet != null -> magnet to StreamProtocol.PROGRESSIVE
            external != null && StreamGuess.playableScheme(external) -> external to StreamProtocol.EXTERNAL
            else -> return null
        }
        val text = listOfNotNull(name, description, hints.str("filename"))
        val torrent = address == magnet
        return Stream(source, if (torrent) "$label · P2P" else label, description, address, protocol,
            StreamGuess.container(if (torrent) hints.str("filename").orEmpty() else address),
            if (torrent) emptyMap() else normalized?.headers.orEmpty(),
            height = StreamGuess.height(*text.toTypedArray()), hdr = StreamGuess.hdr(*text.toTypedArray()),
            videoCodec = StreamGuess.codec(*text.toTypedArray()),
            sizeBytes = hints.long("videoSize")?.takeIf { it > 0 } ?: StreamGuess.size(description) ?: StreamGuess.size(name),
            filename = hints.str("filename"),
            durationMs = (s.long("durationMs") ?: hints.long("durationMs"))?.takeIf { it > 0 && !live },
            bingeGroup = hints.str("bingeGroup"), isLive = live,
            subtitles = s.list("subtitles").mapNotNull { sub ->
                val su = sub.str("url")?.takeIf(StreamGuess::playableScheme) ?: return@mapNotNull null
                Subtitle("$id:${sub.str("id") ?: su.hashCode()}", su, sub.str("lang") ?: "und", sub.str("lang")?.let(::languageName) ?: "Subtitles", origin = SubtitleOrigin.STREAM)
            }, torrentFileIndex = index.takeIf { torrent },
            torrentTrackers = if (torrent) s.strings("sources").asSequence()
                .filter { it.startsWith("tracker:udp://") && it.length <= 256 }
                .map { it.removePrefix("tracker:") }.distinct().take(8).toList() else emptyList())
    }

    private fun filmVideo(meta: JsonElement): JsonElement? {
        val videos = meta.list("videos")
        val defaultId = meta.child("behaviorHints").str("defaultVideoId") ?: meta.str("defaultVideoId")
        return if (defaultId != null) videos.firstOrNull { it.str("id") == defaultId }
        else videos.firstOrNull { it.str("id") == meta.str("id") } ?: videos.firstOrNull()
    }

    private fun rememberVideo(key: WatchKey, ref: ProviderRef, video: JsonElement) {
        nativeRefs[key] = ref
        if (key.kind == WatchKey.Kind.SERIES) return
        val streams = video.list("streams").ifEmpty { listOfNotNull(video.child("stream")) }
        if (streams.isNotEmpty()) inline[VideoKey(ref, key.season, key.episode)] = InlineVideo(System.currentTimeMillis(), streams.take(100))
    }

    private fun metaRef(key: WatchKey): ProviderRef? {
        nativeRefs[key]?.let { return it }
        val type = when (key.kind) { WatchKey.Kind.FILM -> "movie"; WatchKey.Kind.SERIES -> "series"; else -> return null }
        return when (key.namespace) { "imdb", id -> ProviderRef(id, key.id, type); else -> null }
    }

    private suspend fun metadata(key: WatchKey, ref: ProviderRef): Pair<String, JsonElement>? {
        if (ref.pluginId != id) return null
        val m = manifest()
        // Some mixed lists declare a custom type but publish only movie/series detail routes.
        val fallback = if (key.kind == WatchKey.Kind.FILM) "movie" else "series"
        val types = listOf(ref.type, fallback).distinct().filter { m.supports("meta", it, ref.id) }
        for (type in types) {
            try {
                client.meta(type, ref.id)?.let { return type to it }
            } catch (e: com.cosmotune.watch.http.WatchHttpException) {
                if (e.code != 404) throw e
            }
        }
        return null
    }

    private fun native(target: PlayTarget): ProviderRef? {
        val refs = when (target) {
            is PlayTarget.Film -> target.providerRefs
            is PlayTarget.EpisodeOf -> target.providerRefs
            else -> return null
        }
        return refs.firstOrNull { it.pluginId == id && it.videoId != null }
            ?: refs.firstOrNull { it.pluginId == id } ?: nativeRefs[target.key]
            ?: target.key.seriesKey?.let { nativeRefs[it] }
    }

    private fun owns(target: PlayTarget) = target.key.namespace == id || native(target) != null

    private fun reference(target: PlayTarget): ProviderRef? {
        native(target)?.let { return it }
        return when (target) {
            is PlayTarget.Film -> metaRef(target.key) ?: target.ids.imdb?.let { ProviderRef(id, it, "movie") }
            is PlayTarget.EpisodeOf -> target.key.seriesKey?.let(::metaRef) ?: target.seriesIds.imdb?.let { ProviderRef(id, it, "series") }
            is PlayTarget.Live -> if (target.channel.pluginId == id) ProviderRef(id, target.key.id, "tv") else null
            is PlayTarget.Item -> if (target.pluginId == id) ProviderRef(id, target.itemId, "movie") else null
        }
    }

    private suspend fun streamRef(target: PlayTarget): ProviderRef? {
        val ref = reference(target) ?: return null
        if (embedded(ref, target.key).isNotEmpty()) return ref
        if (owns(target) && (target is PlayTarget.Film || target is PlayTarget.EpisodeOf)) {
            val key = target.key.seriesKey ?: target.key
            val (type, meta) = metadata(key, ref) ?: return ref.takeIf { target is PlayTarget.Film || it.videoId != null }
                ?: standardEpisode(ref, target)
            val video = when {
                ref.videoId != null -> meta.list("videos").firstOrNull { it.str("id") == ref.videoId }
                target is PlayTarget.EpisodeOf -> meta.list("videos").firstOrNull { coordinates(it) == (target.season to target.episode) }
                else -> filmVideo(meta)
            }
            val resolved = ref.copy(type = type, videoId = ref.videoId ?: video?.str("id")
                ?: meta.child("behaviorHints").str("defaultVideoId").takeIf { target is PlayTarget.Film })
            if (target is PlayTarget.EpisodeOf && resolved.videoId == null && video == null) return standardEpisode(ref, target)
            rememberVideo(target.key, resolved, video ?: meta)
            if (target is PlayTarget.EpisodeOf && resolved.videoId == null && embedded(resolved, target.key).isEmpty())
                return standardEpisode(resolved, target)
            return resolved
        }
        return if (target is PlayTarget.EpisodeOf) standardEpisode(ref, target) else ref
    }

    private fun standardEpisode(ref: ProviderRef, target: PlayTarget): ProviderRef? =
        if (target is PlayTarget.EpisodeOf && IMDB.matches(ref.id)) ref.copy(videoId = "${ref.id}:${target.season}:${target.episode}") else null

    /** One catalogue request of a search: the catalogue and the extras sent with it (`search`, `genre`). */
    data class StremioAsk(val catalog: StremioCatalog, val extra: Map<String, String>)
    data class StremioQueryPlan(val asks: List<StremioAsk>, val ability: QueryAbility)

    companion object {
        private fun accepts(c: StremioCatalog, extras: Map<String, String>): Boolean =
            c.requiredExtras.all { !extras[it].isNullOrBlank() } && extras.all { (name, value) ->
                name in c.extras && c.options[name].orEmpty().let { it.isEmpty() || value in it }
            }

        /**
         * How an add-on's manifest answers Watch search's [query]: the catalogues of its kind that take `search` (or, with a blank box,
         * that need nothing but `skip` or `genre`), with the genre sent in the add-on's own spelling where a catalogue declares a
         * `genre` extra offering it. Anime comes from catalogues of type `anime` or a genre option "Anime". With a blank box and a
         * year chip alone, Cinemeta-style "year" catalogues (a required genre extra whose options are years) are asked year by
         * year. Language is never sent: metas do not say a title's original language.
         */
        fun queryPlan(m: StremioManifest, query: WatchQuery, currentYear: Int): StremioQueryPlan {
            if (query.kind == WatchKind.LIVE) return StremioQueryPlan(emptyList(), QueryAbility.SILENT)
            val text = query.trimmed
            val ofKind = m.catalogs.filter { c ->
                c.type !in LIVE_TYPES && when (query.kind) { WatchKind.FILMS -> c.type == "movie"; WatchKind.SERIES -> c.type == "series"; else -> true }
            }
            val reachable = ofKind.filter { c ->
                (text.isEmpty() || "search" in c.extras) && c.requiredExtras.all {
                    it == "skip" || it == "genre" || (it == "search" && text.isNotEmpty()) ||
                        (it == "language" && query.language != null)
                }
            }
            if (reachable.isEmpty()) return StremioQueryPlan(emptyList(), QueryAbility.SILENT)
            fun animeOption(c: StremioCatalog) = c.options["genre"].orEmpty().firstOrNull { it.equals("anime", true) }
            fun extras(c: StremioCatalog): Map<String, String>? {
                val out = LinkedHashMap<String, String>()
                val options = c.options["genre"].orEmpty()
                query.genre?.let { g ->
                    if ("genre" !in c.extras) return null
                    out["genre"] = if (options.isEmpty()) g.label else g.optionIn(options) ?: return null
                }
                if (query.kind == WatchKind.ANIME && c.type != "anime") {
                    if (query.genre != null) return null
                    out["genre"] = animeOption(c) ?: return null
                }
                if (text.isNotEmpty()) out["search"] = text
                if ("skip" in c.requiredExtras) out["skip"] = "0"
                query.language?.let { lang ->
                    if ("language" !in c.extras) return null
                    val choices = c.options["language"].orEmpty()
                    out["language"] = if (choices.isEmpty()) lang.code else choices.firstOrNull(lang::matches) ?: return null
                }
                return out.takeIf { accepts(c, it) }
            }
            val animeOk = query.kind != WatchKind.ANIME || reachable.any { it.type == "anime" || animeOption(it) != null }
            var asks = reachable.mapNotNull { c -> extras(c)?.let { StremioAsk(c, it) } }
            var year = FilterSupport.CHECKED
            val years = query.years
            if (text.isEmpty() && years != null && query.genre == null && query.language == null && query.kind != WatchKind.ANIME) {
                val range = years.range(currentYear)
                val byYear = reachable.filter(::isYearCatalog).flatMap { c ->
                    c.options["genre"].orEmpty().filter { it.toInt() in range }.sortedDescending().take(10).mapNotNull {
                        val args = if ("skip" in c.requiredExtras) mapOf("genre" to it, "skip" to "0") else mapOf("genre" to it)
                        if (accepts(c, args)) StremioAsk(c, args) else null
                    }
                }
                if (byYear.isNotEmpty()) { asks = byYear; year = FilterSupport.SENT }
            }
            // Browsing asks one list of each kind (its most popular), not every catalogue the add-on has.
            if (text.isEmpty() && year != FilterSupport.SENT) asks = asks.distinctBy { it.catalog.type }.take(3)
            val ability = QueryAbility(
                answers = true,
                anime = if (animeOk) FilterSupport.SENT else FilterSupport.NONE,
                genre = if (query.genre == null || asks.isNotEmpty()) FilterSupport.SENT else FilterSupport.NONE,
                year = year,
                language = if (query.language != null && asks.isNotEmpty()) FilterSupport.SENT else FilterSupport.NONE,
            )
            return StremioQueryPlan(if (animeOk) asks else emptyList(), ability)
        }

        /** Cinemeta's "year" lists: a required genre extra whose every option is a year. */
        internal fun isYearCatalog(c: StremioCatalog): Boolean =
            "genre" in c.requiredExtras && c.options["genre"].orEmpty().let { o -> o.isNotEmpty() && o.all { it.length == 4 && it.all(Char::isDigit) } }

        private val LIVE_TYPES = setOf("tv", "channel")
        private val IMDB = Regex("tt[0-9]+")
        private val KNOWN_TYPES = setOf("movie", "series")

        internal fun coordinates(video: JsonElement): Pair<Int, Int>? {
            val parts = video.str("id")?.split(':').orEmpty()
            val season = video.int("season") ?: parts.getOrNull(parts.size - 2)?.toIntOrNull() ?: return null
            val episode = video.int("episode") ?: video.int("number") ?: parts.lastOrNull()?.toIntOrNull() ?: return null
            return (season to episode).takeIf { season in 0..10_000 && episode in 1..100_000 }
        }
        private val names = mapOf("eng" to "English", "en" to "English", "hin" to "Hindi", "tam" to "Tamil", "tel" to "Telugu", "mal" to "Malayalam",
            "spa" to "Spanish", "fre" to "French", "fra" to "French", "ger" to "German", "deu" to "German", "ita" to "Italian", "por" to "Portuguese",
            "pob" to "Portuguese (Brazil)", "ara" to "Arabic", "jpn" to "Japanese", "kor" to "Korean", "chi" to "Chinese", "zho" to "Chinese",
            "rus" to "Russian", "tur" to "Turkish", "dut" to "Dutch", "nld" to "Dutch", "pol" to "Polish", "swe" to "Swedish", "ben" to "Bengali")
        fun languageName(code: String) = names[code.lowercase()] ?: code
    }
}
