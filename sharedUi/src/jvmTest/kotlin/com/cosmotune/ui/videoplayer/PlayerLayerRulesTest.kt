package com.cosmotune.ui.videoplayer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The one player layer's rules (the player-controls board the owner approved on 2026-11-30). */
class PlayerLayerRulesTest {

    // ---- what a tap does: by the pointer, never by the layout --------------------------------------------------------------

    @Test fun aTouchTapShowsTheControlsAndNeverPausesInAnyLayout() {
        for (layout in PlayerLayerLayout.entries) for (x in listOf(0.1f, 0.5f, 0.9f)) {
            assertEquals(PictureAction.TOGGLE_CONTROLS, pictureAction(PointerKind.TOUCH, PictureTap.SINGLE, x, layout), "touch tap at $x on $layout")
        }
    }

    @Test fun aMouseClickPlaysOrPausesInAnyLayout() {
        for (layout in PlayerLayerLayout.entries) {
            assertEquals(PictureAction.PLAY_PAUSE, pictureAction(PointerKind.MOUSE, PictureTap.SINGLE, 0.5f, layout))
            assertEquals(PictureAction.TOGGLE_FULL_SCREEN, pictureAction(PointerKind.MOUSE, PictureTap.DOUBLE, 0.1f, layout), "a double click is full screen, wherever it lands")
        }
    }

    @Test fun aTouchDoubleTapSkipsOnTheSidesAndIsATapInTheMiddle() {
        for (layout in PlayerLayerLayout.entries) {
            assertEquals(PictureAction.SKIP_BACK, pictureAction(PointerKind.TOUCH, PictureTap.DOUBLE, 0.2f, layout))
            assertEquals(PictureAction.SKIP_AHEAD, pictureAction(PointerKind.TOUCH, PictureTap.DOUBLE, 0.8f, layout))
            assertEquals(PictureAction.TOGGLE_CONTROLS, pictureAction(PointerKind.TOUCH, PictureTap.DOUBLE, 0.5f, layout))
        }
    }

    @Test fun whileLockedEveryTapOnlyBringsBackTheUnlockButton() {
        for (kind in PointerKind.entries) for (tap in PictureTap.entries) {
            assertEquals(PictureAction.SHOW_UNLOCK, pictureAction(kind, tap, 0.8f, PlayerLayerLayout.FULL, locked = true))
        }
    }

    @Test fun theSkipZonesAreTheOuterFortyPercent() {
        assertEquals(TapZone.LEFT, tapZone(0.39f))
        assertEquals(TapZone.MIDDLE, tapZone(0.41f))
        assertEquals(TapZone.MIDDLE, tapZone(0.59f))
        assertEquals(TapZone.RIGHT, tapZone(0.61f))
    }

    @Test fun doubleTapSkipsAddUpWhileTheyKeepComing() {
        val first = nextSkipRun(null, forward = true, stepMs = 10_000, nowMs = 1_000)
        assertEquals(10_000, first.totalMs)
        val second = nextSkipRun(first, forward = true, stepMs = 10_000, nowMs = 1_500)
        assertEquals(20_000, second.totalMs, "keep tapping to add more")
        val late = nextSkipRun(second, forward = true, stepMs = 10_000, nowMs = 1_500 + SKIP_RUN_MS)
        assertEquals(10_000, late.totalMs, "a pause starts a new run")
        val back = nextSkipRun(second, forward = false, stepMs = 10_000, nowMs = 1_600)
        assertEquals(10_000, back.totalMs, "the other way starts a new run")
        assertTrue(continuesSkipRun(second, 0.9f, 1_700), "a single tap on its side carries it on")
        assertFalse(continuesSkipRun(second, 0.5f, 1_700), "the middle does not")
        assertFalse(continuesSkipRun(second, 0.1f, 1_700), "nor the other side")
        assertFalse(continuesSkipRun(null, 0.9f, 1_700))
    }

    // ---- chapters -------------------------------------------------------------------------------------------------------------

    private val chapters = listOf(
        PlayerChapter(0, "Why one sheet"), PlayerChapter(80_000, "Cutting the frame"), PlayerChapter(186_000, "Gluing up the shelves"),
        PlayerChapter(320_000, "Sanding and oil"),
    )

