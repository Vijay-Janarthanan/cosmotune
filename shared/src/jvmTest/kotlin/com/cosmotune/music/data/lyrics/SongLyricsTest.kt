package com.cosmotune.music.data.lyrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SongLyricsTest {
    @Test fun linesAreOnlyEverGivenForTheSongTheyBelongTo() {
        val held = SongLyrics()
        val lines = listOf(LyricLine(0, "One"), LyricLine(1000, "Two"))
        held.set("a", lines)
        assertEquals(lines, held.forSong("a"))
        assertNull(held.forSong("b"))
        held.clear()
        assertNull(held.forSong("a"))
    }
}
