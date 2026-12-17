package com.cosmotune.watch.plugins.nuvio

import com.cosmotune.providers.WatchScriptRuntime
import com.cosmotune.watch.WatchScriptEntry
import com.cosmotune.watch.model.*
import com.cosmotune.watch.plugin.*
import com.cosmotune.watch.plugins.StreamGuess
import kotlinx.serialization.json.*
import java.io.File
import java.net.URI

/** Executable scripts are separate from HTTP manifest add-ons. All execution is isolated and bounded. */
class NuvioScriptPlugin(override val id: String, override val displayName: String,
    private val code: suspend () -> String, private val domains: List<String>, private val root: File,
    private val settings: JsonObject = JsonObject(emptyMap()), private val entry: WatchScriptEntry? = null,
    private val available: Boolean = true, private val onSuccess: suspend () -> Unit = {},
) : WatchPlugin {
    override val kind = PluginKind.NUVIO_SCRIPT
    override val badge = "JS"
    override val capabilities = if (available && entry?.enabled != false) setOf(Capability.STREAMS) else emptySet()

    override fun supportsStreams(target: PlayTarget) = arguments(target) != null

    internal fun arguments(target: PlayTarget): JsonObject? {
        if (Capability.STREAMS !in capabilities) return null
        val ids = when (target) {
            is PlayTarget.Film -> target.ids
            is PlayTarget.EpisodeOf -> target.seriesIds
            else -> return null
        }
        val media = if (target is PlayTarget.Film) setOf("movie", "film", "movies") else setOf("tv", "series", "show", "tvseries")
        val declared = entry?.supportedTypes.orEmpty().map { it.lowercase() }
        val idKinds = setOf("tmdb", "imdb", "tvdb", "mal", "kitsu", "anilist")
        val kinds = declared.filterNot { it in idKinds }
        val refs = when (target) {
            is PlayTarget.Film -> target.providerRefs
            is PlayTarget.EpisodeOf -> target.providerRefs
            else -> emptyList()
        }
        val anime = "anime" in kinds && (ids.mal != null || refs.any { it.type == "anime" })
        if (!anime && kinds.isNotEmpty() && kinds.none { it in media || it in setOf("all", "*") }) return null
        val key = target.key
        fun numeric(kind: String, explicit: Int?) = (explicit ?: key.id.takeIf { key.namespace == kind }?.toIntOrNull())
            ?.takeIf { it > 0 }?.toString()
        val imdb = (ids.imdb ?: key.id.takeIf { key.namespace == "imdb" })?.takeIf { it.matches(Regex("tt[0-9]+")) }
        val supported = entry?.idTypes.orEmpty().ifEmpty { declared.filter { it in idKinds } }.ifEmpty { listOf("tmdb") }
        val (kind, value) = supported.firstNotNullOfOrNull { raw ->
            val kind = raw.lowercase().removeSuffix(":").let { if (it == "tt") "imdb" else it }
            val value = when (kind) {
                "tmdb" -> numeric(kind, ids.tmdb)
                "imdb" -> imdb
                "tvdb" -> numeric(kind, ids.tvdb)
                "mal" -> numeric(kind, ids.mal)
                "kitsu", "anilist" -> numeric(kind, refs.firstNotNullOfOrNull { it.id.takeIf { id -> id.startsWith("$kind:") }?.substringAfter(':')?.toIntOrNull() })
                else -> null
            }
            value?.let { kind to it }
        } ?: return null
        return buildJsonObject {
            put("id", value)
            put("idType", kind)
            put("${kind}Id", value)
            if (kind == "tmdb" && imdb != null) put("imdbId", imdb)
            put("mediaType", if (anime && kinds.none { it in media }) "anime" else media.first())
            when (target) {
                is PlayTarget.Film -> { put("title", target.name); put("year", target.year) }
                is PlayTarget.EpisodeOf -> {
                    put("title", target.seriesName); put("year", target.year)
                    put("season", target.season); put("episode", target.episode)
                }
                else -> Unit
            }
        }
    }

    override suspend fun streams(target: PlayTarget): List<Stream> {
        val args = arguments(target) ?: return emptyList()
        val answer = WatchScriptRuntime.streams(code(), args, domains, root, settings = settings)
        return parseStreams(answer).also { if (it.isNotEmpty()) onSuccess() }
    }

    internal fun parseStreams(answer: JsonElement): List<Stream> {
        val items = (answer as? JsonArray) ?: (answer as? JsonObject)?.get("streams") as? JsonArray ?: return emptyList()
        return items.take(100).mapNotNull { element ->
            val data = element as? JsonObject ?: return@mapNotNull null
            fun text(key: String) = (data[key] as? JsonPrimitive)?.contentOrNull
            val url = text("url") ?: return@mapNotNull null
            val headers = (data["headers"] as? JsonObject).orEmpty().mapNotNull { (key, value) ->
                val text = (value as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                if (key.length <= 100 && text.length <= 8192 && '\n' !in text && '\r' !in text) key to text else null
            }.take(50).toMap()
            val normalized = com.cosmotune.watch.plugins.SourceAddress.parse(url, headers) ?: return@mapNotNull null
            val path = URI(normalized.url).path.orEmpty().lowercase()
            Stream(StreamSource(id, displayName, badge), (text("quality") ?: text("name") ?: "Play").take(120),
                description = text("title")?.take(500), url = normalized.url, protocol = when {
                    path.endsWith(".m3u8") -> StreamProtocol.HLS
                    path.endsWith(".mpd") -> StreamProtocol.DASH
                    else -> StreamProtocol.PROGRESSIVE
                }, headers = normalized.headers, sizeBytes = (data["size"] as? JsonPrimitive)?.longOrNull,
                height = text("height")?.toIntOrNull()?.takeIf { it in 144..4320 }
                    ?: text("quality")?.toIntOrNull()?.takeIf { it in setOf(144, 240, 360, 480, 576, 720, 1080, 1440, 2160, 4320) }
                    ?: StreamGuess.height(text("quality"), text("resolution"), text("name"), text("title")),
                hdr = StreamGuess.hdr(text("quality"), text("title")),
                videoCodec = StreamGuess.codec(text("codec"), text("title")),
                container = when { path.endsWith(".mkv") -> Container.MKV; path.endsWith(".mp4") -> Container.MP4; else -> Container.UNKNOWN })
        }.distinctBy { it.url }
    }
}
