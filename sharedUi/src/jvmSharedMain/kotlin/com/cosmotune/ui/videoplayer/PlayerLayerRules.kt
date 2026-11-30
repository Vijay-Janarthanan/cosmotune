package com.cosmotune.ui.videoplayer

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/*
 * The pure rules of the one player layer (the approved player-controls board): what a tap or click on the picture does, where the
 * chapters cut the seek bar, which buttons fit at a width and which go into More, and the double-tap skips that add up.
 */

/**
 * Where the controls are drawn (the board's frames): [PAGE] the phone's page (frames 1, 2, 5), [FULL] the phone's full screen
 * (frame 3), [DESK] the desktop's page and its full window, YouTube's one row under the seek bar (frame 4).
 */
enum class PlayerLayerLayout { PAGE, FULL, DESK }

/** What pressed the picture: a finger (or a pen), or a mouse. The board's rules follow this, never the layout. */
enum class PointerKind { TOUCH, MOUSE }

/** A single tap (click) or the second of a double tap (double click). */
enum class PictureTap { SINGLE, DOUBLE }

/** What a tap or click on the picture does. */
enum class PictureAction { TOGGLE_CONTROLS, PLAY_PAUSE, SKIP_BACK, SKIP_AHEAD, TOGGLE_FULL_SCREEN, SHOW_UNLOCK }

/** Which part of the width a double tap landed in: the outer 40 % skip, the middle is a plain tap. */
enum class TapZone { LEFT, MIDDLE, RIGHT }

/** The share of the width at each side where a double tap skips. */
const val SKIP_ZONE = 0.4f

fun tapZone(fraction: Float): TapZone = when {
    fraction < SKIP_ZONE -> TapZone.LEFT
    fraction > 1f - SKIP_ZONE -> TapZone.RIGHT
    else -> TapZone.MIDDLE
}

/**
 * The board's table "What each touch does", by the pointer that made the tap ([kind]) and never by the [layout]:
 * - a touch tap shows or hides the controls and never pauses, on the phone page, in full screen, on a tablet or a touch laptop;
 * - a touch double tap on the left or right [SKIP_ZONE] skips back or ahead; in the middle it is a plain tap;
 * - a mouse click plays or pauses (YouTube on a computer); a double click goes in or out of full screen;
 * - while full screen is [locked], any tap only brings back the unlock button.
 */
@Suppress("UNUSED_PARAMETER")
fun pictureAction(kind: PointerKind, tap: PictureTap, fraction: Float, layout: PlayerLayerLayout, locked: Boolean = false): PictureAction = when {
    locked -> PictureAction.SHOW_UNLOCK
    kind == PointerKind.MOUSE -> if (tap == PictureTap.SINGLE) PictureAction.PLAY_PAUSE else PictureAction.TOGGLE_FULL_SCREEN
    tap == PictureTap.SINGLE -> PictureAction.TOGGLE_CONTROLS
    else -> when (tapZone(fraction)) {
        TapZone.LEFT -> PictureAction.SKIP_BACK
        TapZone.RIGHT -> PictureAction.SKIP_AHEAD
        TapZone.MIDDLE -> PictureAction.TOGGLE_CONTROLS
    }
}

/** A run of double-tap skips on one side: how far it has gone ([totalMs]) and when its last tap was ([atMs]). */
data class SkipRun(val forward: Boolean, val totalMs: Long, val atMs: Long)

/** How long after a skip another tap on the same side adds to it ("keep tapping to add more"). */
const val SKIP_RUN_MS = 1_000L

/** The run after one more skip of [stepMs] at [nowMs]: added to [run] when it goes the same way and is still going, else a new one. */
fun nextSkipRun(run: SkipRun?, forward: Boolean, stepMs: Long, nowMs: Long): SkipRun =
    if (run != null && run.forward == forward && nowMs - run.atMs < SKIP_RUN_MS) SkipRun(forward, run.totalMs + stepMs, nowMs)
    else SkipRun(forward, stepMs, nowMs)

