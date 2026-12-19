package com.cosmotune.ui.videoplayer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.CosmoLoadingBlob
import com.cosmotune.ui.components.PlayerIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.components.directionalFocus
import com.cosmotune.ui.fullscreen.LevelKind
import com.cosmotune.ui.fullscreen.LevelMeter
import com.cosmotune.ui.fullscreen.rememberFullScreenDevice
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.OrbitPlayButton
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.OrbitTooltip
import com.cosmotune.ui.orbit.PEACH
import com.cosmotune.ui.orbit.orbitFonts
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/*
 * The one player layer of Cosmotune (the approved player-controls board, 2026-11-30): the controls on the picture for Video,
 * Watch, Local files and Music's Cinema, inline on the page and in full screen, so they all behave the same. Always white on the
 * picture with peach for play and progress, in light and dark alike (the board reverses "nothing on the video" for the player).
 */

/**
 * What the overlay slot is told: whether the controls show, and how far up from the bottom ([bottomClearance]) and in from the end
 * ([endClearance]) a pill at the bottom end must stay to clear them (the phone page's short picture keeps it beside full screen).
 */
class PlayerOverlay(val controlsShown: Boolean, val bottomClearance: Dp, val endClearance: Dp = 12.dp)

/** How a preview or a render test starts the layer: the controls shown or hidden, and the seek bar dragged or hovered at a fraction. */
class PlayerLayerPreview(val shown: Boolean = true, val drag: Float? = null, val hover: Float? = null)

/** The look of the menus over the picture: always the dark one. */
val PlayerLook = OrbitLook(
    dark = true, ink = Color.White, dim = Color.White.copy(alpha = 0.72f), chip = Color.White.copy(alpha = 0.14f),
    row = Color.White.copy(alpha = 0.08f), accent = PEACH, ground = Color(0xFF141012),
)

// The whole picture dims while the controls show (as YouTube does on a phone), so white buttons read on a bright video too.
private val PAGE_SCRIM = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.55f), 0.3f to Color.Black.copy(alpha = 0.36f), 0.65f to Color.Black.copy(alpha = 0.36f), 1f to Color.Black.copy(alpha = 0.66f),
)

/** The page's frame is rounded (radius up to 34 dp): its seek bar and hidden line keep this far from the sides, clear of the corners. */
private val PAGE_BAR_SIDE = 18.dp
private val DESK_SCRIM = Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.35f), 0.18f to Color.Transparent, 0.7f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.6f))

/**
 * The controls of the one player over [picture] ([PlayerLayerLayout]: the phone page, the phone's full screen, the desktop's
 * page and full window). A touch shows and hides them and never pauses; a mouse click plays or pauses, a double click goes full
 * screen, moving the pointer shows them, leaving or 3 s still hides them (while playing). Double taps on the sides skip and add
 * up, a long press plays at 2x, the page's swipes go full screen or collapse, full screen's side drags set the brightness and
 * the volume, a sideways swipe seeks, a pinch fills, and the lock holds every touch. The keys of [layerKey] work while the
 * layer has the focus (a click on it gives it the focus; full screen takes it as it opens).
 *
 * [picture] is drawn first and told whether the controls show (subtitles lift). [overlay] is drawn over the controls and stays
 * when they hide (Skip intro, the next episode, SponsorBlock's Skip). [fullScreen] picks the full-screen button's look and the
 * title line of the desktop's full window.
 */
