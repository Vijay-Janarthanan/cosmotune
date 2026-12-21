package com.cosmotune.ui.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.LocalOrbitUndo
import com.cosmotune.ui.orbit.OrbitChipRow
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitPageHeading
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.OrbitSelectChip
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.WatchMessage
import com.cosmotune.ui.orbit.removeAfterUndo
import com.cosmotune.ui.search.CosmoRecent
import com.cosmotune.ui.search.CosmoSearchChoice
import com.cosmotune.ui.search.CosmoSearchFilter
import com.cosmotune.ui.search.RecentChip
import com.cosmotune.ui.search.keyboardLift
import com.cosmotune.watch.LiveNowItem
import com.cosmotune.watch.SearchCatalogue
import com.cosmotune.watch.WatchDiscovery
import com.cosmotune.watch.WatchFound
import com.cosmotune.watch.WatchGenre
import com.cosmotune.watch.WatchKind
import com.cosmotune.watch.WatchLanguage
import com.cosmotune.watch.WatchQuery
import com.cosmotune.watch.WatchSearchRules
import com.cosmotune.watch.WatchSort
import com.cosmotune.watch.WatchYears
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.plugin.Capability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** Watch search's box, chips and last answers, kept for the process per repository: coming back from a title finds the same search. */
internal class WatchSearchMemory(private val profile: String, private val sources: List<String>, private val revision: Long, initialKind: WatchKind?) {
    val text = mutableStateOf("")
    val kind = mutableStateOf(initialKind ?: WatchKind.ALL)
    val genre = mutableStateOf<WatchGenre?>(null)
    val years = mutableStateOf<WatchYears?>(null)
    val language = mutableStateOf<WatchLanguage?>(null)
    val source = mutableStateOf<String?>(null)
    @Volatile var found: WatchFound? = null
    var returnTitle: String? = null
    private var gridQuery: WatchQuery? = null
    private var gridState = LazyGridState()
    fun grid(query: WatchQuery): LazyGridState {
        if (gridQuery != query) {
            returnTitle = null
            gridQuery = query
            gridState = LazyGridState()
        }
        return gridState
    }
    /** "Popular now" of each kind, fetched once. */
    val popular = java.util.concurrent.ConcurrentHashMap<WatchKind, WatchFound>()

    companion object {
        private val all = java.util.WeakHashMap<Any, MutableMap<WatchKind?, WatchSearchMemory>>()
        fun of(owner: Any, profile: String, sources: List<String>, revision: Long, initialKind: WatchKind? = null): WatchSearchMemory = synchronized(all) {
            val tabs = all.getOrPut(owner) { mutableMapOf() }
            tabs.values.removeAll { it.profile != profile || it.sources != sources || it.revision != revision }
            tabs.getOrPut(initialKind) { WatchSearchMemory(profile, sources, revision, initialKind) }
        }
    }
}

/** The Browse chips before anything is typed: genres, then original languages, then years. Each runs a browse. */
internal val WATCH_BROWSE_GENRES = listOf(WatchGenre.ACTION, WatchGenre.COMEDY, WatchGenre.DRAMA, WatchGenre.THRILLER, WatchGenre.ANIMATION,
    WatchGenre.SCI_FI, WatchGenre.HORROR, WatchGenre.ROMANCE)
internal val WATCH_BROWSE_LANGUAGES = listOf(WatchLanguage.TAMIL, WatchLanguage.HINDI, WatchLanguage.TELUGU, WatchLanguage.MALAYALAM,
    WatchLanguage.KOREAN, WatchLanguage.JAPANESE)
internal val WATCH_BROWSE_YEARS = listOf(WatchYears.THIS_YEAR, WatchYears.TEENS, WatchYears.NINETIES)

@Composable
internal fun WatchBrowsePage(
    actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame, initialKind: WatchKind = WatchKind.ALL,
) = DiscoveryPage(actions, fonts, look, frame, initialKind)

