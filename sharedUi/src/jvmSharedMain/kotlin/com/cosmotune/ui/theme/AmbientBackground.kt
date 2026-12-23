package com.cosmotune.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.toArgb
import com.cosmotune.theme.CoverField
import com.cosmotune.theme.CoverWash
import com.cosmotune.ui.orbit.NEUTRAL_CARD_SEED
import com.cosmotune.ui.orbit.vivid

/** A radial glow squashed to an ellipse ([rx] x [ry]) at ([cx], [cy]); [stops] are (fraction of rx, colour). */
fun DrawScope.drawEllipseGlow(stops: Array<Pair<Float, Color>>, cx: Float, cy: Float, rx: Float, ry: Float) {
    val k = ry / rx
    withTransform({ scale(1f, k, pivot = Offset(cx, cy)) }) {
        val top = cy - cy / k
        val bottom = cy + (size.height - cy) / k
        drawRect(Brush.radialGradient(*stops, center = Offset(cx, cy), radius = rx), topLeft = Offset(0f, top), size = Size(size.width, bottom - top))
    }
}

/**
 * The ground of every screen (docs/design/REVAMP_DIRECTION.md: neutral chrome, colour from content): the near-neutral vertical
 * gradient `backgroundTop` (0), `backgroundMid` (0.46), `backgroundBottom` (0.82) under Moonlight's [Sky]: the cover's light from the
 * top corners, the orbit lines and a few stars.
 *
 * Now Playing has its own ([PlayerSky]). The colours are
 * the ones on screen this frame: they are read inside the cache block, so a fade rebuilds the cache (a brush or two a frame) and
 * recomposes nothing.
 */
@Composable
fun Modifier.cosmoAmbientGround(): Modifier {
    val colors = LocalCosmoColors.current
    // While the app follows a cover (the palette is a cover's, not the neutral One palette), every page wears that cover's colour
    // as a wash from the top, fading into the ground; it comes and goes with the palette instead of snapping.
    val wash by animateFloatAsState(if (colors.palette.isFallback) 0f else 1f, tween(600), label = "wash")
    return drawWithCache {
        // Live colours are read here, so the cache is rebuilt only while a fade runs.
        val brushes = groundBrushes(colors, size.height)
        val sky = Sky(colors, wash, size, density)
        onDrawBehind {
            brushes.forEach { drawRect(it) }
            clipRect { with(sky) { paint() } }
        }
    }
}

/** The ground's linear gradient for a page [height] tall; the cover's wash is the [Sky]'s. */
private fun groundBrushes(colors: CosmoColors, height: Float): List<Brush> = listOf(Brush.verticalGradient(
    0f to colors.live(CoverField.BACKGROUND_TOP), 0.46f to colors.live(CoverField.BACKGROUND_MID),
    0.82f to colors.live(CoverField.BACKGROUND_BOTTOM), endY = height,
))

/**
 * Moonlight's sky over a page's linear ground: the cover's light falling in from the top-end corner and a second, quieter light from
 * the top-start one, a thin veil of the cover's colour over the whole page, then the orbit lines, their moon and a few stars (stars
 * in the dark theme only). It is drawn in the page's own coordinates ([page]), so a bar that paints the same sky over its band lines
 * up with it to the pixel. Every light is [coverWash], the one colour all the page's text reads on, or the ground itself.
 */
private class Sky(colors: CosmoColors, wash: Float, private val page: Size, density: Float) {
    private val dark = colors.dark
    private val tint = coverWash(colors, wash)
    private val ink = colors.live(CoverField.TEXT_PRIMARY)
    // As quiet as the lines: in the accent it read as a badge on whatever scrolled past it.
    private val moon = ink.copy(alpha = if (dark) 0.30f else 0.22f)
    private val dp = density
    private val reach = minOf(page.height * SKY_REACH, 620f * dp)
    private val veil = tint.copy(alpha = if (dark) 0.22f else 0.30f)
    private val end = Brush.radialGradient(0f to tint, 0.42f to tint.copy(alpha = 0.72f), 1f to tint.copy(alpha = 0f),
        center = Offset(page.width, 0f), radius = maxOf(page.width * 0.95f, reach * 0.9f))
    private val start = Brush.radialGradient(0f to tint.copy(alpha = 0.62f), 1f to tint.copy(alpha = 0f),
        center = Offset.Zero, radius = maxOf(page.width * 0.6f, reach * 0.55f))
    private val foot = Brush.radialGradient(0f to tint.copy(alpha = if (dark) 0.55f else 0.4f), 1f to tint.copy(alpha = 0f),
        center = Offset(page.width * 0.5f, page.height * 1.04f), radius = maxOf(page.width * 0.7f, reach * 0.4f))
    private val centre = Offset(page.width * 0.94f, 46f * dp)

