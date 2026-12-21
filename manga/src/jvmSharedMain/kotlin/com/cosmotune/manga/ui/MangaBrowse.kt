@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.cosmotune.manga.ui

import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.rounded.PushPin

import com.cosmotune.cache.CacheCodec
import com.cosmotune.cache.PageCache
import com.cosmotune.cache.SLOW_FRESH_MS
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cosmotune.manga.data.*
import com.cosmotune.ui.collectAsUiState
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.kit.KitSheet
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.orbit.OrbitSongRow
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import androidx.compose.foundation.shape.CircleShape
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One source's catalogue as it loads page by page: what is shown, the next offset, and what went wrong. */
internal class SourceCatalogue {
    var results by mutableStateOf(emptyList<MangaBook>())
    var next by mutableStateOf<Int?>(0)
    var requested by mutableIntStateOf(0)
    var retry by mutableIntStateOf(0)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var verificationAddress by mutableStateOf<String?>(null)
    var generation = 0
    /** The [retry] last served: a newer one asks the source again whatever the age of the first page shown. */
    var servedRetry = 0

    fun loadMore() { val offset = next ?: return; if (!loading && offset != requested) requested = offset }
    fun retryNow() { requested = 0; retry++ }
}

/** [sourceId]'s catalogue for [query] (blank: the source's own first pages). A changed configuration (another language) starts again. */
@Composable
internal fun rememberSourceCatalogue(repository: MangaRepository, sourceId: String, query: String): SourceCatalogue {
    val library by repository.store.state.collectAsState()
    val configuration = library.sources.find { it.id == sourceId }
    val revision by repository.sourceChanges.collectAsState()
    val parsers by repository.context.parserUpdates.bundle.collectAsState()
    // The first page of this catalogue as it was last loaded comes back at once (from memory, or the disk after a restart) and
    // stays while the source is asked again; inside the freshness window it is not asked again.
    val pages = LocalMangaPages.current ?: remember(repository) { PageCache.of(repository, persistent = false) }
    val first = remember(pages, sourceId, query, configuration, revision, parsers) {
        pages.entry<MangaBrowsePage>("manga:browse:$sourceId:${configuration.hashCode()}:$revision:${parsers.version}:${parsers.revision}:$query", SLOW_FRESH_MS,
            CacheCodec.json(MangaBrowsePage.serializer())) { repository.browse(sourceId, query, 0) }
    }
    val catalogue = remember(sourceId, query, configuration, revision, parsers) {
        SourceCatalogue().also { fresh -> first.state.value.data?.let { fresh.results = it.books.distinctBy { b -> b.id }; fresh.next = it.nextOffset } }
    }
    LaunchedEffect(catalogue, catalogue.requested, revision, catalogue.retry) {
        val generation = ++catalogue.generation
        catalogue.error = null
        catalogue.verificationAddress = null
        val forced = catalogue.retry != catalogue.servedRetry
        catalogue.servedRetry = catalogue.retry
        if (catalogue.requested == 0) {
            first.restore()
            first.state.value.data?.let { catalogue.results = it.books.distinctBy { b -> b.id }; catalogue.next = it.nextOffset }
            if (!forced && first.isFresh) { catalogue.loading = false; return@LaunchedEffect }
        }
        catalogue.loading = true
        try {
            delay(300)
            val requested = catalogue.requested
            val response = repository.browse(sourceId, query, requested)
            if (requested == 0) first.set(response)
            catalogue.results = (if (requested == 0) response.books else catalogue.results + response.books).distinctBy { it.id }
            catalogue.next = response.nextOffset
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            catalogue.error = failure.message ?: "Source could not be loaded"
            catalogue.verificationAddress = (failure as? MangaBrowserRequired)?.address
        } finally { if (generation == catalogue.generation) catalogue.loading = false }
    }
    return catalogue
}

/** A search across every enabled source, streaming each source's first page as it answers. */
internal class GlobalSearch {
    var results by mutableStateOf<MangaSearchResults?>(null)
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var job by mutableStateOf<Job?>(null)
    var generation = 0
}

