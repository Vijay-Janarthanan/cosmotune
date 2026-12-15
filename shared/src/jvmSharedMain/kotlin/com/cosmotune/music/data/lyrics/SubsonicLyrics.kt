package com.cosmotune.music.data.lyrics

import com.cosmotune.music.data.subsonic.SubsonicClient
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Lyrics stored on the listener's own OpenSubsonic server (`getLyricsBySongId`, its songLyrics extension), for that server's
 * songs. Asked with `enhanced=true`, a server that holds word timing answers `cueLine`s, read here into words and their
 * syllables; others answer timed or plain lines.
 */
object SubsonicLyrics {
    /** The lines for a `subsonic:` song from the server it belongs to, or null when there is no such server or no lyrics. */
    suspend fun lyrics(videoId: String): List<LyricLine>? {
        val (client, id) = SubsonicClient.owning(videoId) ?: return null
        return try {
            parse(client.lyricsObject(id))
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
    }

    /** The main lyrics in a `getLyricsBySongId` answer: timed ones before plain ones; translations and the like left out. */
    fun parse(body: JsonObject): List<LyricLine>? {
        val tracks = (body["lyricsList"] as? JsonObject)?.get("structuredLyrics") as? JsonArray ?: return null
        val main = tracks.mapNotNull { it as? JsonObject }
            .filter { (it["kind"]?.jsonPrimitive?.contentOrNull ?: "main") == "main" }
            .sortedByDescending { it["synced"]?.jsonPrimitive?.booleanOrNull == true }
            .firstOrNull() ?: return null
        val synced = main["synced"]?.jsonPrimitive?.booleanOrNull == true
        val offset = main["offset"]?.jsonPrimitive?.longOrNull ?: 0L
        fun at(ms: Long?) = if (synced && ms != null) (ms - offset).coerceAtLeast(0L) else 0L
        val cues = (main["cueLine"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .associateBy { it["start"]?.jsonPrimitive?.longOrNull }
        val lines = (main["line"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { line ->
            val start = line["start"]?.jsonPrimitive?.longOrNull
            val cueLine = if (synced) cues[start] else null
            val text = cueLine?.get("value")?.jsonPrimitive?.contentOrNull ?: line["value"]?.jsonPrimitive?.contentOrNull.orEmpty()
            LyricLine(at(start), text, words = cueLine?.let { words(it, ::at) }.orEmpty())
        }
        return lines.takeIf { it.isNotEmpty() }
    }

    /** A cue line's cues as words: the cues between two spaces make one word, each cue a syllable of it when there are several. */
    private fun words(cueLine: JsonObject, at: (Long?) -> Long): List<LyricWord> {
        val cues = (cueLine["cue"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { cue ->
            val value = cue["value"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            Triple(at(cue["start"]?.jsonPrimitive?.longOrNull), at(cue["end"]?.jsonPrimitive?.longOrNull), value)
        }
        val words = mutableListOf<LyricWord>()
        var group = mutableListOf<Triple<Long, Long, String>>()
        fun close() {
            if (group.isEmpty()) return
            val text = group.joinToString("") { it.third }
            var char = 0
            val syllables = if (group.size < 2) emptyList() else group.map { (start, end, value) ->
                LyricSyllable(start, end, char, char + value.length).also { char += value.length }
            }
            words += LyricWord(group.first().first, group.last().second, text, syllables)
            group = mutableListOf()
        }
        for (cue in cues) {
            if (cue.third.isBlank()) close() else group += cue
        }
        close()
        return words
    }
}
