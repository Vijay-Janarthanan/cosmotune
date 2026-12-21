package com.cosmotune.video.ui.home

import com.cosmotune.ui.orbit.OrbitShelfRow
import com.cosmotune.video.ui.blocks.VideoSectionHeading
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.states.CosmoShimmer
import com.cosmotune.ui.theme.CosmoSpacing
import com.cosmotune.video.design.VideoMetrics
import com.cosmotune.video.model.Kiosk
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_home_label
import com.cosmotune.video.ui.blocks.VideoChips
import com.cosmotune.video.ui.blocks.LEAD_ROWS
import com.cosmotune.video.ui.blocks.VideoShelfCard
import com.cosmotune.video.ui.blocks.uniqueKeys
import com.cosmotune.video.ui.branding.rememberChannelAvatar
import com.cosmotune.video.ui.branding.rememberVideoThumbnail
import com.cosmotune.video.ui.branding.rememberVideoTitle
import org.jetbrains.compose.resources.stringResource
import com.cosmotune.music.sharedui.resources.show_all
import androidx.compose.foundation.shape.RoundedCornerShape
import com.cosmotune.music.sharedui.resources.Res as SharedRes

/*
 * The parts Home is built of that the shared blocks do not give (plan task Y-17): the chip row (All, Shorts, the kiosks), a shelf whose
 * cards take DeArrow's title and picture, and the placeholders. The cards themselves, the chips and the sheet are the blocks of Y-13.
 */

// ---- DeArrow ---------------------------------------------------------------------------------------------------------------

/**
 * [item] with the title and the picture a card shows (DeArrow's when they are on and it has them, spec 7.2), looked up while the card
 * is composed. Taps and menus still go to the original [item]. The shelf and card blocks take the item whole, so the substitution
 * is made here, inside the lazy list's own item.
 */
@Composable
internal fun rememberBranded(item: VideoItem): VideoItem {
    val title = rememberVideoTitle(item)
    val picture = rememberVideoThumbnail(item)
    val avatar = rememberChannelAvatar(item)
    return remember(item, title, picture, avatar) {
        if (title == item.title && picture == item.thumbnailUrl && avatar == item.channelAvatarUrl) item
        else item.copy(title = title, thumbnailUrl = picture, channelAvatarUrl = avatar)
    }
}

// ---- The chip row ----------------------------------------------------------------------------------------------------------

/** How many placeholder chips stand in while the kiosks are on the way. */
private const val CHIP_PLACEHOLDERS = 4
private val CHIP_PLACEHOLDER_WIDTH = 84.dp
private val CHIP_PLACEHOLDER_HEIGHT = 32.dp

/**
 * The chip row: "For you" first (the mixed feed; chosen while [selectedId] is null), then a chip for each of [kiosks] with [selectedId]
 * chosen; a tap on a kiosk calls [onSelect]. Shorts are not a chip: they have their own tab and their shelf on Home. While [kiosks]
 * is null (not answered yet) placeholders stand after the others. [end] closes the row (the region and language button).
 */
@Composable
internal fun HomeChips(
    kiosks: List<Kiosk>?,
    selectedId: String?,
    onAll: () -> Unit,
    onSelect: (Kiosk) -> Unit,
    modifier: Modifier = Modifier,
    end: (@Composable () -> Unit)? = null,
) {
    val allLabel = stringResource(Res.string.video_home_label)
    val lead = 1
    val labels = remember(kiosks, allLabel) {
        buildList {
            add(allLabel)
            kiosks?.forEach { add(it.name) }
        }
    }
    val chosen = if (selectedId == null) 0 else (kiosks?.indexOfFirst { it.id == selectedId } ?: -1).let { if (it < 0) 0 else it + lead }
    VideoChips(
        labels = labels,
        selected = chosen,
        onSelect = { index ->
            when {
                index == 0 -> onAll()
                else -> kiosks?.getOrNull(index - lead)?.let(onSelect)
            }
        },
        modifier = modifier,
        trailing = {
            if (kiosks == null) repeat(CHIP_PLACEHOLDERS) {
                CosmoShimmer(Modifier.size(CHIP_PLACEHOLDER_WIDTH, CHIP_PLACEHOLDER_HEIGHT), CircleShape)
            }
            end?.invoke()
        },
    )
}

/** Lays the content out [by] wider on each side than the parent allows and places it back: a full-width shelf inside a grid's padding. */
internal fun Modifier.bleedBy(by: Dp): Modifier = layout { measurable, constraints ->
    val extra = by.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-by.roundToPx(), 0) }
}

// ---- A shelf ---------------------------------------------------------------------------------------------------------------

/** Room under a shelf, before the feed's first card. */
private val SHELF_BOTTOM = 12.dp

/** Restore by ID because a video can become the lead while the player is open. */
internal class HomeFocusTarget(val id: String, val row: Int, val consumed: () -> Unit)
internal val LocalHomeTarget = compositionLocalOf<HomeFocusTarget?> { null }

