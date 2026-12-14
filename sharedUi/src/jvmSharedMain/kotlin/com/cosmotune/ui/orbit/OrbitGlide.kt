package com.cosmotune.ui.orbit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import com.cosmotune.ui.theme.LocalReducedMotion
import kotlinx.coroutines.launch

/** The edge that faces the new choice gets there first; the one behind follows, so the pill stretches on its way. Neither swings past the row's end. */
private val LEAD = spring<Float>(dampingRatio = 0.9f, stiffness = 620f)
private val TRAIL = spring<Float>(dampingRatio = 0.9f, stiffness = 210f)

/**
 * The pill under the chosen one of [count] equally wide choices, drawn behind them: it glides from the old choice to the new one,
 * its front edge ahead of its back one. A [selected] outside the row (search is open, so no tab is lit) fades it out where it
 * stands. Under reduced motion it is simply under the new choice.
 */
internal fun Modifier.orbitGlide(selected: Int, count: Int, fill: Color, corner: Dp? = null): Modifier = composed {
    val reduced = LocalReducedMotion.current
    val shown = selected in 0 until count
    val start = remember { Animatable(selected.coerceAtLeast(0).toFloat()) }
    val end = remember { Animatable(selected.coerceAtLeast(0) + 1f) }
    val alpha = remember { Animatable(if (shown) 1f else 0f) }
    val last = remember { mutableIntStateOf(selected) }
    LaunchedEffect(selected, count, reduced) {
        val from = last.intValue
        last.intValue = selected
        if (!shown) { alpha.animateTo(0f, tween(120)); return@LaunchedEffect }
        if (reduced || from !in 0 until count) {
            start.snapTo(selected.toFloat()); end.snapTo(selected + 1f)
            if (reduced) alpha.snapTo(1f) else alpha.animateTo(1f, tween(120))
            return@LaunchedEffect
        }
        val forward = selected + 0.5f > (start.value + end.value) / 2f
        launch { alpha.animateTo(1f, tween(120)) }
        launch { start.animateTo(selected.toFloat(), if (forward) TRAIL else LEAD) }
        launch { end.animateTo(selected + 1f, if (forward) LEAD else TRAIL) }
    }
    drawBehind {
        if (count <= 0 || alpha.value <= 0f) return@drawBehind
        val step = size.width / count
        val left = start.value.coerceIn(0f, count.toFloat()) * step
        val right = end.value.coerceIn(0f, count.toFloat()) * step
        val width = (right - left).coerceAtLeast(0f)
        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - right else left
        drawRoundRect(fill, Offset(x, 0f), Size(width, size.height), CornerRadius(corner?.toPx() ?: (size.height / 2f)), alpha = alpha.value)
    }
}
