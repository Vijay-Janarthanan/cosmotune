package com.cosmotune.ui.watch

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.OrbitChipRow
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitPageHeading
import com.cosmotune.ui.orbit.OrbitPageSection
import com.cosmotune.ui.orbit.OrbitSectionHeader
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.WatchLiveLine
import com.cosmotune.ui.orbit.WatchLogoTile
import com.cosmotune.ui.orbit.WatchMessage
import com.cosmotune.ui.orbit.WatchRowFrame
import com.cosmotune.ui.orbit.WatchSkeleton
import com.cosmotune.ui.orbit.channelMark
import com.cosmotune.ui.orbit.logoFill
import com.cosmotune.ui.orbit.orbitCardLift
import com.cosmotune.ui.states.RefreshFailedNote
import com.cosmotune.ui.states.collectOnPage
import com.cosmotune.watch.Featured
import com.cosmotune.watch.GuideRow
import com.cosmotune.watch.HomeFilter
import com.cosmotune.watch.LiveNowItem
import com.cosmotune.watch.NextUp
import com.cosmotune.watch.ShelfLayout
import com.cosmotune.watch.WatchHome
import com.cosmotune.watch.WatchRepository
import com.cosmotune.watch.aliasKeys
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.Title
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.sameTitleAs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How many titles Home's stage turns through. */
private const val STAGE_TITLES = 5

/** Play and resume use the current viewer. Each catalogue keeps its own provider paging state. */
@Composable
internal fun WatchHomePage(actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame) {
    var filter by rememberHomeFilter(actions.repository)
    val memory = rememberHomeMemory(actions.repository, filter)
    var restoreFilter by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val input = LocalInputModeManager.current
    val tv = LocalWatchTv.current
    val filters: @Composable (OrbitLook) -> Unit = { palette ->
        OrbitChipRow(frame.side) {
            HomeFilter.entries.forEach { choice ->
                val label = when (choice) {
                    HomeFilter.ALL -> "Discover"
                    HomeFilter.FILMS -> "Films"
                    HomeFilter.SERIES -> "Series"
                    HomeFilter.LIVE -> "Live TV"
                }
                WatchChoice(label, choice == filter, fonts, palette,
                    if (choice == filter) Modifier.focusRequester(focus) else Modifier) {
                    if (choice == HomeFilter.LIVE) WatchNav.go(WatchTab.LIVE)
                    else if (choice != filter) {
                        restoreFilter = true
                        filter = choice
                    }
                }
            }
        }
    }
    key(memory) {
        ViewerHome(memory, actions, fonts, look, frame, filters)
        if (restoreFilter) LaunchedEffect(memory) {
            memory.page.scrollToItem(0)
            androidx.compose.runtime.withFrameNanos { }
            if (tv || input.inputMode == InputMode.Keyboard) runCatching { focus.requestFocus() }
            restoreFilter = false
        }
    }
}

