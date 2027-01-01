package com.cosmotune.listening

import kotlin.test.*

class ReplayDeduplicationTest {
    @Test fun identityIgnoresLocaleMetadataCorrectionAndTimestampFormatting() {
        val raw = """[{"ts":"2026-09-30T23:30:00Z","ms_played":60000,"master_metadata_track_name":"I","master_metadata_album_artist_name":"Café"}]"""
        val corrected = raw.replace("60000", "61000").replace("Café", "Cafe\u0301")
            .replace("23:30:00Z", "19:30:00-04:00")
        val a = ListeningHistoryImport.read(raw.encodeToByteArray()).tracks.single().plays.single()
        val b = ListeningHistoryImport.read(corrected.encodeToByteArray())
        assertEquals(1, ListeningHistoryImport.preview(b, setOf(a.eventId), 200).repeated)
    }

    @Test fun listenBrainzOverlapsIgnoreChangesToReleaseAndDuration() {
        val a = """{"listened_at":1600000000,"track_metadata":{"artist_name":"Artist","track_name":"Track","release_name":"LP"}}"""
        val b = a.replace("1600000000", "1600000010")
        val first = ListeningHistoryImport.read(a.encodeToByteArray()).tracks.single().plays.single()
        val history = ListeningHistoryImport.read("[${a.replace("LP", "Single")},$b]".encodeToByteArray())
        val fresh = ListeningHistoryImport.preview(history, setOf(first.eventId), 1)
        assertEquals(1, fresh.repeated)
        assertEquals(1600000010000L, fresh.tracks.single().plays.single().atMs)
    }

    @Test fun untrustedInputStopsAtTheDecodedSizeLimit() {
        assertFailsWith<IllegalArgumentException> {
            ListeningHistoryImport.readBounded(ByteArray(100).inputStream(), 99)
        }
        assertEquals(100, ListeningHistoryImport.readBounded(ByteArray(100).inputStream(), 100).size)
    }

    @Test fun overlapCountsDistinctTimesAndKeepsOverLimitForNextPass() {
        fun event(title: String, second: String) =
            """{"master_metadata_track_name":"$title","master_metadata_album_artist_name":"Artist","ms_played":60000,"ts":"2025-12-03T14:30:${second}Z"}"""
        val a = event("A","01")
        val b = event("A","02")
        val c = event("B","02")
        val history = ListeningHistoryImport.read("[$a,$b,$a,$c]".encodeToByteArray())
        val batch = ListeningHistoryImport.preview(history, emptySet(), 1)
        assertEquals(1, batch.repeated)
        assertEquals(1, batch.overLimit)
        val ids = batch.tracks.single().plays.map { it.eventId }.toSet()
        assertEquals(2, ids.size)
        assertEquals("B", ListeningHistoryImport.preview(history, ids, 1).tracks.single().title)
        val repeated = ListeningHistoryImport.read("[$b,$a]".encodeToByteArray())
        assertTrue(ListeningHistoryImport.preview(repeated, ids, 200).tracks.isEmpty())
    }
}
