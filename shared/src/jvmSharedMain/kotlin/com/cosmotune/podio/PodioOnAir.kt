package com.cosmotune.podio

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A scheduled programme has a broadcaster-supplied end. A stream title alone never implies one. */
@kotlinx.serialization.Serializable
data class PodioProgramme(val title: String, val startMs: Long, val endMs: Long) {
    fun timeRange(zone: ZoneId = ZoneId.systemDefault()): String =
        "${clock(startMs, zone)} – ${clock(endMs, zone)}"

    fun until(zone: ZoneId = ZoneId.systemDefault()): String = "Until " + clock(endMs, zone)

    private fun clock(ms: Long, zone: ZoneId) = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ms).atZone(zone))
}

@kotlinx.serialization.Serializable
data class PodioReminder(val station: RadioStation, val programme: PodioProgramme, val tuned: Boolean = false,
    val resume: PodioQueueEntry? = null, val positionMs: Long = 0) {
    fun live(rows: List<PodioProgramme>, nowMs: Long): Boolean =
        nowMs >= programme.startMs && nowMs < programme.endMs && programme in rows
}

data class PodioGuide(val now: PodioProgramme?, val next: PodioProgramme?) {
    companion object {
        fun at(rows: List<PodioProgramme>, nowMs: Long): PodioGuide? {
            val current = rows.filter { it.startMs <= nowMs && it.endMs > nowMs }.maxByOrNull { it.startMs }
            val next = rows.filter { it.startMs >= (current?.endMs ?: nowMs) && it.startMs > nowMs }.minByOrNull { it.startMs }
            return if (current == null && next == null) null else PodioGuide(current, next)
        }
    }
}

/** Recognise a service by the broadcaster's stream path, never by a fuzzy match of its display name.
 * Only the public service identifier is sent to the schedule endpoint. */
internal object BroadcastSchedules {
    private val key = Regex("bbc_[a-z0-9_]{2,64}")
    // Sveriges Radio's channel directory pairs each stream (XMLTV id) with a schedule id.
    // The P4 regions have different schedules even when they share a national broadcast.
    private val srChannels = mapOf(
        "p1" to 132, "p2" to 163, "p3" to 164, "p4blek" to 213, "p4dala" to 223, "p4gotl" to 205,
        "p4gavl" to 210, "p4gbg" to 212, "p4hall" to 220, "p4jmtl" to 200, "p4jkpg" to 203,
        "p4kalm" to 201, "p4krist" to 211, "p4kron" to 214, "p4malm" to 207, "p4nbtn" to 209,
        "p4sju" to 206, "p4skbg" to 208, "p4sth" to 701, "p4sorm" to 202, "p4uppl" to 218,
        "p4vrml" to 204, "p4vest" to 219, "p4vast" to 219, "p4vbtn" to 215, "p4vnrl" to 216,
        "p4vstm" to 217, "p4oreb" to 221, "p4ostg" to 222, "p4sdtj" to 5283, "p4plus" to 4951,
        "sapmi" to 224, "sisu" to 226, "p2musik" to 2562, "dingata" to 2576,
    )
    private val srLive = Regex("/([a-z0-9]+)-(?:flac|(?:aac|mp3)-[0-9]{2,3})")
    private val srHls = Regex("/lc/([a-z0-9]+)\\.m3u8")
    private val srDirect = Regex("/topsy/direkt/(?:srapi/)?([0-9]{1,5})(?:-hi|-lo)?\\.(?:mp3|aac)")
    private val srTime = Regex("/Date\\(([0-9]{13})\\)/")

    class Feed(val url: String, val parse: (String) -> List<PodioProgramme>)