@Composable
internal fun WatchSearchPage(actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame) =
    DiscoveryPage(actions, fonts, look, frame, initialKind = null)

/** A blank provider query browses catalogues. Each tab keeps its own filters, page and selection. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoveryPage(actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame, initialKind: WatchKind?) {
    val browse = initialKind != null
    val repository = actions.repository
    val clock = LocalWatchClock.current
    val profile by repository.activeProfile.collectAsState()
    val plugins by repository.plugins.collectAsState()
    val revision by repository.sessionRevision.collectAsState()
    val allSources = remember(repository, plugins, revision) { repository.searchSources() }
    val memory = remember(repository, profile, allSources, revision, initialKind) {
        WatchSearchMemory.of(repository, profile, allSources.map { it.id }, revision, initialKind)
    }
    var text by memory.text
    var kind by memory.kind
    var genre by memory.genre
    var years by memory.years
    var language by memory.language
    var source by memory.source
    val liveSources = remember(plugins, allSources) {
        val enabled = plugins.filter { it.enabled && Capability.LIVE in it.capabilities }.mapTo(mutableSetOf()) { it.id }
        allSources.filter { it.id in enabled }
    }
    val sources = if (kind == WatchKind.LIVE) liveSources else allSources
    fun chooseKind(value: WatchKind) {
        kind = value
        if (value == WatchKind.LIVE) {
            genre = null
            years = null
            // A title-only provider (for example TMDB) must not silently exclude every channel.
            if (liveSources.none { it.id == source }) source = null
        }
    }
    val preferences by repository.preferences.collectAsState()
    val recent by repository.recentSearches.collectAsState()
    val year = remember(clock) { java.time.Instant.ofEpochMilli(clock()).atZone(java.time.ZoneId.systemDefault()).year }
    val query = WatchQuery(text, kind, genre, years, language, source?.let { setOf(it) } ?: emptySet(), preferences.searchSort)
    // A magnet link or an info hash pasted in the box is a torrent the listener has: it opens, it is not searched for.
    val torrent = remember(text) { if (repository.canOpenTorrents) com.cosmotune.watch.torrent.TorrentLinks.parse(text) else null }
    val pickTorrent = if (browse || !repository.canOpenTorrents) null else rememberTorrentFilePicker { bytes -> WatchNav.open(WatchRoute.Torrent(fileKey = WatchTorrentInbox.put(bytes))) }
    val idle = torrent == null && query.browsing && !query.hasFilters && kind != WatchKind.LIVE
    val cached = remember(memory, query) {
        (memory.found?.takeIf { it.query == query } ?: memory.popular[kind]?.takeIf { it.query == query })
    }
    var found by remember(memory, query) { mutableStateOf(cached) }
    val gridState = remember(memory, query) { memory.grid(query) }
    var requested by remember(memory, query) { mutableStateOf<SearchCatalogue?>(null) }
    val listings = remember(repository) { Semaphore(3) }
    var searching by remember(memory, query) { mutableStateOf(false) }
    var retry by remember(memory, query) { mutableIntStateOf(0) }

    fun keep(words: String) = actions.launch { repository.setRecentSearches(WatchSearchRules.remember(repository.recentSearches.value, words)) }
    fun open(summary: TitleSummary) {
        if (query.trimmed.isNotEmpty()) keep(query.trimmed)
        actions.open(summary)
    }
    fun clearFilters() { genre = null; years = null; language = null; source = null }

    LaunchedEffect(memory, query, retry) {
        if (torrent != null) { searching = false; return@LaunchedEffect }
        if (cached?.failed == 0 && retry == 0) { found = cached; searching = false; return@LaunchedEffect }
        searching = true
        if (query.trimmed.isNotEmpty()) {
            val candidates = memory.found?.titles.orEmpty().asSequence() +
                memory.popular.values.asSequence().flatMap { it.titles.asSequence() } +
                repository.continueWatching.value.asSequence().take(80).map { it.summary } +
                repository.myList.value.asSequence().take(160).map { it.summary }
            val instant = WatchDiscovery.instant(query, candidates, year)
            if (instant.isNotEmpty()) found = WatchFound(query, instant)
            delay(220)
        }
        // What has come is shown as it comes: the channels from the list in memory first, then each source's titles as that source
        // answers (each has up to 15 s), so the page never waits for the slowest add-on. "Searching…" stays until the last.
        val answer = try {
            var last: WatchFound? = null
            repository.findAsAnswered(query, year).collect { last = it; if (!it.isEmpty) found = it }
            last ?: WatchFound(query, emptyList())
        }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { found?.takeIf { it.query == query && !it.isEmpty }?.copy(failed = 1) ?: WatchFound(query, emptyList(), failed = 1) }
        if (revision != repository.sessionRevision.value || profile != repository.activeProfile.value) return@LaunchedEffect
        found = answer
        memory.found = answer.takeUnless { it.error }
        if (idle && answer.failed == 0) memory.popular[query.kind] = answer
        searching = false
    }
    LaunchedEffect(memory, query, requested) {
        val page = requested ?: return@LaunchedEffect
        try {
            val before = found ?: return@LaunchedEffect
            val answer = repository.moreSearch(before, page, year)
            if (revision == repository.sessionRevision.value && profile == repository.activeProfile.value) {
                found = answer
                memory.found = answer.takeUnless { it.error }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) {
            found = found?.let { current ->
                current.copy(failed = current.failed.coerceAtLeast(1), catalogues = current.catalogues.map {
                    if (it == page) it.copy(problem = "Couldn’t load") else it
                })
            }
        } finally { requested = null }
    }
    val any = "any"
    val filters = buildList {
        add(CosmoSearchFilter("language", "Language", listOf(CosmoSearchChoice(any, "Any language")) + WatchLanguage.entries.map { CosmoSearchChoice(it.name, it.label) },
            language?.name ?: any) { id -> language = WatchLanguage.entries.firstOrNull { it.name == id } })
        if (kind != WatchKind.LIVE) {
            add(CosmoSearchFilter("genre", "Genre", listOf(CosmoSearchChoice(any, "Any genre")) + WatchGenre.entries.map { CosmoSearchChoice(it.name, it.label) },
                genre?.name ?: any) { id -> genre = WatchGenre.entries.firstOrNull { it.name == id } })
            if (!browse) add(CosmoSearchFilter("year", "Year", listOf(CosmoSearchChoice(any, "Any year")) + WatchYears.entries.map { CosmoSearchChoice(it.name, it.label) },
                years?.name ?: any) { id -> years = WatchYears.entries.firstOrNull { it.name == id } })
        }
        if (!browse && sources.size > 1) add(CosmoSearchFilter("source", "Source", listOf(CosmoSearchChoice(any, "All sources")) + sources.map { CosmoSearchChoice(it.id, it.name) },
            source ?: any) { id -> source = id.takeIf { it != any } })
    }
    val sort = CosmoSearchFilter("sort", "Sort", WatchSort.entries.map { CosmoSearchChoice(it.name, if (it == WatchSort.BEST && query.browsing) "Featured" else it.label) }, preferences.searchSort.name) { id ->
        val chosen = WatchSort.entries.first { it.name == id }
        actions.launch { repository.setPreferences(repository.preferences.value.copy(searchSort = chosen)) }
    }
    val base = if (browse) "watch:browse" else "watch:search"
    val r = found?.takeIf { it.query == query }
    val result = when {
        torrent != null -> "A torrent link"
        searching || r == null -> if (browse) "Loading titles…" else "Searching…"
        r.isEmpty -> null
        browse -> watchTitleCount(r.titles.size)
        idle -> "Popular now"
        else -> "${r.countLabel} · ${r.answered} ${if (r.answered == 1) "source" else "sources"}"
    }
    val largeText = !frame.wide && LocalDensity.current.fontScale > 1.15f
    val tv = LocalWatchTv.current
    val keyboard = LocalSoftwareKeyboardController.current
    // safeDrawing already keeps the grid above the IME. Reclaim the two headings and the
    // second chip row instead of applying the keyboard inset a second time.
    val keyboardHeight = keyboardLift()
    val typing = !browse && keyboardHeight > 0.dp
    val fieldOnly = typing && frame.height - keyboardHeight < 250.dp
    val focusManager = LocalFocusManager.current
    fun finishTyping() {
        keyboard?.hide()
        focusManager.clearFocus()
    }
    val field = remember(memory) { FocusRequester() }
    // Browsing or returning from details should not reopen the keyboard. Tap the field or Search again.
    var requestFocus by remember(memory) { mutableStateOf(false) }
    val again by WatchNav.searchAgain.collectAsState()
    var seenAgain by remember { mutableIntStateOf(again) }
    LaunchedEffect(again) {
        if (!browse && seenAgain != again) {
            seenAgain = again
            text = ""
            requestFocus = true
            gridState.scrollToItem(0)
        }
    }

    // Keep system bars outside the scrollable viewport while editing. In landscape, including
    // the normal extra bottom gutter in the IME inset can leave less room than the field itself.
    val viewport = if (!fieldOnly) Modifier else Modifier.padding(
        top = frame.padding.calculateTopPadding(), bottom = frame.padding.calculateBottomPadding(),
    )
    LaunchedEffect(fieldOnly, frame.height, keyboardHeight) {
        if (fieldOnly && gridState.firstVisibleItemIndex == 0) {
            // Clear the scroll requested for the field's old position below the two headings.
            androidx.compose.runtime.withFrameNanos { }
            gridState.scrollToItem(0)
        }
    }
    Box(Modifier.fillMaxSize().testTag(base)) {
        LazyVerticalGrid(
            watchGridCells(frame), viewport.fillMaxSize().testTag(if (r == null) "$base:loading" else "$base:results"), state = gridState,
            contentPadding = frame.gridPadding(editing = fieldOnly),
            horizontalArrangement = Arrangement.spacedBy(if (frame.wide) 20.dp else 13.dp),
            verticalArrangement = Arrangement.spacedBy(if (typing) 10.dp else if (frame.wide) 23.dp else 18.dp),
        ) {
            item(key = "controls", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    if (!typing) {
                        frame.header?.invoke()
                        val sourcesOn = "${sources.size} ${if (sources.size == 1) "source" else "sources"} on"
                        Row(Modifier.fillMaxWidth().padding(top = if (tv) 4.dp else 18.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OrbitPageHeading(if (browse) "Browse" else "Search", "", fonts, look, Modifier.weight(1f))
                            if (!largeText) {
                                if (browse) WatchFilterMenu(sort, fonts, look, Modifier.widthIn(max = 178.dp))
                                else Text(sourcesOn, style = fonts.body, color = look.dim)
                            }
                        }
                        if (largeText && !browse) Text(sourcesOn, style = fonts.body, color = look.dim)
                    }
                    if (!browse) {
                        SearchBox(text, { text = it }, { if (torrent == null) keep(text) }, field, fonts, look, typing)
                        LaunchedEffect(requestFocus) {
                            if (requestFocus) {
                                field.requestFocus()
                                keyboard?.show()
                                requestFocus = false
                            }
                        }
                    }
                    if (!fieldOnly) DiscoveryFilters(browse, frame.wide, kind, ::chooseKind, filters, sort, fonts, look, typing)
                    if (largeText && browse) WatchFilterMenu(sort, fonts, look, Modifier.padding(top = 10.dp))
                    if (idle && !browse && !fieldOnly) Column(Modifier.testTag("search:idle")) {
                        RecentQueries(recent, fonts, look, onPick = { text = it; finishTyping() }, onRemove = { words ->
                            actions.launch { repository.setRecentSearches(repository.recentSearches.value.filterNot { it == words }) }
                        }, onClear = {
                            if (profile == repository.activeProfile.value && revision == repository.sessionRevision.value) {
                                repository.setRecentSearches(emptyList())
                            }
                        })
                        if (!typing) OrbitChipRow(0.dp, Modifier.padding(top = 10.dp).testTag("watch:browse")) {
                            OrbitLabel("Browse", fonts, look.dim)
                            WATCH_BROWSE_GENRES.forEach { g -> WatchChoice(g.label, false, fonts, look) { genre = g } }
                            WATCH_BROWSE_LANGUAGES.forEach { l -> WatchChoice(l.label, false, fonts, look) { language = l } }
                            WATCH_BROWSE_YEARS.forEach { y -> WatchChoice(y.name(year), false, fonts, look) { years = y } }
                        }
                        if (!typing && pickTorrent != null) {
                            WatchCardChip("Open a .torrent file", look.ink, fonts, onClick = pickTorrent, icon = CosmoIcons.Download,
                                modifier = Modifier.padding(top = 10.dp))
                            Text("Or paste a magnet link in the box.", style = fonts.body, color = look.dim, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    if (result != null && !fieldOnly) Text(result, style = fonts.body, color = look.dim,
                        modifier = Modifier.padding(top = if (tv || typing) 8.dp else 18.dp).testTag("search:count"))
                }
            }
            if (torrent != null) {
                item(key = "torrent", span = { GridItemSpan(maxLineSpan) }) {
                    WatchMessage("Torrent", torrent.name ?: "A torrent link",
                        "Open it to see the files inside, play any of them or download them.", fonts, look,
                        action = "Open", onAction = { WatchNav.open(WatchRoute.Torrent(text = text.trim())) })
                }
                return@LazyVerticalGrid
            }
            if (r == null) return@LazyVerticalGrid
            if (!searching && r.error) {
                item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                    val message = r.catalogues.mapNotNull { c -> c.problem?.let { "${c.label} · $it" } }
                        .joinToString("\n", limit = 3).ifEmpty { "Your sources didn't answer. Check the connection." }
                    WatchMessage(if (browse) "Browse" else "Search", "Couldn’t load titles", message,
                        fonts, look, Modifier.testTag("search:error"), action = "Try again", onAction = { retry++ })
                }
                return@LazyVerticalGrid
            }
            if (!searching && r.isEmpty && r.catalogues.none { it.next != null }) {
                item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                    val reset = query.hasFilters || kind != WatchKind.ALL
                    val configure = !reset && query.browsing
                    WatchMessage(if (browse) "Browse" else "Search", if (text.isBlank()) "Nothing found" else "No results for “${query.trimmed}”",
                        r.leftOutNote ?: if (configure) "Check that your sources are enabled." else "Try other words or fewer filters.",
                        fonts, look, Modifier.testTag("search:empty"),
                        action = if (reset) "Clear filters" else if (configure) "Open Plugins" else "Clear search",
                        onAction = {
                            when {
                                reset -> { clearFilters(); chooseKind(WatchKind.ALL) }
                                configure -> WatchNav.go(WatchTab.PLUGINS)
                                else -> text = ""
                            }
                        })
                }
                return@LazyVerticalGrid
            }
            if (!typing) r.leftOutNote?.let { note ->
                item(key = "search:left-out", span = { GridItemSpan(maxLineSpan) }) {
                    Text(note, style = fonts.body, color = look.dim, modifier = Modifier.padding(start = 4.dp).testTag("watch:search:left-out"))
                }
            }
            val pages = r.catalogues.filter { it.next != null }
            fun androidx.compose.foundation.lazy.grid.LazyGridScope.pageControls(errors: Boolean) {
                pages.filter { (it.problem != null) == errors }.forEach { page ->
                    item(key = "page:${page.source.length}:${page.source}:${page.id}", span = { GridItemSpan(maxLineSpan) }) {
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(listOfNotNull(page.label, page.problem).joinToString(" · "),
                                style = fonts.body, color = look.dim, modifier = Modifier.padding(top = 8.dp))
                            WatchCardChip(
                                if (requested == page) "Checking…" else if (errors) "Retry" else "More results",
                                look.ink, fonts, onClick = { requested = page }, enabled = !searching && requested == null,
                                modifier = Modifier.testTag("$base:page:${page.source}:${page.id}"))
                        }
                    }
                }
            }
            if (!typing) pageControls(true)
            if (r.channels.isNotEmpty() && r.titles.isNotEmpty()) {
                item(key = "search:channel-shortcut", span = { GridItemSpan(maxLineSpan) }) {
                    val label = if (r.channels.size == 1) "Show 1 channel" else "Show ${r.channels.size} channels"
                    OrbitSelectChip(label, false, fonts, look, onClick = { chooseKind(WatchKind.LIVE) },
                        modifier = Modifier.testTag("watch:search:show-channels"), haptic = false)
                }
            }
            items(r.titles, key = { "t:" + it.key.value }) { s ->
                val returning = watchReturnFocus(memory.returnTitle == s.key.value) { memory.returnTitle = null }
                WatchPoster(s, fonts, look, modifier = returning) {
                    if (typing) finishTyping()
                    memory.returnTitle = s.key.value
                    open(s)
                }
            }
            if (typing) pageControls(true)
            pageControls(false)
            if (r.channels.isNotEmpty()) {
                item(key = "search:channels", span = { GridItemSpan(maxLineSpan) }) {
                    OrbitLabel("Channels", fonts, look.dim, Modifier.padding(start = 4.dp, top = if (r.titles.isEmpty()) 0.dp else 8.dp))
                }
                items(r.channels, key = { "c:" + it.key.value }, span = { GridItemSpan(maxLineSpan) }) { channel ->
                    val item by produceState(LiveNowItem(channel), repository, channel) {
                        value = LiveNowItem(channel)
                        try {
                            listings.withPermit { withTimeoutOrNull(4_000) { repository.nowNext(channel) } }?.let { value = it }
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { /* The channel can still play without a listing. */ }
                    }
                    LiveRow(item, fonts, look, clock) {
                        if (typing) finishTyping()
                        if (query.trimmed.isNotEmpty()) keep(query.trimmed)
                        actions.playChannel(channel)
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoveryFilters(
    browse: Boolean, wide: Boolean, kind: WatchKind, choose: (WatchKind) -> Unit, filters: List<CosmoSearchFilter>,
    sort: CosmoSearchFilter, fonts: OrbitFonts, look: OrbitLook, typing: Boolean,
) {
    val tv = LocalWatchTv.current
    val gap = if (tv) 8.dp else 16.dp
    val kinds = if (browse) listOf(WatchKind.ALL, WatchKind.FILMS, WatchKind.SERIES) else WatchKind.entries
    if (typing) {
        OrbitChipRow(0.dp, Modifier.padding(top = 8.dp).testTag("search:kinds")) {
            kinds.forEach { value -> WatchChoice(value.label, value == kind, fonts, look) { choose(value) } }
            filters.forEach { WatchFilterMenu(it, fonts, look) }
            if (kind != WatchKind.LIVE) WatchFilterMenu(sort, fonts, look)
        }
        return
    }
    if (wide && browse) {
        Row(Modifier.fillMaxWidth().padding(top = gap), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            kinds.forEach { value -> WatchChoice(value.label, value == kind, fonts, look) { choose(value) } }
            Spacer(Modifier.weight(1f))
            filters.forEach { WatchFilterMenu(it, fonts, look) }
        }
        return
    }
    if (browse) {
        Row(Modifier.fillMaxWidth().padding(top = gap), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            kinds.forEach { value -> WatchChoice(value.label, value == kind, fonts, look, Modifier.weight(1f)) { choose(value) } }
        }
        Row(Modifier.fillMaxWidth().padding(top = gap), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            filters.forEach { WatchFilterMenu(it, fonts, look, Modifier.weight(1f), fill = true) }
        }
    } else {
        OrbitChipRow(0.dp, Modifier.padding(top = gap).testTag("search:kinds")) {
            kinds.forEach { value -> WatchChoice(value.label, value == kind, fonts, look) { choose(value) } }
        }
        OrbitChipRow(0.dp, Modifier.padding(top = 10.dp).testTag("search:filters")) {
            filters.take(2).forEach { WatchFilterMenu(it, fonts, look) }
            if (kind != WatchKind.LIVE) WatchFilterMenu(sort, fonts, look)
            filters.drop(2).forEach { WatchFilterMenu(it, fonts, look) }
        }
    }
}

@Composable
private fun SearchBox(
    text: String, change: (String) -> Unit, submit: () -> Unit, field: FocusRequester, fonts: OrbitFonts, look: OrbitLook, typing: Boolean,
) {
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val manager = LocalFocusManager.current
    val shape = RoundedCornerShape(16.dp)
    val style = fonts.body.copy(fontSize = 16.sp, lineHeight = 22.sp)
    Row(
        Modifier.fillMaxWidth().padding(top = if (typing) 6.dp else 14.dp).heightIn(min = 52.dp).clip(shape).background(look.chip)
            .border(if (focused) 2.dp else 1.dp, if (focused) look.accent else look.ink.copy(alpha = 0.1f), shape)
            .clickable { field.requestFocus(); keyboard?.show() }.padding(start = 14.dp, end = 6.dp).testTag("search:field"),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(CosmoIcons.Search, null, tint = look.dim, modifier = Modifier.size(21.dp))
        BasicTextField(
            value = text, onValueChange = change, singleLine = true,
            modifier = Modifier.weight(1f).focusRequester(field).onFocusChanged { focused = it.isFocused }.padding(vertical = 8.dp),
            textStyle = style.copy(color = look.ink), cursorBrush = SolidColor(look.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { submit(); keyboard?.hide(); manager.clearFocus() }),
            decorationBox = { input ->
                Box {
                    if (text.isEmpty()) Text("Films, series and channels", style = style, color = look.dim,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    input()
                }
            },
        )
        if (text.isNotEmpty()) OrbitRoundButton(CosmoIcons.Close, "Clear search", look.ink, { change("") }, bare = true)
        if (typing) OrbitRoundButton(CosmoIcons.ChevronDown, "Hide keyboard", look.ink, {
            keyboard?.hide()
            manager.clearFocus()
        }, bare = true)
    }
}

@Composable
private fun RecentQueries(
    recent: List<String>, fonts: OrbitFonts, look: OrbitLook, onPick: (String) -> Unit,
    onRemove: (String) -> Unit, onClear: suspend () -> Unit,
) {
    val undo = LocalOrbitUndo.current
    var hidden by remember { mutableStateOf(false) }
    if (recent.isEmpty() || hidden) return
    OrbitChipRow(0.dp, Modifier.padding(top = 12.dp).testTag("search:recent")) {
        OrbitLabel("Recent", fonts, look.dim)
        recent.forEach { words ->
            RecentChip(CosmoRecent(words, words), fonts, look, { onPick(words) }, { onRemove(words) })
        }
        WatchCardChip("Clear", look.ink, fonts, modifier = Modifier.testTag("search:recent:clear"), onClick = {
            undo.removeAfterUndo("recent searches", hide = { hidden = true }, restore = { hidden = false },
                commit = { onClear(); hidden = false })
        })
    }
}
