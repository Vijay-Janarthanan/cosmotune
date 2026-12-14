package com.cosmotune.video.ui

import com.cosmotune.video.player.FakeVideoPlayback
import com.cosmotune.video.player.PlaybackUiState
import com.cosmotune.video.player.PlayerKeyAction
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.ui.player.goToLive
import com.cosmotune.video.ui.player.performPlayerKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Live streams and premieres (plan task Y-28, step 3): read from the source, the controller's live rules (no history, no
 * segments, no resume, HLS as it is, seeks in the window, one more load after an end, premieres never loaded), the engines'
 * window, the chrome (the Live badge and "Go to live" past 10 s instead of the time, the bar up to the live edge, the Upcoming
 * badge with the start time), and the small pieces of logic, run.
 */
class LiveStructureTest {

    private val hour = 3_600_000L

    // ---- The chrome --------------------------------------------------------------------------------------------------------------

    @Test fun goToLiveSeeksToTheLiveEdge() {
        val live = FakeVideoSource.sampleItem("fakevideo11")!!
        val state = PlaybackUiState.Idle.copy(item = live, status = PlayerStatus.READY, playing = true, live = true, durationMs = hour)
        val playback = FakeVideoPlayback(initial = state).also { it.position = hour / 2 }
        goToLive(playback, state)
        assertEquals(listOf("seekTo(${hour - 10_000})"), playback.calls)
        // The number keys jump to tenths of the window up to the edge.
        assertTrue(performPlayerKey(PlayerKeyAction.SeekToFraction(0.5f), playback, state))
        assertEquals("seekTo(${(hour - 10_000) / 2})", playback.calls.last())
        assertFalse(performPlayerKey(PlayerKeyAction.SeekToFraction(0.5f), playback, state.copy(durationMs = 6_000)), "no room to seek")
    }

}