@Composable
internal fun rememberGlobalSearch(repository: MangaRepository, query: String, retry: Int = 0): GlobalSearch {
    val library by repository.store.state.collectAsUiState()
    val search = remember(repository, query, retry) { GlobalSearch() }
    val revision by repository.sourceChanges.collectAsUiState()
    LaunchedEffect(search, library.sources, revision) {
        // Sources answer on IO. Publish each partial result and the final status on the same thread as the grid.
        withContext(Dispatchers.Main.immediate) {
            val generation = ++search.generation
            search.error = null
            search.results = null
            if (query.trim().length < 2) { search.loading = false; return@withContext }
            search.loading = true
            search.job = currentCoroutineContext()[Job]
            try {
                delay(300)
                mangaGlobalSearch(library.sources, query) { config, term -> repository.browse(config.id, term, 0) }
                    .collect { if (generation == search.generation) search.results = it }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { search.error = failure.message ?: "Search could not be started" }
            finally { if (generation == search.generation) { search.loading = false; search.job = null } }
        }
    }
    return search
}

/** The grid items of a search across sources: a status line, the partial-failure note, the series (with their source), or a hint. */
internal fun LazyGridScope.mangaGlobalResultItems(scope: MangaScope, search: GlobalSearch, query: String, sources: List<MangaSourceConfig>) {
    item(key = "global:status", span = { GridItemSpan(maxLineSpan) }) {
        // A late failure changes only the status. Observe it here even if the list of series did not change.
        val current = search.results
        val palette = LocalCosmoColors.current.palette
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when {
                query.trim().length < 2 -> Text(mangaText("Enter at least two characters to search enabled sources"), style = ReadType.meta(), color = Color(palette.textSecondary))
                current != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${current.completed} / ${current.total} sources, ${current.books.size} series", style = ReadType.meta(), color = Color(palette.textSecondary), modifier = Modifier.weight(1f).padding(end = 12.dp))
                    if (search.loading) ReadButton(mangaText("Stop search"), { search.job?.cancel() }, kind = ReadKind.TONAL)
                }
            }
            if (current != null) {
                if (current.errors.isNotEmpty()) {
                    val unavailable = sources.filter { it.id in current.errors }.joinToString(", ", limit = 4) { it.name }
                    Text("${current.errors.size} sources unavailable. $unavailable. Choose a source to retry or check its settings.",
                        style = ReadType.meta(), color = Color(palette.textSecondary),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("manga:browse:unavailable"))
                }
                Text(mangaText("Searches the first catalogue page, up to 25 series per source. Choose a source to see more."), style = ReadType.caption(), color = Color(palette.textTertiary))
                if (current.truncated) Text(mangaText("Showing up to 2,000 results. Choose a source for its full catalogue."), style = ReadType.caption(), color = Color(palette.textTertiary))
            }
            search.error?.let { Text(it, style = ReadType.meta(), color = Color(palette.danger)) }
        }
    }
    val current = search.results
    val books = current?.books.orEmpty()
    if (books.isEmpty() && search.loading) item(key = "global:loading", span = { GridItemSpan(maxLineSpan) }) { ReadSkeletonGrid(Modifier.readBleed()) }
    else if (books.isEmpty() && current != null && !search.loading && query.trim().length >= 2) item(key = "global:empty", span = { GridItemSpan(maxLineSpan) }) {
        ReadEmpty(mangaText("No results"), mangaText("No manga found. Try another search or source."))
    }
    items(books, key = { "global:${it.id}" }) { book ->
        MangaBookCard(scope, book, sources.find { it.id == book.sourceId }?.name ?: book.sourceId)
    }
}

