package com.cosmotune.ui.orbit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.CoverImage
import kotlin.math.abs

/*
 * Moonlight's own small pieces (Canvas repo, design/cosmotune/moonlight): the moon that fills as a thing is played, the grid or
 * list button, and the square cover with its play button cut into the corner.
 */

/**
 * How far something is, as a moon: new (an empty ring) at 0, half at 0.5, full at 1. It stands at the end of a row or beside a line
 * such as "22 min left", in place of a bar. [fraction] is said to a screen reader as a percentage, unless [spoken] is false because
 * the words beside it already say it.
 */
@Composable
fun OrbitMoon(fraction: Float, look: OrbitLook, modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = look.accent, spoken: Boolean = true) {
    val p = fraction.coerceIn(0f, 1f)
    val said = if (spoken) Modifier.semantics { contentDescription = "${(p * 100).toInt()} percent" } else Modifier
    Canvas(modifier.size(size).then(said)) {
        val line = 1.2.dp.toPx()
        val r = this.size.minDimension / 2 - line / 2
        drawCircle(color.copy(alpha = 0.14f), r)
        if (p > 0.01f) drawPath(moonPath(center, r, p), color)
        drawCircle(if (color == look.accent) look.ink.copy(alpha = if (look.dark) 0.5f else 0.38f) else color.copy(alpha = 0.6f), r, style = Stroke(line))
    }
}

/**
 * The lit part of a moon of radius [r] round [centre]: the right half first, its inner edge (half an ellipse) sliding from the right
 * rim (nothing lit) through the middle (half) to the left rim (full).
 */
internal fun moonPath(centre: Offset, r: Float, fraction: Float): Path = Path().apply {
    val disc = Rect(centre, r)
    if (fraction >= 0.99f) { addOval(disc); return@apply }
    // From the top, down the right rim to the bottom, then back up along the inner edge.
    arcTo(disc, -90f, 180f, true)
    val inner = r * (1f - 2f * fraction)
    val edge = Rect(Offset(centre.x - abs(inner), centre.y - r), Size(abs(inner) * 2, r * 2))
    if (abs(inner) < 0.5f) lineTo(centre.x, centre.y - r) else arcTo(edge, 90f, if (inner > 0f) -180f else 180f, false)
    close()
}

/**
 * The grid or list button beside a section's title: two small halves, the one that shows in the accent. Each half is a tab of its
 * own to a screen reader and says what it does in a tooltip.
 */
@Composable
fun OrbitViewToggle(grid: Boolean, onChange: (grid: Boolean) -> Unit, look: OrbitLook, modifier: Modifier = Modifier) {
    Row(modifier.clip(CircleShape).background(look.chip).padding(3.dp).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        ViewHalf(CosmoIcons.Grid, "Show as a grid", grid, look) { onChange(true) }
        ViewHalf(CosmoIcons.List, "Show as a list", !grid, look) { onChange(false) }
    }
}

@Composable
private fun ViewHalf(icon: ImageVector, label: String, on: Boolean, look: OrbitLook, onClick: () -> Unit) {
    OrbitTooltip(label) {
        Box(
            Modifier.size(width = 44.dp, height = 34.dp).clip(CircleShape).background(if (on) orbitActionFill(look) else Color.Transparent)
                .selectable(on, role = Role.Tab, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, contentDescription = label, tint = if (on) orbitActionInk(look) else look.dim, modifier = Modifier.size(17.dp)) }
    }
}

/** The cut of a cover's corner for its play button: [button] wide, with 5 dp of the page showing round it. */
internal fun coverCut(corner: Dp, button: Dp): BiteShape = BiteShape(corner = corner, bite = button / 2 + 5.dp, inset = button / 2)

/** A cover's corner: round enough to be ours, less on a small one. */
internal fun coverCorner(size: Dp): Dp = when {
    size >= 140.dp -> 20.dp
    size >= 90.dp -> 14.dp
    else -> 11.dp
}

/**
 * A square cover [size] wide with play cut into its bottom-end corner ([onPlay]; null leaves the corner whole). The page shows in
 * the cut, whatever the page's colour is there. [over] is drawn on the cover (a moon, a badge).
 */
@Composable
fun OrbitCover(
    cover: String?,
    size: Dp,
    look: OrbitLook,
    modifier: Modifier = Modifier,
    onPlay: (() -> Unit)? = null,
    playing: Boolean = false,
    over: (@Composable BoxScope.() -> Unit)? = null,
) {
    val button = if (size < 130.dp) 34.dp else 40.dp
    Box(modifier.size(size)) {
        Box(Modifier.fillMaxSize().clip(if (onPlay != null) coverCut(coverCorner(size), button) else RoundedCornerShape(coverCorner(size)))) {
            CoverImage(cover, size, 0.dp, shadow = false)
            over?.invoke(this)
        }
        if (onPlay != null) OrbitPlayButton(playing, onPlay, look, Modifier.align(Alignment.BottomEnd), size = button, touch = 48.dp)
    }
}
