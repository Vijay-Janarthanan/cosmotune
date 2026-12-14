package com.cosmotune.podio.ui

import com.cosmotune.podio.PodioPlaybackPolicy
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The sections of Podio: Home (the podcasts), Radio, the Globe, Shows (what you follow) and Saved (downloads and recordings). The
 * desktop sidebar carries all five; the phone's dock carries four, the Globe opening full screen from the Radio page.
 */
internal enum class PodioSection(val label: String) { PODCASTS("Home"), RADIO("Radio"), GLOBE("Globe"), FOLLOWING("Shows"), DOWNLOADS("Saved") }

/**
 * The words and numbers Podio's pages print, kept apart from the composables so they can be tested: clocks, durations, publication
 * dates, an episode's one-line metadata and the text of a show note.
 */
internal object PodioFormat {
    /** A playhead: "4:05", or "1:02:09" from an hour on. */
    fun clock(ms: Long): String {
        val total = ms.coerceAtLeast(0) / 1000
        val hours = total / 3600
        val minutes = total / 60 % 60
        val seconds = (total % 60).toString().padStart(2, '0')
        return if (hours > 0) "$hours:${minutes.toString().padStart(2, '0')}:$seconds" else "$minutes:$seconds"
    }

    /** A file's size: "820 KB", "4.2 MB"; empty for nothing. */
    fun size(bytes: Long): String = when {
        bytes <= 0 -> ""
        bytes < 1_000_000 -> "${(bytes / 1000).coerceAtLeast(1)} KB"
        else -> String.format(Locale.ROOT, "%.1f MB", bytes / 1_000_000.0)
    }

    /** An episode's length in words: "45 min", "1 h 5 min", "2 h"; empty when it is not known. */
    fun duration(seconds: Long): String = when {
        seconds <= 0 -> ""
        seconds < 3600 -> "${(seconds / 60).coerceAtLeast(1)} min"
        seconds % 3600 / 60 == 0L -> "${seconds / 3600} h"
        else -> "${seconds / 3600} h ${seconds % 3600 / 60} min"
    }

    /** What is left of a started episode: "12 min left". */
    fun remaining(positionMs: Long, durationMs: Long): String {
        if (durationMs <= 0 || positionMs <= 0 || positionMs >= durationMs) return ""
        return "${((durationMs - positionMs) / 60_000).coerceAtLeast(1)} min left"
    }

    /**
     * A feed's publication date, short: "12 Oct" this year, "12 Oct 2019" before. RSS writes RFC 822/1123 dates, Atom and
     * YouTube write ISO 8601; anything else (a relative "3 days ago") is shown as the feed gives it, cut to 25 characters.
     */
    fun date(published: String, today: LocalDate = LocalDate.now(), locale: Locale = Locale.getDefault()): String {
        val text = published.trim()
        if (text.isEmpty()) return ""
        val day = parseDate(text) ?: return text.take(25)
        val pattern = if (day.year == today.year) "d MMM" else "d MMM yyyy"
        return DateTimeFormatter.ofPattern(pattern, locale).format(day)
    }

    private fun parseDate(text: String): LocalDate? = parseInstant(text)?.atZone(java.time.ZoneOffset.UTC)?.toLocalDate()