@Composable
fun PlayerLayer(
    spec: PlayerSpec,
    layout: PlayerLayerLayout,
    modifier: Modifier = Modifier,
    fullScreen: Boolean = layout == PlayerLayerLayout.FULL,
    picture: @Composable BoxScope.(controlsShown: Boolean) -> Unit,
    preview: PlayerLayerPreview? = null,
    transportBelow: Boolean = false,
    overlay: @Composable BoxScope.(PlayerOverlay) -> Unit = {},
) {
    val chrome = remember { LayerChrome(preview?.shown ?: true) }
    RunLayerChrome(chrome)
    LaunchedEffect(spec.playing) { chrome.send(if (spec.playing) LayerEvent.PLAY else LayerEvent.PAUSE) }
    var locked by remember { mutableStateOf(false) }
    if (layout != PlayerLayerLayout.FULL && locked) locked = false
    val unlockShown = remember { mutableLongStateOf(0L) }
    val shown = (chrome.state.shown || spec.problem != null) && !locked
    val scrub = remember { PlayerScrub().also { s -> preview?.let { s.drag.value = it.drag; s.hover.value = it.hover } } }
    val frame = rememberPlayerFrame(spec.playing && (shown || layout == PlayerLayerLayout.PAGE || scrub.picked != null))
    val feedback = remember { LayerFeedback() }
    val device = if (layout == PlayerLayerLayout.FULL) rememberFullScreenDevice() else null
    val focus = remember { FocusRequester() }
    val currentSpec by rememberUpdatedState(spec)
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    val hasProblemActions = !spec.problem?.actions.isNullOrEmpty()
    LaunchedEffect(fullScreen, windowFocused, hasProblemActions) {
        if (fullScreen && windowFocused && !hasProblemActions) {
            // Native desktop full screen can reactivate the window after the layer is drawn.
            androidx.compose.animation.core.withInfiniteAnimationFrameNanos { }
            focus.requestFocus()
        }
    }
    val menus = remember { mutableStateOf(0) }
    val onMenu: (Boolean) -> Unit = { open ->
        menus.value = (menus.value + if (open) 1 else -1).coerceAtLeast(0)
        chrome.send(if (menus.value > 0) LayerEvent.MENU_OPEN else LayerEvent.MENU_CLOSE)
    }
    val onScrub: (Boolean) -> Unit = { chrome.send(if (it) LayerEvent.SCRUB_START else LayerEvent.SCRUB_END) }
    val skip: (Long) -> Unit = { delta ->
        val s = currentSpec
        if (s.durationMs > 0) s.onSeek((s.position() + delta).coerceIn(0L, s.durationMs))
    }
    val actions = LayerActions(
        playPause = { currentSpec.onPlayPause(); chrome.send(LayerEvent.INPUT) },
        skip = { delta -> skip(delta); chrome.send(LayerEvent.INPUT) },
        input = { chrome.send(LayerEvent.INPUT) },
        lock = { locked = true; unlockShown.longValue = 0L },
        menu = onMenu,
        scrub = onScrub,
    )
    val scope = rememberCoroutineScope()

    Box(
        modifier
            .testTag("player:layer")
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { e -> handleLayerKey(e, currentSpec, fullScreen) { chrome.send(LayerEvent.INPUT) } }
            .pointerInput(layout) {
                // The mouse: moving over the picture shows the controls, leaving it hides them (while playing); any press takes
                // the focus so the keys work. Touches are the gestures' below. Nothing is consumed here.
                var last = 0L
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val mouse = event.changes.firstOrNull()?.type == PointerType.Mouse
                        when (event.type) {
                            PointerEventType.Press -> runCatching { focus.requestFocus() }
                            PointerEventType.Move, PointerEventType.Enter -> if (mouse) {
                                val now = System.nanoTime() / 1_000_000
                                if (now - last > 200 || !chrome.state.shown) { last = now; chrome.send(LayerEvent.INPUT) }
                            }
                            PointerEventType.Exit -> if (mouse) chrome.send(LayerEvent.LEAVE)
                        }
                    }
                }
            }
            .pictureGestures(
                layout = layout,
                locked = { locked },
                spec = { currentSpec },
                device = device,
                feedback = feedback,
                scrub = scrub,
                onAction = { action, ahead ->
                    when (action) {
                        PictureAction.TOGGLE_CONTROLS -> chrome.send(LayerEvent.TAP)
                        PictureAction.PLAY_PAUSE -> { currentSpec.onPlayPause(); chrome.send(LayerEvent.INPUT) }
                        PictureAction.TOGGLE_FULL_SCREEN -> currentSpec.onFullScreen?.invoke()
                        PictureAction.SKIP_BACK, PictureAction.SKIP_AHEAD -> {
                            val s = currentSpec
                            if (s.durationMs > 0 && s.live == null) {
                                val now = System.nanoTime() / 1_000_000
                                feedback.run = nextSkipRun(feedback.run, ahead, s.skipMs, now)
                                skip(if (ahead) s.skipMs else -s.skipMs)
                                scope.launch { feedback.flash() }
                            }
                        }
                        PictureAction.SHOW_UNLOCK -> unlockShown.longValue = System.nanoTime()
                    }
                },
                onSwipeSeek = { target -> currentSpec.onSeek(target); chrome.send(LayerEvent.INPUT) },
                onSwipeSeekActive = onScrub,
            ),
    ) {
        picture(shown && !transportBelow)
        // The thin progress line on the page's bottom edge while the controls are hidden (frame 2).
        if (!transportBelow && layout == PlayerLayerLayout.PAGE && !shown && spec.durationMs > 0 && spec.live == null) HiddenLine(spec, frame, Modifier.fillMaxSize().padding(horizontal = PAGE_BAR_SIDE))
        AnimatedVisibility(shown && !hasProblemActions, Modifier.fillMaxSize(), enter = fadeIn(tween(CONTROLS_FADE_MS)), exit = fadeOut(tween(CONTROLS_FADE_MS * 2))) {
            Box(Modifier.fillMaxSize().then(if (transportBelow) Modifier else Modifier.background(if (layout == PlayerLayerLayout.DESK) DESK_SCRIM else PAGE_SCRIM))) {
                when (layout) {
                    PlayerLayerLayout.PAGE -> if (transportBelow) {
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            TopRightButtons(spec, actions, available = maxWidth.value - 16f, more = false,
                                modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(24.dp)).background(Color.Black.copy(alpha = .58f)))
                        }
                    } else PageControls(spec, scrub, frame, actions)
                    PlayerLayerLayout.FULL -> FullControls(spec, scrub, frame, actions)
                    PlayerLayerLayout.DESK -> DeskControls(spec, scrub, frame, actions, fullScreen)
                }
            }
        }
        SkipFlashes(feedback, spec.skipMs)
        if (feedback.holding) HoldPill("2x speed", Modifier.align(Alignment.TopCenter).padding(top = if (layout == PlayerLayerLayout.PAGE) 14.dp else 24.dp))
        feedback.speedShown?.let { HoldPill(speedText(it) + " speed", Modifier.align(Alignment.TopCenter).padding(top = 24.dp)) }
        feedback.meter?.let { kind ->
            LevelMeter(kind, feedback.meterLevel, Modifier.align(if (kind == LevelKind.BRIGHTNESS) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 24.dp))
        }
        // A sideways swipe on the picture shows where it lands even while the controls are hidden.
        if (!shown && scrub.drag.value != null && layout == PlayerLayerLayout.FULL) {
            Box(Modifier.fillMaxSize().padding(horizontal = 24.dp).padding(bottom = 58.dp), contentAlignment = Alignment.BottomCenter) {
                PlayerSeekBar(spec, layout, scrub, frame, onScrub, actions.input, Modifier.fillMaxWidth().height(seekLook(layout).band))
            }
        }
        if (spec.loading && spec.problem == null && !shown) CosmoLoadingBlob(Modifier.align(Alignment.Center), color = Color.White)
        overlay(PlayerOverlay(shown, bottomClearance(layout, shown), if (layout == PlayerLayerLayout.PAGE && shown) 52.dp else 12.dp))
        spec.problem?.let { problem -> PlayerProblemCard(problem, layout) }
        if (fullScreen && hasProblemActions && spec.onFullScreen != null) {
            LayerIconButton(PlayerIcons.FullScreenExit, "Leave full screen", spec.onFullScreen,
                Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(8.dp).testTag("player:fullscreen"), shortcut = "F")
        }
        if (locked) UnlockButton(unlockShown, onUnlock = { locked = false; chrome.send(LayerEvent.INPUT) }, Modifier.align(Alignment.BottomCenter).padding(bottom = 28.dp))
    }
}

