package com.cosmotune.ui.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.LocalWatchCardScale
import com.cosmotune.ui.orbit.LocalWatchSaved
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.WatchPicture
import com.cosmotune.ui.orbit.orbitCardLift
import com.cosmotune.watch.ContinueItem
import com.cosmotune.watch.aliasKeys
import com.cosmotune.watch.model.Title
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import kotlinx.coroutines.launch

@Composable
internal fun WatchFrame.gridPadding(editing: Boolean = false): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = side + padding.calculateStartPadding(direction), end = side + padding.calculateEndPadding(direction),
        top = if (editing) 0.dp else padding.calculateTopPadding(),
        bottom = if (editing) 8.dp else padding.calculateBottomPadding() + 40.dp,
    )
}

/** Use the width available inside Watch. A desktop sidebar and TV safe areas both take space. */
@Composable
internal fun watchGridCells(frame: WatchFrame, landscape: Boolean = false): GridCells {
    val tv = LocalWatchTv.current
    val minimum = when {
        landscape -> if (tv) 192.dp else if (frame.wide) 274.dp else 218.dp
        tv -> 124.dp
        frame.wide -> 176.dp
        else -> 134.dp
    }
    return GridCells.Adaptive(minimum * LocalWatchCardScale.current)
}

@Composable
internal fun WatchRail(
    frame: WatchFrame, landscape: Boolean, state: LazyListState,
    cards: LazyListScope.(width: Dp) -> Unit,
) {
    val tv = LocalWatchTv.current
    val scale = LocalWatchCardScale.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val space = (maxWidth - frame.side * 2).coerceAtLeast(1.dp)
        val gap = if (frame.wide && !tv) 20.dp else 13.dp
        val width = if (frame.wide) {
            val count = if (landscape) {
                if (tv || space >= 1340.dp) 4 else 3
            } else if (tv || space >= 1040.dp) 6 else 5
            (space + gap) / count - gap
        } else if (landscape) minOf(space * 0.71f, 290.dp) else minOf(space * 0.38f, 167.dp)
        LazyRow(
            state = state, contentPadding = PaddingValues(horizontal = frame.side),
            horizontalArrangement = Arrangement.spacedBy(gap),
        ) { cards(width.coerceAtLeast(1.dp) * scale) }
    }
}