/** Whether a single tap at [fraction] carries [run] on (a tap on its side while it is going), rather than toggling the controls. */
fun continuesSkipRun(run: SkipRun?, fraction: Float, nowMs: Long): Boolean {
    if (run == null || nowMs - run.atMs >= SKIP_RUN_MS) return false
    val zone = tapZone(fraction)
    return zone != TapZone.MIDDLE && (zone == TapZone.RIGHT) == run.forward
}

/** The index of the chapter playing at [timeMs] (the last to start at or before it), or -1 before the first. */
fun chapterIndexAt(chapters: List<PlayerChapter>, timeMs: Long): Int {
    var best = -1
    for (i in chapters.indices) {
        val c = chapters[i]
        if (c.startMs <= timeMs && (best < 0 || c.startMs >= chapters[best].startMs)) best = i
    }
    return best
}

/**
 * The stretches of the seek bar, as fractions of its width: one per chapter (start, end), from 0 to 1 in order, or the whole bar
 * when there are fewer than two chapters or no length. Chapters at or past the end, and a repeated start, make no stretch.
 */
fun chapterSpans(chapters: List<PlayerChapter>, durationMs: Long): List<ClosedFloatingPointRange<Float>> {
    if (durationMs <= 0 || chapters.size < 2) return listOf(0f..1f)
    val starts = chapters.map { it.startMs }.filter { it in 1 until durationMs }.distinct().sorted()
    if (starts.isEmpty()) return listOf(0f..1f)
    val cuts = listOf(0f) + starts.map { (it.toDouble() / durationMs).toFloat() } + listOf(1f)
    return cuts.zipWithNext { a, b -> a..b }
}

/**
 * The drawn pieces of a bar [width] wide, cut by [gap] between the [spans] (the board's chapter gaps): each piece's left and
 * right edge. A piece too narrow for its gaps is dropped rather than drawn backwards.
 */
fun chapterPieces(spans: List<ClosedFloatingPointRange<Float>>, width: Float, gap: Float): List<Pair<Float, Float>> =
    spans.mapIndexedNotNull { i, span ->
        val left = span.start * width + if (i == 0) 0f else gap / 2f
        val right = span.endInclusive * width - if (i == spans.lastIndex) 0f else gap / 2f
        if (right > left) left to right else null
    }

/** The index of the span at [fraction] (0..1) of the bar; the last one at its very end. */
fun spanAt(spans: List<ClosedFloatingPointRange<Float>>, fraction: Float): Int {
    val f = fraction.coerceIn(0f, 1f)
    val i = spans.indexOfFirst { f >= it.start && f < it.endInclusive }
    return if (i >= 0) i else spans.lastIndex
}

/**
 * One button that may not fit: its [id], its width with its spacing, and its [priority] (higher stays longer). [keep] never goes
 * into More (play, full screen, settings).
 */
class ControlSlot(val id: String, val widthDp: Float, val priority: Int = 0, val keep: Boolean = false)

/** The buttons that show, in their own order, and those that go into the More (⋯) menu ([overflow], in their own order too). */
data class ControlFit(val shown: List<String>, val overflow: List<String>)

/**
 * Which of [slots] fit in [availableDp]: all of them when they do; otherwise a More button ([moreDp]) takes its place and the
 * kept slots, then the others by priority, fill what is left. Nothing is ever dropped silently: what does not show is in
 * [ControlFit.overflow] (the board's "Adaptive More sheet").
 */
fun fitControls(slots: List<ControlSlot>, availableDp: Float, moreDp: Float = 40f): ControlFit {
    if (slots.sumOf { it.widthDp.toDouble() } <= availableDp) return ControlFit(slots.map { it.id }, emptyList())
    var room = availableDp - moreDp
    val chosen = HashSet<String>()
    slots.filter { it.keep }.forEach { chosen += it.id; room -= it.widthDp }
    slots.filter { !it.keep }.sortedByDescending { it.priority }.forEach { s ->
        if (s.widthDp <= room) { chosen += s.id; room -= s.widthDp }
    }
    return ControlFit(slots.filter { it.id in chosen }.map { it.id }, slots.filter { it.id !in chosen }.map { it.id })
}

