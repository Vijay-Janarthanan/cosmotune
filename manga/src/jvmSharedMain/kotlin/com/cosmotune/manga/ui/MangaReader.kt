package com.cosmotune.manga.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.ChromeReaderMode
import androidx.compose.material.icons.rounded.ScreenLockRotation
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.cosmotune.manga.data.*
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.kit.KitSheet
import com.cosmotune.ui.orbit.OrbitReaderButton
import com.cosmotune.ui.orbit.OrbitReaderCard
import com.cosmotune.ui.orbit.WatchRoundButton
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.ui.orbit.orbitLook
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * The manga reader (board D): the pages full screen on black with nothing over them until a tap on the middle third, which brings
 * up the slim card at the foot in the series' colour: back, "Chapter 12, page 6 of 22", the page line with its moon
 * (tap or drag to go to a page), and the round buttons (previous, next page or chapter, zoom out and in, the reading mode, the
 * chapters). A swipe puts the card away again; the outer thirds turn the page (mirrored for right-to-left). Pinch and double-tap
 * zoom. Music keeps playing.
 */
@Composable
internal fun MangaReader(repository: MangaRepository, chapter: MangaChapter, book: MangaBook?, hasNext: Boolean, onBack: () -> Unit, onNext: () -> Unit,
    onChapter: (MangaChapter) -> Unit = {}, onRecover: (() -> Unit)? = null) {
    val reading by repository.store.state.collectAsState()
    ReaderKeepScreenOn(reading.readerKeepScreenOn)
    // Time with the reader open counts toward Statistics, a minute at a time (the last part minute when it closes).
    LaunchedEffect(Unit) {
        var since = System.currentTimeMillis()
        try {
            while (true) { kotlinx.coroutines.delay(60_000); val now = System.currentTimeMillis(); runCatching { repository.store.addReadingTime(now - since) }; since = now }
        } finally {
            val left = System.currentTimeMillis() - since
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { repository.store.addReadingTime(left) } }
        }
    }
    key(chapter.id) {
        MangaBackHandler(true, onBack)
        var pages by remember { mutableStateOf(emptyList<MangaPage>()) }
        var error by remember { mutableStateOf<String?>(null) }
        var verificationAddress by remember { mutableStateOf<String?>(null) }
        var retry by remember { mutableIntStateOf(0) }
        var loading by remember { mutableStateOf(true) }
        var controls by rememberSaveable { mutableStateOf(false) }
        var settings by remember { mutableStateOf(false) }
        var readerSettings by remember { mutableStateOf(false) }
        var chapters by remember { mutableStateOf(false) }
        val rotation = rememberReaderRotation()
        val saved = remember { repository.store.state.value.placeFor(chapter) }
        // A series keeps the direction and scale chosen for it; a new one starts with the defaults of Settings › Manga.
        var mode by rememberSaveable { mutableStateOf(repository.store.state.value.let { it.seriesMode[chapter.bookId] ?: saved?.mode ?: it.readerMode }) }
        val library by repository.store.state.collectAsState()
        val fit = library.seriesFit[chapter.bookId] ?: library.readerFit
        LaunchedEffect(mode) {
            if (library.seriesMode[chapter.bookId] != mode && library.books.any { it.id == chapter.bookId })
                runCatching { repository.store.update { it.copy(seriesMode = it.seriesMode + (chapter.bookId to mode)) } }
        }
        val scope = rememberCoroutineScope()
        // Zoom per page, shared by gestures, keys and the buttons; a page opens at 100 %.
        val zoom = remember { mutableStateMapOf<String, Float>() }
        var current by remember { mutableStateOf<String?>(null) }
        // Reader keys keep working after a control is clicked: the controls hand focus back to the pages.
        val focus = remember { FocusRequester() }
        fun zoomBy(factor: Float) {
            current?.let { id -> zoom[id] = ((zoom[id] ?: 1f) * factor).coerceIn(1f, 5f) }
            runCatching { focus.requestFocus() }
        }
        fun chooseFit(value: MangaReaderFit) {
            scope.launch {
                try { repository.store.update { it.copy(seriesFit = it.seriesFit + (chapter.bookId to value)) } }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { error = failure.message ?: "Reader setting could not be saved" }
                runCatching { focus.requestFocus() }
            }
        }
        val revision by repository.sourceChanges.collectAsState()
        LaunchedEffect(retry, revision) {
            loading = true; error = null
            verificationAddress = null
            try { pages = repository.pages(chapter, refresh = retry > 0); check(pages.isNotEmpty()) { "No pages are available for this chapter" } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = failure.message ?: "Chapter could not be loaded"; verificationAddress = (failure as? MangaBrowserRequired)?.address }
            finally { loading = false }
        }
        Box(Modifier.fillMaxSize().background(readerGround(reading.readerBackground))) {
            when {
                // The chapter's name shows at once while its pages come, with the way back in the corner.
                loading -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    CircularProgressIndicator(color = Color.White.copy(alpha = 0.7f))
                    Text(chapterHeading(chapter), style = ReadType.meta(), color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(top = 14.dp))
                }
                // The problem stands on a card of the page's own ground, so it reads in both palettes over the black.
                error != null -> Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 72.dp, start = 16.dp, end = 16.dp).widthIn(max = 560.dp)
                    .clip(ReadShape.md).background(orbitLook().ground).verticalScroll(rememberScrollState()).padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(mangaText("This chapter could not be opened"), style = ReadType.titleLarge(), color = orbitLook().ink)
                    Text(error.orEmpty(), style = ReadType.body(), color = orbitLook().dim)
                    ReadButton(mangaText("Retry"), { retry++ })
                    if (onRecover != null) ReadTextButton(mangaText("Find this chapter"), onRecover, Modifier.testTag("manga:recover:reader"))
                    if (chapter.sourceId != "local") MangaVerificationControls(repository, chapter.sourceId, verificationAddress)
                }
                else -> ReaderPages(repository, chapter, book, pages, saved?.page ?: 0, saved?.pageOffsetPx ?: 0, mode, fit, zoom, { current = it }, ::zoomBy, focus,
                    controls, hasNext, { controls = !controls }, { controls = false }, ReaderActions({ settings = true }, { readerSettings = true }, { chapters = true }, rotation),
                    onBack, onNext, onRecover)
            }
            // While the chapter loads or fails there are no pages to tap, so the way back stays in the corner.
            if (loading || error != null) WatchRoundButton(CosmoIcons.ChevronLeft, mangaText("Back"), orbitLook(), onBack, ink = Color.White,
                modifier = Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp))
        }
        if (settings) KitSheet(onDismiss = { settings = false; runCatching { focus.requestFocus() } }) {
            ReadSheetHeader(mangaText("Reading mode"), onDone = { settings = false; runCatching { focus.requestFocus() } })
            ReadSheetSection(mangaText("Direction")) {
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    readerModeOrder.forEach { item -> ReadChip(mangaText(readerModeLabel(item)), mode == item, { mode = item }) }
                }
            }
            if (mode == MangaReaderMode.WEBTOON) com.cosmotune.ui.orbit.OrbitSwitchRow(mangaText("Space between pages"), reading.readerWebtoonGaps, { on ->
                scope.launch { runCatching { repository.store.update { it.copy(readerWebtoonGaps = on) } } }
            }, plain = true, modifier = Modifier.testTag("manga:reader:gaps"))
            if (mode != MangaReaderMode.WEBTOON) ReadSheetSection(mangaText("Scale")) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ReadChip(mangaText("Fit page"), fit == MangaReaderFit.PAGE, { chooseFit(MangaReaderFit.PAGE) })
                    ReadChip(mangaText("Fit width"), fit == MangaReaderFit.WIDTH, { chooseFit(MangaReaderFit.WIDTH) })
                }
            }
            ReadSheetRow(mangaText(if (library.readerMode == mode) "This is the default for new series" else "Use ${readerModeLabel(mode).lowercase()} for new series"), CosmoIcons.Check,
                enabled = library.readerMode != mode, onClick = { scope.launch {
                    try { repository.store.update { it.copy(readerMode = mode) } }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) { error = failure.message ?: "Reader setting could not be saved" }
                } })
            Text(mangaText("The direction and scale you choose here are kept for this series. Settings › Manga sets them for new series."), style = ReadType.meta(),
                color = orbitLook().dim, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            Spacer(Modifier.height(16.dp))
        }
        if (readerSettings) KitSheet(onDismiss = { readerSettings = false; runCatching { focus.requestFocus() } }) {
            ReadSheetHeader(mangaText("Reader settings"), onDone = { readerSettings = false; runCatching { focus.requestFocus() } })
            fun change(block: (MangaLibraryState) -> MangaLibraryState) = scope.launch {
                try { repository.store.update(block) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { error = failure.message ?: "Reader setting could not be saved" }
            }
            ReadSheetSection(mangaText("Brightness") + ", ${(library.readerBrightness * 100).roundToInt()}%") {
                ReadSlider(library.readerBrightness, { value -> change { it.copy(readerBrightness = value.coerceIn(0.3f, 1f)) } }, 0.3f..1f, 6, "Brightness",
                    Modifier.testTag("manga:reader:brightness"))
            }
            MangaReaderImageOptions(library, Modifier.padding(horizontal = 20.dp)) { block -> change(block) }
            com.cosmotune.ui.orbit.OrbitSwitchRow(mangaText("Keep screen on while reading"), library.readerKeepScreenOn, { on -> change { it.copy(readerKeepScreenOn = on) } },
                Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
            com.cosmotune.ui.orbit.OrbitSwitchRow(mangaText("Page number at the foot"), library.readerPageNumber, { on -> change { it.copy(readerPageNumber = on) } },
                Modifier.padding(horizontal = 20.dp, vertical = 4.dp), detail = mangaText("While the reader's card is hidden"))
            Spacer(Modifier.height(16.dp))
        }
        if (chapters && book != null) KitSheet(onDismiss = { chapters = false; runCatching { focus.requestFocus() } }) {
            ReadSheetHeader(book.title, onDone = { chapters = false }, doneLabel = "Close")
            val listed = book.listedChapters(chapter.edition)
            val list = rememberLazyListState(initialFirstVisibleItemIndex = listed.indexOfFirst { it.id == chapter.id }.coerceAtLeast(0))
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp).testTag("manga:reader:chapters"), state = list) {
                itemsIndexed(listed, key = { _, item -> item.id }) { index, item ->
                    val read = item.id in library.readChapters
                    ReadChapterRow(item.title, if (item.id == chapter.id) mangaText("Reading now") else chapterSubtitle(item, library.progress[item.bookId], read),
                        read = read, fresh = item.id in library.newChapters, download = ReadDownload.NONE,
                        onClick = { chapters = false; if (item.id != chapter.id) onChapter(item) }, onLongClick = {}, onDownload = {},
                        modifier = Modifier.padding(horizontal = 16.dp), next = item.id == chapter.id, number = chapterNumber(item, index + 1))
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** What the reader's card opens: the reading mode, the reader's settings, the chapters, and the orientation lock where there is one. */
internal class ReaderActions(val mode: () -> Unit, val settings: () -> Unit, val chapters: () -> Unit, val rotation: ReaderRotation?)

@OptIn(ExperimentalFoundationApi::class, kotlinx.coroutines.FlowPreview::class)
@Composable
private fun BoxScope.ReaderPages(repository: MangaRepository, chapter: MangaChapter, book: MangaBook?, pages: List<MangaPage>, initialPage: Int, initialOffset: Int,
    mode: MangaReaderMode, fit: MangaReaderFit, zoom: MutableMap<String, Float>, onCurrent: (String) -> Unit, zoomBy: (Float) -> Unit, focus: FocusRequester,
    controls: Boolean, hasNext: Boolean, toggleControls: () -> Unit, hideControls: () -> Unit, actions: ReaderActions, onBack: () -> Unit, onNext: () -> Unit,
    onRecover: (() -> Unit)?) {
    val library by repository.store.state.collectAsState()
    val initial = initialPage.coerceIn(pages.indices)
    // The page the reader opens on is asked for before its neighbours and before any download (see MangaRepository.expedite).
    remember(chapter.id, pages) { repository.expedite(pages[initial]) }
    DisposableEffect(chapter.id) { onDispose { repository.expedite(null) } }
    var held by remember { mutableStateOf<Pair<File, String?>?>(null) }
    // Two pages side by side only in the paged modes and only while the window is wider than tall.
    var wide by remember { mutableStateOf(false) }
    // Each view is a page index × 4 plus its part (0 whole, 1 left half, 2 right half) so a split wide page is two views.
    val widePages = remember { mutableStateMapOf<Int, Boolean>() }
    val twoUp = library.readerSpread && wide && mode != MangaReaderMode.WEBTOON
    val splitting = library.readerSplitWide && !twoUp && mode != MangaReaderMode.WEBTOON
    val spreads = remember(pages.size, twoUp, library.readerCoverAlone, splitting, mode, widePages.toMap()) {
        when {
            twoUp -> mangaSpreads(pages.size, library.readerCoverAlone).map { spread -> spread.map { it * 4 } }
            splitting -> mangaSplitViews(pages.size, { widePages[it] == true }, mode == MangaReaderMode.PAGES_RTL)
            else -> pages.indices.map { listOf(it * 4) }
        }
    }
    fun spreadOf(index: Int): Int = spreads.indexOfFirst { views -> views.any { it / 4 == index } }.coerceAtLeast(0)
    // Which pages are wide is learnt as each page's file arrives.
    fun learnSize(index: Int, file: File) { if (splitting && index !in widePages) MangaPageImages.size(file)?.let { (w, h) -> widePages[index] = w > h * 1.1f } }
    val pager = rememberPagerState(initialPage = spreadOf(initial)) { spreads.size }
    // When the spreads change (the window turned, the setting changed) the reader stays on the same page.
    var shownPage by remember { mutableIntStateOf(initial) }
    LaunchedEffect(spreads) { val target = spreadOf(shownPage); if (target != pager.currentPage) pager.scrollToPage(target) }
    val treatment = MangaPageTreatment(library.readerCrop, library.readerRotateWide && !(library.readerSpread && wide) && !library.readerSplitWide)
    val scroll = rememberLazyListState(initialFirstVisibleItemIndex = initial)
    var restorePending by remember { mutableStateOf(mode == MangaReaderMode.WEBTOON && initialOffset > 0) }
    var previousMode by remember { mutableStateOf(mode) }
    val scope = rememberCoroutineScope()
    val page = if (mode == MangaReaderMode.WEBTOON) scroll.firstVisibleItemIndex.coerceAtMost(pages.lastIndex) else (spreads.getOrNull(pager.settledPage)?.first() ?: 0) / 4
    SideEffect { shownPage = page }
    val latestSpreads by rememberUpdatedState(spreads)
    // A placeholder or an unreadable final page must not mark the chapter read locally or on another device.
    val decoded = remember(pages) { mutableStateMapOf<Int, Boolean>() }
    fun finalSpreadRead() = pager.settledPage == latestSpreads.lastIndex && latestSpreads.last().all { decoded[it] == true }
    val lastShown = mode != MangaReaderMode.WEBTOON && finalSpreadRead()
    val readyImages = remember { mutableStateMapOf<Int, Boolean>() }
    SideEffect { pages.getOrNull(page)?.let { onCurrent(it.id) } }
    // A swipe or a drag means reading has started: the chrome steps aside (a tap on the middle brings it back).
    val pagerDragged by pager.interactionSource.collectIsDraggedAsState()
    val listDragged by scroll.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(pagerDragged || listDragged) { if (pagerDragged || listDragged) hideControls() }
    LaunchedEffect(page) {
        // Fetch the next pages ahead of the reader (none on mobile data when that is asked); failures surface when the page is shown.
        kotlinx.coroutines.delay(150)
        val ahead = if (com.cosmotune.manga.data.MangaNetwork.aheadAllowed(library)) library.readerPreloadPages.coerceIn(0, 8) else 0
        for (index in mangaPrefetchOrder(page, pages.size, ahead)) {
            try { repository.pageFile(pages[index], chapter.sourceId).let { file -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { learnSize(index, file) } } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { }
        }
    }
    LaunchedEffect(mode, readyImages[initial]) {
        if (restorePending && mode == MangaReaderMode.WEBTOON && readyImages[initial] == true) {
            // A loading placeholder cannot hold the offset of a long decoded image.
            withFrameNanos { }; withFrameNanos { }
            scroll.scrollToItem(initial, initialOffset.coerceIn(0, 10_000_000))
            restorePending = false
        }
    }
    val endVisible by remember { derivedStateOf {
        val visible = scroll.layoutInfo.visibleItemsInfo
        !scroll.canScrollForward && visible.any { it.index == pages.size } &&
            visible.filter { it.index in pages.indices }.all { readyImages[it.index] == true }
    } }
    var webtoonFinished by remember { mutableStateOf(false) }
    LaunchedEffect(mode, endVisible) {
        webtoonFinished = false
        if (mode == MangaReaderMode.WEBTOON && endVisible) {
            // Give decoded image aspect ratios two layout frames to replace their loading placeholders.
            withFrameNanos { }; withFrameNanos { }
            webtoonFinished = endVisible
        }
    }
    LaunchedEffect(mode) {
        if (mode != previousMode) {
            if (mode == MangaReaderMode.WEBTOON) scroll.scrollToItem((spreads.getOrNull(pager.currentPage)?.first() ?: 0) / 4)
            else if (previousMode == MangaReaderMode.WEBTOON) pager.scrollToPage(spreadOf(scroll.firstVisibleItemIndex))
            previousMode = mode
        }
    }
    var progressError by remember { mutableStateOf(false) }
    var progressRetry by remember { mutableIntStateOf(0) }
    suspend fun saveProgress(index: Int, offset: Int, finished: Boolean) {
        try {
            repository.store.progress(MangaProgress(chapter.bookId, chapter.id, index, pages.size, mode,
                reachedEnd = finished, pageOffsetPx = offset.coerceIn(0, 10_000_000)))
            progressError = false
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { progressError = true }
    }
    LaunchedEffect(mode, progressRetry) {
        fun current(): Triple<Int, Int, Boolean> {
            val spread = latestSpreads.getOrNull(pager.settledPage)
            val index = if (mode == MangaReaderMode.WEBTOON) scroll.firstVisibleItemIndex.coerceAtMost(pages.lastIndex) else (spread?.first() ?: 0) / 4
            val offset = if (mode == MangaReaderMode.WEBTOON) scroll.firstVisibleItemScrollOffset else 0
            return Triple(index, offset, if (mode == MangaReaderMode.WEBTOON) webtoonFinished else finalSpreadRead())
        }
        try {
            snapshotFlow { if (restorePending) null else current() }.filterNotNull().distinctUntilChanged().debounce(200).collect { (index, offset, finished) ->
                if (!restorePending) saveProgress(index, offset, finished)
            }
        } finally {
            // Leaving a chapter flushes the last scroll position even inside the debounce interval.
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                val (index, offset, finished) = current()
                if (!restorePending) saveProgress(index, offset, finished)
            }
        }
    }
    fun go(target: Int) {
        restorePending = false
        val safe = target.coerceIn(pages.indices)
        scope.launch {
            if (mode == MangaReaderMode.WEBTOON) { if (library.readerEInk) scroll.scrollToItem(safe) else scroll.animateScrollToItem(safe) }
            else if (library.readerEInk) pager.scrollToPage(spreadOf(safe)) else pager.animateScrollToPage(spreadOf(safe))
        }
    }
    /** One page (or spread) on, [by] +1, or back, -1, in the paged modes. */
    fun step(by: Int) {
        restorePending = false
        val target = (pager.settledPage + by).coerceIn(spreads.indices)
        scope.launch { if (library.readerEInk) pager.scrollToPage(target) else pager.animateScrollToPage(target) }
    }
    fun scrollScreen(direction: Int) {
        restorePending = false
        val distance = direction * (scroll.layoutInfo.viewportSize.height * .85f).coerceAtLeast(100f)
        scope.launch { if (library.readerEInk) scroll.scrollBy(distance) else scroll.animateScrollBy(distance) }
    }
    fun scrollLine(direction: Int) {
        if (library.readerEInk) {
            scrollScreen(direction)
            return
        }
        restorePending = false
        val distance = direction * (scroll.layoutInfo.viewportSize.height * .1f).coerceAtLeast(24f)
        scope.launch { scroll.scrollBy(distance) }
    }
    val finished = if (mode == MangaReaderMode.WEBTOON) webtoonFinished else lastShown
    fun advance() {
        if (mode == MangaReaderMode.WEBTOON && !webtoonFinished) scrollScreen(1)
        else if (lastShown || mode == MangaReaderMode.WEBTOON && webtoonFinished) scope.launch {
            try { if (!library.incognito) repository.store.markRead(chapter, true); onNext() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { progressError = true }
        }
        else step(1)
    }
    fun back() { if (mode == MangaReaderMode.WEBTOON) scrollScreen(-1) else step(-1) }
    val onTap: (Float, Float, Float, Float) -> Unit = { x, y, width, height ->
        when (readerTap(x, y, width, height, mode, library.readerTapZones, library.readerTapInvert)) {
            ReaderTap.MENU -> toggleControls()
            ReaderTap.NEXT -> { hideControls(); advance() }
            ReaderTap.PREVIOUS -> { hideControls(); back() }
        }
    }
    val wheelZoom by rememberUpdatedState(zoomBy)
    Box(Modifier.fillMaxSize().testTag("manga:reader").pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type != PointerEventType.Scroll || !event.keyboardModifiers.isCtrlPressed) continue
                val delta = event.changes.firstOrNull()?.scrollDelta?.y ?: continue
                if (delta == 0f) continue
                event.changes.forEach { it.consume() }
                wheelZoom(if (delta < 0f) 1.25f else 0.8f)
            }
        }
    }.focusRequester(focus).onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) false
        // Leave vertical navigation to the page's Retry and Find actions when it cannot be displayed.
        else if ((event.key == Key.DirectionUp || event.key == Key.DirectionDown) &&
            (if (mode == MangaReaderMode.WEBTOON) readyImages[page] == false else spreads.getOrNull(pager.settledPage)?.any { decoded[it] != true } == true)) false
        else when (event.key) {
            Key.Escape -> { if (controls) onBack() else toggleControls(); true }
            Key.F11 -> { toggleControls(); true }
            Key.DirectionRight -> { if (mode == MangaReaderMode.WEBTOON) scrollScreen(1) else step(if (mode == MangaReaderMode.PAGES_RTL) -1 else 1); true }
            Key.DirectionLeft -> { if (mode == MangaReaderMode.WEBTOON) scrollScreen(-1) else step(if (mode == MangaReaderMode.PAGES_RTL) 1 else -1); true }
            Key.PageDown, Key.Spacebar -> { if (mode == MangaReaderMode.WEBTOON) scrollScreen(1) else step(1); true }
            Key.PageUp -> { if (mode == MangaReaderMode.WEBTOON) scrollScreen(-1) else step(-1); true }
            // Volume keys turn pages where the device has them, when that is on in the reader's settings.
            Key.VolumeDown -> if (!library.readerVolumeKeys) false else { advance(); true }
            Key.VolumeUp -> if (!library.readerVolumeKeys) false else { back(); true }
            Key.DirectionDown -> when (mode) { MangaReaderMode.WEBTOON -> { scrollLine(1); true }; MangaReaderMode.PAGES_VERTICAL -> { step(1); true }; else -> false }
            Key.DirectionUp -> when (mode) { MangaReaderMode.WEBTOON -> { scrollLine(-1); true }; MangaReaderMode.PAGES_VERTICAL -> { step(-1); true }; else -> false }
            Key.Plus, Key.Equals, Key.NumPadAdd -> { zoomBy(1.25f); true }
            Key.Minus, Key.NumPadSubtract -> { zoomBy(0.8f); true }
            Key.Zero, Key.NumPad0 -> { pages.getOrNull(page)?.let { zoom.remove(it.id) }; true }
            else -> false
        }
    }.focusable().onSizeChanged { wide = it.width > it.height }) {
        val filter = if (library.readerEInk && library.readerFilter == MangaReaderFilter.NONE) readerEInkFilter else readerFilter(library.readerFilter)
        if (mode == MangaReaderMode.WEBTOON) LazyColumn(state = scroll, modifier = Modifier.fillMaxSize().testTag("manga:webtoon"),
            verticalArrangement = if (library.readerWebtoonGaps) Arrangement.spacedBy(16.dp) else Arrangement.Top) {
            itemsIndexed(pages, key = { _, item -> item.id }) { index, item ->
                MangaImage(repository, item, chapter.sourceId, webtoon = true, fitWidth = true, zoom[item.id] ?: 1f, { zoom[item.id] = it }, onTap,
                    onReady = { ready -> readyImages[index] = ready }, treatment = treatment.copy(rotateWide = false), filter = filter, onHold = { file, mark -> held = file to mark }, onRecover = onRecover)
            }
            item(key = "chapter-end") { Box(Modifier.fillMaxWidth().height(1.dp).testTag("manga:chapter-end")) }
        } else {
        val pageContent: @Composable (Int) -> Unit = { index ->
            val spread = spreads[index]
            if (spread.size == 1) {
                val view = spread.single()
                val item = pages[view / 4]
                MangaImage(repository, item, chapter.sourceId, webtoon = false, fitWidth = fit == MangaReaderFit.WIDTH, zoom[item.id] ?: 1f, { zoom[item.id] = it }, onTap,
                    onReady = { if (it) decoded[view] = true },
                    treatment = treatment.copy(half = view % 4), filter = filter, onHold = { file, mark -> held = file to mark }, onFile = { learnSize(view / 4, it) }, onRecover = onRecover)
            } else Row(Modifier.fillMaxSize().testTag("manga:spread")) {
                // Right to left reads the right-hand page first.
                (if (mode == MangaReaderMode.PAGES_RTL) spread.reversed() else spread).forEachIndexed { side, view ->
                    val item = pages[view / 4]
                    Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = if (side == 0) Alignment.CenterEnd else Alignment.CenterStart) {
                        MangaImage(repository, item, chapter.sourceId, webtoon = false, fitWidth = false, zoom[item.id] ?: 1f, { zoom[item.id] = it },
                            { x, y, width, height -> onTap(x + side * width, y, width * 2, height) }, onReady = { if (it) decoded[view] = true },
                            treatment = treatment, filter = filter, onHold = { file, mark -> held = file to mark }, onRecover = onRecover)
                    }
                }
            }
        }
        if (mode == MangaReaderMode.PAGES_VERTICAL) VerticalPager(pager, beyondViewportPageCount = 0, modifier = Modifier.fillMaxSize().testTag("manga:vertical")) { pageContent(it) }
        else HorizontalPager(pager, reverseLayout = mode == MangaReaderMode.PAGES_RTL, beyondViewportPageCount = 0, modifier = Modifier.fillMaxSize()) { pageContent(it) }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // On an e-ink screen a short black flash between pages clears the ghost of the last one.
    var flash by remember { mutableStateOf(false) }
    LaunchedEffect(pager.settledPage, scroll.firstVisibleItemIndex) {
        if (library.readerEInk && library.readerEInkFlash) { flash = true; kotlinx.coroutines.delay(120); flash = false }
    }
    if (flash) Box(Modifier.fillMaxSize().background(Color.Black).testTag("manga:reader:flash"))
    held?.let { (file, mark) -> MangaPageActions(repository, chapter, book, file, mark, page) { held = null; runCatching { focus.requestFocus() } } }
    // Brightness is a dimming over the pages (the system's own stays as it is); it never takes a tap.
    if (library.readerBrightness < 1f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = (1f - library.readerBrightness).coerceIn(0f, 0.7f))))
    // With the card hidden, a faint "6 / 22" at the foot says where the reader is (Mihon's page number).
    if (!controls && library.readerPageNumber && pages.size > 1) Text("${page + 1} / ${pages.size}", style = ReadType.caption(), color = Color.White.copy(alpha = 0.55f),
        modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = 6.dp).testTag("manga:reader:page"))
    val (solidFill, ink) = coverFill(book?.colourUrl(), book?.id ?: chapter.bookId)
    // The page shows through the card and the page slider as far as the listener chose (Settings › Manga, Reader settings).
    val fill = solidFill.copy(alpha = readerControlsAlpha(library.readerControlsOpacity))
    // Mihon 0.20's vertical navigator: in the strip and in top-to-bottom pages, a slider down the end edge goes to any page.
    if (controls && pages.size > 1 && (mode == MangaReaderMode.WEBTOON || mode == MangaReaderMode.PAGES_VERTICAL)) ReaderVerticalSeek(
        page, pages.size, ink, fill, { go(it) },
        Modifier.align(Alignment.CenterEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(end = 8.dp).fillMaxHeight(0.55f))
    BoxWithConstraints(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
    // Zoom buttons only where there is no pinch to do it (a wide window with a mouse); a phone gets the orientation lock instead.
    val pointer = maxWidth >= 840.dp
    Column(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = 620.dp).fillMaxWidth().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (progressError) ReadInlineBanner(mangaText("Reading progress could not be saved."), Modifier.background(orbitLook().ground, ReadShape.md),
            actionLabel = mangaText("Retry save"), onAction = { progressRetry++ })
        if (controls) OrbitReaderCard(
            label = readerLabel(chapter, page, pages.size),
            progress = { if (pages.size <= 1) 1f else page / (pages.size - 1f) },
            fill = fill, ink = ink,
            onSeek = if (pages.size > 1) ({ fraction -> go((fraction * (pages.size - 1)).roundToInt()) }) else null,
            leading = { OrbitReaderButton(CosmoIcons.ChevronLeft, mangaText("Back"), ink, solidFill, onBack) },
            modifier = Modifier.testTag("manga:reader:card"),
        ) {
            OrbitReaderButton(Icons.Rounded.SkipPrevious, mangaText("Previous"), ink, solidFill, ::back)
            OrbitReaderButton(if (finished) Icons.AutoMirrored.Rounded.ArrowForward else Icons.Rounded.SkipNext,
                mangaText(if (!finished) "Next" else if (hasNext) "Next chapter" else "Finish"), ink, solidFill, ::advance)
            Spacer(Modifier.weight(1f))
            OrbitReaderButton(CosmoIcons.List, mangaText("Chapters"), ink, solidFill, actions.chapters, Modifier.testTag("manga:reader:chapters-button"))
            OrbitReaderButton(Icons.Rounded.ChromeReaderMode, mangaText("Reading mode"), ink, solidFill, actions.mode, Modifier.testTag("manga:reader:mode"))
            if (pointer) {
                OrbitReaderButton(Icons.Rounded.ZoomOut, mangaText("Zoom out"), ink, solidFill, { zoomBy(0.8f) })
                OrbitReaderButton(Icons.Rounded.ZoomIn, mangaText("Zoom in"), ink, solidFill, { zoomBy(1.25f) })
            }
            actions.rotation?.let { rotation ->
                OrbitReaderButton(Icons.Rounded.ScreenLockRotation, mangaText(if (rotation.locked) "Let the screen turn" else "Hold this orientation"), ink, solidFill, rotation.toggle,
                    Modifier.testTag("manga:reader:rotate"), on = rotation.locked)
            }
            OrbitReaderButton(Icons.Rounded.Tune, mangaText("Reader settings"), ink, solidFill, actions.settings, Modifier.testTag("manga:reader:settings"))
        }
    }
    }
}

