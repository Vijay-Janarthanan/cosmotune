@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package com.cosmotune.manga.ui

import com.cosmotune.ui.orbit.OrbitViewToggle
import com.cosmotune.ui.orbit.OrbitMoon
import com.cosmotune.ui.orbit.LocalOrbitUndo
import com.cosmotune.ui.orbit.OrbitUndoState
import com.cosmotune.ui.orbit.removeAfterUndo
import com.cosmotune.ui.orbit.showThen
import androidx.compose.foundation.layout.heightIn
import com.cosmotune.cache.PageCache
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.manga.data.*
import com.cosmotune.ui.blocks.ModeNav
import com.cosmotune.ui.blocks.BindPage
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.kit.KitSheet
import com.cosmotune.ui.orbit.OrbitCardChip
import com.cosmotune.ui.orbit.OrbitCardColors
import com.cosmotune.ui.orbit.orbitLook
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map

/**
 * The Manga mode (Canvas repo, design/cosmotune/batch-be/board.html, section D): Library, Updates, Browse, Sources and History as
 * the page's chips on a phone (the desktop's sidebar when [showNavigation] is false), pushed pages for a source's catalogue,
 * search, downloads and a series, and the reader over everything. [showLeave] adds a way back to Music where the host has no
 * account button; [showHeader] false leaves the account slot to a host that draws its own. Music keeps playing underneath:
 * nothing here touches playback.
 */
@Composable
fun MangaApp(
    contentPadding: PaddingValues = PaddingValues(),
    onMusic: () -> Unit = {},
    repository: MangaRepository? = null,
    showLeave: Boolean = false,
    showHeader: Boolean = true,
    onReaderVisibility: (Boolean) -> Unit = {},
    showNavigation: Boolean = true,
    onExitNovels: (() -> Unit)? = null,
) {
    var retry by remember { mutableIntStateOf(0) }
    val initialized = key(retry) { repository?.let { Result.success(it) } ?: rememberMangaRepository() }
    val ready = initialized.getOrNull()
    if (ready == null) {
        Column(Modifier.fillMaxSize().padding(contentPadding)) {
            ReadPageHead(mangaText("Manga"), mangaText("Storage"))
            ReadError(mangaText("Check available disk space and file access, then try again."), onRetry = { retry++ }, title = mangaText("Storage is unavailable"))
        }
    } else {
        // The app's repository keeps its catalogue pages for the process and on the disk; one handed in (a test's) keeps its own.
        val pages = remember(ready, repository) { if (repository == null) PageCache.shared else PageCache.of(ready, persistent = false) }
        val locks by ready.store.state.collectAsState()
        MangaSecureScreen(locks.secureScreen)
        MangaWebDavAutoSync(ready)
        LaunchedEffect(ready) {
            // Mihon's clear chapter cache on launch: once a run, when it is on.
            if (ready.store.state.value.clearCacheOnStart && MangaStartCleanup.pending) { MangaStartCleanup.pending = false; runCatching { ready.clearCache() } }
        }
        val lockScope = rememberCoroutineScope()
        MangaLockGate(locks.lockManga, locks.lockPin, { change -> lockScope.launch { ready.store.update(change) } }) {
            androidx.compose.runtime.CompositionLocalProvider(LocalMangaPages provides pages) {
                MangaContent(contentPadding, onMusic.takeIf { showLeave }, ready, showHeader, onReaderVisibility, showNavigation, onExitNovels)
            }
        }
    }
}

/** Where Manga's catalogue pages are kept between visits; null: a memory-only cache of the repository's own. */
internal val LocalMangaPages = androidx.compose.runtime.staticCompositionLocalOf<PageCache?> { null }

/** Where the mode is: its tab, and what is pushed over it (a catalogue, a page, a series, a chapter). */
internal class MangaNavigation(tab: String, book: MangaBook?, chapter: MangaChapter?) {
    val returnFocus = ReadingReturnFocus()
    var tab by mutableStateOf(tab)
    var source by mutableStateOf<String?>(null)
    var page by mutableStateOf<String?>(null)
    var book by mutableStateOf(book)
    var chapter by mutableStateOf(chapter)
    var recoverChapter by mutableStateOf<MangaChapterHint?>(null)
    /** What Search's box holds (kept while a series opened from it stands over it), and its hold on the box. */
    var query by mutableStateOf("")
    val searchFocus = com.cosmotune.ui.search.CosmoSearchFocus()
    val atRoot: Boolean get() = source == null && page == null && book == null && chapter == null && recoverChapter == null
    val searching: Boolean get() = page == MangaPages.SEARCH

    /** The round Search button: opens Search over the tab, or, on it, clears the box and focuses it. */
    fun tapSearch() {
        chapter = null
        recoverChapter = null
        if (searching && book == null) query = "" else { book = null; source = null; page = MangaPages.SEARCH }
        searchFocus.request()
    }

    fun select(next: String) { tab = next; source = null; page = null; book = null; chapter = null; recoverChapter = null }

    /** One step back: the series, then a page, then a catalogue, then Home. False when there is nothing to undo. */
    fun back(): Boolean = when {
        recoverChapter != null -> { recoverChapter = null; true }
        chapter != null -> { chapter = null; true }
        book != null -> { book = null; true }
        page != null -> { page = null; true }
        source != null -> { source = null; true }
        tab != MangaTabs.HOME -> { tab = MangaTabs.HOME; true }
        else -> false
    }
}

internal object MangaPages {
    const val SEARCH = "search"
    const val DOWNLOADS = "downloads"
}

