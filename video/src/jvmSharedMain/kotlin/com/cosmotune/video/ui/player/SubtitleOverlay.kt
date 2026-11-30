package com.cosmotune.video.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.cosmotune.ui.theme.LocalCosmoType
import com.cosmotune.video.design.VideoMetrics
import com.cosmotune.ui.subtitles.subtitleDrag
import com.cosmotune.video.player.SubtitleCue
import com.cosmotune.video.player.SubtitlePlacement
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * The subtitles' look (spec 6.5): Hanken Grotesk 500; black 60 % behind the text, radius 6, padding 2 8; at most 2 lines and 80 % of
 * the width. Without the background (the setting "Background behind the text" off) a black shadow keeps the white text readable.
 */
private const val SUB_WEIGHT = 500
private const val SUB_LINE = 1.3f
private const val SUB_BACKGROUND_ALPHA = 0.60f
private const val SUB_RADIUS_DP = 4f
private const val SUB_PAD_H_DP = 8f
private const val SUB_PAD_V_DP = 2f
private const val SUB_MAX_WIDTH = 0.80f
private const val SUB_MAX_LINES = 2
private const val SUB_SHADOW_BLUR = 6f

/** The second language's line: smaller than the first, with a small gap between them. */
private const val SUB_SECOND_SCALE = 0.8f
private const val SUB_SECOND_GAP_DP = 4f

/**
 * The subtitles, drawn by the app from the engine's [cues] (spec 6.5): centred, 12 % of the box above its bottom, rising above the
 * bottom row while the chrome shows ([lift] is the chrome's visibility, 0..1, read in the layout phase; [liftDp] where the bottom row
 * ends); Hanken Grotesk 500 in [color] (white unless the listener picked another) at [fontSp] times the size setting [scale] (0.8, 1,
 * 1.25), on black 60 % when [background]. With [top] they sit 12 % below the top instead, and the chrome does not move them.
 *
 * [moved] is how far the viewer dragged them from that place, as a fraction of the picture's height (up positive); dragging the
 * words themselves changes it and [onMoved] gets the new value when the finger lifts. [second] is the line of a second language,
 * drawn smaller above the first.
 */
@Composable
internal fun BoxScope.SubtitleOverlay(
    cues: List<SubtitleCue>,
    fontSp: Float,
    scale: Float,
    background: Boolean,
    lift: () -> Float,
    liftDp: Dp,
    color: Color = Color.White,
    top: Boolean = false,
    moved: Float = 0f,
    onMoved: ((Float) -> Unit)? = null,
    second: String? = null,
) {
    if (cues.isEmpty() && second.isNullOrBlank()) return
    val type = LocalCosmoType.current
    val text = remember(cues) { cues.joinToString("\n") { it.text.trim() } }
    val size = fontSp * scale
    val shadow = if (background) null else Shadow(Color.Black, Offset.Zero, SUB_SHADOW_BLUR)
    val style = remember(type, size, background, text) { lineStyle(type, size, shadow, text) }
    val secondText = second?.trim().orEmpty()
    val secondStyle = remember(type, size, background, secondText) { lineStyle(type, size * SUB_SECOND_SCALE, shadow, secondText) }
    val shape = remember { RoundedCornerShape(SUB_RADIUS_DP.dp) }
    // While a finger drags, the line follows it from here; the stored value changes when the finger lifts.
    var live by remember(moved) { mutableFloatStateOf(SubtitlePlacement.safe(moved)) }
    val commit by rememberUpdatedState(onMoved)
    BoxWithConstraints(Modifier.matchParentSize().zIndex(SUB_Z)) {
        val base = maxHeight * VideoMetrics.SUB_BOTTOM_FRACTION
        val raised = max(base.value, liftDp.value).dp
        val boxPx = constraints.maxHeight.toFloat()
        val lines: @Composable (Modifier) -> Unit = { m ->
            Column(m, horizontalAlignment = Alignment.CenterHorizontally) {
                if (secondText.isNotEmpty()) {
                    SubtitleLine(secondText, secondStyle, color, background, shape)
                    Spacer(Modifier.height(SUB_SECOND_GAP_DP.dp))
                }
                if (text.isNotEmpty()) SubtitleLine(text, style, color, background, shape)
            }
        }
        lines(
            Modifier
                .align(if (top) Alignment.TopCenter else Alignment.BottomCenter)
                .offset {
                    val moveBy = live * boxPx
                    if (top) IntOffset(0, (base.toPx() - moveBy).coerceAtLeast(0f).roundToInt())
                    else IntOffset(0, -((base + (raised - base) * lift().coerceIn(0f, 1f)).toPx() + moveBy).coerceAtLeast(0f).roundToInt())
                }
                .widthIn(max = maxWidth * SUB_MAX_WIDTH)
                .then(
                    if (onMoved == null) Modifier
                    else Modifier.subtitleDrag(
                        onDelta = { dy -> live = SubtitlePlacement.dragged(live, dy, boxPx) },
                        onEnd = { commit?.invoke(live) },
                    ),
                ),
        )
    }
}

@Composable
private fun SubtitleLine(text: String, style: TextStyle, color: Color, background: Boolean, shape: RoundedCornerShape) {
    Text(
        text = text,
        style = style,
        color = color,
        textAlign = TextAlign.Center,
        maxLines = SUB_MAX_LINES,
        overflow = TextOverflow.Ellipsis,
        modifier = (if (background) Modifier.background(Color.Black.copy(alpha = SUB_BACKGROUND_ALPHA), shape) else Modifier)
            .padding(horizontal = SUB_PAD_H_DP.dp, vertical = SUB_PAD_V_DP.dp),
    )
}

private fun lineStyle(type: com.cosmotune.ui.theme.CosmoType, size: Float, shadow: Shadow?, text: String): TextStyle =
    type.forText(
        TextStyle(
            fontFamily = type.textFamily,
            fontWeight = FontWeight(SUB_WEIGHT),
            fontSize = size.sp,
            lineHeight = (size * SUB_LINE).sp,
            // The black of a media scrim, the documented exception, as a shadow when there is no background.
            shadow = shadow,
        ),
        text,
    )

/** Above the player's tap and swipe layer, so the words can be dragged; the layer behind still gets the touches that are not drags. */
private const val SUB_Z = 2.5f