/** Browse (slot 2): a search across all sources, and the enabled sources by language; a source opens its catalogue. */
@Composable
internal fun MangaBrowse(scope: MangaScope) {
    val state by scope.repository.store.state.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val grid = rememberLazyGridState()
    val enabled = state.sources.filter { it.enabled && MangaSourcePolicy.allowed(it) }
    val search = rememberGlobalSearch(scope.repository, query)
    var language by rememberSaveable { mutableStateOf("") }
    val languages = enabled.map { languageName(it.language) }.distinct().sorted()
    if (language.isNotBlank() && language !in languages) language = ""
    LazyVerticalGrid(GridCells.Adaptive(ReadPosterMin), Modifier.fillMaxSize().readScrollbar(grid.scrollIndicatorState, bottomInset = scope.bottom).testTag("manga:browse"), state = grid,
        contentPadding = PaddingValues(start = ReadMargin, end = ReadMargin, bottom = scope.bottom),
        horizontalArrangement = Arrangement.spacedBy(ReadGutter), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        item(key = "heading", span = { GridItemSpan(maxLineSpan) }) {
            ReadPageHead(mangaText("Sources"), if (enabled.size == 1) mangaText("1 source on") else "${enabled.size} " + mangaText("sources on"), Modifier.readBleed()) {
                ReadIconButton(CosmoIcons.Settings, "Manage sources", { scope.navigation.select(MangaTabs.MANAGE) })
            }
        }
        item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
            ReadSearchField(query, { query = it.take(500) }, mangaText("Search all sources"), Modifier.readBleed().testTag("manga:browse:search"))
        }
        if (query.isNotBlank()) mangaGlobalResultItems(scope, search, query, state.sources)
        else if (enabled.isEmpty()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
            ReadEmpty(mangaText("Nothing to browse yet"), mangaText("No sources are enabled. Manage sources to choose a catalogue."),
                actionLabel = mangaText("Manage sources"), onAction = { scope.navigation.select(MangaTabs.MANAGE) }, modifier = Modifier.readBleed())
        } else {
            item(key = "feed", span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.readBleed()) { MangaFeed(scope) } }
            item(key = "sources:heading", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.readBleed(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReadSection("Sources", subtitle = mangaText("A source opens its own catalogue"))
                    if (languages.size > 1) ReadChipRow {
                        ReadChip(mangaText("All languages"), language.isBlank(), { language = "" })
                        languages.forEach { name -> ReadChip(name, language == name, { language = name }) }
                    }
                }
            }
            val listed = enabled.filter { language.isBlank() || languageName(it.language) == language }.sortedBy { languageName(it.language) + it.name.lowercase() }
            // Pinned sources stand first (Mihon's pinned sources); the pin sits at the end of each row.
            mangaPinnedFirst(listed, state.pinnedSources).forEach { source ->
                item(key = "source:${source.id}", span = { GridItemSpan(maxLineSpan) }) {
                    MangaSourceRow(source, pinned = source.id in state.pinnedSources,
                        onPin = { scope.action { scope.repository.store.update { it.copy(pinnedSources = mangaTogglePin(it.pinnedSources, source.id)) } } }) {
                        scope.navigation.source = source.id
                    }
                }
            }
        }
    }
}

/** The display name of a language tag in its own language ("English", "日本語"), or "Other". */
internal fun languageName(tag: String): String = if (tag.isBlank() || tag == "multi") "Other" else java.util.Locale.forLanguageTag(tag).let { locale ->
    locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }.ifBlank { tag }
}

