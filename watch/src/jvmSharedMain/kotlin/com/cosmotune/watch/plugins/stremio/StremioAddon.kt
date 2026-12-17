package com.cosmotune.watch.plugins.stremio

import com.cosmotune.watch.http.WatchHttp
import com.cosmotune.watch.http.arr
import com.cosmotune.watch.http.bool
import com.cosmotune.watch.http.child
import com.cosmotune.watch.http.list
import com.cosmotune.watch.http.obj
import com.cosmotune.watch.http.prim
import com.cosmotune.watch.http.str
import com.cosmotune.watch.http.strings
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.Serializable
import com.cosmotune.watch.plugin.Capability
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl

/** One resource of a manifest (`stream`, `meta`, `catalog`, `subtitles`), optionally narrowed to types and id prefixes. */
@Serializable
data class StremioResource(val name: String, val types: List<String>?, val idPrefixes: List<String>?)

/** A manifest catalogue: the extras it takes (`search`, `genre`, `skip`), those it needs, and each extra's allowed values when listed. */
@Serializable
data class StremioCatalog(val type: String, val id: String, val name: String, val extras: List<String>, val requiredExtras: List<String>,
    val options: Map<String, List<String>> = emptyMap())

@Serializable
data class StremioManifest(
    val id: String,
    val name: String,
    val version: String?,
    val description: String?,
    val logo: String?,
    val types: List<String>,
    val idPrefixes: List<String>?,
    val resources: List<StremioResource>,
    val catalogs: List<StremioCatalog>,
    val configurationRequired: Boolean,
    val p2p: Boolean,
    val adult: Boolean,
    val epgProvider: Boolean = false,
) {
    fun supports(resource: String, type: String, id: String? = null): Boolean {
        return resources.filter { it.name == resource }.any { r ->
            val types = r.types ?: this.types
            val prefixes = r.idPrefixes ?: idPrefixes
            type in types && (id == null || prefixes.isNullOrEmpty() || prefixes.any { id.startsWith(it) })
        }
    }

    private fun declares(resource: String) = resources.any { it.name == resource && (it.types ?: types).isNotEmpty() }

    val capabilities: Set<Capability> get() = buildSet {
        val titles = catalogs.filter { it.type != "tv" && it.type != "channel" }
        if (titles.isNotEmpty()) add(Capability.CATALOG)
        if (titles.any { "search" in it.extras }) add(Capability.SEARCH)
        if (declares("meta")) add(Capability.META)
        if (declares("stream")) add(Capability.STREAMS)
        if (declares("subtitles")) add(Capability.SUBTITLES)
        if (catalogs.size != titles.size) add(Capability.LIVE)
        if (epgProvider) add(Capability.EPG)
    }

    /** "Films", "Series", "Live TV", "Subtitles", "Catalogues", for the Install sheet. */
    val offers: List<String> get() = buildList {
        val streams = declares("stream")
        if (supports("stream", "movie")) add("Films")
        if (supports("stream", "series")) add("Series")
        if (supports("stream", "tv") || supports("stream", "channel") || Capability.LIVE in capabilities) add("Live TV")
        if (streams && isEmpty()) add("Streams")
        if (epgProvider) add("Programme guide")
        if (resources.any { it.name == "subtitles" }) add("Subtitles")
        if (catalogs.isNotEmpty()) add("Catalogues")
        if (resources.any { it.name == "meta" } && !streams) add("Details")
    }

    /**
     * What this add-on learns of the viewer's watching, for the Install sheet's warning: one that finds copies, subtitles or
     * details is sent every film or episode opened; one with catalogues alone only what rows are browsed. Null for neither.
     */
    val activityNotice: String? get() = when {
        resources.any { it.name == "stream" || it.name == "subtitles" || it.name == "meta" } ->
            "This add-on is told every film or episode you open, so whoever runs it can see what you watch."
        catalogs.isNotEmpty() -> "This add-on sees which of its rows you browse and what you search for."
        else -> null
    }

    companion object {
        fun parse(e: JsonElement): StremioManifest {
            val id = requireNotNull(e.str("id")) { "This is not an add-on manifest" }
            val resources = e.list("resources").mapNotNull { r ->
                when (r) {
                    is JsonPrimitive -> r.contentOrNull?.let { StremioResource(it, null, null) }
                    else -> r.str("name")?.let { StremioResource(it, r.child("types")?.let { _ -> r.strings("types") }, r.child("idPrefixes")?.let { _ -> r.strings("idPrefixes") }) }
                }
            }
            val catalogs = e.list("catalogs").mapNotNull { c ->
                val type = c.str("type") ?: return@mapNotNull null
                val cid = c.str("id") ?: return@mapNotNull null
                val extras = c.list("extra").mapNotNull { it.str("name") } + c.strings("extraSupported")
                val required = c.list("extra").filter { it.bool("isRequired") == true }.mapNotNull { it.str("name") } + c.strings("extraRequired")
                val options = c.list("extra").mapNotNull { x -> x.str("name")?.let { it to x.strings("options") } }.filter { it.second.isNotEmpty() }.toMap()
                StremioCatalog(type, cid, c.str("name") ?: cid, (extras + required).distinct(), required.distinct(), options)
            }
            val hints = e.child("behaviorHints")
            return StremioManifest(id, e.str("name") ?: id, e.str("version"), e.str("description"), e.str("logo"), e.strings("types"),
                e.child("idPrefixes")?.let { e.strings("idPrefixes") }, resources, catalogs,
                hints.bool("configurationRequired") == true, hints.bool("p2p") == true, hints.bool("adult") == true,
                hints.bool("epgProvider") == true)
        }
    }
}