    @Test fun theChapterAtATimeIsTheLastToStartByThen() {
        assertEquals(0, chapterIndexAt(chapters, 0))
        assertEquals(1, chapterIndexAt(chapters, 81_000))
        assertEquals(2, chapterIndexAt(chapters, 186_000))
        assertEquals(3, chapterIndexAt(chapters, 484_000))
        assertEquals(-1, chapterIndexAt(listOf(PlayerChapter(5_000, "Late start")), 1_000))
        assertEquals(-1, chapterIndexAt(emptyList(), 1_000))
    }

    @Test fun theSpansCoverTheBarInChapterOrder() {
        val spans = chapterSpans(chapters, 484_000)
        assertEquals(4, spans.size)
        assertEquals(0f, spans.first().start)
        assertEquals(1f, spans.last().endInclusive)
        spans.zipWithNext().forEach { (a, b) -> assertEquals(a.endInclusive, b.start) }
        assertEquals(80_000f / 484_000f, spans[1].start, 1e-6f)
        assertEquals(1, spanAt(spans, 0.2f))
        assertEquals(3, spanAt(spans, 1f), "the very end is the last chapter")
    }

    @Test fun oneOrNoChapterIsTheWholeBar() {
        assertEquals(listOf(0f..1f), chapterSpans(emptyList(), 100_000))
        assertEquals(listOf(0f..1f), chapterSpans(listOf(PlayerChapter(0, "Only")), 100_000))
        assertEquals(listOf(0f..1f), chapterSpans(chapters, 0), "no length yet")
    }

    @Test fun chaptersPastTheEndOrRepeatedMakeNoSpan() {
        val odd = listOf(PlayerChapter(0, "A"), PlayerChapter(50_000, "B"), PlayerChapter(50_000, "B again"), PlayerChapter(200_000, "After the end"))
        assertEquals(2, chapterSpans(odd, 100_000).size)
    }

    @Test fun thePiecesLeaveTheGapBetweenChaptersAndTouchTheEnds() {
        val pieces = chapterPieces(listOf(0f..0.25f, 0.25f..0.75f, 0.75f..1f), width = 400f, gap = 4f)
        assertEquals(listOf(0f to 98f, 102f to 298f, 302f to 400f), pieces)
        val widths = pieces.map { it.second - it.first }
        assertEquals(400f - 2 * 4f, widths.sum(), "the bar less one gap between each pair of chapters")
    }

    @Test fun aChapterTooShortForItsGapsIsLeftOut() {
        val pieces = chapterPieces(listOf(0f..0.5f, 0.5f..0.502f, 0.502f..1f), width = 200f, gap = 4f)
        assertEquals(2, pieces.size)
    }

    @Test fun theChapterKeysJumpToTheNextAndBackToThisOrTheOneBefore() {
        assertEquals(186_000, chapterJump(chapters, 100_000, forward = true))
        assertEquals(80_000, chapterJump(chapters, 100_000, forward = false), "well into a chapter: its start")
        assertEquals(0, chapterJump(chapters, 81_000, forward = false), "just after its start: the one before")
        assertNull(chapterJump(chapters, 400_000, forward = true), "none after the last")
        assertNull(chapterJump(emptyList(), 10_000, forward = true))
    }

    // ---- fitting at narrow widths -----------------------------------------------------------------------------------------------

    @Test fun everythingShowsWhenItFits() {
        val fit = fitControls(listOf(ControlSlot("a", 40f), ControlSlot("b", 40f)), 80f)
        assertEquals(listOf("a", "b"), fit.shown)
        assertTrue(fit.overflow.isEmpty())
    }

    @Test fun whatDoesNotFitGoesIntoMoreNeverAway() {
        val slots = listOf(
            ControlSlot("play", 40f, keep = true), ControlSlot("next", 40f, priority = 5), ControlSlot("autoplay", 50f, priority = 0),
            ControlSlot("captions", 40f, priority = 7), ControlSlot("settings", 40f, keep = true), ControlSlot("pip", 40f, priority = 3),
            ControlSlot("full", 40f, keep = true),
        )
        val fit = fitControls(slots, 240f)
        assertEquals(slots.map { it.id }.toSet(), (fit.shown + fit.overflow).toSet(), "every button is somewhere")
        assertTrue(fit.shown.containsAll(listOf("play", "settings", "full")), "kept ones always show")
        assertTrue("autoplay" in fit.overflow, "the lowest goes first")
        assertTrue("captions" in fit.shown, "the highest stays")
        val used = slots.filter { it.id in fit.shown }.sumOf { it.widthDp.toDouble() } + 40.0
        assertTrue(used <= 240.0, "with More they fit: $used")
        assertEquals(fit.shown, slots.map { it.id }.filter { it in fit.shown }, "in their own order")
    }