/**
 * The gap between the middle buttons ([sizesDp], left to right) in [availableDp]: [preferredDp] when there is room, less down to
 * [minDp]; -1 when even [minDp] does not fit (the caller then leaves previous and next out).
 */
fun centreGap(availableDp: Float, sizesDp: List<Float>, preferredDp: Float, minDp: Float): Float {
    if (sizesDp.size < 2) return preferredDp
    val free = (availableDp - sizesDp.sum()) / (sizesDp.size - 1)
    return when {
        free >= preferredDp -> preferredDp
        free >= minDp -> free
        else -> -1f
    }
}

/** A speed as the speed button writes it: "1x", "1.5x", "0.75x". */
fun speedText(speed: Float): String {
    val hundredths = kotlin.math.round(speed * 100).toInt()
    val whole = hundredths / 100
    val rest = hundredths % 100
    return when {
        rest == 0 -> "${whole}x"
        rest % 10 == 0 -> "$whole.${rest / 10}x"
        else -> "$whole.${rest.toString().padStart(2, '0')}x"
    }
}

/** The speeds the speed button offers. */
val PLAYER_SPEEDS = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

/** The time line beside the controls: "1:21 / 8:04" (hours when the video has them). */
fun timeLine(positionMs: Long, durationMs: Long): String = "${timeText(positionMs)} / ${timeText(durationMs)}"

/** A time as the controls write it: "0:05", "1:21", "1:02:03". */
fun timeText(ms: Long): String {
    val total = ms.coerceAtLeast(0) / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = (total % 60).toString().padStart(2, '0')
    return if (h > 0) "$h:${m.toString().padStart(2, '0')}:$s" else "$m:$s"
}

/** Where a chapter key goes: the next chapter's start, or this chapter's start (the one before when within 3 s of it). */
fun chapterJump(chapters: List<PlayerChapter>, positionMs: Long, forward: Boolean): Long? {
    if (chapters.size < 2) return null
    val sorted = chapters.sortedBy { it.startMs }
    return if (forward) sorted.firstOrNull { it.startMs > positionMs + 500 }?.startMs
    else {
        val current = sorted.indexOfLast { it.startMs <= positionMs }
        if (current < 0) null
        else if (positionMs - sorted[current].startMs > 3_000 || current == 0) sorted[current].startMs
        else sorted[current - 1].startMs
    }
}

/**
 * The full-screen layout on this device: the desktop's full window (frame 4) on a computer whose window is at least 600 dp wide,
 * the phone's full screen (frame 3) everywhere else (Android, and a desktop window narrowed to a phone's width).
 */
fun fullScreenLayoutFor(desktop: Boolean, widthDp: Float): PlayerLayerLayout =
    if (desktop && widthDp >= 600f) PlayerLayerLayout.DESK else PlayerLayerLayout.FULL

/** [content] filling the full-screen window, told [fullScreenLayoutFor] this device and the window's width. */
@Composable
fun FullScreenLayoutBox(content: @Composable (PlayerLayerLayout) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        content(fullScreenLayoutFor(com.cosmotune.ui.components.platformSdkInt == null, maxWidth.value))
    }
}

/** The zone of a full-screen drag: the left and right [edge] of the width (Video's setting, 25 to 50 %) are brightness and volume. */
fun swipeZone(fraction: Float, edge: Float): TapZone = when {
    fraction < edge -> TapZone.LEFT
    fraction > 1f - edge -> TapZone.RIGHT
    else -> TapZone.MIDDLE
}

/**
 * The speed a drag in the middle of full screen sets (Video's "swipe for speed"): up is faster, the picture's height spans 3x, in
 * steps of 0.25x between 0.25x and 4x. [dy] is the drag down from where it began, [height] the picture's.
 */
fun swipedSpeed(startSpeed: Float, dy: Float, height: Float): Float {
    val raw = startSpeed - dy / height.coerceAtLeast(1f) * 3f
    return (kotlin.math.round(raw / 0.25f) * 0.25f).coerceIn(0.25f, 4f)
}
