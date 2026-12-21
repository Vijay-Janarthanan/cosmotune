package com.cosmotune.watch.plugins.servers

import com.cosmotune.watch.http.WatchHttp
import com.cosmotune.watch.http.child
import com.cosmotune.watch.http.double
import com.cosmotune.watch.http.int
import com.cosmotune.watch.http.list
import com.cosmotune.watch.http.long
import com.cosmotune.watch.http.str
import com.cosmotune.watch.http.urlEncode
import com.cosmotune.watch.meta.NameMatch
import com.cosmotune.watch.conflicts
import com.cosmotune.watch.model.AudioTrack
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.ExternalIds
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.ProviderRef
import com.cosmotune.watch.model.Season
import com.cosmotune.watch.model.Title
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamSource
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugin.CatalogDef
import com.cosmotune.watch.plugin.Capability
import com.cosmotune.watch.plugin.PluginKind
import com.cosmotune.watch.plugin.WatchPlugin
import com.cosmotune.watch.plugins.StreamGuess
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement

/**
 * A Plex library: the user's own Plex Media Server (a token from plex.tv sign-in), or Plex's free films and series
 * (`vod.provider.plex.tv`, when an anonymous session is available). Items match TMDB titles through their `Guid`
 * entries (`tmdb://603`, `imdb://tt0133093`). The token travels in the `X-Plex-Token` header.
 */
