package com.cosmotune.music.data.lyrics

import com.cosmotune.lyrics.RecordingMatch
import com.cosmotune.lyrics.lrcOffsetMs
import com.cosmotune.lyrics.withLrcOffset
import com.cosmotune.music.data.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import kotlin.math.abs

/**
 * Lyrics from LRCLIB — a free, key-less, community lyrics database.
 *
 * Two calls: an exact `get` keyed on artist + title + duration, and a fuzzy
 * `search` when that misses (YouTube Music titles carry "(From ...)" and
 * "| Official Video" noise that the exact endpoint won't match). Results are
 * line-synced `[mm:ss.xx]` LRC; where LRCLIB also has word timing (its `lyricsfile`
 * field, see [Lyricsfile]) that is read instead, so the words light up as they are sung.
 */
object LrcLib {

    private const val BASE = "https://lrclib.net/api"
    private const val AGENT = "${com.cosmotune.CosmoConfig.APP_NAME} (${com.cosmotune.CosmoConfig.PROJECT_URL})"

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Synced lyrics for a track, or null when nothing usable is published. [credits] are more names the song is credited to
     * (an upload's piped credits), any of which may be the artist LRCLIB files it under. When LRCLIB has the song only at
     * another length (a video's intro, another edit), its words come back untimed ([untimed]): its timing would run out of
     * step with what is playing. That is the only untimed answer LRCLIB gives, which is how the player knows to say why.
     */
    suspend fun lyrics(title: String, artist: String, durationMs: Long, credits: List<String> = emptyList()): List<LyricLine>? =
        withContext(Dispatchers.IO) {
            val cleanTitle = title.clean()
            val cleanArtist = artist.clean()
            val seconds = (durationMs / 1000).toInt()

            val exact = runCatching { exactMatch(cleanTitle, cleanArtist, seconds) }.getOrNull()
            val hit = exact?.takeIf { it.timed } ?: run {
                val byArtist = runCatching { bestSearchHit(cleanTitle, cleanArtist, seconds, credits) }.getOrNull()
                // The uploader may not be who the song is filed under: ask for the name alone before settling for less.
                if (byArtist?.timed == true) return@run byArtist
                val byName = runCatching { bestSearchHit(cleanTitle, null, seconds, credits, cleanArtist) }.getOrNull()
                byName?.takeIf { it.timed } ?: exact ?: byArtist ?: byName
            }
            when {
                hit == null -> null
                hit.timed -> parseLrc(hit.text).takeIf { it.isNotEmpty() }
                else -> untimed(hit.text).takeIf { lines -> lines.any { !it.isGap } }
            }
        }

    /** One answer to a typed lyrics search: whose song it says it is, and its lines (timed when [synced]). */
    data class Found(
        val title: String,
        val artist: String,
        val album: String?,
        val durationMs: Long,
        val synced: Boolean,
        val lines: List<LyricLine>,
    )

    /**
     * What LRCLIB has for words the listener typed (a title, an artist, a line of the song), timed hits first. For the player's
     * "Search for lyrics", when no provider found the right lyrics by itself. Empty when nothing matches or the request failed.
     */
    suspend fun search(query: String): List<Found> = withContext(Dispatchers.IO) {
        val words = query.trim()
        if (words.length < 2) return@withContext emptyList()
        val url = "$BASE/search".toHttpUrl().newBuilder().addQueryParameter("q", words).build()
        runCatching { get(url.toString())?.let(::parseSearch) }.getOrNull().orEmpty()
    }

    /** The hits in a `search` answer that have any lyrics, timed ones first, each parsed into lines. */
    internal fun parseSearch(body: String): List<Found> {
        val hits = json.parseToJsonElement(body) as? JsonArray ?: return emptyList()
        return hits.mapNotNull { element ->
            val hit = element as? JsonObject ?: return@mapNotNull null
            fun text(key: String) = hit[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val synced = (text("lyricsfile")?.let(::parseLyricsfile) ?: text("syncedLyrics")?.let(::parseLrc))?.takeIf { lines -> lines.count { !it.isGap } >= 2 }
            val plain = text("plainLyrics")?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.map { LyricLine(0L, it) }
                ?.takeIf { it.size >= 2 }
            val lines = synced ?: plain ?: return@mapNotNull null
            Found(
                title = text("trackName") ?: return@mapNotNull null,
                artist = text("artistName").orEmpty(),
                album = text("albumName"),
                durationMs = hit["duration"]?.jsonPrimitive?.doubleOrNull?.takeIf(Double::isFinite)?.times(1_000)?.toLong() ?: 0L,
                synced = synced != null,
                lines = lines,
            )
        }.sortedByDescending { it.synced }
    }

    /** A hit's lyrics: the synced LRC when [timed], else the words alone (plain text, or LRC whose timing is not this song's). */
    data class Hit(val text: String, val timed: Boolean)

    private fun exactMatch(title: String, artist: String, seconds: Int): Hit? {
        val url = "$BASE/get".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", title)
            .addQueryParameter("artist_name", artist)
            .addQueryParameter("duration", seconds.toString())
            .build()
        val body = get(url.toString()) ?: return null
        val hit = json.parseToJsonElement(body) as? JsonObject ?: return null
        return bestHit(listOf(hit), title, artist, seconds * 1_000L)
    }

    /**
     * Fuzzy fallback. Prefers whichever hit is closest in length to what we're
     * actually playing — same song, different edit, would drift otherwise.
     * [artist] null searches by the name alone; [wanted] is then the artist to match.
     */
    private fun bestSearchHit(title: String, artist: String?, seconds: Int, credits: List<String>, wanted: String = artist.orEmpty()): Hit? {
        val url = "$BASE/search".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", title)
            .apply { if (artist != null) addQueryParameter("artist_name", artist) }
            .build()
        val body = get(url.toString()) ?: return null
        val hits = json.parseToJsonElement(body) as? JsonArray ?: return null
        return bestHit(hits.mapNotNull { it as? JsonObject }, title, wanted, seconds * 1_000L, credits)
    }

    /**
     * The closest-length hit that is this recording, with its timing; failing that, the closest one that is the same song and
     * artist at another length, with its words only. Null when no hit is the song.
     */
    internal fun bestHit(hits: List<JsonObject>, title: String, artist: String, durationMs: Long, credits: List<String> = emptyList()): Hit? {
        fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        fun JsonObject.seconds() = this["duration"]?.jsonPrimitive?.doubleOrNull?.takeIf(Double::isFinite)
        fun JsonObject.verdict() = RecordingMatch.judge(title, artist, durationMs, text("trackName"), text("artistName"),
            seconds()?.times(1_000)?.toLong(), credits)
        fun JsonObject.gap() = abs((seconds() ?: 0.0) * 1_000 - durationMs)
        // Word timing (the Lyricsfile, as enhanced LRC) is preferred; a record that has only it still counts as timed.
        fun JsonObject.timedText() = text("lyricsfile")?.let(Lyricsfile::toEnhancedLrc) ?: text("syncedLyrics")
        hits.filter { it.timedText() != null && it.verdict() == RecordingMatch.Verdict.SAME }
            .minByOrNull { it.gap() }?.let { return Hit(it.timedText()!!, timed = true) }
        return hits.filter { (it.text("plainLyrics") ?: it.timedText()) != null && it.verdict() == RecordingMatch.Verdict.OTHER_LENGTH }
            .minByOrNull { it.gap() }?.let { Hit(it.text("plainLyrics") ?: it.timedText()!!, timed = false) }
    }

    /** The lines of a Lyricsfile (LRCLIB's word-synced `lyricsfile` field), word-timed; null when it is not a usable one. */
    internal fun parseLyricsfile(yaml: String): List<LyricLine>? =
        Lyricsfile.toEnhancedLrc(yaml)?.let(::parseLrc)?.takeIf { lines -> lines.any { !it.isGap } }

    /**
     * Words without timing: LRC's lines with their stamps taken off (the breaks between them dropped), or plain text line for
     * line with one empty line kept between verses. Every line at zero, so the player shows them still and never scrolls them.
     */
    internal fun untimed(text: String): List<LyricLine> {
        if (STAMP.containsMatchIn(text)) return parseLrc(text).filter { !it.isGap }.map { LyricLine(0L, it.text) }
        val rows = text.lines().map { it.trim() }
        return rows.filterIndexed { i, row -> row.isNotEmpty() || (i > 0 && rows[i - 1].isNotEmpty()) }
            .dropWhile { it.isEmpty() }.dropLastWhile { it.isEmpty() }.map { LyricLine(0L, it) }
    }

    private fun get(url: String): String? {
        val request = Request.Builder().url(url).header("User-Agent", AGENT).build()
        Http.client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            return response.body?.string()
        }
    }

    /**
     * `[mm:ss.xx] words`. Metadata tags carry no timestamp and fall out on
     * their own. A stamp with no words marks an instrumental break; those are
     * kept, but only where the silence is long enough to be worth showing —
     * otherwise the line would blink out between two sung phrases. A stamp
     * with nothing after it closes the final line, so it always survives.
     */
    fun parseLrc(lrc: String): List<LyricLine> {
        val offset = lrcOffsetMs(lrc)
        val all = lrc.lineSequence().flatMap { line ->
            // Repeated timestamps repeat the chorus; they are not lyric text.
            val marks = STAMP.findAll(line).takeWhile { match ->
                line.substring(0, match.range.first).replace(STAMP, "").isBlank()
            }.toList()
            if (marks.isEmpty()) return@flatMap emptySequence()
            val body = line.substring(marks.last().range.last + 1)
            // Detect the RTL marker that was written by [toEnhancedLrc].
            val (alignedText, alignment) = stripAlignmentMarker(body)
            val (text, singer) = splitLrcVocalPrefix(alignedText, WORD_STAMP)
            val originalTime = msOf(marks.first())
            marks.asSequence().map { match -> LyricLine(
                timeMs = originalTime,
                // Stripped rather than rebuilt from the runs below: the spacing
                // and punctuation between two words belong to the line, and
                // re-joining the words with single spaces would quietly rewrite
                // a line that never had them.
                text = text.replace(WORD_STAMP, "").trim(),
                words = parseWordRuns(text),
                alignment = alignment,
            ).withLrcOffset(originalTime - msOf(match)).withLrcOffset(offset) to singer }
        }.sortedBy { it.first.timeMs }.toList().withLrcVocalAlignments()

        val kept = all.filterIndexed { index, line ->
            if (!line.isGap) return@filterIndexed true
            // A trailing stamp closes off the last line — that's the outro.
            val next = all.getOrNull(index + 1) ?: return@filterIndexed true
            next.timeMs - line.timeMs >= MIN_GAP_MS
        }

        // Nothing stands for the intro — LRC files start at the first sung
        // word — so give the run-up its own break when it's long enough.
        val first = kept.firstOrNull() ?: return kept
        val withIntro = if (!first.isGap && first.timeMs >= MIN_GAP_MS) {
            listOf(LyricLine(0L, "")) + kept
        } else {
            kept
        }
        return withIntro.withExplicitLrcBackgrounds(lrc)
    }

    /** Prefer the native A2 reader for embedded Cosmotune tags, then try other lyric formats. */
    fun parseEmbedded(raw: String): List<LyricLine>? = parseLrc(raw).takeIf { lines -> lines.any { !it.isGap } }
        ?: ProviderLyrics.parse(raw)

    /**
     * Strip the alignment marker written by [toEnhancedLrc] and return the
     * clean body along with the recovered alignment.
     *
     * The marker is `<R>` — a word-stamp-looking token that never appears in
     * genuine A2 output (word stamps use `<mm:ss.xx>`, not bare `<R>`). It sits
     * at the very start of the body, before the first real stamp.
     */
    private fun stripAlignmentMarker(body: String): Pair<String, LyricAlignment> {
        if (body.startsWith(ALIGNMENT_MARKER)) {
            return body.substringAfter(ALIGNMENT_MARKER) to LyricAlignment.End
        }
        return body to LyricAlignment.Start
    }

    private const val ALIGNMENT_MARKER = "<R>"

    /**
     * YouTube Music titles are noisy — "(From "Raees")", "| Official Video",
     * "(Lyrical)" — and LRCLIB matches on the plain song name.
     */
    private fun String.clean(): String = forLyricsSearch()
        .replace(NOISE, " ")
        .substringBefore(" | ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifBlank { this }

    /**
     * The `<mm:ss.xx>` runs of an "enhanced" A2 line, as words.
     *
     * Each run ends where the next one starts, which is why a line written by
     * [toEnhancedLrc] closes with a bare stamp: that last one names no word, it
     * just states where the previous one stopped. A run with no text is
     * therefore a terminator rather than a word, here and in the files other
     * A2 writers produce.
     *
     * Empty for a plain line, which is what keeps [LyricLine.isWordSynced]
     * honest — a line-synced source stays line-synced through this.
     */
    private fun parseWordRuns(body: String): List<LyricWord> {
        val marks = WORD_STAMP.findAll(body).toList()
        if (marks.isEmpty()) return emptyList()
        val runs = marks.mapIndexed { index, mark ->
            val until = marks.getOrNull(index + 1)?.range?.first ?: body.length
            msOf(mark) to body.substring(mark.range.last + 1, until)
        }
        // The next run's stamp is this one's end — including when that run is
        // the closing terminator, which is the only thing that gives the last
        // word of a line an end at all. A run with no space after it is one
        // syllable of a word that carries on, which is how [toEnhancedLrc]
        // writes a word whose syllables were timed apart.
        return wordsFromRuns(
            runs.mapIndexed { index, (startMs, text) ->
                TimedRun(startMs, runs.getOrNull(index + 1)?.first ?: startMs, text)
            },
        )
    }

    private fun msOf(mark: MatchResult): Long {
        val (minutes, seconds, fraction) = mark.destructured
        val fractionMs = when (fraction.length) {
            1 -> fraction.toLong() * 100
            2 -> fraction.toLong() * 10
            3 -> fraction.toLong()
            else -> 0L
        }
        return minutes.toLong() * 60_000 + seconds.toLong() * 1_000 + fractionMs
    }

    private val STAMP = Regex("""\[(\d{1,3}):([0-5]\d)(?:[.:](\d{1,3}))?]""")
    private val WORD_STAMP = Regex("""<(\d{1,3}):([0-5]\d)(?:[.:](\d{1,3}))?>""")
    private val NOISE = Regex(
        """[(\[]\s*(?:from|feat\.?|official|lyrical|video|audio)\b[^)\]]*[)\]]|""" +
            """\b(?:official (?:video|audio|music video)|lyrical|full song|4k video)\b""",
        RegexOption.IGNORE_CASE,
    )
}
