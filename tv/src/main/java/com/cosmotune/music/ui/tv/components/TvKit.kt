/*
 * Source: FORK.md companion source record TV-0012
 * Adaptations recorded in tv/UPSTREAM_IMPORT.json; authors credited in NOTICE.md.
 */
package com.cosmotune.music.ui.tv.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected as isSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.cosmotune.music.ui.screens.factsWithCommas
import com.cosmotune.music.data.model.MoodGenre
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.artworkAt
import com.cosmotune.ui.orbit.vivid
import com.cosmotune.music.ui.tv.theme.TvDimensions
import com.cosmotune.music.ui.tv.theme.TvGlass
import com.cosmotune.music.ui.tv.theme.TvType
import com.cosmotune.ui.orbit.OrbitRing
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.ui.orbit.drawCardLight
import androidx.compose.ui.graphics.Brush

// ─────────────────────────────────────────────────────────────────────────────
// Focus
// ─────────────────────────────────────────────────────────────────────────────

private val LiftSpring = spring<Float>(dampingRatio = 0.72f, stiffness = 420f)
private val LiftDpSpring = spring<Dp>(dampingRatio = 1f, stiffness = 420f)

/**
 * Orbit focus on the TV: the thick white ring a little outside the focused
 * element ([drawFocusRing]), and a slight growth. Ring and content scale on one
 * outer layer; the content is clipped to [shape] on an inner one. Everything is
 * read in the draw phase, so focus moves cost no recomposition beneath this.
 */
@Composable
fun Modifier.tvLift(
    interactionSource: MutableInteractionSource,
    shape: Shape,
    focusedScale: Float = 1.04f,
    ringGap: Dp = RingGap,
    /** The focused piece's own light, spilling past its edges; none by default. */
    light: Color = Color.Transparent,
): Modifier {
    val focused by interactionSource.collectIsFocusedAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val chrome = LocalTvChrome.current
    val requester = remember { FocusRequester() }
    LaunchedEffect(focused) { if (focused) chrome.lastFocused = requester }
    val scale = animateFloatAsState(
        targetValue = when {
            pressed -> 1f + (focusedScale - 1f) * 0.35f
            focused -> focusedScale
            else -> 1f
        },
        animationSpec = LiftSpring,
        label = "tvLiftScale",
    )
    val ring = animateFloatAsState(if (focused) 1f else 0f, tween(120), label = "tvLiftRing")
    return this
        .focusRequester(requester)
        .zIndex(if (focused) 1f else 0f)
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        }
        .drawBehind {
            drawCardLight(light, ring.value)
            drawFocusRing(shape, ring.value, ringGap)
        }
        .graphicsLayer {
            this.shape = shape
            clip = true
        }
}

/** Click (and optional long-press) with no ripple; on TV this is also the focus target. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.tvClick(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = combinedClickable(
    interactionSource = interactionSource,
    indication = null,
    enabled = enabled,
    onLongClick = onLongClick,
    onClick = onClick,
)

/**
 * Fills the layer behind the content with the resting colour, or the white platter
 * while focused. The colour animates in the draw phase only.
 */
@Composable
fun Modifier.tvPlatter(
    interactionSource: MutableInteractionSource,
    resting: Color,
    focused: Color = TvGlass.Platter,
): Modifier {
    val isFocused by interactionSource.collectIsFocusedAsState()
    val color = animateColorAsState(
        targetValue = if (isFocused) focused else resting,
        animationSpec = tween(140),
        label = "tvPlatter",
    )
    return drawBehind { drawRect(color.value) }
}

/** Puts focus here once, when this first enters composition. */
@Composable
fun Modifier.tvInitialFocus(enabled: Boolean = true): Modifier {
    if (!enabled) return this
    val requester = remember { FocusRequester() }
    LaunchedEffect(requester) { runCatching { requester.requestFocus() } }
    return focusRequester(requester)
}

// ─────────────────────────────────────────────────────────────────────────────
// Chrome: the floating tab bar hides once content scrolls under it
// ─────────────────────────────────────────────────────────────────────────────

@Stable
class TvChrome {
    /** The visible screen has scrolled away from its top; the tab bar steps aside. */
    var contentScrolled by mutableStateOf(false)

