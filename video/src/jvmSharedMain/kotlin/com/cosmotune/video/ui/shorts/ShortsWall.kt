package com.cosmotune.video.ui.shorts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.states.CosmoShimmer
import com.cosmotune.ui.states.CosmoEmptyState
import com.cosmotune.ui.theme.CosmoSpacing
import com.cosmotune.video.design.VideoMetrics
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_list_error
import com.cosmotune.video.resources.video_retry
import com.cosmotune.video.resources.video_shorts
import com.cosmotune.video.resources.video_shorts_empty
import com.cosmotune.video.resources.video_shorts_label
import com.cosmotune.video.shorts.ShortsOrigin
import com.cosmotune.video.ui.actions.rememberVideoActions
import com.cosmotune.video.ui.blocks.VideoActionsSheet
import com.cosmotune.video.ui.blocks.VideoPageHeading
import com.cosmotune.video.ui.blocks.VideoSheetContext
import com.cosmotune.video.ui.actions.rememberDownloadedIds
import com.cosmotune.video.ui.shell.LocalVideoNavigator
import com.cosmotune.video.ui.shell.rememberKept
import com.cosmotune.video.graph.LocalVideoGraph
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * The Shorts tab: "Shorts." over a wall of [ShortsCard]s, two across on the phone and as many as fit on a [wide] page, filled from the
 * home feed's Shorts and growing as it is scrolled. A tap opens the pager at that Short, and the pager goes on with the wall's own
 * Shorts, in their order. The loaded wall is kept with the page ([rememberKept]), so coming back from a Short finds it as it was.
 */
@Composable
fun ShortsWall(contentPadding: PaddingValues, wide: Boolean) {
    val graph = LocalVideoGraph.current
    val navigator = LocalVideoNavigator.current
    val actions = rememberVideoActions()
    val downloaded by rememberDownloadedIds()
    val queue = rememberKept("shorts-wall") { ShortsQueue(graph.shorts, ShortsOrigin.Home, emptyList()) }
    val scope = rememberCoroutineScope()
    var sheetFor by remember { mutableStateOf<VideoItem?>(null) }
    LaunchedEffect(queue) { queue.start() }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val inset = if (wide) (VideoMetrics.DESKTOP_MARGIN_DP - VideoMetrics.MARGIN_DP).dp else 0.dp
        val room = maxWidth - (CosmoSpacing.margin + inset) * 2
        val columns = if (wide) ((room + GAP) / (WIDE_CARD + GAP)).toInt().coerceIn(3, 7) else 2
        val card = (room - GAP * (columns - 1)) / columns
        val grid = rememberLazyGridState()
        LaunchedEffect(queue, grid) {
            snapshotFlow { (grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) to queue.items.size }
                .collect { (last, _) -> if (queue.wantsMore(last)) queue.more() }
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = grid,
            modifier = Modifier.fillMaxSize().testTag("video:shorts-wall"),
            contentPadding = PaddingValues(
                start = CosmoSpacing.margin + inset, end = CosmoSpacing.margin + inset,
                top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding(),
            ),
            horizontalArrangement = Arrangement.spacedBy(GAP),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            item(key = "heading", span = { GridItemSpan(maxLineSpan) }) {
                // The grid already stands on the page's margin, which the heading brings of its own.
                VideoPageHeading(stringResource(Res.string.video_shorts), stringResource(Res.string.video_shorts_label), Modifier.outset(CosmoSpacing.margin))
            }
            when {
                queue.items.isNotEmpty() -> items(queue.items, key = { it.id }, contentType = { "short" }) { item ->
                    ShortsCard(item, card, onClick = { navigator.openShort(item, ShortsOrigin.Home, queue.items) }, onMore = { sheetFor = item }, downloaded = item.id in downloaded)
                }
                !queue.failed && !queue.ended -> items(SKELETONS, key = { "skeleton:$it" }) { CosmoShimmer(Modifier.fillMaxWidth().height(VideoMetrics.shortsCardHeightDp(card.value).dp), RoundedCornerShape(16.dp)) }
            }
            if (queue.failed || queue.ended && queue.items.isEmpty()) item(key = "problem", span = { GridItemSpan(maxLineSpan) }) {
                CosmoEmptyState(
                    message = stringResource(if (queue.failed) Res.string.video_list_error else Res.string.video_shorts_empty),
                    actionLabel = stringResource(Res.string.video_retry),
                    onAction = { scope.launch { queue.retry() } },
                )
            }
        }
    }

    sheetFor?.let { video ->
        VideoActionsSheet(
            item = video,
            context = VideoSheetContext.DEFAULT,
            onAction = { action -> actions.handle(video, action, VideoSheetContext.DEFAULT, list = queue.items) },
            onDismiss = { sheetFor = null },
            downloaded = video.id in downloaded,
        )
    }
}

/** Stands [by] wider than its cell on both sides. */
private fun Modifier.outset(by: Dp): Modifier = layout { measurable, constraints ->
    val extra = by.roundToPx()
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + extra * 2, maxWidth = constraints.maxWidth + extra * 2))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

private val GAP = 12.dp
private val WIDE_CARD = 170.dp
private const val SKELETONS = 6
