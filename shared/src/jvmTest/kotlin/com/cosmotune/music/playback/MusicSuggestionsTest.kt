package com.cosmotune.music.playback

import com.cosmotune.music.data.model.PlaybackSourceType
import com.cosmotune.music.data.model.QueueTier
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.recommendations.MusicCandidate
import com.cosmotune.music.data.recommendations.MusicCandidateOrigin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MusicSuggestionsTest {
    private fun song(id: String, tier: QueueTier = QueueTier.CONTEXT) =
        Song(id, "Song $id", "Artist $id", null, queueEntryId = "entry-$id", queueTier = tier)

    @Test fun onlyFutureSuggestionsChangeAndManualPicksKeepTheirPositions() {
        val mix = song("mix").copy(playbackSourceType = PlaybackSourceType.HOME, playbackSourceId = HOME_MIX_ID)
        val manual = mix.copy(queueTier = QueueTier.USER_QUEUE, videoId = "by-hand")
        val queue = listOf(
            song("past", QueueTier.AUTOPLAY), song("playing", QueueTier.AUTOPLAY), manual, mix,
            song("album"), song("later", QueueTier.USER_QUEUE), song("auto", QueueTier.AUTOPLAY),
        )
        val edits = suggestionEdits(queue, 1, listOf(manual, song("prior"), song("a"), song("a"), song("b")), listOf(song("prior")))
        assertEquals(setOf(3, 6), edits.keys)
        assertEquals("a", edits.getValue(3).videoId)
        assertEquals(HOME_MIX_ID, edits.getValue(3).playbackSourceId)
        assertEquals(QueueTier.CONTEXT, edits.getValue(3).queueTier)
        assertEquals("b", edits.getValue(6).videoId)
        assertEquals(QueueTier.AUTOPLAY, edits.getValue(6).queueTier)
        assertNotNull(edits.getValue(6).queueEntryId)
        assertNotEquals("entry-b", edits.getValue(6).queueEntryId)
        assertNotEquals(queue[6].queueEntryId, edits.getValue(6).queueEntryId)
    }

    @Test fun noReplacementLeavesQueueAloneAndPartialResultsNeverClearTheTail() {
        val queue = listOf(song("playing"), song("a", QueueTier.AUTOPLAY), song("b", QueueTier.AUTOPLAY))
        assertTrue(suggestionEdits(queue, 0, emptyList()).isEmpty())
        assertTrue(suggestionEdits(queue, 0, queue).isEmpty())
        assertTrue(suggestionEdits(queue, -1, listOf(song("new"))).isEmpty())
        assertTrue(suggestionEdits(queue, queue.lastIndex, listOf(song("new"))).isEmpty())
        assertEquals(setOf(1), suggestionEdits(queue, 0, listOf(song("new"))).keys)
    }

    @Test fun verifiedLanguageLeadsSearchMatchesAndAllLanguagesLiftsTheFilter() {
        val rows = listOf(
            MusicCandidate(song("search"), MusicCandidateOrigin.LANGUAGE_CATALOGUE),
            MusicCandidate(song("regional"), MusicCandidateOrigin.REGION_CHART),
            MusicCandidate(song("wrong"), MusicCandidateOrigin.PROVIDER, language = "en"),
            MusicCandidate(song("stated"), MusicCandidateOrigin.PROVIDER, language = "ta"),
            MusicCandidate(song("read:audio:one"), MusicCandidateOrigin.LIBRARY),
            MusicCandidate(song("podio:episode:two"), MusicCandidateOrigin.RECENT),
            MusicCandidate(song("sp:pending"), MusicCandidateOrigin.LIBRARY),
            MusicCandidate(song("sp-miss:unavailable"), MusicCandidateOrigin.LIBRARY),
        )
        assertEquals(listOf("stated", "search"), suggestionCandidates(rows, "ta").map { it.videoId })
        assertEquals(listOf("search", "regional", "wrong", "stated"), suggestionCandidates(rows, "").map { it.videoId })
    }
}
