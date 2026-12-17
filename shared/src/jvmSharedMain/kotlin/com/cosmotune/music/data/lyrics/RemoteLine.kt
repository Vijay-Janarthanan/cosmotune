package com.cosmotune.music.data.lyrics

/** Send a single visible line, never the lyric sheet or its lookup URL. */
fun remoteLine(lines: List<LyricLine>?, positionMs: Long, offsetMs: Int): String? {
    if (lines.isNullOrEmpty() || lines.last().timeMs <= 0L) return null
    val at = positionMs - offsetMs
    val line = lines.lastOrNull { it.timeMs <= at } ?: return null
    if (line.sungUntilMs?.let { at > it + 500L } == true) return null
    return line.text.trim().takeIf { it.isNotEmpty() }?.take(500)
}

private val publicVideoId = Regex("[a-zA-Z0-9_-]{11}")

/** Disallow local media ids, provider keys, filenames and private stream links. */
fun publicHandoffId(id: String?): String? = id?.takeIf(publicVideoId::matches)