/** "Chapter 12, page 6 of 22" (the chapter's title when it has no number). */
internal fun readerLabel(chapter: MangaChapter, page: Int, pages: Int): String {
    return "${chapterHeading(chapter)}, page ${page + 1} of $pages"
}

/** The chapter as the reader names it: "Chapter 9", or its own title when it has no number. */
private fun chapterHeading(chapter: MangaChapter): String = chapterName(chapter).takeIf { it != "reading" }?.replaceFirstChar(Char::uppercase) ?: chapter.title


/** E-ink pages: grey with the contrast raised, so text and screentone stay crisp on a slow screen. */
private val readerEInkFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
    0.42f, 0.83f, 0.15f, 0f, -90f, 0.42f, 0.83f, 0.15f, 0f, -90f, 0.42f, 0.83f, 0.15f, 0f, -90f, 0f, 0f, 0f, 1f, 0f)))

/** The ground around the pages. */
internal fun readerGround(background: MangaReaderBackground): Color = when (background) {
    MangaReaderBackground.BLACK -> Color.Black
    MangaReaderBackground.GREY -> Color(0xFF3A3A3A)
    MangaReaderBackground.WHITE -> Color.White
}

/** The colour filter over the pages (Mihon's grayscale and invert, and a warm sepia for night reading). */
internal fun readerFilter(filter: MangaReaderFilter): androidx.compose.ui.graphics.ColorFilter? = when (filter) {
    MangaReaderFilter.NONE -> null
    MangaReaderFilter.GREY -> androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) })
    MangaReaderFilter.INVERT -> androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
        -1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)))
    MangaReaderFilter.SEPIA -> androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
        0.393f, 0.769f, 0.189f, 0f, 0f, 0.349f, 0.686f, 0.168f, 0f, 0f, 0.272f, 0.534f, 0.131f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
}

