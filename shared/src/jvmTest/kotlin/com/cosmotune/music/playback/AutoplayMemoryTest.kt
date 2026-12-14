package com.cosmotune.music.playback

import com.cosmotune.music.data.model.QueueTier
import com.cosmotune.music.data.model.Song
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

class AutoplayMemoryTest {
    private fun song(id: String, title: String = "Title $id") = Song(id, title, "artist $id", null, queueTier = QueueTier.CONTEXT)
    private val station = (1..6).map { song("s$it") }

    @Test fun theSameSongBringsNewSongsTheNextTime() = runBlocking<Unit> {
        val memory = AutoplayMemory()
        suspend fun start() = AutoplayStation({ Result.success(station) }, memory = { memory })
            .next(listOf(song("chosen")), 0, listOf(song("chosen")), 3).getOrThrow().map { it.videoId }
        assertEquals(listOf("s1", "s2", "s3"), start())
        assertEquals(listOf("s4", "s5", "s6"), start())
        assertEquals(listOf("s1", "s2", "s3"), start(), "all offered: the oldest come round again, and the queue still fills")
    }

    @Test fun whatWasJustPlayedComesLast() {
        val memory = AutoplayMemory()
        memory.played(song("s1"))
        memory.offered(listOf(song("s2")))
        assertEquals(listOf("s3", "s4", "s5", "s6", "s2", "s1"), memory.order(station).map { it.videoId })
    }

    @Test fun aSongAndItsVideoAreOne() {
        val memory = AutoplayMemory()
        memory.offered(listOf(Song("audio", "Morning", "Someone", null)))
        val video = Song("video", "Morning (Official Video)", "Someone", null)
        assertEquals(listOf("s1", "video"), memory.order(listOf(video, song("s1"))).map { it.videoId })
    }

    @Test fun itIsKeptBetweenRunsAndStaysSmall() {
        val file = File.createTempFile("autoplay", ".tsv").apply { delete() }
        try {
            AutoplayMemory(file).offered((1..700).map { song("x$it") })
            val end = System.currentTimeMillis() + 5_000
            while (!file.isFile && System.currentTimeMillis() < end) Thread.sleep(20)
            assertEquals(500, file.readLines().size)
            val again = AutoplayMemory(file)
            assertEquals(listOf("x1", "x700"), again.order(listOf(song("x700"), song("x1"))).map { it.videoId }, "the newest are kept")
            assertEquals("new", again.order(listOf(song("x201"), song("new"))).first().videoId)
        } finally {
            file.delete()
        }
    }
}
