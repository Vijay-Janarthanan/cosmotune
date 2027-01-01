package com.cosmotune.reading.ui

import com.cosmotune.ui.orbit.OrbitInputField
import com.cosmotune.ui.orbit.OrbitSwitch
import com.cosmotune.ui.orbit.orbitLook
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cosmotune.manga.ui.*
import com.cosmotune.reading.data.*
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.collectAsUiState
import com.cosmotune.ui.rememberUiCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The catalogue a publication came from, as its row and its page name it. */
internal fun ReadingPublication.sourceLabel(sources: List<ReadingOpdsSource>): String = when {
    sourceId == FullBookCatalogue.TAMIL -> "Free Tamil Ebooks, ${accessLabel()}"
    id.startsWith("gutenberg") -> "Project Gutenberg, public-domain catalogue"
    id.startsWith("openlibrary") -> "Open Library, book metadata"
    id.startsWith("standardebooks:") -> "Standard Ebooks, public-domain EPUB"
    sourceId == ArchiveBookCatalogue.ID -> "Internet Archive, historical editions"
    sourceId == ArchiveBookCatalogue.COMMUNITY -> ArchiveBookCatalogue.COMMUNITY_NAME
    sourceId == MaduraiBookCatalogue.ID -> "Project Madurai, Tamil books"
    sourceId == TextosBookCatalogue.ID -> "textos.info, Spanish books"
    sourceId == OpenStaxBookCatalogue.ID -> "OpenStax, open textbooks"
    sourceId == GlobalGreyBookCatalogue.ID -> "Global Grey, classic editions"
    else -> sources.find { it.id == sourceId }?.name ?: "Personal library"
}

/**
 * Browse (slot 2, after Kavita and Booklore): a search field, the catalogues as chips (Trending on Open Library, Project
 * Gutenberg's public domain, your own OPDS libraries), and the books as rows with their source; a book opens its page.
 */