@Composable
private fun MangaImage(repository: MangaRepository, page: MangaPage, sourceId: String, webtoon: Boolean, fitWidth: Boolean, scale: Float,
    onScale: (Float) -> Unit, onTap: (Float, Float, Float, Float) -> Unit, onReady: (Boolean) -> Unit = {}, treatment: MangaPageTreatment = MangaPageTreatment(),
    filter: androidx.compose.ui.graphics.ColorFilter? = null, onHold: (File, String?) -> Unit = { _, _ -> }, onFile: (File) -> Unit = {},
    onRecover: (() -> Unit)? = null) {
    val latestHold = rememberUpdatedState(onHold)
    var file by remember(page.id) { mutableStateOf<File?>(null) }
    // The image's mark (its content), for hiding it here and wherever it comes back; shown once anyway when the listener asks.
    var mark by remember(page.id) { mutableStateOf<String?>(null) }
    var showHidden by remember(page.id) { mutableStateOf(false) }
    var animated by remember(page.id) { mutableStateOf(false) }
    val hiddenImages = repository.store.state.collectAsState().value.hiddenImages
    val latestReady = rememberUpdatedState(onReady)
    val latestScale = rememberUpdatedState(scale)
    val latestTap = rememberUpdatedState(onTap)
    DisposableEffect(page.id) { latestReady.value(false); onDispose { latestReady.value(false) } }
    var failure by remember(page.id) { mutableStateOf<String?>(null) }
    var retry by remember(page.id) { mutableIntStateOf(0) }
    var offset by remember(page.id) { mutableStateOf(Offset.Zero) }
    if (scale == 1f && offset != Offset.Zero) offset = Offset.Zero
    LaunchedEffect(page.id, retry, treatment) {
        failure = null
        try { file = repository.pageFile(page, sourceId).let { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            onFile(it); mark = runCatching { com.cosmotune.manga.data.MangaHiddenImages.mark(it) }.getOrNull()
            mangaTreatedPage(it, treatment).also { shown -> animated = mangaPlaysAnimation && com.cosmotune.manga.data.MangaAnimatedImage.isAnimated(shown) }
        } } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { failure = error.message ?: "Page could not be loaded" }
    }
    val transforms = rememberTransformableState { zoomChange, pan, _ ->
        val next = (latestScale.value * zoomChange).coerceIn(1f, 5f)
        onScale(next)
        offset = if (next == 1f) Offset.Zero else Offset((offset.x + pan.x).coerceIn(-2000f, 2000f), (offset.y + pan.y).coerceIn(-4000f, 4000f))
    }
    val tall = webtoon || fitWidth
    // Fit width in the paged modes scrolls the rest of a tall page vertically inside the page.
    val frame = if (webtoon) Modifier.fillMaxWidth().heightIn(min = 180.dp)
        else if (fitWidth) Modifier.fillMaxSize().verticalScroll(rememberScrollState()) else Modifier.fillMaxSize()
    val hidden = !showHidden && mark != null && mark in hiddenImages
    if (hidden || animated && file != null) LaunchedEffect(Unit) { latestReady.value(true) }
    // The page's zoom, pan, taps and hold, the same for a still page and a moving one.
    val pageModifier = (if (tall) Modifier.fillMaxWidth() else Modifier.fillMaxSize())
                .semantics { stateDescription = "Zoom ${(scale * 100).roundToInt()}%" }
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }
                .transformable(transforms, canPan = { latestScale.value > 1f })
                .pointerInput(page.id) {
                    detectTapGestures(
                        onTap = { position -> latestTap.value(position.x, position.y, size.width.toFloat(), size.height.toFloat()) },
                        onDoubleTap = { onScale(if (latestScale.value == 1f) 2f else 1f); offset = Offset.Zero },
                        // A hold on a page offers its actions: share or copy it, save it, use it as the cover.
                        onLongPress = { file?.let { latestHold.value(it, mark) } },
                    )
                }
    Box(frame, contentAlignment = if (fitWidth && !webtoon) Alignment.TopCenter else Alignment.Center) {
        if (hidden) Column(Modifier.then(if (webtoon) Modifier.fillMaxWidth().height(120.dp) else Modifier.fillMaxSize()).testTag("manga:page:hidden"),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
            Text(mangaText("Hidden image"), style = ReadType.meta(), color = Color.White.copy(alpha = 0.55f))
            ReadTextButton(mangaText("Show"), { showHidden = true })
        }
        else if (file != null && animated) MangaAnimatedPage(requireNotNull(file), fillWidth = tall, filter = filter, modifier = pageModifier)
        else if (file != null) AsyncImage(
            model = file, contentDescription = "Manga page", contentScale = if (tall) ContentScale.FillWidth else ContentScale.Fit, colorFilter = filter,
            modifier = pageModifier,
            onSuccess = { latestReady.value(true) },
            onError = { latestReady.value(false); failure = "This page could not be decoded" },
        )
        else if (failure == null) CircularProgressIndicator(color = Color.White.copy(alpha = 0.7f))
        failure?.let { message -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
            Text(message, style = ReadType.body(), color = Color.White)
            ReadTextButton(mangaText("Retry page"), { latestReady.value(false); file = null; retry++ })
            if (onRecover != null) ReadTextButton(mangaText("Find this chapter"), onRecover)
        } }
    }
}

