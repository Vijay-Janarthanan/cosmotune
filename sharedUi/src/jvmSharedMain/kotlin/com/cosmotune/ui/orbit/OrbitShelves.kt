package com.cosmotune.ui.orbit

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.ui.components.LocalShelfRowChrome
import com.cosmotune.music.ui.components.contextClick
import com.cosmotune.music.ui.components.longPressMenuClickable
import com.cosmotune.music.ui.components.rememberShelfFlingBehavior
import com.cosmotune.ui.components.CosmoIcons

/*
 * The shelves of the Orbit kit: Home's song row, ranked row, records, portraits and colour cards, made into pieces so Home and the
 * album, playlist and artist pages draw them alike; and the video card, whose thumbnail stays rectangular because video is.
 */

// ---- rows -----------------------------------------------------------------------------------------------------------------------

/**
 * A row of a ranking (a chart, an artist's top songs): the flat [OrbitSongRow] at the list's row height, the place as a 25 sp narrow
 * number in its [leading] (the first in the accent) and the row's cover.
 * A null [onClick] with no [onLongClick] leaves the row inert (a Replay story's runners-up, where a tap turns the page).
 */
@Composable
internal fun OrbitRankedRow(
    rank: Int,
    title: String,
    subtitle: String,
    cover: String?,
    fonts: OrbitFonts,
    look: OrbitLook,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    now: Boolean = false,
    playing: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    trailingText: String? = null,
    /** Stands in for a missing [cover] (a genre, which has no picture of its own). */
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    OrbitSongRow(
        title, subtitle, cover, fonts, look, onClick, modifier.fillMaxWidth(), now = now, playing = playing, onLongClick = onLongClick,
        icon = icon, gap = 10.dp, trailingText = trailingText, trailing = trailing,
        leading = {
            Text(
                "$rank", style = fonts.number.copy(fontSize = if (rank < 100) 25.sp else 19.sp, lineHeight = 28.sp), color = if (rank == 1) look.accent else look.dim,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1,
                modifier = Modifier.padding(end = 6.dp).width(30.dp),
            )
        },
    )
}

// ---- shelves --------------------------------------------------------------------------------------------------------------------

/** A shelf's horizontal row, in the platform's shelf chrome (the desktop's arrows, drag and wheel), settling on a card's edge. */
@Composable
fun OrbitShelfRow(side: Dp, gap: Dp, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    OrbitShelfRow(side, gap, rememberLazyListState(), content)
}

@Composable
fun OrbitShelfRow(side: Dp, gap: Dp, state: androidx.compose.foundation.lazy.LazyListState, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LocalShelfRowChrome.current.Wrap(state) {
        LazyRow(
            state = state,
            contentPadding = PaddingValues(horizontal = side),
            horizontalArrangement = Arrangement.spacedBy(gap),
            flingBehavior = rememberShelfFlingBehavior(state),
            content = content,
        )
    }
}

internal fun shelfItemKey(item: ShelfItem, index: Int): String = (item.browseId ?: item.videoId ?: item.title) + "#" + index

/**
 * An album or playlist as a small cover, the only one: the square cover [size] wide with play cut into its corner ([onPlay]; null for
 * none), the title and a line under it. A tap opens it, a hold or a right click opens its menu.
 */
