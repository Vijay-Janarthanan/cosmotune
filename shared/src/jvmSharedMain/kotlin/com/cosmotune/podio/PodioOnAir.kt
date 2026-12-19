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
data class PodioProgramme(val title: String, val startMs: Long, val endMs: Long) {
    fun timeRange(zone: ZoneId = ZoneId.systemDefault()): String =
        "${clock(startMs, zone)} – ${clock(endMs, zone)}"

    fun until(zone: ZoneId = ZoneId.systemDefault()): String = "Until " + clock(endMs, zone)

    private fun clock(ms: Long, zone: ZoneId) = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ms).atZone(zone))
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

    fun parse(body: String): List<PodioProgramme> {
        fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        fun JsonObject.instant(key: String) = runCatching { Instant.parse(text(key)).toEpochMilli() }.getOrNull()
        val root = Json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
        val groups = root["data"] as? JsonArray ?: return emptyList()
        return groups.filterIsInstance<JsonObject>().filter { it.text("id") == "schedule_items" }
            .flatMap { (it["data"] as? JsonArray).orEmpty() }.filterIsInstance<JsonObject>().mapNotNull { row ->
                if (row.text("type") != "broadcast_summary") return@mapNotNull null
                val title = (row["titles"] as? JsonObject)?.text("primary")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val start = row.instant("start") ?: return@mapNotNull null
                val end = row.instant("end") ?: return@mapNotNull null
                if (end <= start) null else PodioProgramme(title, start, end)
            }.distinctBy { it.startMs }.sortedBy { it.startMs }
    }
}

/** The queue retains the episode during a radio session, even for a show the listener did not follow. */
fun PodioQueueState.resumable(saved: PodioSaved, playingId: String?): PodioQueueEntry? = current?.takeIf { entry ->
    val position = saved.progress[entry.id] ?: 0L
    entry.id == playingId || (position > 0L && entry.id !in saved.completedEpisodes &&
        !PodioPlaybackPolicy.isFinished(position, entry.episode.durationSeconds * 1000L))
}
