package com.cosmotune.ui.orbit

import com.cosmotune.ui.components.lineReach
import com.cosmotune.ui.components.lineInput
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.alpha
import com.cosmotune.ui.components.cosmoFocusRing
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.components.CosmoIcons

/**
 * The play / pause button: peach with a dark glyph in dark, near-black with a peach glyph in light. Lives in a bite. A [touch]
 * larger than [size] (the dock's 48 dp) is the button's touch target round the drawn circle, overhanging what the row lays out
 * ([orbitTouchOverhang]), so the look stays as drawn.
 */
@Composable
fun OrbitPlayButton(playing: Boolean, onClick: () -> Unit, look: OrbitLook, modifier: Modifier = Modifier, size: Dp = 66.dp, touch: Dp = 0.dp, shortcut: String? = null, actionLabel: String? = null) {
    val fill = if (look.dark) PEACH else Color(0xFF1D1416)
    val label = actionLabel ?: if (playing) "Pause" else "Play"
    val tooltip = rememberOrbitTooltipState()
    val glyph: @Composable () -> Unit = {
        Icon(if (playing) CosmoIcons.Pause else CosmoIcons.Play, contentDescription = label,
            tint = if (look.dark) Color(0xFF2A100A) else PEACH, modifier = Modifier.size(size * 0.38f))
        OrbitTooltipPill(tooltip, label, shortcut)
    }
    if (touch > size) {
        val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
        Box(
            modifier.orbitTouchOverhang(size, touch).size(touch)
                .orbitTooltip(tooltip)
                .clickable(interactionSource = interaction, indication = null, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(size).clip(CircleShape).background(fill).indication(interaction, androidx.compose.foundation.LocalIndication.current),
                contentAlignment = Alignment.Center,
            ) { glyph() }
        }
        return
    }
    Box(
        modifier.size(size).clip(CircleShape).background(fill).orbitTooltip(tooltip).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { glyph() }
}

/**
 * Lays out a [target]-square box (a button's touch target) as [visible]-square, centred on it: the row round it keeps the drawn
 * size and spacing, while the box, its click and its semantics keep the full [target], overhanging by the difference.
 */
fun Modifier.orbitTouchOverhang(visible: Dp, target: Dp): Modifier = layout { measurable, _ ->
    val t = target.roundToPx()
    val v = visible.roundToPx()
    val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(t, t))
    layout(v, v) { placeable.place((v - t) / 2, (v - t) / 2) }
}

/**
 * The round tonal button of a card or a bar (previous, next, like, the screen button): [ink] at 12 %, or solid when [on]. Its
 * [label] is what a screen reader says and what its tooltip shows (with [shortcut] on the desktop: "Mini player (Ctrl+Shift+M)").
 * [toggled] makes it a checkbox to a screen reader, with that state.
 */
@Composable
fun OrbitRoundButton(
    icon: ImageVector,
    label: String,
    ink: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    on: Boolean = false,
    onInk: Color = Color(0xFF1B1416),
    enabled: Boolean = true,
    /** A touch target larger than [size] round the drawn circle (see [OrbitPlayButton]); 0 is the circle itself. */
    touch: Dp = 0.dp,
    shortcut: String? = null,
    toggled: Boolean? = null,
    /** No circle round the icon while it is off: for a row's "more", and where the buttons share one pill. */
    bare: Boolean = false,
    /** The icon's own size; 0 is its usual share of [size]. */
    glyph: Dp = 0.dp,
) {
    val rest = if (bare) Color.Transparent else ink.copy(alpha = 0.12f)
    val drawn = if (glyph > 0.dp) glyph else size * 0.45f
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val tooltip = rememberOrbitTooltipState()
    val toggle = if (toggled != null) Modifier.semantics { role = androidx.compose.ui.semantics.Role.Checkbox; toggleableState = ToggleableState(toggled) } else Modifier
    if (touch > size) {
        Box(
            modifier.alpha(if (enabled) 1f else 0.45f).orbitTouchOverhang(size, touch).size(touch)
                .orbitTooltip(tooltip)
                .clickable(
                    interactionSource = interaction,
                    indication = null,
                    enabled = enabled,
                    role = androidx.compose.ui.semantics.Role.Button,
                    onClickLabel = label,
                    onClick = onClick,
                )
                .then(toggle),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(size).cosmoFocusRing(interaction, size / 2).clip(CircleShape)
                    .background(if (on) ink else rest)
                    .indication(interaction, androidx.compose.foundation.LocalIndication.current),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = label, tint = if (on) onInk else ink, modifier = Modifier.size(drawn)) }
            OrbitTooltipPill(tooltip, label, shortcut)
        }
        return
    }
    Box(
        modifier.alpha(if (enabled) 1f else 0.45f).size(size).cosmoFocusRing(interaction, size / 2).clip(CircleShape)
            .background(if (on) ink else rest)
            .orbitTooltip(tooltip)
            .clickable(
                interactionSource = interaction,
                indication = androidx.compose.foundation.LocalIndication.current,
                enabled = enabled,
                role = androidx.compose.ui.semantics.Role.Button,
                onClickLabel = label,
                onClick = onClick,
            )
            .then(toggle),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = if (on) onInk else ink, modifier = Modifier.size(drawn))
        OrbitTooltipPill(tooltip, label, shortcut)
    }
}

