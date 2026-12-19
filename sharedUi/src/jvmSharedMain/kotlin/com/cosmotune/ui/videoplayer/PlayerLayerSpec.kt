package com.cosmotune.ui.videoplayer

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.cosmotune.ui.fullscreen.FullScreenSpeed
import com.cosmotune.ui.orbit.OrbitMenuItem

/** A chapter of what plays: where it starts and its name. */
class PlayerChapter(val startMs: Long, val title: String)

/** A coloured stretch on the seek bar (SponsorBlock's segments): from, to and its colour. A mark when [endMs] equals [startMs]. */
class PlayerSegment(val startMs: Long, val endMs: Long, val color: Color)

/** One line of the settings (gear) menu that opens a list of its own: its [title], what is chosen now, the picks. */
class PlayerMenu(
    val title: String, val detail: String? = null, val icon: ImageVector? = null, val items: List<OrbitMenuItem>,
    /** A richer picker can own its own focus and scrolling outside the compact settings popup. */
    val openPicker: (() -> Unit)? = null,
)

/** A round button on the picture (Watch's Episodes): icon, label (its tooltip), what it does, and whether it is on. */
class PlayerButton(val icon: ImageVector, val label: String, val onClick: () -> Unit, val on: Boolean = false, val testTag: String? = null)

/** An on/off control (theatre, autoplay, fill): whether it is on and how to change it. */
class PlayerToggle(val on: Boolean, val onChange: (Boolean) -> Unit)

/** The captions button: whether captions show, whether there are any, and the toggle. */
class PlayerCaptions(val on: Boolean, val available: Boolean, val onToggle: () -> Unit)

/** The desktop's volume: the level now (0..1, read while drawing), setting it (null: mute only, no slider), muted, and the mute button. */
class PlayerVolume(val level: () -> Float, val setLevel: ((Float) -> Unit)?, val muted: Boolean, val onMute: () -> Unit)

/** An optional way to continue when playback fails, supplied by the mode that owns the video. */
class PlayerProblemAction(val label: String, val onClick: () -> Unit)

/** A failure over the picture, always with Try again ([onRetry]); [detail] says what happened in plain words. */
class PlayerProblem(
    val title: String,
    val detail: String?,
    val onRetry: () -> Unit,
    val actions: List<PlayerProblemAction> = emptyList(),
)

/** A live stream: whether the playhead is behind the live edge (read now and then), and the way back to it. */
class PlayerLive(val behind: () -> Boolean, val onGoLive: () -> Unit)

/**
 * Everything the one player layer shows and does, from the mode that plays (Video, Watch, Local files, Music's Cinema). Only
 * what is given shows: a null button is not drawn. [position] and [buffered] are read while drawing or a few times a second,
 * never in composition.
 */
class PlayerSpec(
    val title: String,
    val subtitle: String? = null,
    val playing: Boolean,
    val position: () -> Long,
    val durationMs: Long,
    val onPlayPause: () -> Unit,
    val onSeek: (Long) -> Unit,
    val buffered: () -> Long = { 0L },
    /** Buffering or starting: the loading blob while the controls are hidden. */
    val loading: Boolean = false,
    /** A live stream (null: not live): the Live badge or Go live instead of the time, no chapters. */
    val live: PlayerLive? = null,
    val chapters: List<PlayerChapter> = emptyList(),
    val segments: List<PlayerSegment> = emptyList(),
    /** How far back and ahead the middle buttons, a double tap and J / L go. */
    val skipMs: Long = 10_000L,
    val captions: PlayerCaptions? = null,
    /** The gear's lists (each mode's own: quality, speed, captions, audio, sources). */
    val settings: List<PlayerMenu> = emptyList(),
    /** A mode's own settings instead of [settings] (Video's sheet on the phone, its menu on the desktop), shown while open. */
    val settingsPanel: (@Composable (onDismiss: () -> Unit) -> Unit)? = null,
    /** Buttons at the top right before captions (Watch's Episodes). */
    val topActions: List<PlayerButton> = emptyList(),
    val onPrevious: (() -> Unit)? = null,
    val onNext: (() -> Unit)? = null,
    val speed: FullScreenSpeed? = null,
    val onPip: (() -> Unit)? = null,
    val theatre: PlayerToggle? = null,
    val autoplay: PlayerToggle? = null,
    val volume: PlayerVolume? = null,
    /** Goes into or out of full screen (the desktop's full window); null where there is none. */
    val onFullScreen: (() -> Unit)? = null,
    /** The phone page's collapse: a swipe down, and the button at the top left unless the page has its own ([collapseButton]). */
    val onCollapse: (() -> Unit)? = null,
    val collapseButton: Boolean = true,
    /** Fill the screen or keep the picture's shape (full screen's ⋯ and the pinch). */
    val fill: PlayerToggle? = null,
    /** The frame at a time over the seek bar while it is dragged or hovered (Video's storyboard, Watch's thumbnails). */
    val seekPreview: (@Composable (Long) -> Unit)? = null,
    val problem: PlayerProblem? = null,
    /** Lines of the More (⋯) menu besides the buttons that did not fit. */
    val moreItems: List<OrbitMenuItem> = emptyList(),
    /** How wide full screen's brightness and volume sides are (a share of the width each). */
    val swipeEdge: Float = SKIP_ZONE,
    /** Whether a vertical drag in the middle of full screen sets the speed (else a swipe down leaves). */
    val swipeSpeed: Boolean = false,
)