    /** Bumped by Back from inside content: the screen scrolls home before the bar takes focus. */
    var scrollToTopRequests by mutableIntStateOf(0)

    /**
     * Bumped whenever a page comes back into view (a pushed page popped), so
     * every live page re-reports its scroll state rather than leaving the last
     * report — the popped page's — standing.
     */
    var epoch by mutableIntStateOf(0)

    /** Whatever lifted element last had focus — read when a page is pushed, so Back can return to it. */
    var lastFocused: FocusRequester? = null

    /** Focus is in the page rather than the chips at the top: the shelves it is not in step back ([TvShelf]). */
    var pageFocused by mutableStateOf(false)
}

val LocalTvChrome = staticCompositionLocalOf { TvChrome() }

@Composable
fun TvChromeScrollEffect(state: LazyListState) {
    val chrome = LocalTvChrome.current
    val scrolled by remember(state) {
        derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 32 }
    }
    LaunchedEffect(scrolled, chrome.epoch) { chrome.contentScrolled = scrolled }
    val seen = remember { chrome.scrollToTopRequests }
    val requests = chrome.scrollToTopRequests
    LaunchedEffect(requests) { if (requests != seen) state.animateScrollToItem(0) }
}

@Composable
fun TvChromeScrollEffect(state: LazyGridState) {
    val chrome = LocalTvChrome.current
    val scrolled by remember(state) {
        derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 32 }
    }
    LaunchedEffect(scrolled, chrome.epoch) { chrome.contentScrolled = scrolled }
    val seen = remember { chrome.scrollToTopRequests }
    val requests = chrome.scrollToTopRequests
    LaunchedEffect(requests) { if (requests != seen) state.animateScrollToItem(0) }
}

/** For screens that never scroll under the bar (two-pane Library, Settings). */
@Composable
fun TvChromePinned() {
    val chrome = LocalTvChrome.current
    LaunchedEffect(chrome.epoch) { chrome.contentScrolled = false }
}

// ─────────────────────────────────────────────────────────────────────────────
// Scrolling: where a focused card is brought to
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Rows scroll themselves ([TvRow]); this keeps Compose's focus-driven scrolling
 * out of their horizontal axis. Requests still travel on to the feed above.
 */
@OptIn(ExperimentalFoundationApi::class)
private object TvRowNoScrollSpec : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/**
 * A feed's vertical scroll: the focused shelf is brought to one fixed line —
 * where the first shelf's cards rest — so the shelf in focus, captions and all,
 * is always wholly on screen, and every shelf stops in the same place.
 */
@OptIn(ExperimentalFoundationApi::class)
private class TvFeedScrollSpec(private val anchor: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float =
        offset - anchor
}

/** Room above a row's cards: the focus ring (its gap, its width and the lift) clears the shelf title above it. */
internal val RowTop = 17.dp