/** How far the overlay keeps up from the bottom: above the seek bar and its row while they show, near the edge otherwise. */
fun bottomClearance(layout: PlayerLayerLayout, shown: Boolean): Dp = when (layout) {
    PlayerLayerLayout.PAGE -> if (shown) 6.dp else 14.dp
    PlayerLayerLayout.FULL -> if (shown) 96.dp else 24.dp
    PlayerLayerLayout.DESK -> if (shown) 92.dp else 20.dp
}

/** What the controls call back: play or pause, skip by a delta, any input (restarts the 3 s), the lock, a menu opening or closing, a scrub. */
internal class LayerActions(
    val playPause: () -> Unit,
    val skip: (Long) -> Unit,
    val input: () -> Unit,
    val lock: () -> Unit,
    val menu: (Boolean) -> Unit,
    val scrub: (Boolean) -> Unit,
)

// ---- when the controls show ------------------------------------------------------------------------------------------------------

/** [LayerVisibilityRules] as snapshot state with its own clock: hidden 3 s after the last input while playing, kept while pinned. */
@Stable
internal class LayerChrome(shown: Boolean = true) {
    var state: LayerVisibility by mutableStateOf(LayerVisibility(shown = shown))
        private set

    fun send(event: LayerEvent) {
        val next = LayerVisibilityRules.next(state, event, System.nanoTime() / 1_000_000)
        if (next != state) state = next
    }
}

@Composable
private fun RunLayerChrome(chrome: LayerChrome) {
    LaunchedEffect(chrome) {
        snapshotFlow { chrome.state.hiddenAt }.collectLatest { at ->
            if (at != null) {
                delay((at - System.nanoTime() / 1_000_000).coerceAtLeast(0))
                chrome.send(LayerEvent.TICK)
            }
        }
    }
}

/** A counter that moves on every frame while [running] (the seek bar and the hidden line read it while drawing), else twice a second. */
@Composable
internal fun rememberPlayerFrame(running: Boolean): State<Long> {
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(running) {
        frame.longValue++
        if (running) while (true) withInfiniteAnimationFrameNanos { frame.longValue = it }
        else while (true) { delay(500); frame.longValue++ }
    }
    return frame
}

// ---- the three layouts -----------------------------------------------------------------------------------------------------------

/**
 * The phone page (frames 1 and 5): collapse top left; the mode's top buttons, captions and settings top right; back, play and
 * ahead in the middle; "time / length · chapter ›" bottom left (a tap opens the chapter list); full screen bottom right; the
 * seek bar on the picture's bottom edge, cut into chapters. Top buttons that do not fit go into More.
 */
@Composable
private fun BoxScope.PageControls(spec: PlayerSpec, scrub: PlayerScrub, frame: State<Long>, actions: LayerActions) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = maxWidth.value
        Row(Modifier.align(Alignment.TopStart).padding(8.dp)) {
            spec.onCollapse?.takeIf { spec.collapseButton }?.let { LayerIconButton(CosmoIcons.ChevronDown, "Collapse", it, Modifier.testTag("player:collapse")) }
        }
        TopRightButtons(spec, actions, available = width - 16f - if (spec.onCollapse != null && spec.collapseButton) 48f else 0f, more = false,
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
        val small = maxHeight < 150.dp
        if (spec.problem == null) CentreButtons(spec, actions, width, Modifier.align(Alignment.Center), side = if (small) 40.dp else 48.dp, play = if (small) 52.dp else 64.dp,
            gap = 28f, queue = false)
        // The seek bar on the picture's bottom edge, under the bottom row so the full-screen button keeps its own presses.
        if (spec.durationMs > 0) PlayerSeekBar(spec, PlayerLayerLayout.PAGE, scrub, frame, actions.scrub, actions.input,
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = PAGE_BAR_SIDE).height(seekLook(PlayerLayerLayout.PAGE).band))
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 12.dp, end = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimeLabel(spec, actions, Modifier.weight(1f).padding(bottom = 6.dp))
            spec.onFullScreen?.let { Spacer(Modifier.width(8.dp)); LayerIconButton(PlayerIcons.FullScreen, "Full screen", it, Modifier.testTag("player:fullscreen"), shortcut = "F") }
        }
    }
}

/**
 * The phone's full screen (frame 3): the title and its line top left; the mode's top buttons, captions, settings and ⋯ (picture
 * in picture, fill, and what did not fit) top right; previous, back, play, ahead and next in the middle (previous and next with a
 * queue), stepping aside while the seek bar is dragged; the seek bar above the bottom row; time and chapter bottom left; speed,
 * lock and leaving full screen bottom right.
 */
@Composable
private fun BoxScope.FullControls(spec: PlayerSpec, scrub: PlayerScrub, frame: State<Long>, actions: LayerActions) {
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        val width = maxWidth.value
        Row(
            Modifier.align(Alignment.TopStart).fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TitleText(spec, Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            TopRightButtons(spec, actions, available = (width - 36f - 140f).coerceAtLeast(0f), more = true)
        }
        if (scrub.drag.value == null && spec.problem == null) CentreButtons(spec, actions, width - 32f, Modifier.align(Alignment.Center), side = 56.dp, play = 72.dp, gap = 44f, queue = true)
        if (spec.durationMs > 0) PlayerSeekBar(spec, PlayerLayerLayout.FULL, scrub, frame, actions.scrub, actions.input,
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 58.dp - seekLook(PlayerLayerLayout.FULL).band / 2)
                .height(seekLook(PlayerLayerLayout.FULL).band))
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimeLabel(spec, actions, Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            spec.speed?.let { SpeedButton(it, actions) }
            LayerIconButton(PlayerIcons.Lock, "Lock the screen", actions.lock, Modifier.testTag("player:lock"))
            spec.onFullScreen?.let { LayerIconButton(PlayerIcons.FullScreenExit, "Leave full screen", it, Modifier.testTag("player:fullscreen"), shortcut = "F") }
        }
    }
}

