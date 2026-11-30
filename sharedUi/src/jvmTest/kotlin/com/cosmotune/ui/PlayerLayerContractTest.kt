package com.cosmotune.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The one player layer (com.cosmotune.ui.videoplayer.PlayerLayer) that Video, Watch, Local files and Music's Cinema share, pinned by
 * reading the source. The owner approved the player-controls board on 2026-11-30: it reverses the old "nothing on the video" rule
 * for the player only, so the controls are on the picture, a touch never pauses, and full screen has its buttons.
 */
class PlayerLayerContractTest {
    private fun flat(path: String) = SourceContract.code(SourceContract.read(path)).replace(Regex("""\s+"""), " ")

    private val dir = "sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/videoplayer"
    private val layer get() = flat("$dir/PlayerLayer.kt")
    private val gestures get() = flat("$dir/PlayerGestures.kt")
    private val seek get() = flat("$dir/PlayerSeekBar.kt")
    private val device get() = flat("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/fullscreen/FullScreenDevice.kt")
    private val android get() = flat("sharedUi/src/androidMain/kotlin/com/cosmotune/ui/fullscreen/FullScreenDevice.android.kt")
    private val videoBox get() = flat("video/src/jvmSharedMain/kotlin/com/cosmotune/video/ui/player/VideoPlayerBox.kt")
    private val videoCinema get() = flat("video/src/jvmSharedMain/kotlin/com/cosmotune/video/ui/watch/WatchCinema.kt")
    private val watch get() = flat("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/watch/WatchPlayerPage.kt")
    private val cinema get() = flat("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/nowplaying/NowPlayingCinema.kt")
    private val nowPlaying get() = flat("sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui/nowplaying/CosmoNowPlaying.kt")

    @Test fun everyModeDrawsTheOneLayer() {
        assertTrue("PlayerLayer(spec, layerLayout," in videoBox, "Video and Local files, through the player box")
        assertTrue("VideoPlayerBox(" in videoCinema, "Video's full screen is the same box")
        assertTrue("PlayerLayer( spec(full)," in watch, "Watch's page and full screen")
        assertTrue("PlayerLayer( spec = PlayerSpec(" in cinema, "Music's Cinema")
        assertFalse("FullScreenPlayer(" in watch || "FullScreenPlayer(" in cinema || "FullScreenPlayer(" in videoCinema, "the old plain player is gone")
    }

    @Test fun tapsGoByThePointerNotTheLayout() {
        assertTrue("val kind = if (down.type == PointerType.Mouse) PointerKind.MOUSE else PointerKind.TOUCH" in gestures)
        assertTrue("pictureAction(kind, tap, at.x / width, layout, locked())" in gestures, "the pure rule decides")
        assertTrue("PictureAction.TOGGLE_CONTROLS -> chrome.send(LayerEvent.TAP)" in layer, "a touch tap toggles the controls")
        assertTrue("PictureAction.PLAY_PAUSE -> { currentSpec.onPlayPause()" in layer, "a click plays or pauses")
        assertTrue("awaitFirstDown(requireUnconsumed = true)" in gestures, "a press a control or a dragged subtitle took is not the picture's")
    }

    @Test fun aLongPressPlaysAt2xUntilReleasedWithItsHint() {
        assertTrue("speed.set(FULL_SCREEN_HOLD_SPEED)" in gestures && "speed.set(before)" in gestures, "2x while held, the speed before on release")
        assertTrue("if (feedback.holding) HoldPill(\"2x speed\"" in layer, "with the 2x hint")
        assertTrue("const val FULL_SCREEN_HOLD_SPEED = 2f" in device)
    }

    @Test fun fullScreenDragsSetTheBrightnessAndTheVolumeWithTheMeter() {
        assertTrue("val device = if (layout == PlayerLayerLayout.FULL) rememberFullScreenDevice() else null" in layer)
        assertTrue("val kind = if (zone == TapZone.LEFT) LevelKind.BRIGHTNESS else LevelKind.VOLUME" in gestures, "left brightness, right volume")
        assertTrue("LevelMeter(kind, feedback.meterLevel," in layer, "the level meter at that edge")
        assertTrue("attributes.screenBrightness = value.coerceIn(MIN_BRIGHTNESS, 1f)" in android && "AudioManager.STREAM_MUSIC" in android, "Android: the window's brightness, the music volume")
    }