@Composable
private fun ViewerHome(
    memory: WatchHomeMemory, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame,
    filters: @Composable (OrbitLook) -> Unit,
) {
    val repository = actions.repository
    val filter = memory.filter
    val entry = remember(memory) { watchHomeEntry(repository, memory) }
    val preview by memory.preview.collectAsState()
    val listState = memory.page
    val layout = repository.preferences.collectAsState().value.shelves[filter] ?: ShelfLayout()
    var editing by remember { mutableStateOf(false) }
    val cached by entry.collectOnPage()
    val live by repository.continueWatching.collectAsState()
    val myList by repository.myList.collectAsState()
    val clock = LocalWatchClock.current
    val side = frame.side
    val recapYear = remember { com.cosmotune.recap.YearRecaps.season() }
    val yearRecap by produceState<com.cosmotune.recap.YearRecap?>(null, recapYear) {
        value = recapYear?.let { year -> runCatching { com.cosmotune.ui.recap.watchYearRecap(repository.history(), year) }.getOrNull()?.takeIf { !it.isEmpty } }
    }
    val data = if (cached.refreshing) preview ?: cached.data else cached.data
    val shelves = data?.let(memory::rows).orEmpty()
    // Keep custom order within each group. Empty failures retain Retry after usable rows,
    // without pushing the first available shelf below the fold.
    val visible = layout.arrange(shelves).filterNot { it.id in layout.hidden }
        .sortedBy { it.items.isEmpty() && it.error != null }
    val going = remember(live, filter) { live.filter { item ->
        !item.progress.completed && when (filter) {
            HomeFilter.FILMS -> item.summary.type == TitleType.FILM
            HomeFilter.SERIES -> item.summary.type == TitleType.SERIES
            else -> true
        }
    } }
    val watched = remember(going) { going.flatMap { item -> item.summary.aliasKeys().map { it to item.progress.fraction } }.toMap() }
    val picks = remember(data, visible) {
        if (data == null) emptyList() else {
            val featured = data.featured?.takeIf { candidate -> visible.any { row -> row.items.any { it.sameTitleAs(candidate.summary) } } }
                ?: visible.firstNotNullOfOrNull { it.items.firstOrNull() }?.let { Featured(it) }
            stageTitles(data.copy(featured = featured, rows = visible))
        }
    }
    var featured by remember(picks) { mutableStateOf(picks.getOrNull(memory.stage) ?: picks.firstOrNull()) }
    val onScreen = remember(watched, featured) { watched.keys + featured?.aliasKeys().orEmpty() }
    if (editing) ShelfEditor(shelves, layout, memory, actions, fonts, look) { editing = false }
    StageUnderBars(listState)
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize().testTag("watch:home:page"), state = listState, contentPadding = frame.padding) {
            if (picks.isNotEmpty()) {
                frame.mark?.let { mark -> item(key = "watch:header") { mark() } }
                item(key = STAGE_KEY) {
                    HomeStage(picks, memory, fonts, look, frame, filters,
                        inList = { s -> myList.any { it.summary.sameTitleAs(s) } }, actions = actions) { featured = it }
                }
            } else {
                frame.header?.let { header -> item(key = "watch:header") { header() } }
                item(key = "watch:heading") {
                    OrbitPageHeading("Watch", "", fonts, look, Modifier.padding(horizontal = side).padding(top = 10.dp))
                    filters(look)
                }
            }
            if (cached.refreshFailed) item(key = "watch:refresh-failed") {
                RefreshFailedNote(onRetry = { entry.refresh() }, modifier = Modifier.padding(start = side + 6.dp, top = 14.dp))
            }
            // Progress belongs to the current viewer. A completed or removed title must stay gone,
            // including while an older home snapshot is being refreshed.
            if (going.isNotEmpty()) item(key = "watch:continue") {
                val rail = rememberLazyListState()
                Column {
                    Row(Modifier.fillMaxWidth().padding(horizontal = side).padding(top = if (picks.isNotEmpty()) 6.dp else 24.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        OrbitSectionHeader("Continue watching", "", fonts, look, Modifier.weight(1f).semantics { heading() })
                        if (frame.wide) WatchRailArrows(rail, "Continue watching", look)
                        val press = remember { MutableInteractionSource() }
                        Row(Modifier.cosmoFocusRing(press, 12.dp).clickable(press, LocalIndication.current, role = Role.Button) {
                            WatchNav.open(WatchRoute.History)
                        }.heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (frame.wide || LocalDensity.current.fontScale <= 1.1f) {
                                Text("History", style = fonts.chip, color = look.dim)
                                Icon(CosmoIcons.ChevronRight, null, tint = look.dim, modifier = Modifier.size(18.dp))
                            } else Icon(CosmoIcons.Clock, "History", tint = look.dim, modifier = Modifier.size(44.dp).padding(11.dp))
                        }
                    }
                    WatchRail(frame, landscape = true, state = rail) { width ->
                        itemsIndexed(going, key = { _, item -> item.key.value }) { _, item ->
                            ContinueCard(item, fonts, look, actions, Modifier.width(width), home = true)
                        }
                    }
                }
            }
            // Keep the viewer's first visible film or series shelf next to Continue watching.
            visible.firstOrNull()?.let { row ->
                item(key = "watch:row:" + row.id) {
                    HomeRowShelf(row, memory, fonts, look, frame, actions, watched, onScreen) { editing = true }
                }
            }
            if (filter == HomeFilter.ALL && yearRecap != null) item(key = "watch:recap") {
                yearRecap?.let { recap ->
                    com.cosmotune.ui.recap.OrbitYearRecapCard("Your year in Watch", recap, { "$it ${if (it == 1L) "title" else "titles"}" },
                        Modifier.padding(horizontal = side).padding(top = 22.dp), topLabel = "Watched most")
                }
            }
            if (filter != HomeFilter.FILMS) item(key = "watch:new-episodes") {
                WatchNewEpisodesRow(actions, fonts, look, side, frame.wide)
            }
            if (data != null && data.liveNow.isNotEmpty()) item(key = "watch:live") {
                Column {
                    OrbitPageSection("Live now", Modifier.padding(start = side + 6.dp, end = side).padding(top = 26.dp, bottom = 12.dp), action = "Show all", onAction = { WatchNav.go(WatchTab.LIVE) })
                    LazyRow(contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(data.liveNow.take(12), key = { _, item -> item.channel.key.value }) { _, item -> LiveCard(item, fonts, clock) { actions.playChannel(item.channel) } }
                    }
                }
            }
            when {
                data == null && cached.showPlaceholders -> item(key = "watch:loading") { HomeSkeleton(look, frame) }
                cached.failedEmpty -> item(key = "watch:error") {
                    WatchMessage("Watch", "Could not load", cached.error ?: "Something went wrong.", fonts, look,
                        Modifier.padding(horizontal = side).padding(top = 24.dp), action = "Try again", onAction = { entry.refresh() })
                }
                data?.empty == true && going.isEmpty() -> item(key = "watch:empty") {
                    WatchMessage("Nothing yet", "Nothing to watch yet", "Check your connection or review sources in Profile.", fonts, look,
                        Modifier.padding(horizontal = side).padding(top = 24.dp), action = "Try again", onAction = { entry.refresh() })
                }
                else -> {
                    visible.drop(1).forEach { row ->
                        item(key = "watch:row:" + row.id) {
                            HomeRowShelf(row, memory, fonts, look, frame, actions, watched, onScreen) { editing = true }
                        }
                    }
                    if (shelves.any { !it.id.startsWith("source:") }) item(key = "watch:shelves") {
                        WatchCardChip("Manage shelves", look.ink, fonts, { editing = true }, Modifier.padding(start = side, top = 22.dp))
                    }
                }
            }
            item(key = "watch:end") { Spacer(Modifier.height(40.dp)) }
        }
    }
}