/**
 * The desktop (frame 4): YouTube's one row under the seek bar: play, next, volume, "time / length · chapter ›" on the left;
 * autoplay, captions, settings, picture in picture, theatre and full screen on the right. In the full window the title shows top
 * left. What does not fit at the width goes into More (⋯) before settings.
 */
@Composable
private fun BoxScope.DeskControls(spec: PlayerSpec, scrub: PlayerScrub, frame: State<Long>, actions: LayerActions, fullScreen: Boolean) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val width = maxWidth.value
        if (fullScreen || spec.topActions.isNotEmpty()) Row(
            Modifier.align(Alignment.TopStart).fillMaxWidth().padding(start = 24.dp, end = 16.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (fullScreen) TitleText(spec, Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            spec.topActions.forEach { a -> LayerIconButton(a.icon, a.label, a.onClick, Modifier.testTag(a.testTag ?: "player:top"), on = a.on) }
        }
        if (spec.durationMs > 0) PlayerSeekBar(spec, PlayerLayerLayout.DESK, scrub, frame, actions.scrub, actions.input,
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 56.dp - seekLook(PlayerLayerLayout.DESK).band / 2)
                .height(seekLook(PlayerLayerLayout.DESK).band))
        val fit = fitControls(deskSlots(spec), width - 32f - DESK_TIME_MIN_DP)
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp).testTag("player:row"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LayerPlayButton(spec, actions)
            if ("next" in fit.shown) spec.onNext?.let { LayerIconButton(CosmoIcons.Next, "Next", it, Modifier.testTag("player:next"), shortcut = "Shift+N") }
            spec.volume?.let { v ->
                if ("mute" in fit.shown) LayerIconButton(if (v.muted) PlayerIcons.VolumeOff else CosmoIcons.Volume, if (v.muted) "Unmute" else "Mute", v.onMute, Modifier.testTag("player:mute"), shortcut = "M")
                val set = v.setLevel
                if ("volume" in fit.shown && set != null) VolumeSlider(v, set, frame, actions)
            }
            Spacer(Modifier.width(8.dp))
            TimeLabel(spec, actions, Modifier.weight(1f))
            if ("autoplay" in fit.shown) spec.autoplay?.let { AutoplaySwitch(it, actions) }
            if ("captions" in fit.shown) spec.captions?.let { CaptionsButton(it, actions) }
            if (fit.overflow.isNotEmpty() || spec.moreItems.isNotEmpty()) MoreButton(spec, actions, fit.overflow, fullScreenExtras = false)
            SettingsButton(spec, actions)
            if ("pip" in fit.shown) spec.onPip?.let { LayerIconButton(CosmoIcons.Pip, "Picture in picture", it, Modifier.testTag("player:pip"), shortcut = "P") }
            if ("theatre" in fit.shown && !fullScreen) spec.theatre?.let { t ->
                LayerIconButton(PlayerIcons.Theatre, if (t.on) "Default view" else "Theatre mode", { t.onChange(!t.on) }, Modifier.testTag("player:theatre"), on = t.on, shortcut = "T")
            }
            spec.onFullScreen?.let {
                LayerIconButton(if (fullScreen) PlayerIcons.FullScreenExit else PlayerIcons.FullScreen, if (fullScreen) "Leave full screen" else "Full screen", it,
                    Modifier.testTag("player:fullscreen"), shortcut = "F")
            }
        }
    }
}

/** The narrowest the desktop row lets the time and chapter get before buttons go into More. */
private const val DESK_TIME_MIN_DP = 96f

/** The desktop row's buttons with their room and how long each stays as the row narrows (play, settings and full screen always). */
internal fun deskSlots(spec: PlayerSpec): List<ControlSlot> = buildList {
    add(ControlSlot("play", 40f, keep = true))
    if (spec.onNext != null) add(ControlSlot("next", 40f, priority = 5))
    if (spec.volume != null) add(ControlSlot("mute", 40f, priority = 6))
    if (spec.volume?.setLevel != null) add(ControlSlot("volume", 80f, priority = 1))
    if (spec.autoplay != null) add(ControlSlot("autoplay", 50f, priority = 0))
    if (spec.captions != null) add(ControlSlot("captions", 40f, priority = 7))
    add(ControlSlot("settings", 40f, keep = true))
    if (spec.onPip != null) add(ControlSlot("pip", 40f, priority = 3))
    if (spec.theatre != null) add(ControlSlot("theatre", 40f, priority = 2))
    if (spec.onFullScreen != null) add(ControlSlot("full", 40f, keep = true))
}

/** The top right of the page and full screen: the mode's buttons and captions (into More when short of room), settings, and ⋯ in full screen. */
@Composable
private fun TopRightButtons(spec: PlayerSpec, actions: LayerActions, available: Float, more: Boolean, modifier: Modifier = Modifier) {
    val slots = buildList {
        spec.topActions.forEachIndexed { i, _ -> add(ControlSlot("top$i", 40f, priority = 4 - i)) }
        if (spec.captions != null) add(ControlSlot("captions", 40f, priority = 6))
        add(ControlSlot("settings", 40f, keep = true))
        if (more) add(ControlSlot("more", 40f, keep = true))
    }
    val fit = fitControls(slots, available)
    val overflow = fit.overflow
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        spec.topActions.forEachIndexed { i, a ->
            if ("top$i" in fit.shown) LayerIconButton(a.icon, a.label, a.onClick, Modifier.testTag(a.testTag ?: "player:top"), on = a.on)
        }
        if ("captions" in fit.shown) spec.captions?.let { CaptionsButton(it, actions) }
        if (!more && overflow.isNotEmpty()) MoreButton(spec, actions, overflow, fullScreenExtras = false)
        SettingsButton(spec, actions)
        if (more) MoreButton(spec, actions, overflow, fullScreenExtras = true)
    }
}