    @Test fun theDesktopRowAt360DpKeepsPlaySettingsAndFullScreen() {
        val spec = PlayerSpec(
            title = "A garden bench in a weekend", playing = true, position = { 0L }, durationMs = 60_000, onPlayPause = {}, onSeek = {},
            onNext = {}, captions = PlayerCaptions(false, true) {}, onPip = {}, theatre = PlayerToggle(false) {}, autoplay = PlayerToggle(true) {},
            volume = PlayerVolume({ 0.5f }, {}, false) {}, onFullScreen = {},
        )
        val fit = fitControls(deskSlots(spec), 360f - 32f - 96f)
        assertTrue(fit.shown.containsAll(listOf("play", "settings", "full")))
        assertTrue(fit.overflow.isNotEmpty())
        assertEquals(deskSlots(spec).size, fit.shown.size + fit.overflow.size)
        val wide = fitControls(deskSlots(spec), 1280f - 32f - 96f)
        assertTrue(wide.overflow.isEmpty(), "everything fits at 1280 dp")
    }

    @Test fun theMiddleButtonsCloseUpThenDropTheQueue() {
        assertEquals(44f, centreGap(800f, listOf(48f, 56f, 72f, 56f, 48f), 44f, 12f))
        val tight = centreGap(328f, listOf(48f, 56f, 72f, 56f, 48f), 44f, 12f)
        assertTrue(tight in 12f..44f, "closer at 328 dp: $tight")
        assertEquals(-1f, centreGap(260f, listOf(48f, 56f, 72f, 56f, 48f), 44f, 12f), "previous and next go when even 12 dp does not fit")
    }

    // ---- words ------------------------------------------------------------------------------------------------------------------

    @Test fun timesAndSpeedsReadPlainly() {
        assertEquals("1:21 / 8:04", timeLine(81_000, 484_000))
        assertEquals("1:02:03", timeText(3_723_000))
        assertEquals("0:00", timeText(-5))
        assertEquals("1x", speedText(1f))
        assertEquals("1.5x", speedText(1.5f))
        assertEquals("0.75x", speedText(0.75f))
    }

    @Test fun aSwipeAcrossThePictureMovesTwoMinutesAtMost() {
        assertEquals(720_000L, swipeSeekTarget(600_000, 1f, 5_400_000))
        assertEquals(540_000L, swipeSeekTarget(600_000, -0.5f, 5_400_000))
        assertEquals(45_000L, swipeSeekTarget(30_000, 0.25f, 60_000))
        assertEquals(0L, swipeSeekTarget(10_000, -1f, 5_400_000))
    }

    @Test fun theSideAreasFollowTheSettingAndTheMiddleDragSetsTheSpeed() {
        assertEquals(TapZone.LEFT, swipeZone(0.3f, 0.4f))
        assertEquals(TapZone.MIDDLE, swipeZone(0.3f, 0.25f))
        assertEquals(TapZone.RIGHT, swipeZone(0.8f, 0.25f))
        assertEquals(1f, swipedSpeed(1f, 10f, 1000f), "a small move keeps the speed")
        assertEquals(1.75f, swipedSpeed(1f, -250f, 1000f))
        assertEquals(0.25f, swipedSpeed(1f, 1000f, 1000f), "never below 0.25x")
        assertEquals(4f, swipedSpeed(2f, -2000f, 1000f), "never above 4x")
    }

    // ---- when the controls show, and the keys ------------------------------------------------------------------------------------

    private fun LayerVisibility.on(e: LayerEvent, at: Long) = LayerVisibilityRules.next(this, e, at)

