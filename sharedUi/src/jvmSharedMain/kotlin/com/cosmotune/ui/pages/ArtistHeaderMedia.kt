package com.cosmotune.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.cosmotune.music.data.canvas.CanvasArtwork
import com.cosmotune.music.ui.player.CanvasArtworkPlayer

internal fun artistPhotoHeight(width: Float, height: Float, topInset: Float): Float =
    // The title row below the image needs its own space, including at large font scales.
    ((width * 0.82f).coerceAtMost(420f) + topInset - 56f).coerceIn(160f, (height * 0.56f).coerceAtLeast(160f))

internal fun artistHeaderWidth(width: Float, height: Float, aspect: Float): Float {
    val ratio = aspect.takeIf { it.isFinite() && it > 0f } ?: 1f
    // Limit vertical cropping to less than 10% even on an ultrawide display.
    return minOf(width, height * ratio * 1.1f)
}

/** Still and moving portraits share a centered frame. Blend side margins into the artist's own colour. */
@Composable
fun ArtistHeaderMedia(
    photo: String?,
    hero: String?,
    clip: CanvasArtwork?,
    identity: String,
    fill: Color,
    modifier: Modifier = Modifier,
) {
    val artwork = hero?.takeIf { it.isNotBlank() && it != photo }
    var photoAspect by remember(identity) { mutableFloatStateOf(1f) }
    var heroAspect by remember(identity) { mutableFloatStateOf(0f) }
    var clipAspect by remember(identity, clip) { mutableFloatStateOf(0f) }
    var rendered by remember(identity, clip) { mutableStateOf(false) }
    val aspect = when {
        rendered && clipAspect > 0f -> clipAspect
        artwork != null && heroAspect > 0f -> heroAspect
        else -> photoAspect
    }
    BoxWithConstraints(modifier.background(fill), contentAlignment = Alignment.Center) {
        val width = artistHeaderWidth(maxWidth.value, maxHeight.value, aspect).dp
        val edges = if (width >= maxWidth) Modifier else Modifier.drawWithCache {
            val blend = Brush.horizontalGradient(
                0f to fill, 0.16f to fill.copy(alpha = 0f), 0.84f to fill.copy(alpha = 0f), 1f to fill,
            )
            onDrawWithContent {
                drawContent()
                drawRect(blend)
            }
        }
        Box(Modifier.width(width).fillMaxHeight().then(edges)) {
            RetainedArtistImage(photo, identity, Modifier.fillMaxSize(), onAspect = { photoAspect = it })
            if (artwork != null) {
                RetainedArtistImage(artwork, "$identity:hero", Modifier.fillMaxSize(), onAspect = { heroAspect = it })
            }
            if (clip != null) {
                CanvasArtworkPlayer(
                    clip, isPlaying = true, modifier = Modifier.fillMaxSize(),
                    onAspectRatioChanged = { clipAspect = it },
                    onRenderedChanged = { rendered = it },
                    presentationAlpha = { if (rendered) 1f else 0f },
                )
            }
        }
    }
}
