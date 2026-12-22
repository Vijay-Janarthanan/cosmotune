package com.cosmotune.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import com.cosmotune.music.data.model.ROW_ART_PX
import com.cosmotune.music.data.model.artworkAt
import com.cosmotune.music.ui.graphics.argbPixels
import com.cosmotune.music.ui.graphics.forPixelAccess
import com.cosmotune.music.ui.graphics.toImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * The three colours Now Playing fills its page with, taken from the cover: what there is most of ([base]), and the two others that
 * stand furthest from it. Each is deep enough for white words, the dimmed ones too, so the page is the same in both themes.
 */
internal data class PlayerMesh(val base: Color, val top: Color, val side: Color) {
    companion object {
        /** No cover, or "Colours follow the cover" off: Cosmotune's own dusk. */
        val NEUTRAL = PlayerMesh(Color(0xFF221A1C), Color(0xFF4A2C22), Color(0xFF25243A))
    }
}

/** The page's dimmed words (white at 72 %) as they stand on the deepest of grounds: what each colour of the mesh must carry at 4.5:1. */
private val DIM_WORDS = Color(0xFFCFCFCF)
private const val HUES = 18

/** The cover's colours by how much of it they take, strong ones counting for more than grey. */
internal fun playerMeshOf(pixels: IntArray): PlayerMesh {
    val weight = FloatArray(HUES + 1)
    val sum = Array(HUES + 1) { FloatArray(3) }
    for (p in pixels) {
        val r = (p shr 16 and 255) / 255f
        val g = (p shr 8 and 255) / 255f
        val b = (p and 255) / 255f
        val max = maxOf(r, g, b)
        val spread = max - minOf(r, g, b)
        val strength = if (max <= 0f) 0f else spread / max
        val grey = strength < 0.16f || max < 0.12f
        val bin = if (grey) HUES else {
            val sixth = when (max) {
                r -> ((g - b) / spread + 6f) % 6f
                g -> (b - r) / spread + 2f
                else -> (r - g) / spread + 4f
            }
            (sixth / 6f * HUES).toInt().coerceIn(0, HUES - 1)
        }
        val w = if (grey) 0.30f else 0.35f + strength * max
        weight[bin] += w
        sum[bin][0] += r * w; sum[bin][1] += g * w; sum[bin][2] += b * w
    }
    val total = weight.sum()
    if (total <= 0f) return PlayerMesh.NEUTRAL
    fun colour(bin: Int) = Color(sum[bin][0] / weight[bin], sum[bin][1] / weight[bin], sum[bin][2] / weight[bin])
    fun apart(a: Int, b: Int): Boolean = if (a == HUES || b == HUES) a != b else abs(a - b).let { min(it, HUES - it) } >= 2
    val order = weight.indices.filter { weight[it] > total * 0.03f }.sortedByDescending { weight[it] }
    val first = order.first()
    val second = order.firstOrNull { apart(it, first) }
    val third = order.firstOrNull { apart(it, first) && second != null && apart(it, second) }
    val base = colour(first)
    val top = second?.let(::colour) ?: base.lifted(1.35f)
    val side = third?.let(::colour) ?: if (second != null) androidx.compose.ui.graphics.lerp(base, top, 0.45f).lifted(1.1f) else base.lifted(0.62f)
    return PlayerMesh(base.deep(), top.deep(), side.deep())
}

private fun Color.lifted(by: Float) = Color((red * by).coerceIn(0f, 1f), (green * by).coerceIn(0f, 1f), (blue * by).coerceIn(0f, 1f))

/** Never black (a dark cover still gives a colour), never too light for the page's words. */
private fun Color.deep(): Color {
    val most = maxOf(red, green, blue)
    val lit = if (most in 0.001f..0.22f) lifted(0.22f / most) else this
    // An average of many pixels is paler than any of them: the strength comes back.
    val grey = (lit.red + lit.green + lit.blue) / 3f
    fun strong(v: Float) = (grey + (v - grey) * 1.38f).coerceIn(0f, 1f)
    return readableBehind(Color(strong(lit.red), strong(lit.green), strong(lit.blue)), DIM_WORDS, 5.2f)
}