/** What Home's stage turns through: the featured title, then the first titles of the rows that have a wide picture of their own. */
internal fun stageTitles(home: WatchHome): List<TitleSummary> {
    val rest = home.rows.asSequence().filter { !it.deferred }.flatMap { row -> row.items.asSequence().filter { !it.backdropUrl.isNullOrBlank() }.take(2) }
    return (listOfNotNull(home.featured?.summary).asSequence() + (if (home.featured == null) emptySequence() else rest)).distinctBy { it.key }.take(STAGE_TITLES).toList()
}

/** The stage only uses metadata from the active title. Episode information belongs to that same series. */
internal fun stageLine(s: TitleSummary, wide: Boolean, episode: String? = null): String =
    titleMetadata(s, null, wide, episode = episode).ifBlank { if (s.type == TitleType.FILM) "Film" else "Series" }

@Composable
private fun HomeStage(
    available: List<TitleSummary>, memory: WatchHomeMemory, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame,
    filters: @Composable (OrbitLook) -> Unit,
    inList: (TitleSummary) -> Boolean, actions: WatchActions, onShown: (TitleSummary) -> Unit,
) {
    var focused by remember { mutableStateOf<List<TitleSummary>?>(null) }
    var choosing by remember { mutableStateOf<FeatureSource?>(null) }
    val picks = choosing?.titles ?: focused ?: available
    val pager = rememberPagerState(initialPage = memory.stage.coerceIn(picks.indices)) { picks.size }
    val scope = rememberCoroutineScope()
    val tv = LocalWatchTv.current
    val wide = frame.wide
    val arrow = remember { FocusRequester() }
    var restore by remember { mutableStateOf<FocusRequester?>(null) }
    choosing?.let { choice ->
        val target = remember(actions, choice) {
            choice.episode?.let { actions.repository.targetOf(Title(choice.summary), it) }
                ?: actions.repository.targetOf(choice.summary)
        }
        WatchTitleSources(choice.summary, target, choice.episode, actions, fonts, look) {
            choosing = null
            if (tv) restore = choice.button
        }
    }
    restore?.let { button -> LaunchedEffect(button) {
        androidx.compose.runtime.withFrameNanos { }
        if (WatchNav.stack.value.lastOrNull() !is WatchRoute.Play) runCatching { button.requestFocus() }
        restore = null
    } }
    val height = when {
        tv -> (frame.height * 0.56f).coerceIn(260.dp, 460.dp)
        wide -> (frame.height * 0.53f).coerceIn(390.dp, 575.dp)
        else -> (frame.height * 0.52f).coerceIn(358.dp, 476.dp)
    } - frame.padding.calculateTopPadding()
    val foot = when { tv -> 28.dp; wide -> 46.dp; else -> if (picks.size > 1) 48.dp else 32.dp }
    val top = (if (frame.chrome) 70.dp else 6.dp) + 54.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
    LaunchedEffect(pager, memory, picks) {
        snapshotFlow { pager.settledPage.coerceIn(picks.indices) }.collect {
            memory.stage = it
            onShown(picks[it])
        }
    }
    fun show(index: Int) { scope.launch { pager.animateScrollToPage((index + picks.size) % picks.size) } }
    WatchStage(height, frame, art = {
        val at = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, (picks.size - 1).toFloat())
        val under = at.toInt()
        listOf(under, under + 1).forEach { i ->
            picks.getOrNull(i)?.takeIf { i == under || at > under }?.let { s ->
                key(s.key) { StageArt(s.backdropUrl ?: s.posterUrl, s.key.value, wide, Modifier.alpha(if (i == under) 1f else at - under)) }
            }
        }
    }, modifier = Modifier.onFocusChanged { focused = if (it.hasFocus) focused ?: available else null }.focusGroup(),
        top = {
            Column(Modifier.fillMaxWidth()) {
                if (frame.chrome) StageHead("Watch", fonts, frame)
                Spacer(Modifier.height(if (frame.chrome) 10.dp else 2.dp))
                filters(ON_ART)
            }
        }) {
        HorizontalPager(pager, Modifier.fillMaxWidth().heightIn(min = height), verticalAlignment = Alignment.Bottom, beyondViewportPageCount = if (tv) 0 else 1) { i ->
            val s = picks.getOrNull(i) ?: return@HorizontalPager
            val revision by actions.repository.progressRevision.collectAsState()
            val next = key(s.key) {
                produceState<com.cosmotune.watch.NextUp?>(null, revision, i == pager.settledPage) {
                    if (s.type == TitleType.SERIES && i == pager.settledPage) value = runCatching { actions.repository.nextUp(s) }.getOrNull()
                }.value
            }
            val resume = s.type == TitleType.FILM && actions.repository.continueWatching.collectAsState().value.any {
                !it.progress.completed && it.progress.positionMs > 0 && it.summary.sameTitleAs(s)
            }
            val action = featuredAction(s.type, resume, next)
            val press = remember { MutableInteractionSource() }
            val open = { actions.open(s) }
            Box(
                Modifier.fillMaxWidth().heightIn(min = height)
                    .focusProperties { canFocus = pager.settledPage == i }
                    .pointerInput(s.key) { detectTapGestures { open() } },
                contentAlignment = Alignment.BottomStart,
            ) {
                Column(
                    Modifier.padding(horizontal = frame.side).padding(top = top, bottom = foot)
                        .widthIn(max = if (tv) 425.dp else 492.dp),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(if (tv) 7.dp else 11.dp),
                ) {
                    if (wide && !tv) OrbitLabel(if (s.type == TitleType.FILM) "Spotlight film" else "Spotlight series", fonts, ON_ART.accent)
                    StageTitle(s, fonts, wide, if (tv) Modifier else Modifier.cosmoFocusRing(press, 10.dp)
                        .clickable(press, null, onClickLabel = "View details", onClick = open))
                    val episode = next?.let { if (it.upcoming) it.label else "S${it.episode.season} E${it.episode.number}" }
                    StageMetadata(stageLine(s, wide, episode), fonts)
                    if (wide && !s.overview.isNullOrBlank()) Text(
                        s.overview.orEmpty(), style = fonts.body.copy(fontSize = 15.sp, lineHeight = 22.sp),
                        color = ON_ART.ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 422.dp),
                    )
                    key(s.key) {
                        val button = remember { FocusRequester() }
                        HomeActions(action.label, inList(s), fonts, wide, button, arrow.takeIf { tv && wide && picks.size > 1 },
                            play = {
                                when (action) {
                                    FeatureAction.SOURCES -> choosing = FeatureSource(picks, s, next?.episode, button)
                                    FeatureAction.EPISODES -> open()
                                    else -> next?.episode?.let { actions.playEpisode(s, it) } ?: actions.play(s)
                                }
                            }, details = open, save = { actions.setInMyList(s, !inList(s)) })
                    }
                }
            }
        }
        if (picks.size > 1) Row(
            Modifier.align(if (wide) Alignment.BottomEnd else Alignment.BottomCenter)
                .padding(end = if (wide) frame.side else 0.dp, bottom = if (wide) foot else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (wide) StageButton(CosmoIcons.ChevronLeft, "Previous feature", { show(pager.currentPage - 1) }, Modifier.focusRequester(arrow), size = 40.dp)
            StageDots(picks.map { it.name }, pager.currentPage, ::show)
            if (wide) StageButton(CosmoIcons.ChevronRight, "Next feature", { show(pager.currentPage + 1) }, size = 40.dp)
        }
    }
}