    @Test fun theSeekBarIsCutIntoChaptersAndShowsTheFrameTimeAndChapter() {
        assertTrue("chapterPieces(spans, width, look.gap.toPx())" in seek, "gaps between the chapters")
        assertTrue("val hotSpan = picked?.let { spanAt(spans, it) } ?: -1" in seek, "the chapter under the finger or pointer grows")
        assertTrue("SeekBubble(spec, chapters, picked, duration, look, layout)" in seek, "the bubble while picking")
        assertTrue("preview(at)" in seek && "testTag(\"player:seek-chapter\")" in seek, "the frame and the chapter's name")
        assertTrue("PointerEventType.Move, PointerEventType.Enter -> scrub.hover.value" in seek, "a mouse over the bar shows it too")
    }

    @Test fun theBoardsButtonsAreThere() {
        for (tag in listOf("player:fullscreen", "player:captions", "player:settings", "player:more", "player:lock", "player:speed", "player:play",
                "player:back", "player:ahead", "player:previous", "player:next", "player:chapter", "player:time", "player:volume", "player:autoplay",
                "player:theatre", "player:pip", "player:retry", "player:unlock", "player:line", "player:seek")) {
            assertTrue("\"$tag\"" in layer || "\"$tag\"" in seek, "$tag is drawn")
        }
    }

    @Test fun everyIconButtonHasATooltip() {
        assertTrue("OrbitTooltip(label, shortcut = shortcut)" in layer, "the layer's icon buttons")
        assertTrue("OrbitTooltip(\"Playback speed\")" in layer && "OrbitTooltip(if (autoplay.on)" in layer)
    }

    @Test fun theErrorAlwaysHasTryAgain() {
        assertTrue("class PlayerProblem(val title: String, val detail: String?, val onRetry: () -> Unit)" in flat("$dir/PlayerLayerSpec.kt"))
        assertTrue("\"Try again\"" in layer && "clickable(role = Role.Button, onClick = problem.onRetry)" in layer)
        assertTrue("onRetry = { state.item?.let { playback.play(it.id) } }" in videoBox, "Video")
        assertTrue("onRetry = controls.retry ?: controls.watchTogether," in watch, "Watch")
    }

    @Test fun pictureInPictureAndSpeedReachTheLayerWhereThePlatformHasThem() {
        assertTrue("onPip = pictureInPicture," in cinema, "Music's Cinema")
        assertTrue("pictureInPicture = enterPip?.let { enter -> { leaveCinema(); enter() } }," in nowPlaying, "where Now Playing has it")
        assertTrue("onPip = controls.pictureInPicture," in watch, "Watch")
        assertTrue("onPip = onEnterPip," in videoBox, "Video")
        assertTrue("speed = if (live) null else FullScreenSpeed({ playback.state.value.speed }, playback::setSpeed)," in videoBox, "Video, not live")
        assertTrue("speed = controls.speed.takeIf { !live }," in watch, "Watch, not a live channel")
    }

    @Test fun theKeysWorkInEveryLayout() {
        assertTrue(".onKeyEvent { e -> handleLayerKey(e, currentSpec, fullScreen)" in layer, "on the layer")
        assertTrue("else -> com.cosmotune.ui.videoplayer.handleLayerKey(e, spec(cinema), cinema) {}" in watch, "Watch's page passes them on")
        for (action in listOf("TogglePlay", "SeekBy", "SeekToFraction", "Volume", "ToggleMute", "Captions", "Next", "Previous", "Speed", "FullWindow",
                "ExitFullWindow", "Theatre", "PictureInPicture", "NextChapter", "PreviousChapter")) {
            assertTrue("LayerKey.$action" in layer, "$action is carried out")
        }
    }
}
