package com.cosmotune.ui.search

import androidx.compose.material.icons.rounded.Mic

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.design.SearchHighlight
import com.cosmotune.design.Springs
import com.cosmotune.ui.browse.CosmoBrowse
import com.cosmotune.ui.components.CosmoIconButton
import com.cosmotune.ui.components.CosmoIconButtonStyle
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.Disc
import com.cosmotune.ui.orbit.OrbitChipRow
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitSearchPill
import com.cosmotune.ui.orbit.OrbitSelectChip
import com.cosmotune.ui.orbit.OrbitSongRow
import com.cosmotune.ui.orbit.OrbitSongRowFor
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.orbit.orbitRecordGrid
import com.cosmotune.ui.theme.CosmoSpacing
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.theme.LocalCosmoType
import com.cosmotune.ui.theme.LocalReducedMotion
import com.cosmotune.music.data.model.BrowseItem
import com.cosmotune.music.data.model.SearchFilter
import com.cosmotune.music.data.model.SearchHistoryEntity
import com.cosmotune.music.data.model.SearchResult
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.UiState
import com.cosmotune.music.data.model.playingRowMatcher
import com.cosmotune.music.sharedui.resources.Res
import com.cosmotune.music.sharedui.resources.cosmo_search_use
import com.cosmotune.music.sharedui.resources.recent_search_remove
import com.cosmotune.music.sharedui.resources.search_empty
import com.cosmotune.music.sharedui.resources.search_hint
import com.cosmotune.music.sharedui.resources.search_library_hint
import com.cosmotune.music.sharedui.resources.search_addons_hint
import com.cosmotune.music.sharedui.resources.search_addons_no_results
import com.cosmotune.music.sharedui.resources.search_library_no_results
import com.cosmotune.music.ui.components.MessageState
import com.cosmotune.music.ui.components.songListSkeleton
import org.jetbrains.compose.resources.stringResource
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.testTag
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.music.data.model.BrowseType

/**
 * The sources Search can ask (YouTube, the library, the add-ons): their names in [SearchSource] order, the one chosen, and what
 * choosing one does. Drawn as one chip at the end of the search field ("YouTube ▾") that opens the menu of them.
 */
class SearchSources(val options: List<String>, val selected: Int, val onSelect: (Int) -> Unit)

/**
 * Search in Orbit, with Explore inside it (the Music board's 2a and 2b): one page that is, by what the field holds, the idle page
 * (recent searches as one sideways row of chips, then Explore's moods and genres as 56 dp colour tiles), the suggestions while typing,
 * or the results. It takes [SearchSwitch]'s parameters, [browse] being Explore's moods and genres that the root hands over; without
 * it the idle page has recent searches only.
 *
 * A fixed column stands above the list: the search pill (when [showField]) with the source chip ([sources]) at its end, and under it
 * one row of chips: the filters with their counts once there is a result set to narrow, then the "Search in" choices. The list under
 * it takes the bottom of [contentPadding].
 */