private class FeatureSource(val titles: List<TitleSummary>, val summary: TitleSummary, val episode: Episode?, val button: FocusRequester)

internal enum class FeatureAction(val label: String) {
    SOURCES("Choose source"), RESUME("Resume"), REPLAY("Watch again"), EPISODES("Episodes"),
}

/** Episode sources need a released episode. Until one is known, the season page remains available. */
internal fun featuredAction(type: TitleType, resume: Boolean, next: NextUp?): FeatureAction = when {
    type == TitleType.FILM -> if (resume) FeatureAction.RESUME else FeatureAction.SOURCES
    next == null || next.upcoming -> FeatureAction.EPISODES
    next.watchAgain -> FeatureAction.REPLAY
    next.resume -> FeatureAction.RESUME
    else -> FeatureAction.SOURCES
}

@Composable
private fun HomeActions(
    label: String, kept: Boolean, fonts: OrbitFonts, wide: Boolean, button: FocusRequester, arrow: FocusRequester?,
    play: () -> Unit, details: () -> Unit, save: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        StagePlay(label, fonts, play, Modifier.weight(1f, fill = !wide).focusRequester(button).testTag("watch:featured:play"),
            icon = if (label == FeatureAction.EPISODES.label) CosmoIcons.List else CosmoIcons.Play)
        StageButton(if (kept) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder,
            if (kept) "Remove from My list" else "Add to My list", save, on = kept, size = 48.dp)
        StageButton(Icons.Outlined.Info, "Details", details,
            if (arrow != null) Modifier.focusProperties { right = arrow } else Modifier, size = 48.dp)
    }
}

