package com.cosmotune.music.ui.tv

import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.ui.tv.screens.tvEpisodeStatus
import com.cosmotune.music.ui.tv.screens.tvHomePick
import com.cosmotune.music.ui.tv.screens.tvPodcastPick
import com.cosmotune.music.ui.tv.screens.tvTrackSummary
import com.cosmotune.podio.PodcastEpisode
import com.cosmotune.podio.PodcastFeed
import com.cosmotune.podio.PodcastShow
import com.cosmotune.podio.PodioQueueEntry
import com.cosmotune.podio.PodioSaved
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvFeatureTest {
    private val track = Song("first", "Track", "Artist", null, "3:31")
    private val second = track.copy(videoId = "second", durationText = "4:19")
    private val show = PodcastShow("show", "Show", "Host", "https://example.test/feed")
    private fun episode(id: String, seconds: Long = 300L) = PodioQueueEntry(
        PodcastEpisode(id, "Episode $id", show.title, "https://example.test/$id", durationSeconds = seconds), show,
    )

    @Test
    fun missingIdsNeverProduceAnInertHomeAction() {
        val invalid = ShelfItem("Unavailable", "", null, null, null)
        val blank = HomeShelf("Empty", listOf(invalid))
        assertNull(tvHomePick(listOf(blank), allowMix = true))
        val album = invalid.copy(title = "Release", videoId = "", browseId = "MPRE_123")
        val picked = tvHomePick(listOf(blank, HomeShelf("New releases", listOf(album))), allowMix = true)
        assertEquals(album, picked?.item)
        assertEquals("View album", picked?.action)
        assertEquals("New releases", picked?.label)
    }

    @Test
    fun aMixOnlyPromisesTheQueueWhenTheSelectedTrackWouldStartIt() {
        val shelf = HomeShelf("Your mix", listOf(track, second).map {
            ShelfItem(it.title, it.artist, null, it.videoId, null, it)
        }, sourceId = "discovery:mix:test")
        val mix = tvHomePick(listOf(shelf), allowMix = true)
        assertEquals("Play mix", mix?.action)
        assertEquals(listOf(track, second), mix?.mix)
        assertEquals("Play song", tvHomePick(listOf(shelf), allowMix = false)?.action)
        val album = ShelfItem("Album", "", null, null, "MPRE_123")
        val first = tvHomePick(listOf(shelf.copy(items = listOf(album) + shelf.items)), allowMix = true)
        assertEquals("View album", first?.action)
        assertTrue(first?.mix.orEmpty().isEmpty())
    }

    @Test
    fun albumTotalsRequireAllDurations() {
        assertEquals("2 songs  ·  7 min 50 sec", listOf(track, second).tvTrackSummary())
        assertEquals("2 songs", listOf(track, second.copy(durationText = "Unknown")).tvTrackSummary())
        assertEquals("1 song", listOf(track.copy(durationText = null)).tvTrackSummary())
        assertEquals("1 song  ·  45 sec", listOf(track.copy(durationText = "0:45")).tvTrackSummary())
    }

    @Test
    fun unfinishedEpisodeShowsRealTimeLeftAndNoBarForAnUnknownDuration() {
        val entry = episode("one")
        val saved = PodioSaved(progress = mapOf(entry.id to 240_000L))
        val status = tvEpisodeStatus(saved, entry)
        assertTrue(status.resumable)
        assertEquals("1:00 left", status.label)
        assertEquals(0.8f, status.fraction!!, 0.001f)
        val unknown = tvEpisodeStatus(saved, episode("one", seconds = 0L))
        assertTrue(unknown.resumable)
        assertNull(unknown.fraction)
        assertEquals("In progress", unknown.label)
    }

    @Test
    fun podcastPrefersPlayingThenCurrentThenStartedAndSkipsHeardEpisodes() {
        val entries = listOf(episode("latest"), episode("middle"), episode("oldest"))
        val feed = PodcastFeed(show, entries.map { it.episode })
        val saved = PodioSaved(progress = mapOf(entries[1].id to 64_000L, entries[2].id to 99_000L))
        assertEquals(entries[0], tvPodcastPick(feed, saved, entries[0].id, entries[2].id))
        assertEquals(entries[2], tvPodcastPick(feed, saved, null, entries[2].id))
        assertEquals(entries[1], tvPodcastPick(feed, saved, null, null))
        val heard = saved.copy(
            progress = saved.progress + (entries[2].id to 295_000L),
            completedEpisodes = setOf(entries[1].id),
        )
        assertFalse(tvEpisodeStatus(heard, entries[2]).resumable)
        assertEquals(entries[0], tvPodcastPick(feed, heard, null, entries[2].id))
        assertNull(tvPodcastPick(feed.copy(episodes = emptyList()), saved, null, null))
    }
}
