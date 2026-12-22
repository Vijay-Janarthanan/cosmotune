package com.cosmotune.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitCardChip
import com.cosmotune.ui.orbit.OrbitCardColors
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitRoundButton
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.music.ui.components.contextClick
import com.cosmotune.music.ui.components.longPressMenuClickable
import com.cosmotune.ui.orbit.Disc
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitPlayButton
import com.cosmotune.ui.orbit.OrbitRing
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.ui.theme.LocalReducedMotion
import kotlin.math.cos
import kotlin.math.sin

/**
 * How far the covers circle: [across] and [down] from the centre. Beside the mix there is room out to the page's edge; above it stands
 * the greeting and under it the mix's name, so the far orbit is an oval that keeps a whole cover inside [height].
 */
internal fun mixOrbit(size: Dp, width: Dp, height: Dp, far: Boolean): DpSize {
    val near = size / 2 + 34.dp
    val room = (height - SATELLITE) / 2
    val across = if (far) minOf(size / 2 + 66.dp, (width - SATELLITE) / 2).coerceAtLeast(near) else near
    return DpSize(across, minOf(across, room))
}

/** A cover that circles Home's mix: something played lately. [onClick] opens it. */
internal class Satellite(val title: String, val cover: String, val onClick: () -> Unit)

/**
 * The one big thing on Home (Moonlight): what to play right now as a [size] disc in the middle of its orbits, in the light of its own
 * cover, with play cut into its edge and the music of late ([satellites], five at most) circling it. [title] and [line] stand under
 * it, centred. The system turns only while music plays ([turning]) and never with reduced motion, so a quiet Home costs nothing.
 * [progress] (another device's song) draws the played part round the disc.
 */
@Composable
internal fun OrbitMix(
    cover: String?,
    key: String,
    title: String,
    line: String,
    satellites: List<Satellite>,
    turning: Boolean,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    fonts: OrbitFonts,
    look: OrbitLook,
    modifier: Modifier = Modifier,
    onLongPress: (() -> Unit)? = null,
    size: Dp = 204.dp,
    progress: (() -> Float?)? = null,
    /** Whether the mix itself is what plays: its button is then Pause. */
    playing: Boolean = false,
    eyebrow: String = "",
    action: String = if (playing) "Pause" else "Play",
) {
    val (glow, ink) = coverFill(cover, key)
    val turns = turning && !LocalReducedMotion.current
    val angle = remember { Animatable(0f) }
    // One turn takes two minutes; it goes on from where it stood when the music starts again.
    LaunchedEffect(turns) {
        while (turns) {
            angle.animateTo(angle.value + 360f, tween(120_000, easing = LinearEasing))
            angle.snapTo(angle.value % 360f)
        }
    }
    val orbit: @Composable (Modifier, Boolean) -> Unit = { placement, compact ->
        BoxWithConstraints(placement.height(size + 124.dp), contentAlignment = Alignment.Center) {
            // The satellites keep their whole covers inside the page at any width.
            val near = mixOrbit(size, maxWidth, maxHeight, far = false)
            val far = mixOrbit(size, maxWidth, maxHeight, far = true)
            Canvas(Modifier.fillMaxSize()) {
                val r = size.toPx() / 2
                drawCircle(Brush.radialGradient(0f to glow, 0.55f to glow.copy(alpha = if (look.dark) 0.75f else 0.42f), 1f to glow.copy(alpha = 0f), center = center, radius = r * 1.62f), r * 1.62f)
                val orbit = (if (compact) look.ink else ink).copy(alpha = if (look.dark) 0.17f else 0.12f)
                for ((path, alpha) in listOf(near to 1f, far to 0.7f)) {
                    val reach = Size(path.width.toPx(), path.height.toPx())
                    drawOval(orbit.copy(alpha = orbit.alpha * alpha), Offset(center.x - reach.width, center.y - reach.height), reach * 2f, style = Stroke(1.dp.toPx()))
                }
            }
            Box(
                Modifier.size(size).clip(CircleShape).longPressMenuClickable(onClick = onOpen, onLongClick = onLongPress).contextClick(onLongPress)
                    .semantics { contentDescription = title },
            ) { Disc(cover, size) }
            if (progress != null) OrbitRing(size + 18.dp, look.accent, progress, spinning = false, stroke = 2.5.dp, moon = 5.dp)
            satellites.take(MAX_SATELLITES).forEachIndexed { i, it ->
                val place = SATELLITE_PLACES[i]
                val at = if (place.second) far else near
                // Read while it is drawn: a turn moves the covers and recomposes nothing. A whole turn takes two minutes, so a
                // cover moves a few pixels a second; moved by whole pixels it stood still for frames and then jumped, so it moves
                // by fractions of a pixel instead (the layer also moves where it is clicked).
                Box(
                    Modifier.graphicsLayer {
                        val a = Math.toRadians((place.first + angle.value).toDouble())
                        translationX = (at.width.toPx() * cos(a)).toFloat()
                        translationY = (at.height.toPx() * sin(a)).toFloat()
                    }.size(SATELLITE).clip(CircleShape).background(look.ground).padding(3.dp).clip(CircleShape)
                        .longPressMenuClickable(onClick = it.onClick, onLongClick = null).semantics { contentDescription = it.title },
                    contentAlignment = Alignment.Center,
                ) { Disc(it.cover, SATELLITE - 6.dp) }
            }
            if (compact) {
                val edge = size / 2 * .74f
                Box(Modifier.offset(edge, edge).size(76.dp).clip(CircleShape).background(look.ground).padding(6.dp)) {
                    OrbitPlayButton(playing, onPlay, look, size = 64.dp)
                }
            }
        }
    }
    BoxWithConstraints(modifier) {
        if (maxWidth >= 680.dp) {
            val width = (maxWidth * .43f).coerceIn(318.dp, 480.dp)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(34.dp)).background(glow), verticalAlignment = Alignment.CenterVertically) {
                orbit(Modifier.width(width), false)
                Column(Modifier.weight(1f).padding(start = 16.dp, end = 28.dp, top = 24.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (eyebrow.isNotBlank()) OrbitLabel(eyebrow, fonts, ink.copy(alpha = .84f))
                    Text(title, style = fonts.greeting.copy(fontSize = 34.sp, lineHeight = 38.sp), color = ink,
                        maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    if (line.isNotBlank()) Text(line, style = fonts.body.copy(fontSize = 16.sp, lineHeight = 21.sp),
                        color = ink.copy(alpha = .89f), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OrbitCardChip(action, OrbitCardColors(glow, ink), onPlay,
                            icon = if (playing) CosmoIcons.Pause else CosmoIcons.Play, solid = true)
                        if (onLongPress != null) OrbitRoundButton(CosmoIcons.More, "More options", ink, onLongPress, size = 44.dp)
                    }
                }
            }
        } else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            orbit(Modifier.fillMaxWidth(), true)
            Text(title, style = fonts.heroTitle.copy(fontSize = 22.sp, lineHeight = 26.sp), color = look.ink,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() })
            if (line.isNotBlank()) Text(line, style = fonts.body, color = look.dim, textAlign = TextAlign.Center,
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp))
        }
    }
}

private val SATELLITE = 52.dp
private const val MAX_SATELLITES = 5
/** Where each satellite starts: its angle, and whether it is on the far orbit. */
private val SATELLITE_PLACES = listOf(-142f to true, -38f to true, 26f to true, 98f to false, 158f to true)