/**
 * First use: what Watch already plays from, and the optional extras (more sources, a viewer for each
 * person, Trakt or Simkl), each with the page that sets it up. Built from this device's own state,
 * so a step that is done says so; put away with Hide, or gone once every step is done.
 */
@Composable
internal fun WatchSetupCard(
    repository: WatchRepository, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier,
    onPlugins: () -> Unit, onAddProfile: () -> Unit, onTracking: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val plugins by repository.plugins.collectAsState()
    val profiles by repository.profiles.collectAsState()
    val dismissed by repository.setupGuideDismissed.collectAsState()
    val tracking = repository.tracking
    val trackers = tracking?.statuses?.collectAsState()?.value
    val steps = com.cosmotune.watch.WatchSetupGuide.steps(plugins, profiles.size, trackers)
    if (!com.cosmotune.watch.WatchSetupGuide.shouldShow(dismissed, steps)) return
    Column(modifier.widthIn(max = 640.dp).clip(RoundedCornerShape(26.dp)).background(look.row).padding(22.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OrbitLabel("Get started", fonts, look.dim, Modifier.weight(1f))
            WatchCardChip("Hide guide", look.ink, fonts, onClick = { scope.launch { repository.dismissSetupGuide() } })
        }
        Text("Set up Watch your way", style = fonts.section, color = look.ink, modifier = Modifier.padding(top = 8.dp))
        steps.forEach { step ->
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(step.title, style = fonts.title, color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(step.detail, style = fonts.body, color = look.dim, modifier = Modifier.padding(top = 2.dp))
                }
                if (step.done) OrbitLabel("Done", fonts, look.dim)
                else when (step.id) {
                    "sources" -> WatchCardChip("Plugins", look.ink, fonts, onClick = onPlugins)
                    "viewers" -> WatchCardChip("Add viewer", look.ink, fonts, onClick = onAddProfile)
                    "tracking" -> WatchCardChip("Connect", look.ink, fonts, onClick = onTracking)
                }
            }
        }
    }
}