    fun DrawScope.paint() {
        drawRect(veil, size = page)
        drawRect(end, size = page)
        drawRect(start, size = page)
        drawRect(foot, size = page)
        val line = ink.copy(alpha = if (dark) 0.085f else 0.075f)
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(1f * dp.coerceAtLeast(1f))
        for (radius in SKY_ORBITS) drawCircle(line, radius * dp, centre, style = stroke)
        val turn = Math.toRadians(SKY_MOON_DEGREES)
        val far = SKY_ORBITS[0] * dp
        val at = Offset(centre.x + (far * Math.cos(turn)).toFloat(), centre.y + (far * Math.sin(turn)).toFloat())
        if (at.x > 0f) drawCircle(moon, 3.5f * dp, at)
        if (dark) for (star in SKY_STARS) drawCircle(ink.copy(alpha = star[2]), star[3] * dp, Offset(page.width * star[0], reach * star[1]))
    }
}

/** The window the sky is drawn on; a part of it that does not know its window's size (a preview) takes its own width. */
private fun skyPage(window: androidx.compose.ui.unit.IntSize, part: Size): Size =
    Size(if (window.width > 0) window.width.toFloat() else part.width, if (window.height > 0) window.height.toFloat() else part.height * 8f)

/** How far down a page the stars reach (a share of its height, at most 620 dp). */
private const val SKY_REACH = 0.62f
/** The orbits' radii round the top-end corner, in dp. */
private val SKY_ORBITS = floatArrayOf(118f, 196f, 292f, 410f)
/** Where the moon stands on the first orbit: low on it, under the row of buttons at the top end and well right of a page's title. */
private const val SKY_MOON_DEGREES = 108.0
/** The stars: across, down (shares), how bright, radius in dp. Few and fixed, so nothing twinkles behind the words. */
private val SKY_STARS = arrayOf(
    floatArrayOf(0.07f, 0.10f, 0.40f, 0.8f), floatArrayOf(0.17f, 0.31f, 0.28f, 0.7f), floatArrayOf(0.33f, 0.05f, 0.36f, 0.9f),
    floatArrayOf(0.46f, 0.22f, 0.30f, 0.8f), floatArrayOf(0.58f, 0.47f, 0.22f, 0.7f), floatArrayOf(0.71f, 0.12f, 0.38f, 1.0f),
    floatArrayOf(0.83f, 0.36f, 0.30f, 0.8f), floatArrayOf(0.93f, 0.62f, 0.22f, 0.8f), floatArrayOf(0.25f, 0.68f, 0.20f, 0.7f),
    floatArrayOf(0.64f, 0.80f, 0.18f, 0.7f),
)

/**
 * The cover's wash this frame: the song card's fill ([coverCardTint] of the live seed: what `coverFill` paints the card with) made
 * into a ground by [CoverWash.ground], the card's OKLCH hue and chroma at a lightness all the page's text reads on (4.5:1), just under
 * the card's in the dark theme and a pale tint of it in the light one. With no cover followed ([wash] 0: the brand or One palette,
 * a grey cover) it is the neutral charcoal card's ground; between the two it blends in OKLab as the palette fades.
 */
internal fun coverWash(colors: CosmoColors, wash: Float): Color {
    val primary = colors.live(CoverField.TEXT_PRIMARY).toArgb()
    val secondary = colors.live(CoverField.TEXT_SECONDARY).toArgb()
    val tertiary = colors.live(CoverField.TEXT_TERTIARY).toArgb()
    fun groundOf(seed: Int) = washOf(seed, colors.dark, primary, secondary, tertiary)
    val neutral = groundOf(NEUTRAL_CARD_SEED)
    if (wash <= 0f) return neutral
    val cover = groundOf(colors.live(CoverField.SEED).toArgb())
    return if (wash >= 1f) cover else androidx.compose.ui.graphics.lerp(neutral, cover, wash)
}

private fun washOf(seed: Int, dark: Boolean, vararg inks: Int) = Color(CoverWash.ground(vivid(seed).fill.toArgb(), dark, *inks))

/**
 * What a menu, a dialog or a sheet stands on ([step]: how far from the page, 0 to 1): the page's hue under [palette], deeper in the
 * dark theme and paler in the light one. The palette's settled colours, not the fading ones: these are open for a moment only.
 */
internal fun floatingGround(palette: com.cosmotune.theme.CoverColors, dark: Boolean, step: Float): Color = androidx.compose.ui.graphics.lerp(
    washOf(if (palette.isFallback) NEUTRAL_CARD_SEED else palette.seed, dark, palette.textPrimary, palette.textSecondary, palette.textTertiary),
    if (dark) Color.Black else Color.White, step,
)

/**
 * The ground of a panel that floats over the page (the desktop's side nav): the page's own [coverWash], a step deeper in the dark
 * theme and a step paler in the light one, so the panel stands off the page in the cover's own hue. Each step is away from the ink,
 * so whatever reads on the page reads on the panel.
 */
internal fun panelGround(colors: CosmoColors, wash: Float): Color =
    androidx.compose.ui.graphics.lerp(coverWash(colors, wash), if (colors.dark) Color.Black else Color.White, if (colors.dark) 0.34f else 0.5f)

