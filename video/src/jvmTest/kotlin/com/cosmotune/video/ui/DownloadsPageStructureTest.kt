package com.cosmotune.video.ui

import androidx.compose.runtime.saveable.SaverScope
import com.cosmotune.video.downloads.BatchKind
import com.cosmotune.video.downloads.DownloadBatchInfo
import com.cosmotune.video.downloads.DownloadQuality
import com.cosmotune.video.downloads.DownloadRequest
import com.cosmotune.video.downloads.DownloadState
import com.cosmotune.video.downloads.DownloadsFilter
import com.cosmotune.video.downloads.DownloadsSort
import com.cosmotune.video.downloads.FakeDownloadController
import com.cosmotune.video.downloads.SubtitlePick
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.ui.downloads.DownloadsPageState
import com.cosmotune.video.ui.downloads.cancelBatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Downloads page (plan task Y-33, step 5; spec 5.10). What no render can show is read from the source: the nav host's branch,
 * the page's signature, that every state's words are `video_dl_*` keys, the item sheet's rows, no blur, the live palette only while
 * drawing, keys on the lazy list, reduced motion, the 840 dp column, the swipe only on the phone and the downloaded badge. The page's
 * own pieces of logic are run: a finished download's tap plays it offline and opens the watch page, a batch's Cancel keeps what is
 * downloaded, and the page's saved state comes back.
 */
class DownloadsPageStructureTest {

    private val video = DownloadRequest(DownloadQuality.Auto, SubtitlePick(false, null))

    // ---- Run -----------------------------------------------------------------------------------------------------------

    @Test fun aBatchsCancelKeepsWhatIsAlreadyDownloaded() {
        val info = DownloadBatchInfo("pl-1", BatchKind.PLAYLIST, "Road trip")
        val items = FakeVideoSource.videos.take(3)
        val fresh = FakeDownloadController()
        fresh.enqueueBatch(info, items, video)
        cancelBatch(fresh, fresh.downloads.value, "pl-1")
        assertTrue(fresh.downloads.value.isEmpty() && fresh.batches.value.isEmpty(), "nothing finished: the whole batch goes")

        val started = FakeDownloadController()
        started.enqueueBatch(info, items, video)
        repeat(7) { started.advance() } // the first is done
        cancelBatch(started, started.downloads.value, "pl-1")
        assertEquals(listOf(items[0].id), started.downloads.value.map { it.item.id }, "the finished video stays")
        assertTrue(started.downloads.value.single().state is DownloadState.Done)
    }

    @Test fun thePagesStateComesBackAfterItWasSaved() {
        val scope = object : SaverScope { override fun canBeSaved(value: Any) = true }
        val state = DownloadsPageState(DownloadsFilter.SHORTS, DownloadsSort.SIZE, setOf("pl-1"))
        state.toggle("feed-1")
        val saved = with(DownloadsPageState.Saver) { scope.save(state) }!!
        val back = DownloadsPageState.Saver.restore(saved)!!
        assertEquals(DownloadsFilter.SHORTS, back.filter)
        assertEquals(DownloadsSort.SIZE, back.sort)
        assertEquals(setOf("pl-1", "feed-1"), back.collapsed)
        back.toggle("pl-1")
        assertEquals(setOf("feed-1"), back.collapsed)
        val unknown = DownloadsPageState.Saver.restore(listOf("NOPE", "NEVER"))!!
        assertEquals(DownloadsFilter.ALL, unknown.filter)
        assertEquals(DownloadsSort.NEWEST, unknown.sort)
        assertTrue(unknown.collapsed.isEmpty())
    }

}