/** The pieces every page of the mode is handed. */
internal class MangaScope(
    val repository: MangaRepository,
    val navigation: MangaNavigation,
    val updates: MangaUpdateCheck,
    val onMusic: (() -> Unit)?,
    val showAccount: Boolean,
    val bottom: Dp,
    val action: (suspend () -> Unit) -> Job,
    val openBook: (MangaBook) -> Unit,
    val importComic: () -> Unit,
    val onError: (String?) -> Unit,
) {
    /** Opens [book] at the chapter it continues with (the reader), or its page while its chapters are not known yet. */
    fun continueReading(book: MangaBook, state: MangaLibraryState) {
        val target = mangaContinue(book, state).chapter
        if (target == null || book.unlinkedSourceName() != null) openBook(book)
        else action {
            if (!repository.store.state.value.isPrivate(book.id)) repository.store.save(book)
            navigation.book = book
            navigation.chapter = target
        }
    }
}

@Composable
private fun MangaContent(contentPadding: PaddingValues, onMusic: (() -> Unit)?, repository: MangaRepository, showAccount: Boolean,
    onReaderVisibility: (Boolean) -> Unit, showNavigation: Boolean, onExitNovels: (() -> Unit)?) {
    MangaBackgroundUpdates(repository)
    LaunchedEffect(repository) { repository.refreshParsers() }
    val state by repository.store.state.collectAsState()
    val scope = rememberCoroutineScope()
    var savedTab by rememberSaveable { mutableStateOf(MangaTabs.HOME) }
    val navigation = remember {
        val book = state.books.find { onExitNovels == null && it.id == state.activeBookId }
        MangaNavigation(savedTab, book, book?.chapters?.find { it.id == state.activeChapterId })
    }
    LaunchedEffect(navigation.tab) { savedTab = navigation.tab }
    val readerVisibility by rememberUpdatedState(onReaderVisibility)
    LaunchedEffect(navigation.chapter != null) { readerVisibility(navigation.chapter != null) }
    DisposableEffect(Unit) { onDispose { readerVisibility(false) } }
    // The desktop sidebar's rows and this page's tabs are one choice. The page states where it starts before it listens, so a row
    // chosen in an earlier visit (or in Read) cannot flip it.
    if (onExitNovels == null) LaunchedEffect(Unit) {
        ModeNav.mangaTab.value = navigation.tab
        ModeNav.mangaTab.collect { name -> val next = MangaTabs.of(name); if (next != navigation.tab) navigation.select(next) }
    }
    if (onExitNovels == null) LaunchedEffect(navigation.tab) { ModeNav.mangaTab.value = navigation.tab }
    if (onExitNovels == null) ModeNav.mangaSearch.BindPage(
        !navigation.atRoot || navigation.tab != MangaTabs.HOME,
        onBack = { navigation.back() },
        onReselect = { navigation.select(MangaTabs.of(it)) },
    )
    // The desktop sidebar's Search row: lit while Search is open; its tap opens it (or clears and focuses it); another row closes it.
    if (onExitNovels == null) LaunchedEffect(navigation.searching) { ModeNav.mangaSearch.open.value = navigation.searching }
    if (onExitNovels == null) LaunchedEffect(Unit) {
        val seen = ModeNav.mangaSearch.taps.value
        launch { ModeNav.mangaSearch.taps.collect { if (it != seen) navigation.tapSearch() } }
        ModeNav.mangaSearch.open.drop(1).collect { open -> if (!open && navigation.searching) navigation.page = null }
    }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(repository.store.recoveryMessage) }
    val updates = remember { MangaUpdateCheck() }
    fun action(block: suspend () -> Unit): Job = scope.launch {
        error = null
        try { block() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "This action could not be completed" }
    }
    val pickComic = rememberMangaImport { name, open ->
        action {
            busy = true
            try { repository.store.save(repository.store.archives.import(name, open)) }
            finally { busy = false }
        }
    }
    // First discovery opens the official publisher catalogue, without a provider setup step.
    LaunchedEffect(navigation.tab == MangaTabs.SOURCES, state.sourceSetupConsidered) {
        if (navigation.tab == MangaTabs.SOURCES && !state.sourceSetupConsidered) {
            repository.context.parserUpdates.awaitReady()
            try { repository.store.initializeDiscoverySource {
                KotatsuSource.catalogue(repository.context.parsers).find { it.id == "kotatsu:MANGAPLUSPARSER_EN" }?.let { source -> MangaSourceConfig(source.id, name = source.title, language = source.language) }
            } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "The catalogue could not be opened" }
        }
    }
    LaunchedEffect(navigation.source, state.sources) {
        val id = navigation.source ?: return@LaunchedEffect
        if (state.sources.none { it.id == id && it.enabled && MangaSourcePolicy.allowed(it) }) navigation.source = null
    }
    if (onExitNovels == null) LaunchedEffect(navigation.book?.id, navigation.chapter?.id) {
        try { repository.store.navigate(navigation.book?.id, navigation.chapter?.id) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "Reading position could not be saved" }
    }
    fun openBook(item: MangaBook) {
        navigation.book = state.books.find { it.id == item.id } ?: item
        // A series from a Mihon backup has no source to refresh from until it is found on one.
        if (item.unlinkedSourceName() != null) return
        scope.launch {
            busy = true; error = null
            try { val detail = repository.chapters(item); if (navigation.book?.id == item.id) navigation.book = detail }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                if (navigation.book?.id == item.id) error = failure.message ?: "This source could not load the chapters."
            }
            finally { busy = false }
        }
    }
    MangaBackHandler(navigation.chapter == null && (!navigation.atRoot || navigation.tab != MangaTabs.HOME)) { navigation.back() }

    // Pages keep their filters and scroll while a series, a page or the reader stands over them.
    val holder = rememberSaveableStateHolder()
    val current = navigation.chapter
    if (current != null) {
        val book = navigation.book
        val next = book?.nextChapter(current, state.readChapters + current.id, state.skipReadChapters)
        val recover: (() -> Unit)? = if (book == null || current.sourceId == "local") null else ({
            navigation.recoverChapter = current.hint()
            navigation.chapter = null
        })
        Box(Modifier.fillMaxSize().testTag("manga:root")) {
            if (current.text) MangaNovelReader(repository, current, book = book, hasNext = next != null, onBack = { navigation.chapter = null },
                onNext = { navigation.chapter = next }, onChapter = { navigation.chapter = it }, onRecover = recover)
            else MangaReader(repository, current, book = book, hasNext = next != null, onBack = { navigation.chapter = null }, onNext = { navigation.chapter = next },
                onChapter = { navigation.chapter = it }, onRecover = recover)
        }
        return
    }
    // The bar and the rail: Home, Updates (its count: the new chapters), Sources and Library beside the round Search button. History
    // and the list of every source are in the profile menu.
    val newChapters = remember(state) { mangaUpdateDays(state).sumOf { it.entries.size } }
    val menu = remember(navigation) { mangaMenuEntries(navigation) }
    androidx.compose.runtime.CompositionLocalProvider(com.cosmotune.ui.chrome.LocalModeMenuEntries provides menu) {
    ReadModeFrame(MangaTabs.bar, navigation.tab, { navigation.select(it) }, showNavigation, showNavigation && navigation.atRoot, onMusic, showAccount,
        counts = mapOf(MangaTabs.UPDATES to newChapters),
        modifier = Modifier.testTag("manga:root").padding(top = contentPadding.calculateTopPadding()),
        search = com.cosmotune.ui.shell.CosmoNavSearch("Search", selected = navigation.searching, onClick = navigation::tapSearch)) { chrome ->
        val bottom = chrome.calculateBottomPadding() + contentPadding.calculateBottomPadding()
        val pageScope = MangaScope(repository, navigation, updates, onMusic, showAccount, bottom, ::action, ::openBook, { if (!busy) pickComic() }) { error = it }
        val picking = remember { MangaPicking() }
        LaunchedEffect(navigation.tab, navigation.source, navigation.page, navigation.book?.id) { picking.clear() }
        MangaBackHandler(picking.active) { picking.clear() }
        androidx.compose.runtime.CompositionLocalProvider(LocalMangaPicking provides picking) { Box(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize()) {
            error?.let { message -> ReadInlineBanner(message, Modifier.padding(top = 8.dp), onDismiss = { error = null }) }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = orbitLook().accent)
            Box(Modifier.weight(1f)) {
                val book = navigation.book
                when {
                    book != null -> holder.SaveableStateProvider("series:${book.id}") {
                        MangaDetails(pageScope, book, onRefresh = { openBook(book) }, onRead = { chapter -> pageScope.action {
                            if (!repository.store.state.value.isPrivate(book.id)) repository.store.save(book)
                            navigation.chapter = chapter
                        } })
                    }
                    navigation.page == MangaPages.SEARCH -> MangaSearchPage(pageScope)
                    navigation.page == MangaPages.DOWNLOADS -> MangaDownloadsPage(pageScope)
                    navigation.source != null -> { val source = requireNotNull(navigation.source); holder.SaveableStateProvider("source:$source") { MangaSourcePage(pageScope, source) } }
                    onExitNovels != null -> holder.SaveableStateProvider("tab:novels") { IReaderShelf(pageScope, onExitNovels) }
                    navigation.tab == MangaTabs.SOURCES -> holder.SaveableStateProvider("tab:browse") { MangaBrowse(pageScope) }
                    navigation.tab == MangaTabs.UPDATES -> holder.SaveableStateProvider("tab:updates") { MangaUpdatesPage(pageScope) }
                    navigation.tab == MangaTabs.MANAGE -> holder.SaveableStateProvider("tab:sources") { MangaSources(repository, bottom) }
                    navigation.tab == MangaTabs.LIBRARY -> holder.SaveableStateProvider("tab:library") { MangaLibrary(pageScope, busy = busy, onBusy = { busy = it }) }
                    navigation.tab == MangaTabs.HISTORY -> holder.SaveableStateProvider("tab:history") { MangaHistoryPage(pageScope) }
                    else -> holder.SaveableStateProvider("tab:home") { MangaHome(pageScope) }
                }
            }
        }
        if (picking.active) MangaPickBar(pageScope, picking, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom))
        } }
    }
    }
}

