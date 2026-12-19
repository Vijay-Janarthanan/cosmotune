package com.cosmotune.music.playback

import com.cosmotune.music.data.model.QueueTier
import com.cosmotune.music.data.model.Song
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class AutoplayStationTest {
    private fun song(id: String, artist: String = "artist $id", auto: Boolean = false) =
        Song(id, "Title $id", artist, null, queueTier = if (auto) QueueTier.AUTOPLAY else QueueTier.CONTEXT)
    private fun auto(song: Song) = song.copy(queueTier = QueueTier.AUTOPLAY)

    @Test fun languageChoicesRespectBlocksAndDeduplicationBeforeTheUsualStationFillsGaps() = runBlocking<Unit> {
        val station = AutoplayStation({ Result.success(listOf(song("fallback"))) }, allowed = { it.videoId != "blocked" })
        val queue = listOf(song("current"), song("chosen"))
        val picks = listOf(song("blocked"), song("chosen"), song("preferred"))
        assertEquals(listOf("preferred", "fallback"), station.next(queue, 0, queue, 2, picks).getOrThrow().map { it.videoId })
    }

    @Test fun theStationStaysOnTheSongTheListenerChose() = runBlocking<Unit> {
        val asked = mutableListOf<String>()
        val station = AutoplayStation({ seed -> asked += seed.videoId; Result.success((1..50).map { song("${seed.videoId}-$it") }) })
        val queue = mutableListOf(song("chosen"))
        queue += station.next(queue, 0, queue, 10).getOrThrow().map(::auto)
        for (step in 1..20) queue += station.next(queue, step, queue, 1).getOrThrow().map(::auto)
        assertTrue(queue.drop(1).all { it.videoId.startsWith("chosen-") }, "every suggestion is from the chosen song's station")
        assertEquals(listOf("chosen"), asked, "one request serves the whole station")
        assertEquals(31, queue.size)
    }

    @Test fun aNewChoiceMovesTheStation() = runBlocking<Unit> {
        val queue = listOf(song("old"), auto(song("a")), song("picked"), auto(song("b")))
        assertEquals("picked", AutoplayStation.anchor(queue, 3)?.videoId)
        assertEquals("old", AutoplayStation.anchor(queue, 1)?.videoId)
        assertEquals("b", AutoplayStation.anchor(listOf(auto(song("b"))), 0)?.videoId, "nothing chosen is left: the song itself")
        assertNull(AutoplayStation.anchor(emptyList(), 0))
    }

    @Test fun aUsedUpStationCarriesOnFromTheSongPlaying() = runBlocking<Unit> {
        val station = AutoplayStation({ seed -> Result.success((1..3).map { song("${seed.videoId}-$it") }) })
        val queue = listOf(song("chosen")) + (1..3).map { auto(song("chosen-$it")) }
        assertEquals(listOf("chosen-3-1", "chosen-3-2"), station.next(queue, 3, queue, 2).getOrThrow().map { it.videoId })
    }

    @Test fun aFailedChoiceFallsBackAndOnlyAFullFailureFails() = runBlocking<Unit> {
        val half = AutoplayStation({ seed -> if (seed.videoId == "chosen") Result.failure(Exception("down")) else Result.success(listOf(song("x"))) })
        val queue = listOf(song("chosen"), auto(song("now")))
        assertEquals(listOf("x"), half.next(queue, 1, queue, 2).getOrThrow().map { it.videoId })
        assertTrue(AutoplayStation({ Result.failure(Exception("down")) }).next(queue, 1, queue, 2).isFailure)
    }

    @Test fun aSongTurnedDownSinceIsLeftOutOfAKeptStation() = runBlocking<Unit> {
        val no = mutableSetOf<String>()
        val station = AutoplayStation({ Result.success((1..5).map { song("s$it") }) }, allowed = { it.videoId !in no })
        val queue = listOf(song("chosen"))
        assertEquals("s1", station.next(queue, 0, queue, 1).getOrThrow().single().videoId)
        no += "s1"
        assertEquals("s2", station.next(queue, 0, queue, 1).getOrThrow().single().videoId)
    }

    @Test fun oneArtistCannotFillUpNextOneSongAtATime() = runBlocking<Unit> {
        val station = AutoplayStation({ Result.success((1..8).map { song("same$it", "Same") } + (1..30).map { song("s$it") }) })
        val queue = mutableListOf(song("chosen"))
        for (step in 0..11) queue += station.next(queue, step, queue, 1).getOrThrow().map(::auto)
        for (window in queue.drop(1).windowed(10)) assertTrue(window.count { it.artist == "Same" } <= QueueBuilder.PER_ARTIST_LIMIT)
        assertTrue(queue.count { it.artist == "Same" } > QueueBuilder.PER_ARTIST_LIMIT, "held back, not dropped")
    }
}