/**
 * A horizontal row of cards that scrolls by whole cards. It keeps its own index
 * of the first card in view and moves it only when focus passes an edge, then
 * scrolls that card to the leading padding with [LazyListState.animateScrollToItem]
 * — so the first card in view always rests exactly on the margin, and a quick
 * run of presses retargets one animation instead of stranding several.
 *
 * Compose's own bring-into-view isn't used for this axis: driven by focus, it
 * was abandoned part-way when presses came quickly, leaving rows off the grid.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun <T> TvRow(
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    leading: Dp = TvDimensions.SafeMarginHorizontal,
    trailing: Dp = TvDimensions.SafeMarginHorizontal,
    spacing: Dp = TvDimensions.CardSpacing,
    top: Dp = RowTop,
    bottom: Dp = 14.dp,
    contentType: (T) -> Any? = { null },
    itemContent: @Composable (index: Int, item: T) -> Unit,
) {
    val state = rememberLazyListState()
    var first by remember { mutableIntStateOf(state.firstVisibleItemIndex) }
    var focused by remember { mutableIntStateOf(-1) }
    // Entering the row from above or below lands on its first card in view —
    // the one on the margin — never on whichever card happened to be nearest.
    val entry = remember { FocusRequester() }
    val density = LocalDensity.current

    LaunchedEffect(focused) {
        if (focused < 0) return@LaunchedEffect
        val info = state.layoutInfo
        val itemSize = info.visibleItemsInfo.firstOrNull()?.size ?: return@LaunchedEffect
        val (lead, trail, gap) = with(density) { Triple(leading.toPx(), trailing.toPx(), spacing.toPx()) }
        val slots = ((info.viewportSize.width - lead - trail + gap) / (itemSize + gap)).toInt().coerceAtLeast(1)
        val next = when {
            focused < first -> focused
            focused > first + slots - 1 -> focused - slots + 1
            else -> first
        }
        if (next != first || state.firstVisibleItemIndex != next || state.firstVisibleItemScrollOffset != 0) {
            first = next
            state.animateScrollToItem(next)
        }
    }

    CompositionLocalProvider(LocalBringIntoViewSpec provides TvRowNoScrollSpec) {
        LazyRow(
            state = state,
            contentPadding = PaddingValues(start = leading, end = trailing, top = top, bottom = bottom),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            modifier = modifier
                .fillMaxWidth()
                .focusProperties { onEnter = { runCatching { entry.requestFocus() } } }
                .focusGroup(),
        ) {
            itemsIndexed(items = items, key = { _, item -> key(item) }, contentType = { _, item -> contentType(item) }) { index, item ->
                Box(
                    modifier = Modifier
                        .then(if (index == first) Modifier.focusRequester(entry) else Modifier)
                        .onFocusChanged { if (it.hasFocus) focused = index },
                ) {
                    itemContent(index, item)
                }
            }
        }
    }
}

/**
 * A page that isn't all shelves (an artist page: a hero, then sections): a
 * focused element is scrolled only far enough to sit inside [top] and [bottom]
 * margins — enough below it for a lockup's caption. Always the remaining
 * distance to that edge, so it gives the same answer every frame of the scroll.
 */
@OptIn(ExperimentalFoundationApi::class)
private class TvComfortScrollSpec(private val top: Float, private val bottom: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val end = containerSize - bottom
        return when {
            offset < top -> offset - top
            offset + size > end -> (offset + size - end).coerceAtMost(offset - top)
            else -> 0f
        }
    }
}

