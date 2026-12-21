package com.cosmotune.ui.videoplayer

import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.orbit.PEACH

/**
 * Where the seek bar is being picked: a drag or a sideways swipe on the picture ([drag], 0..1) or a mouse over it ([hover]); null
 * when neither. The layer reads [drag] to hide the middle buttons and keep the controls up.
 */
@Stable
class PlayerScrub {
    val drag: MutableState<Float?> = mutableStateOf(null)
    val hover: MutableState<Float?> = mutableStateOf(null)

    /** Where the bar is picked now: the drag before the hover. */
    val picked: Float? get() = drag.value ?: hover.value
}

/** The seek bar's look per layout: line thickness (rest, the chapter under the finger or pointer), the dot, the band's height. */
internal class SeekLook(val line: Dp, val hot: Dp, val dot: Dp, val dragDot: Dp, val band: Dp, val lineAtBottom: Boolean, val gap: Dp)

internal fun seekLook(layout: PlayerLayerLayout): SeekLook = when (layout) {
    PlayerLayerLayout.PAGE -> SeekLook(3.dp, 6.dp, 13.dp, 17.dp, 20.dp, lineAtBottom = true, gap = 2.dp)
    PlayerLayerLayout.FULL -> SeekLook(4.dp, 7.dp, 13.dp, 17.dp, 36.dp, lineAtBottom = false, gap = 3.dp)
    PlayerLayerLayout.DESK -> SeekLook(4.dp, 7.dp, 13.dp, 15.dp, 28.dp, lineAtBottom = false, gap = 3.dp)
}

private const val REST_ALPHA = 0.32f
private const val HOT_ALPHA = 0.55f
private const val BUFFERED_ALPHA = 0.5f

/**
 * The seek bar on the picture (the board): cut into the [PlayerSpec.chapters] with small gaps, the played part in peach, the
 * buffered part lighter, the coloured segments over it, and the dot. A tap seeks; a drag picks a time and seeks when it lets go;
 * a mouse over it ([hoverable], the desktop) raises the chapter under the pointer and shows the bubble (the frame, the time, the
 * chapter's name); while dragging the dragged chapter grows too. [frame] is read while drawing (a new frame of playback).
 */
@Composable
internal fun PlayerSeekBar(
    spec: PlayerSpec,
    layout: PlayerLayerLayout,
    scrub: PlayerScrub,
    frame: State<Long>,
    onScrub: (Boolean) -> Unit,
    onInput: () -> Unit,
    modifier: Modifier = Modifier,
    hoverable: Boolean = layout == PlayerLayerLayout.DESK,
    showDot: Boolean = true,
) {
    val duration = spec.durationMs
    if (duration <= 0) return
    val look = seekLook(layout)
    val chapters = if (spec.live != null) emptyList() else spec.chapters
    val spans = remember(chapters, duration) { chapterSpans(chapters, duration) }
    val segments = spec.segments
    val currentSpec by rememberUpdatedState(spec)
    val currentDuration by rememberUpdatedState(duration)
    val scrubbed by rememberUpdatedState(onScrub)
    Box(
        modifier
            .testTag("player:seek")
            .semantics {
                contentDescription = "Seek bar"
                progressBarRangeInfo = ProgressBarRangeInfo((spec.position().toFloat() / duration).coerceIn(0f, 1f), 0f..1f)
                setProgress { target -> spec.onSeek((target.coerceIn(0f, 1f) * duration).toLong()); true }
            }
            .pointerInput(hoverable) {
                if (!hoverable) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull() ?: continue
                        if (change.type != PointerType.Mouse) continue
                        when (event.type) {
                            PointerEventType.Move, PointerEventType.Enter -> scrub.hover.value = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            PointerEventType.Exit -> scrub.hover.value = null
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                // A press takes the bar: a tap seeks where it lands, a drag picks a time and seeks on letting go.
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    onInput()
                    val width = size.width.coerceAtLeast(1).toFloat()
                    var dragging = false
                    var at = (down.position.x / width).coerceIn(0f, 1f)
                    var lifted = false
                    try { while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        at = (change.position.x / width).coerceIn(0f, 1f)
                        // A fast drag can arrive as just a press and release.
                        if (!change.pressed) { lifted = true; change.consume(); break }
                        if (!dragging && kotlin.math.abs(change.position.x - down.position.x) > if (down.type == PointerType.Mouse) 0f else viewConfiguration.touchSlop / 2) {
                            dragging = true
                            scrubbed(true)
                        }
                        if (dragging) {
                            change.consume()
                            scrub.drag.value = at
                        }
                    } } finally {
                        // Also when the bar goes away under the pointer (the next video): nothing stays held.
                        if (lifted) currentSpec.onSeek((at * currentDuration).toLong())
                        if (dragging) { scrub.drag.value = null; scrubbed(false) }
                    }
                }
            },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer().drawBehind {
                frame.value
                val picked = scrub.picked
                // A drag moves the played part with it; a mouse over the bar only raises its chapter and shows the bubble.
                val played = scrub.drag.value ?: (spec.position().toFloat() / duration).coerceIn(0f, 1f)
                val buffered = (spec.buffered().toFloat() / duration).coerceIn(0f, 1f)
                val hotSpan = picked?.let { spanAt(spans, it) } ?: -1
                drawSeekLine(spans, segments, duration, played, buffered, hotSpan, look, showDot, dragging = scrub.drag.value != null)
            },
        )
        val picked = scrub.picked
        if (picked != null) SeekBubble(spec, chapters, picked, duration, look, layout)
    }
}

