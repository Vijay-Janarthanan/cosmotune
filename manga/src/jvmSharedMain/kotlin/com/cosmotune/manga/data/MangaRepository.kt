package com.cosmotune.manga.data

import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import okhttp3.OkHttpClient
import okhttp3.Request

/** Capture before scheduling collection: suppress startup replay without losing a replacement installed before launch runs. */
internal fun kotlinx.coroutines.CoroutineScope.observeParserBundleChanges(
    bundles: kotlinx.coroutines.flow.StateFlow<org.koitharu.kotatsu.parsers.ParsersBundle>,
    changed: () -> Unit,
): kotlinx.coroutines.Job {
    val initial = bundles.value
    return launch {
        var observed = initial
        bundles.collect { next ->
            if (next !== observed) {
                observed = next
                changed()
            }
        }
    }
}

/**
 * The series a library update checks (Mihon's smart update): those on an enabled network source, without the finished ones whose
 * every chapter is read when [MangaLibraryState.updateSkipFinished] is on; taken a source at a time in turn, so the checks
 * running together are on different sources and no one website is asked for everything at once.
 */
fun mangaSeriesToUpdate(state: MangaLibraryState, enabled: Set<String>): List<MangaBook> {
    val wanted = state.books.filter { it.sourceId != "local" && it.sourceId in enabled }.filterNot { book ->
        state.updateSkipFinished && book.parserData?.state == "FINISHED" && book.chapters.isNotEmpty() && book.chapters.all { it.id in state.readChapters }
    }
    val bySource = wanted.groupBy { it.sourceId }.values.sortedByDescending { it.size }.map { it.iterator() }
    val result = ArrayList<MangaBook>(wanted.size)
    while (result.size < wanted.size) bySource.forEach { if (it.hasNext()) result += it.next() }
    return result
}