@Composable
fun CosmoSearch(
    query: String,
    onQueryChange: (String) -> Unit,
    filter: SearchFilter,
    currentSong: Song?,
    isPlaying: Boolean,
    onFilterChange: (SearchFilter) -> Unit,
    results: UiState<List<SearchResult>>?,
    loadingMore: Boolean,
    onLoadMore: () -> Unit,
    listState: LazyListState,
    scrollResetTrigger: Int,
    focusRequested: Boolean,
    onFocusHandled: () -> Unit,
    onSongClick: (List<Song>, Int) -> Unit,
    onSongLongPress: (Song) -> Unit,
    onSongSwipe: (Song) -> Unit,
    onTopResultPlay: (Song) -> Unit,
    onTopResultPlaylist: (Song) -> Unit,
    onBrowseClick: (BrowseItem) -> Unit,
    onBrowseLongPress: ((BrowseItem) -> Unit)? = null,
    history: List<SearchHistoryEntity>,
    suggestions: List<String>,
    typeaheadResults: List<SearchResult>,
    onSubmit: () -> Unit,
    onSuggestionClick: (String) -> Unit,
    onHistoryClick: (SearchHistoryEntity) -> Unit,
    onHistoryRemove: (String) -> Unit,
    onHistoryClear: () -> Unit,
    onTypeaheadLongPress: ((Song) -> Unit)? = null,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues,
    topPadding: Dp,
    showField: Boolean = true,
    searchingLibrary: Boolean = false,
    libraryResults: UiState<List<Song>>? = null,
    onLibrarySongClick: (List<Song>, Int) -> Unit = onSongClick,
    sources: SearchSources? = null,
    searchingAddons: Boolean = false,
    addonResults: UiState<List<Song>>? = null,
    addonHistory: List<String> = emptyList(),
    onAddonHistoryClick: (String) -> Unit = {},
    onAddonHistoryRemove: (String) -> Unit = {},
    onAddonHistoryClear: () -> Unit = {},
    onAddonSongClick: (List<Song>, Int) -> Unit = onSongClick,
    searchIn: com.cosmotune.ui.search.SearchInState? = null,
    myLibrary: MyLibraryScope? = null,
    browse: CosmoBrowse? = null,
    ensureRecognitionMic: ((Boolean) -> Unit) -> Unit = { it(true) },
    mediaFinder: (@Composable (String, () -> Unit) -> Unit)? = null,
) {
    val searchFocus = rememberCosmoSearchFocus(focusOnOpen = false)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val fonts = orbitFonts()
    val look = orbitLook()
    var recognitionOpen by remember { mutableStateOf(false) }
    var finderOpen by remember { mutableStateOf(false) }
    if (finderOpen) mediaFinder?.invoke(query) { finderOpen = false }
    if (recognitionOpen) {
        com.cosmotune.ui.settings.SongRecognitionDialog(
            onClose = { recognitionOpen = false },
            onPlay = { songs, index -> recognitionOpen = false; onSongClick(songs, index) },
            ensureMicrophone = ensureRecognitionMic,
        )
    }

    // The three effects and the two flags that follow are the old screen's (`com.cosmotune.music.ui.screens.SearchScreen`), copied
    // as they are: what they do is the page's behaviour, and the new look only changes how it is drawn.
    // Tapping the search tab from the nav bar sets focusRequested;
    // respond by focusing the field and opening the keyboard.
    LaunchedEffect(focusRequested) {
        if (focusRequested && showField) {
            // The page opens the field wherever it stands: on the page, or in the phone's dock.
            searchFocus.request()
            onFocusHandled()
        }
    }
    // Search keeps one list state while its contents change. Reset it for each
    // new request so choosing a recent search cannot inherit the history's
    // previous scroll position (or a previous result page's position).
    LaunchedEffect(scrollResetTrigger) {
        if (scrollResetTrigger > 0) listState.scrollToItem(0)
    }
    // A non-empty suggestion list means the field is mid-edit: nothing below it is worth showing while it is up, the results are
    // for whatever was searched before this edit began, and so are the filter chips above them.
    val suggesting = suggestions.isNotEmpty() && !searchingLibrary && !searchingAddons
    // Live media results arrive from the parallel typeahead pipeline; show them only while the user is still typing.
    val showTypeahead = typeaheadResults.isNotEmpty() && suggesting
    LaunchedEffect(listState, results, loadingMore, searchingLibrary, searchingAddons) {
        if (results !is UiState.Success || searchingLibrary || searchingAddons) return@LaunchedEffect
        snapshotFlow {
            val layout = listState.layoutInfo
            (layout.visibleItemsInfo.lastOrNull()?.index ?: -1) to layout.totalItemsCount
        }.collect { (lastVisible, total) ->
            if (!loadingMore && total > 0 && lastVisible >= total - 4) onLoadMore()
        }
    }

    val lists = rememberBrowseLists(browse?.state)
    val actions = SearchRowActions(
        currentSong = currentSong,
        isPlaying = isPlaying,
        onSongClick = onSongClick,
        onSongLongPress = onSongLongPress,
        onSongSwipe = onSongSwipe,
        onTopResultPlay = onTopResultPlay,
        onTopResultPlaylist = onTopResultPlaylist,
        onBrowseClick = onBrowseClick,
        onBrowseLongPress = onBrowseLongPress,
    )
    // "In my library" (the board's 6a): the words looked for in what you keep, not on YouTube. YouTube's source only.
    val libraryScope = myLibrary?.takeIf { !searchingLibrary && !searchingAddons }
    val inMyLibrary = libraryScope?.on == true
    val libraryFound = if (inMyLibrary) remember(query, filter, libraryScope?.library) { searchMyLibrary(query, filter, requireNotNull(libraryScope).library) } else emptyList()
    val counts = rememberFilterCounts(query, filter, results)
    val status: CosmoSearchStatus = when {
        searchingLibrary -> songsStatus(libraryResults, retry = null, empty = stringResource(Res.string.search_library_no_results, query.trim()))
        searchingAddons -> when {
            addonResults == null && query.isBlank() -> CosmoSearchStatus.Idle
            searchIn?.progress != null -> CosmoSearchStatus.Results(0, "Your add-ons, source by source")
            else -> songsStatus(addonResults, retry = onSubmit, empty = stringResource(Res.string.search_addons_no_results, query.trim()))
        }
        suggesting -> CosmoSearchStatus.Typing
        inMyLibrary -> when {
            query.isBlank() -> CosmoSearchStatus.Idle
            libraryFound.isEmpty() -> CosmoSearchStatus.Empty("Nothing in your library matches “${query.trim()}”")
            else -> CosmoSearchStatus.Results(libraryFound.size, searchCountLabel(libraryFound.size) + " in your library")
        }
        results == null -> CosmoSearchStatus.Idle
        results is UiState.Loading -> CosmoSearchStatus.Searching
        results is UiState.Error -> CosmoSearchStatus.Failed(results.message, onSubmit)
        results is UiState.Success && results.data.isEmpty() -> CosmoSearchStatus.Empty()
        else -> CosmoSearchStatus.Results((results as UiState.Success).data.size)
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val wide = maxWidth.value >= WIDE_SEARCH_DP
        val side = if (wide) 28.dp else 16.dp
        val (columns, cell) = orbitRecordGrid(maxWidth, side)
        val page = SearchPage(fonts, look, side, wide, columns, cell)
        val tiles = tileColumns(maxWidth.value, side.value)
        val bottom = contentPadding.calculateBottomPadding()
        // The kinds are YouTube's categories: the Library source and the add-ons have none.
        val youtube = !searchingLibrary && !searchingAddons
        CosmoSearchPage(
            eyebrow = "Music",
            query = query,
            onQueryChange = onQueryChange,
            onSubmit = onSubmit,
            placeholder = stringResource(
                when {
                    searchingLibrary -> Res.string.search_library_hint
                    searchingAddons -> Res.string.search_addons_hint
                    else -> Res.string.search_hint
                },
            ),
            status = status,
            modifier = Modifier,
            mode = com.cosmotune.design.AppMode.MUSIC,
            focus = searchFocus,
            contentPadding = PaddingValues(top = topPadding, bottom = bottom),
            showField = showField,
            fieldTrailing = sources?.let { { SourceChip(it, page) } },
            kinds = if (youtube) FILTER_ENTRIES.map { CosmoSearchChoice(it.name, it.label, if (inMyLibrary) null else counts[it]) } else emptyList(),
            kind = filter.name,
            onKind = { name -> SearchFilter.entries.firstOrNull { it.name == name }?.let(onFilterChange) },
            extraChips = {
                if (mediaFinder != null) OrbitSelectChip("Search everywhere", false, fonts, look, {
                    keyboardController?.hide()
                    focusManager.clearFocus()
                    finderOpen = true
                }, icon = CosmoIcons.Library)
                libraryScope?.let { scope ->
                    OrbitSelectChip("In my library", scope.on, fonts, look, { scope.onToggle(!scope.on) }, icon = CosmoIcons.Library,
                        modifier = Modifier.testTag("search:in-my-library"))
                }
                OrbitSelectChip("Recognize music", false, fonts, look, {
                    keyboardController?.hide()
                    focusManager.clearFocus()
                    recognitionOpen = true
                }, icon = androidx.compose.material.icons.Icons.Rounded.Mic)
            },
            trailingChips = if (searchIn != null && !searchingLibrary) ({ SearchInChipsInRow(searchIn) }) else null,
            recents = if (searchingAddons) {
                CosmoSearchRecents(addonHistory.map { CosmoRecent(it, it) }, onPick = { onAddonHistoryClick(it.title) },
                    onRemove = { onAddonHistoryRemove(it.title) }, onClear = onAddonHistoryClear)
            } else {
                CosmoSearchRecents(history.map { CosmoRecent(it.id, it.title, it.artworkUrl, it.subtitle.substringBefore('•').trim().takeIf { kind -> kind.isNotEmpty() }) },
                    onPick = { recent -> history.firstOrNull { it.id == recent.id }?.let(onHistoryClick) },
                    onRemove = { onHistoryRemove(it.id) }, onClear = onHistoryClear)
            },
            // Explore's moods and genres, under their own headings.
            browseTitle = "",
            browse = browse?.takeIf { !searchingAddons }?.let { explore -> { _ ->
                browseTiles(state = explore.state, lists = lists, onOpen = explore.onOpen, onRetry = explore.onRetry, columns = tiles, side = page.side,
                    fonts = page.fonts, look = page.look, together = true)
            } },
            typing = { listModifier, _ ->
                LazyColumn(listModifier, contentPadding = PaddingValues(bottom = bottom)) {
                    suggestionRows(
                        query = query,
                        suggestions = suggestions,
                        // Picking one is done typing, so the keyboard comes down with it and the results get the whole screen.
                        onClick = { term ->
                            onSuggestionClick(term)
                            focusManager.clearFocus()
                        },
                        onFill = onQueryChange,
                    )
                    if (showTypeahead) {
                        typeaheadRows(
                            typeaheadResults = typeaheadResults,
                            actions = actions,
                            onTypeaheadLongPress = onTypeaheadLongPress,
                            page = page,
                        )
                    }
                }
            },
        ) { listModifier, _ ->
            LazyColumn(state = listState, modifier = listModifier, contentPadding = PaddingValues(bottom = bottom)) {
                when {
                    searchingLibrary -> libraryRows(
                        query = query.trim(),
                        results = libraryResults,
                        currentSong = currentSong,
                        isPlaying = isPlaying,
                        onSongClick = onLibrarySongClick,
                        onSongLongPress = onSongLongPress,
                        onSongSwipe = onSongSwipe,
                        page = page,
                    )
                    searchingAddons -> if (searchIn?.progress != null) {
                        // Source by source, each with its own state, as the answers come in.
                        addonSourceSections(searchIn.progress, searchIn, "addon", cosmo = true) { tracks, index, song ->
                            val current = playingRowMatcher(tracks, currentSong)(song)
                            OrbitSongRowFor(
                                song = song,
                                fonts = fonts,
                                look = look,
                                onClick = { onAddonSongClick(tracks, index) },
                                modifier = Modifier.padding(horizontal = side),
                                onLongClick = { onSongLongPress(song) },
                                onSwipe = { onSongSwipe(song) },
                                now = current,
                                playing = isPlaying && current,
                                showSourceQuality = true,
                            )
                        }
                    } else {
                        libraryRows(
                            query = query.trim(),
                            results = addonResults,
                            currentSong = currentSong,
                            isPlaying = isPlaying,
                            onSongClick = onAddonSongClick,
                            onSongLongPress = onSongLongPress,
                            onSongSwipe = onSongSwipe,
                            page = page,
                            addons = true,
                        )
                    }
                    inMyLibrary -> resultRows(rows = libraryFound, query = query, filter = filter, page = page, loadingMore = false, actions = actions)
                    results is UiState.Success -> resultRows(
                        rows = results.data,
                        query = query,
                        filter = filter,
                        page = page,
                        loadingMore = loadingMore,
                        actions = actions,
                    )
                    else -> Unit
                }
            }
        }
    }
}