    private fun parseInstant(text: String): java.time.Instant? =
        runCatching { ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull()
            // A zone name RFC 1123 does not know ("EST", "PDT") is read as UTC: the day is what matters here.
            ?: runCatching { ZonedDateTime.parse(text.replace(Regex("\\s+[A-Z]{3,4}$"), " +0000"), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()
            ?: runCatching { LocalDate.parse(text.take(10)).atStartOfDay(java.time.ZoneOffset.UTC).toInstant() }.getOrNull()

    /** When an episode was published, in epoch milliseconds, for putting the newest first; null when the feed's date is unreadable. */
    /** When an episode came out, in the listener's own time: "12 Oct 2026, 14:05"; null when the feed gives no time of day. */
    fun releasedAt(published: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), locale: Locale = Locale.getDefault()): String? {
        val text = published.trim()
        // A bare date ("2026-10-12") names no time.
        if (text.length <= 10) return null
        val instant = parseInstant(text) ?: return null
        return DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", locale).format(instant.atZone(zone))
    }

    fun publishedAt(published: String): Long? = published.trim().takeIf(String::isNotEmpty)?.let(::parseInstant)?.toEpochMilli()

    /** How far the playhead is through a started (and not finished) episode, 0..1; 0 when nothing is known. */
    fun progressFraction(completed: Boolean, positionMs: Long, durationMs: Long): Float = when {
        completed || durationMs <= 0 || positionMs <= 0 -> 0f
        PodioPlaybackPolicy.isFinished(positionMs, durationMs) -> 0f
        else -> (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    }

    /** An episode's one line under its title: "12 Oct, 45 min, Resume at 12:03, Downloaded", the blanks left out. */
    fun episodeMeta(vararg parts: String): String = parts.map(String::trim).filter(String::isNotEmpty).joinToString(", ")

    /** A station's line under its name: the place, the language and the stream ("Chennai, India, Tamil, MP3 128 kbps"). */
    fun stationMeta(place: String, language: String, codec: String, bitrate: Int): String =
        episodeMeta(place, language.replaceFirstChar { it.uppercase() }, episodeMeta(codec, if (bitrate > 0) "$bitrate kbps" else "").replace(", ", " "))

    /** A show note as plain text: tags out, paragraphs and line breaks kept as new lines, the common entities decoded. */
    fun plainText(html: String, limit: Int = 4000): String {
        val text = html.take(limit * 4)
            .replace(Regex("(?i)<\\s*br\\s*/?>"), "\n")
            .replace(Regex("(?i)</\\s*(p|div|li|h[1-6])\\s*>"), "\n")
            .replace(Regex("<[^>]*>"), "")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'").replace("&#8217;", "’").replace("&#8211;", "–")
        return text.lines().map { it.replace(Regex("[ \\t]+"), " ").trim() }
            .fold(mutableListOf<String>()) { kept, line -> if (line.isNotEmpty() || kept.lastOrNull()?.isNotEmpty() == true) kept += line; kept }
            .joinToString("\n").trim().take(limit)
    }

    /**
     * The section a desktop sidebar row stands for: [tab] is its name. The older names still land on their pages: "Podcasts" is Home,
     * "Following", "Library" and "Episodes" (and the old [saved] rows) are Shows, "Downloads" is Saved.
     */
    fun section(tab: String, saved: Boolean): PodioSection = when {
        saved || tab == "Following" || tab == "Library" || tab == "Episodes" -> PodioSection.FOLLOWING
        tab == "Downloads" -> PodioSection.DOWNLOADS
        else -> PodioSection.entries.firstOrNull { it.label == tab } ?: PodioSection.PODCASTS
    }

    /** An episode's state in its row: "18 min left" (or "Resume at 1:25" with no length known), "Played", or "New" when untouched. */
    fun heard(completed: Boolean, positionMs: Long, durationMs: Long): String = when {
        completed || positionMs > 0 && PodioPlaybackPolicy.isFinished(positionMs, durationMs) -> "Played"
        positionMs <= 0 -> ""
        durationMs > 0 -> remaining(positionMs, durationMs)
        else -> "Resume at ${clock(positionMs)}"
    }

    /**
     * Where the stations sheet settles when a drag ends: the anchor nearest [height], unless the drag was a fling of more than
     * 1,200 px/s, which goes on to the next anchor up (a negative [velocity]) or down. [anchors] are heights in pixels.
     */
    fun snap(height: Float, velocity: Float, anchors: List<Float>): Float {
        val sorted = anchors.sorted()
        if (sorted.isEmpty()) return height
        if (velocity < -FLING) return sorted.firstOrNull { it > height + 1f } ?: sorted.last()
        if (velocity > FLING) return sorted.lastOrNull { it < height - 1f } ?: sorted.first()
        return sorted.minBy { kotlin.math.abs(it - height) }
    }

    private const val FLING = 1200f

    /** "just now", "8 min ago", "3 h ago", "2 days ago": how long ago [thenMs] was, for "Checked 8 min ago". */
    fun ago(thenMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val minutes = (nowMs - thenMs).coerceAtLeast(0) / 60_000
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            minutes < 48 * 60 -> "${minutes / 60} h ago"
            else -> "${minutes / (24 * 60)} days ago"
        }
    }

    /**
     * [items] grouped by the day [at] gives each, in their order: "Today", "Yesterday", "Monday 9 Nov" this year, "9 Nov 2025"
     * before, and "Earlier" for those without a readable date.
     */
    fun <T> byDay(items: List<T>, today: LocalDate = LocalDate.now(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault(), at: (T) -> Long?): List<Pair<String, List<T>>> =
        items.groupBy { item ->
            val day = at(item)?.let { java.time.Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            when {
                day == null -> "Earlier"
                day == today -> "Today"
                day == today.minusDays(1) -> "Yesterday"
                day.year == today.year -> DateTimeFormatter.ofPattern("EEEE d MMM", Locale.ENGLISH).format(day)
                else -> DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).format(day)
            }
        }.toList()

    /** The chapter playing at [positionMs] (the last that started by then), or -1 before the first. */
    fun chapterAt(chapters: List<com.cosmotune.podio.PodcastChapter>, positionMs: Long): Int = chapters.indexOfLast { it.startMs <= positionMs }

    /**
     * Where "previous chapter" goes from [positionMs]: the start of the chapter playing, or the one before it within its first three
     * seconds (as a music player's previous button does).
     */
    fun previousChapterStart(chapters: List<com.cosmotune.podio.PodcastChapter>, positionMs: Long): Long {
        val index = chapterAt(chapters, positionMs)
        if (index < 0) return 0
        val start = chapters[index].startMs
        return if (positionMs - start > 3_000 || index == 0) start else chapters[index - 1].startMs
    }

    /** "1×", "1.25×", "0.75×": a speed as the chip prints it. */
    fun speed(rate: Float): String {
        val rounded = Math.round(rate * 100) / 100f
        return if (rounded % 1f == 0f) "${rounded.toInt()}×" else rounded.toString().trimEnd('0') + "×"
    }

    /** The speeds the speed menu offers. */
    val SPEEDS = listOf(0.75f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
}
