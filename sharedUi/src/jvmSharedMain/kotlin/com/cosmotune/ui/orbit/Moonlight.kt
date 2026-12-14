package com.cosmotune.ui.orbit

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextOverflow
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
    Row(modifier.clip(CircleShape).background(look.chip).padding(3.dp).orbitGlide(if (grid) 0 else 1, 2, orbitActionFill(look)).selectableGroup(), verticalAlignment = Alignment.CenterVertically) {
        ViewHalf(CosmoIcons.Grid, "Show as a grid", grid, look) { onChange(true) }
        ViewHalf(CosmoIcons.List, "Show as a list", !grid, look) { onChange(false) }
    }
}

@Composable
private fun ViewHalf(icon: ImageVector, label: String, on: Boolean, look: OrbitLook, onClick: () -> Unit) {
    OrbitTooltip(label) {
        Box(
            Modifier.size(width = 44.dp, height = 34.dp).clip(CircleShape)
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

// ---- quick places ----

/** Play on a picture or a coloured card: white on a dark see-through round, so it reads on any colour. */
@Composable
fun OrbitPicturePlay(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 44.dp) {
    Box(modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))) {
        OrbitRoundButton(CosmoIcons.Play, label, Color.White, onClick, size = size, bare = true)
    }
}

/** The colours a library's places wear: deep enough for light words on the dark theme, paled by the kit on the light one. */
object PlaceTint {
    val Rose = Color(0xFF7A2E4B)
    val Green = Color(0xFF1F6142)
    val Brown = Color(0xFF6B4423)
    val Teal = Color(0xFF1E5D58)
    val Blue = Color(0xFF2B4F86)
    val Indigo = Color(0xFF3B3470)
    val Olive = Color(0xFF6A4B14)
}

/**
 * A quick place: a small door to one part of a library, 56 dp high on its own [tint] (deep on dark, pale on light): [lead] (a 44 dp
 * cover or [OrbitPlaceIcon]), then the [title] over its [line]. [selected] null is a plain door; otherwise it is a tab, ringed in the
 * accent while it is the one on show.
 */
@Composable
fun OrbitPlace(
    title: String,
    line: String,
    tint: Color,
    fonts: OrbitFonts,
    look: OrbitLook,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean? = null,
    lead: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(17.dp)
    Row(
        modifier.height(56.dp + largerTextRoom()).clip(shape).background(nowRowFill(tint, look).copy(alpha = if (look.dark) 0.78f else 1f))
            .then(if (selected == true) Modifier.border(1.5.dp, look.accent, shape) else Modifier)
            .then(if (selected != null) Modifier.selectable(selected, role = Role.Tab, onClick = onClick) else Modifier.clickable(role = Role.Button, onClick = onClick))
            .padding(start = 6.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        lead()
        Column(Modifier.weight(1f)) {
            Text(title, style = fonts.title, color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, style = fonts.label, color = look.ink.copy(alpha = 0.76f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The lead of a place with no cover to show: its icon on a 44 dp tile. */
@Composable
fun OrbitPlaceIcon(icon: ImageVector, look: OrbitLook) {
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(look.ink.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = look.ink, modifier = Modifier.size(20.dp))
    }
}

/** [places] in lines of [columns]; a last line that is not full shares its width, so no hole is left at its end. */
@Composable
fun OrbitPlaces(places: List<@Composable (Modifier) -> Unit>, columns: Int, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        places.chunked(columns).forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { line.forEach { place -> place(Modifier.weight(1f)) } }
        }
    }
}
