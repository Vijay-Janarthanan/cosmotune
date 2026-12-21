package com.cosmotune.ui.orbit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.music.data.canvas.CanvasArtwork
import com.cosmotune.music.ui.player.CanvasArtworkPlayer
import com.cosmotune.music.ui.player.CanvasContentMode
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.CoverImage
import com.cosmotune.ui.pages.rememberMotionAllowed
import com.cosmotune.ui.shell.paleOf
import com.cosmotune.ui.theme.LocalReducedMotion

/*
 * The head of an album or a playlist (the Moonlight board's "Album"): its square cover with the record behind it, the title with its
 * accent stop, and the round buttons either side of Play. The record slides out and turns while the music plays.
 */

/**
 * An album's or a playlist's head, on both hosts. The [cover] is square and stands on a glow of its own colour; behind it the record
 * peeks out at the side, and while [playing] slides further out and turns. When [motion] is given the album's animated cover loops
 * silently in the cover's place, under the same rules as the player's. Under it the [title], who made it ([credit]; a tap is
 * [onCredit]) and [label] ("Album · 2026 · 12 songs"), then Play between [lead] (save, download) and [buttons] (shuffle, more).
 *
 * Under 560 dp it is centred in a column, with Play on its own line on the smallest screens.
 * Wider layouts place the cover beside the credits. [below] comes under the label (the quality
 * the catalogue reports). [onCover] makes the cover a button (one of the person's own playlists: it opens the cover picker) and
 * [coverLabel] is what it says.
 */
@Composable
fun OrbitReleaseCard(
    cover: String?,
    label: String,
    title: String,
    credit: String?,
    onCredit: (() -> Unit)?,
    playing: Boolean,
    onPlay: (() -> Unit)?,
    modifier: Modifier = Modifier,
    motion: CanvasArtwork? = null,
    below: (@Composable () -> Unit)? = null,
    onCover: (() -> Unit)? = null,
    coverLabel: String = "Change cover",
    lead: (@Composable RowScope.(OrbitCardColors) -> Unit)? = null,
    buttons: @Composable RowScope.(OrbitCardColors) -> Unit,
) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val (glow, _) = coverFill(cover, title)
    val colors = OrbitCardColors(look.ground, look.ink)
    BoxWithConstraints(
        modifier.drawBehind {
            // Use the cover's existing palette and fade to the page before the track list.
            val strength = if (look.dark) 0.48f else 0.15f
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0f to glow.copy(alpha = strength),
                    0.4f to glow.copy(alpha = strength * 0.58f),
                    1f to glow.copy(alpha = 0f),
                ),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(24.dp.toPx()),
            )
        }.padding(vertical = 18.dp),
    ) {
        val layout = releaseLayout(maxWidth)
        val wide = layout.wide
        val size = layout.cover
        val stage: @Composable () -> Unit = { ReleaseStage(cover, size, glow, playing, motion, onCover, coverLabel, look) }
        val words: @Composable () -> Unit = {
            val align = if (wide) TextAlign.Start else TextAlign.Center
            OrbitStopTitle(title, fonts, look, Modifier.semantics { heading() }, align, prominent = wide)
            if (!credit.isNullOrBlank()) Text(
                credit, style = fonts.title, color = look.ink.copy(alpha = 0.86f), textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(10.dp))
                    .then(if (onCredit != null) Modifier.clickable(role = Role.Button, onClick = onCredit) else Modifier).padding(horizontal = 6.dp, vertical = 5.dp),
            )
            if (label.isNotBlank()) Text(label, style = fonts.body, color = look.dim, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp))
            below?.invoke()
            if (layout.separatePlay && onPlay != null) {
                ReleasePlay(playing, onPlay, fonts, look, Modifier.padding(top = 16.dp).testTag("orbit:header:play"))
            }
            Row(
                Modifier.padding(top = if (layout.separatePlay) 8.dp else 16.dp),
                horizontalArrangement = Arrangement.spacedBy(layout.buttonGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                lead?.invoke(this, colors)
                if (!layout.separatePlay && onPlay != null) {
                    ReleasePlay(playing, onPlay, fonts, look, Modifier.weight(1f, fill = false).testTag("orbit:header:play"))
                }
                buttons(colors)
            }
        }
        if (wide) Row(Modifier.fillMaxWidth().padding(horizontal = RELEASE_INSET), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RELEASE_GAP)) {
            stage()
            Column(Modifier.weight(1f)) { words() }
        } else Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            stage()
            Spacer(Modifier.height(18.dp))
            words()
        }
    }
}

