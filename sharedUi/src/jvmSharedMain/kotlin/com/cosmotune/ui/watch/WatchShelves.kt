package com.cosmotune.ui.watch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.LocalWatchCardScale
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitPageHeading
import com.cosmotune.ui.orbit.OrbitSectionHeader
import com.cosmotune.ui.orbit.OrbitSelectChip
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.WatchMessage
import com.cosmotune.ui.orbit.WatchRoundButton
import com.cosmotune.ui.orbit.WatchSkeleton
import com.cosmotune.ui.sheets.CosmoDialog
import com.cosmotune.ui.sheets.CosmoDialogActions
import com.cosmotune.ui.sheets.CosmoDialogHeading
import com.cosmotune.ui.states.collectOnPage
import com.cosmotune.watch.HomePosition
import com.cosmotune.watch.HomeRow
import com.cosmotune.watch.ShelfLayout
import com.cosmotune.watch.aliasKeys
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.WatchKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun HomeRowShelf(
    seed: HomeRow, memory: WatchHomeMemory, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame,
    actions: WatchActions, watched: Map<WatchKey, Float>, onScreen: Set<WatchKey>, manage: () -> Unit,
) {
    val side = frame.side
    val shelf = memory.shelf(seed)
    val row = shelf.current(seed)
    val scope = rememberCoroutineScope()
    val source = row.pluginId?.takeIf { row.id.startsWith("source:") }
    val busy = shelf.fetching || source?.let { memory.discovering[it] } == true
    // Keep the full provider list and ranks intact for Show all. Only trim the home preview.
    val preview = remember(row.items, onScreen) {
        val cards = row.items.withIndex().toList()
        cards.filterNot { card -> card.value.aliasKeys().any(onScreen::contains) }.ifEmpty { cards }
    }
    if (source == null) LoadNearEnd(seed, row, shelf, memory, actions, grid = false, shown = preview.size)
    if (row.pending && row.items.isEmpty()) {
        WatchSkeleton(look, Modifier.padding(start = side, top = 22.dp).width(172.dp).height(22.dp), radius = 11.dp)
        return
    }
    if (row.items.isEmpty() && row.error == null && !row.deferred) return
    Column {
        Row(Modifier.fillMaxWidth().padding(start = side, end = side, top = 22.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OrbitSectionHeader(row.title, row.subtitle.orEmpty(), fonts, look, Modifier.weight(1f))
            if (frame.wide) WatchRailArrows(shelf.rail, row.title, look)
            if (row.items.isNotEmpty()) {
                WatchCardChip("Show all", look.ink, fonts, {
                    WatchNav.open(WatchRoute.Shelf(memory.filter, row.id))
                }, Modifier.testTag("watch:all:${row.id}"))
            }
            if (source == null) WatchRoundButton(CosmoIcons.More, "Manage shelves", look, manage)
        }
        if (row.error != null) ShelfRetry(row, busy, fonts, look, Modifier.padding(horizontal = side)) {
            scope.launch {
                if (source == null) shelf.request(actions.repository, memory, seed)
                else memory.retrySource(actions.repository, source)
            }
        }
        if (row.deferred && row.items.isEmpty()) {
            Row(Modifier.padding(horizontal = side), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(3) { WatchSkeleton(look, Modifier.width(if (row.wide) 212.dp else 124.dp).height(if (row.wide) 119.dp else 186.dp)) }
            }
        } else {
            WatchRail(frame, row.wide, shelf.rail) { width ->
                itemsIndexed(preview, key = { _, card -> card.value.key.value }) { _, (index, card) ->
                    ShelfCard(row, shelf, card, index, watched, fonts, look, actions, grid = false, modifier = Modifier.width(width))
                }
            }
        }
    }
}

/** The next provider position drives loading, independent of how many posters fit in the viewport. */
@Composable
private fun LoadNearEnd(seed: HomeRow, row: HomeRow, shelf: ShelfMemory, memory: WatchHomeMemory, actions: WatchActions, grid: Boolean, shown: Int = row.items.size) {
    if (row.pending || row.error != null || row.next == null && !row.deferred) return
    LaunchedEffect(shelf, seed, row.next, row.deferred, grid, shown) {
        if (!row.deferred) snapshotFlow {
            val last = if (grid) shelf.grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.minus(1)
                else shelf.rail.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            last != null && last >= shown - (if (grid) 6 else 3)
        }.first { it }
        shelf.request(actions.repository, memory, seed)
    }
}

@Composable
private fun ShelfRetry(row: HomeRow, busy: Boolean, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier, retry: () -> Unit) {
    Row(modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(row.error.orEmpty(), style = fonts.body, color = look.dim, modifier = Modifier.weight(1f))
        WatchCardChip(if (busy) "Loading…" else "Retry", look.ink, fonts, retry, Modifier.testTag("watch:retry:${row.id}"), enabled = !busy)
    }
}

@Composable
private fun ShelfCard(row: HomeRow, shelf: ShelfMemory, card: TitleSummary, index: Int,
    watched: Map<WatchKey, Float>, fonts: OrbitFonts, look: OrbitLook, actions: WatchActions, grid: Boolean, modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    if (shelf.selected == card.key && shelf.selectedInGrid == grid) LaunchedEffect(focus) {
        // Wait for the lazy grid to place the returning card before requesting remote focus.
        androidx.compose.runtime.withFrameNanos { }
        if (shelf.selected == card.key && shelf.selectedInGrid == grid) {
            runCatching { focus.requestFocus() }
            shelf.selected = null
        }
    }
    WatchPoster(
        card, fonts, look, modifier = modifier.focusRequester(focus), landscape = row.wide,
        rank = if (row.ranked || row.id.contains(":today:")) index + 1 else null,
        onClick = {
            shelf.selected = card.key
            shelf.selectedInGrid = grid
            actions.open(card)
        },
        progress = card.aliasKeys().firstNotNullOfOrNull { watched[it] }?.takeIf { it > 0f && it < 1f },
    )
}

@Composable
internal fun WatchShelfGrid(route: WatchRoute.Shelf, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame) {
    val memory = rememberHomeMemory(actions.repository, route.filter)
    key(memory, route.rowId) {
        val entry = remember(memory) { watchHomeEntry(actions.repository, memory) }
        val preview by memory.preview.collectAsState()
        val cached by entry.collectOnPage()
        val home = if (cached.refreshing) preview ?: cached.data else cached.data
        val base = home?.let(memory::rows)?.firstOrNull { it.id == route.rowId }
        if (base == null) {
            Column(Modifier.fillMaxSize().padding(frame.padding)) {
                frame.header?.invoke()
                if (cached.refreshing || cached.showPlaceholders) WatchSkeleton(look, Modifier.fillMaxWidth().height(140.dp))
                else WatchMessage("Watch", "Shelf unavailable", "This catalogue is no longer available.", fonts, look,
                    Modifier.padding(frame.side), action = "Back", onAction = { WatchNav.back() })
            }
        } else {
            val catalog = base.catalog
            val extras = memory.filters[base.id].orEmpty()
            val seed = if (extras.isEmpty() || catalog == null) base else base.copy(
                catalog = catalog.copy(extras = extras), items = emptyList(), deferred = true, next = HomePosition(),
                consumed = 0, error = null, pending = false, retryRefresh = false)
            val shelf = memory.shelf(seed)
            val row = shelf.current(seed)
            val scope = rememberCoroutineScope()
            val live by actions.repository.continueWatching.collectAsState()
            val watched = live.flatMap { item -> item.summary.aliasKeys().map { it to item.progress.fraction } }.toMap()
            val width = (if (row.wide) 210.dp else if (frame.wide) 142.dp else 102.dp) * LocalWatchCardScale.current
            LoadNearEnd(seed, row, shelf, memory, actions, grid = true)
            LaunchedEffect(shelf) {
                val selected = shelf.selected?.takeIf { shelf.selectedInGrid } ?: return@LaunchedEffect
                val index = row.items.indexOfFirst { it.key == selected }
                if (index >= 0 && shelf.grid.layoutInfo.visibleItemsInfo.none { it.index == index + 1 }) shelf.grid.scrollToItem(index + 1)
            }
            LazyVerticalGrid(GridCells.Adaptive(width), state = shelf.grid,
                modifier = Modifier.fillMaxSize().padding(frame.padding).testTag("watch:grid:${route.rowId}"),
                contentPadding = PaddingValues(horizontal = frame.side, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                item(key = "heading", span = { GridItemSpan(maxLineSpan) }) {
                    Column {
                        frame.header?.invoke()
                        OrbitPageHeading(row.title, row.subtitle.orEmpty(), fonts, look, Modifier.padding(top = 16.dp))
                        catalog?.options?.forEach { (name, values) ->
                            ShelfFilter(name, values, extras[name], fonts, look) { value ->
                                memory.filters[base.id] = if (value == null) extras - name else extras + (name to value)
                            }
                        }
                    }
                }
                gridItems(row.items, key = { _, item -> item.key.value }) { index, card ->
                    ShelfCard(row, shelf, card, index, watched, fonts, look, actions, grid = true)
                }
                item(key = "status", span = { GridItemSpan(maxLineSpan) }) {
                    when {
                        row.error != null -> ShelfRetry(row, shelf.fetching, fonts, look, Modifier) {
                            scope.launch { shelf.request(actions.repository, memory, seed) }
                        }
                        row.pending || row.deferred || shelf.fetching -> WatchSkeleton(look, Modifier.fillMaxWidth().height(24.dp))
                        row.items.isEmpty() -> Text("No titles with these filters", style = fonts.body, color = look.dim)
                        row.next == null -> Text("End of shelf", style = fonts.body, color = look.dim)
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfFilter(name: String, options: List<String>, selected: String?, fonts: OrbitFonts, look: OrbitLook, choose: (String?) -> Unit) {
    var open by remember(name) { mutableStateOf(false) }
    val title = name.replaceFirstChar { it.uppercase() }
    WatchCardChip("$title · ${selected ?: "All"}", look.ink, fonts, { open = true }, Modifier.padding(top = 10.dp), icon = CosmoIcons.ChevronDown)
    if (open) CosmoDialog(onDismiss = { open = false }) {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { OrbitSelectChip("All", selected == null, fonts, look, onClick = { choose(null); open = false }, haptic = false) }
            itemsIndexed(options.distinct()) { _, value ->
                OrbitSelectChip(value, value == selected, fonts, look, onClick = { choose(value); open = false }, haptic = false)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ShelfEditor(
    rows: List<HomeRow>, current: ShelfLayout, memory: WatchHomeMemory, actions: WatchActions,
    fonts: OrbitFonts, look: OrbitLook, close: () -> Unit,
) {
    var draft by remember(memory) { mutableStateOf(current) }
    val ordered = draft.arrange(rows.filterNot { it.id.startsWith("source:") })
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    CosmoDialog(onDismiss = close, maxWidth = 610.dp) {
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            CosmoDialogHeading("Watch", "Manage shelves", "Pin favourites to the top. Hiding a shelf keeps its source available for playback.")
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 530.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp), contentPadding = PaddingValues(vertical = 16.dp)) {
                itemsIndexed(ordered, key = { _, row -> row.id }) { index, row ->
                    val id = row.id
                    val pinned = id in draft.pinned
                    val hidden = id in draft.hidden
                    fun movable(step: Int) = ordered.getOrNull(index + step)?.let { (it.id in draft.pinned) == pinned } == true
                    Column {
                        Text(row.title, style = fonts.title, color = look.ink)
                        row.subtitle?.let { Text(it, style = fonts.body, color = look.dim) }
                        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OrbitSelectChip(if (pinned) "Unpin" else "Pin", pinned, fonts, look, onClick = { draft = draft.pin(id) }, haptic = false)
                            WatchCardChip(if (hidden) "Show" else "Hide", look.ink, fonts, { draft = draft.hide(id) })
                            WatchRoundButton(CosmoIcons.ChevronUp, "Move ${row.title} up", look, { draft = draft.move(ordered, id, -1) }, enabled = movable(-1))
                            WatchRoundButton(CosmoIcons.ChevronDown, "Move ${row.title} down", look, { draft = draft.move(ordered, id, 1) }, enabled = movable(1))
                        }
                    }
                }
                item { WatchCardChip("Reset order and visibility", look.ink, fonts, { draft = ShelfLayout() }) }
            }
            if (error) Text("Couldn't save shelves. Try again.", style = fonts.body, color = look.dim)
            CosmoDialogActions("Save", {
                saving = true
                scope.launch {
                    try {
                        actions.repository.setShelfLayout(memory.filter, draft, memory.revision)
                        close()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) { error = true } finally { saving = false }
                }
            }, "Cancel", close, confirmEnabled = !saving)
        }
    }
}
