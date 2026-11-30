package com.cosmotune.music.data.lyrics

import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Remove these lyrics": the wrong copy is dropped, its source is not asked for that song again, and Undo lifts that. */
class LyricsBlocksTest {
    private val dir = Files.createTempDirectory("lyrics-blocks").toFile()
    private val file = dir.resolve("blocks.json")
    private val song = LyricsStore.Request("vid00000002", "Moon Road", "Test Artist", 200_000,
        order = listOf(LyricsSource.LRCLIB, LyricsSource.LRC_RED), sources = setOf(LyricsSource.LRCLIB, LyricsSource.LRC_RED))

    @BeforeTest fun setUp() { LyricsBlocks.reset(file); LyricsStore.reset(); LyricsStore.configure(null); OwnLyrics.reset() }
    @AfterTest fun tearDown() { LyricsBlocks.reset(); LyricsStore.reset(); OwnLyrics.reset(); dir.deleteRecursively() }

    @Test
    fun `a removed source is left out of the next lookup for that song only`() {
        assertEquals(listOf(LyricsSource.LRCLIB, LyricsSource.LRC_RED), song.asked)
        LyricsBlocks.removeShown(song.videoId, LyricsSource.LRCLIB)
        assertEquals(listOf(LyricsSource.LRC_RED), song.asked)
        assertEquals(listOf(LyricsSource.LRCLIB, LyricsSource.LRC_RED), song.copy(videoId = "other0000001").asked)
    }

    @Test
    fun `the lookup falls to the next source and does not hand the removed copy back`() = kotlinx.coroutines.runBlocking {
        val seen = mutableListOf<List<LyricsSource>>()
        LyricsStore.lookup = { request, _ -> seen += request.asked; null }
        LyricsBlocks.removeShown(song.videoId, LyricsSource.LRCLIB)
        LyricsStore.lyrics(song)
        assertEquals(listOf(listOf(LyricsSource.LRC_RED)), seen)
    }

    @Test
    fun `undo asks the source again`() {
        val undo = assertNotNull(LyricsBlocks.removeShown(song.videoId, LyricsSource.LRCLIB))
        undo()
        assertEquals(listOf(LyricsSource.LRCLIB, LyricsSource.LRC_RED), song.asked)
    }

    @Test
    fun `the block survives a restart`() {
        LyricsBlocks.removeShown(song.videoId, LyricsSource.LRC_RED)
        LyricsBlocks.reset(file)
        assertEquals(setOf(LyricsSource.LRC_RED), LyricsBlocks.blocked(song.videoId))
    }

    @Test
    fun `removing the listener's own lyrics deletes them and undo saves them again`() {
        val lines = listOf(LyricLine(1_000, "one"), LyricLine(3_000, "two"))
        OwnLyrics.reset(dir.resolve("own"))
        OwnLyrics.save(song.videoId, lines, from = "LRCLIB")
        val undo = assertNotNull(LyricsBlocks.removeShown(song.videoId, LyricsSource.OWN))
        assertNull(OwnLyrics.lines(song.videoId))
        assertTrue(LyricsBlocks.blocked(song.videoId).isEmpty())
        undo()
        assertEquals(lines, OwnLyrics.lines(song.videoId))
    }

    @Test
    fun `nothing shown means nothing removed`() {
        assertNull(LyricsBlocks.removeShown(song.videoId, null))
        assertNull(LyricsBlocks.removeShown("", LyricsSource.LRCLIB))
    }
}