/** The meshes of the covers seen, so the next song's is there with its first frame. Main thread only, as [CoverPaletteLoader]. */
internal object PlayerMeshes {
    private val cache = object : LinkedHashMap<String, PlayerMesh>(0, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, PlayerMesh>) = size > 64
    }

    fun known(url: String?): PlayerMesh? = url?.let { cache[it] }

    suspend fun load(context: PlatformContext, url: String): PlayerMesh? {
        cache[url]?.let { return it }
        val request = ImageRequest.Builder(context).data(url.artworkAt(ROW_ART_PX)).size(64).forPixelAccess().build()
        val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toImageBitmap() ?: return null
        return withContext(Dispatchers.Default) { playerMeshOf(bitmap.argbPixels()) }.also { cache[url] = it }
    }
}

/**
 * Now Playing's page: the cover's own three colours melting into each other over the whole screen, thin orbits round the cover
 * ([centreX], [centreY] of the page) and two small moons on them that go round once in a song ([progress]). While the song is paused the
 * light goes down. [cover] null is the app's own dusk. The colours fade from one song to the next.
 */
@Composable
internal fun PlayerSky(cover: String?, playing: Boolean, progress: () -> Float, centreX: Float, centreY: Float, modifier: Modifier = Modifier) {
    val context = LocalPlatformContext.current
    var mesh by remember { mutableStateOf(PlayerMeshes.known(cover) ?: PlayerMesh.NEUTRAL) }
    LaunchedEffect(cover) { mesh = if (cover == null) PlayerMesh.NEUTRAL else PlayerMeshes.load(context, cover) ?: mesh }
    val fade = tween<Color>(if (LocalReducedMotion.current) 0 else 700)
    val base = animateColorAsState(mesh.base, fade, label = "sky-base")
    val top = animateColorAsState(mesh.top, fade, label = "sky-top")
    val side = animateColorAsState(mesh.side, fade, label = "sky-side")
    val dusk = animateFloatAsState(if (playing) 0f else 0.5f, tween(if (LocalReducedMotion.current) 0 else 900), label = "sky-dusk")
    val at by rememberUpdatedState(progress)
    var bounds by remember { mutableStateOf(IntSize.Zero) }
    Box(modifier.testTag("nowplaying:sky").onSizeChanged { bounds = it }) {
        Box(Modifier.fillMaxSize().drawWithCache {
            val w = size.width
            val h = size.height
            val wide = maxOf(w, h * 0.62f)
            fun glow(colour: Color, x: Float, y: Float, radius: Float, strength: Float = 1f) = Brush.radialGradient(
                0f to colour.copy(alpha = strength), 0.45f to colour.copy(alpha = strength * 0.72f), 1f to colour.copy(alpha = 0f),
                center = Offset(x, y), radius = radius.coerceAtLeast(1f),
            )
            val ground = base.value
            val lights = listOf(
                glow(top.value, w * 0.12f, h * 0.02f, wide * 0.95f), glow(side.value, w * 1.02f, h * 0.56f, wide * 0.85f),
                glow(top.value, w * 0.2f, h * 1.08f, wide * 0.7f, 0.5f),
            )
            onDrawBehind {
                drawRect(ground)
                for (light in lights) drawRect(light)
            }
        })
        Box(Modifier.fillMaxSize().drawBehind { if (dusk.value > 0f) drawRect(Color.Black.copy(alpha = dusk.value)) })
        Canvas(Modifier.fillMaxSize()) {
            val centre = Offset(size.width * centreX, size.height * centreY)
            val unit = if (size.width < size.height) size.width / 390f else size.height / 700f
            val line = Color.White.copy(alpha = 0.15f)
            for (radius in ORBITS) drawCircle(line, radius * unit, centre, style = Stroke(1.dp.toPx()))
        }
        // Keep the sky and its rings still. Only the two small layers follow the live playhead.
        repeat(2) { index ->
            Box(Modifier.align(Alignment.Center).size(if (index == 0) 8.dp else 10.dp).graphicsLayer {
                val offset = skyMoonOffset(bounds, index, at())
                translationX = bounds.width * (centreX - .5f) + offset.x
                translationY = bounds.height * (centreY - .5f) + offset.y
            }.background(Color.White.copy(alpha = .34f), CircleShape))
        }
    }
}

/** Fractional pixels keep a slow orbit moving between playback reports, even on a long track. */
internal fun skyMoonOffset(bounds: IntSize, index: Int, progress: Float): Offset {
    val unit = if (bounds.width < bounds.height) bounds.width / 390f else bounds.height / 700f
    val turn = progress.coerceIn(0f, 1f) * 2f * PI.toFloat()
    val angle = if (index == 0) turn + 2.25f else .9f - turn
    val radius = ORBITS[index] * unit
    return Offset(radius * cos(angle), radius * sin(angle))
}

private val ORBITS = floatArrayOf(252f, 330f, 420f)
