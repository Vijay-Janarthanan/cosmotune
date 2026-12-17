package com.cosmotune.ui.watch

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.key
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.OrbitPageSection
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.onFocusChanged
import com.cosmotune.watch.ShelfLayout
import com.cosmotune.watch.aliasKeys
import com.cosmotune.watch.sameTitleAs
import com.cosmotune.watch.titleType
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitPageHeading
import com.cosmotune.ui.orbit.OrbitSectionHeader
import com.cosmotune.ui.orbit.OrbitSelectChip
import com.cosmotune.ui.orbit.WatchCard
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.WatchLiveLine
import com.cosmotune.ui.orbit.WatchLogoTile
import com.cosmotune.ui.orbit.WatchMessage
import com.cosmotune.ui.orbit.WatchRowFrame
import com.cosmotune.ui.orbit.WatchSkeleton
import com.cosmotune.ui.orbit.channelMark
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.ui.orbit.orbitCardLift
import com.cosmotune.ui.orbit.logoFill
import com.cosmotune.watch.ContinueItem
import com.cosmotune.watch.Featured
import com.cosmotune.watch.HomeFilter
import com.cosmotune.watch.HomeRow
import com.cosmotune.watch.LiveNowItem
import com.cosmotune.watch.WatchHome
import com.cosmotune.ui.states.RefreshFailedNote
import com.cosmotune.ui.states.collectOnPage
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.cosmotune.watch.WatchRepository

/** The home wash (board section 1): a night blue. */
private val HOME_WASH = Color(0xFF3C508C)

/** How many titles Home's stage turns through. */
private const val STAGE_TITLES = 5

/**
 * Watch home, or the Films and Series tabs when [fixed] is set. Home opens with a stage: the featured film's picture from edge to edge
 * with Play under its name, turning through [STAGE_TITLES] titles; Continue watching, Live now and the rows stand small under it. On a
 * phone Films and Series are the two halves of Browse, which starts with its name and has no stage.
 */
@Composable
internal fun WatchHomePage(fixed: HomeFilter?, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame) {
    val memory = rememberHomeMemory(actions.repository, fixed ?: HomeFilter.ALL)
    key(memory) { ViewerHome(fixed, memory, actions, fonts, look, frame) }
}

