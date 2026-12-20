package com.cosmotune.video.ui.player

import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.cosmotune.video.resources.video_exit_fullscreen
import com.cosmotune.media.segments.SegmentAction
import com.cosmotune.ui.fullscreen.FullScreenSpeed
import com.cosmotune.ui.fullscreen.rememberFullScreenFill
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.videoplayer.PlayerCaptions
import com.cosmotune.ui.videoplayer.PlayerChapter
import com.cosmotune.ui.videoplayer.PlayerLayer
import com.cosmotune.ui.videoplayer.PlayerLayerLayout
import com.cosmotune.ui.videoplayer.PlayerLive
import com.cosmotune.ui.videoplayer.PlayerSegment
import com.cosmotune.ui.videoplayer.PlayerSpec
import com.cosmotune.ui.videoplayer.PlayerToggle
import com.cosmotune.ui.videoplayer.PlayerVolume
import com.cosmotune.ui.videoplayer.bottomClearance
import com.cosmotune.video.design.VideoMetrics
import com.cosmotune.video.graph.LocalVideoGraph
import com.cosmotune.video.local.LocalVideo
import com.cosmotune.video.local.VideoAspect
import com.cosmotune.video.player.LiveWindow
import com.cosmotune.video.player.PlaybackUiState
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.VideoPlayback
import com.cosmotune.video.player.VideoScale
import com.cosmotune.video.player.VideoSurfaceProvider
import com.cosmotune.video.player.controller.VideoPlayerController
import com.cosmotune.video.settings.VideoSettings
import com.cosmotune.video.ui.blocks.ThumbnailFrame
import com.cosmotune.video.ui.local.LocalPlayerSession
import kotlinx.coroutines.delay

/**
 * Where the player box is drawn (spec 5.4, 6.5): [PAGE] the phone's watch page (portrait), [FULLSCREEN] the phone in full screen or
 * landscape (and picture-in-picture), [WINDOW] the desktop's page or its full window.
 */
enum class PlayerLayout { PAGE, FULLSCREEN, WINDOW }

/** The one player layer's layout for a box [layout] (the desktop's full window is the desktop's). */
internal fun layerLayoutOf(layout: PlayerLayout): PlayerLayerLayout = when (layout) {
    PlayerLayout.PAGE -> PlayerLayerLayout.PAGE
    PlayerLayout.FULLSCREEN -> PlayerLayerLayout.FULL
    PlayerLayout.WINDOW -> PlayerLayerLayout.DESK
}

/**
 * The video and the one player's controls over it (com.cosmotune.ui.videoplayer.PlayerLayer, the player-controls board the owner
 * approved on 2026-11-30): [surface]'s picture on [ground] (black, or the page card's colour round a fitted picture), the poster
 * until the first frame, the subtitles (lifted over the controls while they show), and the controls of [layout]: the phone page,
 * full screen, or the desktop's row (its full window with [desktopFullWindow]). The seek bar is cut into the video's chapters with
 * SponsorBlock's segments on it and the storyboard frame over it; the settings are the player's own sheet on the phone and its
 * menu on the desktop; SponsorBlock's Skip, the "Skipped" toast, the stats card and the error with Try again sit over it.
 *
 * [onCollapse] is the page's collapse (and its swipe down), [onToggleFullscreen] full screen in and out (the button, the swipe up,
 * a double click, F), [onEnterPip] picture in picture where there is one, [theatre] and [autoplay] the wide page's. [chrome] false
 * draws the picture and its subtitles only (picture-in-picture). [scale] sets the picture's fit (Whole or Fill) on the page; full
 * screen keeps the fill the look settings remember. [onBoundsChanged] reports the box's window bounds.
 */
