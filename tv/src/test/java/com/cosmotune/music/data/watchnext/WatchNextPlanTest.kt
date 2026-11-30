package com.cosmotune.music.data.watchnext

import com.cosmotune.watch.ContinueItem
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchNextPlanTest {
    private fun film(id: String, pos: Long, dur: Long = 100 * 60_000L, at: Long = 1_000L) = ContinueItem(
        WatchProgress(WatchKey("m:tmdb:$id"), pos, dur, at),
        TitleSummary(WatchKey("m:tmdb:$id"), TitleType.FILM, "Harbour Town $id", year = 2019, posterUrl = "https://img.example/p$id.jpg"),
    )

    private fun episode(series: String, season: Int, number: Int, pos: Long, at: Long) = ContinueItem(
        WatchProgress(WatchKey("e:tmdb:$series:$season:$number"), pos, 40 * 60_000L, at),
        TitleSummary(WatchKey("s:tmdb:$series"), TitleType.SERIES, "Lantern Row", backdropUrl = "https://img.example/b.jpg"),
        Episode(WatchKey("e:tmdb:$series:$season:$number"), WatchKey("s:tmdb:$series"), season, number, "The Long Night", stillUrl = "https://img.example/s.jpg"),
    )

    @Test fun finishedAndBarelyStartedAreLeftOut() {
        val items = listOf(film("1", pos = 30_000), film("2", pos = 99 * 60_000L), film("3", pos = 20 * 60_000L))
        assertEquals(listOf("m:tmdb:3"), WatchNextPlan.entries(items).map { it.id })
    }

    @Test fun newestFirstAndCapped() {
        val items = (1..12).map { film("$it", 10 * 60_000L, at = it * 1_000L) }
        val out = WatchNextPlan.entries(items)
        assertEquals(WatchNextPlan.MAX_ENTRIES, out.size)
        assertEquals("m:tmdb:12", out.first().id)
    }

    @Test fun anEpisodeCarriesItsNumbersAndStill() {
        val e = WatchNextPlan.entries(listOf(episode("9", 2, 4, 10 * 60_000L, 5))).single()
        assertEquals("Lantern Row", e.title)
        assertEquals("S2 E4 · The Long Night", e.description)
        assertEquals("https://img.example/s.jpg", e.imageUrl)
        assertTrue(e.episode)
        assertEquals(2, e.season)
        assertEquals(4, e.episodeNumber)
    }

    @Test fun aFilmUsesItsPoster() {
        val e = WatchNextPlan.entries(listOf(film("7", 10 * 60_000L))).single()
        assertEquals("https://img.example/p7.jpg", e.imageUrl)
        assertEquals("2019", e.description)
    }

    @Test fun linkRoundTripsKeysWithColons() {
        val key = "e:tmdb:1399:2:4"
        val link = WatchNextPlan.resumeLink(key)
        assertTrue(link.startsWith("cosmotune://watch/resume?key="))
        assertEquals(key, WatchNextPlan.resumeKey(link))
    }

    @Test fun otherLinksAreNotResumeLinks() {
        assertNull(WatchNextPlan.resumeKey(null))
        assertNull(WatchNextPlan.resumeKey("cosmotune://watch/pack?d=abc"))
        assertNull(WatchNextPlan.resumeKey("stremio://host/manifest.json"))
        assertNull(WatchNextPlan.resumeKey("cosmotune://watch/resume?key="))
    }

    private fun published(e: WatchNextPlan.Entry, row: Long, pos: Long = e.positionMs) = WatchNextPlan.Published(row, pos, e.durationMs, e.title, e.link)

    @Test fun diffAddsNewOnes() {
        val a = WatchNextPlan.entries(listOf(film("1", 10 * 60_000L))).single()
        val c = WatchNextPlan.diff(listOf(a), emptyMap())
        assertEquals(listOf(a), c.add)
        assertTrue(c.update.isEmpty() && c.remove.isEmpty())
    }

    @Test fun diffLeavesAnUnchangedCardAlone() {
        val a = WatchNextPlan.entries(listOf(film("1", 10 * 60_000L))).single()
        assertTrue(WatchNextPlan.diff(listOf(a), mapOf(a.id to published(a, 5, pos = a.positionMs - 10_000))).isEmpty)
    }

    @Test fun diffUpdatesWhenProgressMovedEnough() {
        val a = WatchNextPlan.entries(listOf(film("1", 10 * 60_000L))).single()
        val c = WatchNextPlan.diff(listOf(a), mapOf(a.id to published(a, 5, pos = a.positionMs - 45_000)))
        assertEquals(listOf(5L to a), c.update)
    }

    @Test fun diffRemovesWhatFinishedOrWasRemoved() {
        val a = WatchNextPlan.entries(listOf(film("1", 10 * 60_000L))).single()
        val gone = WatchNextPlan.entries(listOf(film("2", 10 * 60_000L))).single()
        val c = WatchNextPlan.diff(listOf(a), mapOf(a.id to published(a, 5), gone.id to published(gone, 6)))
        assertEquals(listOf(6L), c.remove)
        assertTrue(c.add.isEmpty() && c.update.isEmpty())
    }

    @Test fun diffOfNothingClearsTheRow() {
        val a = WatchNextPlan.entries(listOf(film("1", 10 * 60_000L))).single()
        assertEquals(listOf(5L), WatchNextPlan.diff(emptyList(), mapOf(a.id to published(a, 5))).remove)
    }
}
