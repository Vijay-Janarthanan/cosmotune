package com.cosmotune.video.ui.player

import com.cosmotune.media.segments.FakeSegmentProvider
import com.cosmotune.video.library.FakeVideoLibrary
import com.cosmotune.video.player.FakeVideoPlayerEngine
import com.cosmotune.video.player.FirstStreamChooser
import com.cosmotune.video.player.NoSegmentDecider
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.controller.VideoPlayerController
import com.cosmotune.video.settings.FakeVideoSettingsRepository
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.source.VideoSourceError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class EmbeddedSessionTest {
    private fun TestScope.blockedVideo(): VideoPlayerController {
        val source = FakeVideoSource()
        val controller = VideoPlayerController(
            source, FakeVideoPlayerEngine(), FakeVideoLibrary(), FakeVideoSettingsRepository(),
            FakeSegmentProvider(), FirstStreamChooser, NoSegmentDecider(), { false }, backgroundScope,
            embeddedEnabled = true,
        ) { FakeVideoSource.NOW_MS + testScheduler.currentTime }
        source.failNext(VideoSourceError.BotCheck("private-provider-detail"))
        controller.play("fakevideo01", 42_700)
        runCurrent()
        return controller
    }

    private fun prefix(html: String) = html.substringAfter("console.log('").substringBefore("'")

    @Test fun onlyTheActiveFrameCanReportPlaybackAndTheOfficialControlsRemainVisible() = runTest {
        val controller = blockedVideo()
        val host = assertNotNull(controller.state.value.embedded)
        val first = EmbeddedYoutubeSession(host, false, 1f)
        val html = first.html("https://com.cosmotune.app")
        val id = prefix(html)
        assertTrue(id.startsWith("CosmotuneYT "))
        assertTrue("controls:1" in html && "start:42" in html && "videoId:'fakevideo01'" in html)
        assertFalse("private-provider-detail" in html)
        assertFailsWith<IllegalArgumentException> { first.html("https://host/'evil") }
        first.onMessage("CosmotuneYT state 1 999999 999999")
        first.onMessage(id + "state 1 -99 60000")
        first.onMessage(id + "state 1 NaN 60000")
        assertFalse(controller.state.value.playing)
        first.onMessage(id + "ready")
        first.onMessage(id + "state 3 0 60000")
        assertEquals(42_700L, controller.positionMs())
        first.onMessage(id + "state 1 46321 60000")
        assertTrue(controller.state.value.playing)
        first.close()
        assertFalse(controller.state.value.playing)
        val second = EmbeddedYoutubeSession(host, false, 1f)
        val next = second.html("http://127.0.0.1:54676")
        assertTrue("start:46" in next && "widget_referrer:" in next)
        first.onMessage(id + "error 150")
        second.onMessage(id + "error 150")
        assertNull(controller.state.value.error)
        second.onMessage(prefix(next) + "error 150")
        assertEquals(150, controller.state.value.embeddedErrorCode)
        assertNull(controller.state.value.embedded)
        assertEquals(PlayerStatus.ERROR, controller.state.value.status)
    }

    @Test fun timeoutStartsWhenTheVisibleFrameLoadsAndLateMessagesAreIgnored() = runTest {
        val controller = blockedVideo()
        val session = EmbeddedYoutubeSession(assertNotNull(controller.state.value.embedded), false, 1f)
        backgroundScope.launch { session.awaitReady() }
        advanceTimeBy(30_000)
        assertFalse(controller.state.value.embeddedFailed)
        val id = prefix(session.html("https://com.cosmotune.tv"))
        advanceTimeBy(26_000)
        assertTrue(controller.state.value.embeddedFailed)
        session.onMessage(id + "state 1 45000 60000")
        assertFalse(controller.state.value.playing)
    }
}