/** What Manga adds to the head of the profile menu: the history, and every source with its settings (neither fits the bar at 360 dp). */
internal fun mangaMenuEntries(navigation: MangaNavigation): List<com.cosmotune.ui.chrome.CosmoDrawerEntry> = listOf(
    com.cosmotune.ui.chrome.CosmoDrawerEntry(CosmoIcons.Clock, "Manga history") { navigation.select(MangaTabs.HISTORY) },
    com.cosmotune.ui.chrome.CosmoDrawerEntry(CosmoIcons.Explore, "Manga sources") { navigation.select(MangaTabs.MANAGE) },
)

/** The cover of a series: its address, the first page of a local comic, or a signed cover fetched through its source. */
@Composable
internal fun rememberMangaCover(repository: MangaRepository, book: MangaBook): Any? {
    // A cover the listener chose (a page set as cover) comes first.
    val chosen = repository.store.state.collectAsState().value.customCovers[book.id]?.let { java.io.File(it) }?.takeIf { it.isFile }
    if (chosen != null) return chosen
    val signedCover = book.sourceId.startsWith("template:") || book.sourceId.startsWith("komga:") || book.sourceId.startsWith("suwayomi:")
    var cover by remember(book.id, book.coverUrl) { mutableStateOf<Any?>(book.coverUrl.takeUnless { signedCover }) }
    LaunchedEffect(book.id, book.coverUrl) {
        if (book.sourceId == "local") runCatching {
            book.chapters.firstOrNull()?.let { chapter -> repository.pages(chapter).firstOrNull()?.let { repository.pageFile(it, "local") } }
        }.getOrNull()?.let { cover = it }
        else if (signedCover && book.coverUrl != null) try {
            cover = repository.pageFile(MangaPage("${book.id}:cover:${book.coverUrl}", book.coverUrl), book.sourceId)
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { cover = null }
    }
    return cover
}

/** The address of a series' cover when it is a plain one, for the colour of its card. */
internal fun MangaBook.colourUrl(): String? = coverUrl?.takeIf { it.startsWith("http") && !sourceId.startsWith("template:") && !sourceId.startsWith("komga:") && !sourceId.startsWith("suwayomi:") }

/**
 * A series as a tall cover. In the library ([inLibrary]) the line under it says how many chapters are unread and downloaded
 * (nothing is drawn on the cover itself), the reading line shows how far into the chapter, and the "continue" moon off the
 * corner opens the reader where it left off; a tap opens the series.
 */
@Composable
internal fun MangaBookCard(scope: MangaScope, book: MangaBook, meta: String?, modifier: Modifier = Modifier, width: Dp? = null, inLibrary: Boolean = false) {
    val state by scope.repository.store.state.collectAsState()
    val cover = rememberMangaCover(scope.repository, book)
    val progress = if (inLibrary) state.progress[book.id]?.takeIf { !it.finished && it.pageCount > 0 }?.let { (it.page + 1f) / it.pageCount } else null
    val counts = if (inLibrary) mangaCoverCounts(book, state) else null
    // Holding a cover chooses it (Komikku's bulk favourite); while some are chosen a tap chooses too. The mark sits in the line under it,
    // with the unread and downloaded counts: nothing is drawn on the cover.
    val picking = LocalMangaPicking.current
    val chosen = picking?.has(book) == true
    val undo = LocalOrbitUndo.current
    val line = if (chosen) "✓ " + mangaText("Chosen") else listOfNotNull(counts?.let(::mangaCountsLine), meta).joinToString(", ").ifEmpty { null }
    ReadCoverCard(book.title, line, cover, modifier = modifier.then(scope.navigation.returnFocus.card("cover:${book.id}")).semantics { if (chosen) stateDescription = "Chosen" }, width = width, progress = progress, key = book.id,
        onClick = { if (picking?.active == true) picking.toggle(book) else { scope.navigation.returnFocus.pending = "cover:${book.id}"; scope.openBook(book) } },
        onContinue = if (inLibrary && book.chapters.isNotEmpty() && picking?.active != true) ({ scope.continueReading(book, state) }) else null,
        onLongClick = { if (picking != null) picking.toggle(book) else mangaSetInLibrary(scope, undo, listOf(book), add = state.books.none { it.id == book.id }) })
}

/** A series of the library as a row (the list view): its cover, the counts its cover card says, and the moon of the chapter being read. */
@Composable
internal fun MangaBookRow(scope: MangaScope, book: MangaBook, meta: String?) {
    val state by scope.repository.store.state.collectAsState()
    val cover = rememberMangaCover(scope.repository, book)
    val picking = LocalMangaPicking.current
    val chosen = picking?.has(book) == true
    val line = if (chosen) "✓ " + mangaText("Chosen") else listOfNotNull(mangaCountsLine(mangaCoverCounts(book, state)) ?: mangaText("All read"), meta).joinToString(", ")
    ReadCoverRow(book.title, line, cover, key = book.id, onClick = { if (picking?.active == true) picking.toggle(book) else {
        scope.navigation.returnFocus.pending = "row:${book.id}"; scope.openBook(book)
    } }, onLongClick = picking?.let { p -> { p.toggle(book) } }, modifier = scope.navigation.returnFocus.card("row:${book.id}").semantics { if (chosen) stateDescription = "Chosen" }.testTag("manga:row:${book.id}")) {
        OrbitMoon(mangaChapterFraction(book, state), orbitLook(), size = 22.dp)
    }
}

/** A new chapter of a library series (Updates, Home): the cover, the series, the chapter, its download. Tap reads it. */
@Composable
internal fun MangaUpdateRow(scope: MangaScope, entry: MangaUpdateEntry) {
    val state by scope.repository.store.state.collectAsState()
    val cover = rememberMangaCover(scope.repository, entry.book)
    val chapter = entry.chapter
    val language = mangaEditionLanguage(entry.book, chapter)
    val subtitle = listOfNotNull(chapter.title, language?.let { "$it edition" }).joinToString(" · ")
    ReadCoverRow(entry.book.title, subtitle, cover, key = entry.book.id, modifier = Modifier.padding(horizontal = ReadMargin),
        onClick = { scope.action {
            if (!scope.repository.store.state.value.isPrivate(entry.book.id)) scope.repository.store.save(entry.book)
            scope.navigation.book = entry.book
            scope.navigation.chapter = chapter
        } },
        trailing = { MangaDownloadButton(scope, entry.book, chapter, state) })
}

/** The download of one chapter: start, progress, or remove. Local comics have nothing to download. */
@Composable
internal fun MangaDownloadButton(scope: MangaScope, book: MangaBook, chapter: MangaChapter, state: MangaLibraryState) {
    val undo = LocalOrbitUndo.current
    val queue by scope.repository.downloads.state.collectAsState()
    ReadDownloadButton(mangaDownloadState(chapter, state, queue)) {
        if (state.downloads.containsKey(chapter.id)) mangaRemoveDownloads(scope, undo, listOf(chapter), chapter.title) else mangaDownload(scope, book, listOf(chapter))
    }
}

/**
 * Removes the downloads of [chapters] with "Removed “[what]”" and Undo instead of asking: they leave the device's list at once and
 * their pages are freed only once Undo has run out ([MangaRepository.takeOutDownloads]).
 */
internal fun mangaRemoveDownloads(scope: MangaScope, undo: OrbitUndoState?, chapters: Collection<MangaChapter>, what: String) {
    if (chapters.isEmpty()) return
    scope.action {
        val taken = scope.repository.takeOutDownloads(chapters.map { it.id })
        if (taken.isNotEmpty()) undo.removeAfterUndo(what, hide = {}, restore = { scope.repository.putBackDownloads(taken) }) { scope.repository.trimDownloads() }
    }
}

internal fun mangaDownloadState(chapter: MangaChapter, state: MangaLibraryState, queue: MangaQueueState): ReadDownload = when {
    chapter.sourceId == "local" -> ReadDownload.NONE
    state.downloads.containsKey(chapter.id) -> ReadDownload.DONE
    queue.has(chapter.id) -> ReadDownload.RUNNING
    else -> ReadDownload.AVAILABLE
}

/** Puts [chapters] of [book] in the download queue (the series is saved first, so a download adds it to the library). */
internal fun mangaDownload(scope: MangaScope, book: MangaBook, chapters: List<MangaChapter>) {
    if (chapters.isEmpty()) return
    scope.action { scope.repository.store.save(book); scope.repository.downloads.enqueue(book, chapters) }
}

/** The mono line of a series' card: "MANGA, 142 CHAPTERS, ONGOING". */
internal fun mangaCardLabel(book: MangaBook): String = listOfNotNull(
    "Manga",
    book.chapters.size.takeIf { it > 0 }?.let { if (it == 1) "1 chapter" else "$it chapters" },
    book.parserData?.state?.takeIf { it.isNotBlank() }?.lowercase(),
).joinToString(", ")

/**
 * Library: every series, under the collections as chips with their counts, as covers (unread and downloaded counts in the line under
 * each) or as rows with their moons ([OrbitViewToggle]). What is being read leads Home and new chapters live in Updates; Downloads
 * and the sort are in the options sheet.
 */
@Composable
private fun MangaLibrary(scope: MangaScope, busy: Boolean, onBusy: (Boolean) -> Unit) {
    val repository = scope.repository
    val state by repository.store.state.collectAsState()
    val grid = rememberLazyGridState()
    var collection by rememberSaveable { mutableStateOf("") }
    var sort by rememberSaveable { mutableStateOf("recent") }
    var filters by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var genres by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var types by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var rows by rememberSaveable { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var dupes by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf(false) }
    val pickFolder = rememberMangaFolderImport { result ->
        result.fold(onSuccess = { folder -> scope.action {
            onBusy(true)
            try { repository.store.save(repository.store.archives.importImages(folder.name, folder.images)) } finally { onBusy(false) }
        } }, onFailure = { scope.onError(it.message ?: "Folder could not be opened") })
    }
    val books = mangaLibraryOrder(mangaGenreFilter(mangaLibraryFilter(state.collectionBooks(collection), filters.toSet(), state), genres.toSet(), types.toSet()), sort, state)
        .filterNot { it.id in MangaPendingRemovals.ids }
    val discovery = state.sources.firstOrNull { it.enabled && MangaSourcePolicy.allowed(it) }
    val unread = state.books.sumOf { book -> book.chapters.count { it.id !in state.readChapters } }
    LazyVerticalGrid(GridCells.Adaptive(if (rows) 320.dp else ReadPosterMin), Modifier.fillMaxSize().readScrollbar(grid.scrollIndicatorState, bottomInset = scope.bottom).testTag("manga:library"), state = grid,
        contentPadding = PaddingValues(start = ReadMargin, end = ReadMargin, bottom = scope.bottom),
        horizontalArrangement = Arrangement.spacedBy(ReadGutter), verticalArrangement = Arrangement.spacedBy(if (rows) 0.dp else 18.dp)) {
        item(key = "heading", span = { GridItemSpan(maxLineSpan) }) {
            ReadPageHead(mangaText("Library"), if (state.books.isEmpty()) mangaText("Your series") else "${state.books.size} series, $unread unread", Modifier.readBleed()) {
                // While incognito the heading says so, and a tap turns it off.
                if (state.incognito) ReadIconButton(CosmoIcons.Close, "Incognito is on. Turn it off", { scope.action { repository.store.update { it.copy(incognito = false) } } },
                    Modifier.testTag("manga:incognito"), on = true)
                if (state.books.isNotEmpty()) OrbitViewToggle(!rows, { rows = !it }, orbitLook(), Modifier.testTag("manga:layout"))
                ReadIconButton(Icons.Rounded.Tune, "Library options", { options = true }, Modifier.testTag("manga:options"))
            }
        }
        // An empty library opens on its empty card; the collections and the grid wait until there is a series.
        if (state.books.isEmpty()) item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.readBleed().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ReadEmpty("Your library is empty", "Your next story starts here. Import a comic or add a series from Browse.",
                    actionLabel = "Browse sources", onAction = { scope.navigation.select(MangaTabs.SOURCES) })
                if (discovery != null) MangaDiscoverShelf(scope, discovery)
            }
        } else {
            item(key = "collections", span = { GridItemSpan(maxLineSpan) }) {
                Box(Modifier.readBleed()) { MangaCollections(repository, collection, foot = if (rows) 12.dp else 4.dp) { collection = it } }
            }
            if (books.isEmpty()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
                Column(Modifier.readBleed()) {
                    val filtered = filters.isNotEmpty() || genres.isNotEmpty() || types.isNotEmpty()
                    ReadEmpty("Nothing here", if (filtered) "No series match these filters." else "No series in this collection yet.",
                        actionLabel = if (filtered) "Clear filters" else null, onAction = { filters = emptyList(); genres = emptyList(); types = emptyList() })
                }
            }
        }
        items(books, key = { it.id }) { book ->
            val source = if (state.libraryCardSource) mangaSourceLine(book, state) else null
            if (rows) MangaBookRow(scope, book, source) else MangaBookCard(scope, book, source, inLibrary = true)
        }
    }
    if (dupes) MangaDuplicatesSheet(scope) { dupes = false }
    if (stats) MangaStatsSheet(scope) { stats = false }
    if (options) KitSheet(onDismiss = { options = false }, title = mangaText("Library")) {
        ReadSheetRow(mangaText("Import comic"), CosmoIcons.Plus, { options = false; scope.importComic() }, enabled = !busy)
        ReadSheetRow(mangaText("Image folder"), Icons.Rounded.Folder, { options = false; pickFolder() }, enabled = !busy)
        ReadSheetRow(mangaText("Downloads"), CosmoIcons.Downloaded, { options = false; scope.navigation.page = MangaPages.DOWNLOADS }, Modifier.testTag("manga:downloads"))
        ReadSheetRow(mangaText("Manage sources"), CosmoIcons.Settings, { options = false; scope.navigation.select(MangaTabs.MANAGE) })
        ReadSheetRow(mangaText("Statistics"), CosmoIcons.List, { options = false; stats = true }, Modifier.testTag("manga:stats"))
        val duplicates = remember(state.books) { mangaDuplicates(state) }
        if (duplicates.isNotEmpty()) ReadSheetRow(mangaText("Duplicates") + ", ${duplicates.size}", CosmoIcons.List, { options = false; dupes = true }, Modifier.testTag("manga:duplicates"))
        ReadSheetSection(mangaText("Sort by")) {
            ReadChipRow(inset = 0.dp) {
                listOf("recent", "title", "added", "unread", "latest", "chapters").forEach { value -> ReadChip(mangaText(sortLabel(value)), sort == value, { sort = value }) }
            }
        }
        ReadSheetSection(mangaText("Filter")) {
            ReadChipRow(inset = 0.dp) {
                MangaLibraryFilters.all.forEach { filter ->
                    ReadChip(mangaText(MangaLibraryFilters.label(filter)), filter in filters, { filters = if (filter in filters) filters - filter else filters + filter },
                        Modifier.testTag("manga:filter:$filter"))
                }
            }
        }
        val kinds = remember(state.books) { state.books.mapNotNull(::mangaType).distinct().sorted() }
        if (kinds.size > 1) ReadSheetSection(mangaText("Type")) {
            ReadChipRow(inset = 0.dp) {
                kinds.forEach { kind -> ReadChip(mangaText(kind), kind in types, { types = if (kind in types) types - kind else types + kind }, Modifier.testTag("manga:type:$kind")) }
            }
        }
        val genreChips = remember(state.books) { mangaLibraryGenres(state.books) }
        if (genreChips.isNotEmpty()) ReadSheetSection(mangaText("Genre")) {
            ReadChipRow(inset = 0.dp) {
                genreChips.forEach { genre -> ReadChip(genre, genre in genres, { genres = if (genre in genres) genres - genre else genres + genre }, Modifier.testTag("manga:genre:$genre")) }
            }
        }
        com.cosmotune.ui.orbit.OrbitSwitchRow(mangaText("Source and language on cards"), state.libraryCardSource, { on -> scope.action { repository.store.update { it.copy(libraryCardSource = on) } } },
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp).testTag("manga:card-source"), detail = mangaText("In the line under each cover"))
        com.cosmotune.ui.orbit.OrbitSwitchRow(mangaText("Incognito"), state.incognito, { on -> scope.action { repository.store.update { it.copy(incognito = on) } } },
            Modifier.padding(horizontal = 20.dp, vertical = 4.dp), detail = mangaText("Reading leaves no history, place or read marks"))
        Spacer(Modifier.height(16.dp))
    }
}