@Composable
fun VideoPlayerBox(
    playback: VideoPlayback,
    surface: VideoSurfaceProvider?,
    layout: PlayerLayout,
    modifier: Modifier = Modifier,
    onCollapse: (() -> Unit)? = null,
    onToggleFullscreen: () -> Unit,
    onEnterPip: (() -> Unit)? = null,
    onBoundsChanged: (Rect) -> Unit = {},
    title: String? = null,
    desktopFullWindow: Boolean = false,
    chrome: Boolean = true,
    scale: VideoScale? = null,
    ground: Color = Color.Black,
    /** The video's picture, shown until the first frame and behind the error. */
    poster: String? = null,
    theatre: PlayerToggle? = null,
    autoplay: PlayerToggle? = null,
    /** Whether the collapse button shows on the picture (false where the page's own top row has one; the swipe down stays). */
    collapseButton: Boolean = true,
) {
    val state by playback.state.collectAsState()
    val settings by LocalVideoGraph.current.settings.settings.collectAsState()
    val fullScreen = layout == PlayerLayout.FULLSCREEN || desktopFullWindow
    val (fullFill, setFullFill) = rememberFullScreenFill()
    // A file on the device is shaped by the person's aspect choice, in every layout; full screen's fill and pinch set fit or fill.
    val localAspect = if (LocalVideo.isLocal(state.item?.id)) LocalPlayerSession.aspect else null
    val shownScale = when {
        scale != null && !fullScreen -> scale
        fullScreen && fullFill -> VideoScale.FILL
        else -> VideoScale.FIT
    }
    val captionSp = subtitleSp(layout, desktopFullWindow)
    val layerLayout = layerLayoutOf(layout)

    Box(
        modifier
            // The band around the picture: black (a media scrim, the documented exception), or the page card's colour.
            .background(ground)
            .onGloballyPositioned { onBoundsChanged(it.boundsInWindow()) },
    ) {
        if (state.embedded != null) {
            // The site draws its own controls. Never place native chrome or gesture targets over its player.
            if (fullScreen && chrome) {
                androidx.compose.foundation.layout.Row(Modifier.fillMaxSize()) {
                    EmbeddedYoutubePlayer(playback, Modifier.weight(1f).fillMaxSize())
                    com.cosmotune.ui.orbit.OrbitRoundButton(
                        com.cosmotune.ui.components.CosmoIcons.Close,
                        org.jetbrains.compose.resources.stringResource(com.cosmotune.video.resources.Res.string.video_exit_fullscreen),
                        Color.White, onToggleFullscreen, onInk = Color.Black,
                    )
                }
            } else EmbeddedYoutubePlayer(playback, Modifier.fillMaxSize())
            return@Box
        }
        val picture: @Composable BoxScope.(Boolean) -> Unit = { shown ->
            if (localAspect != null) surface?.Surface(Modifier.fillMaxSize(), localAspect) else surface?.Surface(Modifier.fillMaxSize(), shownScale)
            val failed = state.error != null || state.status == PlayerStatus.ERROR
            if (poster != null && (failed || state.status == PlayerStatus.LOADING || state.status == PlayerStatus.IDLE)) {
                ThumbnailFrame(poster, Modifier.matchParentSize().testTag("video:watch:poster"), RectangleShape)
            }
            PlaybackSubtitles(
                playback, settings, captionSp,
                lift = { if (shown) 1f else 0f }, liftDp = if (layerLayout == PlayerLayerLayout.PAGE) 52.dp else bottomClearance(layerLayout, true),
            )
        }
        if (!chrome) {
            picture(false)
            return@Box
        }
        val pageColors = LocalCosmoColors.current
        val darkColors = com.cosmotune.ui.theme.rememberDarkChromeColors()
        val platform = rememberPlayerPlatform(playback)
        val playhead = rememberPlayhead(playback)
        var statsShown by PlayerStatsSwitch::shown
        RunPlayhead(playhead, if (state.pendingSkip != null || statsShown) TickMode.SLOW else TickMode.OFF)
        val spec = videoSpec(
            playback, state, settings, platform, title, layout,
            onCollapse = onCollapse.takeIf { layout == PlayerLayout.PAGE },
            onFullScreen = onToggleFullscreen,
            onPip = onEnterPip,
            theatre = theatre.takeIf { !fullScreen },
            autoplay = autoplay.takeIf { layout == PlayerLayout.WINDOW && !fullScreen },
            fill = if (!fullScreen) null else if (localAspect != null) {
                PlayerToggle(localAspect == VideoAspect.FILL) { LocalPlayerSession.aspect = if (it) VideoAspect.FILL else VideoAspect.FIT }
            } else PlayerToggle(fullFill, setFullFill),
            collapseButton = collapseButton,
            settingsPanel = { onDismiss ->
                // The phone's settings are a sheet over the page, in the page's colours; the desktop's menu is the player's dark one.
                CompositionLocalProvider(LocalCosmoColors provides if (layout == PlayerLayout.WINDOW) darkColors else pageColors) {
                    if (layout == PlayerLayout.WINDOW) PlayerSettingsMenu(playback, state, settings, PlayerStatsSwitch.shown, { PlayerStatsSwitch.shown = !PlayerStatsSwitch.shown }, onDismiss)
                    else PlayerSettingsSheet(playback, state, settings, PlayerStatsSwitch.shown, { PlayerStatsSwitch.shown = !PlayerStatsSwitch.shown }, onDismiss)
                }
            },
        )
        PlayerLayer(spec, layerLayout, Modifier.fillMaxSize(), fullScreen = fullScreen, picture = picture) { over ->
            CompositionLocalProvider(LocalCosmoColors provides darkColors) {
                state.pendingSkip?.let { segment ->
                    SkipSegmentButton(segment, playback, playhead, onSkip = { playback.skipPending() },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = over.endClearance - SKIP_END_DP.dp, bottom = over.bottomClearance))
                }
                SegmentSkippedToast(state.lastSkip, onUndo = { playback.undoSkip() }, bottomDp = over.bottomClearance.value, modifier = Modifier.align(Alignment.BottomCenter))
                if (statsShown) PlayerStats(playback, state, playhead, ChromeMetrics.of(layout, desktopFullWindow), Modifier.align(Alignment.TopStart).padding(top = 48.dp))
            }
        }
    }
}

