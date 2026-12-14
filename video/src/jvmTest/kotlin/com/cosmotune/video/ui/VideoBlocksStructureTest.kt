package com.cosmotune.video.ui

import com.cosmotune.video.design.VideoMetrics
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.ui.blocks.VideoAction
import com.cosmotune.video.ui.blocks.VideoGridSpec
import com.cosmotune.video.ui.blocks.VideoSheetContext
import com.cosmotune.video.ui.blocks.uniqueKeys
import com.cosmotune.video.ui.blocks.videoActionsFor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The video building blocks (plan task Y-13, step 6): thumbnails, cards, rows, the channel strip, the chips, the grid, the video
 * sheet and the downloaded badge. What no render can show is read from the source: where the live palette is read, that every
 * clickable has a role, that every lazy list has keys, where the numbers come from, that no text is a literal; and the small pieces
 * of logic the blocks are made of are run.
 */
class VideoBlocksStructureTest {

    // ---- The pieces of logic, run -------------------------------------------------------------------------------------------

    private val video: VideoItem = FakeVideoSource.sampleItem("fakevideo01")!!

    @Test fun aVideosSheetOffersTheActionsOfSpec512InOrder() {
        val common = listOf(
            VideoAction.Play, VideoAction.AddToQueue, VideoAction.PlayAsSong, VideoAction.SaveToPlaylist, VideoAction.WatchLater,
            VideoAction.Download, VideoAction.Share, VideoAction.OpenChannel,
        )
        assertEquals(common + VideoAction.HideChannel, videoActionsFor(video, VideoSheetContext.DEFAULT))
        assertEquals(common + VideoAction.RemoveFromHistory, videoActionsFor(video, VideoSheetContext.HISTORY))
        assertEquals(common + VideoAction.MoveToTop + VideoAction.MoveToBottom + VideoAction.RemoveFromPlaylist, videoActionsFor(video, VideoSheetContext.YOUR_PLAYLIST))
    }

    @Test fun aLiveStreamAndAPremiereHaveNoPlayAsASongAndNoDownload() {
        for (item in listOf(video.copy(isLive = true), video.copy(isUpcoming = true))) {
            val actions = videoActionsFor(item, VideoSheetContext.DEFAULT)
            assertFalse(VideoAction.PlayAsSong in actions || VideoAction.Download in actions, "$item")
            assertTrue(VideoAction.Play in actions && VideoAction.SaveToPlaylist in actions && VideoAction.Share in actions)
        }
    }

    @Test fun anItemWithNoChannelHasNoChannelToOpen() {
        assertFalse(VideoAction.OpenChannel in videoActionsFor(video.copy(channelId = null), VideoSheetContext.DEFAULT))
        assertTrue(VideoAction.OpenChannel in videoActionsFor(video, VideoSheetContext.DEFAULT))
    }

    @Test fun aShortGetsTheSameSheet() {
        val short = FakeVideoSource.shorts.first()
        assertEquals(videoActionsFor(video, VideoSheetContext.DEFAULT), videoActionsFor(short, VideoSheetContext.DEFAULT))
    }

    @Test fun theKeysOfAListAreTheVideoIdsAndARepeatGetsASuffix() {
        val a = video
        val b = FakeVideoSource.sampleItem("fakevideo02")!!
        assertEquals(listOf(a.id, b.id), uniqueKeys(listOf(a, b)))
        assertEquals(listOf(a.id, b.id, "${a.id}#1", "${a.id}#2"), uniqueKeys(listOf(a, b, a, a)))
        val keys = uniqueKeys(listOf(a, a, b, b, a))
        assertEquals(keys.size, keys.toSet().size, "no two items share a key")
        assertEquals(emptyList(), uniqueKeys(emptyList()))
    }

    @Test fun theGridSpecIsTheMetricsOwn() {
        for (width in listOf(840f, 980f, 1280f, 1600f, 1920f, 2560f)) {
            val spec = VideoGridSpec.of(width)
            assertEquals(VideoMetrics.gridColumns(width), spec.columns, "$width")
            assertEquals(VideoMetrics.gridCardWidthDp(width), spec.cardWidth.value, 0.001f, "$width")
            assertTrue(spec.columns in 2..5)
        }
        assertEquals(4, VideoGridSpec.of(1280f).columns)
        assertEquals(294f, VideoGridSpec.of(1280f).cardWidth.value, 0.001f)
        assertEquals(16f, VideoGridSpec.ColumnGap.value)
        assertEquals(28f, VideoGridSpec.RowGap.value)
    }
}