/** The handle of every seek line: a half moon, lit on the side still to come, with a soft halo to take it by. */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSeekMoon(at: Offset, radius: Float, ink: Color) {
    drawCircle(ink.copy(alpha = 0.18f), radius + 4.dp.toPx(), at)
    drawCircle(if (ink.luminance() > 0.5f) Color(0xFF2A2023) else Color(0xFFF4EEE8), radius, at)
    drawPath(moonPath(at, radius, 0.5f), ink)
    drawCircle(ink, radius, at, style = androidx.compose.ui.graphics.drawscope.Stroke(1.2.dp.toPx()))
}

/**
 * The seek line with its moon: [progress] (0..1, read in draw) of the line in [ink], the rest faint, the moon at the current point.
 * A press anywhere on it shows that place and a drag follows ([lineInput]); [onSeek] is called with the fraction on letting go
 * (with [live] all the way through the drag, for a level such as the volume); null makes it a read-only line.
 */
@Composable
fun OrbitProgressLine(progress: () -> Float, ink: Color, modifier: Modifier = Modifier, onSeek: ((Float) -> Unit)? = null, moon: Dp = 6.dp, live: Boolean = false,
    /** Hears where a drag is (0 to 1) while it lasts, and null when it ends, for a preview of the place. */
    onScrub: ((Float?) -> Unit)? = null,
    /** Drawn above the line, following the finger, while it is dragged (Watch's seek thumbnail); told where the drag is, 0..1. */
    preview: (@Composable (Float) -> Unit)? = null) {
    var drag by remember { mutableStateOf<Float?>(null) }
    if (onScrub != null) LaunchedEffect(drag) { onScrub(drag) }
    val hover = remember { MutableInteractionSource() }
    val hot by hover.collectIsHoveredAsState()
    val grow by animateFloatAsState(if (hot || drag != null) 1f else 0f, tween(120), label = "line-grow")
    Box(modifier.fillMaxWidth()) {
        Canvas(Modifier.fillMaxWidth().height(moon * 2 + 8.dp)) {
            val p = (drag ?: progress()).coerceIn(0f, 1f)
            val y = size.height / 2
            // Under the mouse or a finger the line thickens and the moon fills its halo: it can be taken here.
            val w = (4.dp + 2.dp * grow).toPx()
            drawLine(ink.copy(alpha = 0.22f), Offset(0f, y), Offset(size.width, y), w, StrokeCap.Round)
            if (p > 0f) drawLine(ink, Offset(0f, y), Offset(size.width * p, y), w, StrokeCap.Round)
            drawSeekMoon(Offset(size.width * p, y), moon.toPx() + 1.5.dp.toPx() * grow, ink)
        }
        // What is pressed: the line and some room round it, over what is drawn.
        if (onSeek != null) Box(
            Modifier.matchParentSize().lineReach(side = LINE_SIDE).hoverable(hover).pointerHoverIcon(PointerIcon.Hand).lineInput(
                onMove = { drag = it; if (live) onSeek(it) },
                onEnd = { at -> drag = null; if (at != null) onSeek(at) },
                side = LINE_SIDE,
            ),
        )
        val at = drag
        if (preview != null && at != null) Box(Modifier.layout { measurable, constraints ->
            val placeable = measurable.measure(androidx.compose.ui.unit.Constraints())
            layout(constraints.maxWidth, 0) {
                val x = (at * constraints.maxWidth - placeable.width / 2f).toInt().coerceIn(0, (constraints.maxWidth - placeable.width).coerceAtLeast(0))
                placeable.place(x, -placeable.height - 8.dp.roundToPx())
            }
        }) { preview(at) }
    }
}

/** How far past its ends a seek line can still be taken, so the very start and end are easy to hit. */
private val LINE_SIDE = 8.dp

/** Play as a small moon on the bottom-end edge of a disc, ringed in the page's ground so the cover stays clear. Use inside the disc's box. */
@Composable
fun BoxScope.DiscPlayMoon(
    look: OrbitLook,
    onClick: () -> Unit,
    size: Dp = 44.dp,
    label: String = "Play",
    /** How far past the corner it sits (a picture's moon hangs 10 dp off it; a disc's sits on its edge). */
    overhang: Dp = 0.dp,
    iconScale: Float = 0.38f,
) {
    Box(
        Modifier.align(Alignment.BottomEnd).offset(x = overhang, y = overhang).size(size).clip(CircleShape).background(look.ground)
            .padding(4.dp).clip(CircleShape).background(PEACH)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(CosmoIcons.Play, contentDescription = label, tint = Color(0xFF2A100A), modifier = Modifier.size(size * iconScale)) }
}

/**
 * Home's colour card: flat [fill], a round bite out of its bottom-end corner ([shape]) and [bite] standing in it (usually an
 * [OrbitPlayButton]). The bite button is outside the clipped card, so it is never cut. Given a size the card fills it; given
 * only a width it is as tall as its [content].
 */
@Composable
fun OrbitBiteCard(
    fill: Color,
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = HeroBite,
    biteInset: Dp = 13.dp,
    onClick: (() -> Unit)? = null,
    /** On the card's own clickable surface, before its click: a focus requester or properties (the TV's Right to the bite). */
    cardModifier: Modifier = Modifier,
    bite: @Composable BoxScope.() -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    // The card takes the size it is given, or its content's height when it is given only a width.
    Box(modifier, propagateMinConstraints = true) {
        Box(
            Modifier.clip(shape).background(fill).then(if (onClick != null) cardModifier.clickable(onClick = onClick) else Modifier),
            content = content,
        )
        Box(Modifier.align(Alignment.BottomEnd).wrapContentSize(Alignment.BottomEnd).padding(biteInset), content = bite)
    }
}