    fun feed(url: String): Feed? {
        val stream = url.toHttpUrlOrNull() ?: return null
        val path = stream.encodedPath
        val sr = when (stream.host) {
            "edge1.sr.se", "edge2.sr.se", "live1.sr.se", "live2.sr.se" ->
                srLive.matchEntire(path)?.let { srChannels[it.groupValues[1]] }
            "ljud1-cdn.sr.se", "ljud2-cdn.sr.se" ->
                srHls.matchEntire(path)?.let { srChannels[it.groupValues[1]] }
            "sverigesradio.se", "www.sverigesradio.se" ->
                srDirect.matchEntire(path)?.let { it.groupValues[1].toInt() }
            else -> null
        }
        if (sr != null) return Feed("https://api.sr.se/api/v2/scheduledepisodes?channelid=$sr&format=json&pagination=false") {
            parseSr(it, sr)
        }
        if (stream.host == "stream-relay-geo.ntslive.net") {
            val channel = when (path) { "/stream" -> "1"; "/stream2" -> "2"; else -> return null }
            return Feed("https://www.nts.live/api/v2/live") { parseNts(it, channel) }
        }
        val bbc = service(url) ?: return null
        return Feed("https://rms.api.bbc.co.uk/v2/experience/inline/schedules/$bbc") { parse(it, bbc) }
    }

    fun service(url: String): String? {
        val stream = url.toHttpUrlOrNull() ?: return null
        val path = stream.pathSegments
        val name = when {
            stream.host == "a.files.bbci.co.uk" && "simulcast" in path -> path.last().removeSuffix(".m3u8")
            stream.host in setOf("as-hls-ww-live.akamaized.net", "as-hls-uk-live.akamaized.net") ->
                path.firstOrNull { it.endsWith(".isml") }?.removeSuffix(".isml")
            else -> null
        }
        return name?.takeIf(key::matches)
    }

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
    private fun JsonObject.instant(key: String) = runCatching { Instant.parse(text(key)).toEpochMilli() }.getOrNull()
    private fun programme(title: String, start: Long?, end: Long?): PodioProgramme? {
        if (title.isBlank() || start == null || end == null || end <= start) return null
        return PodioProgramme(title, start, end)
    }

    private fun parseSr(body: String, channel: Int): List<PodioProgramme> {
        fun JsonObject.time(key: String) = srTime.matchEntire(text(key))?.groupValues?.get(1)?.toLongOrNull()
        val root = Json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        return (root["schedule"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { row ->
            if ((row["channel"] as? JsonObject)?.text("id") != channel.toString()) return@mapNotNull null
            programme(row.text("title"), row.time("starttimeutc"), row.time("endtimeutc"))
        }.distinctBy { it.startMs }.sortedBy { it.startMs }
    }

    private fun parseNts(body: String, channel: String): List<PodioProgramme> {
        val root = Json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        val service = (root["results"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .firstOrNull { it.text("channel_name") == channel } ?: return emptyList()
        return listOf("now", "next", "next2").mapNotNull { slot ->
            val row = service[slot] as? JsonObject ?: return@mapNotNull null
            programme(row.text("broadcast_title"), row.instant("start_timestamp"), row.instant("end_timestamp"))
        }.distinctBy { it.startMs }.sortedBy { it.startMs }
    }

    fun parse(body: String, channel: String? = null): List<PodioProgramme> {
        val root = Json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        val groups = root["data"] as? JsonArray ?: return emptyList()
        return groups.filterIsInstance<JsonObject>().filter { it.text("id") == "schedule_items" }
            .flatMap { (it["data"] as? JsonArray).orEmpty() }.filterIsInstance<JsonObject>().mapNotNull { row ->
                if (row.text("type") != "broadcast_summary") return@mapNotNull null
                val id = row.text("service_id")
                if (channel != null && id.isNotEmpty() && id != channel) return@mapNotNull null
                programme((row["titles"] as? JsonObject)?.text("primary").orEmpty(), row.instant("start"), row.instant("end"))
            }.distinctBy { it.startMs }.sortedBy { it.startMs }
    }
}

fun hasPodioGuide(streamUrl: String): Boolean = BroadcastSchedules.feed(streamUrl) != null

/** The queue retains the episode during a radio session, even for a show the listener did not follow. */
fun PodioQueueState.resumable(saved: PodioSaved, playingId: String?): PodioQueueEntry? = current?.takeIf { entry ->
    val position = saved.progress[entry.id] ?: 0L
    entry.id == playingId || (position > 0L && entry.id !in saved.completedEpisodes &&
        !PodioPlaybackPolicy.isFinished(position, entry.episode.durationSeconds * 1000L))
}
