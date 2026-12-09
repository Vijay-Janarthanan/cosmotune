package com.cosmotune.ui

import com.cosmotune.ui.nowplaying.NowPlayingVideoChoice
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Turning the video off in Now Playing holds after Now Playing is closed and opened again, and after the app restarts. */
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

    @Test fun aChoiceKeptFromAnEarlierRunWinsOverReducedMotion() {
        val restarted by NowPlayingVideoChoice.state(reduced = false, kept = true)
        assertTrue(restarted, "Off chosen before the restart")
        val keptOn by NowPlayingVideoChoice.state(reduced = true, kept = false)
        assertFalse(keptOn, "On chosen before the restart, even with reduced motion")
    }

    @Test fun choosingWritesTheChoiceToTheSettings() {
        var written: Boolean? = null
        var hidden by NowPlayingVideoChoice.state(reduced = false, kept = null) { written = it }
        hidden = true
        assertEquals(true, written)
    }

    @Test fun nowPlayingKeepsTheChoiceOutsideTheScreen() {
        val screen = SourceContract.code(SourceContract.read("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/nowplaying/CosmoNowPlaying.kt"))
        assertTrue(screen.contains("var videoHidden by NowPlayingVideoChoice.state(reduced, keptVideoOff) { shell?.settings?.setNowPlayingVideoOff(it) }"))
        assertTrue(screen.contains("shell?.settings?.nowPlayingVideoOff?.collectAsStateWithLifecycle()"), "kept across restarts in the look settings")
        assertFalse(screen.contains("var videoHidden by rememberSaveable"), "a saveable is dropped when Now Playing is closed")
    }
}