/** Only visible cards with programme times need a clock. Stop when the last listing has finished. */
@Composable
private fun listingTime(item: LiveNowItem, clock: () -> Long): Long {
    val time by androidx.compose.runtime.produceState(clock(), item, clock) {
        val changes = listOfNotNull(item.now?.startMs, item.now?.stopMs, item.next?.startMs, item.next?.stopMs)
        while (true) {
            value = clock()
            val next = changes.filter { it > value }.minOrNull() ?: break
            delay((next - value).coerceIn(1_000L, 60_000L))
        }
    }
    return time
}

/** A press starts the channel, including when the guide has no current listing. */
@Composable
private fun LiveCard(item: LiveNowItem, fonts: OrbitFonts, clock: () -> Long, onClick: () -> Unit) {
    val c = item.channel
    val time = listingTime(item, clock)
    val current = GuideRow(c, listOfNotNull(item.now, item.next)).nowAndNext(time).now
    val fill = channelFill(c)
    val press = remember { MutableInteractionSource() }
    Column(
        Modifier.width(186.dp).orbitCardLift(press, 20.dp, c.logoUrl, c.name).cosmoFocusRing(press, 22.dp).clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(fill, lerp(fill, Color.Black, 0.45f))))
            .clickable(press, LocalIndication.current, role = Role.Button, onClick = onClick).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WatchLogoTile(channelMark(c.name), lerp(fill, Color.Black, 0.25f), fonts, logoUrl = c.logoUrl, size = 36.dp)
            Text(c.name, style = fonts.body.copy(fontSize = 12.sp, lineHeight = 15.sp), color = Color.White.copy(alpha = 0.86f), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        Text(current?.title ?: "No current listing", style = fonts.title.copy(fontSize = 15.sp, lineHeight = 19.sp),
            color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp))
        current?.let { p ->
            Text("${hm(p.startMs)}–${hm(p.stopMs)}", style = fonts.body.copy(fontSize = 13.sp, lineHeight = 17.sp),
                color = Color.White.copy(alpha = 0.9f), modifier = Modifier.padding(top = 3.dp))
            Box(Modifier.padding(top = 9.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.28f))) {
                Box(Modifier.fillMaxWidth(p.progressAt(time)).height(4.dp).clip(CircleShape).background(Color.White))
            }
        }
    }
}

/** A channel's own colour, deep enough for white words on it: the guide's blocks and Live now's cards use the same one. */
internal fun channelFill(c: com.cosmotune.watch.model.Channel): Color {
    val fill = logoFill(c.categories.firstOrNull() ?: c.name)
    val light = fill.red * 0.299f + fill.green * 0.587f + fill.blue * 0.114f
    return if (light > 0.42f) lerp(fill, Color.Black, (1f - 0.42f / light).coerceIn(0f, 0.6f)) else fill
}

@Composable
internal fun LiveRow(item: LiveNowItem, fonts: OrbitFonts, look: OrbitLook, clock: () -> Long, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = item.channel
    val (_, current, next) = GuideRow(c, listOfNotNull(item.now, item.next)).nowAndNext(listingTime(item, clock))
    // Three lines must fit at large text sizes, including the programme that follows the live one.
    val height = if (current != null && next != null)
        maxOf(channelRowHeight(), 54.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale + 10.dp)
    else channelRowHeight()
    WatchRowFrame(look, modifier, height = height, onClick = onClick) {
        WatchLogoTile(channelMark(c.name), logoFill(c.categories.firstOrNull() ?: c.name), fonts, logoUrl = c.logoUrl)
        Column(Modifier.weight(1f)) {
            Text(c.name, style = fonts.title.copy(fontSize = 14.sp), color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            current?.let { p -> WatchLiveLine("Now, ${hm(p.startMs)}–${hm(p.stopMs)}, ${p.title}", fonts, look) }
            next?.let { p ->
                Text("Next, ${hm(p.startMs)}–${hm(p.stopMs)}, ${p.title}", style = fonts.body.copy(fontSize = 12.sp, lineHeight = 15.sp),
                    color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun HomeSkeleton(look: OrbitLook, frame: WatchFrame) {
    Column(Modifier.testTag("watch:home:loading").padding(horizontal = frame.side).padding(top = 22.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        WatchSkeleton(look, Modifier.fillMaxWidth().height(if (frame.wide) 250.dp else 360.dp), radius = 34.dp)
        repeat(2) {
            WatchSkeleton(look, Modifier.width(200.dp).height(22.dp), radius = 11.dp)
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) { repeat(if (frame.wide) 6 else 3) { WatchSkeleton(look, Modifier.width(132.dp).height(198.dp)) } }
        }
    }
}