/**
 * What the one player shows for [playback] ([PlayerSpec]): the title and channel; play, which plays an ended video again from the
 * start; the length (a live stream's window up to its edge, with Go live when behind it); the chapters and SponsorBlock's
 * segments (when they are on the bar); the double tap's step from the settings; captions (the settings' language first); the
 * queue's previous and next; the speed; the desktop's volume; the storyboard frame over the seek bar; and the error with Try again.
 */
@Composable
internal fun videoSpec(
    playback: VideoPlayback,
    state: PlaybackUiState,
    settings: VideoSettings,
    platform: PlayerPlatformControls,
    title: String?,
    layout: PlayerLayout,
    onCollapse: (() -> Unit)?,
    onFullScreen: (() -> Unit)?,
    onPip: (() -> Unit)?,
    theatre: PlayerToggle?,
    autoplay: PlayerToggle?,
    fill: PlayerToggle?,
    settingsPanel: (@Composable (onDismiss: () -> Unit) -> Unit)?,
    collapseButton: Boolean = true,
): PlayerSpec {
    val live = state.live
    val duration = if (live) LiveWindow.liveEdgeMs(state.durationMs) else state.durationMs
    val failed = state.error != null || state.status == PlayerStatus.ERROR
    val queue = state.queue.isNotEmpty() || state.autoplay
    val chapters = remember(state.details?.chapters) { state.details?.chapters.orEmpty().map { PlayerChapter(it.startMs, it.title) } }
    val showSegments = settings.sponsorBlock && settings.segmentsOnBar && !live
    val segments = remember(state.segments, showSegments) {
        if (!showSegments) emptyList() else state.segments
            .filter { it.action != SegmentAction.FULL && it.action != SegmentAction.CHAPTER }
            .map { PlayerSegment(it.startMs, if (it.action == SegmentAction.POI) it.startMs else it.endMs, Color(it.category.colorArgb)) }
    }
    val storyboard = state.details?.storyboard
    val upcoming = LiveWindow.isUpcoming(state)
    val problem = if (failed || upcoming) playbackProblem(playback, state) else null
    return PlayerSpec(
        title = title ?: state.item?.title.orEmpty(),
        subtitle = state.item?.channelName,
        playing = state.playing && (state.status == PlayerStatus.READY || state.status == PlayerStatus.BUFFERING),
        position = playback::positionMs,
        durationMs = if (failed || upcoming) 0L else duration,
        onPlayPause = {
            val item = playback.state.value.item
            if (playback.state.value.status == PlayerStatus.ENDED && item != null) playback.play(item.id, startMs = 0L) else playback.togglePlayPause()
        },
        onSeek = playback::seekTo,
        buffered = { playback.state.value.bufferedMs },
        loading = state.status == PlayerStatus.BUFFERING || state.status == PlayerStatus.LOADING,
        live = if (live) PlayerLive(behind = { showsGoLive(playback.positionMs(), playback.state.value.durationMs) }, onGoLive = { goToLive(playback, playback.state.value) }) else null,
        chapters = if (live) emptyList() else chapters,
        segments = segments,
        skipMs = settings.doubleTapSeconds * 1000L,
        captions = PlayerCaptions(on = state.subtitleLanguage != null, available = state.subtitles.isNotEmpty(), onToggle = {
            val s = playback.state.value
            playback.selectSubtitles(if (s.subtitleLanguage != null) null else preferredSubtitle(s, settings))
        }),
        settingsPanel = settingsPanel,
        onPrevious = if (queue) ({ playback.playPrevious() }) else null,
        onNext = if (queue) ({ playback.playNext() }) else null,
        speed = if (live) null else FullScreenSpeed({ playback.state.value.speed }, playback::setSpeed),
        onPip = onPip,
        theatre = theatre,
        autoplay = autoplay,
        volume = if (layout == PlayerLayout.WINDOW) PlayerVolume(platform::volume, platform::setVolume, state.muted) { playback.setMuted(!playback.state.value.muted) } else null,
        onFullScreen = onFullScreen,
        onCollapse = onCollapse,
        fill = fill,
        seekPreview = storyboard?.let { board -> { at: Long -> StoryboardImage(board, com.cosmotune.video.player.ScrubberGeometry.storyboardFrame(board, at), Modifier.fillMaxSize()) } },
        problem = problem,
        collapseButton = collapseButton,
        swipeEdge = settings.swipeEdgePercent / 100f,
        swipeSpeed = settings.swipeSpeed,
    )
}