/**
 * Music's "In my library" scope chip: whether it is [on], what turning it on or off does, and the [library] it then searches (the
 * liked and added songs, the downloads, the saved albums, playlists and artists).
 */
class MyLibraryScope(val on: Boolean, val onToggle: (Boolean) -> Unit, val library: MyLibrary)

/**
 * A source that answers with songs (the Library folder, the add-ons) as the page's state; [retry] asks again where that helps,
 * [empty] is what it says when nothing matched.
 */
private fun songsStatus(state: UiState<List<Song>>?, retry: (() -> Unit)?, empty: String): CosmoSearchStatus = when (state) {
    null -> CosmoSearchStatus.Idle
    UiState.Loading -> CosmoSearchStatus.Searching
    is UiState.Error -> if (retry != null) CosmoSearchStatus.Failed(state.message, retry) else CosmoSearchStatus.Empty(state.message)
    is UiState.Success -> if (state.data.isEmpty()) CosmoSearchStatus.Empty(empty) else CosmoSearchStatus.Results(state.data.size)
}

// ---------------------------------------------------------------------------------------------------------------------------
// the filters

/** The order of the kind chips: the board's (All, Songs, Albums, Artists, Playlists, Videos); a filter added later goes last. */
private val FILTER_ORDER = listOf(SearchFilter.ALL, SearchFilter.SONGS, SearchFilter.ALBUMS, SearchFilter.ARTISTS, SearchFilter.PLAYLISTS, SearchFilter.VIDEOS)