/** A source in Browse as a flat Orbit row: its initials on a round tile, its name, its language and kind, a chevron. */
@Composable
internal fun MangaSourceRow(source: MangaSourceConfig, modifier: Modifier = Modifier, pinned: Boolean = false, onPin: (() -> Unit)? = null, onClick: () -> Unit) {
    val fonts = orbitFonts()
    val look = orbitLook()
    OrbitSongRow(
        title = source.name, cover = null, fonts = fonts, look = look, onClick = onClick, modifier = modifier.fillMaxWidth(),
        subtitle = listOf(languageName(source.language), when (source.kind) { "komga" -> "Komga"; "suwayomi" -> "Suwayomi"; "template" -> "Website"; "mihon" -> "Extension"; WikisourceNovelSource.KIND -> "Novels"; IReaderDirectory.KIND -> "iReader novels"; else -> "Source" }).joinToString(", "),
        discContent = {
            Box(Modifier.size(com.cosmotune.ui.orbit.orbitRowDisc()).clip(CircleShape).background(look.chip), contentAlignment = Alignment.Center) {
                Text(titleInitials(source.name), style = fonts.label, color = look.ink)
            }
        },
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onPin != null) ReadIconButton(if (pinned) Icons.Rounded.PushPin else Icons.Outlined.PushPin, if (pinned) "Unpin ${source.name}" else "Pin ${source.name} to the top",
                    onPin, Modifier.testTag("manga:source:pin:${source.id}"), on = pinned)
                Icon(CosmoIcons.ChevronRight, contentDescription = null, tint = look.dim, modifier = Modifier.size(20.dp))
            }
        },
    )
}

/** A source's catalogue (pushed from Browse): its own search, the catalogue language, the series, more as the grid nears its end. */
@Composable
internal fun MangaSourcePage(scope: MangaScope, sourceId: String) {
    val repository = scope.repository
    val state by repository.store.state.collectAsState()
    val source = state.sources.find { it.id == sourceId }
    var query by rememberSaveable(sourceId) { mutableStateOf("") }
    val catalogue = rememberSourceCatalogue(repository, sourceId, query)
    val grid = rememberLazyGridState()
    val coroutines = rememberCoroutineScope()
    var languages by remember(sourceId) { mutableStateOf(emptyList<String>()) }
    var languageSheet by remember { mutableStateOf(false) }
    LaunchedEffect(sourceId) {
        languages = try { repository.languages(sourceId) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { emptyList() }
    }
    LaunchedEffect(catalogue) {
        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index to grid.layoutInfo.totalItemsCount }.collect { (last, total) ->
            if (last != null && last >= total - 4 && catalogue.results.isNotEmpty() && catalogue.error == null) catalogue.loadMore()
        }
    }
    val chosen = source?.settings?.get(MANGA_LANGUAGE_SETTING).orEmpty()
    fun label(tag: String) = if (tag.isBlank()) "Source default" else java.util.Locale.forLanguageTag(tag).let { locale ->
        locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }.ifBlank { tag } + " ($tag)"
    }
    Column(Modifier.fillMaxSize()) {
        ReadBackHead("Source", onBack = { scope.navigation.source = null })
        LazyVerticalGrid(GridCells.Adaptive(ReadPosterMin), Modifier.weight(1f).fillMaxWidth().readScrollbar(grid.scrollIndicatorState, bottomInset = scope.bottom).testTag("manga:catalogue"), state = grid,
            contentPadding = PaddingValues(start = ReadMargin, end = ReadMargin, bottom = scope.bottom),
            horizontalArrangement = Arrangement.spacedBy(ReadGutter), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item(key = "heading", span = { GridItemSpan(maxLineSpan) }) {
                ReadPageHead(source?.name ?: mangaText("Source"), listOf(languageName(source?.language.orEmpty()), mangaText("Catalogue")).joinToString(", "), Modifier.readBleed())
            }
            item(key = "search", span = { GridItemSpan(maxLineSpan) }) {
                // Saved searches (Mihon's and Komikku's): the kept ones as chips under the field, and Save search for the one typed.
                val saved = state.savedSearches[sourceId].orEmpty()
                val kept = saved.any { it.equals(query.trim(), true) }
                Column(Modifier.readBleed(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReadSearchField(query, { query = it.take(500) }, mangaText("Search") + " " + (source?.name ?: ""))
                    if (saved.isNotEmpty() || query.isNotBlank()) ReadChipRow {
                        if (query.isNotBlank()) ReadPill(mangaText(if (kept) "Forget this search" else "Save search"), icon = if (kept) CosmoIcons.Close else CosmoIcons.Plus,
                            onClick = { scope.action { repository.store.update { it.copy(savedSearches = mangaToggleSavedSearch(it.savedSearches, sourceId, query)) } } },
                            modifier = Modifier.testTag("manga:catalogue:save-search"))
                        saved.forEach { text -> ReadChip(text, text.equals(query.trim(), true), { query = if (text.equals(query.trim(), true)) "" else text }) }
                    }
                }
            }
            if (languages.isNotEmpty()) item(key = "language", span = { GridItemSpan(maxLineSpan) }) {
                Row { ReadPill(mangaText("Language") + ": ${label(chosen)}", icon = Icons.Rounded.Language, onClick = { languageSheet = true },
                    modifier = Modifier.testTag("manga:catalogue:language")) }
            }
            val failure = catalogue.error
            if (failure != null && !catalogue.loading) item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                Column {
                    ReadError(failure, onRetry = { catalogue.retryNow() }, title = "Couldn't load ${source?.name ?: "this source"}", modifier = Modifier.testTag("manga:catalogue:retry"))
                    if (source != null && source.kind != "komga") MangaVerificationControls(repository, sourceId, catalogue.verificationAddress)
                }
            }
            if (catalogue.results.isEmpty() && catalogue.loading) item(key = "loading", span = { GridItemSpan(maxLineSpan) }) { ReadSkeletonGrid(Modifier.readBleed(), rows = 3) }
            else if (catalogue.results.isEmpty() && failure == null && !catalogue.loading) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                ReadEmpty(mangaText("No results"), mangaText("No manga found. Try another search or source."))
            }
            items(catalogue.results, key = { it.id }) { book -> MangaBookCard(scope, book, null) }
            if (catalogue.results.isNotEmpty() && catalogue.next != null) item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    if (catalogue.loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = Color(LocalCosmoColors.current.palette.textSecondary))
                    else ReadButton(mangaText("Load more"), { catalogue.loadMore() }, kind = ReadKind.TONAL)
                }
            }
        }
    }
    if (languageSheet) KitSheet(onDismiss = { languageSheet = false }, title = mangaText("Catalogue language")) {
        (listOf("") + languages).forEach { tag ->
            ReadSheetRow(label(tag), if (tag == chosen) CosmoIcons.Check else null, {
                languageSheet = false
                coroutines.launch {
                    try { repository.chooseLanguage(sourceId, tag) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) { scope.onError(failure.message ?: "Language could not be saved") }
                }
            })
        }
        Spacer(Modifier.size(16.dp))
    }
}

