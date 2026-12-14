package com.cosmotune.ui.orbit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.LocalPlatformContext
import com.cosmotune.design.HomePlan
import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.MoodGenre
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.UiState
import com.cosmotune.music.data.model.playingShelfItemMatcher
import com.cosmotune.music.sharedui.resources.Res
import com.cosmotune.music.sharedui.resources.archivo_variable
import com.cosmotune.music.ui.components.PullToRefresh
import com.cosmotune.music.ui.components.SignInBanner
import com.cosmotune.music.ui.components.feedMoreSkeleton
import com.cosmotune.music.ui.screens.localizeShelfSubtitle
import com.cosmotune.music.ui.screens.localizeShelfTitle
import com.cosmotune.browse.BrowseSplit
import com.cosmotune.ui.browse.CosmoBrowse
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.CoverImage
import com.cosmotune.ui.room.LocalRoomLauncher
import com.cosmotune.ui.room.RoomLauncher
import com.cosmotune.ui.theme.CoverPaletteLoader
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.theme.LocalCosmoShell
import com.cosmotune.ui.theme.cosmoFontFamilies
import org.jetbrains.compose.resources.Font
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/*
 * The Orbit kit (Canvas repo, docs/superpowers/plans/2026-11-06-cosmotune-orbit-revamp.md): the pieces every Orbit screen
 * is built from, so no screen draws its own card, disc, ring, chip or row. A screen that needs a new piece adds it here.
 */

// ---- the look -----------------------------------------------------------------------------------------------------------------

val PEACH = Color(0xFFFFB98F)
val PEACH_INK = Color(0xFFC9663A)
internal val ROOM_FILL = Color(0xFF1F1C3D)
internal val ROOM_INK = Color(0xFFECE8FF)
internal val ROOM_DIM = Color(0xFFA9A3E6)
internal val ROOM_TEXT = Color(0xFFC9C4F2)

/**
 * The room card's colours: the deep indigo with lavender ink in dark; in light the same hue made pale (a lavender card) with the
 * indigo as its ink, so the card stays a colour card of the room's hue without a dark slab on a light page. Contrast on the light
 * card: ink 13:1, text 8.5:1, the mono label 5:1, the button's words on the indigo 13:1.
 */
internal class RoomCardColors(val fill: Color, val ink: Color, val dim: Color, val text: Color, val live: Color)

internal fun roomCardColors(look: OrbitLook): RoomCardColors =
    if (look.dark) RoomCardColors(ROOM_FILL, ROOM_INK, ROOM_DIM, ROOM_TEXT, LIVE)
    else RoomCardColors(Color(0xFFE4E0FF), ROOM_FILL, Color(0xFF5A50B8), Color(0xFF3A3570), Color(0xFF2E9E5B))
val LIVE = Color(0xFF7CE3A1)
internal val CARD_FALLBACK = Color(0xFF3A2A2A)
val CARD_INK = Color(0xFFFFEDE2)

class OrbitFonts(val wide: FontFamily, val narrow: FontFamily, val text: FontFamily) {
    /** Every page's heading (Home's greeting, "Library.", "Settings."): 30 sp in the wide face. */
    val greeting = TextStyle(fontFamily = wide, fontWeight = FontWeight(800), fontSize = 30.sp, lineHeight = 34.sp, letterSpacing = (-0.45).sp)
    val heroTitle = TextStyle(fontFamily = wide, fontWeight = FontWeight(800), fontSize = 26.sp, lineHeight = 27.sp, letterSpacing = (-0.4).sp)
    val section = TextStyle(fontFamily = wide, fontWeight = FontWeight(800), fontSize = 21.sp, lineHeight = 24.sp, letterSpacing = (-0.3).sp)
    val number = TextStyle(fontFamily = narrow, fontWeight = FontWeight(900), fontSize = 58.sp, lineHeight = 52.sp)
    /** The small line over a title, a duration, a count: the text face with figures that keep their width. */
    val label = TextStyle(fontFamily = text, fontWeight = FontWeight(600), fontSize = 12.5.sp, lineHeight = 16.sp, fontFeatureSettings = "tnum")
    val title = TextStyle(fontFamily = text, fontWeight = FontWeight(700), fontSize = 15.sp, lineHeight = 19.sp)
    val body = TextStyle(fontFamily = text, fontWeight = FontWeight(500), fontSize = 13.5.sp, lineHeight = 18.sp)
    val chip = TextStyle(fontFamily = text, fontWeight = FontWeight(700), fontSize = 14.sp)
}