/** Every filter the search offers, in [FILTER_ORDER]. */
private val FILTER_ENTRIES: List<SearchFilter> = SearchFilter.entries.sortedBy { FILTER_ORDER.indexOf(it).let { i -> if (i < 0) Int.MAX_VALUE else i } }

/**
 * How many of each kind the search found (namida's "Tracks 10 · Albums 1"): counted from the page of "All" for this query, and kept
 * while a filter narrows it (a filter's own page then counts its own kind). "All" itself carries no count. A new query starts over.
 */
@Composable
private fun rememberFilterCounts(query: String, filter: SearchFilter, results: UiState<List<SearchResult>>?): Map<SearchFilter, Int> {
    val counts = remember(query.trim()) { androidx.compose.runtime.mutableStateMapOf<SearchFilter, Int>() }
    val rows = (results as? UiState.Success)?.data
    LaunchedEffect(rows, filter) {
        if (rows == null) return@LaunchedEffect
        if (filter == SearchFilter.ALL) {
            searchKindCounts(rows).forEach { (kind, n) -> counts[kind] = n }
        } else counts[filter] = rows.size
    }
    return counts
}

/** The filters and how many of the page of "All"'s [rows] each would show. */
internal fun searchKindCounts(rows: List<SearchResult>): Map<SearchFilter, Int> {
    val browse = rows.filterIsInstance<SearchResult.Browse>()
    val songs = rows.count { (it is SearchResult.Track || it is SearchResult.TopTrack) && !it.isVideoRow() }
    return buildMap {
        put(SearchFilter.SONGS, songs)
        put(SearchFilter.VIDEOS, rows.count { it.isVideoRow() })
        put(SearchFilter.ALBUMS, browse.count { it.item.type == BrowseType.ALBUM })
        put(SearchFilter.ARTISTS, browse.count { it.item.type == BrowseType.ARTIST })
        put(SearchFilter.PLAYLISTS, browse.count { it.item.type == BrowseType.PLAYLIST })
    }
}