/** Scrolls a focused element in [content] just inside [top] / [bottom]; see [TvComfortScrollSpec]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProvideTvComfortScrolling(top: Dp, bottom: Dp, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val spec = remember(density, top, bottom) {
        with(density) { TvComfortScrollSpec(top.toPx(), bottom.toPx()) }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/** Brings a focused shelf in [content] to [anchor] from the top; see [TvFeedScrollSpec]. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProvideTvFeedScrolling(anchor: Dp, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val spec = remember(density, anchor) { TvFeedScrollSpec(with(density) { anchor.toPx() }) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

// ─────────────────────────────────────────────────────────────────────────────
// Artwork & lockups
// ─────────────────────────────────────────────────────────────────────────────

/** Artwork at a size worth showing on a 10-foot screen, with a quiet glyph until it loads. */
@Composable
fun TvArtwork(
    url: String?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    px: Int = 544,
    glyph: ImageVector = Icons.Rounded.MusicNote,
) {
    val model = remember(url, px) { url.artworkAt(px) ?: url }
    // The glyph stands in only until the picture arrives: a logo with clear parts would otherwise show the note through it.
    var loaded by remember(model) { mutableStateOf(false) }
    Box(
        modifier = modifier
            .clip(shape)
            .background(TvGlass.Placeholder),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) {
            Icon(
                imageVector = glyph,
                contentDescription = null,
                tint = TvGlass.Ink.copy(alpha = 0.22f),
                modifier = Modifier.fillMaxSize(0.34f),
            )
        }
        if (!model.isNullOrBlank()) {
            AsyncImage(
                model = model,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onSuccess = { loaded = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * A cover with its caption below; an artist ([circle]) is a disc. In focus the
 * cover grows, with a white edge and the light of its own colour, and the caption
 * brightens and steps down out of its way. [now] is the playing item: it wears the
 * moving bars.
 */
@Composable
fun TvLockup(
    title: String,
    subtitle: String?,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 128.dp,
    circle: Boolean = false,
    aspectRatio: Float = 1f,
    now: Boolean = false,
    progress: Float? = null,
    onLongClick: (() -> Unit)? = null,
    overlay: (@Composable BoxScope.() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val shape = if (circle) CircleShape else RoundedCornerShape(14.dp)
    val captionDrop = animateDpAsState(if (focused) 9.dp else 0.dp, LiftDpSpring, label = "captionDrop")

    Column(
        // Dp.Unspecified fills the cell it's given — a grid column rather than a shelf slot.
        modifier = modifier.then(if (width != Dp.Unspecified) Modifier.width(width) else Modifier.fillMaxWidth()),
        horizontalAlignment = if (circle) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        Box(modifier = Modifier.fillMaxWidth().aspectRatio(aspectRatio)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .tvLift(interaction, shape, focusedScale = 1.08f, ringGap = 0.dp, light = if (focused) coverFill(artworkUrl, title).first else Color.Transparent)
                    .semantics {
                        contentDescription = listOfNotNull(title, subtitle?.takeIf(String::isNotBlank)).joinToString(", ")
                        if (now) isSelected = true
                    }
                    .tvClick(interaction, onLongClick = onLongClick, onClick = onClick),
            ) {
                TvArtwork(
                    url = artworkUrl,
                    shape = shape,
                    modifier = Modifier.fillMaxSize(),
                )
                if (now) Box(Modifier.align(Alignment.BottomStart).padding(8.dp).size(30.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                    TvMiniEqualizer(isPlaying = true, barColor = TvGlass.Peach)
                }
                overlay?.invoke(this)
                if (progress != null) TvPlaybackLine({ progress }, Modifier.align(Alignment.BottomCenter).fillMaxWidth())
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationY = captionDrop.value.toPx() }
                .padding(top = 10.dp),
            horizontalAlignment = if (circle) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Text(
                text = title,
                style = TvType.CardTitle,
                color = if (now) TvGlass.Peach else if (focused) TvGlass.TextPrimary else TvGlass.TextPrimary.copy(alpha = 0.88f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (circle) TextAlign.Center else TextAlign.Start,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle.factsWithCommas(),
                    style = TvType.Caption,
                    color = TvGlass.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (circle) TextAlign.Center else TextAlign.Start,
                )
            }
        }
    }
}

/** A shelf heading, aligned to the safe margin. */
@Composable
fun TvShelfTitle(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = TvDimensions.SafeMarginHorizontal),
        verticalAlignment = Alignment.Bottom,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = TvType.Section,
                color = TvGlass.TextPrimary,
                modifier = Modifier.semantics { heading() },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle.factsWithCommas(),
                    style = TvType.Callout,
                    color = TvGlass.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        trailing?.invoke(this)
    }
}

/**
 * A titled horizontal shelf. Rows run edge to edge — the first card starts at the
 * safe margin and the rest bleed off the right edge — with room above and below
 * for the focus ring. One row is in focus at a time: while focus is in a page,
 * the shelves it is not in step back.
 */
@Composable
fun <T> TvShelf(
    title: String,
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    spacing: Dp = TvDimensions.CardSpacing,
    contentType: (T) -> Any? = { null },
    trailing: (@Composable RowScope.() -> Unit)? = null,
    itemContent: @Composable (T) -> Unit,
) {
    val chrome = LocalTvChrome.current
    var focused by remember { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (focused || !chrome.pageFocused) 1f else 0.85f, tween(220), label = "shelfFocus")
    Column(
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.hasFocus }
            .graphicsLayer { this.alpha = alpha },
    ) {
        TvShelfTitle(title = title, subtitle = subtitle, trailing = trailing)
        TvRow(
            items = items,
            key = key,
            spacing = spacing,
            contentType = contentType,
        ) { _, item ->
            itemContent(item)
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Controls
// ─────────────────────────────────────────────────────────────────────────────

/**
 * Peach marks the active mode in the navigation bar. The selected filter is ivory.
 * Either can be selected while the remote's focus ring is elsewhere.
 */
@Composable
fun TvTabPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    leading: (@Composable () -> Unit)? = null,
    /** In a pill of its own with others: no fill while it is not chosen, and the ring close to it. */
    bare: Boolean = false,
    barePadding: Dp = 12.dp,
) {
    val focused by interactionSource.collectIsFocusedAsState()
    val active = if (bare) TvGlass.Peach.copy(alpha = 0.16f) else TvGlass.Ink
    Row(
        modifier = modifier
            .height(if (bare) 36.dp else 40.dp)
            .tvLift(interactionSource, CircleShape, focusedScale = 1f, ringGap = if (bare) 1.dp else 3.dp)
            .tvPlatter(
                interactionSource,
                resting = if (selected) active else if (bare) Color.Transparent else TvGlass.Fill,
                focused = if (selected) active else TvGlass.FillSelected,
            )
            .semantics { isSelected = selected }
            .tvClick(interactionSource, onClick = onClick)
            .padding(start = if (bare) barePadding else if (leading != null) 12.dp else 18.dp, end = if (bare) barePadding else 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading?.invoke()
        Text(
            text = label,
            style = TvType.Tab,
            color = when {
                selected && bare -> TvGlass.Peach
                selected -> TvGlass.OnPlatter
                focused -> TvGlass.TextPrimary
                else -> TvGlass.TextPrimary.copy(alpha = 0.86f)
            },
            maxLines = 1,
        )
    }
}

/** A round chip with a glyph, for Now Playing and Settings at the end of the chips. */
@Composable
fun TvTabIcon(
    icon: ImageVector,
    contentDescription: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    Box(
        modifier = modifier
            .size(40.dp)
            .tvLift(interactionSource, CircleShape, focusedScale = 1f, ringGap = 3.dp)
            .tvPlatter(
                interactionSource,
                resting = if (selected) TvGlass.Ink else TvGlass.Fill,
                focused = if (selected) TvGlass.Ink else TvGlass.FillSelected,
            )
            .semantics { isSelected = selected }
            .tvClick(interactionSource, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (selected) TvGlass.OnPlatter else TvGlass.TextPrimary,
            modifier = Modifier.size(19.dp),
        )
    }
}

/** A run of [TvTabPill]s, for filters and two-or-three-way choices. */
@Composable
fun TvSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, label ->
            TvTabPill(
                label = label,
                selected = index == selectedIndex,
                onClick = { onSelect(index) },
            )
        }
    }
}

/** A row's fill while it has focus: a step up from [TvGlass.Row], the ring doing the rest. */
private val RowFocused = TvGlass.Ink.copy(alpha = 0.13f)

/**
 * An Orbit row, as in Settings and in action menus (rule 8): radius 22, ink at
 * 5 %, the title on the left, the current value or a glyph on the right. Focus
 * brightens it and puts the white ring round it.
 */
@Composable
fun TvListRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    value: String? = null,
    subtitle: String? = null,
    leadingIcon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    destructive: Boolean = false,
    enabled: Boolean = true,
    resting: Color = TvGlass.Row,
    onFocused: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    if (onFocused != null) {
        LaunchedEffect(focused) { if (focused) onFocused() }
    }
    val titleColor = when {
        !enabled -> TvGlass.TextTertiary
        destructive -> TvGlass.Destructive
        else -> TvGlass.TextPrimary
    }
    val secondaryColor = TvGlass.TextSecondary

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .tvLift(interaction, RoundedCornerShape(22.dp), focusedScale = 1.01f)
            .tvPlatter(interaction, resting = resting, focused = RowFocused)
            .tvClick(interaction, enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (leadingIcon != null) {
            Box(
                modifier = Modifier.size(32.dp).clip(CircleShape).background(TvGlass.Fill),
                contentAlignment = Alignment.Center,
            ) {
                Icon(imageVector = leadingIcon, contentDescription = null, tint = titleColor, modifier = Modifier.size(17.dp))
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = TvType.Body,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle.factsWithCommas(),
                    style = TvType.Caption,
                    color = secondaryColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!value.isNullOrBlank()) {
            Text(
                text = value,
                style = TvType.Callout,
                color = secondaryColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (trailingIcon != null) {
            Icon(
                imageVector = trailingIcon,
                contentDescription = null,
                tint = secondaryColor,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** A group's heading above a run of [TvListRow]s. */
@Composable
fun TvListHeader(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        style = TvType.Label,
        color = TvGlass.TextSecondary,
        modifier = modifier.padding(start = 18.dp, top = 16.dp, bottom = 8.dp),
    )
}

/**
 * The Orbit song row (rule 8) for an album, playlist or library list: a disc (or
 * the track number) at the start, title over artist, the length at the end. The
 * playing song has the peach wash, a peach title and the orbit round its disc.
 * Long-press opens the song's actions.
 */
@Composable
fun TvSongRow(
    song: Song,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    number: Int? = null,
    isCurrent: Boolean = false,
    isPlaying: Boolean = false,
    showArtwork: Boolean = number == null,
    queueOrigin: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val wash = if (isCurrent) Brush.horizontalGradient(listOf(TvGlass.Peach.copy(alpha = 0.26f), TvGlass.Row)) else null

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(if (showArtwork) 60.dp else 52.dp)
            .tvLift(interaction, RoundedCornerShape(22.dp), focusedScale = 1.01f)
            .tvPlatter(interaction, resting = if (wash != null) Color.Transparent else TvGlass.Row, focused = RowFocused)
            .then(if (wash != null) Modifier.background(wash) else Modifier)
            .tvClick(interaction, onLongClick = onLongClick, onClick = onClick)
            .padding(start = 8.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (showArtwork) {
            Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                TvArtwork(url = song.thumbnailUrl, px = 160, shape = CircleShape, modifier = Modifier.size(40.dp))
                if (isCurrent) OrbitRing(48.dp, TvGlass.Peach, progress = null, spinning = isPlaying, stroke = 1.5.dp, moon = 3.dp)
            }
        } else {
            Box(modifier = Modifier.width(30.dp), contentAlignment = Alignment.Center) {
                if (isCurrent) {
                    TvMiniEqualizer(isPlaying = isPlaying, barColor = TvGlass.Peach)
                } else if (number != null) {
                    Text(text = number.toString(), style = TvType.Label, color = TvGlass.TextSecondary)
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = song.title,
                style = TvType.Body,
                color = if (isCurrent) TvGlass.Peach else TvGlass.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (song.artist.isNotBlank()) {
                Text(
                    text = song.artist,
                    style = TvType.Caption,
                    color = TvGlass.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val label = queueOrigin ?: song.durationText
        if (!label.isNullOrBlank()) {
            val added = queueOrigin != null && song.queueTier == com.cosmotune.music.data.model.QueueTier.USER_QUEUE
            Text(text = label, style = TvType.Label, color = if (added) TvGlass.Peach else TvGlass.TextSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 130.dp))
        }
    }
}

/** A mood tile's width over its height; its picture is a disc, most of the tile high, leaving by the bottom-end corner. */
const val MOOD_CARD_ASPECT = 2f

/**
 * A mood or genre as the phone's tile draws it: the deep form of YouTube's colour with the name on it, and the category's picture as a
 * disc leaving by the corner, clear of the name. Lifted on focus.
 */
@Composable
fun TvMoodCard(
    item: MoodGenre,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    val tint = remember(item.stripeColor, item.title) { vivid((item.stripeColor ?: item.title.hashCode().toLong()).toInt()) }
    val shape = RoundedCornerShape(20.dp)
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier
            .aspectRatio(MOOD_CARD_ASPECT)
            .tvLift(interaction, shape, focusedScale = 1.04f)
            .clip(shape)
            .background(tint.fill)
            .tvClick(interaction, onClick = onClick),
    ) {
        val disc = maxHeight * 0.72f
        val off = disc * 0.18f
        val place = Modifier.align(Alignment.BottomEnd).offset(x = off, y = off).size(disc).clip(CircleShape)
        if (item.thumbnailUrl != null) AsyncImage(model = item.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = place)
        else Box(place.background(tint.ink.copy(alpha = 0.16f)))
        Text(
            text = item.title,
            style = TvType.Body.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
            color = tint.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 14.dp).width(maxWidth * 0.6f),
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Status
// ─────────────────────────────────────────────────────────────────────────────

/** The tvOS activity indicator: eight spokes with a travelling bright head. */
@Composable
fun TvActivityIndicator(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    color: Color = TvGlass.Ink,
) {
    val transition = rememberInfiniteTransition(label = "tvSpinner")
    val step = transition.animateFloat(
        initialValue = 0f,
        targetValue = 8f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 840, easing = LinearEasing)),
        label = "tvSpinnerStep",
    )
    Canvas(modifier = modifier.size(size)) {
        val head = step.value
        val radius = this.size.minDimension / 2f
        val stroke = radius * 0.2f
        for (i in 0 until 8) {
            val distance = (head - i + 8f) % 8f
            val fade = minOf(distance * 0.1f, (8f - distance) * 0.7f)
            rotate(degrees = i * 45f) {
                drawLine(
                    color = color.copy(alpha = 1f - fade),
                    start = Offset(center.x, center.y - radius * 0.46f),
                    end = Offset(center.x, center.y - radius * 0.94f),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/** Resting placeholders for a shelf that hasn't loaded. Static, so they cost nothing to draw. */
@Composable
fun TvShelfPlaceholder(
    modifier: Modifier = Modifier,
    count: Int = 6,
    width: Dp = 128.dp,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .padding(horizontal = TvDimensions.SafeMarginHorizontal)
                .size(width = 160.dp, height = 18.dp)
                .clip(CircleShape)
                .background(TvGlass.Row),
        )
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            modifier = Modifier.padding(horizontal = TvDimensions.SafeMarginHorizontal),
            horizontalArrangement = Arrangement.spacedBy(TvDimensions.CardSpacing),
        ) {
            repeat(count) {
                Box(
                    modifier = Modifier
                        .width(width)
                        .aspectRatio(1f)
                        .clip(CircleShape)
                        .background(TvGlass.Row),
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// Text entry
// ─────────────────────────────────────────────────────────────────────────────

/**
 * The text field: an Orbit pill at ink 8 % that turns to solid ink, ground text
 * on it, with the white ring while focused. Typing goes through the system's TV
 * keyboard.
 */
@Composable
fun TvTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    imeAction: androidx.compose.ui.text.input.ImeAction = androidx.compose.ui.text.input.ImeAction.Done,
    capitalization: androidx.compose.ui.text.input.KeyboardCapitalization =
        androidx.compose.ui.text.input.KeyboardCapitalization.Sentences,
    onImeAction: () -> Unit = {},
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    val textColor = if (focused) TvGlass.OnPlatter else TvGlass.TextPrimary
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    // Walking past the field with the D-pad does not open the keyboard over the page: focus arriving closes it again, and
    // Select (or a key typed) is what opens it.
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(focused, editing) {
        if (focused && !editing) {
            repeat(3) { kotlinx.coroutines.delay(60); keyboard?.hide() }
        }
        if (!focused) editing = false
    }
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        interactionSource = interaction,
        textStyle = TvType.Body.copy(fontSize = 14.sp, color = textColor),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(textColor),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            capitalization = capitalization,
            autoCorrectEnabled = false,
            imeAction = imeAction,
        ),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onAny = { onImeAction() }),
        modifier = modifier
            // One line, so Up and Down have nothing to do inside the field: they
            // always move focus. Compose only lets them out for key events from a
            // D-pad device; a keyboard's arrows (BlueStacks, a USB keyboard, some
            // phone remotes) were kept as cursor moves and left focus stuck here.
            .onPreviewKeyEvent { event ->
                if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.nativeKeyEvent.keyCode) {
                    android.view.KeyEvent.KEYCODE_DPAD_UP -> {
                        focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Up); true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_DOWN -> {
                        focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Down); true
                    }
                    android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> {
                        if (editing) false else { editing = true; keyboard?.show(); true }
                    }
                    else -> false
                }
            }
            .fillMaxWidth()
            .height(46.dp)
            .tvLift(interaction, CircleShape, focusedScale = 1.01f, ringGap = 3.dp)
            .tvPlatter(interaction, resting = TvGlass.Fill),
        decorationBox = { inner ->
            Row(
                modifier = Modifier.padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (leadingIcon != null) {
                    Icon(
                        imageVector = leadingIcon,
                        contentDescription = null,
                        tint = if (focused) TvGlass.OnPlatterSecondary else TvGlass.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = TvType.Body.copy(fontSize = 14.sp),
                            color = if (focused) TvGlass.OnPlatterSecondary else TvGlass.TextTertiary,
                            maxLines = 1,
                        )
                    }
                    inner()
                }
            }
        },
    )
}
