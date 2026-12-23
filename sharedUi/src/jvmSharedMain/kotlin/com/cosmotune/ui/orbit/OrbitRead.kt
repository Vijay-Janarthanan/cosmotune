package com.cosmotune.ui.orbit

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.theme.cosmoTopGround

/*
 * The Read and Manga pieces of the Orbit kit (Canvas repo, design/cosmotune/batch-be/board.html, section D). Books and manga are
 * tall pictures: their covers keep their shape ([WatchPicture], [WatchCard] with the "continue" moon off the corner), a title is
 * the colour card with its cover at the start and Continue in the bite, and a reader shows nothing on the page until a tap brings
 * up the slim card at its foot.
 */

/** The head of a page opened over a tab: the round back button, the mono [kind] ("Series", "Book"), then [trailing]. */
@Composable
fun OrbitBackHeader(kind: String, onBack: () -> Unit, modifier: Modifier = Modifier, backLabel: String = "Back", trailing: (@Composable RowScope.() -> Unit)? = null) {
    val fonts = orbitFonts()
    val look = orbitLook()
    Row(modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        WatchRoundButton(CosmoIcons.ChevronLeft, backLabel, look, onClick = onBack)
        OrbitLabel(kind, fonts, look.dim, Modifier.weight(1f))
        if (trailing != null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = trailing)
    }
}

/**
 * The boards' top wash as a brush: [color] at [darkAlpha] (dark) or [lightAlpha] (light) at the top, [tail] of that at 35 %, gone
 * by three quarters. Read's and Manga's pages, Watch's pages and the room each use it at their own strength.
 */
fun orbitWash(color: Color, look: OrbitLook, darkAlpha: Float = 0.5f, lightAlpha: Float = 0.2f, tail: Float = 0.3f, endY: Float = Float.POSITIVE_INFINITY): Brush {
    val a = if (look.dark) darkAlpha else lightAlpha
    return Brush.verticalGradient(0f to color.copy(alpha = a), 0.35f to color.copy(alpha = a * tail), 0.75f to Color.Transparent, endY = endY)
}

/** The wash of the page on screen, for the band behind the clock ([OrbitStatusBarScrim]). A page gives back only its own claim. */
object TintUnderStatusBar {
    private var owner by androidx.compose.runtime.mutableStateOf<Pair<Any, OrbitWashSpec>?>(null)
    val wash: OrbitWashSpec? get() = owner?.second
    fun claim(token: Any, spec: OrbitWashSpec) { owner = token to spec }
    fun release(token: Any) { if (owner?.first === token) owner = null }
}

/** The board's top wash: [color] strong at the top of the page, gone by three quarters of [height] ([orbitWash]). */
@Composable
fun OrbitPageWash(
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 560.dp,
    look: OrbitLook = orbitLook(),
    darkAlpha: Float = 0.5f,
    lightAlpha: Float = 0.2f,
    tail: Float = 0.3f,
) {
    // Inside a host that paints the wash across its whole window (the desktop's frame), the page hands it over: drawn here it
    // would start under the top bar and stop at the sidebar, a hard edge across the top of the page.
    val frame = LocalOrbitFrameWash.current
    val spec = OrbitWashSpec(color, height, darkAlpha, lightAlpha, tail)
    if (frame != null) {
        androidx.compose.runtime.DisposableEffect(frame, spec) {
            frame.value = spec
            onDispose { if (frame.value == spec) frame.value = null }
        }
        return
    }
    val token = androidx.compose.runtime.remember { Any() }
    androidx.compose.runtime.DisposableEffect(spec) {
        TintUnderStatusBar.claim(token, spec)
        onDispose { TintUnderStatusBar.release(token) }
    }
    // A page that starts under the clock (a book's, a series') would show the wash's top as a hard line there: it runs on up to the
    // window's own top. Read only while drawing, so a page that slides in does not recompose.
    val bar = androidx.compose.foundation.layout.WindowInsets.statusBars.getTop(androidx.compose.ui.platform.LocalDensity.current)
    val brush = orbitWash(color, look, darkAlpha, lightAlpha, tail)
    val top = androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    Box(modifier.fillMaxWidth().height(height).onGloballyPositioned { top.floatValue = it.positionInWindow().y }.drawBehind {
        val above = washAbove(top.floatValue, bar)
        drawRect(brush, topLeft = Offset(0f, -above), size = size.copy(height = size.height + above))
    })
}