@Composable
internal fun OrbitRecord(
    title: String,
    subtitle: String,
    cover: String?,
    fonts: OrbitFonts,
    look: OrbitLook,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onPlay: (() -> Unit)? = onClick,
    onLongClick: (() -> Unit)? = null,
    size: Dp = ORBIT_RAIL_RECORD,
) {
    Column(modifier.width(size).longPressMenuClickable(onClick = onClick, onLongClick = onLongClick).contextClick(onLongClick)) {
        OrbitCover(cover, size, look, onPlay = onPlay)
        // A grid's small record (under 130 dp) keeps its title to one line, 8 dp under the disc; a rail's gets two lines.
        val small = size < 130.dp
        Text(title, style = fonts.title, color = look.ink, maxLines = if (small) 1 else 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = if (small) 8.dp else 12.dp))
        if (subtitle.isNotBlank()) Text(subtitle, style = fonts.body.copy(fontSize = 12.5.sp), color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The record of a sideways rail: 150 dp (a grid's are narrower, [orbitRecordGrid]). */
internal val ORBIT_RAIL_RECORD = 150.dp

/** A row can have been disposed while its detail page was open. Locate the same card
 * by browse ID even when the refreshed row came back in a different order. */
internal class OrbitShelfReturn(val browseId: String, val consumed: () -> Unit) {
    @Composable
    fun modifier(): Modifier {
        val request = remember { FocusRequester() }
        LaunchedEffect(this) {
            withFrameNanos { }
            if (runCatching { request.requestFocus() }.getOrDefault(false)) consumed()
        }
        return Modifier.focusRequester(request)
    }
}

@Composable
private fun rememberRecordScroll(items: List<ShelfItem>, returning: OrbitShelfReturn?): androidx.compose.foundation.lazy.LazyListState {
    val state = rememberLazyListState()
    if (returning != null) LaunchedEffect(returning, items) {
        val at = items.indexOfFirst { it.browseId == returning.browseId }
        if (at >= 0 && state.layoutInfo.visibleItemsInfo.none { it.index == at }) state.scrollToItem(at)
    }
    return state
}

/** Albums as a row of records (Home's disc row). */
@Composable
internal fun OrbitRecordRow(
    items: List<ShelfItem>,
    fonts: OrbitFonts,
    look: OrbitLook,
    side: Dp,
    onClick: (ShelfItem) -> Unit,
    onLongClick: ((ShelfItem) -> Unit)? = null,
    onPlay: (ShelfItem) -> Unit = onClick,
    size: Dp = ORBIT_RAIL_RECORD,
    returning: OrbitShelfReturn? = null,
) {
    OrbitShelfRow(side, 14.dp, rememberRecordScroll(items, returning)) {
        itemsIndexed(items, key = { i, it -> shelfItemKey(it, i) }) { _, item ->
            OrbitRecord(item.title, com.cosmotune.music.ui.screens.localizeCardSubtitle(item.subtitle), item.thumbnailUrl, fonts, look, onClick = { onClick(item) }, onPlay = { onPlay(item) },
                onLongClick = onLongClick?.let { { it(item) } }, size = size,
                modifier = returning?.takeIf { it.browseId == item.browseId }?.modifier() ?: Modifier)
        }
    }
}

/** Artists as plain round portraits with the name under them: no play moon, a tap opens them. */
@Composable
internal fun OrbitPortraitRow(
    items: List<ShelfItem>,
    fonts: OrbitFonts,
    look: OrbitLook,
    side: Dp,
    onClick: (ShelfItem) -> Unit,
    onLongClick: ((ShelfItem) -> Unit)? = null,
    size: Dp = 84.dp,
    returning: OrbitShelfReturn? = null,
) {
    OrbitShelfRow(side + 6.dp, 16.dp, rememberRecordScroll(items, returning)) {
        itemsIndexed(items, key = { i, it -> shelfItemKey(it, i) }) { _, item ->
            val modifier = returning?.takeIf { it.browseId == item.browseId }?.modifier() ?: Modifier
            OrbitPortrait(item.title, item.thumbnailUrl, size, fonts, look, onClick = { onClick(item) }, onLongClick = onLongClick?.let { { it(item) } }, modifier = modifier.width(size + 4.dp))
        }
    }
}

/** Playlists: tall cards filled with their cover's colour, the title at the top and the cover as a disc rising out of the corner. */
@Composable
internal fun OrbitColourCardRow(items: List<ShelfItem>, fonts: OrbitFonts, side: Dp, onClick: (ShelfItem) -> Unit, onLongClick: ((ShelfItem) -> Unit)? = null) {
    OrbitShelfRow(side, 12.dp) {
        itemsIndexed(items, key = { i, it -> shelfItemKey(it, i) }) { _, item ->
            OrbitColourTile(
                item.title, com.cosmotune.music.ui.screens.localizeCardSubtitle(item.subtitle), item.thumbnailUrl, OrbitTile.CARD, fonts, onClick = { onClick(item) },
                onLongClick = onLongClick?.let { { it(item) } }, modifier = Modifier.width(172.dp),
            )
        }
    }
}

// ---- video ----------------------------------------------------------------------------------------------------------------------

/** The red of "LIVE": the only colour on a video card besides the play moon's peach. */
fun liveRed(look: OrbitLook): Color = if (look.dark) Color(0xFFFF8A7A) else Color(0xFFB8402F)

/**
 * A video: the thumbnail as a rounded 16:9 rectangle with nothing on it, the play moon hanging off its bottom-end corner, and under
 * it the title and the meta line; a live performance's line starts with a red "● LIVE".
 *
 * [width] [Dp.Unspecified] fills the width it is given (a grid's cell). [picture] draws the picture in place of [thumbnail] (a
 * screen's own loader or stand-in), [progress] (0..1) puts the watched line under it, and [avatar] (a channel's disc) stands before
 * the title and the meta, as Video's feed has them.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OrbitVideoCard(
    title: String,
    meta: String,
    thumbnail: String?,
    live: Boolean,
    fonts: OrbitFonts,
    look: OrbitLook,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    width: Dp = 300.dp,
    picture: (@Composable (Modifier) -> Unit)? = null,
    progress: Float? = null,
    avatar: (@Composable () -> Unit)? = null,
) {
    val sized = if (width == Dp.Unspecified) Modifier.fillMaxWidth() else Modifier.width(width)
    Column(modifier.then(sized).combinedClickable(onClick = onClick, onLongClick = onLongClick).contextClick(onLongClick)) {
        // The moon hangs 12 dp past the picture's corner, so the frame leaves that room at its end and foot.
        Box(Modifier.fillMaxWidth().padding(end = 12.dp, bottom = 12.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(24.dp)).background(look.chip)) {
                if (picture != null) picture(Modifier.fillMaxSize())
                else AsyncImage(thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Box(Modifier.align(Alignment.BottomEnd).offset(x = 12.dp, y = 12.dp).size(44.dp)) { DiscPlayMoon(look, onClick) }
        }
        if (progress != null) WatchProgressLine(progress, look, Modifier.padding(end = 56.dp, bottom = 6.dp))
        val line = buildAnnotatedString {
            if (live) {
                withStyle(SpanStyle(color = liveRed(look), fontFamily = fonts.label.fontFamily, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, fontSize = 10.5.sp)) { append("● Live") }
                if (meta.isNotBlank()) append(", ")
            }
            append(meta)
        }
        Row(Modifier.padding(top = 2.dp)) {
            if (avatar != null) {
                avatar()
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = fonts.title.copy(fontSize = 14.sp), color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (line.isNotEmpty()) Text(line, style = fonts.body.copy(fontSize = 12.sp), color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A row of [OrbitVideoCard]s: music videos, or live performances when [live]. */
@Composable
internal fun OrbitVideoRow(
    items: List<ShelfItem>,
    live: Boolean,
    fonts: OrbitFonts,
    look: OrbitLook,
    side: Dp,
    onClick: (ShelfItem) -> Unit,
    onLongClick: ((ShelfItem) -> Unit)? = null,
    width: Dp = 300.dp,
) {
    OrbitShelfRow(side, 18.dp) {
        itemsIndexed(items, key = { i, it -> shelfItemKey(it, i) }) { _, item ->
            val meta = listOfNotNull(item.song?.durationText, com.cosmotune.music.ui.screens.localizeCardSubtitle(item.subtitle).takeIf { it.isNotBlank() }).joinToString(", ")
            OrbitVideoCard(item.title, meta, item.thumbnailUrl, live, fonts, look, onClick = { onClick(item) },
                onLongClick = onLongClick?.let { { it(item) } }, width = width)
        }
    }
}

/** "Show all 24" / "Show less": the peach text button under a list that shows its first rows. */
@Composable
fun OrbitShowAll(all: Boolean, count: Int, fonts: OrbitFonts, look: OrbitLook, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    Text(
        if (all) "Show less" else "Show all $count", style = fonts.chip, color = look.accent,
        modifier = modifier.clip(CircleShape).clickable(onClick = onToggle).padding(horizontal = 12.dp, vertical = 8.dp),
    )
}

/** A small round mark in the place of a row's disc: the check of a selected row. */
@Composable
fun OrbitCheckMark(selected: Boolean, look: OrbitLook) {
    Box(
        Modifier.size(28.dp).clip(CircleShape).background(if (selected) look.ink else look.chip),
        contentAlignment = Alignment.Center,
    ) { if (selected) Icon(CosmoIcons.Check, contentDescription = "Selected", tint = look.ground, modifier = Modifier.size(16.dp)) }
}