/** The subtitles' size for each layout (spec 6.5): 16 sp in the phone's page, 20 in its full screen, 22 on the desktop page, 28 in the full window. */
private fun subtitleSp(layout: PlayerLayout, fullWindow: Boolean): Float = when {
    fullWindow -> VideoMetrics.SUB_SP_DESKTOP_FULL
    layout == PlayerLayout.WINDOW -> VideoMetrics.SUB_SP_DESKTOP
    layout == PlayerLayout.FULLSCREEN -> VideoMetrics.SUB_SP_PHONE_FULL
    else -> VideoMetrics.SUB_SP_PHONE
}

// ---- the chrome's clock -------------------------------------------------------------------------------------------------------

/** The milliseconds the chrome's timers count in: monotonic, so a change of the wall clock moves nothing. */
internal fun chromeNowMs(): Long = System.nanoTime() / 1_000_000

// ---- the playhead ticker --------------------------------------------------------------------------------------------------------

/** How often the playhead is sampled: every frame (playing, chrome shown), four times a second (paused or only the stats), or not at all. */
internal enum class TickMode { FRAME, SLOW, OFF }

/**
 * The playhead for the chrome without making it composition state: [frame] changes on every sample and is read only inside draw
 * lambdas (so a sample invalidates drawing, never composition), [second] is the whole second the time text shows (it changes once a
 * second while playing). [sample] is the only place that asks the playback for its position outside a draw lambda.
 */
@Stable
internal class Playhead(private val playback: VideoPlayback) {
    val frame = mutableLongStateOf(0L)
    val second = mutableLongStateOf(0L)

    fun sample(stamp: Long) {
        frame.longValue = stamp
        val now = playback.positionMs() / 1000
        if (now != second.longValue) second.longValue = now
    }

    /** Draws again now (after a seek made while paused). */
    fun refresh() = sample(frame.longValue + 1)

    /** The playhead now, for an event handler (a key that starts a scrub); never read it in composition. */
    fun now(): Long = playback.positionMs()
}

@Composable
internal fun rememberPlayhead(playback: VideoPlayback): Playhead = remember(playback) { Playhead(playback) }

@Composable
internal fun RunPlayhead(playhead: Playhead, mode: TickMode) {
    // One lambda for every frame: nothing is allocated per frame by this loop.
    val onFrame: (Long) -> Unit = remember(playhead) { { nanos -> playhead.sample(nanos / 1_000_000) } }
    LaunchedEffect(playhead, mode) {
        playhead.refresh()
        when (mode) {
            TickMode.FRAME -> while (true) withInfiniteAnimationFrameNanos(onFrame)
            TickMode.SLOW -> while (true) {
                delay(VideoPlayerController.TICK_MS)
                playhead.refresh()
            }
            TickMode.OFF -> Unit
        }
    }
}