/**
 * A Stremio- or Nuvio-protocol add-on: a base URL answering GETs with JSON (`/manifest.json`, `/catalog/...`, `/meta/...`,
 * `/stream/...`, `/subtitles/...`). Nothing is downloaded or run.
 */
class StremioClient(private val http: WatchHttp, manifestUrl: String) {
    val manifestUrl: String = normalise(manifestUrl)
    private val manifestAddress = this.manifestUrl.toHttpUrl()
    val base: String = manifestAddress.newBuilder().query(null).fragment(null).build().toString().removeSuffix("/manifest.json")
    private fun resource(path: String): String = (base + path).toHttpUrl().newBuilder().encodedQuery(manifestAddress.encodedQuery).build().toString()

    suspend fun manifest(ttlMs: Long = 6 * WatchHttp.HOUR): StremioManifest =
        StremioManifest.parse(http.getJson(manifestUrl, headers = if (ttlMs > 0) emptyMap() else mapOf("Cache-Control" to "no-cache"),
            ttlMs = ttlMs, staleOk = ttlMs > 0))

    suspend fun catalog(type: String, id: String, extra: Map<String, String> = emptyMap()): List<JsonElement> =
        http.getJson(resource("/catalog/${seg(type)}/${seg(id)}${extraPath(extra)}.json"), ttlMs = WatchHttp.HOUR)
            .child("metas").arr ?: throw java.io.IOException("The add-on didn't return a catalogue")

    suspend fun guidePage(catalog: StremioCatalog, date: String, skip: Int): List<JsonElement> {
        val extras = buildMap {
            put("date", date)
            if (skip > 0) put("skip", skip.toString())
        }
        val answer = http.getJson(resource("/catalog/${seg(catalog.type)}/${seg(catalog.id)}${extraPath(extras)}.json"), ttlMs = 5 * 60_000L)
        return answer.list("metasDetailed").ifEmpty { answer.list("metas") }
    }

    suspend fun meta(type: String, id: String, ttlMs: Long = 6 * WatchHttp.HOUR): JsonElement? =
        http.getJson(resource("/meta/${seg(type)}/${seg(id)}.json"), ttlMs = ttlMs).child("meta")

    suspend fun streams(type: String, id: String): List<JsonElement> =
        http.getJson(resource("/stream/${seg(type)}/${seg(id)}.json"), ttlMs = 10 * 60_000L).list("streams")

    suspend fun subtitles(type: String, id: String, extra: Map<String, String> = emptyMap()): List<JsonElement> =
        http.getJson(resource("/subtitles/${seg(type)}/${seg(id)}${extraPath(extra)}.json"), ttlMs = WatchHttp.HOUR).list("subtitles")

    private fun seg(id: String) = id.urlSegment()
    private fun extraPath(extra: Map<String, String>) =
        if (extra.isEmpty()) "" else "/" + extra.entries.joinToString("&") { (k, v) -> "${k.urlSegment()}=${v.urlSegment()}" }

    companion object {
        /** `stremio://host/x/manifest.json` and plain https links, with or without `/manifest.json`, to one https form. */
        fun normalise(link: String): String {
            var url = link.trim()
            if (url.startsWith("stremio://", true)) url = "https://" + url.substringAfter("://")
            if (!Regex("^[A-Za-z][A-Za-z0-9+.-]*:/").containsMatchIn(url) && !url.startsWith("//")) url = "https://$url"
            val normalized = requireNotNull(com.cosmotune.watch.plugins.SourceAddress.parse(url)) { "Use a valid HTTP or HTTPS add-on address." }
            require(normalized.headers.isEmpty() && '|' !in url) { "Add-on installation links cannot contain inline request headers." }
            val parsed = normalized.url.toHttpUrl()
            val path = parsed.encodedPath.trimEnd('/')
            return parsed.newBuilder().encodedPath(if (path.endsWith("/manifest.json")) path else "$path/manifest.json").fragment(null).build().toString()
        }

        private fun String.urlSegment(): String = java.net.URLEncoder.encode(this, "UTF-8").replace("+", "%20").replace("%3A", ":")
    }
}

internal fun JsonElement?.textList(name: String): List<String> = obj?.get(name).arr?.mapNotNull { it.prim?.contentOrNull }.orEmpty()