/** Back, play and ahead (previous and next round them in full screen with a queue), spaced to fit the width. */
@Composable
private fun CentreButtons(spec: PlayerSpec, actions: LayerActions, availableDp: Float, modifier: Modifier, side: Dp, play: Dp, gap: Float, queue: Boolean) {
    val canSkip = spec.durationMs > 0 && spec.live == null
    val withQueue = queue && (spec.onPrevious != null || spec.onNext != null)
    val sizes = buildList {
        if (withQueue) add(side.value - 8f)
        add(side.value); add(play.value); add(side.value)
        if (withQueue) add(side.value - 8f)
    }
    var spacing = centreGap(availableDp, sizes, gap, 12f)
    val showQueue = withQueue && spacing >= 0f
    if (!showQueue) spacing = centreGap(availableDp, listOf(side.value, play.value, side.value), gap, 8f).coerceAtLeast(8f)
    Row(modifier.testTag("player:centre"), horizontalArrangement = Arrangement.spacedBy(spacing.dp), verticalAlignment = Alignment.CenterVertically) {
        if (showQueue) OrbitRoundButton(CosmoIcons.Previous, "Previous", Color.White, { spec.onPrevious?.invoke() }, size = side - 8.dp,
            enabled = spec.onPrevious != null, modifier = Modifier.testTag("player:previous"), shortcut = "Shift+P")
        OrbitRoundButton(CosmoIcons.Replay10, "Back ${spec.skipMs / 1000} seconds", Color.White, { actions.skip(-spec.skipMs) }, size = side, enabled = canSkip,
            modifier = Modifier.testTag("player:back"), shortcut = "J")
        OrbitPlayButton(spec.playing, actions.playPause, PlayerLook, Modifier.testTag("player:play"), size = play, shortcut = "K")
        OrbitRoundButton(CosmoIcons.Forward10, "Ahead ${spec.skipMs / 1000} seconds", Color.White, { actions.skip(spec.skipMs) }, size = side, enabled = canSkip,
            modifier = Modifier.testTag("player:ahead"), shortcut = "L")
        if (showQueue) OrbitRoundButton(CosmoIcons.Next, "Next", Color.White, { spec.onNext?.invoke() }, size = side - 8.dp,
            enabled = spec.onNext != null, modifier = Modifier.testTag("player:next"), shortcut = "Shift+N")
    }
}

/** The desktop row's play: the icon alone, as YouTube's. */
@Composable
private fun LayerPlayButton(spec: PlayerSpec, actions: LayerActions) {
    LayerIconButton(if (spec.playing) CosmoIcons.Pause else CosmoIcons.Play, if (spec.playing) "Pause" else "Play", actions.playPause, Modifier.testTag("player:play"), shortcut = "K")
}

// ---- the pieces ------------------------------------------------------------------------------------------------------------------

/** "Title · subtitle" in white, one line. */
@Composable
private fun TitleText(spec: PlayerSpec, modifier: Modifier) {
    val fonts = orbitFonts()
    Text(
        buildAnnotatedString {
            append(spec.title)
            if (!spec.subtitle.isNullOrBlank()) withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.75f))) { append(", ${spec.subtitle}") }
        },
        style = TextStyle(fontFamily = fonts.text, fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 21.sp),
        color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier.testTag("player:title"),
    )
}

/**
 * "1:21 / 8:04 · Cutting the frame ›": the time (read twice a second while playing), and the chapter playing, which opens the
 * chapter list. A live stream shows the Live badge, or Go live when it is behind.
 */
@Composable
private fun TimeLabel(spec: PlayerSpec, actions: LayerActions, modifier: Modifier) {
    val fonts = orbitFonts()
    var now by remember { mutableLongStateOf(spec.position()) }
    val currentSpec by rememberUpdatedState(spec)
    LaunchedEffect(spec.playing) {
        now = currentSpec.position()
        while (true) { delay(if (currentSpec.playing) 250 else 600); now = currentSpec.position() }
    }
    val style = TextStyle(fontFamily = fonts.text, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, fontFeatureSettings = "tnum")
    val live = spec.live
    if (live != null) {
        Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            val behind = run { now; live.behind() }
            Row(
                Modifier.clip(CircleShape).clickable(enabled = behind, role = Role.Button) { live.onGoLive(); actions.input() }
                    .padding(horizontal = 6.dp, vertical = 4.dp).testTag("player:live"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (behind) Color.White.copy(alpha = 0.6f) else Color(0xFFFF4E45)))
                Spacer(Modifier.width(6.dp))
                Text(if (behind) "Go live" else "Live", style = style, color = Color.White, maxLines = 1)
            }
        }
        return
    }
    if (spec.durationMs <= 0) { Spacer(modifier); return }
    val index = chapterIndexAt(spec.chapters, now)
    val chapter = if (spec.chapters.size > 1) spec.chapters.getOrNull(index) else null
    var open by remember { mutableStateOf(false) }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(timeLine(now, spec.durationMs), style = style, color = Color.White, maxLines = 1, softWrap = false, modifier = Modifier.testTag("player:time"))
        if (chapter != null) Box(Modifier.weight(1f, fill = false)) {
            Row(
                Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClickLabel = "Chapters") { open = true; actions.menu(true) }
                    .padding(horizontal = 4.dp, vertical = 4.dp).testTag("player:chapter"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.88f))) { append("· ") }
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(chapter.title) }
                    },
                    style = style, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                Icon(CosmoIcons.ChevronRight, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
            }
            OrbitMenu(open, { open = false; actions.menu(false) }, items = spec.chapters.mapIndexed { i, c ->
                OrbitMenuItem(c.title, timeText(c.startMs), selected = i == index, testTag = "player:chapter-item") { spec.onSeek(c.startMs) }
            }, fonts = fonts, look = PlayerLook, header = "Chapters", width = 300.dp)
        }
    }
}

/** An icon button on the picture: white glyph, no ring until hovered or pressed, with its tooltip. */
@Composable
internal fun LayerIconButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, on: Boolean = false, enabled: Boolean = true,
    size: Dp = 40.dp, shortcut: String? = null) {
    OrbitTooltip(label, shortcut = shortcut) {
        Box(
            modifier.size(size).clip(CircleShape)
                .background(if (on) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
                .semantics { contentDescription = label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = if (enabled) 1f else 0.4f), modifier = Modifier.size(size * 0.55f))
        }
    }
}