@Composable
internal fun BookDiscover(scope: ReadScope) {
    val repository = scope.repository
    val state by repository.state.collectAsUiState()
    // A page of results is set on the UI thread (see rememberUiCoroutineScope), not on the worker the catalogue answers on.
    val coroutines = rememberUiCoroutineScope()
    val list = rememberLazyListState()
    var category by scope.navigation.browseCategory
    var query by scope.navigation.browseQuery
    val fullCatalogue = category == FullBookCatalogue.NAME || category == FullBookCatalogue.TAMIL_NAME
    var resultSource by remember { mutableStateOf("") }
    var submittedQuery by rememberSaveable { mutableStateOf("") }
    var publications by remember { mutableStateOf(emptyList<ReadingPublication>()) }
    var navigation by remember { mutableStateOf(emptyList<ReadingLink>()) }
    var searchLinks by remember { mutableStateOf(emptyList<ReadingLink>()) }
    var next by remember { mutableStateOf<ReadingLink?>(null) }
    var nextOffset by remember { mutableStateOf<Int?>(null) }
    var page by remember { mutableIntStateOf(1) }
    var busy by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var refreshFailed by remember { mutableStateOf(false) }
    var sourceId by rememberSaveable { mutableStateOf("") }
    var connections by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var generation by remember { mutableIntStateOf(0) }
    fun load(reset: Boolean = true, address: String? = null, searchRequested: Boolean = false, force: Boolean = false) {
        job?.cancel()
        generation++
        val requestGeneration = generation
        job = coroutines.launch {
            busy = true; failure = null; refreshFailed = false
            val freeShelf = category == FullBookCatalogue.NAME && query.isBlank()
            if (reset && (category == "Trending" || freeShelf)) {
                // Keep the cached shelf visible while its first page refreshes.
                submittedQuery = ""
                navigation = emptyList(); next = null; page = 1
                try {
                    val entry = if (freeShelf) readFreeBooks(scope.pages, repository) else readTrending(scope.pages, repository)
                    fun applyPage(result: ReadingSearchPage) {
                        publications = result.publications
                        resultSource = result.sourceId
                        nextOffset = result.nextOffset
                        loaded = true
                    }
                    entry.restore()
                    entry.state.value.data?.let(::applyPage)
                    if (entry.isFresh && !force) return@launch
                    if (entry.state.value.data == null) { publications = emptyList(); nextOffset = null }
                    entry.fetchNow()
                    val fetched = entry.state.value
                    fetched.data?.let(::applyPage)
                    if (fetched.error != null) { if (fetched.data == null) failure = fetched.error else refreshFailed = true }
                } finally { if (generation == requestGeneration) busy = false }
                return@launch
            }
            if (reset) {
                submittedQuery = query.trim()
                resultSource = ""
                publications = emptyList(); navigation = emptyList(); next = null; nextOffset = null; page = 1
            }
            try {
                if (category == "My libraries" && sourceId.isBlank()) { loaded = true; return@launch }
                val result = when (category) {
                    "Public domain" -> repository.gutenberg(submittedQuery, if (reset) 1 else page + 1)
                    "New Classics" -> repository.standardEbooks()
                    "Global Grey" -> repository.globalGreyBooks()
                    "Spanish books" -> repository.spanishBooks(address, submittedQuery.takeIf { searchRequested })
                    "My libraries" -> if (searchRequested) repository.searchOpds(sourceId, query) else repository.browseOpds(sourceId, address)
                    else -> null
                }
                if (result != null) {
                    publications = if (reset) result.publications else publications + result.publications
                    navigation = result.navigation; next = result.next; if (result.search.isNotEmpty()) searchLinks = result.search
                    if (!reset) page++
                } else {
                    val offset = if (reset) 0 else nextOffset ?: 0
                    val resultSearch = when (category) {
                        FullBookCatalogue.NAME -> if (FullBookCatalogue.tamilQuery(submittedQuery))
                            repository.freeTamilBooks(submittedQuery, offset)
                            else if (resultSource == ArchiveBookCatalogue.COMMUNITY) repository.communityBooks(submittedQuery, offset)
                            else repository.freeBooks(submittedQuery, offset, official = resultSource == "gutenberg")
                        FullBookCatalogue.TAMIL_NAME -> repository.freeTamilBooks(submittedQuery, offset)
                        "Search" -> repository.search(submittedQuery, offset)
                        "Archive books" -> repository.archiveBooks(submittedQuery, offset)
                        "Tamil books" -> repository.tamilBooks(submittedQuery, offset)
                        "Textbooks" -> repository.textbooks(submittedQuery, offset)
                        else -> repository.trending(offset)
                    }
                    publications = if (reset) resultSearch.publications else (publications + resultSearch.publications).distinctBy { it.id }
                    resultSource = resultSearch.sourceId
                    nextOffset = resultSearch.nextOffset
                }
                loaded = true
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { failure = error.message ?: "The catalogue could not be loaded." }
            finally { if (generation == requestGeneration) busy = false }
        }
    }
    fun submit() {
        if (query.trim().length < 2 || category in setOf("New Classics", "Global Grey") || (category == "My libraries" && searchLinks.isEmpty())) return
        if (category == "Trending") { category = "Search"; return }
        load(searchRequested = category in setOf("My libraries", "Spanish books"))
    }
    LaunchedEffect(category, if (category == "My libraries") sourceId else "") {
        searchLinks = emptyList()
        load()
    }
    LaunchedEffect(state.sources) { if (state.sources.none { it.id == sourceId }) sourceId = state.sources.firstOrNull()?.id.orEmpty() }
    DisposableEffect(Unit) { onDispose { job?.cancel() } }
    val palette = LocalCosmoColors.current.palette
    val rows = remember(publications) { publications.distinctBy { it.id } }
    Column(Modifier.fillMaxSize().testTag("books:discover")) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(bottom = scope.bottom)) {
            item(key = "heading") { ReadPageHead("Browse", "Free ebooks, archive scans and connected libraries") }
            if (category !in setOf("New Classics", "Global Grey")) item(key = "search") {
                ReadSearchField(query, {
                    query = it.take(500)
                    if (it.isBlank() && fullCatalogue && submittedQuery.isNotEmpty()) load()
                }, "Search books and authors", Modifier.testTag("books:catalogue-search"), onSearch = ::submit)
            }
            item(key = "catalogues") {
                ReadChipRow(Modifier.padding(vertical = 4.dp)) {
                    ReadChip("Web novels", false, { scope.navigation.novels = true }, Modifier.testTag("books:webnovels"), icon = CosmoIcons.Library)
                    listOf(FullBookCatalogue.NAME, FullBookCatalogue.TAMIL_NAME, "Trending", "Public domain", "New Classics", "Archive books", "Global Grey", "Textbooks", "Spanish books", "Tamil books", "My libraries").forEach { item ->
                        ReadChip(item, category == item || (item == "Trending" && category == "Search"), {
                            query = ""
                            if (category == item) load() else category = item
                        })
                    }
                    if (query.trim().length >= 2) ReadButton("Search", ::submit, kind = ReadKind.TONAL, icon = CosmoIcons.Search,
                        enabled = !busy && (category != "My libraries" || searchLinks.isNotEmpty()), modifier = Modifier.testTag("books:search-submit"))
                }
                if (category == "My libraries") ReadChipRow(Modifier.padding(vertical = 4.dp)) {
                    state.sources.forEach { source -> ReadChip(source.name, sourceId == source.id, { sourceId = source.id }) }
                    ReadChip("Connect library", false, { connections = true }, icon = CosmoIcons.Plus)
                    if (sourceId.isNotBlank()) ReadChip("Library home", false, { load() })
                }
                Text(when (category) {
                    FullBookCatalogue.NAME -> when {
                        FullBookCatalogue.tamilQuery(submittedQuery) -> "Free Tamil Ebooks · EPUB and PDF"
                        resultSource == ArchiveBookCatalogue.COMMUNITY -> "Community uploads may be incomplete. Check the edition and your permission to use it."
                        resultSource == "gutenberg" -> "Project Gutenberg. Select a title to check available editions."
                        else -> "Complete EPUBs from Project Gutenberg, indexed by Gutendex. Choose a book to download and read offline."
                    }
                    FullBookCatalogue.TAMIL_NAME -> "Complete Tamil books in EPUB and PDF. Search by title in Tamil."
                    "Public domain" -> "Project Gutenberg. Check the edition's copyright status where you live."
                    "New Classics" -> "Standard Ebooks. Recently published EPUB editions of public-domain books."
                    "Global Grey" -> "Recently added public-domain classics in EPUB and PDF."
                    "Archive books" -> "Internet Archive. Search historical editions. Each book page checks which files are available."
                    "Spanish books" -> "textos.info. Browse or search free Spanish EPUBs and PDFs."
                    "Tamil books" -> "Project Madurai. Free Tamil literature in PDF."
                    "Textbooks" -> "OpenStax. Free, openly licensed textbooks in PDF."
                    "My libraries" -> if (searchLinks.isEmpty() && sourceId.isNotBlank()) "Your OPDS library. This feed does not advertise a search. Browse its collections below." else "Your OPDS library. Availability comes from your connected server."
                    "Search" -> "Open Library. Search results describe books. Readable copies depend on the edition and provider."
                    else -> "Trending on Open Library. A live discovery list, with source links for each book."
                }, style = ReadType.caption(), color = Color(palette.textTertiary), modifier = Modifier.padding(horizontal = ReadMargin + 4.dp, vertical = 8.dp))
            }
            if (refreshFailed) item(key = "refresh-failed") {
                com.cosmotune.ui.states.RefreshFailedNote(onRetry = { load(force = true) },
                    modifier = Modifier.padding(horizontal = ReadMargin + 4.dp, vertical = 4.dp))
            }
            failure?.let { message -> item(key = "error") { ReadError(message, onRetry = { load() }, title = "Couldn't load this catalogue") } }
            if (busy && rows.isEmpty()) item(key = "loading") { ReadSkeletonRows(6) }
            if (category == "My libraries" && state.sources.isEmpty()) item(key = "connect") {
                ReadEmpty("Bring your library with you", "Connect an OPDS feed from BookLore, Calibre-Web, Kavita or another library you can access.",
                    actionLabel = "Connect library", onAction = { connections = true })
            } else if (loaded && failure == null && rows.isEmpty() && navigation.isEmpty() && !busy &&
                nextOffset == null && next == null) item(key = "empty") {
                ReadEmpty("No books found", "Try another title, author or catalogue.")
            }
            items(navigation, key = { "nav:${it.url}" }) { link ->
                ReadSheetRow(link.title.ifBlank { "Browse collection" }, CosmoIcons.Library, { load(address = link.url) })
            }
            items(rows, key = { it.id }) { publication ->
                BookPublicationRow(publication, publication.sourceLabel(state.sources), onClick = { scope.navigation.publication = publication })
            }
            if (nextOffset != null || next != null) item(key = "more") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    ReadButton("Load more books",
                        { load(reset = false, address = next?.url) }, kind = ReadKind.TONAL, enabled = !busy)
                }
            }
        }
    }
    if (connections) BookConnections(repository, onDismiss = { connections = false }, onError = scope.onError)
}

