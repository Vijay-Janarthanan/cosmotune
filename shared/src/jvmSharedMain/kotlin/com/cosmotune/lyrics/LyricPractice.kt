package com.cosmotune.lyrics

import com.cosmotune.music.data.lyrics.LyricLine
import com.cosmotune.settings.AbLoop

/** Indices refer to the displayed (possibly locally corrected) lyric sheet. */
object LyricPractice {
    fun passage(song: String, lines: List<LyricLine>, picks: Set<Int>, offset: Int,
                durationMs: Long, leadIn: Boolean): AbLoop? {
        if (!SungFraction.isSynced(lines) || picks.isEmpty() || durationMs <= 0) return null
        val indices = picks.sorted()
        if (indices.any { it !in lines.indices || lines[it].text.isBlank() || lines[it].timeMs < 0 }) return null
        if (indices.any { lines[it].timeMs == 0L && it > 0 }) return null
        if (indices.zipWithNext().any { (a, b) ->
            lines[a].timeMs >= lines[b].timeMs || (a + 1 until b).any { lines[it].text.isNotBlank() }
        }) return null
        val first = lines[indices.first()]
        val last = lines[indices.last()]
        val following = lines.getOrNull(indices.last() + 1)?.timeMs
        if (following != null && following <= last.timeMs) return null
        val end = (last.sungUntilMs ?: last.words.lastOrNull()?.endMs ?: following)
            ?.takeIf { it > last.timeMs }?.let { (it + offset).coerceAtMost(durationMs) }
            ?: if (following == null) minOf(last.timeMs + offset + SungFraction.LAST_LINE_MS, durationMs) else return null
        val start = (first.timeMs + offset - if (leadIn) 1_500 else 0).coerceAtLeast(0)
        if (end <= start || last.timeMs + offset >= end) return null
        // Leave the 100 ms loop poll room to seek before a final line can advance the queue.
        val safeEnd = minOf(end, durationMs - 250)
        if (safeEnd <= start || last.timeMs + offset >= safeEnd) return null
        return AbLoop.of(song, start, safeEnd)
    }

    fun subtitles(lines: List<LyricLine>, pronunciation: List<LyricLine>?, meaning: List<LyricLine>?): List<LyricLine>? {
        if (pronunciation == null) return meaning
        if (meaning == null) return pronunciation
        return lines.mapIndexed { index, original ->
            val words = listOfNotNull(pronunciation.getOrNull(index)?.text, meaning.getOrNull(index)?.text)
                .filter { it.isNotBlank() && it != original.text }.distinct().joinToString("\n")
            LyricLine(original.timeMs, words, timingSource = original)
        }
    }
}