class PlexPlugin(
    override val id: String,
    override val displayName: String,
    override val badge: String,
    override val kind: PluginKind,
    private val http: WatchHttp,
    private val base: String,
    /** The token, or a function that fetches the anonymous one on first use. */
    private val token: suspend () -> String,
    private val clientId: String,
    private val free: Boolean = kind == PluginKind.PLEX_FREE,
) : WatchPlugin {
    override val capabilities = setOf(Capability.CATALOG, Capability.SEARCH, Capability.META, Capability.STREAMS)
    private val source = StreamSource(id, displayName, badge)
    private val lock = Mutex()
    private var cachedToken: String? = null
    @Volatile private var unavailableUntil = 0L

    internal fun retryGuest() { unavailableUntil = 0L }

    suspend fun token(): String = lock.withLock {
        cachedToken?.let { return@withLock it }
        // A missing guest endpoint is shared by all cards. A visible grid must not
        // generate another sign-in request for every free film that scrolls past.
        check(!free || System.currentTimeMillis() >= unavailableUntil) { "Plex free is temporarily unavailable" }
        try {
            token.invoke().also { cachedToken = it }
        } catch (e: com.cosmotune.watch.http.WatchHttpException) {
            if (free && e.code in setOf(404, 410, 429)) unavailableUntil = System.currentTimeMillis() + 300_000
            throw e
        }
    }

    private suspend fun headers(): Map<String, String> {
        val t = token()
        return mapOf("X-Plex-Token" to t, "X-Plex-Client-Identifier" to clientId, "X-Plex-Product" to "Cosmotune", "Accept" to "application/json")
    }

    private suspend fun get(path: String, ttl: Long = 30 * 60_000L) = http.getJson("$base$path", headers(), ttl).child("MediaContainer")

    override suspend fun health(): String? = runCatching { get(if (free) "/hubs" else "/identity", 0); null }.getOrElse { it.message ?: "Plex is unreachable" }

    override suspend fun catalogs(): List<CatalogDef> = if (free) {
        // A new catalogue discovery (including Retry) is allowed through the card cooldown.
        unavailableUntil = 0L
        get("/hubs", WatchHttp.HOUR).list("Hub").filter { it.str("type") in setOf("movie", "show") && it.str("key") != null }.take(8).map {
            CatalogDef(id, it.str("key")!!, it.str("title") ?: "Free on Plex", if (it.str("type") == "movie") TitleType.FILM else TitleType.SERIES, pageSize = 30)
        }
    } else {
        get("/library/sections", WatchHttp.HOUR).list("Directory").filter { it.str("type") in setOf("movie", "show") }.map {
            CatalogDef(id, "/library/sections/${it.str("key")}/recentlyAdded", "${it.str("title")} on $displayName", if (it.str("type") == "movie") TitleType.FILM else TitleType.SERIES, pageSize = 30)
        }
    }

    override suspend fun catalogPage(catalog: CatalogDef, skip: Int): List<TitleSummary> =
        catalogBatch(catalog, com.cosmotune.watch.HomePosition(skip)).items

    override suspend fun catalogBatch(catalog: CatalogDef, position: com.cosmotune.watch.HomePosition): com.cosmotune.watch.HomePage {
        val sep = if ('?' in catalog.id) '&' else '?'
        val response = get("${catalog.id}${sep}X-Plex-Container-Start=${position.offset}&X-Plex-Container-Size=${catalog.pageSize}&includeGuids=1", WatchHttp.HOUR)
        val raw = response.list("Metadata")
        return com.cosmotune.watch.HomePage.offset(raw.mapNotNull(::summaryOf), position, raw.size, response.int("totalSize"))
    }

    override suspend fun search(query: String, type: TitleType?): List<TitleSummary> {
        val c = if (free) get("/library/search?query=${query.urlEncode()}&searchTypes=movies,tv&limit=30&includeGuids=1", 10 * 60_000L)
            else get("/hubs/search?query=${query.urlEncode()}&limit=20&includeGuids=1", 10 * 60_000L)
        val items = c.list("Metadata") + c.list("SearchResults").flatMap { it.list("SearchResult").mapNotNull { r -> r.child("Metadata") } } +
            c.list("Hub").flatMap { it.list("Metadata") }
        return com.cosmotune.watch.mergeWatchTitles(items.mapNotNull(::summaryOf).filter { type == null || it.type == type })
    }

    fun summaryOf(m: JsonElement): TitleSummary? {
        val type = when (m.str("type")) { "movie" -> TitleType.FILM; "show" -> TitleType.SERIES; else -> return null }
        val rk = m.str("ratingKey") ?: return null
        val ids = ids(m)
        val key = when {
            ids.tmdb != null -> if (type == TitleType.FILM) WatchKey.tmdbFilm(ids.tmdb) else WatchKey.tmdbSeries(ids.tmdb)
            ids.imdb != null -> if (type == TitleType.FILM) WatchKey.film("imdb", ids.imdb) else WatchKey.series("imdb", ids.imdb)
            else -> if (type == TitleType.FILM) WatchKey.film(id, rk) else WatchKey.series(id, rk)
        }
        return TitleSummary(key, type, m.str("title") ?: return null, m.int("year"), posterUrl = image(m.str("thumb")), backdropUrl = image(m.str("art")),
            rating = m.double("audienceRating") ?: m.double("rating"), overview = m.str("summary"), genres = m.list("Genre").mapNotNull { it.str("tag") },
            runtimeMin = m.long("duration")?.let { (it / 60_000).toInt() }, ids = ids, origin = id, badge = if (free) "FREE · PLEX" else null,
            providerRefs = listOf(ProviderRef(id, rk, if (type == TitleType.SERIES) "show" else "movie")))
    }

    private suspend fun children(key: String): List<JsonElement> =
        get("/library/metadata/${key.urlEncode()}/children?includeGuids=1", 10 * 60_000L).list("Metadata")

    override suspend fun title(key: WatchKey): Title? {
        if (key.namespace != id) return null
        val item = get("/library/metadata/${key.id.urlEncode()}?includeGuids=1").list("Metadata").firstOrNull() ?: return null
        val summary = summaryOf(item) ?: return null
        val seasons = if (summary.type == TitleType.SERIES) children(key.id).mapNotNull { row ->
            val n = row.int("index") ?: return@mapNotNull null
            Season(summary.key, n, row.str("title") ?: if (n == 0) "Specials" else "Season $n", row.int("leafCount") ?: 0,
                row.str("summary"), image(row.str("thumb")), row.str("originallyAvailableAt")?.take(10))
        }.distinctBy { it.number }.sortedWith(compareBy({ it.number == 0 }, { it.number })) else emptyList()
        return Title(summary, originalName = item.str("originalTitle"), certification = item.str("contentRating"),
            firstYear = summary.year, seasons = seasons)
    }

    override suspend fun episodes(series: WatchKey, season: Int): List<Episode> {
        if (series.namespace != id) return emptyList()
        val seasonId = children(series.id).firstOrNull { it.int("index") == season }?.str("ratingKey")
        val rows = seasonId?.let { children(it) }
            ?: get("/library/metadata/${series.id.urlEncode()}/allLeaves", 10 * 60_000L).list("Metadata")
        return rows.mapNotNull { row ->
            if ((row.int("parentIndex") ?: season.takeIf { seasonId != null }) != season) return@mapNotNull null
            val n = row.int("index") ?: return@mapNotNull null
            val video = row.str("ratingKey") ?: return@mapNotNull null
            Episode(WatchKey.episode(id, series.id, season, n), series, season, n, row.str("title") ?: "Episode $n",
                row.str("summary"), image(row.str("thumb")), row.str("originallyAvailableAt")?.take(10),
                row.long("duration")?.let { (it / 60_000).toInt() }, ids(row), rating = row.double("audienceRating") ?: row.double("rating"),
                providerRefs = listOf(ProviderRef(id, series.id, "show", video)))
        }.distinctBy { it.key }.sortedBy { it.number }
    }

    private fun image(path: String?): String? = when {
        path == null -> null
        path.startsWith("http") -> path
        else -> "$base$path"
    }

    private fun ids(m: JsonElement): ExternalIds {
        val guids = m.list("Guid").mapNotNull { it.str("id") } + listOfNotNull(m.str("guid"))
        return ExternalIds(tmdb = guids.firstOrNull { it.startsWith("tmdb://") }?.removePrefix("tmdb://")?.toIntOrNull(),
            imdb = guids.firstOrNull { it.startsWith("imdb://") }?.removePrefix("imdb://"),
            tvdb = guids.firstOrNull { it.startsWith("tvdb://") }?.removePrefix("tvdb://")?.toIntOrNull())
    }

    private suspend fun find(type: TitleType, name: String, year: Int?, wanted: ExternalIds, key: WatchKey?): JsonElement? {
        if (key != null && key.namespace == id) return get("/library/metadata/${key.id.urlEncode()}?includeGuids=1").list("Metadata").firstOrNull()
        val c = if (free) get("/library/search?query=${name.urlEncode()}&searchTypes=${if (type == TitleType.FILM) "movies" else "tv"}&limit=20&includeGuids=1", WatchHttp.HOUR)
            else get("/search?query=${name.urlEncode()}&type=${if (type == TitleType.FILM) 1 else 2}&includeGuids=1", WatchHttp.HOUR)
        val items = c.list("Metadata") + c.list("SearchResults").flatMap { it.list("SearchResult").mapNotNull { r -> r.child("Metadata") } }
        val compatible = items.filter { it.str("type") == (if (type == TitleType.FILM) "movie" else "show") && !wanted.conflicts(ids(it)) }
        compatible.firstOrNull { val i = ids(it); (wanted.tmdb != null && i.tmdb == wanted.tmdb) || (wanted.imdb != null && i.imdb == wanted.imdb) }?.let { return it }
        return compatible.firstOrNull { year != null && it.int("year") == year && NameMatch.same(it.str("title").orEmpty(), name) }
    }

    override suspend fun streams(target: PlayTarget): List<Stream> = when (target) {
        is PlayTarget.Film -> find(TitleType.FILM, target.name, target.year, target.ids, target.key)?.let { detailStreams(it) }.orEmpty()
        is PlayTarget.EpisodeOf -> {
            val ref = target.providerRefs.firstOrNull { it.pluginId == id }
            val rk = ref?.id ?: target.key.id.takeIf { target.key.namespace == id }
                ?: find(TitleType.SERIES, target.seriesName, target.year, target.seriesIds, target.key.seriesKey)?.str("ratingKey")
            val item = when {
                ref?.videoId != null -> get("/library/metadata/${ref.videoId.urlEncode()}", 10 * 60_000L).list("Metadata").firstOrNull()
                rk == null -> null
                else -> get("/library/metadata/${rk.urlEncode()}/allLeaves", 10 * 60_000L).list("Metadata")
                    .firstOrNull { it.int("parentIndex") == target.season && it.int("index") == target.episode }
            }
            item?.let { detailStreams(it) }.orEmpty()
        }
        else -> emptyList()
    }

    private suspend fun detailStreams(item: JsonElement): List<Stream> {
        val full = if (item.list("Media").isEmpty()) item.str("ratingKey")?.let { get("/library/metadata/$it", 10 * 60_000L).list("Metadata").firstOrNull() } ?: item else item
        val h = headers().filterKeys { it != "Accept" }
        return full.list("Media").flatMap { media ->
            media.list("Part").mapNotNull { part ->
                val partKey = part.str("key") ?: return@mapNotNull null
                val url = if (partKey.startsWith("http")) partKey else "$base$partKey"
                val streams = part.list("Stream")
                val audio = streams.filter { it.int("streamType") == 2 }.map { a ->
                    AudioTrack(a.str("id") ?: "", a.str("languageCode"), a.str("displayTitle") ?: a.str("language") ?: "Audio", a.str("codec"), a.int("channels"))
                }
                val height = media.int("height") ?: media.str("videoResolution")?.let { StreamGuess.height("${it}p") }
                Stream(source, if (free) "Free with ads" else "Direct play${media.str("videoCodec")?.let { " · ${it.uppercase()}" } ?: ""}",
                    listOfNotNull(height?.let { if (it >= 2000) "4K" else "${it}p" }, media.str("container")?.uppercase(), part.long("size")?.let { "%.1f GB".format(it / 1e9) }).joinToString(" · "),
                    url, StreamGuess.protocol(url, part.str("container")?.let { if (it == "mpd") "application/dash+xml" else null }), StreamGuess.container(url, media.str("container")),
                    h, height, videoCodec = media.str("videoCodec"), audioLanguages = audio.mapNotNull { it.language }, audioTracks = audio,
                    sizeBytes = part.long("size"), filename = part.str("file")?.substringAfterLast('/'), durationMs = part.long("duration") ?: media.long("duration"),
                    hasAds = free, serverItemId = if (free) null else full.str("ratingKey"))
            }
        }
    }

    /** A Plex server's intro and credits markers and the item's chapters (`includeMarkers`, `includeChapters`). */
    override suspend fun playbackExtras(stream: Stream, durationMs: Long): com.cosmotune.watch.model.PlaybackExtras {
        val rk = stream.serverItemId?.takeIf { !free } ?: return com.cosmotune.watch.model.PlaybackExtras()
        val item = runCatching { get("/library/metadata/$rk?includeMarkers=1&includeChapters=1", 10 * 60_000L).list("Metadata").firstOrNull() }.getOrNull()
            ?: return com.cosmotune.watch.model.PlaybackExtras()
        return extrasOf(item, durationMs)
    }

    companion object {
        /** Plex metadata's `Marker` (intro, credits) and `Chapter` lists. */
        fun extrasOf(item: JsonElement, durationMs: Long): com.cosmotune.watch.model.PlaybackExtras {
            val skips = item.list("Marker").mapNotNull { m ->
                val label = when (m.str("type")) { "intro" -> "Skip intro"; "credits" -> "Skip credits"; else -> null } ?: return@mapNotNull null
                val start = m.long("startTimeOffset") ?: return@mapNotNull null
                val end = (m.long("endTimeOffset") ?: durationMs).let { if (durationMs > 0) it.coerceAtMost(durationMs) else it }
                if (start < 0 || end <= start) null else com.cosmotune.watch.model.WatchSkip(start, end, label)
            }.sortedBy { it.startMs }
            val chapters = item.list("Chapter").mapNotNull { c ->
                c.long("startTimeOffset")?.let { com.cosmotune.watch.model.WatchChapter(it, c.str("tag") ?: "Chapter ${c.int("index") ?: ""}".trim()) }
            }.distinctBy { it.startMs }.sortedBy { it.startMs }
            return com.cosmotune.watch.model.PlaybackExtras(skips, chapters)
        }

        /** Plex's free catalogue for clients with no account: an anonymous token from plex.tv. */
        suspend fun anonymousToken(http: WatchHttp, clientId: String, plexTv: String = "https://plex.tv"): String =
            http.postJson("$plexTv/api/v2/users/anonymous", "", mapOf("X-Plex-Client-Identifier" to clientId, "X-Plex-Product" to "Cosmotune"))
                .str("authToken") ?: error("Plex gave no token")
    }
}