    @Test fun theControlsHideThreeSecondsAfterTheLastInputWhilePlaying() {
        val playing = LayerVisibility().on(LayerEvent.PLAY, 0)
        assertEquals(CONTROLS_HIDE_MS, playing.hiddenAt)
        assertTrue(playing.on(LayerEvent.TICK, CONTROLS_HIDE_MS - 1).shown)
        assertFalse(playing.on(LayerEvent.TICK, CONTROLS_HIDE_MS).shown)
        val paused = LayerVisibility().on(LayerEvent.TICK, 1_000_000)
        assertTrue(paused.shown, "paused, they stay")
    }

    @Test fun aTapTogglesAndPicksAndMenusKeepThemUp() {
        val playing = LayerVisibility().on(LayerEvent.PLAY, 0)
        val hidden = playing.on(LayerEvent.TAP, 100)
        assertFalse(hidden.shown)
        assertTrue(hidden.on(LayerEvent.TAP, 200).shown)
        assertFalse(LayerVisibility().on(LayerEvent.TAP, 100).shown, "a tap hides them while paused too")
        val picking = playing.on(LayerEvent.SCRUB_START, 100)
        assertTrue(picking.on(LayerEvent.TICK, 60_000).shown, "never while the bar is picked")
        val menu = playing.on(LayerEvent.MENU_OPEN, 100)
        assertTrue(menu.on(LayerEvent.TAP, 200).shown, "a tap with a menu open keeps them")
        assertTrue(menu.on(LayerEvent.LEAVE, 200).shown)
    }

    @Test fun theMouseLeavingHidesWhilePlayingOnly() {
        assertFalse(LayerVisibility().on(LayerEvent.PLAY, 0).on(LayerEvent.LEAVE, 100).shown)
        assertTrue(LayerVisibility().on(LayerEvent.LEAVE, 100).shown, "paused, they stay")
    }

    @Test fun theKeysAreYouTubes() {
        assertEquals(LayerKey.TogglePlay, layerKey("Space", false, false))
        assertEquals(LayerKey.TogglePlay, layerKey("k", false, false))
        assertEquals(LayerKey.SeekBy(-10_000), layerKey("J", false, false))
        assertEquals(LayerKey.SeekBy(5_000), layerKey("Right", false, false))
        assertEquals(LayerKey.NextChapter, layerKey("Right", true, false))
        assertEquals(LayerKey.SeekToFraction(0.3f), layerKey("3", false, false))
        assertEquals(LayerKey.Next, layerKey("N", true, false))
        assertNull(layerKey("N", false, false))
        assertEquals(LayerKey.PictureInPicture, layerKey("P", false, false))
        assertEquals(LayerKey.Speed(0.25f), layerKey("Period", true, false))
        assertNull(layerKey("K", false, true), "Ctrl or Cmd keys are the app's")
    }

    @Test fun aKeyIsCarriedOutOnTheSpec() {
        val calls = ArrayList<String>()
        var at = 100_000L
        val spec = PlayerSpec(
            title = "Sharpening chisels, the quick way", playing = true, position = { at }, durationMs = 400_000, onPlayPause = { calls += "play" },
            onSeek = { calls += "seek $it"; at = it }, chapters = chapters, onFullScreen = { calls += "full" },
        )
        assertTrue(performLayerKey(LayerKey.TogglePlay, spec, fullScreen = false))
        assertTrue(performLayerKey(LayerKey.SeekBy(-10_000), spec, fullScreen = false))
        assertTrue(performLayerKey(LayerKey.NextChapter, spec, fullScreen = false))
        assertFalse(performLayerKey(LayerKey.ExitFullWindow, spec, fullScreen = false), "Esc is the page's when not in full screen")
        assertTrue(performLayerKey(LayerKey.ExitFullWindow, spec, fullScreen = true))
        assertFalse(performLayerKey(LayerKey.Captions, spec, fullScreen = false), "no captions here")
        assertEquals(listOf("play", "seek 90000", "seek 186000", "full"), calls)
    }

    @Test fun fullScreenIsTheDesktopsRowOnlyOnAWideComputerWindow() {
        assertEquals(PlayerLayerLayout.DESK, fullScreenLayoutFor(desktop = true, widthDp = 1280f))
        assertEquals(PlayerLayerLayout.FULL, fullScreenLayoutFor(desktop = true, widthDp = 400f), "a desktop window at a phone's width")
        assertEquals(PlayerLayerLayout.FULL, fullScreenLayoutFor(desktop = false, widthDp = 1280f), "a tablet or a phone turned sideways")
    }
}