/** How far a page's wash runs on above the page, which starts [top] down the window: as far as the window's top, and never over more than the status bar ([bar]). */
internal fun washAbove(top: Float, bar: Int): Float = if (top <= bar + 1f) top.coerceAtLeast(0f) else 0f

/** An [OrbitPageWash] as a page hands it to the window's frame. */
data class OrbitWashSpec(val color: Color, val height: Dp, val darkAlpha: Float, val lightAlpha: Float, val tail: Float)

/**
 * Where a host that frames the pages (the desktop window, with its top bar and sidebar over the same ground) takes a page's wash, to
 * paint it with [OrbitFrameWash] from the window's top behind everything; null where the page paints its own.
 */
val LocalOrbitFrameWash = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.MutableState<OrbitWashSpec?>?> { null }

/** The wash a page handed to the frame ([LocalOrbitFrameWash]), across the whole window, [above] taller for the bar over the page. */
@Composable
fun OrbitFrameWash(spec: OrbitWashSpec?, modifier: Modifier = Modifier, above: Dp = 56.dp) {
    if (spec == null) return
    val look = orbitLook()
    Box(modifier.fillMaxWidth().height(spec.height + above).background(orbitWash(spec.color, look, spec.darkAlpha, spec.lightAlpha, spec.tail)))
}

/**
 * A book's or a series' colour card (board D): flat in the cover's colour ([colourUrl] when it is an address; [key] picks the
 * stand-in), the tall [cover] at the start, the mono [label] ("MANGA · 142 CHAPTERS · ONGOING"), the [title], [line] under it
 * ("Next: Chapter 87 · The comet road"), [below] (a progress line, a note), and the card's [chips] (Library, Download). Continue
 * ([onContinue]) stands in the bite. A tap on the card is [onClick]. At compact widths the chips run under both.
 */