/** What a held page offers (Mihon's page actions): share it (copy it on a computer), save it, or make it the series' cover. */
@Composable
private fun MangaPageActions(repository: MangaRepository, chapter: MangaChapter, book: MangaBook?, file: File, mark: String?, page: Int, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf<String?>(null) }
    val share = rememberMangaShare { message = it }
    val name = listOfNotNull(book?.title, chapter.title, "page ${page + 1}").joinToString(" - ")
    KitSheet(onDismiss = onDismiss) {
        ReadSheetHeader(mangaText("Page") + " ${page + 1}", onDone = onDismiss)
        ReadSheetRow(mangaText(share.shareLabel), CosmoIcons.Share, { share.sharePage(file) }, Modifier.testTag("manga:page:share"))
        ReadSheetRow(mangaText("Save page"), CosmoIcons.Download, { share.savePage(file, name) }, Modifier.testTag("manga:page:save"))
        if (book != null && repository.store.state.value.books.any { it.id == book.id }) ReadSheetRow(mangaText("Use as cover"), CosmoIcons.Check, { scope.launch {
            message = try { repository.store.cover(book.id, file); "Cover changed" } catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { failure.message ?: "The cover could not be changed" }
        } }, Modifier.testTag("manga:page:cover"))
        // Kotatsu's erase: an ad, a logo or a scanlator banner stays blank here and wherever the same image comes back.
        if (mark != null) ReadSheetRow(mangaText("Hide this image"), CosmoIcons.Close, { scope.launch {
            try { repository.store.update { com.cosmotune.manga.data.MangaHiddenImages.hide(it, mark, book?.title ?: chapter.title, System.currentTimeMillis()) }; onDismiss() }
            catch (cancelled: CancellationException) { throw cancelled } catch (failure: Exception) { message = failure.message ?: "The image could not be hidden" }
        } }, Modifier.testTag("manga:page:hide"))
        message?.let { Text(it, style = ReadType.meta(), color = orbitLook().dim, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
        Spacer(Modifier.height(16.dp))
    }
}

/** The directions in the order the reader's sheet and Settings › Manga list them. */
internal val readerModeOrder = listOf(MangaReaderMode.PAGES_LTR, MangaReaderMode.PAGES_RTL, MangaReaderMode.PAGES_VERTICAL, MangaReaderMode.WEBTOON)

/** A slider standing down the reader's end edge: the track, the place as a dot, and the page number beside it; drag or tap to go. */
@Composable
private fun ReaderVerticalSeek(page: Int, count: Int, ink: Color, fill: Color, onGo: (Int) -> Unit, modifier: Modifier = Modifier) {
    var dragging by remember { mutableStateOf<Int?>(null) }
    val shown = dragging ?: page
    val latestGo = rememberUpdatedState(onGo)
    Row(modifier.testTag("manga:reader:vseek"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (dragging != null) Text("${shown + 1} / $count", style = ReadType.meta(), color = ink,
            modifier = Modifier.clip(ReadShape.md).background(fill).padding(horizontal = 10.dp, vertical = 6.dp))
        Box(Modifier.fillMaxHeight().width(36.dp).clip(ReadShape.md).background(fill)
            .semantics(mergeDescendants = true) {
                contentDescription = "Page"
                progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo((shown + 1).toFloat(), 1f..count.toFloat())
                setProgress { value -> latestGo.value(value.roundToInt().coerceIn(1, count) - 1); true }
            }
            .pointerInput(count) {
                detectTapGestures { offset -> latestGo.value(readerSeekPage(offset.y, size.height.toFloat(), count)) }
            }
            .pointerInput(count) {
                detectVerticalDragGestures(
                    onDragStart = { offset -> dragging = readerSeekPage(offset.y, size.height.toFloat(), count) },
                    onDragEnd = { dragging?.let { latestGo.value(it) }; dragging = null },
                    onDragCancel = { dragging = null },
                ) { change, _ -> dragging = readerSeekPage(change.position.y, size.height.toFloat(), count) }
            }) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize().padding(vertical = 14.dp)) {
                val x = size.width / 2f
                drawLine(ink.copy(alpha = 0.3f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                val y = if (count <= 1) 0f else size.height * shown / (count - 1f)
                drawLine(ink, Offset(x, 0f), Offset(x, y), strokeWidth = 3.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                drawCircle(ink, radius = 7.dp.toPx(), center = Offset(x, y))
            }
        }
    }
}
