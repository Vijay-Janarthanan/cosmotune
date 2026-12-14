package com.cosmotune.video.ui

import com.cosmotune.video.downloads.BatchKind
import com.cosmotune.video.downloads.DownloadBatchInfo
import com.cosmotune.video.downloads.DownloadPrefs
import com.cosmotune.video.downloads.DownloadQuality
import com.cosmotune.video.downloads.DownloadRequest
import com.cosmotune.video.downloads.DownloadState
import com.cosmotune.video.downloads.FakeDownloadController
import com.cosmotune.video.downloads.SubtitlePick
import com.cosmotune.video.player.VideoUiError
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.source.VideoSourceError
import com.cosmotune.video.ui.actions.DownloadAsk
import com.cosmotune.video.ui.actions.DownloadReopen
import com.cosmotune.video.ui.actions.VideoActionsState
import com.cosmotune.video.ui.actions.cancelStarted
import com.cosmotune.video.ui.actions.reopen
import com.cosmotune.video.ui.actions.startDownload
import com.cosmotune.video.ui.downloads.DownloadSheetState
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The download sheet, its dialog and its host (spec 5.16, plan task Y-32 step 5). What needs no window is run (the host's queueing,
 * "Change", the sheet's state, "Remember my choice"); what does is pinned in the source: no blur, 54 dp rows, the button's text for one
 * and for a batch, the keyboard of the dialog, the desktop's dialog against the phone's sheet, and no download without the host.
 */
class DownloadSheetStructureTest {

    private val video = FakeVideoSource.videos[0]
    private val playlist = DownloadBatchInfo("PLfakeplaylist0000000001", BatchKind.PLAYLIST, "A playlist")
    private val channel = DownloadBatchInfo("UCfakechannel0000000001", BatchKind.CHANNEL_LATEST, "A channel")
    private val request = DownloadRequest(DownloadQuality.Rung(720, 60), SubtitlePick(true, "en"))

    @AfterTest fun clearTheReopenedAsk() {
        DownloadReopen.pending = null
    }

    // ---- The host, run ------------------------------------------------------------------------------------------------------------

    @Test fun aVideoIsQueuedOnceAndChangeTakesItBack() {
        val downloads = FakeDownloadController()
        val toasts = VideoActionsState()
        val ask = DownloadAsk.One(video)
        val started = startDownload(downloads, ask, request, count = 10)
        assertEquals(1, started.size)
        val entry = downloads.downloads.value.single()
        assertEquals(video.id, entry.item.id)
        assertEquals(request, entry.request)
        assertEquals(emptyList(), startDownload(downloads, ask, request, count = 10), "queued already: nothing new")
        reopen(downloads, toasts, ask, started)
        assertTrue(downloads.downloads.value.isEmpty(), "Change takes back what the remembered choice queued")
        assertSame(ask, toasts.downloadAsk, "and asks again")
        assertSame(ask, DownloadReopen.pending, "with the sheet")
    }

    @Test fun changeLeavesAFinishedDownload() {
        val downloads = FakeDownloadController()
        val started = startDownload(downloads, DownloadAsk.One(video), request, count = 10)
        downloads.runUntilIdle()
        cancelStarted(downloads, started)
        assertTrue(downloads.downloads.value.single().state is DownloadState.Done)
    }

    @Test fun aBatchQueuesTheNewestNAndSkipsWhatIsDownloaded() {
        val downloads = FakeDownloadController()
        val items = FakeVideoSource.videos.take(8)
        downloads.enqueue(items[0], request)
        downloads.runUntilIdle()
        downloads.enqueue(items[1], request)
        downloads.fail(downloads.downloads.value.single { it.item.id == items[1].id }.id)
        val started = startDownload(downloads, DownloadAsk.Batch(channel, items, latestPicker = true), request, count = 5)
        assertEquals(4, started.size, "the newest five less the finished one; the failed one comes back")
        assertEquals(items.take(5).map { it.id }.toSet(), downloads.downloads.value.map { it.item.id }.toSet())
        assertEquals(channel, downloads.batches.value.single().info)
        val all = startDownload(FakeDownloadController(), DownloadAsk.Batch(playlist, items, latestPicker = false), request, count = 5)
        assertEquals(8, all.size, "no picker: the whole list")
    }

    // ---- The sheet's state, run ---------------------------------------------------------------------------------------------------

    @Test fun theSheetStartsOnTheRememberedChoiceOnceItsOptionsCome() = runTest {
        val prefs = DownloadPrefs(askBeforeEach = false, remembered = DownloadRequest(DownloadQuality.Rung(1080, 60), SubtitlePick(true, "hi")))
        val state = DownloadSheetState(DownloadAsk.One(video), prefs, appLanguage = "en", entries = emptyList())
        assertFalse(state.canDownload, "nothing to press while the options load")
        assertTrue(state.remember, "a remembered choice keeps the box ticked")
        state.loaded(FakeDownloadController().options(video))
        assertEquals(DownloadQuality.Rung(1080, 60), state.quality)
        assertEquals("hi", state.language?.tag)
        assertTrue(state.canDownload)
        assertEquals(DownloadRequest(DownloadQuality.Rung(1080, 60), SubtitlePick(true, "hi")), state.request())
        state.subtitles = false
        assertEquals(SubtitlePick(false, null), state.request().subtitles)
    }

    @Test fun aFreshSheetAsksWithAutoAndTheBoxUnticked() = runTest {
        val state = DownloadSheetState(DownloadAsk.One(video), DownloadPrefs(), appLanguage = "en", entries = emptyList())
        assertFalse(state.remember)
        state.loaded(FakeDownloadController().options(video))
        assertEquals(DownloadQuality.Auto, state.quality)
        assertFalse(state.subtitles)
        assertEquals("en", state.language?.tag, "the app's language, ready when the switch goes on")
    }

    @Test fun theLatestPickerCountsWhatItWouldStillDownload() = runTest {
        val items = FakeVideoSource.videos.take(10)
        val engine = FakeDownloadController()
        engine.enqueue(items[0], request)
        engine.runUntilIdle()
        val state = DownloadSheetState(DownloadAsk.Batch(channel, items, latestPicker = true), DownloadPrefs(), "en", engine.downloads.value)
        assertTrue(state.picker)
        assertEquals(9, state.items.size, "ten newest, one of them downloaded")
        state.count = 5
        assertEquals(4, state.items.size)
        state.loaded(engine.batchOptions(state.items))
        state.quality = DownloadQuality.Rung(480, 30)
        state.count = 25
        state.loaded(engine.batchOptions(state.items))
        assertEquals(DownloadQuality.Rung(480, 30), state.quality, "a new count keeps the choices")
        assertEquals(9, state.items.size, "fewer loaded than asked: all of them")
    }

    @Test fun aFailureSaysWhyAndTryAgainAsksAgain() {
        val state = DownloadSheetState(DownloadAsk.One(video), DownloadPrefs(), "en", emptyList())
        state.failed(VideoSourceError.Network("offline", null))
        assertEquals(VideoUiError.NETWORK, state.error)
        val before = state.attempt
        state.retry()
        assertNull(state.error)
        assertEquals(before + 1, state.attempt)
    }

}