private fun SearchResult.isVideoRow(): Boolean = when (this) {
    is SearchResult.TopTrack -> song.isVideo
    is SearchResult.Track -> song.isVideo
    is SearchResult.Browse -> false
}

/** The source chip at the end of the field: the chosen source and a chevron, on the page's ground; it opens the menu of sources. */
@Composable
private fun SourceChip(sources: SearchSources, page: SearchPage) {
    var open by remember { mutableStateOf(false) }
    val label = sources.options.getOrNull(sources.selected).orEmpty()
    Box {
        Row(
            Modifier.height(40.dp).clip(CircleShape).background(page.look.ground).clickable(role = Role.Button, onClickLabel = "Search in") { open = true }
                .padding(start = 13.dp, end = 10.dp).testTag("search:source"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = page.fonts.chip.copy(fontSize = 13.sp), color = page.look.ink, maxLines = 1)
            Spacer(Modifier.width(4.dp))
            Icon(CosmoIcons.ChevronDown, contentDescription = null, tint = page.look.ink, modifier = Modifier.size(16.dp))
        }
        OrbitMenu(
            open = open, onDismiss = { open = false },
            items = sources.options.mapIndexed { index, option -> OrbitMenuItem(option, selected = index == sources.selected) { sources.onSelect(index) } },
            fonts = page.fonts, look = page.look, header = "Search in", width = 220.dp,
        )
    }
}

// ---------------------------------------------------------------------------------------------------------------------------
// typing

/**
 * What YouTube would complete the half-typed query to, in place of the results (`searchTyping`). The first suggestion is the text
 * as typed, put there by the view model, and is skipped: it is already in the field. At most three follow.
 */
private fun LazyListScope.suggestionRows(
    query: String,
    suggestions: List<String>,
    onClick: (String) -> Unit,
    onFill: (String) -> Unit,
) {
    // A list-level inset, not padding inside the first row, so the gap under the field is stable whatever that row shows.
    item(key = "suggestions:top-inset") { Spacer(Modifier.height(8.dp)) }
    itemsIndexed(suggestions.drop(1).take(3), key = { index, term -> "suggest:$index:$term" }) { _, term ->
        SuggestionRow(term = term, typed = query, onClick = { onClick(term) }, onFill = { onFill(term) })
    }
}

/**
 * One suggestion: a magnifier, the text with the part that was typed in weight 700, and an arrow that puts the suggestion in the
 * field to carry on typing from it. Tapping the text searches it.
 */
