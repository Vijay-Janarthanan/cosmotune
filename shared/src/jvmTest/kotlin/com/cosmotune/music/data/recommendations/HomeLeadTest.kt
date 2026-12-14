package com.cosmotune.music.data.recommendations

import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.data.model.Song
import java.io.File
import java.time.LocalDate
import kotlin.test.*

class HomeLeadTest {
    private fun song(id: String) = Song(id, "Song $id", "Singer $id", null, durationText = "3:30")
    private val items = (0 until 30).map { song("s$it") }.map { ShelfItem(it.title, it.artist, null, it.videoId, null, it) }

    @Test fun everyOpenStartsFromAnotherSong() {
        val shown = (0 until 12).map { HomeLead.index(items, it, null) }
        assertEquals(12, shown.distinct().size)
        assertEquals(0, HomeLead.index(items, 12, null), "round again")
    }

    @Test fun theLoadedSongIsNeverTheCard() {
        assertEquals(4, HomeLead.index(items, 3, "s3"))
        assertEquals(0, HomeLead.index(items.take(1), 5, "s0"), "unless it is all there is")
        assertNull(HomeLead.index(emptyList(), 1, null))
    }

    @Test fun theTurnMovesOnWithEveryStartAndEveryHalfHour() {
        val dir = java.nio.file.Files.createTempDirectory("home").toFile()
        try {
            val file = File(dir, "home-turn")
            val first = HomeLead.nextStart(file)
            assertEquals(first + 1, HomeLead.nextStart(file))
            file.writeText("not a number")
            assertNotNull(HomeLead.nextStart(file))
            assertEquals(HomeLead.turn(5, 0L) + 1, HomeLead.turn(5, 30 * 60_000L))
        } finally { dir.deleteRecursively() }
    }

    @Test fun theDailyMixLeadsWithDifferentSongsOnDifferentDays() {
        val library = (0 until 60).map { song("l$it") }
        val context = MusicDiscoveryContext(library, likedIds = library.take(40).mapTo(HashSet()) { it.videoId })
        val rows = library.mapIndexed { rank, song -> MusicCandidate(song, MusicCandidateOrigin.LIBRARY, rank) }
        val leads = (0L until 14L).map { day ->
            MusicDiscoveryRanker.select(rows, context, MusicPlaylistKind.DAILY_MIX, today = LocalDate.of(2026, 12, 1).plusDays(day)).first().song.videoId
        }
        assertTrue(leads.distinct().size >= 7, "a fortnight of daily mixes: $leads")
    }
}