@Composable
fun orbitFonts(): OrbitFonts {
    val wide = Font(Res.font.archivo_variable, FontWeight(800), FontStyle.Normal, FontVariation.Settings(FontVariation.weight(800), FontVariation.width(125f)))
    val narrow = Font(Res.font.archivo_variable, FontWeight(900), FontStyle.Normal, FontVariation.Settings(FontVariation.weight(900), FontVariation.width(62f)))
    val text = cosmoFontFamilies().second
    return remember(wide, narrow, text) { OrbitFonts(FontFamily(wide), FontFamily(narrow), text) }
}

/** The page's own colours: ink and its dim from the theme, peach for what is playing, a quiet fill for chips and rows. */
class OrbitLook(
    val dark: Boolean, val ink: Color, val dim: Color, val chip: Color, val row: Color, val accent: Color, val ground: Color,
    /** What floats over the page (0 to 1: how far it stands from it) in the page's own hue; null for a look with no page under it. */
    private val floating: ((Float) -> Color)? = null,
) {
    /** A menu's, a dialog's and a floating card's ground. Worked out when first asked for: most looks never float anything. */
    internal val float: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { floating?.invoke(if (dark) 0.42f else 0.62f) ?: if (dark) Color(0xFF1C1418) else Color(0xFFFBF6F2) }
    /** The phone's floating menu's ground: solid, a step off the page in its hue, so nothing that scrolls under it shows through. */
    internal val dock: Color by lazy(LazyThreadSafetyMode.PUBLICATION) {
        floating?.invoke(if (dark) 0.22f else 0.5f) ?: ink.copy(alpha = if (dark) 0.10f else 0.07f).compositeOver(ground)
    }
    /** A sheet's ground, a shade under [float] so a menu opened from a sheet stands off it. */
    internal val sheet: Color by lazy(LazyThreadSafetyMode.PUBLICATION) { floating?.invoke(if (dark) 0.5f else 0.46f) ?: if (dark) Color(0xFF1A1215) else Color(0xFFF7EFE9) }
}

@Composable
fun orbitLook(): OrbitLook = orbitLook(LocalCosmoColors.current)

/** The look for [colors] (a screen that provides its own colours reads them before providing them). */
fun orbitLook(colors: com.cosmotune.ui.theme.CosmoColors): OrbitLook {
    val dark = colors.dark
    val ink = Color(colors.palette.textPrimary)
    return OrbitLook(
        dark = dark,
        ink = ink,
        dim = Color(colors.palette.textSecondary),
        chip = ink.copy(alpha = if (dark) 0.08f else 0.07f),
        row = ink.copy(alpha = if (dark) 0.05f else 0.045f),
        accent = if (dark) PEACH else PEACH_INK,
        ground = Color(colors.palette.backgroundTop),
        floating = colors.palette.let { palette -> { step -> com.cosmotune.ui.theme.floatingGround(palette, dark, step) } },
    )
}

/** One deep colour from a cover and the ink that reads on it; always the dark palette, so the card is deep in both themes. */
class CoverTint(val fill: Color, val ink: Color)

/** The tint of [url]'s cover, null until it is known. [settle] waits that long first: a list flung past never loads what it passes. */
@Composable
fun rememberCoverTint(url: String?, settle: Long = 0L): CoverTint? {
    val context = LocalPlatformContext.current
    // Collected, not read once: turning "Colours follow the cover" off (or on) recolours the cards that are already showing.
    val follow = LocalCosmoShell.current?.settings?.coverColours?.collectAsState()?.value != false
    val known = remember(url, follow) { if (!follow || url == null) null else CoverPaletteLoader.known(url)?.let(::coverCardTint) }
    val tint by produceState(known, url, follow) {
        value = known
        if (!follow || url == null || known != null) return@produceState
        if (settle > 0L) kotlinx.coroutines.delay(settle)
        value = CoverPaletteLoader.load(context, url, dark = true)?.let(::coverCardTint)
    }
    return tint
}

/** What a card is filled with when no cover is followed, and for a grey cover: a neutral charcoal (the grey branch of [vivid]). */
const val NEUTRAL_CARD_SEED: Int = 0xFF808080.toInt()

