package com.cosmotune.ui

import com.cosmotune.ui.nowplaying.NowPlayingVideoChoice
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Turning the video off in Now Playing holds after Now Playing is closed and opened again (the screen leaves composition). */
class NowPlayingVideoChoiceTest {
    @AfterTest fun reset() = NowPlayingVideoChoice.reset()

    @Test fun untilChosenTheVideoFollowsReducedMotion() {
        NowPlayingVideoChoice.reset()
        var hidden by NowPlayingVideoChoice.state(reduced = true)
        assertTrue(hidden)
        val plain by NowPlayingVideoChoice.state(reduced = false)
        assertFalse(plain)
        hidden = true
        assertEquals(true, NowPlayingVideoChoice.state(reduced = false).let { val v by it; v })
    }

    @Test fun offStaysOffForTheNextNowPlaying() {
        run { var hidden by NowPlayingVideoChoice.state(reduced = false); hidden = true }
        // A new Now Playing (collapsed and reopened) reads the same choice.
        val reopened by NowPlayingVideoChoice.state(reduced = false)
        assertTrue(reopened)
    }

    @Test fun nowPlayingKeepsTheChoiceOutsideTheScreen() {
        val screen = SourceContract.code(SourceContract.read("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/nowplaying/CosmoNowPlaying.kt"))
        assertTrue(screen.contains("var videoHidden by NowPlayingVideoChoice.state(reduced)"))
        assertFalse(screen.contains("var videoHidden by rememberSaveable"), "a saveable is dropped when Now Playing is closed")
    }
}
