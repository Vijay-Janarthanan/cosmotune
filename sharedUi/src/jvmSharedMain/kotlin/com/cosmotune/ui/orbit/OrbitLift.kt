package com.cosmotune.ui.orbit

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * On a TV the card in focus grows, with a white edge and the light of its own colour round it. A host that shows focus this way
 * provides one; [lifted] says a card is showing it now, so a ring the host draws itself stays off that card. Null everywhere else.
 */
@Stable
class OrbitCardLift {
    private var count by mutableIntStateOf(0)
    val lifted: Boolean get() = count > 0
    internal fun up() { count++ }
    internal fun down() { count-- }
}

val LocalOrbitCardLift = staticCompositionLocalOf<OrbitCardLift?> { null }

/** Lifts this picture while [interaction] is focused, where the host asks for it ([LocalOrbitCardLift]); [key] and [url] give its light. */
@Composable
fun Modifier.orbitCardLift(interaction: InteractionSource, radius: Dp, url: String?, key: String): Modifier {
    val host = LocalOrbitCardLift.current ?: return this
    val focused by interaction.collectIsFocusedAsState()
    if (focused) DisposableEffect(host) {
        host.up()
        onDispose { host.down() }
    }
    val light = if (focused) coverFill(url, key).first else Color.Transparent
    val up = animateFloatAsState(if (focused) 1f else 0f, spring(dampingRatio = 0.72f, stiffness = 420f), label = "cardLift")
    return zIndex(if (focused) 1f else 0f)
        .graphicsLayer {
            val grown = 1f + 0.08f * up.value
            scaleX = grown
            scaleY = grown
        }
        .drawWithContent {
            val a = up.value.coerceIn(0f, 1f)
            drawCardLight(light, a)
            drawContent()
            if (a > 0f) {
                val w = 3.dp.toPx()
                drawRoundRect(
                    Color.White.copy(alpha = a), Offset(-w / 2, -w / 2), Size(size.width + w, size.height + w),
                    CornerRadius(radius.toPx() + w / 2), style = Stroke(w),
                )
            }
        }
}

/** A card's own light: its [color], soft and round, spilling past its edges. */
fun DrawScope.drawCardLight(color: Color, alpha: Float) {
    if (alpha <= 0f || color.alpha <= 0f || size.isEmpty()) return
    val r = size.minDimension / 2f
    scale(size.width * 0.8f / r, size.height * 0.95f / r) {
        drawCircle(Brush.radialGradient(0f to color.copy(alpha = 0.9f * alpha), 0.5f to color.copy(alpha = 0.55f * alpha), 1f to Color.Transparent, center = center, radius = r), r)
    }
}