@Composable
private fun ViewerHome(fixed: HomeFilter?, memory: WatchHomeMemory, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame) {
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
    val guideDismissed by repository.setupGuideDismissed.collectAsState()
    val clock = LocalWatchClock.current
    val side = frame.side
    val recapYear = remember { com.cosmotune.recap.YearRecaps.season() }
    val yearRecap by produceState<com.cosmotune.recap.YearRecap?>(null, recapYear) {
        value = recapYear?.let { year -> runCatching { com.cosmotune.ui.recap.watchYearRecap(repository.history(), year) }.getOrNull()?.takeIf { !it.isEmpty } }
    }
    val data = if (cached.refreshing) preview ?: cached.data else cached.data
    val browse = frame.chrome && fixed != null
    val shelves = data?.let(memory::rows).orEmpty()
    val visible = layout.arrange(shelves).filterNot { it.id in layout.hidden }
    val going = live.filter { filter != HomeFilter.LIVE && (filter.titleType == null || it.summary.type == filter.titleType) }
    val watched = live.flatMap { item -> item.summary.aliasKeys().map { it to item.progress.fraction } }.toMap()
    val picks = remember(data, browse, layout) {
        if (browse || data == null) emptyList() else {
            val featured = data.featured?.takeIf { candidate -> visible.any { row -> row.items.any { it.sameTitleAs(candidate.summary) } } }
                ?: visible.firstNotNullOfOrNull { it.items.firstOrNull() }?.let { Featured(it) }
            stageTitles(data.copy(featured = featured, rows = visible))
        }
    }
    if (editing) ShelfEditor(shelves, layout, memory, actions, fonts, look) { editing = false }
    StageUnderBars(listState)
    Box(Modifier.fillMaxSize()) {
        WatchWash(data?.featured?.let { coverFill(it.summary.backdropUrl ?: it.summary.posterUrl, it.summary.key.value).first } ?: HOME_WASH, look)
        LazyColumn(Modifier.fillMaxSize().testTag("watch:home:page"), state = listState, contentPadding = frame.padding) {
            if (picks.isNotEmpty()) {
                frame.mark?.let { mark -> item(key = "watch:header") { mark() } }
                item(key = STAGE_KEY) {
                    HomeStage(picks, data?.featured, memory, fonts, frame, inList = { s -> myList.any { it.summary.sameTitleAs(s) } }, actions = actions)
                }
            } else {
                frame.header?.let { header -> item(key = "watch:header") { header() } }
                item(key = "watch:heading") {
                    Column(Modifier.padding(top = if (frame.wide) 24.dp else 10.dp)) {
                        OrbitPageHeading(
                            when { browse -> "Browse"; fixed == HomeFilter.FILMS -> "Films"; fixed == HomeFilter.SERIES -> "Series"; else -> "Watch" }, "", fonts, look,
                            Modifier.padding(start = side + 6.dp, end = side),
                        )
                        if (browse) Row(Modifier.padding(start = side, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(WatchTab.FILMS to "Films", WatchTab.SERIES to "Series").forEach { (tab, name) ->
                                OrbitSelectChip(name, (tab == WatchTab.FILMS) == (fixed == HomeFilter.FILMS), fonts, look, onClick = { WatchNav.go(tab) }, haptic = false)
                            }
                        }
                    }
                }
            }
            if (fixed == null && !guideDismissed) item(key = "watch:guide") {
                WatchSetupCard(repository, fonts, look, Modifier.padding(horizontal = side).padding(top = 22.dp))
            }
            // The yearly recap, through December and the first week of January.
            if (fixed == null) yearRecap?.let { recap ->
                item(key = "watch:recap") {
                    com.cosmotune.ui.recap.OrbitYearRecapCard("Your year in Watch", recap, { "$it ${if (it == 1L) "title" else "titles"}" },
                        Modifier.padding(horizontal = side).padding(top = 22.dp), topLabel = "Watched most")
                }
            }
            if (cached.refreshFailed) item(key = "watch:refresh-failed") {
                RefreshFailedNote(onRetry = { entry.refresh() }, modifier = Modifier.padding(start = side + 6.dp, top = 14.dp))
            }
            // Progress belongs to the current viewer. A completed or removed title must stay gone,
            // including while an older home snapshot is being refreshed.
            if (going.isNotEmpty()) item(key = "watch:continue") {
                Column {
                    Section("Continue watching", null, fonts, look, side)
                    LazyRow(contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(going, key = { _, item -> item.key.value }) { _, item -> ContinueCard(item, frame.wide, fonts, look, actions) }
                    }
                }
            }
            if (filter == HomeFilter.ALL || filter == HomeFilter.SERIES) item(key = "watch:new-episodes") {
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
                    WatchMessage("Nothing yet", "Nothing to watch yet", "Every plugin is off or offline. Switch some on in Plugins.", fonts, look,
                        Modifier.padding(horizontal = side).padding(top = 24.dp), action = "Open Plugins", onAction = { WatchNav.go(WatchTab.PLUGINS) })
                }
                else -> {
                    visible.forEach { row ->
                        item(key = "watch:row:" + row.id) {
                            HomeRowShelf(row, memory, fonts, look, side, actions, watched) { editing = true }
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

@Composable
internal fun Section(title: String, subtitle: String?, fonts: OrbitFonts, look: OrbitLook, side: Dp, modifier: Modifier = Modifier) {
    OrbitSectionHeader(title, subtitle.orEmpty(), fonts, look, modifier.padding(horizontal = side + 6.dp).padding(top = 26.dp, bottom = 12.dp))
}

/** What Home's stage turns through: the featured title, then the first titles of the rows that have a wide picture of their own. */
internal fun stageTitles(home: WatchHome): List<TitleSummary> {
    val rest = home.rows.asSequence().filter { !it.deferred }.flatMap { row -> row.items.asSequence().filter { !it.backdropUrl.isNullOrBlank() }.take(2) }
    return (listOfNotNull(home.featured?.summary).asSequence() + (if (home.featured == null) emptySequence() else rest)).distinctBy { it.key }.take(STAGE_TITLES).toList()
}

/** "Drama, 2021, 1h 52m": what a title is, in a few words. */
internal fun stageLine(s: TitleSummary, more: List<String> = emptyList()): String = (listOfNotNull(
    s.genres.firstOrNull() ?: if (s.type == TitleType.FILM) "Film" else "Series",
    s.year?.toString(),
    if (s.type == TitleType.FILM) runtimeText(s.runtimeMin) else null,
) + more).joinToString(", ")

/** Home's stage: the pictures fade into each other as the words are swiped, and a dot for each title goes straight to it. */
@Composable
private fun HomeStage(available: List<TitleSummary>, featured: Featured?, memory: WatchHomeMemory, fonts: OrbitFonts, frame: WatchFrame, inList: (TitleSummary) -> Boolean, actions: WatchActions) {
    var focused by remember { mutableStateOf<List<TitleSummary>?>(null) }
    val picks = focused ?: available
    val pager = rememberPagerState(initialPage = memory.stage.coerceIn(picks.indices)) { picks.size }
    val scope = rememberCoroutineScope()
    val height = stageHeight(frame)
    LaunchedEffect(pager, memory) { snapshotFlow { pager.settledPage }.collect { memory.stage = it } }
    val dots: @Composable (Modifier) -> Unit = { m ->
        if (picks.size > 1) StageDots(picks.map { it.name }, pager.currentPage, { scope.launch { pager.animateScrollToPage(it) } }, m)
    }
    WatchStage(height, frame, art = {
        val at = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, (picks.size - 1).toFloat())
        val under = at.toInt()
        listOf(under, under + 1).forEach { i ->
            picks.getOrNull(i)?.takeIf { i == under || at > under }?.let { s ->
                key(s.key) { StageArt(s.backdropUrl ?: s.posterUrl, s.key.value, frame.wide, Modifier.alpha(if (i == under) 1f else at - under)) }
            }
        }
    }, modifier = Modifier.onFocusChanged { focused = if (it.hasFocus) focused ?: available else null }.focusGroup(),
        top = if (frame.chrome) ({ StageHead("Watch", fonts, frame) }) else null) {
        HorizontalPager(pager, Modifier.fillMaxWidth().heightIn(min = height), verticalAlignment = Alignment.Bottom, beyondViewportPageCount = 1) { i ->
            val s = picks.getOrNull(i) ?: return@HorizontalPager
            val revision by actions.repository.progressRevision.collectAsState()
            val next = key(s.key) {
                produceState<com.cosmotune.watch.NextUp?>(null, revision, i == pager.settledPage) {
                    if (s.type == TitleType.SERIES && i == pager.settledPage) {
                        value = runCatching { actions.repository.nextUp(s) }.getOrNull()
                    }
                }.value
            }
            val resume = s.type == TitleType.FILM && actions.repository.continueWatching.collectAsState().value.any { it.summary.sameTitleAs(s) }
            val details = s.type == TitleType.SERIES && (next == null || next.upcoming)
            val known = s.badge != null || s.origin !in setOf("tmdb", "cinemeta") || (s.key == featured?.summary?.key && featured.badges.isNotEmpty())
            val action = when {
                details -> "More info"
                next?.watchAgain == true -> "Watch again"
                resume || next?.resume == true -> "Resume"
                !known -> "Check sources"
                else -> "Play"
            }
            StageWords(
                s.name, stageLine(s, listOfNotNull(next?.label) + if (s.key == featured?.summary?.key) featured.badges.filter { it.length <= 4 && it != "CC" } else emptyList()), height, fonts, frame,
                Modifier.pointerInput(s.key) { detectTapGestures { actions.open(s) } }, blurb = s.overview.takeIf { frame.wide }, onName = { actions.open(s) },
                // The dots stand still while the words move: here is only the room for them.
                under = if (frame.wide) null else ({ Spacer(Modifier.height(24.dp)) }),
            ) {
                StagePlay(action, fonts, { if (details) actions.open(s) else actions.play(s) },
                    icon = if (details) CosmoIcons.ChevronRight else CosmoIcons.Play)
                val kept = inList(s)
                StageButton(if (kept) CosmoIcons.Check else CosmoIcons.Plus, if (kept) "Remove from My list" else "Add to My list", { actions.setInMyList(s, !kept) }, on = kept, size = 50.dp)
            }
        }
        dots(Modifier.align(if (frame.wide) Alignment.BottomEnd else Alignment.BottomCenter).padding(end = if (frame.wide) frame.side + 6.dp else 0.dp, bottom = STAGE_FOOT))
    }
}

/**
 * First use: what Watch already plays from, and the optional extras (more sources, a viewer for each
 * person, Trakt or Simkl), each with the page that sets it up. Built from this device's own state,
 * so a step that is done says so; put away with Hide, or gone once every step is done.
 */
@Composable
internal fun WatchSetupCard(repository: WatchRepository, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    val commonSettings = com.cosmotune.ui.settings.LocalOpenCommonSettings.current
    val plugins by repository.plugins.collectAsState()
    val profiles by repository.profiles.collectAsState()
    val dismissed by repository.setupGuideDismissed.collectAsState()
    val tracking = repository.tracking
    val trackers = tracking?.statuses?.collectAsState()?.value
    val steps = com.cosmotune.watch.WatchSetupGuide.steps(plugins, profiles.size, trackers)
    if (!com.cosmotune.watch.WatchSetupGuide.shouldShow(dismissed, steps)) return
    Column(modifier.widthIn(max = 640.dp).clip(RoundedCornerShape(26.dp)).background(look.row).padding(22.dp)) {
        OrbitLabel("Get started", fonts, look.dim)
        Text("Set up Watch your way", style = fonts.section, color = look.ink, modifier = Modifier.padding(top = 10.dp))
        steps.forEach { step ->
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(step.title, style = fonts.title, color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(step.detail, style = fonts.body, color = look.dim, modifier = Modifier.padding(top = 2.dp))
                }
                if (step.done) OrbitLabel("Done", fonts, look.dim)
                else WatchCardChip(step.action, look.ink, fonts, onClick = {
                    if (step.target == com.cosmotune.watch.WatchSetupTarget.PLUGINS) WatchNav.go(WatchTab.PLUGINS)
                    else if (commonSettings != null) commonSettings(com.cosmotune.ui.settings.SettingsCategory.WATCH)
                    else WatchNav.go(WatchTab.SETTINGS)
                })
            }
        }
        Spacer(Modifier.height(16.dp))
        WatchCardChip("Hide guide", look.ink, fonts, onClick = { scope.launch { repository.dismissSetupGuide() } })
    }
}

/** The line under a poster: the year and the badge (or the first genre). */
internal fun posterLine(summary: TitleSummary): String =
    listOfNotNull(summary.year?.toString(), summary.rating?.takeIf { it.isFinite() && it in 0.0..10.0 }?.let {
        when (summary.origin) { "cinemeta" -> "IMDb %.1f".format(it); "tmdb" -> "TMDB %.1f".format(it); else -> null }
    }, summary.badge ?: summary.genres.firstOrNull()).joinToString(", ")

/** A Continue watching card: the still, and under it a moon for how far, "Harbour Town" and "S2 E4, 24 min left"; a press plays on. */
@Composable
private fun ContinueCard(item: ContinueItem, wide: Boolean, fonts: OrbitFonts, look: OrbitLook, actions: WatchActions) {
    val line = listOfNotNull(item.episodeLabel, leftText(item.progress.remainingMs)).joinToString(", ")
    val play = { item.episode?.let { actions.playEpisode(item.summary, it) } ?: actions.play(item.summary) }
    WatchCard(
        item.summary.name, line, item.summary.backdropUrl ?: item.summary.posterUrl, item.key.value, fonts, look,
        onClick = { play() }, width = if (wide) 250.dp else 212.dp, wide = true, progress = item.progress.fraction,
        menu = listOf(
            com.cosmotune.ui.orbit.OrbitMenuItem(if (item.episode != null) "Mark ${item.episodeLabel} as watched" else "Mark as watched", "It leaves Continue watching", CosmoIcons.Check) {
                actions.launch { actions.repository.setWatched(item.key, item.summary, watched = true, atMs = System.currentTimeMillis(), episodeName = item.episode?.name) }
            },
            com.cosmotune.ui.orbit.OrbitMenuItem("Remove from Continue watching", "Forgets where you were", CosmoIcons.Close) {
                actions.launch { actions.repository.clearProgress(item.key) }
            },
        ),
    )
}

/** A channel on now, in its own colour: its logo, what is on, and how far in it is; a press plays it. */
@Composable
private fun LiveCard(item: LiveNowItem, fonts: OrbitFonts, clock: () -> Long, onClick: () -> Unit) {
    val c = item.channel
    val fill = channelFill(c)
    val press = remember { MutableInteractionSource() }
    Column(
        Modifier.width(156.dp).orbitCardLift(press, 20.dp, c.logoUrl, c.name).cosmoFocusRing(press, 22.dp).clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(fill, lerp(fill, Color.Black, 0.45f))))
            .clickable(press, LocalIndication.current, role = Role.Button, onClick = onClick).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WatchLogoTile(channelMark(c.name), lerp(fill, Color.Black, 0.25f), fonts, logoUrl = c.logoUrl, size = 36.dp)
            Text(c.name, style = fonts.body.copy(fontSize = 12.sp, lineHeight = 15.sp), color = Color.White.copy(alpha = 0.86f), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        Text(item.now?.title ?: "On now", style = fonts.title.copy(fontSize = 14.sp, lineHeight = 18.sp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp))
        item.now?.let { p ->
            Box(Modifier.padding(top = 9.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.28f))) {
                Box(Modifier.fillMaxWidth(p.progressAt(clock()).coerceAtLeast(0.02f)).height(4.dp).clip(CircleShape).background(Color.White))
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
    // Three lines must fit at large text sizes, including the programme that follows the live one.
    val height = if (item.now != null && item.next != null)
        maxOf(channelRowHeight(), 54.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale + 10.dp)
    else channelRowHeight()
    WatchRowFrame(look, modifier, height = height, onClick = onClick) {
        WatchLogoTile(channelMark(c.name), logoFill(c.categories.firstOrNull() ?: c.name), fonts, logoUrl = c.logoUrl)
        Column(Modifier.weight(1f)) {
            Text(c.name, style = fonts.title.copy(fontSize = 14.sp), color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            item.now?.let { p -> WatchLiveLine("Now, ${hm(p.startMs)}–${hm(p.stopMs)}, ${p.title}", fonts, look) }
            item.next?.let { p ->
                Text("Next, ${hm(p.startMs)}, ${p.title}", style = fonts.body.copy(fontSize = 12.sp, lineHeight = 15.sp),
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