/** The bar in pieces split by the chapter gaps: the rest, the buffered, the played part, the segments, then the dot. */
private fun DrawScope.drawSeekLine(
    spans: List<ClosedFloatingPointRange<Float>>,
    segments: List<PlayerSegment>,
    durationMs: Long,
    played: Float,
    buffered: Float,
    hotSpan: Int,
    look: SeekLook,
    showDot: Boolean,
    dragging: Boolean,
) {
    val width = size.width
    val rest = look.line.toPx()
    val hot = look.hot.toPx()
    val centreY = if (look.lineAtBottom) size.height - rest / 2f else size.height / 2f
    val pieces = chapterPieces(spans, width, look.gap.toPx())
    val playedX = played * width
    val bufferedX = buffered * width
    pieces.forEachIndexed { i, (left, right) ->
        val thick = if (i == hotSpan) hot else rest
        val top = if (look.lineAtBottom) size.height - thick else centreY - thick / 2f
        val corner = CornerRadius(thick / 2f)
        piece(left, right, top, thick, corner, Color.White.copy(alpha = if (i == hotSpan) HOT_ALPHA else REST_ALPHA))
        if (bufferedX > left) piece(left, minOf(right, bufferedX), top, thick, corner, Color.White.copy(alpha = BUFFERED_ALPHA))
        if (playedX > left) piece(left, minOf(right, playedX), top, thick, corner, PEACH)
        for (s in segments) {
            val from = (s.startMs.toFloat() / durationMs).coerceIn(0f, 1f) * width
            val to = maxOf((s.endMs.toFloat() / durationMs).coerceIn(0f, 1f) * width, from + thick)
            val a = maxOf(left, from)
            val b = minOf(right, to)
            if (b > a) piece(a, b, top, thick, corner, s.color)
        }
    }
    if (showDot) {
        val r = (if (dragging) look.dragDot else look.dot).toPx() / 2f
        drawCircle(PEACH, radius = r, center = Offset(playedX.coerceIn(0f, width), centreY))
    }
}

private fun DrawScope.piece(start: Float, end: Float, top: Float, thick: Float, corner: CornerRadius, color: Color) {
    drawRoundRect(color, Offset(start, top), Size(end - start, thick), corner)
}

private val TEXT_SHADOW = Shadow(Color.Black.copy(alpha = 0.6f), Offset(0f, 1f), blurRadius = 6f)

/**
 * Over the picked time: the frame there (the mode's [PlayerSpec.seekPreview], 160 x 90 with a white edge), the time and the
 * chapter's name, kept inside the bar's width. Laid out above the bar, never pushing it.
 */
@Composable
private fun SeekBubble(spec: PlayerSpec, chapters: List<PlayerChapter>, fraction: Float, durationMs: Long, look: SeekLook, layout: PlayerLayerLayout) {
    val at = (fraction * durationMs).toLong()
    val chapter = chapters.getOrNull(chapterIndexAt(chapters, at))?.title
    val lift = if (look.lineAtBottom) 10.dp else 6.dp
    val preview = spec.seekPreview
    val frameSize = if (layout == PlayerLayerLayout.PAGE) Size(128f, 72f) else Size(160f, 90f)
    Column(
        Modifier
            .testTag("player:seek-bubble")
            .layout { measurable, constraints ->
                val placeable = measurable.measure(Constraints(maxWidth = constraints.maxWidth))
                val width = constraints.maxWidth
                val lineTop = if (look.lineAtBottom) constraints.maxHeight else constraints.maxHeight / 2 - look.hot.roundToPx()
                layout(width, constraints.maxHeight) {
                    val x = (fraction * width - placeable.width / 2f).toInt().coerceIn(0, (width - placeable.width).coerceAtLeast(0))
                    placeable.place(x, lineTop - placeable.height - lift.roundToPx())
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (preview != null && spec.live == null) {
            Box(
                Modifier.size(frameSize.width.dp, frameSize.height.dp).clip(RoundedCornerShape(12.dp))
                    .border(2.dp, Color.White, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) { preview(at) }
        }
        val time = if (spec.live != null) "-" + timeText(durationMs - at) else timeText(at)
        Text(
            time, color = Color.White, textAlign = TextAlign.Center, maxLines = 1,
            style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 13.sp, shadow = TEXT_SHADOW, fontFeatureSettings = "tnum"),
            modifier = if (preview != null) Modifier.padding(top = 6.dp) else Modifier,
        )
        if (chapter != null) Text(
            chapter, color = Color.White.copy(alpha = 0.92f), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            style = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, shadow = TEXT_SHADOW),
            modifier = Modifier.widthIn(max = 200.dp).testTag("player:seek-chapter"),
        )
    }
}