@Composable
private fun CaptionsButton(captions: PlayerCaptions, actions: LayerActions) {
    LayerIconButton(PlayerIcons.Captions, if (!captions.available) "No captions" else if (captions.on) "Captions on" else "Captions off",
        { captions.onToggle(); actions.input() }, Modifier.testTag("player:captions"), on = captions.on, enabled = captions.available, shortcut = "C")
}

/** Settings: the mode's own panel, or its lists in a menu that opens each list in place. */
@Composable
private fun SettingsButton(spec: PlayerSpec, actions: LayerActions) {
    if (spec.settingsPanel == null && spec.settings.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf<PlayerMenu?>(null) }
    val setOpen: (Boolean) -> Unit = { open = it; if (!it) page = null; actions.menu(it) }
    Box {
        LayerIconButton(CosmoIcons.Settings, "Settings", { setOpen(true) }, Modifier.testTag("player:settings"))
        val panel = spec.settingsPanel
        if (panel != null) {
            if (open) panel { setOpen(false) }
        } else {
            val shownPage = page
            val items = if (shownPage != null) shownPage.items.map { item ->
                OrbitMenuItem(item.title, item.detail, item.icon, item.selected, item.enabled, item.keepOpen, item.testTag) { item.onClick(); if (!item.keepOpen) setOpen(false) }
            } else spec.settings.map { m ->
                OrbitMenuItem(m.title, m.detail, m.icon, keepOpen = true, enabled = m.openPicker != null || m.items.isNotEmpty()) {
                    if (m.openPicker != null) { setOpen(false); m.openPicker.invoke() } else page = m
                }
            }
            OrbitMenu(open, { setOpen(false) }, items, orbitFonts(), PlayerLook, header = shownPage?.title ?: "Settings", width = 300.dp)
        }
    }
}

/**
 * More (⋯): the buttons that did not fit ([overflow], as lines), then the mode's [PlayerSpec.moreItems], and in full screen
 * picture in picture and fill. Nothing shown twice: a button that shows is not a line here.
 */
@Composable
private fun MoreButton(spec: PlayerSpec, actions: LayerActions, overflow: List<String>, fullScreenExtras: Boolean) {
    val items = buildList {
        overflow.forEach { id -> overflowItem(spec, id)?.let(::add) }
        addAll(spec.moreItems)
        if (fullScreenExtras) {
            spec.onPip?.let { add(OrbitMenuItem("Picture in picture", "A small floating video", CosmoIcons.Pip, testTag = "player:more-pip", onClick = it)) }
            spec.fill?.let { f -> add(OrbitMenuItem(if (f.on) "Fit to screen" else "Fill the screen", if (f.on) "Shows the whole picture" else "Crops the edges",
                CosmoIcons.Expand, testTag = "player:more-fill") { f.onChange(!f.on) }) }
        }
    }
    if (items.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        LayerIconButton(CosmoIcons.More, "More", { open = true; actions.menu(true) }, Modifier.testTag("player:more"))
        OrbitMenu(open, { open = false; actions.menu(false) }, items, orbitFonts(), PlayerLook, header = null, width = 280.dp)
    }
}

/** A button that did not fit, as a line of More. */
private fun overflowItem(spec: PlayerSpec, id: String): OrbitMenuItem? = when {
    id.startsWith("top") -> spec.topActions.getOrNull(id.removePrefix("top").toIntOrNull() ?: -1)?.let { OrbitMenuItem(it.label, icon = it.icon, selected = it.on, onClick = it.onClick) }
    id == "captions" -> spec.captions?.let { c -> OrbitMenuItem("Captions", if (c.on) "On" else "Off", PlayerIcons.Captions, selected = c.on, enabled = c.available, onClick = c.onToggle) }
    id == "next" -> spec.onNext?.let { OrbitMenuItem("Next", icon = CosmoIcons.Next, onClick = it) }
    id == "mute" -> spec.volume?.let { v -> OrbitMenuItem(if (v.muted) "Unmute" else "Mute", icon = CosmoIcons.Volume, onClick = v.onMute) }
    id == "autoplay" -> spec.autoplay?.let { a -> OrbitMenuItem("Autoplay", if (a.on) "On" else "Off", selected = a.on, keepOpen = true) { a.onChange(!a.on) } }
    id == "pip" -> spec.onPip?.let { OrbitMenuItem("Picture in picture", icon = CosmoIcons.Pip, onClick = it) }
    id == "theatre" -> spec.theatre?.let { t -> OrbitMenuItem("Theatre mode", selected = t.on, icon = PlayerIcons.Theatre) { t.onChange(!t.on) } }
    else -> null
}