/** A catalogue entry as a flat Orbit row: its tall cover where a disc would be, the title, the authors and where it comes from. */
@Composable
internal fun BookPublicationRow(publication: ReadingPublication, source: String, onClick: () -> Unit) {
    ReadCoverRow(publication.title, listOf(publication.editionLine(), source).filter(String::isNotBlank).joinToString(", "), publication.coverUrl,
        key = publication.id, onClick = onClick, modifier = Modifier.padding(horizontal = ReadMargin))
}

/**
 * A catalogue entry's page: the cover-washed header, Save for later, every link of the entry (downloads open the book once it is
 * on this device, loans and purchases open with their provider), the description and, for Open Library, its editions.
 */
@Composable
internal fun BookDetails(scope: ReadScope, initialPublication: ReadingPublication) {
    val repository = scope.repository
    val state by repository.state.collectAsUiState()
    val coroutines = rememberCoroutineScope()
    scope.navigation.audioEdition?.let { id ->
        val audio = state.audiobooks.find { it.id == id }
        if (audio != null) AudiobookPage(scope, audio) { scope.navigation.back() }
        else LaunchedEffect(id) { scope.navigation.back() }
        return
    }
    val uri = LocalUriHandler.current
    val palette = LocalCosmoColors.current.palette
    val list = rememberLazyListState()
    var publication by remember(initialPublication.id) { mutableStateOf(initialPublication) }
    var verification by remember(initialPublication.id) { mutableStateOf<ReadingLink?>(null) }
    val checkDetails = initialPublication.sourceId in setOf("gutenberg", ArchiveBookCatalogue.ID,
        ArchiveBookCatalogue.COMMUNITY, GlobalGreyBookCatalogue.ID) || initialPublication.id.startsWith("gutenberg:")
    var detailsLoading by remember(initialPublication.id) { mutableStateOf(checkDetails) }
    var detailsError by remember(initialPublication.id) { mutableStateOf<String?>(null) }
    var detailsRetry by remember(initialPublication.id) { mutableIntStateOf(0) }
    var transfer by remember { mutableStateOf<Job?>(null) }
    var streaming by remember(initialPublication.id) { mutableStateOf<ReadingLink?>(null) }
    var progress by remember { mutableStateOf("") }
    var editions by remember(publication.id) { mutableStateOf(emptyList<ReadingPublication>()) }
    var editionsOffset by remember(publication.id) { mutableStateOf<Int?>(null) }
    var editionsLoaded by remember(publication.id) { mutableStateOf(false) }
    var editionsBusy by remember(publication.id) { mutableStateOf(false) }
    val saved = state.saved.any { it.id == publication.id }
    fun action(block: suspend () -> Unit) = coroutines.launch {
        try { block() } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { scope.onError(failure.message ?: "This action could not be completed.") }
    }
    LaunchedEffect(initialPublication.id, detailsRetry) { withContext(Dispatchers.Main.immediate) {
        if (checkDetails) {
            detailsLoading = true; detailsError = null
            try { publication = repository.details(initialPublication) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { detailsError = failure.message ?: "The available editions could not be loaded." }
            finally { detailsLoading = false }
        }
    } }
    val sourceName = state.sources.find { it.id == publication.sourceId }?.name
        ?: publication.sourceLabel(emptyList()).substringBefore(", ").takeUnless { it == "Personal library" }
        ?: publication.sourceId.ifBlank { "Personal library" }
    val (fill, _) = com.cosmotune.ui.orbit.coverFill(publication.coverUrl, publication.id)
    streaming?.let { link -> BookPageStream(repository, publication, link, onBack = { streaming = null }); return }
    Box(Modifier.fillMaxSize()) {
        com.cosmotune.ui.orbit.OrbitPageWash(fill)
        LazyColumn(Modifier.fillMaxSize().testTag("books:details"), state = list, contentPadding = PaddingValues(bottom = scope.bottom)) {
            item(key = "head") { ReadBackHead("Book", onBack = { scope.navigation.back() }, backLabel = "Back to books") }
            item(key = "header") {
                Column(Modifier.fillMaxWidth()) {
                    com.cosmotune.ui.orbit.OrbitCoverTitleCard(
                        cover = publication.coverUrl, colourUrl = publication.coverUrl, key = publication.id,
                        label = (listOf("Book") + publication.editionFormats.take(2) + sourceName).joinToString(", "), title = publication.title,
                        line = publication.editionLine().ifBlank { null }, onContinue = null,
                        modifier = Modifier.padding(horizontal = ReadMargin).padding(top = 4.dp),
                        chips = { colors ->
                            com.cosmotune.ui.orbit.OrbitCardChip(if (saved) "Remove from saved" else "Save for later", colors,
                                onClick = { action { if (saved) repository.removeSaved(publication.id) else repository.savePublication(publication) } },
                                icon = if (saved) CosmoIcons.HeartFill else CosmoIcons.Heart, modifier = Modifier.testTag("books:save"))
                        },
                    )
                    if (publication.description.isNotBlank()) Text(org.jsoup.Jsoup.parse(publication.description).text(), style = ReadType.body(), color = Color(palette.textSecondary),
                        maxLines = 8, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = ReadMargin + 4.dp, vertical = 12.dp))
                    Text("Availability varies by edition. Loans and purchases open with the provider.", style = ReadType.caption(),
                        color = Color(palette.textTertiary), modifier = Modifier.padding(horizontal = ReadMargin + 4.dp, vertical = 8.dp))
                    run {
                        if (detailsLoading) {
                            ReadSkeletonRows(2)
                            Text("Checking available downloads…", style = ReadType.meta(), color = Color(palette.textSecondary), modifier = Modifier.padding(horizontal = ReadMargin))
                        }
                        detailsError?.let { message -> ReadError(message, onRetry = { detailsRetry++ }, title = "Editions could not be loaded", retryLabel = "Retry available editions") }
                        if (transfer?.isActive == true) Row(Modifier.fillMaxWidth().padding(horizontal = ReadMargin), verticalAlignment = Alignment.CenterVertically) {
                            Text(progress, style = ReadType.meta(), color = Color(palette.textSecondary), modifier = Modifier.weight(1f).padding(end = 12.dp))
                            ReadTextButton("Cancel download", { transfer?.cancel() })
                        }
                    }
                }
            }
            val publicListing = publication.sourceId in setOf("gutenberg", FullBookCatalogue.TAMIL, "openlibrary")
            if (publicListing) item(key = "local:" + publication.id) { BookAccess(scope, publication, state) }
            item(key = "links:header") { ReadSection("Edition links") }
            if (publication.sourceId == ArchiveBookCatalogue.COMMUNITY) item(key = "community-source") {
                ReadInlineBanner("Community uploads may be incomplete or mislabeled. Check your permission before downloading. Read aloud uses device speech.")
            }
            items(publication.links.filterNot { it.kind == ReadingLinkKind.ACQUIRE && (detailsLoading || detailsError != null) }.distinctBy { it.url }, key = { it.url }) { link ->
                val format = link.downloadFormat
                val downloadable = format != null
                val owned = if (publication.sourceId == ArchiveBookCatalogue.COMMUNITY) state.ownedEdition(publication, link) else null
                val label = when {
                    link.kind == ReadingLinkKind.STREAM -> "Read page by page, ${link.count} pages"
                    format != null -> (if (owned != null) "Open ${format.name}" else "Download ${format.name}") +
                        link.title.takeIf { it.isNotBlank() && it != publication.title }?.let { ", ${it.take(100)}" }.orEmpty()
                    link.kind == ReadingLinkKind.BORROW -> "Borrow from provider"
                    link.kind == ReadingLinkKind.BUY -> "Buy from provider"
                    link.kind == ReadingLinkKind.SAMPLE -> "Open sample"
                    link.requiresExternalReader -> "Open protected edition with provider"
                    else -> link.title.ifBlank { "View at source" }
                }
                ReadSheetRow(label, if (owned != null || link.kind == ReadingLinkKind.STREAM) CosmoIcons.Library else if (downloadable) CosmoIcons.Download else Icons.AutoMirrored.Rounded.OpenInNew,
                    enabled = transfer?.isActive != true, onClick = {
                    if (owned != null) scope.open(owned)
                    else if (link.kind == ReadingLinkKind.STREAM) streaming = link
                    else if (downloadable) transfer = action {
                        verification = null
                        try {
                            val book = repository.download(publication, link) { done, total -> progress = if (total != null && total > 0) "${done / 1024} / ${total / 1024} KB" else "${done / 1024} KB downloaded" }
                            scope.open(book)
                        } catch (_: StandardEbooksCatalogue.VerificationRequired) {
                            verification = link
                        }
                    } else runCatching { uri.openUri(link.url) }.onFailure { scope.onError("This source link could not be opened.") }
                })
                if (verification == link) ReadInlineBanner(
                    "Standard Ebooks needs browser verification. Download the EPUB there, then choose Import books in Read.",
                    actionLabel = "Open Standard Ebooks",
                    onAction = {
                        // Open the validated public edition, never the provider's temporary verification URL.
                        runCatching { uri.openUri(link.url) }.onFailure { scope.onError("Standard Ebooks could not be opened.") }
                    },
                )
            }
            if (!detailsLoading && detailsError == null && publication.links.none { it.downloadFormat != null }) item(key = "no-download") {
                Text("No downloadable edition was supplied by this catalogue. You can import a copy you already have.", style = ReadType.body(),
                    color = Color(palette.textSecondary), modifier = Modifier.padding(horizontal = ReadMargin, vertical = 12.dp))
            }
            if (publication.title.isNotBlank()) item(key = "other-catalogues") {
                FindOtherEditions(scope, publication)
            }
            if (publication.sourceId == "openlibrary" || publication.id.startsWith("openlibrary:")) {
                item(key = "editions:header") {
                    ReadSection("Editions")
                    Text("Binding, publication and ISBN details come from each edition's catalogue record.", style = ReadType.meta(), color = Color(palette.textSecondary),
                        modifier = Modifier.padding(horizontal = ReadMargin, vertical = 4.dp))
                    if (!editionsLoaded || editionsOffset != null) Box(Modifier.padding(horizontal = ReadMargin, vertical = 8.dp)) {
                        ReadButton(if (editionsBusy) "Loading editions…" else if (editionsLoaded) "More editions" else "View paperback, hardcover and other editions", {
                            action {
                                editionsBusy = true
                                try {
                                    val result = repository.editions(publication, if (editionsLoaded) editionsOffset ?: 0 else 0)
                                    editions = (editions + result.publications).distinctBy { it.id }; editionsOffset = result.nextOffset; editionsLoaded = true
                                } finally { editionsBusy = false }
                            }
                        }, kind = ReadKind.TONAL, enabled = !editionsBusy, modifier = Modifier.testTag("books:editions"))
                    }
                    if (editionsLoaded && editions.isEmpty() && editionsOffset == null) Text("No edition records were returned by Open Library.", style = ReadType.body(), color = Color(palette.textSecondary),
                        modifier = Modifier.padding(horizontal = ReadMargin))
                }
                items(editions, key = { "edition:${it.id}" }) { edition ->
                    Column(Modifier.fillMaxWidth().clickable(enabled = edition.links.isNotEmpty(), role = Role.Button) {
                        edition.links.firstOrNull()?.let { link -> runCatching { uri.openUri(link.url) }.onFailure { scope.onError("The edition source could not be opened.") } }
                    }.padding(horizontal = ReadMargin, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(edition.title, style = ReadType.rowTitle(), color = Color(palette.textPrimary))
                        val facts = (edition.editionFormats + edition.publishers + listOfNotNull(edition.publishedDate)).joinToString(", ")
                        if (facts.isNotBlank()) Text(facts, style = ReadType.meta(), color = Color(palette.textSecondary))
                        if (edition.identifiers.isNotEmpty()) Text("ISBN ${edition.identifiers.joinToString(", ")}", style = ReadType.caption(), color = Color(palette.textTertiary))
                        if (edition.links.isNotEmpty()) Text("View edition at source", style = ReadType.caption(), color = Color(palette.accentStrong))
                    }
                    ReadHairline()
                }
            }
        }
    }
}

@Composable
internal fun BookConnections(repository: ReadingRepository, onDismiss: () -> Unit, onError: (String?) -> Unit) {
    val state by repository.state.collectAsUiState()
    val scope = rememberUiCoroutineScope()
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var insecure by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val palette = LocalCosmoColors.current.palette
    com.cosmotune.ui.sheets.CosmoAlertDialog(
        onDismissRequest = onDismiss,
        title = "Connect your library",
        scroll = false,
        content = {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("Use your library's OPDS endpoint. Credentials stay with this device.", style = ReadType.body(), color = Color(palette.textSecondary)) }
            items(state.sources, key = { it.id }) { source ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(source.name, style = ReadType.rowTitle(), modifier = Modifier.weight(1f).padding(end = 12.dp))
                    com.cosmotune.manga.ui.ReadTextButton("Remove", { scope.launch { runCatching { repository.removeOpdsSource(source.id) }.onFailure { onError("The connection could not be removed.") } } })
                }
            }
            item {
                // Presets for the common library servers: they fill the name and the address's shape, which is then completed by hand.
                com.cosmotune.manga.ui.ReadChipRow(inset = 0.dp) {
                    libraryPresets.forEach { (label, address) -> com.cosmotune.manga.ui.ReadChip(label, name == label, { name = label; url = address; hint = libraryHints[label] }) }
                }
            }
            hint?.let { line -> item { Text(line, style = ReadType.caption(), color = Color(palette.textSecondary)) } }
            item { OrbitInputField(name, { name = it }, "Library name", modifier = Modifier.fillMaxWidth()) }
            item { OrbitInputField(url, { url = it }, "OPDS address", modifier = Modifier.fillMaxWidth()) }
            item { OrbitInputField(username, { username = it }, "Username (optional)", modifier = Modifier.fillMaxWidth()) }
            item { OrbitInputField(password, { password = it }, "Password (optional)", secret = true, modifier = Modifier.fillMaxWidth()) }
            item { Row(verticalAlignment = Alignment.CenterVertically) { OrbitSwitch(insecure, { insecure = it }, orbitLook(), "Allow HTTP on my local network"); Text("Allow HTTP on my local network", Modifier.padding(start = 12.dp), style = ReadType.body(), color = orbitLook().ink) } }
            error?.let { message -> item { Text(message, style = ReadType.body(), color = Color(palette.danger)) } }
        }
    },
        confirmLabel = if (busy) "Connecting…" else "Connect",
        onConfirm = {
        scope.launch { busy = true; error = null
            try { repository.saveOpdsSource(name, url, username, password, insecure); onDismiss() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { error = "The library connection could not be saved. Check the address and storage access." }
            finally { busy = false }
        }
    },
        confirmEnabled = name.isNotBlank() && url.isNotBlank() && !busy,
        dismissLabel = "Close",
        onDismiss = onDismiss,
    )
}

/** The library servers people run at home, with the shape of their OPDS address. */
internal val libraryPresets = listOf(
    "Calibre" to "http://192.168.1.2:8080/opds",
    "Calibre-Web" to "https://books.example.com/opds",
    "Kavita" to "https://kavita.example.com/api/opds/YOUR-API-KEY",
    "Komga" to "https://komga.example.com/opds/v1.2/catalog",
)
internal val libraryHints = mapOf(
    "Calibre" to "Calibre: Preferences › Sharing over the net › Start server. Put your computer's address and port; allow HTTP below for a home network.",
    "Calibre-Web" to "Calibre-Web: your server's address with /opds at the end, and your Calibre-Web sign-in.",
    "Kavita" to "Kavita: copy your OPDS address from User settings › 3rd Party Clients (it holds your API key); no password needed.",
    "Komga" to "Komga: your server's address with /opds/v1.2/catalog, and your Komga sign-in. Collections and read lists show in Browse.",
)