/** How far the record stands out of its cover: at rest, and while it plays. */
private val RECORD_REST = 18.dp
private val RECORD_OUT = 52.dp
private val RELEASE_GAP = 28.dp
private val RELEASE_INSET = 16.dp

internal data class ReleaseLayout(val wide: Boolean, val cover: Dp, val separatePlay: Boolean, val buttonGap: Dp)

/** Reserve all four 48 dp actions plus the shortest Play button before sizing the record. */
internal fun releaseLayout(width: Dp): ReleaseLayout {
    val wide = width >= 560.dp
    val secondary = 48.dp * 4
    val row = secondary + 64.dp + 10.dp * 4
    val cover = if (wide) {
        minOf(248.dp, width - RELEASE_INSET * 2 - RELEASE_GAP - RECORD_OUT - row)
    } else {
        minOf(264.dp, width * 0.72f, (width - RECORD_OUT).coerceAtLeast(0.dp))
    }
    val buttonGap = ((width - secondary) / 3).coerceIn(0.dp, 10.dp)
    return ReleaseLayout(wide, cover, width < row, buttonGap)
}

@Composable
private fun ReleaseStage(
    cover: String?, size: Dp, glow: Color, playing: Boolean, motion: CanvasArtwork?, onCover: (() -> Unit)?, coverLabel: String, look: OrbitLook,
) {
    val reduced = LocalReducedMotion.current
    val out by animateFloatAsState(if (playing) 1f else 0f, tween(if (reduced) 0 else 620), label = "record-out")
    val turn = remember { Animatable(0f) }
    LaunchedEffect(playing, reduced) {
        while (playing && !reduced) {
            turn.animateTo(turn.value + 360f, tween(14_000, easing = LinearEasing))
            turn.snapTo(turn.value % 360f)
        }
    }
    val shape = RoundedCornerShape(14.dp)
    // The stage keeps the width of the record at its furthest, so nothing beside it moves when the music starts.
    Box(
        Modifier.width(size + RECORD_OUT).height(size).drawBehind {
            val at = Offset(size.toPx() / 2, size.toPx() * 0.56f)
            val reach = size.toPx() * 0.98f
            drawCircle(Brush.radialGradient(0f to glow.copy(alpha = if (look.dark) 0.62f else 0.34f), 1f to glow.copy(alpha = 0f), center = at, radius = reach), reach, at)
        },
    ) {
        val disc = size * 0.92f
        Box(
            Modifier.align(Alignment.CenterStart).graphicsLayer {
                translationX = (size - disc).toPx() + RECORD_REST.toPx() + (RECORD_OUT - RECORD_REST).toPx() * out
                rotationZ = turn.value
            }.size(disc),
        ) {
            // Draw the vinyl once underneath the sleeve. A second copy of the cover repeated faces along the edge.
            val reflection = remember {
                val vinyl = Color(0xff111114)
                val sheen = Color(0xff525057)
                Brush.sweepGradient(
                    0f to vinyl, 0.13f to sheen, 0.22f to vinyl,
                    0.5f to vinyl, 0.63f to sheen, 0.72f to vinyl, 1f to vinyl,
                )
            }
            Canvas(Modifier.fillMaxSize()) {
                val r = this.size.minDimension / 2
                drawCircle(reflection, r)
                val groove = Stroke(0.75.dp.toPx())
                for (ring in 10..24) {
                    drawCircle(Color.White.copy(alpha = if (ring % 5 == 0) 0.16f else 0.06f), r * (ring / 25f), style = groove)
                }
                drawCircle(Color.White.copy(alpha = 0.22f), r - 0.5.dp.toPx(), style = Stroke(1.dp.toPx()))
            }
        }
        Box(
            Modifier.size(size).shadow(18.dp, shape).clip(shape).background(look.chip).testTag("orbit:card:cover").then(
                if (onCover != null) Modifier.clickable(onClickLabel = coverLabel, role = Role.Button, onClick = onCover).semantics { contentDescription = coverLabel } else Modifier,
            ),
        ) {
            CoverImage(cover, size, 0.dp, shadow = false)
            if (motion != null && rememberMotionAllowed()) {
                var rendered by remember(motion) { mutableStateOf(false) }
                CanvasArtworkPlayer(
                    motion, isPlaying = true, modifier = Modifier.fillMaxSize(), contentMode = CanvasContentMode.CROP,
                    onRenderedChanged = { rendered = it }, presentationAlpha = { if (rendered) 1f else 0f },
                )
            }
        }
    }
}

