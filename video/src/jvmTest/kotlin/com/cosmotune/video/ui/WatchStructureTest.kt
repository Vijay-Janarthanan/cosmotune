package com.cosmotune.video.ui

import androidx.compose.ui.geometry.Rect
import com.cosmotune.video.library.HistoryEntry
import com.cosmotune.video.model.Description
import com.cosmotune.video.model.DescriptionLink
import com.cosmotune.video.model.ListItem
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.model.StreamSet
import com.cosmotune.video.player.PictureInPictureState
import com.cosmotune.video.player.RelatedState
import com.cosmotune.video.player.VideoScale
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.ui.watch.EscHint
import com.cosmotune.video.ui.watch.PipUpdater
import com.cosmotune.video.ui.watch.UpNextShow
import com.cosmotune.video.ui.watch.WatchChip
import com.cosmotune.video.ui.watch.WatchRules
import com.cosmotune.video.ui.watch.descriptionLinks
import com.cosmotune.video.ui.watch.watchChips
import com.cosmotune.video.ui.watch.watchFrameScale
import com.cosmotune.video.ui.watch.watchedFractions
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The watch page (plan task Y-19, step 7): what no render can show, read from the source (the branch line, the shell's
 * picture-in-picture line, the full window's Escape, the page's keys, the playhead never read, the look's rules), and the page's
 * decisions, run (auto-enter on and off, the chips of a live stream, the start of a page, full screen and the turned phone, the keys,
 * the description's links, the offline stand-in, the side column's segments).
 */
class WatchStructureTest {

    private val video = FakeVideoSource.videos[0]
    private val live = video.copy(id = "fakelive01", isLive = true, durationSec = null)
    private val upcoming = video.copy(id = "fakeupcoming01", isUpcoming = true)

    @Test fun theatreFitsTheFullPictureAndLeavesScrollableMetadataOnShortWindows() {
        assertEquals(VideoScale.FIT, watchFrameScale(fill = true, theatre = true))
        assertEquals(VideoScale.FILL, watchFrameScale(fill = true, theatre = false))
        assertEquals(VideoScale.FIT, watchFrameScale(fill = false, theatre = false))
        assertEquals(375f, WatchRules.theatreHeightDp(1700f, 500f, 16f / 9f))
        assertEquals(240f, WatchRules.theatrePanelsDp(500f, 375f + 230f))
        assertEquals(160f, WatchRules.theatrePanelsDp(160f, 200f))
        assertEquals(480f, WatchRules.theatrePanelsDp(1200f, 720f))
    }

    @Test fun sparseDetailsKeepTheSameVideosTitleAndChannelOnly() {
        val known = video.copy(title = "Full title", channelName = "Channel", snippet = "First line")
        val partial = known.copy(title = " ", channelName = null, snippet = null)
        assertEquals(known, WatchRules.displayItem(known.id, partial, known))
        assertEquals(partial, WatchRules.displayItem(known.id, partial, known.copy(id = "other")))
        assertEquals(null, WatchRules.displayItem("other", partial, known))
    }

    // ---- Picture-in-picture ----------------------------------------------------------------------------------------------

    private class RecordingPip : PictureInPictureState {
        val sent = mutableListOf<String>()
        override val supported: Boolean get() = true
        override val active: Boolean get() = false
        override fun update(enabled: Boolean, aspectWidth: Int, aspectHeight: Int, sourceRect: Rect?) {
            sent += "$enabled $aspectWidth:$aspectHeight ${sourceRect?.let { "${it.left.toInt()},${it.top.toInt()},${it.right.toInt()},${it.bottom.toInt()}" }}"
        }
    }

    @Test fun autoEnterIsSentOnlyWhenSomethingChangesAndGoesOffOnLeavingAndWhilePaused() {
        val pip = RecordingPip()
        val updater = PipUpdater(pip)
        updater.update(enabled = true, aspect = 16f / 9f)
        updater.update(enabled = true, aspect = 16f / 9f)
        assertEquals(listOf("true 1778:1000 null"), pip.sent, "once for one wish")
        updater.bounds(Rect(0f, 63f, 1080f, 670f))
        updater.bounds(Rect(0f, 63f, 1080f, 670f))
        assertEquals("true 1778:1000 0,63,1080,670", pip.sent.last(), "the player's bounds are the source rectangle, sent once")
        assertEquals(2, pip.sent.size)
        updater.update(enabled = false, aspect = 16f / 9f)
        assertEquals("false 1778:1000 0,63,1080,670", pip.sent.last(), "paused: off, with the shape kept for the button")
        updater.update(enabled = true, aspect = 9f / 16f)
        assertEquals("true 563:1000 0,63,1080,670", pip.sent.last(), "a vertical video's shape")
        updater.leave()
        assertEquals("false 563:1000 0,63,1080,670", pip.sent.last(), "leaving the page turns auto-enter off")
    }

    @Test fun aPageFadingIntoTheNextVideosPageDoesNotTurnOffWhatTheNewOneTurnedOn() {
        val pip = RecordingPip()
        val old = PipUpdater(pip)
        val next = PipUpdater(pip)
        old.update(enabled = true, aspect = 16f / 9f)
        next.update(enabled = true, aspect = 16f / 9f)
        val before = pip.sent.size
        old.leave()
        assertEquals(before, pip.sent.size, "the old page leaves: the new one spoke last")
        next.leave()
        assertEquals("false 1778:1000 null", pip.sent.last())
    }

    // ---- Full screen, the full window and the keys ---------------------------------------------------------------------------

    @Test fun theEscapeHintHidesWithTheControlsAndComesBackWhenThePointerMoves() {
        var now = 1_000L
        val hint = EscHint { now }
        assertTrue(hint.shown)
        assertEquals(3_000L, hint.remaining())
        now += 2_000
        hint.poke()
        assertEquals(3_000L, hint.remaining(), "a move while shown moves the deadline")
        now += 3_000
        assertTrue(hint.remaining() <= 0)
        hint.hide()
        assertFalse(hint.shown)
        hint.poke()
        assertTrue(hint.shown, "a move shows it again")
    }

    // ---- The start of a page ---------------------------------------------------------------------------------------------

    @Test fun theOfflineStandInIsTheDetailsWithNoStream() = runBlocking {
        val details = FakeVideoSource().details(video.id)
        assertFalse(WatchRules.isOfflineStandIn(details))
        val standIn = details.copy(streams = StreamSet(emptyList(), emptyList(), emptyList(), null, null, null, emptyMap(), null), related = emptyList())
        assertTrue(WatchRules.isOfflineStandIn(standIn))
        val short = FakeVideoSource.shorts[0]
        val withShort = details.copy(related = listOf(ListItem.Video(short), ListItem.Video(video), ListItem.Video(video)))
        assertEquals(listOf(short, video), WatchRules.relatedVideos(withShort, hideShorts = false), "videos only, each once")
        assertEquals(listOf(video), WatchRules.relatedVideos(withShort, hideShorts = true), "Hide Shorts leaves them out")
        assertEquals(emptyList(), WatchRules.relatedVideos(null, hideShorts = false))
    }

    @Test fun upNextIsNeverLeftOutSilentlyForAVideoThatLoaded() {
        val list = listOf(video)
        fun show(related: List<VideoItem>, offline: Boolean = false, hasDetails: Boolean = true, failed: Boolean = false, state: RelatedState = RelatedState.IDLE) =
            WatchRules.upNext(related, offline, hasDetails, failed, state)
        assertEquals(UpNextShow.LIST, show(list), "the list when there is one")
        assertEquals(UpNextShow.LIST, show(list, state = RelatedState.LOADING), "a list that is there wins over the state")
        assertEquals(UpNextShow.NONE, show(list, offline = true), "a download has no suggestions")
        assertEquals(UpNextShow.NONE, show(emptyList(), offline = true))
        assertEquals(UpNextShow.LOADING, show(emptyList(), hasDetails = false), "the skeleton while the details load")
        assertEquals(UpNextShow.NONE, show(emptyList(), hasDetails = false, failed = true), "a video that failed to load has no section")
        assertEquals(UpNextShow.LOADING, show(emptyList(), state = RelatedState.LOADING), "the skeleton while the second request runs")
        assertEquals(UpNextShow.FAILED, show(emptyList(), state = RelatedState.FAILED))
        assertEquals(UpNextShow.EMPTY, show(emptyList(), state = RelatedState.EMPTY))
        assertEquals(UpNextShow.EMPTY, show(emptyList()), "a loaded video with nothing to show says so")
    }

    // ---- The blocks ------------------------------------------------------------------------------------------------------

    @Test fun aLiveStreamOrAPremiereHasNoDownloadAndNoPlayAsASongChip() {
        assertEquals(
            listOf(WatchChip.LIKES, WatchChip.DISLIKES, WatchChip.SAVE, WatchChip.WATCH_LATER, WatchChip.DOWNLOAD, WatchChip.SHARE, WatchChip.PLAY_AS_SONG),
            watchChips(video, likes = 1200, dislikes = 30, wide = false),
            "the order of spec 5.4",
        )
        for (item in listOf(live, upcoming)) {
            val chips = watchChips(item, likes = 10, dislikes = null, wide = false)
            assertFalse(WatchChip.DOWNLOAD in chips, "${item.id}: no Download")
            assertFalse(WatchChip.PLAY_AS_SONG in chips, "${item.id}: no Play as a song")
            assertFalse(WatchChip.DISLIKES in chips)
        }
        assertFalse(WatchChip.LIKES in watchChips(video, likes = null, dislikes = null, wide = false), "no count, no chip")
        assertEquals(WatchChip.THEATRE, watchChips(video, null, null, wide = true).last(), "the wide page's theatre chip")
    }

    @Test fun theDescriptionKeepsOnlyLinksItCanDraw() {
        val text = "Intro at 0:42, more at https://example.org and a bad one."
        val links = listOf(
            DescriptionLink(37, 56, "https://example.org/far", null),       // past the end
            DescriptionLink(9, 13, null, 42_000),
            DescriptionLink(23, 42, "https://example.org", null),
            DescriptionLink(25, 30, "https://example.org/overlap", null),   // overlaps the one before
            DescriptionLink(47, 50, "javascript:alert(1)", null),           // not on the web
            DescriptionLink(5, 5, null, 1_000),                             // empty
        )
        val kept = descriptionLinks(Description(text, links))
        assertEquals(listOf(9 to 13, 23 to 42), kept.map { it.start to it.end })
        assertEquals(42_000L, kept[0].timestampMs)
    }

    @Test fun theWatchedBarsComeFromTheHistory() {
        val other = FakeVideoSource.videos[1]
        val history = listOf(
            HistoryEntry(video, lastWatchedMs = 1, positionMs = 300_000, durationMs = 600_000, watchCount = 1),
            HistoryEntry(other, lastWatchedMs = 1, positionMs = 5_000, durationMs = 600_000, watchCount = 1),
        )
        assertEquals(mapOf(video.id to 0.5f), watchedFractions(listOf(video, other), history), "under 10 s: no bar")
        assertEquals(emptyMap(), watchedFractions(emptyList(), history))
    }

}
