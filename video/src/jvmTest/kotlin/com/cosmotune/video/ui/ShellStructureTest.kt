package com.cosmotune.video.ui

import androidx.compose.runtime.saveable.SaverScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import com.cosmotune.video.graph.HostLinksRelay
import com.cosmotune.video.graph.HostMusicBridge
import com.cosmotune.video.nav.VideoRoute
import com.cosmotune.video.nav.VideoTab
import com.cosmotune.video.player.PlaybackUiState
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.shorts.ShortsOrigin
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.ui.shell.TopBarScroll
import com.cosmotune.video.ui.shell.VideoCapsuleModel
import com.cosmotune.video.ui.shell.VideoNavigator
import com.cosmotune.video.ui.shell.toCapsule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The shell of Video mode (plan task Y-14, step 6): what no render can show, read from the source, and the small pieces of logic
 * the shell is made of, run.
 *
 * Several tests pin the shape of lines that later tasks replace (the graph's slots, the nav host's branches, the two marker lines of
 * the phone shell). They hold the shape for as long as the line is what Y-14 wrote and let it go once the task that owns it has
 * replaced it: a replaced slot or branch only has to keep its place (its own line, a blank line around it).
 */
class ShellStructureTest {
    private fun read(path: String) = VideoSourceContract.read(path)
    private val shellDir = "video/src/jvmSharedMain/kotlin/com/cosmotune/video/ui/shell"
    private val desktopDir = "video/src/jvmSharedMain/kotlin/com/cosmotune/video/ui/desktop"
    private fun shell(name: String) = read("$shellDir/$name.kt")
    private fun desktop(name: String) = read("$desktopDir/$name.kt")

    // ---- The graph ------------------------------------------------------------------------------------------------------

    @Test fun theRelayForwardsToTheLinksAttachedNowAndToNothingAfterTheyLeave() {
        val relay = HostLinksRelay()
        val log = mutableListOf<String>()
        val host = VideoHostLinks(
            switchToMusic = { log += "switch" },
            playAsSong = { id, title, channel, thumb -> log += "song $id|$title|$channel|$thumb" },
            pauseMusic = { log += "pause" },
            pendingVideo = { PendingVideo("v1", 5L) },
            onPendingHandled = { log += "handled" },
        )
        relay.links.switchToMusic()
        assertTrue(log.isEmpty(), "nothing is attached: nothing happens")
        assertNull(relay.links.pendingVideo())
        relay.attach(host)
        relay.links.switchToMusic()
        relay.links.pauseMusic()
        relay.links.playAsSong("fakevideo01", "A title", "A channel", null)
        relay.links.onPendingHandled()
        assertEquals(PendingVideo("v1", 5L), relay.links.pendingVideo())
        assertEquals(listOf("switch", "pause", "song fakevideo01|A title|A channel|null", "handled"), log)
        val other = VideoHostLinks({}, { _, _, _, _ -> }, {}, { null }, {})
        relay.detach(other)
        relay.links.pauseMusic()
        assertEquals(5, log.size, "another host's detach does not detach this one")
        relay.detach(host)
        relay.links.pauseMusic()
        assertEquals(5, log.size, "a detached host hears nothing")
    }

    @Test fun theMusicBridgeHandsTheVideoOverAsASong() {
        var received: List<Any?>? = null
        val host = VideoHostLinks({}, { id, title, channel, thumb -> received = listOf(id, title, channel, thumb) }, {}, { null }, {})
        val item = FakeVideoSource.videos[0]
        HostMusicBridge(host).playAsSong(item)
        assertEquals(listOf(item.id, item.title, item.channelName.orEmpty(), item.thumbnailUrl), received)
        HostMusicBridge(host).playAsSong(item.copy(channelName = null))
        assertEquals("", received?.get(2))
    }

    // ---- The navigator --------------------------------------------------------------------------------------------------

