package com.cosmotune.ui.orbit

import com.cosmotune.music.ui.player.bleedHorizontally
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.music.ui.components.contextClick
import com.cosmotune.music.ui.components.longPressMenuClickable
import com.cosmotune.ui.theme.LocalCosmoShell
import com.cosmotune.ui.theme.LocalReducedMotion

/**
 * The list row's numbers (Moonlight): Comfortable rows are 54 dp with a 44 dp cover, Compact rows 48 dp with a 38 dp cover (Look and
 * colours, Row size). The cover is square with soft corners; a person or a station stays round.
 */
object OrbitRowMetrics {
    const val COMFORTABLE_DP = 54f
    const val COMPACT_DP = 48f
    const val DISC_DP = 44f
    const val COMPACT_DISC_DP = 38f
    /** The corner of a row's square cover, and of the row itself. */
    const val COVER_RADIUS_DP = 11f
    const val ROW_RADIUS_DP = 15f
    /** Between the cover and the words. */
    const val GAP_DP = 12f
}

/** Whether the person chose Compact rows (Look and colours, Row size); false where no shell is provided (a preview, a test). */
@Composable
fun orbitCompactRows(): Boolean = LocalCosmoShell.current?.settings?.compactRows?.collectAsState()?.value == true

/** What two lines of text need on top of their usual height when the person reads larger text. */
@Composable
fun largerTextRoom(): Dp = ((androidx.compose.ui.platform.LocalDensity.current.fontScale - 1f).coerceAtLeast(0f) * 36f).dp

/** The height of a list row: 54 dp, or 48 dp with Compact rows; taller with larger text. */
@Composable
fun orbitRowHeight(): Dp = (if (orbitCompactRows()) OrbitRowMetrics.COMPACT_DP else OrbitRowMetrics.COMFORTABLE_DP).dp + largerTextRoom()

/** The cover of a list row: 44 dp, or 38 dp with Compact rows. */
@Composable
fun orbitRowDisc(): Dp = (if (orbitCompactRows()) OrbitRowMetrics.COMPACT_DISC_DP else OrbitRowMetrics.DISC_DP).dp

/**
 * The list row, the only one (Moonlight): [height] tall (54 dp, 48 with Compact rows), the square [cover] at the start ([discSize], 44
 * or 38 dp; [round] for a person or a station) or the track's [number] in its place on an album, the title over the subtitle, and
 * [trailing] at the end (one button, a handle) after [trailingText] (a duration). A thin touch of the cover's own colour runs from
 * the cover and is gone before the middle, so a list is never plain and the words stand on the page.
 *
 * The [now] row (the song that plays) is the only one in full colour: filled with its cover's colour, lighter as far as it is
 * played ([progress]), ringed in the accent, with the moving bars on its cover while [playing].
 *
 * [leading] goes before the cover (a drag handle, a rank). [discContent] replaces the cover (a selection mark, a spinner, a logo).
 * [icon] stands in for a cover. [titleContent] replaces the title line (an explicit mark) and [subtitleLeading] goes before the
 * subtitle (a quality pill, a saved mark). A hold, or a right click on the desktop, is [onLongClick]; a null [onClick] with no
 * [onLongClick] makes the row inert, and [enabled] false does the same. [endPadding] is the row's end gutter.
 */
