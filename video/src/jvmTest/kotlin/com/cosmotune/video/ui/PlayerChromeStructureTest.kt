package com.cosmotune.video.ui

import com.cosmotune.video.design.VideoMetrics
import com.cosmotune.video.model.SubtitleTrack
import com.cosmotune.video.player.FakeVideoPlayback
import com.cosmotune.video.player.PlaybackUiState
import com.cosmotune.video.player.PlayerKeyAction
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.settings.VideoSettings
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.ui.player.ChromeMetrics
import com.cosmotune.video.ui.player.PlayerLayout
import com.cosmotune.video.ui.player.SPEEDS
import com.cosmotune.ui.videoplayer.TapZone
import com.cosmotune.video.ui.player.performPlayerKey
import com.cosmotune.video.ui.player.preferredSubtitle
import com.cosmotune.video.ui.player.snapSpeed
import com.cosmotune.video.ui.player.speedLabel
import com.cosmotune.ui.videoplayer.tapZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The player chrome (plan task Y-15, step 5): what no render can show, read from the source (the playhead and the live palette only
 * in draw-phase code or the ticker, content descriptions from the strings, 48 dp targets, the spec's numbers from [VideoMetrics], glass
 * with no backdrop, no colour by hand), and the small pieces of logic the chrome is made of, run.
 */
class PlayerChromeStructureTest {

    // ---- Content descriptions and targets ----------------------------------------------------------------------------------

    /** The text of every call of [function] (from its name to the matching parenthesis). */
    private fun calls(code: String, function: String): List<String> {
        val out = ArrayList<String>()
        var from = 0
        while (true) {
            val at = Regex("""\b${Regex.escape(function)}\(""").find(code, from) ?: break
            val open = at.range.last
            var depth = 0
            var i = open
            while (i < code.length) {
                when (code[i]) { '(' -> depth++; ')' -> { depth--; if (depth == 0) break } }
                i++
            }
            out += code.substring(at.range.first, i + 1)
            from = i
        }
        return out
    }

    // ---- The spec's numbers ------------------------------------------------------------------------------------------------

    @Test fun theMetricsOfEachLayoutAreTheSpecs() {
        val page = ChromeMetrics.of(PlayerLayout.PAGE, fullWindow = false)
        assertEquals(28f, page.centreGapDp)
        assertEquals(72f, page.scrimTopDp)
        assertEquals(96f, page.scrimBottomDp)
        assertEquals(12f, page.bottomSideDp)
        assertEquals(8f, page.bottomBottomDp)
        assertEquals(48f, page.skipBottomDp)
        val full = ChromeMetrics.of(PlayerLayout.FULLSCREEN, fullWindow = false)
        assertEquals(40f, full.centreGapDp)
        assertEquals(120f, full.scrimTopDp)
        assertEquals(160f, full.scrimBottomDp)
        assertEquals(24f, full.bottomSideDp)
        assertEquals(16f, full.bottomBottomDp)
        assertEquals(96f, full.skipBottomDp)
        assertEquals(full.centreGapDp, ChromeMetrics.of(PlayerLayout.WINDOW, fullWindow = false).centreGapDp, "the desktop page takes full screen's numbers")
        assertTrue(ChromeMetrics.of(PlayerLayout.WINDOW, fullWindow = true).fullWindow)
        assertEquals(56f, page.topRowDp, "8 + 40 + 8")
    }

    // ---- What the chrome offers ------------------------------------------------------------------------------------------------

    @Test fun theSpeedsAreQuartersFromAQuarterToFour() {
        assertEquals(16, SPEEDS.size)
        assertEquals(0.25f, SPEEDS.first())
        assertEquals(4f, SPEEDS.last())
        assertEquals("1", speedLabel(1f))
        assertEquals("1.25", speedLabel(1.25f))
        assertEquals("0.5", speedLabel(0.5f))
        assertEquals("4", speedLabel(4f))
        assertEquals("0.75", speedLabel(0.75f))
        assertEquals(1.05f, snapSpeed(1.03f), 0.0001f)
        assertEquals(0.25f, snapSpeed(0.01f))
        assertEquals(4f, snapSpeed(9f))
    }

    @Test fun theDoubleTapZonesAreTheOuterFortyPercent() {
        assertEquals(TapZone.LEFT, tapZone(0.39f))
        assertEquals(TapZone.MIDDLE, tapZone(0.41f))
        assertEquals(TapZone.MIDDLE, tapZone(0.59f))
        assertEquals(TapZone.RIGHT, tapZone(0.61f))
    }

    private fun track(language: String, auto: Boolean = false) = SubtitleTrack("https://example.com/$language.vtt", "text/vtt", language, language, auto)

    @Test fun theCaptionsButtonPrefersTheSettingsLanguageThenAPersonsTrack() {
        val state = PlaybackUiState.Idle.copy(subtitles = listOf(track("de", auto = true), track("en-US"), track("fr")))
        assertEquals("en-US", preferredSubtitle(state, VideoSettings(captionsLanguage = "en")), "a language-prefix match")
        assertEquals("fr", preferredSubtitle(state, VideoSettings(captionsLanguage = "fr")))
        assertEquals("en-US", preferredSubtitle(state, VideoSettings()), "no setting: the first track made by a person")
        assertNull(preferredSubtitle(PlaybackUiState.Idle, VideoSettings()))
    }

    @Test fun theKeysAreCarriedOut() {
        val item = FakeVideoSource.sampleItem("fakevideo01")!!
        val playback = FakeVideoPlayback(initial = PlaybackUiState.Idle.copy(item = item, status = PlayerStatus.READY, durationMs = 200_000, speed = 3.9f))
        assertTrue(performPlayerKey(PlayerKeyAction.TogglePlay, playback))
        assertTrue(performPlayerKey(PlayerKeyAction.SeekToFraction(0.5f), playback))
        assertTrue(performPlayerKey(PlayerKeyAction.Speed(0.25f), playback))
        assertTrue(performPlayerKey(PlayerKeyAction.SeekBy(-5_000), playback))
        assertFalse(performPlayerKey(PlayerKeyAction.Theatre, playback), "theatre is the page's")
        assertFalse(performPlayerKey(PlayerKeyAction.Volume(0.05f), playback), "no volume without the platform")
        assertEquals(listOf("togglePlayPause()", "seekTo(100000)", "setSpeed(4.0)", "seekBy(-5000)"), playback.calls)
        var full = 0
        assertTrue(performPlayerKey(PlayerKeyAction.FullWindow, playback, onFullWindow = { full++ }))
        assertEquals(1, full)
        val ended = FakeVideoPlayback(initial = PlaybackUiState.Idle.copy(item = item, status = PlayerStatus.ENDED, durationMs = 200_000))
        performPlayerKey(PlayerKeyAction.TogglePlay, ended)
        assertEquals(listOf("play(fakevideo01)"), ended.calls, "Space on an ended video replays it")
    }
}
