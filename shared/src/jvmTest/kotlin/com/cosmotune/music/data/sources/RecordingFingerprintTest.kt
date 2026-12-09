package com.cosmotune.music.data.sources

import com.cosmotune.music.data.model.Song
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RecordingFingerprintTest {
    @Test fun isrcHelpsWithCreditsButKeepsVersionAndDurationChecks() {
        val target = TrackMatcher.Target("Nila", "Composer", 210, recordingIsrc = "IN-ABC-26-00001")
        val row = Song("source:123", "Nila", "Singer", null, "3:30", recordingIsrc = "INABC2600001")
        assertNotNull(TrackMatcher.score(row, target))
        assertNull(TrackMatcher.score(row.copy(recordingIsrc = "INABC2600002"), target))
        assertNull(TrackMatcher.score(row.copy(title = "Nila (Acoustic)"), target))
        assertNull(TrackMatcher.score(row.copy(durationText = "1:30"), target))
    }

    @Test fun sampledAudioSurvivesLevelAndLeadingSilenceChanges() {
        val rate = 4_000
        val original = audio(1, rate)
        val shift = rate * 2 / 5
        val quiet = FloatArray(original.size) { (original.getOrElse(it - shift) { 0f } * 0.65f) }
        assertEquals(RecordingFingerprint.Result.MATCH,
            RecordingFingerprint.compare(RecordingFingerprint.Sample(original, rate), RecordingFingerprint.Sample(quiet, rate)))
        assertEquals(RecordingFingerprint.Result.UNCONFIRMED,
            RecordingFingerprint.compare(RecordingFingerprint.Sample(original, rate), RecordingFingerprint.Sample(audio(7, rate), rate)))
    }

    private fun audio(seed: Int, rate: Int): FloatArray {
        val rng = Random(seed)
        val notes = IntArray(24 * 10) { listOf(100, 200, 325, 550, 925, 1450).random(rng) }
        return FloatArray(24 * rate) { i ->
            val note = notes[i / (rate / 10)]
            (0.4 * sin(2 * PI * i * note / rate)).toFloat()
        }
    }
}