@Composable
fun OrbitSongRow(
    title: String,
    subtitle: String,
    cover: String?,
    fonts: OrbitFonts,
    look: OrbitLook,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    now: Boolean = false,
    playing: Boolean = false,
    progress: (() -> Float?)? = null,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    height: Dp = orbitRowHeight(),
    icon: ImageVector? = null,
    endPadding: Dp = 0.dp,
    discSize: Dp = orbitRowDisc(),
    gap: Dp = OrbitRowMetrics.GAP_DP.dp,
    number: Int? = null,
    titleContent: (@Composable () -> Unit)? = null,
    subtitleLeading: (@Composable () -> Unit)? = null,
    leading: (@Composable RowScope.() -> Unit)? = null,
    discContent: (@Composable () -> Unit)? = null,
    trailingText: String? = null,
    round: Boolean = false,
    /** Replaces the line under the title (an episode's, with its waveform). */
    subtitleContent: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val tint = rememberCoverTint(cover, settle = ROW_SETTLE_MS)?.fill
    Row(
        // The card a press (or the desktop's pointer) lights reaches [ROW_CARD_BLEED] past the row on both sides, so the disc and the
        // row's end keep air inside it while the words stay on the page's edge.
        modifier.height(height).bleedHorizontally(ROW_CARD_BLEED).clip(ROW_PRESS_SHAPE)
            .then(
                if (onClick != null || onLongClick != null) Modifier.longPressMenuClickable(onClick = { onClick?.invoke() }, onLongClick = onLongClick, enabled = enabled)
                else Modifier,
            )
            .contextClick(onLongClick.takeIf { enabled })
            // A screen reader hears which row plays, as the eye sees its peach.
            .then(if (now) Modifier.semantics { stateDescription = "Now playing" } else Modifier)
            .rowLight(if (now) tint ?: NOW_FALLBACK else tint.takeIf { number == null }, now, look, progress)
            .padding(start = ROW_CARD_BLEED, end = ROW_CARD_BLEED + endPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke(this)
        Box(Modifier.size(discSize), contentAlignment = Alignment.Center) {
            when {
                discContent != null -> discContent()
                number != null -> if (now) OrbitPlayingBars(look.accent, playing) else OrbitTrackNumber(number, look)
                icon != null && cover == null -> {
                    Box(Modifier.size(discSize).clip(if (round) CircleShape else RoundedCornerShape(OrbitRowMetrics.COVER_RADIUS_DP.dp)).background(look.chip), contentAlignment = Alignment.Center) {
                        if (now) OrbitPlayingBars(look.accent, playing) else Icon(icon, null, tint = look.accent, modifier = Modifier.size(20.dp))
                    }
                }
                else -> {
                    com.cosmotune.ui.components.CoverImage(cover, discSize, if (round) discSize / 2 else OrbitRowMetrics.COVER_RADIUS_DP.dp, shadow = false)
                    if (now) Box(
                        Modifier.size(discSize).clip(if (round) CircleShape else RoundedCornerShape(OrbitRowMetrics.COVER_RADIUS_DP.dp)).background(Color.Black.copy(alpha = 0.46f)),
                        contentAlignment = Alignment.Center,
                    ) { OrbitPlayingBars(PEACH, playing) }
                }
            }
        }
        Spacer(Modifier.width(gap))
        Column(Modifier.weight(1f)) {
            if (titleContent != null) titleContent()
            else Text(title, style = fonts.title, color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitleContent != null) subtitleContent()
            else if (subtitleLeading != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    subtitleLeading()
                    if (subtitle.isNotBlank()) Text(subtitle, style = fonts.body, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            } else if (subtitle.isNotBlank()) Text(subtitle, style = fonts.body, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailingText?.let { Text(it, style = fonts.label, color = look.dim, modifier = Modifier.padding(start = 10.dp)) }
        trailing?.invoke(this)
    }
}

/** The row's own bounds, softly rounded: what its light, its press and the playing row's colour keep to. */
private val ROW_PRESS_SHAPE = RoundedCornerShape(OrbitRowMetrics.ROW_RADIUS_DP.dp)

/** How long a row stands still before it fetches its cover's colour. */
private const val ROW_SETTLE_MS = 90L

/** The playing row's colour while its cover's is not known, or has none. */
private val NOW_FALLBACK = Color(0xFF3B3340)

/** The colour of the playing row for [tint]: deep in the dark theme, a pale tint of it in the light one, so the page's ink reads on both. */
internal fun nowRowFill(tint: Color, look: OrbitLook): Color =
    if (look.dark) tint.copy(alpha = 0.86f).compositeOver(look.ground) else tint.copy(alpha = 0.24f).compositeOver(Color.White)

/** A row's light: [tint] fading out before the middle, or, for the playing row ([now]), its whole colour with the played part lighter. */
private fun Modifier.rowLight(tint: Color?, now: Boolean, look: OrbitLook, progress: (() -> Float?)?): Modifier {
    if (tint == null) return this
    if (!now) return drawWithCache {
        val light = Brush.horizontalGradient(0f to tint.copy(alpha = if (look.dark) 0.62f else 0.17f), 0.5f to tint.copy(alpha = 0f))
        val air = 2.dp.toPx()
        val corner = CornerRadius((OrbitRowMetrics.ROW_RADIUS_DP - 2f).dp.toPx())
        onDrawBehind { drawRoundRect(light, Offset(0f, air), Size(size.width, size.height - air * 2), corner) }
    }
    val fill = nowRowFill(tint, look)
    val played = if (look.dark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.5f)
    return drawBehind {
        drawRect(fill)
        progress?.invoke()?.let { drawRect(played, size = Size(size.width * it.coerceIn(0f, 1f), size.height)) }
    }.border(1.5.dp, look.accent.copy(alpha = 0.8f), ROW_PRESS_SHAPE)
}

/** How far a row's lit card reaches past the row on each side. */
internal val ROW_CARD_BLEED = 8.dp

/** A duration at a row's end, in the mono label face. */
@Composable
fun RowScope.OrbitRowTime(text: String?, fonts: OrbitFonts, look: OrbitLook) {
    if (text != null) Text(text, style = fonts.label, color = look.dim, modifier = Modifier.padding(start = 10.dp))
}

/** A track's number in a numbered row's disc slot: the narrow face in the accent, centred. */
@Composable
fun OrbitTrackNumber(number: Int, look: OrbitLook, modifier: Modifier = Modifier) {
    Text(
        "$number", style = orbitFonts().number.copy(fontSize = if (number < 100) 23.sp else 18.sp, lineHeight = 24.sp), color = look.accent, textAlign = TextAlign.Center, maxLines = 1,
        modifier = modifier.semantics { stateDescription = "Track $number" },
    )
}

/**
 * The playing mark of a numbered row: four peach bars where the number was. They rise and fall while [playing] (still under reduced
 * motion, and still while paused).
 */
@Composable
fun OrbitPlayingBars(color: Color, playing: Boolean, modifier: Modifier = Modifier) {
    val moving = playing && !LocalReducedMotion.current
    val phase = if (moving) {
        rememberInfiniteTransition(label = "bars").animateFloat(0f, 1f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse), label = "bars-phase")
    } else null
    Canvas(modifier.size(width = 22.dp, height = 16.dp)) {
        val w = 3.5.dp.toPx()
        val gap = (size.width - w * 4) / 3
        BAR_REST.forEachIndexed { i, rest ->
            val p = phase?.value
            val h = if (p == null) rest else (rest + (BAR_SWING[i] * (if (i % 2 == 0) p else 1f - p))).coerceIn(0.2f, 1f)
            val bar = size.height * h
            drawRoundRect(color, Offset(i * (w + gap), size.height - bar), Size(w, bar), CornerRadius(w / 2, w / 2))
        }
    }
}

/** The bars' heights at rest (of 16 dp: 9, 16, 6, 12) and how far each swings while playing. */
private val BAR_REST = floatArrayOf(0.56f, 1f, 0.38f, 0.75f)
private val BAR_SWING = floatArrayOf(0.4f, -0.5f, 0.5f, -0.35f)
