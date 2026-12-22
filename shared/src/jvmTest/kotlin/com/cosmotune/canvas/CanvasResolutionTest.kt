package com.cosmotune.canvas

import com.opencanvas.core.models.OpenCanvasTrack
import com.opencanvas.core.models.SyncStage
import com.cosmotune.music.data.canvas.CanvasVideoPicks
import com.cosmotune.music.data.canvas.VideoChoice
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class CanvasResolutionTest {
    private fun track(url: String, stage: SyncStage = SyncStage.MEASURED) =
        OpenCanvasTrack(videoId = "video", videoStreamUrl = url, title = "Song", artist = "Artist", syncStage = stage)

    @Test fun waitsForTheRequestedRenditionBeyondTheOldGracePeriod() = runTest {
        val selected = flow {
            emit(track("preview-360p"))
            delay(4_000)
            emit(track("requested-1080p"))
        }.resolvedCanvas(20_000)
        assertEquals("requested-1080p", selected?.videoStreamUrl)
    }

    @Test fun aStalledUpgradeKeepsTheSyncedFallback() = runTest {
        val selected = flow {
            emit(track("preview-360p"))
            awaitCancellation()
        }.resolvedCanvas(20_000)
        assertEquals("preview-360p", selected?.videoStreamUrl)
    }

    @Test fun anUnmeasuredAutomaticVideoIsNeverShown() = runTest {
        assertNull(flow { emit(track("preview", SyncStage.PENDING)); awaitCancellation() }.resolvedCanvas(20_000))
    }

    @Test fun onlyTheExplicitPickCanUseSongTimeWhenAlignmentIsUnavailable() = runTest {
        val uncertain = flow { emit(track("manual", SyncStage.NONE)) }
        assertNull(uncertain.resolvedCanvas(500))
        assertNull(uncertain.resolvedCanvas(500, "other"))
        assertEquals("manual", uncertain.resolvedCanvas(500, "video")?.videoStreamUrl)
        val measured = flow {
            emit(track("previous"))
            emit(track("preview", SyncStage.PENDING))
            emit(track("synced"))
        }
        assertEquals("synced", measured.resolvedCanvas(500, "video")?.videoStreamUrl)
        assertNull(measured.resolvedCanvas(500, "other"))
    }

    @Test fun anUnconfirmedPreviewIsAvailableOnceOnlyForAnExplicitPickOnThatRecording() = runTest {
        val preview = ManualCanvasPreview()
        val candidate = track("https://example.test/video", SyncStage.PENDING).copy(audioOffsetMs = 1700)
        val automatic = flow { emit(candidate) }.resolvedCanvas(500) { preview.offer("song", it) }
        assertNull(automatic)
        assertEquals("video", preview.choice("song")?.videoId)
        assertNull(preview.choice("other"))
        assertNull(preview.take("other", "video", candidate.resolution))
        assertNull(preview.take("song", "different", candidate.resolution))
        assertNull(preview.take("song", "video", com.opencanvas.core.models.OpenCanvasResolution.LOW_360P))
        val explicit = preview.take("song", "video", candidate.resolution)
        assertEquals(SyncStage.NONE, explicit?.syncStage)
        assertEquals(0L, explicit?.audioOffsetMs)
        assertEquals(candidate.videoStreamUrl, explicit?.videoStreamUrl)
        assertNull(preview.take("song", "video", candidate.resolution))
    }

    @Test fun manualPreviewNeverResurrectsExpiredVideoStreams() {
        var now = 0L
        val preview = ManualCanvasPreview { now }
        preview.offer("song", track("https://example.test/video?expire=100", SyncStage.NONE))
        now = 45_000
        assertNull(preview.choice("song"))
        preview.offer("song", track("https://example.test/video", SyncStage.NONE))
        now += 90_001
        assertNull(preview.choice("song"))
    }

    @Test fun staleMeasuredAddressCannotPreventManualRecovery() = runTest {
        val stale = track("https://example.test/video?expire=1")
        assertNull(flow { emit(stale) }.resolvedCanvas(500, "video"))
        val fresh = track("https://example.test/fresh", SyncStage.PENDING)
        val result = flow { emit(fresh); emit(stale) }.resolvedCanvas(500, "video")
        assertEquals(fresh.videoStreamUrl, result?.videoStreamUrl)
        assertEquals(SyncStage.NONE, result?.syncStage)
    }

    @Test fun aReopenedPickerShowsTheSelectionWhileSearchingAndWhenResultsChange() {
        val choice = VideoChoice("selected", "Song", "Artist", 220L)
        val other = choice.copy(videoId = "old")
        CanvasVideoPicks.set("Test choice", "Test artist", choice.videoId, choice)
        try {
            assertEquals(listOf(choice), CanvasVideoPicks.rows(choice.videoId, other.videoId, null))
            val rows = listOf(other, choice, choice)
            assertEquals(listOf(choice, other), CanvasVideoPicks.rows(choice.videoId, other.videoId, rows))
            assertEquals(emptyList(), CanvasVideoPicks.rows(CanvasVideoPicks.NO_VIDEO, other.videoId, null))
        } finally {
            CanvasVideoPicks.set("Test choice", "Test artist", null)
        }
    }

    @Test fun cachedAnswersAreSpecificToQualityAndEnabledState() {
        assertNotEquals(canvasSongKey("song", true, "360p"), canvasSongKey("song", true, "1080p"))
        assertNotEquals(canvasSongKey("song", true, "720p"), canvasSongKey("song", false, "720p"))
        assertEquals(canvasSongKey("song", true, "720p"), canvasSongKey("song", true, "720p"))
        assertNotEquals(canvasSongKey("song", true, "720p", "one"), canvasSongKey("song", true, "720p", "two"))
        assertNotEquals(canvasSongKey("song", true, "720p"), canvasSongKey("song", true, "720p", "two"))
    }
}