@Composable
private fun SuggestionRow(term: String, typed: String, onClick: () -> Unit, onFill: () -> Unit) {
    val palette = LocalCosmoColors.current.palette
    val type = LocalCosmoType.current
    val text = remember(term, typed) {
        val (bold, rest) = SearchHighlight.split(term, typed)
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(bold) }
            append(rest)
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick)
            // The arrow's 48 dp target ends 4 dp from the edge, so its glyph stands near the page margin.
            .padding(start = CosmoSpacing.margin, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(CosmoIcons.Search, contentDescription = null, tint = Color(palette.textTertiary), modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(14.dp))
        Text(
            text = text,
            style = type.forText(
                TextStyle(fontFamily = type.textFamily, fontWeight = FontWeight.Normal, fontSize = 15.5.sp, lineHeight = 15.5.sp * 1.3f),
                term,
            ),
            color = Color(palette.textPrimary),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        CosmoIconButton(
            icon = FillArrow,
            contentDescription = stringResource(Res.string.cosmo_search_use, term),
            onClick = onFill,
            style = CosmoIconButtonStyle.PLAIN,
            size = 40.dp,
        )
    }
}

/** The arrow of "use this suggestion": `CosmoIcons.ArrowLeft` turned 45 degrees, so it points up and to the left, at the field. */
private val FillArrow: ImageVector by lazy {
    val arrow = CosmoIcons.ArrowLeft
    ImageVector.Builder(
        name = "arrow-up-left",
        defaultWidth = arrow.defaultWidth,
        defaultHeight = arrow.defaultHeight,
        viewportWidth = arrow.viewportWidth,
        viewportHeight = arrow.viewportHeight,
    ).apply {
        addGroup(name = "turn", rotate = 45f, pivotX = arrow.viewportWidth / 2f, pivotY = arrow.viewportHeight / 2f)
        for (node in arrow.root) {
            if (node !is VectorPath) continue
            addPath(
                pathData = node.pathData,
                pathFillType = node.pathFillType,
                fill = node.fill,
                stroke = node.stroke,
                strokeLineWidth = node.strokeLineWidth,
                strokeLineCap = node.strokeLineCap,
                strokeLineJoin = node.strokeLineJoin,
                strokeLineMiter = node.strokeLineMiter,
            )
        }
        clearGroup()
    }.build()
}


/**
 * Live media hits under the suggestions, while the user is still typing, as "Top hits": songs play on a tap and open the song
 * menu on a hold, the rest open their page.
 */
private fun LazyListScope.typeaheadRows(
    typeaheadResults: List<SearchResult>,
    actions: SearchRowActions,
    onTypeaheadLongPress: ((Song) -> Unit)?,
    page: SearchPage,
) {
    item(key = "typeahead:title") { OrbitLabel("Top hits", page.fonts, page.look.dim, Modifier.padding(start = page.side + 6.dp, top = 18.dp, bottom = 8.dp)) }
    val isCurrentRow = playingRowMatcher(
        typeaheadResults.mapNotNull { (it as? SearchResult.Track)?.song ?: (it as? SearchResult.TopTrack)?.song },
        actions.currentSong,
    )
    items(typeaheadResults, key = { result ->
        when (result) {
            is SearchResult.Track -> "ta:track:${result.song.videoId}"
            is SearchResult.Browse -> "ta:browse:${result.item.browseId}"
            is SearchResult.TopTrack -> "ta:top:${result.song.videoId}"
        }
    }) { result ->
        val m = Modifier.padding(horizontal = page.side)
        when (result) {
            is SearchResult.Track -> TypeaheadSong(result.song, actions, onTypeaheadLongPress, isCurrentRow(result.song), page, m)
            is SearchResult.TopTrack -> TypeaheadSong(result.song, actions, onTypeaheadLongPress, isCurrentRow(result.song), page, m)
            is SearchResult.Browse -> BrowseListRow(item = result.item, onClick = { actions.onBrowseClick(result.item) }, onLongPress = null, page = page, modifier = m)
        }
    }
}

@Composable
private fun TypeaheadSong(song: Song, actions: SearchRowActions, onLongPress: ((Song) -> Unit)?, current: Boolean, page: SearchPage, modifier: Modifier) {
    OrbitSongRowFor(
        song = song,
        fonts = page.fonts,
        look = page.look,
        onClick = { actions.onTopResultPlay(song) },
        modifier = modifier,
        onLongClick = onLongPress?.let { held -> { held(song) } },
        onSwipe = { actions.onSongSwipe(song) },
        now = current,
        playing = actions.isPlaying && current,
    )
}
