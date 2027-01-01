package com.cosmotune.ui.listening

import com.cosmotune.listening.ListeningHistoryImport
import com.cosmotune.music.data.model.Song
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HistoryReviewTest {
    @Test fun previewLeavesMissesRetryableAndAllowsReviewPastThem() = runBlocking {
        fun track(id: String) = ListeningHistoryImport.Track(
            id, "Artist", null, listOf(ListeningHistoryImport.Play(1000L, 40000L, true, id))
        )
        val history = ListeningHistoryImport.History("Spotify", listOf(track("seen"), track("unknown"), track("new")))
        val first = reviewHistory(history, setOf("seen"), { null }, 1)
        assertEquals(1, first.batch.repeated)
        assertEquals("unknown", first.unmatched.single().title)
        assertTrue(first.matches.isEmpty())
        assertEquals(1, first.batch.overLimit)
        val next = reviewHistory(history.copy(tracks = first.batch.remaining), setOf("seen"), {
            Song("matched", it.title, it.artist, null)
        })
        assertEquals("new", next.matches.single().second.single().eventId)
        val retry = reviewHistory(history, setOf("new", "seen"), { Song("", it.title, it.artist, null) })
        assertTrue(retry.matches.isEmpty())
        assertEquals("unknown", retry.unmatched.single().title)
    }
}
