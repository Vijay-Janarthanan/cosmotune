package com.cosmotune.music.data.recommendations

import com.cosmotune.music.data.model.Song
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class HomeMixesTest {
    private val today = LocalDate.of(2026, 11, 30)
    private val nowMs = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val day = 86_400_000L
    private fun song(i: Int) = Song("id$i", "Song $i", "Artist ${i % 5}", null)
    private fun tally(i: Int, year: Int, plays: Int, daysAgo: Long) = PlayTally(song(i), year, plays, nowMs - daysAgo * day)

    @AfterTest fun tearDown() = HomeMixes.reset()

    @Test fun dailyMixFollowsRecentArtistsWithoutRepeatingTheExactSession() {
        val first = tally(1, 2026, 1, 0)
        val second = tally(2, 2026, 1, 0).copy(lastPlayedMs = nowMs - 180_000)
        val session = HomeMixes.lastSession(listOf(tally(3, 2026, 1, 1), second, first, tally(4, 2026, 1, -1)), nowMs)
        assertEquals(listOf(song(1), song(2)), session)
        val candidates = listOf(song(1), song(3), song(6)).map { MusicCandidate(it, MusicCandidateOrigin.LIBRARY) }
        for (offset in 0L..7) {
            val order = MusicDiscoveryRanker.select(candidates, MusicDiscoveryContext(), MusicPlaylistKind.DAILY_MIX,
                today = today.plusDays(offset), session = session)
            assertEquals(listOf("id6", "id3", "id1"), order.map { it.song.videoId })
        }
    }

    @Test fun deepCutsAreFavouritesNotPlayedLately() {
        val old = (1..10).map { tally(it, 2024, plays = 10 - it + 3, daysAgo = 200) }
        val recent = tally(11, 2026, plays = 50, daysAgo = 5)
        val rare = tally(12, 2024, plays = 2, daysAgo = 300)
        val got = HomeMixes.deepCuts(old + recent + rare, nowMs, allow = { true })
        assertEquals(10, got.size)
        assertEquals("id1", got.first().videoId, "the most played first")
        assertTrue(got.none { it.videoId == "id11" || it.videoId == "id12" })
    }

    @Test fun deepCutsSumTheYearsAndUseTheLatestPlay() {
        val rows = (1..8).flatMap { listOf(tally(it, 2023, 2, 400), tally(it, 2025, 2, 100)) }
        assertEquals(8, HomeMixes.deepCuts(rows, nowMs, allow = { true }).size)
        val recentAgain = rows + tally(1, 2026, 1, 3)
        assertEquals(0, HomeMixes.deepCuts(recentAgain, nowMs, allow = { true }).size, "seven left is too few")
    }

    @Test fun deepCutsAreHiddenWithTooLittleHistory() {
        val few = (1..7).map { tally(it, 2024, 9, 300) }
        assertTrue(HomeMixes.deepCuts(few, nowMs, allow = { true }).isEmpty())
    }

    @Test fun blockedSongsAreLeftOut() {
        val rows = (1..12).map { tally(it, 2024, 5, 300) }
        assertEquals(11, HomeMixes.deepCuts(rows, nowMs, allow = { it.videoId != "id1" }).size)
    }

    @Test fun yearsNeedEnoughSongsAndTheDefaultIsTheLatestFinishedOne() {
        val rows = (1..12).map { tally(it, 2024, 3, 400) } + (1..12).map { tally(it, 2026, 3, 10) } + (1..5).map { tally(it, 2022, 3, 900) }
        val years = HomeMixes.yearsWithHistory(rows)
        assertEquals(listOf(2026, 2024), years)
        assertEquals(2024, HomeMixes.defaultYear(years, 2026))
        assertEquals(2026, HomeMixes.defaultYear(listOf(2026), 2026))
        assertEquals(null, HomeMixes.defaultYear(emptyList(), 2026))
    }

    @Test fun yearMixIsThatYearsMostPlayed() {
        val rows = (1..40).map { tally(it, 2024, it, 400) } + tally(1, 2025, 999, 100)
        val mix = HomeMixes.yearMix(rows, 2024, allow = { true })
        assertEquals(HomeMixes.MAX_YEAR_SONGS, mix.size)
        assertEquals("id40", mix.first().videoId)
    }

    @Test fun quickPlayShowsNineAndQueuesTheRest() {
        val ranked = (1..60).map(::song)
        val queue = HomeMixes.quickPlay(ranked)
        assertEquals(HomeMixes.MAX_QUICK_QUEUE, queue.size)
        assertEquals(ranked.take(9), queue.take(9))
        assertTrue(HomeMixes.quickPlay((1..8).map(::song)).isEmpty())
    }

    @Test fun shelvesAreHiddenWithoutHistoryAndAppearWithIt() = runBlocking {
        assertTrue(HomeMixes.shelves(emptyList(), today).isEmpty())
        HomeMixes.tallies = { (1..14).map { tally(it, 2025, 6, 120) } + (101..112).map { tally(it, 2026, 1, 3) } }
        val ranked = (1..20).map(::song)
        val shelves = HomeMixes.shelves(ranked, today)
        assertEquals(listOf(HomeMixes.QUICK_PLAY_ID, HomeMixes.DEEP_CUTS_ID, HomeMixes.YEAR_MIX_ID), shelves.map { it.sourceId })
        assertEquals(9, shelves.first().items.size)
        assertEquals(listOf(2026, 2025), HomeMixes.years.value)
        assertTrue("2025" in shelves.last().subtitle)
        HomeMixes.pickYear(2026)
        assertTrue("2026" in HomeMixes.shelves(ranked, today).last().subtitle)
    }
}