    @Test fun theNavigatorFollowsTheStackItWraps() {
        val navigator = VideoNavigator()
        assertEquals(VideoRoute.Home, navigator.top)
        navigator.push(VideoRoute.History)
        assertEquals(VideoRoute.History, navigator.top)
        assertTrue(navigator.canPop)
        navigator.selectTab(VideoTab.LIBRARY)
        assertEquals(VideoRoute.Library, navigator.top)
        assertEquals(VideoTab.LIBRARY, navigator.tab)
        navigator.replaceTop(VideoRoute.Liked)
        assertEquals(VideoRoute.Liked, navigator.top)
        assertTrue(navigator.pop())
        assertFalse(navigator.pop())
        assertEquals(VideoRoute.Library, navigator.top)
    }

    @Test fun everyEntryOfTheStacksHasItsOwnKey() {
        val navigator = VideoNavigator()
        navigator.push(VideoRoute.Channel(FakeVideoSource.CHANNEL_1))
        navigator.push(VideoRoute.History)
        navigator.push(VideoRoute.Channel(FakeVideoSource.CHANNEL_1))
        navigator.push(VideoRoute.Channel(FakeVideoSource.CHANNEL_2))
        navigator.push(VideoRoute.Watch("fakevideo01"))
        val keys = navigator.pageKeys()
        assertEquals(4 + 5, keys.size, "four roots and five pages, no two alike, the same channel twice included")
        assertTrue(navigator.topPageKey() in keys)
        navigator.pop()
        assertTrue(navigator.topPageKey() in keys, "a page keeps its key while it stays in the stack")
    }

    @Test fun aPageKeepsItsKeyWhenTheWatchPageUnderItLeaves() {
        // Feed, video A, its channel, a video of that channel: A leaves the stack (one player), and the channel keeps its key,
        // so the nav host keeps its saved scroll for the way back.
        val navigator = VideoNavigator()
        navigator.push(VideoRoute.Watch("fakevideo01"))
        navigator.push(VideoRoute.Channel(FakeVideoSource.CHANNEL_1))
        val channelKey = navigator.topPageKey()
        navigator.push(VideoRoute.Watch("fakevideo02"))
        assertTrue(channelKey in navigator.pageKeys(), "the channel's entry is the same entry")
        assertTrue(navigator.pop())
        assertEquals(channelKey, navigator.topPageKey())
    }

    @Test fun aRelatedVideoTapReplacesTheWatchPageAndBackLeavesForTheOrigin() {
        // The owner's steps: open A from search results, tap B and then C in Up next, press Back.
        val navigator = VideoNavigator()
        navigator.push(VideoRoute.Search("lofi"))
        val searchKey = navigator.topPageKey()
        navigator.push(VideoRoute.Watch(FakeVideoSource.videos[0].id))
        navigator.push(VideoRoute.Watch(FakeVideoSource.videos[1].id))
        navigator.push(VideoRoute.Watch(FakeVideoSource.videos[2].id))
        assertEquals(VideoRoute.Watch(FakeVideoSource.videos[2].id), navigator.top)
        assertEquals(4 + 2, navigator.pageKeys().size, "the roots, the search and one watch page")
        assertTrue(navigator.pop())
        assertEquals(VideoRoute.Search("lofi"), navigator.top, "back leaves the watch page for the search it came from")
        assertEquals(searchKey, navigator.topPageKey(), "the same entry, with its scroll")
    }

    @Test fun theSaverKeepsTheWholeStackIncludingAShortsPage() {
        val navigator = VideoNavigator()
        navigator.push(VideoRoute.Watch("fakevideo01", 12_000))
        navigator.push(VideoRoute.Shorts(ShortsOrigin.Search("lofi: beats; 100%"), "fakeshort02", "seed-3"))
        navigator.selectTab(VideoTab.SUBSCRIPTIONS)
        navigator.push(VideoRoute.Shorts(ShortsOrigin.Channel(FakeVideoSource.CHANNEL_2), null, null))
        navigator.selectTab(VideoTab.HOME)
        val saved = with(VideoNavigator.Saver) { SaverScope { true }.save(navigator) }
        assertNotNull(saved)
        val restored = VideoNavigator.Saver.restore(saved)!!
        assertEquals(navigator.encode(), restored.encode())
        assertEquals(VideoRoute.Shorts(ShortsOrigin.Search("lofi: beats; 100%"), "fakeshort02", "seed-3"), restored.top)
        restored.selectTab(VideoTab.SUBSCRIPTIONS)
        assertEquals(VideoRoute.Shorts(ShortsOrigin.Channel(FakeVideoSource.CHANNEL_2), null, null), restored.top)
    }