/** The key of Manga's recent searches. */
private const val MANGA_RECENT = "manga"

/**
 * Search (the round Search button), on the shared page ([com.cosmotune.ui.search.CosmoSearchPage]): your library or every source
 * that is on. In the library the genre and the status come from each series' own details; across the sources Source picks one of
 * them, whose catalogue is then searched page by page (the sources' genre filters differ from source to source, so none is faked
 * from the results). Before anything is typed: the recent searches and the sources to browse. A series opens its page.
 */
@Composable
internal fun MangaSearchPage(scope: MangaScope) {
    val state by scope.repository.store.state.collectAsState()
    val navigation = scope.navigation
    val query = navigation.query
    var scopeId by rememberSaveable { mutableStateOf(MANGA_SCOPE_SOURCES) }
    var genre by rememberSaveable { mutableStateOf("") }
    var status by rememberSaveable { mutableStateOf("") }
    var sourceId by rememberSaveable { mutableStateOf("") }
    val enabled = state.sources.filter { it.enabled && MangaSourcePolicy.allowed(it) }
    if (sourceId.isNotEmpty() && enabled.none { it.id == sourceId }) sourceId = ""
    val inLibrary = scopeId == MANGA_SCOPE_LIBRARY
    val term = query.trim()
    // The library takes Mihon's search syntax (author:, genre:, source:, "quotes", a | b, -word); the sources get the plain words.
    val sourceTerm = com.cosmotune.manga.data.MangaLibraryQuery.plainWords(query).trim()
    val saved = mangaLibrarySearch(state.books, term, genre, status, state.sources.associate { it.id to it.name } + ("local" to "Imported"))
    // Every source at once (their first pages), or the one chosen, page after page.
    var retry by remember { mutableIntStateOf(0) }
    val global = rememberGlobalSearch(scope.repository, if (!inLibrary && sourceId.isEmpty()) sourceTerm else "", retry)
    val single = if (!inLibrary && sourceId.isNotEmpty() && sourceTerm.length >= 2) rememberSourceCatalogue(scope.repository, sourceId, sourceTerm) else null
    val recent by com.cosmotune.ui.search.CosmoRecentSearches.of(MANGA_RECENT).collectAsState()
    fun keep() { if (term.isNotBlank()) com.cosmotune.ui.search.CosmoRecentSearches.add(MANGA_RECENT, term) }
    val books = when {
        inLibrary -> saved
        single != null -> single.results
        else -> global.results?.books.orEmpty()
    }
    val pageStatus = when {
        term.length < 2 -> com.cosmotune.ui.search.CosmoSearchStatus.Idle
        inLibrary -> if (saved.isEmpty()) com.cosmotune.ui.search.CosmoSearchStatus.Empty() else
            com.cosmotune.ui.search.CosmoSearchStatus.Results(saved.size, "${saved.size} " + mangaText("series in your library"))
        single != null -> when {
            single.results.isEmpty() && single.loading -> com.cosmotune.ui.search.CosmoSearchStatus.Searching
            single.results.isEmpty() && single.error != null -> com.cosmotune.ui.search.CosmoSearchStatus.Failed(single.error.orEmpty()) { single.retryNow() }
            single.results.isEmpty() -> com.cosmotune.ui.search.CosmoSearchStatus.Empty()
            else -> com.cosmotune.ui.search.CosmoSearchStatus.Results(single.results.size, "${single.results.size} series")
        }
        global.loading -> com.cosmotune.ui.search.CosmoSearchStatus.Searching
        global.error != null && books.isEmpty() -> com.cosmotune.ui.search.CosmoSearchStatus.Failed(global.error.orEmpty()) { retry++ }
        books.isEmpty() -> com.cosmotune.ui.search.CosmoSearchStatus.Empty()
        else -> global.results.let { found ->
            com.cosmotune.ui.search.CosmoSearchStatus.Results(books.size, "${books.size} series, ${found?.completed ?: 0} / ${found?.total ?: 0} " + mangaText("sources"))
        }
    }
    val any = com.cosmotune.ui.search.CosmoSearchChoice("", mangaText("Any"))
    val filters = if (inLibrary) listOfNotNull(
        mangaSearchGenres(state.books).takeIf { it.isNotEmpty() }?.let { genres ->
            com.cosmotune.ui.search.CosmoSearchFilter("genre", mangaText("Genre"), listOf(any) + genres.map { com.cosmotune.ui.search.CosmoSearchChoice(it, it) }, genre) { genre = it }
        },
        com.cosmotune.ui.search.CosmoSearchFilter("status", mangaText("Status"), listOf(any) + MANGA_STATUSES.map { (id, name) -> com.cosmotune.ui.search.CosmoSearchChoice(id, mangaText(name)) }, status) { status = it },
    ) else listOf(
        com.cosmotune.ui.search.CosmoSearchFilter("source", mangaText("Source"),
            listOf(com.cosmotune.ui.search.CosmoSearchChoice("", mangaText("Every source"))) + enabled.map { com.cosmotune.ui.search.CosmoSearchChoice(it.id, it.name) }, sourceId) { sourceId = it },
    )
    val filtered = if (inLibrary) genre.isNotEmpty() || status.isNotEmpty() else sourceId.isNotEmpty()
    com.cosmotune.ui.search.CosmoSearchPage(
        eyebrow = mangaText("Manga"),
        query = query,
        onQueryChange = { navigation.query = it.take(500) },
        onSubmit = ::keep,
        placeholder = mangaText("Search manga"),
        status = pageStatus,
        modifier = Modifier.testTag("manga:search"),
        focus = navigation.searchFocus,
        mode = com.cosmotune.design.AppMode.MANGA,
        contentPadding = PaddingValues(top = 4.dp, bottom = scope.bottom),
        kinds = listOf(
            com.cosmotune.ui.search.CosmoSearchChoice(MANGA_SCOPE_LIBRARY, mangaText("Library"), count = saved.size.takeIf { term.length >= 2 && !inLibrary && it > 0 }),
            com.cosmotune.ui.search.CosmoSearchChoice(MANGA_SCOPE_SOURCES, mangaText("Every source")),
        ),
        kind = scopeId,
        onKind = { scopeId = it },
        filters = filters,
        onClearFilters = if (filtered) ({ genre = ""; status = ""; sourceId = "" }) else null,
        recents = com.cosmotune.ui.search.CosmoSearchRecents(
            recent.map { com.cosmotune.ui.search.CosmoRecent(it, it) },
            onPick = { navigation.query = it.title; com.cosmotune.ui.search.CosmoRecentSearches.add(MANGA_RECENT, it.title) },
            onRemove = { com.cosmotune.ui.search.CosmoRecentSearches.remove(MANGA_RECENT, it.title) },
            onClear = { com.cosmotune.ui.search.CosmoRecentSearches.clear(MANGA_RECENT) },
        ),
        browseTitle = mangaText("Your sources"),
        browse = enabled.takeIf { it.isNotEmpty() }?.let { sources -> { side ->
            sources.sortedBy { it.name.lowercase() }.forEach { source ->
                item(key = "browse:${source.id}") { MangaSourceRow(source, Modifier.padding(horizontal = side)) { navigation.page = null; navigation.source = source.id } }
            }
        } },
    ) { gridModifier, side ->
        val grid = rememberLazyGridState()
        if (single != null) LaunchedEffect(single) {
            snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index to grid.layoutInfo.totalItemsCount }.collect { (last, total) ->
                if (last != null && last >= total - 4 && single.results.isNotEmpty() && single.error == null) single.loadMore()
            }
        }
        LazyVerticalGrid(GridCells.Adaptive(ReadPosterMin), gridModifier.readScrollbar(grid.scrollIndicatorState, bottomInset = scope.bottom), state = grid,
            contentPadding = PaddingValues(start = side, end = side, bottom = scope.bottom),
            horizontalArrangement = Arrangement.spacedBy(ReadGutter), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            val errors = global.results?.errors.orEmpty()
            if (!inLibrary && single == null && errors.isNotEmpty()) item(key = "note", span = { GridItemSpan(maxLineSpan) }) {
                Text("${errors.size} " + mangaText("sources didn't answer. Pick one under Source to try it again."), style = ReadType.meta(),
                    color = Color(LocalCosmoColors.current.palette.textSecondary))
            }
            if (inLibrary) item(key = "hint", span = { GridItemSpan(maxLineSpan) }) {
                Text(mangaText("In your library, try author:, genre:, source:, \"two words\", a | b, or -word to leave out"), style = ReadType.meta(),
                    color = orbitLook().dim)
            }
            items(books, key = { "result:${it.id}" }) { book ->
                Box(Modifier.testTag("manga:search:result")) {
                    MangaBookCard(scope, book, if (inLibrary) mangaLibraryLine(book, state) else state.sources.find { it.id == book.sourceId }?.name ?: book.sourceId,
                        inLibrary = inLibrary)
                }
            }
            if (single != null && single.results.isNotEmpty() && single.next != null) item(key = "more", span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    if (single.loading) com.cosmotune.ui.orbit.OrbitBusyRing()
                    else ReadButton(mangaText("Load more"), { single.loadMore() }, kind = ReadKind.TONAL)
                }
            }
        }
    }
}

