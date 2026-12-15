package com.cosmotune.podio.ui

import com.cosmotune.podio.PodcastEpisode
import com.cosmotune.podio.PodcastFeed
import com.cosmotune.podio.PodcastShow
import kotlin.test.Test
import kotlin.test.assertEquals

class PodioChosenDownloadsTest {
    private val show = PodcastShow("show", "Show", "Publisher", "https://example.com/feed")
    private fun episode(id: String, published: String) = PodcastEpisode(id, id.uppercase(), "Show", "https://example.com/$id.mp3", published = published)
    private val feed = PodcastFeed(show, listOf(episode("a", "2026-01-01"), episode("b", "2026-02-01"), episode("c", "2026-03-01")))

    @Test fun onlyTheChosenEpisodesThatAreNotDownloadedOrDownloadingStart() {
        val ids = feed.episodes.associate { it.id to InboxEpisode(it, show).item().id }
        val chosen = setOf(ids.getValue("a"), ids.getValue("b"), ids.getValue("c"))
        val wanted = episodesToDownload(feed, chosen, downloaded = setOf(ids.getValue("b")), running = setOf(ids.getValue("c")))
        assertEquals(listOf(ids.getValue("a")), wanted.map { item -> item.id })
    }

    @Test fun theNewestCountStillWorks() {
        val wanted = episodesToDownload(feed, chosen = null, count = 2, downloaded = emptySet(), running = emptySet())
        assertEquals(listOf("C", "B"), wanted.map { it.title })
    }
}
