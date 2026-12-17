package com.cosmotune.watch.plugins.servers

import com.cosmotune.watch.http.WatchHttp
import com.cosmotune.watch.http.bool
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
import com.cosmotune.watch.model.StreamProtocol
import com.cosmotune.watch.model.StreamSource
import com.cosmotune.watch.model.Subtitle
import com.cosmotune.watch.model.SubtitleOrigin
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugin.CatalogDef
import com.cosmotune.watch.plugin.Capability
import com.cosmotune.watch.plugin.PluginKind
import com.cosmotune.watch.plugin.WatchPlugin
import com.cosmotune.watch.plugins.StreamGuess
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What a server sign-in leaves behind; sealed in the store. The password itself is never kept. */
@Serializable data class ServerSession(val token: String, val userId: String, val serverName: String? = null, val serverId: String? = null)

/**
 * A Jellyfin or Emby server (the two speak nearly the same API). Items are matched to TMDB and IMDb titles through their
 * `ProviderIds`, or by name and year. Direct play is offered first, the server's HLS transcode after it. The token goes
 * in a header (`X-Emby-Token`, which both servers read), never in a stream address.
 */
class JellyfinPlugin(
    override val id: String,
    override val displayName: String,
    private val http: WatchHttp,
    server: String,
    private val session: ServerSession,
    private val emby: Boolean = false,
) : WatchPlugin {
    override val kind = if (emby) PluginKind.EMBY else PluginKind.JELLYFIN
    override val badge = if (emby) "EMBY" else "JF"
    override val capabilities = setOf(Capability.CATALOG, Capability.SEARCH, Capability.META, Capability.STREAMS, Capability.SUBTITLES, Capability.LIVE, Capability.EPG)
    private val server = normalise(server)
    private val auth = mapOf("X-Emby-Token" to session.token)
    private val source = StreamSource(id, displayName, badge)
    private val fields = "ProviderIds,Overview,ProductionYear,Genres,CommunityRating,RunTimeTicks,MediaSources,ImageTags,BackdropImageTags"

    override suspend fun health(): String? = runCatching { http.getJson("$server/Users/${session.userId}", auth, 0); null }
        .getOrElse { if ((it as? com.cosmotune.watch.http.WatchHttpException)?.code == 401) "Signed out: sign in again" else it.message ?: "Server unreachable" }

    override suspend fun catalogs(): List<CatalogDef> = http.getJson("$server/Users/${session.userId}/Views", auth, WatchHttp.HOUR).list("Items")
        .filter { it.str("CollectionType") in setOf("movies", "tvshows") }
        .map { v -> CatalogDef(id, v.str("Id")!!, "${v.str("Name")} on $displayName", if (v.str("CollectionType") == "movies") TitleType.FILM else TitleType.SERIES, pageSize = 30) }

    override suspend fun catalogPage(catalog: CatalogDef, skip: Int): List<TitleSummary> =
        catalogBatch(catalog, com.cosmotune.watch.HomePosition(skip)).items

    override suspend fun catalogBatch(catalog: CatalogDef, position: com.cosmotune.watch.HomePosition): com.cosmotune.watch.HomePage {
        val query = "ParentId=${catalog.id}&IncludeItemTypes=Movie,Series&Recursive=true&SortBy=DateCreated&SortOrder=Descending&StartIndex=${position.offset}&Limit=${catalog.pageSize}"
        val response = http.getJson("$server/Users/${session.userId}/Items?$query&Fields=$fields", auth, 10 * 60_000L)
        val raw = response.list("Items")
        return com.cosmotune.watch.HomePage.offset(raw.mapNotNull(::summaryOf), position, raw.size, response.int("TotalRecordCount"))
    }

    override suspend fun search(query: String, type: TitleType?): List<TitleSummary> {
        val types = when (type) { TitleType.FILM -> "Movie"; TitleType.SERIES -> "Series"; null -> "Movie,Series" }
        return items("SearchTerm=${query.urlEncode()}&IncludeItemTypes=$types&Recursive=true&Limit=30").mapNotNull(::summaryOf)
    }

    /** The server filters by genre and date itself, by text or browsing; it does not keep a title's original language. */
    override suspend fun queryAbility(query: com.cosmotune.watch.WatchQuery, currentYear: Int): com.cosmotune.watch.QueryAbility =
        if (query.kind == com.cosmotune.watch.WatchKind.LIVE) com.cosmotune.watch.QueryAbility.SILENT
        else com.cosmotune.watch.QueryAbility(true, genre = com.cosmotune.watch.FilterSupport.SENT, year = com.cosmotune.watch.FilterSupport.SENT)

    override suspend fun find(query: com.cosmotune.watch.WatchQuery, currentYear: Int): List<TitleSummary> =
        items(itemsQuery(query, currentYear)).mapNotNull(::summaryOf)

    private suspend fun items(query: String, ttl: Long = 10 * 60_000L): List<JsonElement> =
        http.getJson("$server/Users/${session.userId}/Items?$query&Fields=$fields", auth, ttl).list("Items")

    fun summaryOf(item: JsonElement): TitleSummary? {
        val itemId = item.str("Id") ?: return null
        val type = when (item.str("Type")) { "Movie" -> TitleType.FILM; "Series" -> TitleType.SERIES; else -> return null }
        val ids = ids(item)
        val key = when {
            ids.tmdb != null -> if (type == TitleType.FILM) WatchKey.tmdbFilm(ids.tmdb) else WatchKey.tmdbSeries(ids.tmdb)
            ids.imdb != null -> if (type == TitleType.FILM) WatchKey.film("imdb", ids.imdb) else WatchKey.series("imdb", ids.imdb)
            else -> if (type == TitleType.FILM) WatchKey.film(id, itemId) else WatchKey.series(id, itemId)
        }
        return TitleSummary(key, type, item.str("Name") ?: return null, item.int("ProductionYear"),
            posterUrl = "$server/Items/$itemId/Images/Primary?maxHeight=600",
            backdropUrl = if (item.list("BackdropImageTags").isNotEmpty()) "$server/Items/$itemId/Images/Backdrop?maxWidth=1280" else null,
            rating = item.double("CommunityRating"), overview = item.str("Overview"), genres = item.list("Genres").mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content },
            runtimeMin = item.long("RunTimeTicks")?.let { (it / 600_000_000L).toInt() }, ids = ids, origin = id,
            providerRefs = listOf(ProviderRef(id, itemId, if (type == TitleType.SERIES) "Series" else "Movie")))
    }

    override suspend fun title(key: WatchKey): Title? {
        if (key.namespace != id) return null
        val item = http.getJson("$server/Users/${session.userId}/Items/${key.id.urlEncode()}?Fields=$fields", auth, 10 * 60_000L)
        val summary = summaryOf(item) ?: return null
        val seasons = if (summary.type == TitleType.SERIES) {
            http.getJson("$server/Shows/${key.id.urlEncode()}/Seasons?UserId=${session.userId}&Fields=Overview,ChildCount", auth, 10 * 60_000L)
                .list("Items").mapNotNull { row ->
                    val n = row.int("IndexNumber") ?: return@mapNotNull null
                    Season(summary.key, n, row.str("Name") ?: if (n == 0) "Specials" else "Season $n", row.int("ChildCount") ?: 0,
                        row.str("Overview"), row.str("Id")?.let { "$server/Items/$it/Images/Primary?maxHeight=600" }, row.str("PremiereDate")?.take(10))
                }.distinctBy { it.number }.sortedWith(compareBy({ it.number == 0 }, { it.number }))
        } else emptyList()
        return Title(summary, originalName = item.str("OriginalTitle"), certification = item.str("OfficialRating"),
            status = item.str("Status"), firstYear = summary.year, seasons = seasons)
    }

    private suspend fun seasonItems(sid: String, season: Int): List<JsonElement> =
        http.getJson("$server/Shows/${sid.urlEncode()}/Episodes?UserId=${session.userId}&Season=$season&Fields=$fields", auth, 10 * 60_000L)
            .list("Items").filter { (it.int("ParentIndexNumber") ?: season) == season }

    override suspend fun episodes(series: WatchKey, season: Int): List<Episode> {
        if (series.namespace != id) return emptyList()
        return seasonItems(series.id, season).mapNotNull { row ->
            val video = row.str("Id") ?: return@mapNotNull null
            val n = row.int("IndexNumber") ?: return@mapNotNull null
            Episode(WatchKey.episode(id, series.id, season, n), series, season, n, row.str("Name") ?: "Episode $n",
                row.str("Overview"), "$server/Items/$video/Images/Primary?maxWidth=640", row.str("PremiereDate")?.take(10),
                row.long("RunTimeTicks")?.let { (it / 600_000_000L).toInt() }, ids(row), rating = row.double("CommunityRating"),
                providerRefs = listOf(ProviderRef(id, series.id, "Series", video)))
        }.distinctBy { it.key }.sortedBy { it.number }
    }

    private fun ids(item: JsonElement): ExternalIds {
        val p = item.child("ProviderIds")
        return ExternalIds(tmdb = (p.str("Tmdb") ?: p.str("tmdb"))?.toIntOrNull(), imdb = p.str("Imdb") ?: p.str("imdb"), tvdb = (p.str("Tvdb") ?: p.str("tvdb"))?.toIntOrNull())
    }

    /** A name can suggest a copy only with a matching year and no conflicting public IDs. */
    private suspend fun find(type: TitleType, name: String, year: Int?, wanted: ExternalIds, key: WatchKey?): JsonElement? {
        if (key != null && key.namespace == id) return items("Ids=${key.id.urlEncode()}").firstOrNull { it.str("Id") == key.id }
        val candidates = items("SearchTerm=${name.urlEncode()}&IncludeItemTypes=${if (type == TitleType.FILM) "Movie" else "Series"}&Recursive=true&Limit=20", WatchHttp.HOUR)
        val compatible = candidates.filterNot { wanted.conflicts(ids(it)) }
        compatible.firstOrNull { val i = ids(it); (wanted.tmdb != null && i.tmdb == wanted.tmdb) || (wanted.imdb != null && i.imdb == wanted.imdb) }?.let { return it }
        return compatible.firstOrNull { year != null && it.int("ProductionYear") == year && NameMatch.same(it.str("Name").orEmpty(), name) }
    }

    override suspend fun streams(target: PlayTarget): List<Stream> = when (target) {
        is PlayTarget.Film -> find(TitleType.FILM, target.name, target.year, target.ids, target.key)?.let { streamsOf(it) }.orEmpty()
        is PlayTarget.EpisodeOf -> {
            val ref = target.providerRefs.firstOrNull { it.pluginId == id }
            val sid = ref?.id ?: target.key.id.takeIf { target.key.namespace == id }
                ?: find(TitleType.SERIES, target.seriesName, target.year, target.seriesIds, target.key.seriesKey)?.str("Id")
            if (sid == null) emptyList() else {
                seasonItems(sid, target.season).firstOrNull {
                    if (ref?.videoId != null) it.str("Id") == ref.videoId else it.int("IndexNumber") == target.episode
                }?.let(::streamsOf).orEmpty()
            }
        }
        is PlayTarget.Item -> if (target.pluginId == id) items("Ids=${target.itemId}").firstOrNull()?.let { streamsOf(it) }.orEmpty() else emptyList()
        is PlayTarget.Live -> if (target.channel.pluginId == id) liveStreams(target.channel.tvgId ?: target.channel.key.value.substringAfterLast(':')) else emptyList()
    }

    /** The server's Live TV channels (its tuners and playlists), numbered as it numbers them; none when it has no Live TV. */
    override suspend fun channels(): List<com.cosmotune.watch.model.Channel> = runCatching {
        http.getJson("$server/LiveTv/Channels?UserId=${session.userId}&EnableImages=true&EnableFavoriteSorting=true&SortBy=SortName", auth, 30 * 60_000L).list("Items")
    }.getOrDefault(emptyList()).mapNotNull { channelOf(it) }

    internal fun channelOf(item: JsonElement): com.cosmotune.watch.model.Channel? {
        val channelId = item.str("Id") ?: return null
        val logo = item.child("ImageTags")?.str("Primary")?.let { "$server/Items/$channelId/Images/Primary?tag=$it&maxHeight=120" }
        return com.cosmotune.watch.model.Channel(WatchKey.channel(id, channelId), id, item.str("Name") ?: "Channel", item.str("ChannelNumber")?.toIntOrNull() ?: item.str("Number")?.toIntOrNull(),
            logo, listOf(displayName), epgId = channelId, tvgId = channelId, isRadio = item.str("ChannelType") == "Radio")
    }

    /** What is on, from the server's own guide (its XMLTV or Schedules Direct), with the genres it marks. */
    override suspend fun guide(channels: List<com.cosmotune.watch.model.Channel>, fromMs: Long, toMs: Long): List<com.cosmotune.watch.model.EpgProgramme> {
        val ids = channels.filter { it.pluginId == id }.mapNotNull { it.epgId }
        if (ids.isEmpty()) return emptyList()
        val from = java.time.Instant.ofEpochMilli(fromMs).toString().urlEncode()
        val to = java.time.Instant.ofEpochMilli(toMs).toString().urlEncode()
        return ids.chunked(40).flatMap { chunk ->
            runCatching {
                http.getJson("$server/LiveTv/Programs?UserId=${session.userId}&ChannelIds=${chunk.joinToString(",")}&MinEndDate=$from&MaxStartDate=$to&Fields=Overview,Genres&EnableTotalRecordCount=false", auth, 15 * 60_000L).list("Items")
            }.getOrDefault(emptyList()).mapNotNull { programmeOf(it) }
        }
    }

    /**
     * The server opens the channel's stream for this device: its own address for the tuner's stream as it comes, and the
     * server's converted HLS when it offers one.
     */
    private suspend fun liveStreams(channelId: String): List<Stream> {
        val body = buildJsonObject {
            put("UserId", session.userId); put("AutoOpenLiveStream", true); put("IsPlayback", true); put("MaxStreamingBitrate", 40_000_000)
            put("DeviceProfile", kotlinx.serialization.json.Json.parseToJsonElement(LIVE_PROFILE))
        }.toString()
        val info = http.postJson("$server/Items/$channelId/PlaybackInfo?UserId=${session.userId}", body, auth)
        val playSession = info.str("PlaySessionId")
        return info.list("MediaSources").flatMap { ms ->
            val msId = ms.str("Id") ?: channelId
            val live = ms.str("LiveStreamId")
            val direct = if (ms.bool("SupportsDirectStream") != false) Stream(source, "Live, direct", "The tuner's stream as it comes",
                "$server/Videos/$channelId/stream?static=true&MediaSourceId=${msId.urlEncode()}${live?.let { "&LiveStreamId=${it.urlEncode()}" } ?: ""}",
                StreamProtocol.PROGRESSIVE, com.cosmotune.watch.model.Container.TS, auth, isLive = true, serverSession = playSession) else null
            val hls = ms.str("TranscodingUrl")?.let { path ->
                Stream(source, "Live, converted", "Converted by the server for this device", if (path.startsWith("http")) path else "$server$path",
                    StreamProtocol.HLS, headers = auth, isLive = true, serverSession = playSession)
            }
            listOfNotNull(direct, hls)
        }
    }

    private fun streamsOf(item: JsonElement): List<Stream> {
        val itemId = item.str("Id") ?: return emptyList()
        return item.list("MediaSources").flatMap { ms ->
            val msId = ms.str("Id") ?: itemId
            val streams = ms.list("MediaStreams")
            val video = streams.firstOrNull { it.str("Type") == "Video" }
            val audio = streams.filter { it.str("Type") == "Audio" }
            val subs = streams.filter { it.str("Type") == "Subtitle" }
            // The server's own choice of subtitle for this copy (its user's language setting, a forced track): absent or -1 means none.
            val defaultIndex = ms.int("DefaultSubtitleStreamIndex")?.takeIf { it >= 0 }
            val defaultSub = defaultIndex?.let { i -> subs.firstOrNull { it.int("Index") == i } }
            val height = video.int("Height")
            val codec = video.str("Codec")
            val hdr = video.str("VideoRangeType")?.takeIf { it != "SDR" }?.let { if (it.startsWith("DOVI")) "DV" else if (it.startsWith("HDR10")) "HDR10" else it }
            val container = ms.str("Container")
            val durationMs = ms.long("RunTimeTicks")?.div(10_000)
            val audioTracks = audio.mapIndexed { i, a -> AudioTrack("${a.int("Index") ?: i}", a.str("Language"), a.str("DisplayTitle") ?: a.str("Language") ?: "Audio ${i + 1}", a.str("Codec"), a.int("Channels"), a.bool("IsDefault") == true) }
            val external = subs.filter { it.bool("IsExternal") == true }.mapNotNull { s ->
                val index = s.int("Index") ?: return@mapNotNull null
                val format = (s.str("Codec") ?: "srt").lowercase().let { if (it == "subrip") "srt" else it }
                Subtitle("$id:$itemId:$index", "$server/Videos/$itemId/$msId/Subtitles/$index/0/Stream.$format?api_key=${session.token}",
                    s.str("Language") ?: "und", s.str("DisplayTitle") ?: s.str("Language") ?: "Subtitles", format, SubtitleOrigin.SERVER,
                    forced = s.bool("IsForced") == true)
            }
            val size = ms.long("Size")
            val line = listOfNotNull(height?.let { if (it >= 2000) "4K" else "${it}p" }, hdr, container?.uppercase(), size?.let { "%.1f GB".format(it / 1e9) }).joinToString(" · ")
            val direct = Stream(source, "Direct play${codec?.let { " · ${it.uppercase()}" } ?: ""}", line, "$server/Videos/$itemId/stream?static=true&MediaSourceId=$msId",
                StreamProtocol.PROGRESSIVE, StreamGuess.container("x.${container?.substringBefore(',')}"), auth, height, hdr, codec,
                audioLanguages = audioTracks.mapNotNull { it.language }, audioTracks = audioTracks, subtitles = external, sizeBytes = size,
                filename = ms.str("Path")?.substringAfterLast('/')?.substringAfterLast('\\') ?: ms.str("Name"), durationMs = durationMs, serverItemId = itemId,
                defaultSubtitleId = defaultSub?.takeIf { it.bool("IsExternal") == true }?.int("Index")?.let { "$id:$itemId:$it" },
                defaultSubtitleLanguage = defaultSub?.takeIf { it.bool("IsExternal") != true }?.str("Language"))
            val hls = direct.copy(label = "Transcoded, HLS", description = "Converted by the server for this device",
                url = "$server/Videos/$itemId/master.m3u8?MediaSourceId=$msId&VideoCodec=h264&AudioCodec=aac&TranscodingMaxAudioChannels=2&SegmentContainer=ts&DeviceId=cosmotune",
                protocol = StreamProtocol.HLS, height = height?.coerceAtMost(1080), hdr = null, videoCodec = "avc")
            // Styled (ASS) and picture (PGS, DVD) subtitles lose their look or do not show at all on many players: the server can draw
            // them into the picture of its converted copy instead (Jellyfin's "always burn in subtitles when transcoding").
            val styled = subs.filter { (it.str("Codec") ?: "").lowercase() in BURN_IN_CODECS }
            val burn = styled.firstOrNull { it.int("Index") == defaultIndex } ?: styled.firstOrNull { it.bool("IsDefault") == true } ?: styled.firstOrNull()
            val burnt = burn?.int("Index")?.let { index ->
                hls.copy(label = "Transcoded, ${burn.str("Language")?.let { "${it.uppercase()} " } ?: ""}subtitles burnt in",
                    description = "${burn.str("DisplayTitle") ?: "Subtitles"} drawn into the picture by the server",
                    url = "${hls.url}&SubtitleStreamIndex=$index&SubtitleMethod=Encode", subtitles = emptyList())
            }
            listOfNotNull(direct, hls, burnt)
        }
    }

    /**
     * Tells the server this copy stopped at [positionMs] (Jellyfin's "playback stopped" report), so the item's resume point and
     * watched mark are right when the player moves on to the next episode or closes. Failures are quiet.
     */
    override suspend fun playbackStopped(stream: Stream, positionMs: Long) {
        val body = stoppedBody(stream, positionMs) ?: return
        http.postQuietly("$server/Sessions/Playing/Stopped", body, auth)
    }

    /**
     * Jellyfin's media segments (10.10 and later: intro, recap, outro, preview) and the item's chapters; Emby marks its intro and
     * credits as chapter markers instead. A server without segments answers with chapters alone.
     */
    override suspend fun playbackExtras(stream: Stream, durationMs: Long): com.cosmotune.watch.model.PlaybackExtras {
        val itemId = stream.serverItemId ?: return com.cosmotune.watch.model.PlaybackExtras()
        val item = runCatching { http.getJson("$server/Users/${session.userId}/Items/$itemId?Fields=Chapters,Trickplay", auth, 10 * 60_000L) }.getOrNull()
        val chapters = item?.list("Chapters").orEmpty()
        val segments = if (emby) emptyList() else runCatching { http.getJson("$server/MediaSegments/$itemId", auth, 10 * 60_000L).list("Items") }.getOrDefault(emptyList())
        return com.cosmotune.watch.model.PlaybackExtras(
            com.cosmotune.watch.meta.IntroSkips.merge(segmentsOf(segments, durationMs), markersOf(chapters, durationMs)), chaptersOf(chapters),
            if (emby) null else trickplayOf(item, itemId, stream.url.substringAfter("MediaSourceId=", "").substringBefore('&').ifBlank { itemId }))
    }

    /**
     * Jellyfin's trickplay tiles (10.9 and later) for media source [msId], at the width nearest 320 px. The tiles are images, so
     * the token goes in their address the way subtitle files' does.
     */
    internal fun trickplayOf(item: JsonElement?, itemId: String, msId: String): com.cosmotune.watch.model.SeekPreviews? {
        val widths = (item.child("Trickplay").child(msId) as? kotlinx.serialization.json.JsonObject) ?: return null
        val (width, info) = widths.entries.mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v } }.minByOrNull { kotlin.math.abs(it.first - 320) } ?: return null
        val columns = info.int("TileWidth") ?: return null
        val rows = info.int("TileHeight") ?: return null
        val count = info.int("ThumbnailCount")?.takeIf { it > 0 } ?: return null
        val interval = info.long("Interval")?.takeIf { it > 0 } ?: return null
        val sheets = (count + columns * rows - 1) / (columns * rows)
        return com.cosmotune.watch.model.SeekPreviews((0 until sheets).map { "$server/Videos/$itemId/Trickplay/$width/$it.jpg?MediaSourceId=$msId&api_key=${session.token}" },
            info.int("Width") ?: width, info.int("Height") ?: (width * 9 / 16), columns, rows, interval, count)
    }

    companion object {
        private const val TICKS_PER_MS = 10_000L

        /** The body of a "playback stopped" report for [stream], or null when the copy is not one of this server's items. */
        internal fun stoppedBody(stream: Stream, positionMs: Long): String? {
            val itemId = stream.serverItemId ?: return null
            val mediaSource = stream.url.substringAfter("MediaSourceId=", "").substringBefore('&').ifBlank { itemId }
            return buildJsonObject {
                put("ItemId", itemId)
                put("MediaSourceId", mediaSource)
                put("PositionTicks", positionMs.coerceAtLeast(0) * TICKS_PER_MS)
                stream.serverSession?.let { put("PlaySessionId", it) }
            }.toString()
        }

        /** What Cosmotune's players take: MPEG-TS, MP4 and MKV as they come, and H.264/AAC HLS when the server must convert. */
        private const val LIVE_PROFILE = """{"MaxStreamingBitrate":40000000,
            "DirectPlayProfiles":[{"Type":"Video","Container":"ts,mpegts,mp4,mkv,webm"}],
            "TranscodingProfiles":[{"Type":"Video","Container":"ts","Protocol":"hls","VideoCodec":"h264","AudioCodec":"aac","Context":"Streaming","MaxAudioChannels":"2","BreakOnNonKeyFrames":true}]}"""

        /** A guide entry from the server's `LiveTv/Programs`: its times, name, episode and genres (with its film, sport, news and kids marks). */
        fun programmeOf(item: JsonElement): com.cosmotune.watch.model.EpgProgramme? {
            val channel = item.str("ChannelId") ?: return null
            val start = item.str("StartDate")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return null
            val end = item.str("EndDate")?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return null
            val marks = listOfNotNull("Movie".takeIf { item.bool("IsMovie") == true }, "Sports".takeIf { item.bool("IsSports") == true },
                "News".takeIf { item.bool("IsNews") == true }, "Kids".takeIf { item.bool("IsKids") == true })
            val genres = (marks + item.list("Genres").mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content }).distinct()
            return com.cosmotune.watch.model.EpgProgramme(channel, start, end, item.str("Name") ?: return null, item.str("EpisodeTitle"), item.str("Overview"), genres)
        }
        private val BURN_IN_CODECS = setOf("ass", "ssa", "pgssub", "pgs", "hdmv_pgs_subtitle", "dvdsub", "dvd_subtitle", "vobsub", "dvbsub")

        /** `/MediaSegments` items as skips: Intro, Recap, Outro and Preview (commercials and unknown stretches are not offered). */
        fun segmentsOf(items: List<JsonElement>, durationMs: Long): List<com.cosmotune.watch.model.WatchSkip> = items.mapNotNull { s ->
            val label = when (s.str("Type")) { "Intro" -> "Skip intro"; "Recap" -> "Skip recap"; "Outro" -> "Skip credits"; "Preview" -> "Skip preview"; else -> null } ?: return@mapNotNull null
            val start = (s.long("StartTicks") ?: return@mapNotNull null) / TICKS_PER_MS
            val end = ((s.long("EndTicks") ?: return@mapNotNull null) / TICKS_PER_MS).let { if (durationMs > 0) it.coerceAtMost(durationMs) else it }
            if (start < 0 || end <= start) null else com.cosmotune.watch.model.WatchSkip(start, end, label)
        }.sortedBy { it.startMs }

        /** Emby's chapter markers: IntroStart to IntroEnd, and CreditsStart to the end. */
        fun markersOf(chapters: List<JsonElement>, durationMs: Long): List<com.cosmotune.watch.model.WatchSkip> {
            fun at(type: String) = chapters.firstOrNull { it.str("MarkerType") == type }?.long("StartPositionTicks")?.div(TICKS_PER_MS)
            return listOfNotNull(
                at("IntroStart")?.let { s -> at("IntroEnd")?.takeIf { it > s }?.let { com.cosmotune.watch.model.WatchSkip(s, it, "Skip intro") } },
                at("CreditsStart")?.takeIf { durationMs > it }?.let { com.cosmotune.watch.model.WatchSkip(it, durationMs, "Skip credits") },
            )
        }

        /** The item's chapters with a name, markers left out, in order. */
        fun chaptersOf(chapters: List<JsonElement>): List<com.cosmotune.watch.model.WatchChapter> = chapters
            .filter { it.str("MarkerType").let { m -> m == null || m == "Chapter" } }
            .mapNotNull { c -> c.long("StartPositionTicks")?.let { com.cosmotune.watch.model.WatchChapter(it / TICKS_PER_MS, c.str("Name") ?: "Chapter") } }
            .distinctBy { it.startMs }.sortedBy { it.startMs }

        /** The `/Items` query of Watch search's [query]: text, kind, genre (any of its spellings), dates and order. */
        fun itemsQuery(query: com.cosmotune.watch.WatchQuery, currentYear: Int): String = buildList {
            if (!query.browsing) add("SearchTerm=${query.trimmed.urlEncode()}")
            add("IncludeItemTypes=" + when (query.kind.titleType) { TitleType.FILM -> "Movie"; TitleType.SERIES -> "Series"; null -> "Movie,Series" })
            add("Recursive=true")
            query.genre?.let { g -> add("Genres=" + g.spellings.joinToString("|").urlEncode()) }
            query.years?.range(currentYear)?.let { r ->
                add("MinPremiereDate=${r.first}-01-01T00:00:00Z")
                add("MaxPremiereDate=${r.last}-12-31T23:59:59Z")
            }
            when (query.sort) {
                com.cosmotune.watch.WatchSort.BEST -> if (query.browsing) add("SortBy=DateCreated&SortOrder=Descending")
                com.cosmotune.watch.WatchSort.NEWEST -> add("SortBy=PremiereDate,ProductionYear&SortOrder=Descending")
                com.cosmotune.watch.WatchSort.RATED -> add("SortBy=CommunityRating&SortOrder=Descending")
                com.cosmotune.watch.WatchSort.NAME -> add("SortBy=SortName&SortOrder=Ascending")
            }
            add("Limit=40")
        }.joinToString("&")

        fun normalise(server: String) = server.trim().trimEnd('/').let { if (it.contains("://")) it else "http://$it" }

        /**
         * Signs in with a user name and password; returns the session to keep (the password is not). The server says who it is
         * first: when [expectedServerId] is known (a server added before), a different server now answering at that address
         * is refused before the password is sent.
         */
        suspend fun signIn(
            http: WatchHttp, server: String, user: String, password: String, emby: Boolean, deviceId: String,
            expectedServerId: String? = null,
        ): ServerSession {
            val base = normalise(server)
            val info = runCatching { http.getJson("$base/System/Info/Public", ttlMs = 0) }.getOrNull()
            val serverId = info?.str("Id")
            if (expectedServerId != null && info == null) error("Could not reach the server. Check the address and try again.")
            if (expectedServerId != null && serverId != expectedServerId) {
                error("This address now answers as a different server. Remove it and add it again if that is right.")
            }
            val header = "MediaBrowser Client=\"Cosmotune\", Device=\"Cosmotune\", DeviceId=\"$deviceId\", Version=\"1.0\""
            val body = buildJsonObject { put("Username", user); put("Pw", password); if (emby) put("Password", password) }.toString()
            val answer = http.postJson("$base/Users/AuthenticateByName", body, mapOf((if (emby) "X-Emby-Authorization" else "Authorization") to header, "X-Emby-Authorization" to header))
            val token = answer.str("AccessToken") ?: error("The server did not accept this sign-in")
            val userId = answer.child("User").str("Id") ?: error("The server did not say who signed in")
            return ServerSession(token, userId, info?.str("ServerName"), serverId)
        }

        /**
         * Which of [ending] to sign out on the server: each token once, and never one in [kept]. Jellyfin gives a sign-in from
         * the same device the same token back, and two profiles can share an account, so a token can still be in use.
         */
        fun sessionsToEnd(ending: List<ServerSession>, kept: List<ServerSession>): List<ServerSession> {
            val inUse = kept.mapTo(HashSet()) { it.token }
            return ending.filter { it.token !in inUse }.distinctBy { it.token }
        }

        /** Ends [session] on the server too, so its token stops working there; quiet when the server cannot be reached. */
        suspend fun signOut(http: WatchHttp, server: String, session: ServerSession) {
            http.postQuietly("${normalise(server)}/Sessions/Logout", "", mapOf("X-Emby-Token" to session.token))
        }
    }
}