/**
 * The card of a cover's [palette]: [vivid] of its seed, the one source of the card's fill and of the page's wash
 * (`cosmoAmbientGround`). A grey cover (black and white, plain white: its palette is the fallback, and its seed the brand apricot)
 * gets the neutral charcoal instead of an apricot brown that is in no part of the picture.
 */
fun coverCardTint(palette: com.cosmotune.theme.CoverColors): CoverTint = vivid(if (palette.isFallback) NEUTRAL_CARD_SEED else palette.seed)

/**
 * The cover's own hue made into a card: saturated and deep enough for light ink to read on it (a near-grey cover stays a quiet
 * charcoal), and the ink a pale tint of the same hue.
 */
fun vivid(argb: Int): CoverTint {
    val c = Color(argb)
    val max = maxOf(c.red, c.green, c.blue)
    val min = minOf(c.red, c.green, c.blue)
    val d = max - min
    val s = if (max == 0f) 0f else d / max
    var h = when {
        d == 0f -> 0f
        max == c.red -> 60f * (((c.green - c.blue) / d) % 6f)
        max == c.green -> 60f * (((c.blue - c.red) / d) + 2f)
        else -> 60f * (((c.red - c.green) / d) + 4f)
    }
    if (h < 0f) h += 360f
    return if (s < 0.14f) CoverTint(Color.hsv(h, s, 0.27f), Color.hsv(h, 0.03f, 0.97f))
    else CoverTint(Color.hsv(h, s.coerceIn(0.58f, 0.86f), 0.40f), Color.hsv(h, 0.10f, 0.99f))
}

/** Deep colours a card wears until its cover's colour is known, picked by the item so a row is not a run of grey. */
val STAND_INS = listOf(0xFF5E2A1C, 0xFF1C4C49, 0xFF2E2758, 0xFF4E3C12, 0xFF44203F, 0xFF1D3656, 0xFF3F4A16).map { Color(it) }

/** The fill and ink of a card for [url]: the stand-in for [key] first, then the cover's colour fading in. */
@Composable
fun coverFill(url: String?, key: String): Pair<Color, Color> {
    val tint = rememberCoverTint(url)
    val fill by animateColorAsState(tint?.fill ?: STAND_INS[Math.floorMod(key.hashCode(), STAND_INS.size)], tween(450), label = "fill")
    return fill to (tint?.ink ?: CARD_INK)
}

// ---- the shapes -----------------------------------------------------------------------------------------------------------------

/** A rounded card with a round bite out of its bottom-end corner: the bite's centre is [inset] in from both edges. */
class BiteShape(private val corner: Dp, private val bite: Dp, private val inset: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = with(density) {
        val card = Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero, size), CornerRadius(corner.toPx()))) }
        val x = if (layoutDirection == LayoutDirection.Ltr) size.width - inset.toPx() else inset.toPx()
        val hole = Path().apply { addOval(Rect(Offset(x, size.height - inset.toPx()), bite.toPx())) }
        Outline.Generic(Path.combine(PathOperation.Difference, card, hole))
    }
}

val HeroBite = BiteShape(corner = 34.dp, bite = 41.dp, inset = 46.dp)

@Composable
fun Disc(url: String?, size: Dp, modifier: Modifier = Modifier) {
    CoverImage(url = url, size = size, radius = size / 2, modifier = modifier, shadow = false)
}

/**
 * The orbit round a disc: a faint track, the part already played, and a moon at the current second. With no position to show
 * (a song that is not the playing one) a playing disc's moon circles slowly instead; a paused one shows the track alone.
 */
@Composable
fun OrbitRing(size: Dp, color: Color, progress: (() -> Float?)?, spinning: Boolean, modifier: Modifier = Modifier, stroke: Dp = 2.dp, moon: Dp = 5.dp, moonColor: Color = color) {
    val spin = if (progress == null && spinning) {
        rememberInfiniteTransition(label = "orbit").animateFloat(0f, 1f, infiniteRepeatable(tween(14_000, easing = LinearEasing)), label = "moon")
    } else null
    Canvas(modifier.size(size)) {
        val s = stroke.toPx()
        val r = this.size.minDimension / 2 - moon.toPx()
        drawCircle(color.copy(alpha = 0.24f), r, style = Stroke(s))
        val p = progress?.invoke()?.coerceIn(0f, 1f)
        if (p != null && p > 0f) {
            drawArc(color, -90f, 360f * p, false, topLeft = center - Offset(r, r), size = Size(r * 2, r * 2), style = Stroke(s * 1.25f, cap = StrokeCap.Round))
        }
        val at = p ?: spin?.value
        if (at != null) {
            val a = Math.toRadians(360.0 * at - 90.0)
            drawCircle(moonColor, moon.toPx(), center + Offset((r * cos(a)).toFloat(), (r * sin(a)).toFloat()))
        }
    }
}