@Composable
internal fun WatchRailArrows(state: LazyListState, label: String, look: OrbitLook) {
    if (LocalWatchTv.current || !state.canScrollForward && !state.canScrollBackward) return
    val scope = rememberCoroutineScope()
    fun scroll(direction: Int) {
        val page = (state.layoutInfo.visibleItemsInfo.size - 1).coerceAtLeast(1)
        val target = (state.firstVisibleItemIndex + page * direction).coerceIn(0, (state.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
        scope.launch { state.animateScrollToItem(target) }
    }
    OrbitRoundButton(CosmoIcons.ChevronLeft, "Previous titles in $label", look.ink, { scroll(-1) },
        size = 34.dp, bare = true, enabled = state.canScrollBackward)
    OrbitRoundButton(CosmoIcons.ChevronRight, "Next titles in $label", look.ink, { scroll(1) },
        size = 34.dp, bare = true, enabled = state.canScrollForward)
}

internal fun posterLine(summary: TitleSummary): String = listOfNotNull(
    summary.year?.toString(),
    if (summary.type == TitleType.FILM) "Film" else "Series",
    summary.originalLanguage?.takeIf { it.isNotBlank() }?.let { languageName(it) }
        ?: summary.genres.firstOrNull { it.isNotBlank() } ?: summary.badge,
).joinToString(" · ")

internal fun resumeLine(item: ContinueItem): String {
    val episode = item.episode
    val parts = if (episode == null) listOf(item.summary.year?.toString(), item.summary.genres.firstOrNull())
        else listOf(item.episodeLabel, episode.name.ifBlank { item.progress.episodeName.orEmpty() })
    return parts.filterNotNull().filter { it.isNotBlank() }.joinToString(" · ").ifBlank { posterLine(item.summary) }
}

@Composable
private fun TitleSummary.saved(): Boolean {
    val saved = LocalWatchSaved.current
    return aliasKeys().any { it.value in saved }
}

@Composable
private fun CardCaption(title: String, line: String, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = fonts.title.copy(fontSize = 15.5.sp, lineHeight = 20.sp), color = look.ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(line, style = fonts.body.copy(fontSize = 13.5.sp, lineHeight = 18.sp), color = look.dim,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun WatchPoster(
    summary: TitleSummary, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier,
    landscape: Boolean = false, progress: Float? = null, rank: Int? = null, showSaved: Boolean = true,
    availability: String? = null,
    onClick: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    val image = if (landscape) summary.backdropUrl ?: summary.posterUrl else summary.posterUrl ?: summary.backdropUrl
    val key = summary.key.value
    Column(modifier.fillMaxWidth().cosmoFocusRing(press, 15.dp).clickable(press, null, role = Role.Button, onClick = onClick)) {
        Box(Modifier.orbitCardLift(press, 14.dp, image, key).clip(RoundedCornerShape(14.dp))) {
            WatchPicture(image, key, Modifier.fillMaxWidth().aspectRatio(if (landscape) 16f / 9f else 2f / 3f), radius = 14.dp)
            if (showSaved && summary.saved()) Icon(
                Icons.Rounded.Bookmark, "In My list", tint = ON_ART.accent,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp),
            )
            if (rank != null) Text(
                rank.toString(), color = Color.White, style = fonts.number.copy(fontSize = 16.sp, lineHeight = 20.sp),
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(7.dp))
                    .background(Color.Black.copy(alpha = 0.72f)).padding(horizontal = 8.dp, vertical = 4.dp),
            )
            if (progress != null && progress > 0f) PictureLine(progress)
        }
        CardCaption(summary.name, posterLine(summary), fonts, look, Modifier.padding(top = 9.dp))
        if (availability != null) Text(availability, style = fonts.body.copy(fontSize = 13.sp, lineHeight = 17.sp),
            color = look.accent, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BoxScope.PictureLine(fraction: Float) {
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.28f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).clip(CircleShape).background(ON_ART.accent))
    }
}

/** The still resumes the exact episode. The caption leads to its title page. */
@Composable
internal fun ContinueCard(
    item: ContinueItem, fonts: OrbitFonts, look: OrbitLook, actions: WatchActions, modifier: Modifier = Modifier, home: Boolean = false,
) {
    val summary = item.summary
    val image = item.episode?.stillUrl ?: summary.backdropUrl ?: summary.posterUrl
    val press = remember { MutableInteractionSource() }
    val details = remember { MutableInteractionSource() }
    val left = item.remainingMin.takeIf { it > 0 }?.let { "$it min left" }
    val label = listOfNotNull("Resume ${summary.name}", item.episodeLabel, left).joinToString(" · ")
    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).orbitCardLift(press, 15.dp, image, item.key.value)
                .cosmoFocusRing(press, 15.dp).clip(RoundedCornerShape(15.dp))
                .testTag("watch:resume:${item.key.value}").semantics { contentDescription = label }
                .clickable(press, null, role = Role.Button) {
                    item.episode?.let { actions.playEpisode(summary, it) } ?: actions.play(summary)
                },
        ) {
            WatchPicture(image, item.key.value, Modifier.matchParentSize(), radius = 15.dp)
            if (!home) {
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.38f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.45f))))
                Box(Modifier.align(Alignment.BottomStart).padding(start = 11.dp, bottom = 12.dp).size(30.dp)
                    .clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(CosmoIcons.Play, null, tint = Color.White, modifier = Modifier.size(17.dp))
                }
            }
            if (left != null && !home) Text(
                left, style = fonts.title.copy(fontSize = 12.5.sp, lineHeight = 17.sp), color = Color.White, maxLines = 1,
                modifier = Modifier.align(Alignment.BottomEnd).padding(start = 46.dp, end = 10.dp, bottom = 13.dp)
                    .clip(RoundedCornerShape(7.dp)).background(Color.Black.copy(alpha = 0.68f)).padding(horizontal = 8.dp, vertical = 4.dp),
            )
            if (item.progress.durationMs > 0) PictureLine(item.progress.fraction)
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            val line = if (home && left != null) listOfNotNull(item.episodeLabel, left).joinToString(" · ") else resumeLine(item)
            CardCaption(summary.name, line, fonts, look, Modifier.weight(1f)
                .cosmoFocusRing(details, 8.dp).clickable(details, null, role = Role.Button, onClickLabel = "View details") { actions.open(summary) })
            Box {
                var open by remember { mutableStateOf(false) }
                var choosing by remember { mutableStateOf(false) }
                val canChoose = summary.type == TitleType.FILM || item.episode != null
                OrbitRoundButton(CosmoIcons.More, "More for ${summary.name}", look.dim, { open = true }, size = 40.dp, touch = 48.dp, glyph = 20.dp, bare = true)
                if (choosing && canChoose) {
                    val target = remember(actions, summary, item.episode) {
                        item.episode?.let { actions.repository.targetOf(Title(summary), it) } ?: actions.repository.targetOf(summary)
                    }
                    WatchTitleSources(summary, target, item.episode, actions, fonts, look) { choosing = false }
                }
                if (open) {
                    val kept = summary.saved()
                    OrbitMenu(open, { open = false }, fonts = fonts, look = look, header = summary.name, items = listOf(
                        OrbitMenuItem("View details", icon = Icons.Outlined.Info) { actions.open(summary) },
                        OrbitMenuItem("Choose source", if (!canChoose) "Select an episode in Details" else if (actions.downloads != null) "Play or download a copy" else null,
                            CosmoIcons.List, enabled = canChoose) {
                            choosing = true
                        },
                        OrbitMenuItem(if (kept) "Remove from My list" else "Add to My list", icon = Icons.Rounded.Bookmark) {
                            actions.setInMyList(summary, !kept)
                        },
                        OrbitMenuItem("Mark as completed",
                            item.episodeLabel?.let { "Finish $it" } ?: "It leaves Continue watching", CosmoIcons.Check) {
                            actions.launch { actions.repository.setWatched(item.key, summary, watched = true, atMs = System.currentTimeMillis(), episodeName = item.episode?.name) }
                        },
                        OrbitMenuItem("Remove from Continue watching", "Forgets where you were", CosmoIcons.Close) {
                            actions.launch { actions.repository.clearProgress(item.key) }
                        },
                    ))
                }
            }
        }
    }
}

/** Progress on the episode stills used by History and the series page. */
@Composable
internal fun BoxScope.WatchPictureProgress(fraction: Float, accent: Color) {
    Box(Modifier.align(Alignment.BottomCenter).padding(horizontal = 8.dp, vertical = 7.dp).fillMaxWidth().widthIn(min = 1.dp)
        .clip(CircleShape).background(Color.Black.copy(alpha = 0.45f))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).padding(vertical = 1.5.dp).clip(CircleShape).background(accent))
    }
}