    @Test fun aSavedStateThatCannotBeReadGivesAFreshStack() {
        val restored = VideoNavigator.Saver.restore("this is not a stack")!!
        assertEquals(VideoRoute.Home, restored.top)
        assertFalse(restored.canPop)
    }

    // ---- The capsule ----------------------------------------------------------------------------------------------------

    @Test fun theCapsuleShowsTheLoadedVideoAsASong() {
        val item = FakeVideoSource.videos[2]
        val playing = PlaybackUiState.Idle.copy(item = item, status = PlayerStatus.READY, playing = true, durationMs = 600_000).toCapsule()
        val song = assertNotNull(playing.song)
        assertEquals(item.id, song.videoId)
        assertEquals(item.title, song.title)
        assertEquals(item.channelName, song.artist, "the channel is the artist")
        assertEquals(item.thumbnailUrl, song.thumbnailUrl)
        assertTrue(playing.playing); assertFalse(playing.loading)
        assertEquals(600_000, playing.durationMs)
        val loading = PlaybackUiState.Idle.copy(item = item, status = PlayerStatus.LOADING).toCapsule()
        assertTrue(loading.loading)
        assertTrue(PlaybackUiState.Idle.copy(item = item, status = PlayerStatus.BUFFERING, playing = true).toCapsule().loading)
    }

    @Test fun theCapsuleIsGoneWhenNothingIsLoadedAndHasNoLineForALiveStream() {
        assertSame(VideoCapsuleModel.None, PlaybackUiState.Idle.toCapsule())
        val item = FakeVideoSource.videos[2]
        assertSame(VideoCapsuleModel.None, PlaybackUiState.Idle.copy(item = item, status = PlayerStatus.IDLE).toCapsule(), "stopped")
        assertSame(VideoCapsuleModel.None, PlaybackUiState.Idle.copy(item = null, status = PlayerStatus.READY).toCapsule())
        val live = PlaybackUiState.Idle.copy(item = item, status = PlayerStatus.READY, playing = true, durationMs = 5_000, live = true).toCapsule()
        assertEquals(0, live.durationMs, "no progress line for a live stream")
    }

    // ---- Rules of the whole shell ---------------------------------------------------------------------------------------

    @Test fun theScrollTrackerCountsWhatThePagesConsumeAndKeepsItPerPage() {
        val tracker = TopBarScroll()
        tracker.show("A")
        assertEquals(0f, tracker.offset)
        assertEquals(Offset.Zero, tracker.connection.onPostScroll(Offset(0f, -120f), Offset.Zero, NestedScrollSource.UserInput))
        assertEquals(120f, tracker.offset, "a list scrolled forward consumed a negative amount")
        tracker.connection.onPostScroll(Offset(0f, 50f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(70f, tracker.offset)
        tracker.connection.onPostScroll(Offset(0f, 500f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(0f, tracker.offset, "never negative")
        tracker.connection.onPostScroll(Offset(40f, 0f), Offset.Zero, NestedScrollSource.UserInput)
        assertEquals(0f, tracker.offset, "a sideways scroll does not count")
        tracker.connection.onPostScroll(Offset(0f, -90f), Offset.Zero, NestedScrollSource.UserInput)
        tracker.show("B")
        assertEquals(0f, tracker.offset, "another page starts at the top")
        tracker.connection.onPostScroll(Offset(0f, -10f), Offset.Zero, NestedScrollSource.UserInput)
        tracker.show("A")
        assertEquals(90f, tracker.offset, "the page that was left is as scrolled as it was")
        tracker.show("B")
        assertEquals(10f, tracker.offset)
    }
}