/**
 * The library's duplicates: each group of series that look the same, with Keep on each one. Keeping one merges the others into it
 * (read chapters, place, collections and reading-list links) and removes them; Undo puts the library back.
 */
@Composable
private fun MangaDuplicatesSheet(scope: MangaScope, onDismiss: () -> Unit) {
    val state by scope.repository.store.state.collectAsState()
    val groups = mangaDuplicates(state)
    val undo = LocalOrbitUndo.current
    val words = mangaText("Series merged")
    KitSheet(onDismiss = onDismiss) {
        ReadSheetHeader(mangaText("Duplicates"), onDone = onDismiss)
        androidx.compose.material3.Text(mangaText("These look like the same series twice. Keep one: the others' read chapters, place and collections move to it."),
            style = ReadType.meta(), color = orbitLook().dim, modifier = Modifier.padding(horizontal = 20.dp))
        if (groups.isEmpty()) ReadEmpty(mangaText("No duplicates"), mangaText("Every series in your library is there once."))
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            groups.forEachIndexed { index, group ->
                item(key = "group:$index") { ReadOverline(group.first().title) }
                items(group, key = { "dupe:${it.id}" }) { book ->
                    val cover = rememberMangaCover(scope.repository, book)
                    val source = state.sources.find { it.id == book.sourceId }?.name ?: if (book.sourceId == "local") "On this device" else book.unlinkedSourceName() ?: book.sourceId
                    val read = book.chapters.count { it.id in state.readChapters }
                    ReadCoverRow(book.title, "$source, $read read", cover, key = book.id, modifier = Modifier.padding(horizontal = ReadMargin).testTag("manga:dupe:${book.id}"),
                        onClick = { onDismiss(); scope.openBook(book) }) {
                        ReadTextButton(mangaText("Keep"), { scope.action {
                            val before = scope.repository.store.state.value
                            scope.repository.store.update { it.merged(book, group) }
                            undo.showThen(words) { scope.repository.store.update { before } }
                        } }, Modifier.testTag("manga:dupe:keep:${book.id}"))
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Statistics: series, chapters read and time spent reading, all time and in the last seven days, and the series read most. */
@Composable
private fun MangaStatsSheet(scope: MangaScope, onDismiss: () -> Unit) {
    val state by scope.repository.store.state.collectAsState()
    val stats = remember(state) { mangaStats(state) }
    val look = orbitLook()
    KitSheet(onDismiss = onDismiss) {
        ReadSheetHeader(mangaText("Statistics"), onDone = onDismiss)
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("manga:stats:sheet"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                mangaText("Series in your library") to stats.series.toString(),
                mangaText("Chapters read") to stats.chapters.toString(),
                mangaText("Chapters read this week") to stats.chaptersWeek.toString(),
                mangaText("Time reading") to mangaDuration(stats.timeMs),
                mangaText("Time reading this week") to mangaDuration(stats.timeWeekMs),
                mangaText("Days you read") to stats.daysRead.toString(),
            ).forEach { (label, value) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.Text(label, style = ReadType.body(), color = look.dim, modifier = Modifier.weight(1f))
                    androidx.compose.material3.Text(value, style = ReadType.rowTitle(), color = look.ink)
                }
            }
            if (stats.top.isNotEmpty()) ReadOverline(mangaText("Read most"), Modifier.padding(top = 8.dp), inset = 0.dp)
            stats.top.forEach { (book, count) ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.Text(book.title, style = ReadType.body(), color = look.ink, maxLines = 1, modifier = Modifier.weight(1f))
                    androidx.compose.material3.Text(if (count == 1) "1 chapter" else "$count chapters", style = ReadType.meta(), color = look.dim)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

private fun sortLabel(sort: String): String = when (sort) {
    "title" -> "Title"; "added" -> "Added"; "unread" -> "Unread"; "latest" -> "Latest chapter"; "chapters" -> "Chapters"; else -> "Last read"
}

/** The first page of an enabled catalogue, as a shelf: discovery without a provider prompt or a search. */
@Composable
internal fun MangaDiscoverShelf(scope: MangaScope, source: MangaSourceConfig, firstVisit: Boolean = false) {
    val catalogue = rememberSourceCatalogue(scope.repository, source.id, "")
    Column(Modifier.fillMaxWidth()) {
        ReadSection(if (firstVisit) "Explore series" else mangaText("Popular on") + " " + source.name,
            subtitle = if (firstVisit) source.name else "", onSeeAll = { scope.navigation.source = source.id })
        when {
            catalogue.results.isNotEmpty() -> com.cosmotune.ui.orbit.OrbitShelfRow(ReadMargin, ReadGutter) {
                items(catalogue.results.take(15), key = { "discover:${it.id}" }) { book ->
                    MangaBookCard(scope, book, if (firstVisit) mangaEditionLanguage(book, null) ?: mangaText("Catalogue listing") else null, width = 112.dp)
                }
            }
            catalogue.loading -> ReadLoadingShelf()
            catalogue.error != null -> ReadInlineBanner(requireNotNull(catalogue.error), actionLabel = mangaText("Open source"), onAction = { scope.navigation.source = source.id })
            else -> Text(mangaText("No series found"), style = ReadType.body(), color = orbitLook().dim, modifier = Modifier.padding(horizontal = ReadMargin))
        }
    }
}

/**
 * "Forgot PIN?" on the locked page: [plan] says whether the computer's own sign-in ([signIn]) vouches for the listener or the
 * reset has to clear what the lock guards. [update] changes the library; [onDone] opens Manga.
 */
internal class MangaForgotPin(
    val plan: MangaPinReset,
    val signIn: suspend () -> Boolean,
    val update: ((MangaLibraryState) -> MangaLibraryState) -> Unit,
    val onDone: () -> Unit,
)

/**
 * What Manga shows while its lock waits: the mode's name and Unlock. With [onPin] (Manga's own PIN) it has a PIN field; [onPin]
 * answers whether the PIN was right. [onUnlock] null leaves only the PIN. [forgot] adds "Forgot PIN?" under the PIN.
 */
@Composable
internal fun MangaLockedPage(onUnlock: (() -> Unit)?, onPin: ((String) -> Boolean)? = null, forgot: MangaForgotPin? = null) {
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var flow by remember { mutableStateOf(MangaPinRecoveryFlow()) }
    val scope = rememberCoroutineScope()
    fun tryPin() { if (onPin != null && pin.isNotEmpty()) { wrong = !onPin(pin); pin = "" } }
    Column(Modifier.fillMaxSize().padding(24.dp).testTag("manga:locked"), verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (forgot != null && flow.step != MangaPinStep.ENTER) {
            MangaForgotPinSteps(forgot, flow, onFlow = { flow = it }, onConfirm = {
                val next = flow.confirm(forgot.plan)
                flow = next
                when (next.step) {
                    MangaPinStep.CHECKING -> scope.launch { flow = flow.checked(runCatching { forgot.signIn() }.getOrDefault(false)) }
                    MangaPinStep.CLEARED -> { forgot.update(MangaPinRecovery::afterClear); forgot.onDone() }
                    else -> Unit
                }
            })
            return@Column
        }
        androidx.compose.material3.Text(mangaText("Manga is locked"), style = ReadType.titleLarge(), color = orbitLook().ink)
        if (onPin != null) Column(Modifier.widthIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            com.cosmotune.ui.orbit.OrbitInputField(pin, { typed -> pin = typed.filter(Char::isDigit).take(12); wrong = false }, mangaText("Manga PIN"), secret = true,
                error = wrong, modifier = Modifier.fillMaxWidth().testTag("manga:lock:pin").onPreviewKeyEvent { event ->
                    if (event.key == androidx.compose.ui.input.key.Key.Enter && event.type == androidx.compose.ui.input.key.KeyEventType.KeyUp) { tryPin(); true } else false
                })
            if (wrong) androidx.compose.material3.Text(mangaText("That PIN is not right"), style = ReadType.meta(), color = orbitLook().dim)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onPin != null) ReadButton(mangaText("Unlock"), ::tryPin, enabled = pin.length >= 4, modifier = Modifier.testTag("manga:unlock:pin"))
            if (onUnlock != null) ReadButton(mangaText(if (onPin != null) "Use system sign-in" else "Unlock"), onUnlock,
                kind = if (onPin != null) ReadKind.TONAL else ReadKind.FILLED, modifier = Modifier.testTag("manga:unlock"))
        }
        if (onPin != null && forgot != null) ReadTextButton(mangaText("Forgot PIN?"), { flow = flow.forgot() }, modifier = Modifier.testTag("manga:lock:forgot"))
    }
}

/** The steps after "Forgot PIN?": what the reset does, the computer's sign-in running, then a new PIN. */
@Composable
private fun MangaForgotPinSteps(forgot: MangaForgotPin, flow: MangaPinRecoveryFlow, onFlow: (MangaPinRecoveryFlow) -> Unit, onConfirm: () -> Unit) {
    val look = orbitLook()
    val signIn = forgot.plan as? MangaPinReset.SignIn
    Column(Modifier.widthIn(max = 360.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (flow.step) {
            MangaPinStep.NEW_PIN -> {
                var pin by remember { mutableStateOf("") }
                val problem = pin.takeIf { it.isNotEmpty() }?.let(MangaLockPin::problem)
                androidx.compose.material3.Text(mangaText("Choose a new Manga PIN"), style = ReadType.titleLarge(), color = look.ink)
                com.cosmotune.ui.orbit.OrbitInputField(pin, { typed -> pin = typed.filter(Char::isDigit).take(12) }, mangaText("New Manga PIN"), secret = true,
                    error = problem != null, modifier = Modifier.fillMaxWidth().testTag("manga:lock:reset:newpin"))
                androidx.compose.material3.Text(mangaText(problem ?: "4 to 12 digits"), style = ReadType.meta(), color = look.dim)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReadButton(mangaText("Save PIN"), {
                        val hashed = MangaLockPin.hash(pin)
                        forgot.update { MangaPinRecovery.afterSignIn(it, hashed) }
                        forgot.onDone()
                    }, enabled = pin.isNotEmpty() && problem == null, modifier = Modifier.testTag("manga:lock:reset:save"))
                    ReadTextButton(mangaText("Turn lock off"), { forgot.update { MangaPinRecovery.afterSignIn(it, null) }; forgot.onDone() },
                        modifier = Modifier.testTag("manga:lock:reset:off"))
                }
            }
            MangaPinStep.CHECKING -> {
                androidx.compose.material3.Text(mangaText("Forgot your Manga PIN?"), style = ReadType.titleLarge(), color = look.ink)
                androidx.compose.material3.Text(mangaText("Waiting for ") + (signIn?.prompt ?: mangaText("your sign-in")), style = ReadType.meta(), color = look.dim)
            }
            else -> {
                androidx.compose.material3.Text(mangaText("Forgot your Manga PIN?"), style = ReadType.titleLarge(), color = look.ink)
                androidx.compose.material3.Text(mangaText(MangaPinRecovery.explanation(forgot.plan)), style = ReadType.meta(), color = look.dim)
                flow.message?.let { androidx.compose.material3.Text(mangaText(it), style = ReadType.meta(), color = look.ink) }
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReadButton(mangaText(if (signIn != null) "Sign in" else "Reset lock"), onConfirm, modifier = Modifier.testTag("manga:lock:reset"))
                    ReadTextButton(mangaText("Cancel"), { onFlow(flow.cancel()) }, modifier = Modifier.testTag("manga:lock:reset:cancel"))
                }
            }
        }
    }
}

/**
 * While Manga is open and a WebDAV folder is set: syncs once on opening, then 20 s after the library last changed in a way worth
 * syncing (a page turn is not; a finished chapter is). A failure shows under WebDAV sync in Settings › Manga.
 */
@Composable
internal fun MangaWebDavAutoSync(repository: MangaRepository) {
    val connected = repository.store.state.collectAsState().value.webDav != null
    if (!connected) return
    LaunchedEffect(repository) {
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        repository.store.state.map { com.cosmotune.manga.data.SyncMangaLibrary.changeSignal(it) }.distinctUntilChanged().drop(1)
            .debounce(20_000L).collect { runCatching { repository.syncWebDav() } }
    }
    LaunchedEffect(repository) { runCatching { repository.syncWebDav() } }
}

/** Whether this run has not cleared page storage yet. */
internal object MangaStartCleanup { @Volatile var pending = true }
