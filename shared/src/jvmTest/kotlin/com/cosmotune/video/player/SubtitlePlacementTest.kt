package com.cosmotune.video.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SubtitlePlacementTest {
    @Test fun draggingUpLiftsAndDownLowers() {
        assertEquals(0.2f, SubtitlePlacement.dragged(0f, -100f, 500f), 0.0001f)
        assertEquals(-0.05f, SubtitlePlacement.dragged(0f, 25f, 500f), 0.0001f)
    }

    @Test fun theLineStaysInsideThePicture() {
        assertEquals(SubtitlePlacement.MAX_LIFT, SubtitlePlacement.dragged(0.7f, -900f, 500f))
        assertEquals(SubtitlePlacement.MIN_LIFT, SubtitlePlacement.dragged(0f, 900f, 500f))
        assertEquals(0.3f, SubtitlePlacement.dragged(0.3f, 50f, 0f))
        assertEquals(0f, SubtitlePlacement.safe(Float.NaN))
        assertEquals(SubtitlePlacement.MAX_LIFT, SubtitlePlacement.safe(9f))
    }

    @Test fun movedIgnoresTinyShifts() {
        assertFalse(SubtitlePlacement.moved(0f))
        assertFalse(SubtitlePlacement.moved(0.002f))
        assertTrue(SubtitlePlacement.moved(-0.05f))
    }

    private val srt = "1\n00:00:01,000 --> 00:00:03,000\nHello there\n\n2\n00:00:05,000 --> 00:00:06,500\n<i>Second</i> line\n"

    @Test fun readsSrtAndFindsTheLineShowingNow() {
        val cues = SecondSubtitle.parse(srt)
        assertEquals(2, cues.size)
        assertNull(SecondSubtitle.lineAt(cues, 500))
        assertEquals("Hello there", SecondSubtitle.lineAt(cues, 1000))
        assertEquals("Hello there", SecondSubtitle.lineAt(cues, 2999))
        assertNull(SecondSubtitle.lineAt(cues, 3000))
        assertEquals("Second line", SecondSubtitle.lineAt(cues, 6000))
        assertNull(SecondSubtitle.lineAt(cues, 7000))
    }

    @Test fun theSameDelayMovesTheSecondLine() {
        val cues = SecondSubtitle.parse(srt)
        assertNull(SecondSubtitle.lineAt(cues, 1500, delayMs = 1000))
        assertEquals("Hello there", SecondSubtitle.lineAt(cues, 2500, delayMs = 1000))
    }

    @Test fun readsWebVttAndSurvivesJunk() {
        val vtt = "WEBVTT\n\n00:01.000 --> 00:02.000\nBonjour\n"
        assertEquals("Bonjour", SecondSubtitle.lineAt(SecondSubtitle.parse(vtt), 1500))
        assertTrue(SecondSubtitle.parse("not a subtitle file").isEmpty())
        assertNull(SecondSubtitle.lineAt(emptyList(), 100))
    }

    @Test fun anEarlyLongCueStillShowsOverALaterShortOne() {
        val vtt = "WEBVTT\n\n00:01.000 --> 00:10.000\nLong\n\n00:02.000 --> 00:03.000\nShort\n"
        val cues = SecondSubtitle.parse(vtt)
        assertEquals("Short", SecondSubtitle.lineAt(cues, 2500))
        assertEquals("Long", SecondSubtitle.lineAt(cues, 5000))
    }
}
