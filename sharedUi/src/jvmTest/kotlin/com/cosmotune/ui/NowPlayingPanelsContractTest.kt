package com.cosmotune.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * What cannot be seen without a window, pinned by reading the source (there is no Compose UI test harness here and none is to
 * be added): the rules the lyrics, the queue, the sheets and the landscape layout of the new Now Playing were written under.
 */
class NowPlayingPanelsContractTest {

    // ---- the sheets and the back stack ------------------------------------------------------------------------------------

    @Test fun theSongsVideoKeepsTheScreenOnWhilePlayIsWantedNotOnlyWhileFramesMove() {
        val keepsOn = { shows: Boolean, playing: Boolean, loading: Boolean ->
            com.cosmotune.ui.nowplaying.nowPlayingVideoKeepsScreenOn(videoShowing = shows, isPlaying = playing, isLoading = loading)
        }
        assertTrue(keepsOn(true, true, false), "playing")
        assertTrue(keepsOn(true, false, true), "play pressed and the video buffering")
        assertFalse(keepsOn(true, false, false), "paused")
        assertFalse(keepsOn(false, true, false), "the video is not showing")
        assertFalse(keepsOn(false, false, true), "nothing shows while it buffers")
    }

}