/** A page's own title: the wide face with its accent stop, on two lines at most, smaller when it is long. */
@Composable
fun OrbitStopTitle(
    title: String, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.Start, color: Color = look.ink, prominent: Boolean = false,
) {
    val size = when {
        prominent && title.length <= 12 -> 36.sp
        title.length <= 18 -> 27.sp
        title.length <= 34 -> 23.sp
        else -> 19.sp
    }
    Text(
        buildAnnotatedString {
            append(title)
            // A title that ends in its own mark keeps it.
            if (title.lastOrNull()?.let { it.isLetterOrDigit() || it == ')' } == true) { pushStyle(SpanStyle(color = look.accent)); append("."); pop() }
        },
        style = fonts.greeting.copy(fontSize = size, lineHeight = size * 1.18f), color = color, textAlign = align, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = modifier,
    )
}

/** Play as the head's one wide button: the accent pill with its word. */
@Composable
private fun ReleasePlay(playing: Boolean, onPlay: () -> Unit, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier) {
    val word = if (playing) "Pause" else "Play"
    val ink = orbitActionInk(look)
    val style = fonts.title.copy(fontSize = 15.5.sp)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    // "Pause" is the longer of the two, so the word does not come and go with the music.
    val wordWidth = remember(style, density) { with(density) { measurer.measure("Pause", style, maxLines = 1).size.width.toDp() } }
    BoxWithConstraints(modifier.widthIn(max = 176.dp)) {
    // Larger text on a narrow phone leaves no room for the word: the sign alone then, never half a word.
    val worded = maxWidth >= wordWidth + 17.dp + 8.dp + 28.dp
    Row(
        Modifier.widthIn(min = if (worded) 108.dp else 64.dp).height(48.dp).clip(CircleShape).background(orbitActionFill(look)).clickable(role = Role.Button, onClick = onPlay)
            .semantics(mergeDescendants = true) { contentDescription = word }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        Icon(if (playing) CosmoIcons.Pause else CosmoIcons.Play, null, tint = ink, modifier = Modifier.size(17.dp))
        if (worded) {
            Spacer(Modifier.width(8.dp))
            Text(word, style = style, color = ink, maxLines = 1)
        }
    }
    }
}

// ---- the card of an album's tracks -----------------------------------------------------------------------------------------------

/** The ground of an album's track card for its cover's colour [fill]: deep over the page in the dark theme, a pale tint in the light. */
fun trackCardFill(fill: Color, look: OrbitLook): Color =
    if (look.dark) fill.copy(alpha = 0.50f).compositeOver(look.ground) else paleOf(fill, 0.13f)

/**
 * One row of a card that a lazy list draws piece by piece: the card's [fill] behind it, its round corners on the [first] and the [last]
 * row, and 10 dp of the card round the rows. The pieces meet without a seam.
 */
fun Modifier.orbitCardSlice(fill: Color, first: Boolean, last: Boolean): Modifier {
    val top = if (first) 24.dp else 0.dp
    val bottom = if (last) 24.dp else 0.dp
    return background(fill, RoundedCornerShape(top, top, bottom, bottom))
        .padding(start = 14.dp, end = 10.dp, top = if (first) 10.dp else 0.dp, bottom = if (last) 10.dp else 0.dp)
}