class MangaRepository(val store: MangaStore,
    /** Offline tests only: a parser in place of the pinned catalogue's. */
    internal val kotatsuParser: ((MangaSourceConfig, ParserContext) -> org.koitharu.kotatsu.parsers.MangaParser)? = null,
    private val platformSource: ((MangaSourceConfig, ParserContext) -> MangaSource)? = null) {
    val context = ParserContext(store.root, store.protection) { store.state.value.sources }
    /** The reading lists (MangaUpdates) and Komga's read marks, sent on when a chapter is finished. */
    val tracking = MangaTracking(store, context.httpClient)
    private val sources = LinkedHashMap<String, Pair<MangaSourceConfig, MangaSource>>()
    private val verificationConfigs = HashMap<String, MangaSourceConfig>()
    private val transfers = Mutex()
    private val updates = Mutex()
    // Guarded by transfers, including the instant a fetched file becomes visible to cache eviction.
    private val inFlightPins = HashMap<String, MutableSet<String>>()
    private val pageCache = File(store.root, "cache/network").apply { mkdirs() }
    private val changes = MutableStateFlow(0L)
    val sourceChanges = changes.asStateFlow()
    private val parserScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    /** Chapters waiting to be downloaded, one at a time, and the automatic download rules. */
    val downloads = MangaDownloadQueue(store, parserScope, { chapter, progress -> download(chapter, progress) },
        { ids -> takeOutDownloads(ids); trimDownloads() })
    init {
        tracking.watch(parserScope)
        downloads.watch()
        parserScope.launch { runCatching { checkDownloads() } }
        parserScope.observeParserBundleChanges(context.parserUpdates.bundle) {
            synchronized(this@MangaRepository) {
                sources.entries.removeAll { it.value.first.kind == "kotatsu" }
                changes.value++
            }
        }
    }
    fun refreshParsers() {
        if (store.state.value.parserAutoUpdates && kotatsuParser == null) parserScope.launch { context.parserUpdates.check() }
    }

    private suspend fun <T> parserRequest(id: String, block: suspend () -> T): T {
        context.parserUpdates.awaitReady()
        try { return block() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            if (!id.startsWith("kotatsu:") || !store.state.value.parserAutoUpdates || kotatsuParser != null) throw failure
            val previous = context.parsers
            val updated = context.parserUpdates.check(afterFailure = true)
            if (!updated && context.parsers === previous) throw failure
            invalidateSource(id)
            return block()
        }
    }
    internal var cacheClock: () -> Long = System::currentTimeMillis
    private data class BrowseKey(val source: MangaSourceConfig, val query: String, val offset: Int, val revision: Long)
    private data class PagesKey(val source: MangaSourceConfig, val chapter: MangaChapter, val revision: Long)
    private val catalogues = MangaRequestCache<BrowseKey, MangaBrowsePage>(32, CATALOGUE_TTL_MS) { cacheClock() }
    private val pageLists = MangaRequestCache<PagesKey, List<MangaPage>>(16, PAGE_LIST_TTL_MS) { cacheClock() }

    private fun enabledConfig(id: String) = store.state.value.sources.find { it.id == id && it.enabled && MangaSourcePolicy.allowed(it) }
        ?: error("Enable this source in Manga sources")

    @Synchronized fun invalidateSource(id: String) {
        context.verification.reset(id); verificationConfigs.remove(id); sources.remove(id); changes.value++
    }

    @Synchronized fun beginVerification(id: String, address: String? = null): MangaVerificationRequest {
        val config = enabledConfig(id)
        val website = source(id).verificationWebsite
        val chosen = MangaVerificationSessions.checked(address ?: website ?: error("This source does not provide a verification website."))
        website?.let { require(MangaVerificationSessions.origin(chosen) == MangaVerificationSessions.origin(MangaVerificationSessions.checked(it))) {
            "Verify the source website itself, rather than a different website."
        } }
        verificationConfigs[id] = config
        return context.verification.begin(id, chosen.toString())
    }

    @Synchronized fun completeVerification(request: MangaVerificationRequest, proof: MangaBrowserProof) {
        require(enabledConfig(request.sourceId) == verificationConfigs[request.sourceId]) { "The source settings changed. Verify it again." }
        context.verification.accept(request, proof)
        verificationConfigs.remove(request.sourceId)
        sources.remove(request.sourceId); changes.value++
    }

    @Synchronized fun source(id: String): MangaSource {
        val config = enabledConfig(id)
        sources[id]?.takeIf { it.first == config && ((it.second as? KotatsuSource)?.bundle?.let { bundle -> bundle === context.parsers } != false) }?.let { return it.second }
        if (sources[id] != null) { context.verification.reset(id); verificationConfigs.remove(id) }
        val source = sourceApi { when (config.kind) {
            "kotatsu" -> KotatsuSource(config, context, kotatsuParser?.invoke(config, context))
            "komga" -> KomgaSource(config, context.httpClient)
            "suwayomi" -> SuwayomiSource(config, context.httpClient)
            "template" -> TemplateMangaSource(config, context.httpClient)
            WikisourceNovelSource.KIND -> WikisourceNovelSource(config, context.httpClient)
            IReaderDirectory.KIND -> IReaderSource(config, context.httpClient)
            "mihon" -> platformSource?.invoke(config, context) ?: error("APK extension sources require the Android app")
            else -> error("Unknown manga source type: ${config.kind}")
        } }
        sources[id] = config to source
        while (sources.size > 8) sources.remove(sources.keys.first())
        return source
    }

    suspend fun chapters(book: MangaBook): MangaBook {
        val detail = previewChapters(book)
        if (store.state.value.books.none { it.id == book.id }) return detail
        store.save(detail)
        return store.state.value.books.find { it.id == book.id } ?: detail
    }

    internal suspend fun previewChapters(book: MangaBook): MangaBook = withContext(Dispatchers.IO) {
        if (book.sourceId.startsWith("kotatsu:")) refreshParsers()
        val detail = parserRequest(book.sourceId) { sourceApi { if (book.sourceId == "local") book else source(book.sourceId).details(book) } }
        require(detail.id == book.id && detail.sourceId == book.sourceId) { "The source returned a different series." }
        detail
    }

    private fun List<MangaPage>.complete(): Boolean = isNotEmpty() && all { page ->
        val file = page.localFile?.let(::File)
        file != null && file.isFile && file.length() > 0L && (page.savedBytes == null || page.savedBytes == file.length())
    }

    /** A missing, empty or truncated file must never leave the chapter stuck behind a completed-download check. */
    internal suspend fun checkDownloads() = withContext(Dispatchers.IO) {
        val broken = store.state.value.downloads.filterValues { !it.complete() }
        if (broken.isNotEmpty()) markIncomplete(broken)
    }

    private suspend fun markIncomplete(broken: Map<String, List<MangaPage>>) = store.update { state ->
        val ids = broken.filter { (id, pages) -> state.downloads[id] == pages }.keys
        state.copy(downloads = state.downloads - ids, incompleteDownloads = state.incompleteDownloads + ids)
    }

    suspend fun pages(chapter: MangaChapter, refresh: Boolean = false): List<MangaPage> = withContext(Dispatchers.IO) {
        store.state.value.downloads[chapter.id]?.let {
            if (it.complete()) return@withContext it
            markIncomplete(mapOf(chapter.id to it))
        }
        if (chapter.sourceId == "local") return@withContext store.archives.chapterPages(chapter)
        val config = enabledConfig(chapter.sourceId)
        pageLists.get(PagesKey(config, chapter, sourceChanges.value), refresh) {
            val result = parserRequest(chapter.sourceId) { sourceApi { source(chapter.sourceId).pages(chapter) } }
            check(enabledConfig(chapter.sourceId) == config) { "The source settings changed. Reload the chapter." }
            result
        }
    }

    /**
     * The words of a text chapter: a download first, then the copy kept from the last read (a week), then the source. The copy
     * lives with the page storage, so it follows its limit and Clear page storage.
     */
    suspend fun chapterText(chapter: MangaChapter, refresh: Boolean = false): MangaNovelChapter = withContext(Dispatchers.IO) {
        require(chapter.text) { "This chapter is pages, not text" }
        val file = textFile(chapter)
        store.state.value.downloads[chapter.id]?.let { saved ->
            if (saved.complete() && saved.singleOrNull()?.localFile == file.path)
                runCatching { return@withContext MangaNovelText.decode(file.readText()) }
            markIncomplete(mapOf(chapter.id to saved))
        }
        if (!refresh && chapter.id !in store.state.value.incompleteDownloads && file.isFile && cacheClock() - file.lastModified() in 0 until TEXT_TTL_MS)
            runCatching { return@withContext MangaNovelText.decode(file.readText()).also { file.setLastModified(cacheClock()) } }
        val config = enabledConfig(chapter.sourceId)
        val text = parserRequest(chapter.sourceId) { sourceApi {
            (source(chapter.sourceId) as? MangaTextSource ?: error("This source has no text chapters")).chapterText(chapter)
        } }
        check(enabledConfig(chapter.sourceId) == config) { "The source settings changed. Reload the chapter." }
        require(text.blocks.isNotEmpty()) { "This chapter has no text" }
        val encoded = MangaNovelText.encode(text)
        transfers.withLock {
            trimCache(encoded.length.toLong(), setOf(file.path))
            val temporary = File.createTempFile("text-", ".part", pageCache)
            try { temporary.writeText(encoded); MangaArchive.move(temporary, file); file.setLastModified(cacheClock()) } finally { temporary.delete() }
        }
        text
    }

    private fun textFile(chapter: MangaChapter): File = File(pageCache, MessageDigest.getInstance("SHA-256")
        .digest((chapter.sourceId + "\ntext\n" + chapter.id).toByteArray()).joinToString("") { "%02x".format(it) } + ".text")

    suspend fun browse(sourceId: String, query: String, offset: Int): MangaBrowsePage = withContext(Dispatchers.IO) {
        val config = enabledConfig(sourceId)
        catalogues.get(BrowseKey(config, query, offset, sourceChanges.value)) {
            val result = parserRequest(sourceId) { sourceApi { source(sourceId).browse(query, offset) } }
            check(enabledConfig(sourceId) == config) { "The source settings changed. Reload the catalogue." }
            result
        }
    }

    /** The series [book]'s source suggests beside it (the series page's Related row); empty when it suggests none. */
    suspend fun related(book: MangaBook): List<MangaBook> = withContext(Dispatchers.IO) {
        if (book.sourceId == "local" || store.state.value.sources.none { it.id == book.sourceId && it.enabled }) emptyList()
        else parserRequest(book.sourceId) { sourceApi { source(book.sourceId).related(book) } }
    }

    /** The orders [sourceId] lists its catalogue in, for Browse's feed and its top lists. */
    suspend fun orders(sourceId: String): Set<MangaListOrder> = withContext(Dispatchers.IO) { runCatching { source(sourceId).orders }.getOrDefault(emptySet()) }

    /** A source's catalogue in [order], cached like [browse]. */
    suspend fun catalogue(sourceId: String, order: MangaListOrder, offset: Int = 0): MangaBrowsePage = withContext(Dispatchers.IO) {
        val config = enabledConfig(sourceId)
        catalogues.get(BrowseKey(config, "order:" + order.name, offset, sourceChanges.value)) {
            parserRequest(sourceId) { sourceApi { source(sourceId).catalogue(order, offset) } }
        }
    }

    /** The catalogue languages of a multi-language source; empty when the source has one language. */
    suspend fun languages(sourceId: String): List<String> = withContext(Dispatchers.IO) { parserRequest(sourceId) { sourceApi { source(sourceId).languages() } } }

    /** Chooses a multi-language source's catalogue language ("" for its default); the catalogue reloads with the new configuration. */
    suspend fun chooseLanguage(sourceId: String, language: String) {
        require(language.length <= 35)
        val config = store.state.value.sources.find { it.id == sourceId } ?: error("Enable this source in Manga sources")
        store.source(config.copy(settings = if (language.isBlank()) config.settings - MANGA_LANGUAGE_SETTING else config.settings + (MANGA_LANGUAGE_SETTING to language)))
    }

    /**
     * The page the reader opens on (Mihon asks for it first): until it has arrived, or a few seconds have passed, every other page
     * waits at the door of the network fetch, so neither a neighbour nor a queued download delays what the reader is looking at.
     */
    fun expedite(page: MangaPage?) { express = page?.takeIf { it.localFile == null && it.archiveFile == null }?.id }

    @Volatile private var express: String? = null

    suspend fun pageFile(page: MangaPage, sourceId: String): File = pageFile(page, sourceId, null)

    /** Use the local opening page or an explicit thumbnail. Browsing must never download whole chapters. */
    suspend fun chapterThumbnail(chapter: MangaChapter): File? = withContext(Dispatchers.IO) {
        if (chapter.text) return@withContext null
        val page = store.state.value.downloads[chapter.id]?.firstOrNull()
            ?: if (chapter.sourceId == "local") store.archives.chapterPages(chapter).firstOrNull()
            else chapter.thumbnailUrl?.let { MangaPage("${chapter.id}:thumb:$it", it) }
        page?.let { pageFile(it, chapter.sourceId) }
    }

    private suspend fun pageFile(page: MangaPage, sourceId: String, pinChapter: String?): File {
        page.localFile?.let { path ->
            val file = File(path).canonicalFile
            require(file.parentFile == pageCache.canonicalFile && file.isFile && file.length() > 0 &&
                (page.savedBytes == null || page.savedBytes == file.length())) { "Downloaded page is missing or incomplete" }
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        if (page.archiveFile != null) return transfers.withLock { withContext(Dispatchers.IO) {
            val file = store.archives.pageFile(page)
            trimCache(0, setOf(file.path))
            file
        } }
        // Held back while the page the reader opened on is still coming (a neighbour or a download never delays it).
        express?.takeIf { it != page.id }?.let { first -> kotlinx.coroutines.withTimeoutOrNull(EXPRESS_WAIT_MS) { while (express == first) kotlinx.coroutines.delay(30) } }
        try { return fetchPage(page, sourceId, pinChapter) } finally { if (express == page.id) express = null }
    }

    private suspend fun fetchPage(page: MangaPage, sourceId: String, pinChapter: String?): File {
        return transfers.withLock { withContext(Dispatchers.IO) {
            val url = page.url ?: error("Page address is missing")
            val hash = MessageDigest.getInstance("SHA-256").digest((sourceId + "\n" + page.id).toByteArray())
                .joinToString("") { "%02x".format(it) }
            val output = File(pageCache, "$hash.image")
            val protected = store.state.value.downloads.values.flatten().any { it.localFile == output.path } ||
                inFlightPins.values.any { output.path in it }
            val age = cacheClock() - output.lastModified()
            val repairing = pinChapter != null && pinChapter in store.state.value.incompleteDownloads
            if (!repairing && output.isFile && output.length() > 0 && (protected || age in 0 until IMAGE_TTL_MS)) {
                pinChapter?.let { inFlightPins.getValue(it).add(output.path) }
                return@withContext output
            }
            val adapter = source(sourceId)
            val sourceRequest = (if (adapter is MangaImageTransport) adapter.imageRequest(page) else {
                require(page.requestMethod == "GET") { "Reload this chapter to refresh its image request" }
                Request.Builder().url(url).apply { page.headers.forEach { (key, value) -> header(key, value) } }.build()
            })
            val request = sourceRequest.newBuilder().apply {
                if (sourceRequest.header("User-Agent") == null) header("User-Agent", ParserContext.USER_AGENT)
            }.header("Accept", "image/*").build()
            val client = when (adapter) {
                is KotatsuSource -> context.httpClient.newBuilder().addInterceptor(adapter.parser).build()
                is MangaImageTransport -> adapter.imageClient.newBuilder().addInterceptor(MangaResponseLimit()).build()
                else -> context.httpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()
            }
            val temporary = File.createTempFile("download-", ".part", pageCache)
            try {
                MangaImageFetch.fetch(client, request, temporary)
                trimCache((temporary.length() - output.length()).coerceAtLeast(0), setOf(output.path))
                MangaArchive.move(temporary, output)
                output.setLastModified(cacheClock())
                pinChapter?.let { inFlightPins.getValue(it).add(output.path) }
                output
            } finally { temporary.delete() }
        } }
    }

    /**
     * Checks every library series on an enabled network source for new chapters, [UPDATE_PARALLELISM] at a time and each within
     * [UPDATE_TIMEOUT_MS]. A failing source fails only its own series; the report goes to [onProgress] after each series.
     */
    suspend fun checkForUpdates(onProgress: (MangaUpdateReport) -> Unit = {}): MangaUpdateReport = updates.withLock {
        performUpdate(onProgress)
    }

    suspend fun scheduledUpdate(now: Long = System.currentTimeMillis()): MangaUpdateReport? = updates.withLock {
        val state = store.state.value
        if (state.updateIntervalHours == 0 || (state.lastUpdateAttemptMs > 0 && now >= state.lastUpdateAttemptMs &&
                now - state.lastUpdateAttemptMs < state.updateIntervalHours * 3_600_000L)) return@withLock null
        performUpdate({}, now)
    }

    private suspend fun performUpdate(onProgress: (MangaUpdateReport) -> Unit, now: Long = System.currentTimeMillis()): MangaUpdateReport {
        store.update { it.copy(lastUpdateAttemptMs = now) }
        val report = withTimeout(8 * 60_000L) { scanForUpdates(onProgress) }
        store.update { it.copy(lastUpdateCompletedMs = now, lastUpdateNewChapters = report.newChapters, lastUpdateFailures = report.failures.size,
            updateFailures = report.failures.mapValues { (_, reason) -> reason.take(200) }.entries.take(500).associate { it.key to it.value }) }
        return report
    }

    private suspend fun scanForUpdates(onProgress: (MangaUpdateReport) -> Unit): MangaUpdateReport = coroutineScope {
        val state = store.state.value
        val enabled = state.sources.filter { it.enabled }.map { it.id }.toSet()
        val books = mangaSeriesToUpdate(state, enabled)
        val gate = Semaphore(UPDATE_PARALLELISM)
        val lock = Mutex()
        var report = MangaUpdateReport(0, books.size, 0, 0, emptyMap())
        books.map { book -> async {
            gate.withPermit {
                val outcome: Result<Int> = try {
                    Result.success(withTimeout(UPDATE_TIMEOUT_MS) {
                        val detail = withContext(Dispatchers.IO) { parserRequest(book.sourceId) { sourceApi { source(book.sourceId).details(book) } } }
                        store.refreshed(detail)
                    })
                } catch (timeout: TimeoutCancellationException) { Result.failure(IllegalStateException("The source did not answer in time", timeout)) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { Result.failure(failure) }
                lock.withLock {
                    val found = outcome.getOrDefault(0)
                    report = report.copy(checked = report.checked + 1, newChapters = report.newChapters + found,
                        updatedSeries = report.updatedSeries + if (found > 0) 1 else 0,
                        failures = outcome.exceptionOrNull()?.let { report.failures + (book.id to (it.message ?: "Source unavailable")) } ?: report.failures)
                    onProgress(report)
                }
            }
        } }.awaitAll()
        report
    }

    /** Files already fetched have stable names, so retrying a cancelled download resumes without refetching them. */
    suspend fun download(chapter: MangaChapter, onProgress: (Int, Int) -> Unit) {
        require(chapter.sourceId != "local") { "Imported comics are already available offline" }
        if (chapter.text) {
            // A text chapter downloads as its words: one kept file, read by [chapterText].
            onProgress(0, 1)
            chapterText(chapter, refresh = true)
            val file = textFile(chapter)
            require(file.isFile) { "The chapter's text could not be kept" }
            store.update { it.copy(downloads = it.downloads - "pending:${chapter.id}" + (chapter.id to listOf(MangaPage("${chapter.id}:text", localFile = file.path, savedBytes = file.length()))),
                incompleteDownloads = it.incompleteDownloads - chapter.id) }
            onProgress(1, 1)
            return
        }
        val pages = pages(chapter, refresh = chapter.id in store.state.value.incompleteDownloads)
        require(pages.isNotEmpty()) { "This chapter contains no pages" }
        val downloaded = ArrayList<MangaPage>()
        transfers.withLock {
            require(chapter.id !in inFlightPins) { "This chapter is already downloading" }
            inFlightPins[chapter.id] = HashSet()
        }
        try {
            pages.forEachIndexed { index, page ->
                val file = pageFile(page, chapter.sourceId, chapter.id)
                downloaded += page.copy(localFile = file.path, savedBytes = file.length(), headers = emptyMap(), url = null, requestMethod = "GET")
                onProgress(index + 1, pages.size)
            }
            store.update {
                check(downloaded.complete()) { "A page disappeared. Retry this download." }
                it.copy(downloads = it.downloads - "pending:${chapter.id}" + (chapter.id to downloaded.toList()),
                    incompleteDownloads = it.incompleteDownloads - chapter.id)
            }
            saveCbz(chapter, downloaded)
        } finally {
            withContext(NonCancellable) { transfers.withLock { inFlightPins.remove(chapter.id) } }
        }
    }

    /** Writes a finished download as `Series/Chapter.cbz` when Save as CBZ is on; a failure leaves the download as it is. */
    private suspend fun saveCbz(chapter: MangaChapter, pages: List<MangaPage>) {
        val state = store.state.value
        if (!state.saveCbz) return
        val folder = MangaCbz.folder(state) ?: error("Pages saved. Choose a writable CBZ folder in Manga settings.")
        val series = state.books.find { it.id == chapter.bookId }?.title ?: chapter.bookId
        withContext(Dispatchers.IO) {
            try {
                val files = pages.map { page -> page.localFile?.let(::File)?.takeIf { it.isFile } ?: error("A saved page is missing") }
                MangaCbz.write(File(File(folder, MangaCbz.safeName(series)), MangaCbz.safeName(chapter.title) + ".cbz"), files, state.cbzSplitTall,
                    sizeOf = MangaPageImages::size, slice = MangaPageImages::slice)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                throw java.io.IOException("Pages saved. CBZ export failed. ${failure.message ?: "Check storage and folder access."}", failure)
            }
        }
    }

    suspend fun removeDownload(chapterId: String) {
        store.update { it.copy(downloads = it.downloads - chapterId, incompleteDownloads = it.incompleteDownloads - chapterId) }
        transfers.withLock { withContext(Dispatchers.IO) { trimCache(0, emptySet()) } }
    }

    /**
     * Takes the downloads of [chapterIds] off the device's list (a removal with "Removed · Undo"): their pages stay on the disk, no
     * longer kept, until [trimDownloads] frees them; [putBackDownloads] lists them again. What was taken, by chapter.
     */
    suspend fun takeOutDownloads(chapterIds: Collection<String>): Map<String, List<MangaPage>> {
        val ids = chapterIds.toSet()
        var taken = emptyMap<String, List<MangaPage>>()
        store.update { old -> taken = old.downloads.filterKeys { it in ids }; old.copy(downloads = old.downloads - ids) }
        return taken
    }

    /** Lists [taken] downloads again (Undo), each whose pages are all still on the disk. */
    suspend fun putBackDownloads(taken: Map<String, List<MangaPage>>) {
        val whole = withContext(Dispatchers.IO) { taken.filterValues { pages -> pages.complete() } }
        if (whole.isEmpty()) return
        store.update { old -> old.copy(downloads = old.downloads + whole.filterKeys { it !in old.downloads }) }
    }

    /** Frees the pages of downloads taken out once their Undo has run out (as [removeDownload] does at once). */
    suspend fun trimDownloads() {
        transfers.withLock { withContext(Dispatchers.IO) { trimCache(0, emptySet()) } }
    }

    /**
     * Moves [from] onto [target], a series found on another source: its chapters are loaded, then it takes the old series' place
     * with the read chapters, reading place, collections and reading-list links ([MangaLibraryState.migrated]). Returns it.
     */
    suspend fun migrate(from: MangaBook, target: MangaBook): MangaBook {
        val detail = if (target.chapters.isNotEmpty()) target else withContext(Dispatchers.IO) { parserRequest(target.sourceId) { sourceApi { source(target.sourceId).details(target) } } }
        check(detail.chapters.isNotEmpty()) { "This series has no chapters on ${store.state.value.sources.find { it.id == target.sourceId }?.name ?: "that source"}. Choose another match." }
        store.update { it.migrated(from, detail) }
        transfers.withLock { withContext(Dispatchers.IO) { trimCache(0, emptySet()) } }
        return store.state.value.books.find { it.id == detail.id } ?: detail
    }

    /** Syncs the library with the WebDAV folder in Settings › Manga, keeping when it last worked or why it did not. */
    suspend fun syncWebDav(account: MangaWebDav? = store.state.value.webDav): MangaWebDavSync.Merge? {
        account ?: return null
        return try {
            MangaWebDavSync.sync(store, context.httpClient, account).also { now ->
                store.update { it.copy(webDav = (it.webDav ?: account).copy(url = account.url, user = account.user, password = account.password, lastSyncMs = System.currentTimeMillis(), lastError = null)) }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (failure: Exception) {
            val reason = failure.message ?: "Your server could not be reached"
            if (store.state.value.webDav != null) store.update { it.copy(webDav = it.webDav?.copy(lastError = reason)) }
            throw MangaSourceFailure(reason, failure)
        }
    }

    suspend fun removeBook(bookId: String) {
        val old = store.state.value.books.find { it.id == bookId } ?: return
        store.remove(bookId)
        withContext(Dispatchers.IO) {
            val owned = File(store.root, "books").canonicalFile
            val retained = store.state.value.books.flatMap { it.chapters }.mapNotNull { it.archiveFile }.toSet()
            old.chapters.mapNotNull { it.archiveFile }.distinct().filter { it !in retained }.forEach { path ->
                val file = File(path).canonicalFile
                if (file.parentFile == owned && file.name.matches(Regex("[0-9a-f]{64}\\.cbz"))) file.delete()
            }
        }
    }

    suspend fun clearCache() {
        catalogues.clear()
        pageLists.clear()
        transfers.withLock { withContext(Dispatchers.IO) {
            val protected = store.state.value.downloads.values.flatten().mapNotNull { it.localFile }.toSet() + inFlightPins.values.flatten()
            pageCache.listFiles().orEmpty().filter { it.isFile && it.path !in protected }.forEach { it.delete() }
            val archivePages = File(store.root, "cache/pages")
            archivePages.listFiles().orEmpty().filter { it.isFile }.forEach { it.delete() }
        } }
    }

    private fun trimCache(incoming: Long, keep: Set<String>) {
        val protected = store.state.value.downloads.values.flatten().mapNotNull { it.localFile }.toSet() + keep + inFlightPins.values.flatten()
        val files = listOf(pageCache, File(store.root, "cache/pages")).flatMap { it.listFiles().orEmpty().toList() }
            .filter { it.isFile && it.extension != "part" }.sortedBy { it.lastModified() }
        var used = files.sumOf { it.length() }
        val limit = store.state.value.cacheLimitBytes.coerceIn(64L * 1024 * 1024, 4L * 1024 * 1024 * 1024)
        for (file in files) {
            if (used + incoming <= limit) return
            if (file.path !in protected) { val length = file.length(); if (file.delete()) used -= length }
        }
        require(used + incoming <= limit) { "Manga storage limit reached. Remove a downloaded chapter or increase the limit." }
    }

    companion object {
        const val UPDATE_PARALLELISM = 3
        const val UPDATE_TIMEOUT_MS = 60_000L
        internal const val CATALOGUE_TTL_MS = 60_000L
        internal const val PAGE_LIST_TTL_MS = 60L * 60 * 1000
        internal const val IMAGE_TTL_MS = 24L * 60 * 60 * 1000
        /** How long other pages wait for the one the reader opened on. */
        internal const val EXPRESS_WAIT_MS = 8_000L
        internal const val TEXT_TTL_MS = 7L * 24 * 60 * 60 * 1000
    }
}