@Composable
fun OrbitCoverTitleCard(
    cover: Any?,
    colourUrl: String?,
    key: String,
    label: String,
    title: String,
    line: String?,
    onContinue: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    cardModifier: Modifier = Modifier,
    scrollChips: Boolean = true,
    square: Boolean = false,
    corner: (@Composable () -> Unit)? = null,
    below: @Composable ColumnScope.(OrbitCardColors) -> Unit = {},
    chips: @Composable RowScope.(OrbitCardColors) -> Unit = {},
) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val (fill, ink) = coverFill(colourUrl, key)
    val colors = OrbitCardColors(fill, ink)
    BoxWithConstraints(modifier) {
        val scale = LocalDensity.current.fontScale
        val wide = maxWidth >= 560.dp && maxWidth / scale >= 385.dp
        val coverWidth = if (wide) (maxWidth * .22f).coerceIn(140.dp, 174.dp)
            else (maxWidth * (if (scale > 1.25f) .24f else .29f)).coerceIn(68.dp, 116.dp)
        val coverHeight = if (square) coverWidth else coverWidth * 1.5f
        // Continue the sleeve colour onto the page, keeping the type on a quiet part of the card.
        val backdrop = Modifier.fillMaxWidth().drawBehind {
            val centre = Offset(coverWidth.toPx() * .5f, size.height * .55f)
            val radius = coverWidth.toPx()
            drawCircle(Brush.radialGradient(listOf(ink.copy(.14f), ink.copy(0f)), centre, radius * 1.55f), radius * 1.55f, centre)
            for (ring in listOf(.89f, 1.17f)) drawCircle(ink.copy(.075f), radius * ring, centre, style = Stroke(1.dp.toPx()))
        }
        val hasCorner = corner != null || onContinue != null
        OrbitBiteCard(fill, Modifier.fillMaxWidth(), shape = if (hasCorner) HeroBite else RoundedCornerShape(34.dp),
            onClick = onClick, cardModifier = cardModifier, bite = {
            if (corner != null) corner() else if (onContinue != null) OrbitPlayButton(false, onContinue, look, Modifier.testTag("orbit:card:continue"))
        }) {
            val words: @Composable ColumnScope.() -> Unit = {
                Text(label.asLabel(), style = fonts.label, color = ink.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    title, style = if (wide) fonts.greeting.copy(fontSize = 30.sp, lineHeight = 32.sp) else fonts.heroTitle.copy(fontSize = 22.sp, lineHeight = 24.sp),
                    color = ink, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp).semantics { heading() },
                )
                if (!line.isNullOrBlank()) Text(line, style = fonts.body, color = ink.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                below(colors)
            }
            val chipRow: @Composable (Modifier) -> Unit = { m ->
                // The chips scroll sideways rather than squeeze when a narrow card cannot hold them all.
                Row(if (scrollChips) m.horizontalScroll(rememberScrollState()) else m, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) { chips(colors) }
            }
            if (wide) {
                Row(backdrop.heightIn(min = coverHeight + 44.dp).padding(22.dp), verticalAlignment = Alignment.CenterVertically) {
                    WatchPicture(cover, key, Modifier.width(coverWidth).height(coverHeight), radius = 18.dp)
                    Column(Modifier.weight(1f).padding(start = 24.dp, top = 8.dp, end = if (hasCorner) 90.dp else 0.dp)) {
                        words()
                        chipRow(Modifier.padding(top = 22.dp))
                    }
                }
            } else {
                Column(backdrop.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        WatchPicture(cover, key, Modifier.width(coverWidth).height(coverHeight), radius = 14.dp)
                        Column(Modifier.weight(1f).padding(start = 16.dp, top = 4.dp), content = words)
                    }
                    // The bite starts 87 dp above the bottom edge. Reserve that corner before laying out progress.
                    chipRow(Modifier.padding(top = if (hasCorner) 16.dp else 12.dp, end = if (hasCorner) 76.dp else 0.dp)
                        .heightIn(min = if (hasCorner) 58.dp else 48.dp))
                }
            }
        }
    }
}

/**
 * The reader's slim card at the foot of the page (board D, the phone): flat [fill] with its [ink], the mono [label] ("CHAPTER 87 ·
 * PAGE 6 OF 22"), the page line with its moon ([progress]; a tap or drag is [onSeek]), and the card's round [buttons] (type,
 * theme, contents). [trailing] stands at the end of the label line (a back button).
 */
@Composable
fun OrbitReaderCard(
    label: String,
    progress: () -> Float,
    fill: Color,
    ink: Color,
    modifier: Modifier = Modifier,
    onSeek: ((Float) -> Unit)? = null,
    leading: (@Composable RowScope.() -> Unit)? = null,
    /** Hears the place under a drag along the line (null when it ends); see [OrbitProgressLine]. */
    onScrub: ((Float?) -> Unit)? = null,
    buttons: @Composable RowScope.() -> Unit,
) {
    val fonts = orbitFonts()
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(fill).padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (leading != null) { leading(); Spacer(Modifier.width(10.dp)) }
            Text(label.asLabel(), style = fonts.label, color = ink.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        OrbitProgressLine(progress, ink, Modifier.padding(top = 8.dp), onSeek = onSeek, moon = 5.dp, onScrub = onScrub)
        Row(Modifier.padding(top = 6.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, content = buttons)
    }
}

/** A round button on a reader's card: the card's [ink] at 12 %, or solid when [on]; 36 dp. */
@Composable
fun OrbitReaderButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, ink: Color, fill: Color, onClick: () -> Unit, modifier: Modifier = Modifier, on: Boolean = false) =
    OrbitRoundButton(icon, label, ink, onClick, modifier, size = 36.dp, on = on, onInk = fill)