internal fun HomeSections.returnRow(id: String, wide: Boolean, groups: Boolean): Int? {
    var row = if (wide) 0 else 3 // Phone heading, chips and source status.
    val index = more.indexOfFirst { it.id == id }
    val shelves = listOf(continuing, subscriptions, saved, shorts)
    val next = when {
        wide -> if (hero != null) minOf(LEAD_ROWS, more.size) else 0
        groups || continuing.isNotEmpty() || subscriptions.isNotEmpty() || saved.isNotEmpty() -> 0
        else -> minOf(LEAD_ROWS, more.size)
    }
    if (hero?.id == id || wide && index in 0 until next) return row
    if (hero != null) row++
    if (!wide) {
        if (index in 0 until next) return row + index
        row += next
    }
    for ((i, items) in shelves.withIndex()) {
        if (items.any { it.id == id }) return row
        if (items.isNotEmpty() || i == 1 && groups) row++
    }
    if (index < 0) return null
    if (groups || shelves.any { it.isNotEmpty() }) row++ // More for you
    return row + index - next
}

@Composable
internal fun Modifier.homeFocus(id: String): Modifier {
    val target = LocalHomeTarget.current?.takeIf { it.id == id } ?: return this
    val requester = remember { FocusRequester() }
    LaunchedEffect(target) {
        withFrameNanos { }
        if (runCatching { requester.requestFocus() }.getOrDefault(false)) target.consumed()
    }
    return focusRequester(requester)
}

/**
 * A shelf of cards (spec 5.0, 5.2): what `VideoShelf` draws (the heading, a row that scrolls sideways, 16 dp in from each side, 12 dp
 * apart, the platform's arrows and wheel on the desktop), with each card's title and picture taken through DeArrow
 * ([rememberBranded]) inside the row's own item, which `VideoShelf` has no place for. A tap calls [onOpen] with the original item;
 * a hold, a right click and the screen reader's action call [onMore]. [watched] gives a video's watched fraction by id,
 * [downloaded] says whether a video is downloaded, [cardWidth] is a small card's 200 dp.
 */
@Composable
internal fun HomeShelf(
    title: String,
    items: List<VideoItem>,
    onOpen: (VideoItem) -> Unit,
    onMore: (VideoItem) -> Unit,
    modifier: Modifier = Modifier,
    watched: Map<String, Float> = emptyMap(),
    cardWidth: Dp = VideoMetrics.SHELF_CARD_W_DP.dp,
    downloaded: (String) -> Boolean = { false },
    onSeeAll: (() -> Unit)? = null,
    controls: (@Composable () -> Unit)? = null,
) {
    val keys = remember(items) { uniqueKeys(items) }
    Column(modifier.padding(bottom = SHELF_BOTTOM)) {
        VideoSectionHeading(title, onSeeAll = onSeeAll, seeAllLabel = stringResource(SharedRes.string.show_all))
        controls?.invoke()
        val state = rememberLazyListState()
        val target = LocalHomeTarget.current
        LaunchedEffect(target, items) {
            if (target == null) return@LaunchedEffect
            val at = items.indexOfFirst { it.id == target.id }
            if (at >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == at }) state.scrollToItem(at)
        }
        OrbitShelfRow(CosmoSpacing.margin, 18.dp, state) {
            items(count = items.size, key = { keys[it] }) { index ->
                val item = items[index]
                VideoShelfCard(
                    item = rememberBranded(item),
                    modifier = Modifier.homeFocus(item.id),
                    onClick = { onOpen(item) },
                    onMore = { onMore(item) },
                    watchedFraction = watched[item.id],
                    width = cardWidth,
                    downloaded = downloaded(item.id),
                )
            }
        }
    }
}

// ---- Placeholders ----------------------------------------------------------------------------------------------------------

private val SKELETON_TITLE_HEIGHT = 16.dp
private val SKELETON_META_HEIGHT = 13.dp
private val SKELETON_TEXT_GAP = 6.dp

/** A feed card's skeleton: a 16:9 picture (the card's 16 dp corner), a 32 dp disc and two lines of text, as the card it stands in for. */
@Composable
internal fun CardSkeleton(modifier: Modifier = Modifier, radius: Dp = 16.dp) {
    Column(modifier) {
        CosmoShimmer(Modifier.fillMaxWidth().aspectRatio(16f / 9f), RoundedCornerShape(radius))
        Row(Modifier.fillMaxWidth().padding(top = 14.dp)) {
            CosmoShimmer(Modifier.size(32.dp), CircleShape)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                CosmoShimmer(Modifier.fillMaxWidth(SKELETON_TITLE_FRACTION).height(SKELETON_TITLE_HEIGHT))
                CosmoShimmer(Modifier.padding(top = SKELETON_TEXT_GAP).fillMaxWidth(SKELETON_META_FRACTION).height(SKELETON_META_HEIGHT))
            }
        }
    }
}

/** A row's skeleton: the small picture and two lines beside it. */
@Composable
internal fun RowSkeleton(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = CosmoSpacing.margin, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        CosmoShimmer(Modifier.size(VideoMetrics.ROW_THUMB_W_DP.dp, VideoMetrics.ROW_THUMB_H_DP.dp), RoundedCornerShape(16.dp))
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            CosmoShimmer(Modifier.fillMaxWidth(SKELETON_TITLE_FRACTION).height(SKELETON_TITLE_HEIGHT))
            CosmoShimmer(Modifier.padding(top = SKELETON_TEXT_GAP).fillMaxWidth(SKELETON_META_FRACTION).height(SKELETON_META_HEIGHT))
        }
    }
}

private const val SKELETON_TITLE_FRACTION = 0.92f
private const val SKELETON_META_FRACTION = 0.6f