/** "1x" in a thin frame; a tap opens the speeds. */
@Composable
private fun SpeedButton(speed: com.cosmotune.ui.fullscreen.FullScreenSpeed, actions: LayerActions) {
    var open by remember { mutableStateOf(false) }
    val now = speed.get()
    Box {
        OrbitTooltip("Playback speed") {
            Box(
                Modifier.padding(horizontal = 6.dp).clip(RoundedCornerShape(6.dp)).border(1.5.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(6.dp))
                    .clickable(role = Role.Button, onClickLabel = "Playback speed") { open = true; actions.menu(true) }
                    .padding(horizontal = 7.dp, vertical = 3.dp).testTag("player:speed"),
            ) { Text(speedText(now), color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
        }
        OrbitMenu(open, { open = false; actions.menu(false) }, PLAYER_SPEEDS.map { s ->
            OrbitMenuItem(if (s == 1f) "Normal" else speedText(s), selected = kotlin.math.abs(s - now) < 0.01f) { speed.set(s) }
        }, orbitFonts(), PlayerLook, header = "Speed", width = 200.dp)
    }
}

/** The desktop's volume line: drag or click to set it; the level is read while drawing. */
@Composable
private fun VolumeSlider(volume: PlayerVolume, setLevel: (Float) -> Unit, frame: State<Long>, actions: LayerActions) {
    val current by rememberUpdatedState(volume)
    val set by rememberUpdatedState(setLevel)
    Box(
        Modifier.padding(horizontal = 6.dp).size(68.dp, 28.dp).testTag("player:volume")
            .semantics { contentDescription = "Volume" }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    set((down.position.x / size.width).coerceIn(0f, 1f)); actions.input()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        change.consume()
                        set((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                }
            }
            .drawBehind {
                frame.value
                val line = 4.dp.toPx()
                val y = size.height / 2f
                val level = if (current.muted) 0f else current.level().coerceIn(0f, 1f)
                drawRoundRect(Color.White.copy(alpha = 0.35f), Offset(0f, y - line / 2), Size(size.width, line), CornerRadius(line / 2))
                drawRoundRect(Color.White, Offset(0f, y - line / 2), Size(size.width * level, line), CornerRadius(line / 2))
                drawCircle(Color.White, 6.dp.toPx(), Offset(size.width * level, y))
            },
    )
}

/** Autoplay's small switch in the desktop row. */
@Composable
private fun AutoplaySwitch(autoplay: PlayerToggle, actions: LayerActions) {
    OrbitTooltip(if (autoplay.on) "Autoplay is on" else "Autoplay is off") {
        Box(
            Modifier.padding(horizontal = 8.dp).size(36.dp, 20.dp).clip(CircleShape)
                .background(if (autoplay.on) Color.White.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.22f))
                .clickable(role = Role.Switch, onClickLabel = "Autoplay") { autoplay.onChange(!autoplay.on); actions.input() }
                .padding(3.dp).testTag("player:autoplay")
                .semantics { contentDescription = "Autoplay" },
            contentAlignment = if (autoplay.on) Alignment.CenterEnd else Alignment.CenterStart,
        ) { Box(Modifier.size(14.dp).clip(CircleShape).background(if (autoplay.on) Color.White else Color.White.copy(alpha = 0.8f))) }
    }
}

/** The page's thin progress line while the controls are hidden (frame 2), cut at the chapters like the seek bar. */
@Composable
private fun HiddenLine(spec: PlayerSpec, frame: State<Long>, modifier: Modifier) {
    val spans = remember(spec.chapters, spec.durationMs) { chapterSpans(spec.chapters, spec.durationMs) }
    Box(
        modifier.testTag("player:line").drawBehind {
            frame.value
            val thick = 2.dp.toPx()
            val played = (spec.position().toFloat() / spec.durationMs).coerceIn(0f, 1f) * size.width
            chapterPieces(spans, size.width, 2.dp.toPx()).forEach { (l, r) ->
                drawRect(Color.White.copy(alpha = 0.32f), Offset(l, size.height - thick), Size(r - l, thick))
                if (played > l) drawRect(PEACH, Offset(l, size.height - thick), Size(minOf(r, played) - l, thick))
            }
        },
    )
}

/** "2x speed" while a finger holds the picture (and the speed a middle drag sets). */
@Composable
private fun HoldPill(text: String, modifier: Modifier) {
    Text(
        text, color = Color(0xFF241C18), fontSize = 13.sp, fontWeight = FontWeight.Bold,
        modifier = modifier.background(Color.White.copy(alpha = 0.92f), CircleShape).padding(horizontal = 14.dp, vertical = 8.dp).testTag("player:hold"),
    )
}

/** The same recovery controls on the regular player and on the settled page of a Shorts pager. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BoxScope.PlayerProblemCard(problem: PlayerProblem, layout: PlayerLayerLayout, modifier: Modifier = Modifier) {
    val fonts = orbitFonts()
    val firstAction = remember { FocusRequester() }
    val inputMode = LocalInputModeManager.current
    if (problem.actions.isNotEmpty()) {
        LaunchedEffect(problem.actions.size) {
            // The wide page takes focus when it opens. Give the D-pad a target once that page is in place.
            if (inputMode.inputMode == InputMode.Keyboard) {
                withInfiniteAnimationFrameNanos { }
                firstAction.requestFocus()
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.62f)))
    Column(
        modifier.align(Alignment.Center).widthIn(max = 420.dp).directionalFocus().verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = 6.dp).testTag("player:problem").semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(problem.title, color = Color.White, textAlign = TextAlign.Center,
            style = TextStyle(fontFamily = fonts.text, fontWeight = FontWeight.Bold, fontSize = if (layout == PlayerLayerLayout.PAGE) 15.sp else 17.sp))
        problem.detail?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, color = Color.White.copy(alpha = 0.9f), textAlign = TextAlign.Center,
                style = TextStyle(fontFamily = fonts.text, fontWeight = FontWeight.Medium, fontSize = 13.sp))
        }
        Spacer(Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            problem.actions.forEachIndexed { index, action ->
                ProblemButton(action.label, action.onClick, primary = index == 0,
                    modifier = if (index == 0) Modifier.focusRequester(firstAction) else Modifier)
            }
            ProblemButton("Try again", problem.onRetry, primary = problem.actions.isEmpty(), modifier = Modifier.testTag("player:retry"))
        }
    }
}

@Composable
private fun ProblemButton(label: String, onClick: () -> Unit, primary: Boolean, modifier: Modifier) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier.cosmoFocusRing(interaction, 24.dp, floating = true).clip(CircleShape)
            .background(if (primary) PEACH else PlayerLook.ground)
            .then(if (primary) Modifier else Modifier.border(1.dp, PlayerLook.dim, CircleShape))
            .clickable(interactionSource = interaction, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (primary) Color(0xFF2A100A) else Color.White, textAlign = TextAlign.Center,
            style = TextStyle(fontFamily = orbitFonts().text, fontWeight = FontWeight.Bold, fontSize = 14.sp))
    }
}

/** While the screen is locked: a tap brings the unlock button for 3 s. */
@Composable
private fun UnlockButton(shownAt: MutableState<Long>, onUnlock: () -> Unit, modifier: Modifier) {
    var visible by remember { mutableStateOf(true) }
    LaunchedEffect(shownAt.value) { visible = true; delay(3_000); visible = false }
    if (!visible) return
    Row(
        modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).clickable(role = Role.Button, onClick = onUnlock)
            .padding(horizontal = 16.dp, vertical = 10.dp).testTag("player:unlock"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(PlayerIcons.LockOpen, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Tap to unlock", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ---- the gestures' feedback --------------------------------------------------------------------------------------------------------

/** What the gestures show: the skip run and its fade, the 2x hold, the brightness or volume meter. */
@Stable
internal class LayerFeedback {
    var run by mutableStateOf<SkipRun?>(null)
    val alpha = Animatable(0f)
    var holding by mutableStateOf(false)
    /** The speed a drag in the middle of full screen sets, while it does. */
    var speedShown by mutableStateOf<Float?>(null)
    var meter by mutableStateOf<LevelKind?>(null)
    val meterLevel = mutableFloatStateOf(0f)

    suspend fun flash() {
        alpha.snapTo(1f)
        delay(350)
        alpha.animateTo(0f, tween(450))
    }
}

/** The skip's soft half-circle at the side it went, with the run's total: "+10 s", "+30 s". */
@Composable
private fun BoxScope.SkipFlashes(feedback: LayerFeedback, stepMs: Long) {
    val run = feedback.run ?: return
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = feedback.alpha.value }) {
        val wide = maxWidth * 0.42f
        val forward = run.forward
        Box(
            Modifier.align(if (forward) Alignment.CenterEnd else Alignment.CenterStart)
                .offset(x = if (forward) wide * 0.35f else -wide * 0.35f)
                .size(wide, maxHeight * 1.2f).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)),
        )
        Column(
            Modifier.align(if (forward) Alignment.CenterEnd else Alignment.CenterStart).width(wide * 0.65f).testTag("player:skip-flash"),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(if (forward) "›››" else "‹‹‹", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
            Text((if (forward) "+" else "−") + "${(run.totalMs.coerceAtLeast(stepMs)) / 1000} s", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// ---- keys -------------------------------------------------------------------------------------------------------------------------

/** The names [layerKey] reads, for the Compose keys it knows. */
private val KEY_NAMES: Map<Key, String> = mapOf(
    Key.Spacebar to "Space", Key.DirectionLeft to "Left", Key.DirectionRight to "Right", Key.DirectionUp to "Up", Key.DirectionDown to "Down",
    Key.Escape to "Escape", Key.Comma to "Comma", Key.Period to "Period",
    Key.K to "K", Key.J to "J", Key.L to "L", Key.M to "M", Key.F to "F", Key.T to "T", Key.C to "C", Key.N to "N", Key.P to "P",
    Key.Zero to "0", Key.One to "1", Key.Two to "2", Key.Three to "3", Key.Four to "4",
    Key.Five to "5", Key.Six to "6", Key.Seven to "7", Key.Eight to "8", Key.Nine to "9",
    Key.NumPad0 to "0", Key.NumPad1 to "1", Key.NumPad2 to "2", Key.NumPad3 to "3", Key.NumPad4 to "4",
    Key.NumPad5 to "5", Key.NumPad6 to "6", Key.NumPad7 to "7", Key.NumPad8 to "8", Key.NumPad9 to "9",
)

/** The name of [event]'s key for [layerKey], or null for a key the player has no use for. */
fun playerKeyName(event: KeyEvent): String? = KEY_NAMES[event.key]

/** A key that reached the layer, carried out on [spec]; true when it was the player's. Esc leaves full screen only. */
internal fun handleLayerKey(event: KeyEvent, spec: PlayerSpec, fullScreen: Boolean, onInput: () -> Unit): Boolean {
    if (event.type != KeyEventType.KeyDown || event.isAltPressed) return false
    val name = playerKeyName(event) ?: return false
    if (spec.problem != null && (name == "Left" || name == "Right" || name == "Up" || name == "Down")) return false
    val action = layerKey(name, event.isShiftPressed, event.isCtrlPressed || event.isMetaPressed) ?: return false
    val done = performLayerKey(action, spec, fullScreen)
    if (done) onInput()
    return done
}

/** Carries out a key's [action] on [spec] (each mode's own parts: its volume, captions, queue, theatre). True when it did. */
fun performLayerKey(action: LayerKey, spec: PlayerSpec, fullScreen: Boolean): Boolean {
    val seekable = spec.durationMs > 0
    when (action) {
        LayerKey.TogglePlay -> spec.onPlayPause()
        is LayerKey.SeekBy -> if (seekable) spec.onSeek((spec.position() + action.deltaMs).coerceIn(0L, spec.durationMs)) else return false
        is LayerKey.SeekToFraction -> if (seekable) spec.onSeek((spec.durationMs * action.fraction).toLong()) else return false
        is LayerKey.Volume -> spec.volume?.let { v -> v.setLevel?.invoke((v.level() + action.delta).coerceIn(0f, 1f)) } ?: return false
        LayerKey.ToggleMute -> spec.volume?.onMute?.invoke() ?: return false
        LayerKey.Captions -> spec.captions?.takeIf { it.available }?.onToggle?.invoke() ?: return false
        LayerKey.Next -> spec.onNext?.invoke() ?: return false
        LayerKey.Previous -> spec.onPrevious?.invoke() ?: return false
        is LayerKey.Speed -> spec.speed?.let { it.set((it.get() + action.delta).coerceIn(0.25f, 4f)) } ?: return false
        LayerKey.FullWindow -> spec.onFullScreen?.invoke() ?: return false
        LayerKey.ExitFullWindow -> if (fullScreen) spec.onFullScreen?.invoke() ?: return false else return false
        LayerKey.Theatre -> spec.theatre?.let { it.onChange(!it.on) } ?: return false
        LayerKey.PictureInPicture -> spec.onPip?.invoke() ?: return false
        LayerKey.NextChapter -> spec.onSeek(chapterJump(spec.chapters, spec.position(), forward = true) ?: return false)
        LayerKey.PreviousChapter -> spec.onSeek(chapterJump(spec.chapters, spec.position(), forward = false) ?: return false)
    }
    return true
}