/** A cover as the lead of a row: the tall picture, [width] wide, in a box the row's disc would take. */
@Composable
fun OrbitRowCover(cover: Any?, key: String, width: Dp = 34.dp) {
    WatchPicture(cover, key, Modifier.size(width, width * 1.5f), radius = 8.dp)
}

/**
 * The status bar's ground for a page that scrolls under it (Podio's tabs): the page's own ground with its tint
 * ([com.cosmotune.ui.theme.cosmoTopGround]), whole behind the clock and the icons and fading out just under them, so a title scrolling
 * up goes under it and the bar never reads as a black strip over a tinted page. Takes the status bar's height and nothing where there
 * is none (the desktop). Put it last in the page's box, aligned to the top.
 */
@Composable
fun OrbitStatusBarScrim(modifier: Modifier = Modifier) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val bar = androidx.compose.foundation.layout.WindowInsets.statusBars.getTop(density)
    if (bar <= 0) return
    val look = orbitLook()
    val over = TintUnderStatusBar.wash?.let { orbitWash(it.color, look, it.darkAlpha, it.lightAlpha, it.tail, endY = with(density) { it.height.toPx() }) }
    Box(modifier.fillMaxWidth().height(with(density) { bar.toDp() }).then(Modifier.cosmoTopGround(shown = { 1f }, over = over)))
}

/**
 * A page's opening picture as the page hands it to the window's frame: [art] draws it, and [bounds] is where the page keeps the room
 * for it, in the window, as it scrolls.
 */
class OrbitFramePicture(val art: @Composable () -> Unit) {
    var bounds by androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Rect.Zero)
        private set

    /** How far down the window the picture's room starts while the page is at its top: the bar over the page, filled by the picture. */
    internal var above = 0f
        private set

    fun at(rect: androidx.compose.ui.geometry.Rect) {
        above = maxOf(above, rect.top)
        bounds = rect
    }
}

/**
 * Where the desktop window's frame takes a page's opening picture ([OrbitFramePicture]), to draw it with [OrbitFrameArt] from the
 * window's top and from its start edge, under the top bar and the sidebar; null where the page draws its own.
 */
val LocalOrbitFramePicture = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.MutableState<OrbitFramePicture?>?> { null }

/** The picture a page handed to the frame: from the window's top and start edge to the foot and the end of the room the page keeps. */
@Composable
fun OrbitFrameArt(picture: OrbitFramePicture?, modifier: Modifier = Modifier) {
    if (picture == null) return
    var origin by remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    Box(modifier.fillMaxSize().clipToBounds().onGloballyPositioned { origin = it.positionInWindow() }) {
        Box(Modifier.layout { measurable, constraints ->
            val room = picture.bounds
            val height = (room.height + picture.above - origin.y).toInt().coerceAtLeast(0)
            val width = (room.right - origin.x).toInt().coerceIn(0, constraints.maxWidth)
            val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(width, height))
            layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(0, (room.bottom - origin.y).toInt() - height) }
        }) { picture.art() }
    }
}

/**
 * The window's bar over a page's opening picture ([LocalOrbitFramePicture]): while the picture is under it, what stands in the bar
 * draws with the dark theme's colours in both themes, as the words on the picture do.
 */
@Composable
fun OrbitOverFramePicture(content: @Composable () -> Unit) {
    val picture = LocalOrbitFramePicture.current?.value
    val bar = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.toPx() }
    val over by remember(picture, bar) { androidx.compose.runtime.derivedStateOf { picture != null && picture.bounds.bottom > bar } }
    val dark = remember {
        com.cosmotune.ui.theme.CosmoColors(com.cosmotune.ui.theme.CosmoPaletteState(com.cosmotune.theme.OnePalette.of(true), true))
    }
    val colors = if (over) dark else com.cosmotune.ui.theme.LocalCosmoColors.current
    androidx.compose.runtime.CompositionLocalProvider(com.cosmotune.ui.theme.LocalCosmoColors provides colors, content = content)
}