internal fun Color.compositeOver(under: Color): Color {
    val a = alpha
    return Color(red * a + under.red * (1 - a), green * a + under.green * (1 - a), blue * a + under.blue * (1 - a), 1f)
}

fun clock(ms: Long): String { val s = ms / 1000; return "%d:%02d".format(s / 60, s % 60) }

@Composable
/**
 * A chip: 40 dp, ink at 8 %; [selected] makes it solid ink with ground-coloured text (a tab that is showing). [leading] is
 * optional (null: the title alone, padded evenly); [count] follows the title in the mono face, and [trailing] goes after that.
 */
fun OrbitChip(
    title: String,
    fonts: OrbitFonts,
    look: OrbitLook,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    /** A count after the title in the mono face ("Songs 20"); left out when null. */
    count: Int? = null,
    trailing: (@Composable () -> Unit)? = null,
    leading: (@Composable () -> Unit)?,
) {
    val text = if (selected) look.ground else look.ink
    Row(
        modifier.height(40.dp).clip(CircleShape).background(if (selected) look.ink else look.chip).clickable(onClick = onClick)
            .padding(start = if (leading != null) 8.dp else 16.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides text) { leading() }
            }
            Spacer(Modifier.width(8.dp))
        }
        Text(title, style = fonts.chip, color = text, maxLines = 1)
        if (count != null) {
            Spacer(Modifier.width(6.dp))
            OrbitCount(count, fonts, text.copy(alpha = 0.62f))
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

/** A count beside a tab's or a chip's name: the mono face at 11.5 sp ("20", "1.2K" for more than 9 999). */
@Composable
fun OrbitCount(count: Int, fonts: OrbitFonts, color: Color, modifier: Modifier = Modifier) {
    Text(orbitCountText(count), style = fonts.label, color = color, maxLines = 1, modifier = modifier)
}

/** A count as a tab or a chip shows it: as it is up to 9 999, then in thousands ("12K"). */
fun orbitCountText(count: Int): String = if (count < 10_000) "$count" else "${count / 1000}K"

// ---- the room -------------------------------------------------------------------------------------------------------------------

/**
 * The room as one 56 dp line (the Music board's 1): the room's colour, the people mark in a round 40 dp tile, "Listen together" over
 * "Start a room or join a friend's" (or, in a room, "Your room" over how many are listening), and Start (Open) as a pill at its end.
 * A tap anywhere opens the room.
 */
@Composable
internal fun OrbitRoomLine(room: RoomLauncher, fonts: OrbitFonts, modifier: Modifier) {
    val live = room.inRoom
    val tone = roomCardColors(orbitLook())
    Row(
        modifier.height(56.dp).clip(CircleShape).background(tone.fill).clickable(onClickLabel = if (live) "Open room" else "Start a room") { room.openRoom() }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(tone.ink.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Icon(com.cosmotune.ui.components.CosmoIcons.Together, contentDescription = null, tint = tone.ink, modifier = Modifier.size(20.dp))
            if (live) Box(Modifier.align(Alignment.TopEnd).size(10.dp).clip(CircleShape).background(tone.live))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(if (live) "Your room" else "Listen together", style = fonts.title, color = tone.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (live) "${room.memberCount} listening with you" else "Start a room or join a friend's",
                style = fonts.body.copy(fontSize = 12.5.sp, fontWeight = FontWeight(600)), color = tone.dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Box(Modifier.height(40.dp).clip(CircleShape).background(tone.ink).padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
            Text(if (live) "Open" else "Start", style = fonts.chip.copy(fontWeight = FontWeight(800)), color = tone.fill)
        }
    }
}

// ---- sections -------------------------------------------------------------------------------------------------------------------

@Composable
fun OrbitSectionHeader(title: String, subtitle: String, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier) {
    Column(modifier.fillMaxWidth()) {
        Text(title, style = fonts.section, color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) Text(subtitle, style = fonts.body, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
}

/** [this] as a small label says it: as written, its first letter a capital. Labels are words, never all capitals. */
fun String.asLabel(): String = replaceFirstChar { it.uppercase() }
