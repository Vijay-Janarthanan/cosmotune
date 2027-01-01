package com.cosmotune.lyrics

import com.cosmotune.music.data.lyrics.LyricLine
import kotlin.test.*

class LyricPracticeTest {
    private val lines = listOf(LyricLine(500, "தமிழ்"), LyricLine(3000, "हिन्दी"), LyricLine(5400, "மொழி"))
    @Test fun correctedTiming() {
        val selected = assertNotNull(LyricPractice.passage("song", lines, setOf(1, 0), 200, 9000, true))
        assertEquals(0L, selected.startMs)
        assertEquals(5600L, selected.endMs)
        assertNull(selected.seekTarget("next", 9000))
        assertNull(LyricPractice.passage("song", lines, setOf(0, 2), 0, 9000, false))
        assertNull(LyricPractice.passage("song", lines.map { it.copy(timeMs = 0) }, setOf(0), 0, 9000, false))
        assertEquals("Tamil\nLanguage", LyricPractice.subtitles(lines, listOf(LyricLine(500, "Tamil")), listOf(LyricLine(500, "Language")))?.first()?.text)
    }
}