/** Paints [panelGround] at [alpha] behind a panel. The colours are read while drawing, so it glides with the page as the song changes. */
@Composable
fun Modifier.cosmoPanelGround(alpha: Float = 0.82f): Modifier {
    val colors = LocalCosmoColors.current
    val wash by animateFloatAsState(if (colors.palette.isFallback) 0f else 1f, tween(600), label = "panelWash")
    return drawWithCache {
        val ground = panelGround(colors, wash).copy(alpha = alpha)
        onDrawBehind { drawRect(ground) }
    }
}

/**
 * The page's own ground behind a bar at the top of the window (the phone's top bar, a status-bar band): the gradient and the cover's
 * wash exactly as [cosmoAmbientGround] paints them on the whole window, so at rest the bar cannot be told from the page, and content
 * scrolling under it goes under the ground instead of under the bar's words. [shown] (0 to 1, read only while drawing) fades it in
 * once something is under the bar; below its bounds the ground runs on for [fade], fading out, so the edge is soft. [over] is what the
 * page paints on the ground from the top of the window (its wash), so a tinted page keeps its tint there.
 */
@Composable
fun Modifier.cosmoTopGround(shown: () -> Float, fade: Dp = 14.dp, over: Brush? = null): Modifier {
    val colors = LocalCosmoColors.current
    val wash by animateFloatAsState(if (colors.palette.isFallback) 0f else 1f, tween(600), label = "topWash")
    val page = LocalWindowInfo.current.containerSize
    val placedAt = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { placedAt.value = it.positionInWindow() }.drawWithCache {
        val whole = skyPage(page, size)
        val brushes = groundBrushes(colors, whole.height)
        val sky = Sky(colors, wash, whole, density)
        val fadePx = fade.toPx()
        val mask = Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = size.height, endY = size.height + fadePx)
        val band = Size(size.width, size.height + fadePx)
        onDrawBehind {
            val alpha = shown().coerceIn(0f, 1f)
            if (alpha <= 0f) return@onDrawBehind
            drawIntoCanvas { canvas ->
                canvas.saveLayer(Rect(Offset.Zero, band), Paint().apply { this.alpha = alpha })
                val at = placedAt.value
                clipRect(right = band.width, bottom = band.height) {
                    brushes.forEach { drawRect(it, size = band) }
                    withTransform({ translate(left = -at.x, top = -at.y) }) { with(sky) { paint() } }
                    if (over != null) drawRect(over, size = band)
                }
                // Below the bar the ground fades out: the mask keeps the bar's own height whole.
                drawRect(mask, topLeft = Offset(0f, size.height), size = Size(size.width, fadePx), blendMode = BlendMode.DstIn)
                canvas.restore()
            }
        }
    }
}

/**
 * The page's ground ([cosmoAmbientGround], as it is painted on the whole window) under a row that sticks or floats over the page:
 * the stretch of it where the row stands this frame, so what scrolls under the row is hidden and the row cannot be told from the
 * page around it, the cover's wash included. Read in draw: where the row is in the window, the live colours.
 */
@Composable
fun Modifier.cosmoGroundUnder(): Modifier {
    val colors = LocalCosmoColors.current
    val wash by animateFloatAsState(if (colors.palette.isFallback) 0f else 1f, tween(600), label = "rowWash")
    val page = LocalWindowInfo.current.containerSize
    val placedAt = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { placedAt.value = it.positionInWindow() }.drawWithCache {
        val whole = skyPage(page, size)
        val brushes = groundBrushes(colors, whole.height)
        val sky = Sky(colors, wash, whole, density)
        onDrawBehind {
            val at = placedAt.value
            clipRect {
                withTransform({ translate(left = -at.x, top = -at.y) }) {
                    brushes.forEach { drawRect(it, topLeft = at, size = size) }
                    with(sky) { paint() }
                }
            }
        }
    }
}

/**
 * [ground] moved in OKLCH lightness, away from [ink], just far enough that [ink] keeps [ratio]:1 on it ([CoverWash.readable]): the
 * hue and the chroma are kept (only where sRGB has no such colour is the chroma lowered), so a deep colour never goes muddy the way
 * a mix toward black does. Unchanged when it already reads. The luminance cap of the artwork backdrop.
 */
fun readableBehind(ground: Color, ink: Color, ratio: Float = 4.5f): Color {
    val argb = ground.toArgb()
    val moved = CoverWash.readable(argb, ink.copy(alpha = 1f).toArgb(), ratio.toDouble())
    return if (moved == argb) ground else Color(moved)
}

@Composable
fun AmbientBackground(modifier: Modifier = Modifier) = Box(modifier.cosmoAmbientGround())

/**
 * The ground under a mode whose pages paint none of their own (Watch, Read and Manga stand on whatever their host lays down): the
 * same [cosmoAmbientGround] as Music's root and the desktop's frame, so the ground and the pages' ink come from one palette. The
 * phone's window is black in both themes, and without this the light theme's dark ink stood on it.
 */
@Composable
fun ModeGround(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().cosmoAmbientGround().testTag("mode:ground")) { content() }
}
