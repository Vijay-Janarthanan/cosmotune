package com.cosmotune.reading.ui

import com.cosmotune.ui.orbit.removedThen
import com.cosmotune.ui.collectAsUiState
import com.cosmotune.ui.orbit.WatchPicture
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.cache.CacheCodec
import com.cosmotune.cache.SLOW_FRESH_MS
import com.cosmotune.manga.ui.*
import com.cosmotune.reading.data.*
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.components.directionalFocus
import com.cosmotune.ui.kit.KitSheet
import com.cosmotune.ui.orbit.LocalOrbitUndo
import com.cosmotune.ui.orbit.OrbitCardChip
import com.cosmotune.ui.orbit.OrbitCoverTitleCard
import com.cosmotune.ui.orbit.OrbitProgressLine
import com.cosmotune.ui.orbit.OrbitMoon
import com.cosmotune.ui.orbit.OrbitPageSection
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.OrbitShelfRow
import com.cosmotune.ui.orbit.OrbitSongRow
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import java.io.File
import java.time.LocalDate
import kotlinx.serialization.builtins.ListSerializer

/** The reading that fills a day's moon. */
internal const val READING_FULL_MOON_MS = 20 * 60_000L

/** The last seven days as (weekday, minutes read, how full its moon is). */
internal fun readingMoons(state: ReadingState, today: LocalDate): List<Triple<String, Long, Float>> = ReadingStatistics.week(state, today).map { (day, ms) ->
    Triple(day, ms / 60_000L, (ms.toFloat() / READING_FULL_MOON_MS).coerceIn(0f, 1f))
}

/** "2 days in a row" at the head of Home, or how many books are on the go. */
internal fun readHomeLabel(state: ReadingState, today: LocalDate): String {
    val streak = ReadingStatistics.streak(state, today)
    val reading = state.books.count { it.id in state.progress && it.id !in state.finished }
    return when {
        streak >= 2 -> "$streak days in a row"
        reading == 1 -> "1 book on the go"
        reading > 1 -> "$reading books on the go"
        state.books.isEmpty() && state.saved.isNotEmpty() -> "${state.saved.size} saved"
        state.books.isEmpty() -> "Books, free and your own"
        else -> if (state.books.size == 1) "1 book" else "${state.books.size} books"
    }
}

/**
 * Read's Home (the Moonlight board): the book being read as the one colour card, the week as seven moons (a full one is twenty
 * minutes; a tap opens the reading time), the rest of the library standing on a shelf, then the ways in that are not tabs.
 */
@Composable
internal fun BookHome(scope: ReadScope) {
    val state by scope.repository.state.collectAsUiState()
    val today = remember { LocalDate.now() }
    val reading = state.books.filter { it.id in state.progress && it.id !in state.finished }.sortedByDescending { state.progress[it.id]?.updatedAtMs ?: 0L }
    val hero = reading.firstOrNull()
    val shelf = (reading.drop(1) + state.books.filter { it.id !in state.progress && it.id !in state.finished }.sortedByDescending { it.addedAtMs }).take(16)
    val saved = remember(state.books, state.saved) { state.savedForShelf().takeLast(16).asReversed() }
    var stats by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    var vocabulary by remember { mutableStateOf(false) }
    if (vocabulary) VocabularySheet(scope) { vocabulary = false }
    var files by remember { mutableStateOf(false) }
    if (stats) ReadingStatsSheet(state, onDismiss = { stats = false })
    if (history) BookHistorySheet(scope, onDismiss = { history = false })
    if (files) BookFilesSheet(scope, onDismiss = { files = false })
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        val week: @Composable () -> Unit = { if (state.readingMs.isNotEmpty()) WeekOfMoons(state, today) { stats = true } }
        LazyColumn(Modifier.fillMaxSize().directionalFocus().testTag("books:home"), contentPadding = PaddingValues(bottom = scope.bottom)) {
            item(key = "heading") { ReadPageHead("Read", readHomeLabel(state, today)) }
            if (state.books.isEmpty() && saved.isEmpty()) {
                item(key = "free-books") { FreeBooksShelf(scope) }
                item(key = "classics") { Classics(scope) }
                item(key = "empty") {
                    ReadWelcome("Find your next read", "Import books and comics from your device or browse free classics.",
                        "Import books", scope.importBooks, "Browse books", { scope.navigation.select(BookTabs.BROWSE) }, CosmoIcons.Explore)
                }
            }
            if (wide && hero != null && state.readingMs.isNotEmpty()) item(key = "top") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1.5f)) { ReadingNow(scope, hero, state) }
                    Box(Modifier.weight(1f)) { week() }
                }
            } else {
                if (hero != null) item(key = "hero") { ReadingNow(scope, hero, state) }
                item(key = "week") { week() }
            }
            if (shelf.isNotEmpty() || saved.isNotEmpty()) {
                item(key = "shelf:title") { ReadSection("On your shelf", onSeeAll = { scope.navigation.select(BookTabs.SHELVES) }) }
                item(key = "shelf") { Ledge(scope, saved, shelf, state) }
            }
            if (state.books.isNotEmpty() || saved.isNotEmpty()) item(key = "free-books") { FreeBooksShelf(scope) }
            // The yearly recap, through December and the first week of January.
            com.cosmotune.recap.YearRecaps.season(today)?.let { year -> com.cosmotune.recap.YearRecaps.of(year, state.readingDays).takeIf { !it.isEmpty } }?.let { recap ->
                item(key = "recap") {
                    com.cosmotune.ui.recap.OrbitYearRecapCard("Your year in reading", recap, { ms -> com.cosmotune.manga.data.mangaDuration(ms) },
                        Modifier.padding(horizontal = ReadMargin, vertical = 12.dp))
                }
            }
            item(key = "more:title") { ReadSection("More") }
            item(key = "more:listen") { HomeRow(Icons.Outlined.Headphones, "Listen", "Audiobooks, yours and free ones") { scope.navigation.select(BookTabs.LISTEN) } }
            item(key = "more:history") { HomeRow(CosmoIcons.Clock, "History", "What you opened, by day") { history = true } }
            item(key = "more:vocabulary") { HomeRow(CosmoIcons.Translate, "Vocabulary", "${state.vocabulary.size} words saved on this device") { vocabulary = true } }
            item(key = "more:files") { HomeRow(CosmoIcons.Library, "Files", "Every book file on this device") { files = true } }
        }
    }
}

@Composable
private fun HomeRow(icon: ImageVector, title: String, line: String, onClick: () -> Unit) {
    OrbitSongRow(title, line, null, orbitFonts(), orbitLook(), onClick, Modifier.fillMaxWidth().padding(horizontal = ReadMargin).testTag("books:home:$title"), icon = icon,
        trailing = { Icon(CosmoIcons.ChevronRight, null, tint = orbitLook().dim, modifier = Modifier.padding(end = 10.dp).size(18.dp)) })
}

/** The book being read: its colour card with how far through it is, and Continue in the bite. */
@Composable
private fun ReadingNow(scope: ReadScope, book: ReadingBook, state: ReadingState) {
    val fraction = state.fraction(book) ?: 0f
    val percent = "${(fraction * 100).toInt()}% read"
    val fonts = orbitFonts()
    val notes = remember(book, state.progress, state.highlights, state.bookmarks) { state.chapterNotes(book) }
    var showingNotes by remember(book.id) { mutableStateOf(false) }
    val card = remember { FocusRequester() }
    val shortcut = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    if (showingNotes) ChapterNotesSheet(scope, book, notes) { showingNotes = false }
    OrbitCoverTitleCard(
        cover = book.coverPath?.let(::File), colourUrl = book.coverAddress(), key = book.id, label = "Reading now", title = book.title,
        line = book.authors.joinToString(", ").ifBlank { null }, onContinue = { scope.open(book) }, onClick = {
            scope.navigation.returnFocus.pending = "hero:${book.id}"; scope.navigation.book = book
        },
        modifier = Modifier.padding(horizontal = ReadMargin, vertical = 4.dp).testTag("books:hero"),
        cardModifier = scope.navigation.returnFocus.card("hero:${book.id}", card).testTag("books:hero-card").focusProperties { down = shortcut },
        scrollChips = false,
        below = { colors ->
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OrbitMoon(fraction, orbitLook(), size = 18.dp, color = colors.ink)
                Text(percent, style = fonts.body, color = colors.ink.copy(alpha = 0.85f), maxLines = 1)
            }
            OrbitProgressLine({ fraction }, colors.ink, Modifier.padding(horizontal = 6.dp, vertical = 4.dp), moon = 4.dp)
        },
        chips = { colors ->
            Row(Modifier.focusRequester(shortcut).focusProperties { up = card }.cosmoFocusRing(interaction, 10.dp).clip(RoundedCornerShape(10.dp))
                .clickable(interaction, androidx.compose.foundation.LocalIndication.current, role = Role.Button,
                    onClickLabel = if (notes.bookWide) "Open book notes" else "Open notes here") { showingNotes = true }
                .testTag("books:chapter-notes").heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.BookmarkBorder, null, tint = colors.ink, modifier = Modifier.size(16.dp))
                if (notes.place != percent) {
                    Text(notes.place, style = fonts.chip, color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Text("·", style = fonts.chip, color = colors.ink)
                }
                Text(notes.count, style = fonts.chip, color = colors.ink, maxLines = 1)
                Icon(CosmoIcons.ChevronRight, null, tint = colors.ink, modifier = Modifier.size(16.dp))
            }
        },
    )
}

@Composable
private fun ChapterNotesSheet(scope: ReadScope, book: ReadingBook, notes: ChapterNotes, onDismiss: () -> Unit) {
    KitSheet(onDismiss = onDismiss, expanded = true) {
        ReadSheetHeader(notes.place, onDone = onDismiss, doneLabel = "Close")
        LazyColumn(Modifier.fillMaxWidth().testTag("books:chapter-sheet"), contentPadding = PaddingValues(horizontal = ReadMargin, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Text("${book.title} · ${notes.count}" + if (notes.bookWide) " in this book" else "", style = ReadType.body(), color = orbitLook().dim)
            }
            if (notes.items.isEmpty()) item {
                Text("Bookmark a page or highlight a passage in the reader to keep it here.", style = ReadType.body(), color = orbitLook().ink)
                ReadButton("Continue reading", { onDismiss(); scope.open(book) }, Modifier.padding(top = 12.dp))
            }
            items(notes.items, key = { it.key }) { NoteCard(scope, it, Modifier.fillMaxWidth(), onDismiss) }
        }
    }
}

/** Where the colours of a book's card come from: its cover on this device. */
internal fun ReadingBook.coverAddress(): String? = coverPath?.let { File(it) }?.takeIf { it.isFile }?.toURI()?.toString()

/** This week's reading: a moon a day, as full as the day's minutes against [READING_FULL_MOON_MS], and the average at the end. */
@Composable
private fun WeekOfMoons(state: ReadingState, today: LocalDate, onOpen: () -> Unit) {
    val look = orbitLook()
    val fonts = orbitFonts()
    val days = readingMoons(state, today)
    val average = days.sumOf { it.second } / days.size
    Column(Modifier.fillMaxWidth().testTag("books:week")) {
        OrbitPageSection("This week", Modifier.padding(start = ReadMargin + 4.dp, end = ReadMargin - 8.dp, top = 24.dp, bottom = 10.dp),
            action = if (average > 0) "$average min a day" else "Reading time", onAction = onOpen)
        Row(Modifier.fillMaxWidth().padding(horizontal = ReadMargin + 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            days.forEach { (day, minutes, full) ->
                Column(Modifier.clearAndSetSemantics { contentDescription = "$day, " + if (minutes == 1L) "1 minute" else "$minutes minutes" },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OrbitMoon(full, look, size = 36.dp, spoken = false)
                    Text(day.take(1), style = fonts.label, color = look.dim, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun FreeBooksShelf(scope: ReadScope) {
    val entry = remember(scope.pages, scope.repository) { readFreeBooks(scope.pages, scope.repository) }
    val result by entry.state.collectAsUiState()
    LaunchedEffect(entry) { entry.load() }
    val books = result.data?.publications.orEmpty()
    Column(Modifier.testTag("books:free-books")) {
        ReadSection(FullBookCatalogue.NAME, subtitle = "Complete editions from Project Gutenberg", onSeeAll = scope.navigation::showFreeBooks)
        when {
            books.isNotEmpty() -> Ledge(scope, books.take(12), focusPrefix = "free-books")
            result.refreshing || result.error == null -> ReadLoadingShelf(106.dp, 160.dp, ReadMargin + 4.dp, 14.dp)
            else -> ReadInlineBanner("The book catalogue is unavailable.", actionLabel = "Try again", onAction = { entry.refresh() })
        }
    }
}

/** Standard Ebooks supplies verified EPUB links in its feed. Cache the listings just like Browse, without downloading a book. */
@Composable
private fun Classics(scope: ReadScope) {
    val entry = remember(scope.pages, scope.repository) {
        val repository = scope.repository
        scope.pages.entry("read:classics", SLOW_FRESH_MS, CacheCodec.json(ListSerializer(ReadingPublication.serializer()))) {
            repository.standardEbooks().publications.distinctBy { it.id }.take(16)
        }
    }
    val result by entry.state.collectAsUiState()
    LaunchedEffect(entry) { entry.load() }
    val books = result.data
    Column(Modifier.testTag("books:classics")) {
        ReadSection("Try a classic", subtitle = "Standard Ebooks")
        when {
            !books.isNullOrEmpty() -> {
                val book = books.first()
                val open = {
                    scope.navigation.returnFocus.pending = "listing:${book.id}"
                    scope.navigation.publication = book
                }
                OrbitCoverTitleCard(book.coverUrl, book.coverUrl, book.id, book.accessLabel(), book.title,
                    book.authors.joinToString(", "), onContinue = null, onClick = open,
                    modifier = Modifier.padding(horizontal = ReadMargin).padding(bottom = 16.dp),
                    cardModifier = scope.navigation.returnFocus.card("listing:${book.id}").testTag("books:classic"),
                    chips = { OrbitCardChip("View book", it, open, solid = true) })
                if (books.size > 1) Ledge(scope, books.drop(1))
            }
            result.refreshing || (books == null && result.error == null) -> ReadLoadingShelf(106.dp, 160.dp, ReadMargin + 4.dp, 14.dp)
            else -> ReadInlineBanner("Classics are unavailable right now.", actionLabel = "Try again", onAction = { entry.refresh() })
        }
    }
}

/** The ledge stays just below the covers, including when larger text wraps the access labels. */
@Composable
private fun Ledge(scope: ReadScope, publications: List<ReadingPublication>, books: List<ReadingBook> = emptyList(), state: ReadingState? = null,
    focusPrefix: String = "listing") {
    val look = orbitLook()
    Box(Modifier.fillMaxWidth().testTag("books:shelf-row")) {
        Box(Modifier.fillMaxWidth().padding(horizontal = ReadMargin - 4.dp).padding(top = 157.dp).height(13.dp).clip(RoundedCornerShape(5.dp))
            .background(Brush.verticalGradient(listOf(look.ink.copy(alpha = 0.24f), look.ink.copy(alpha = 0.08f)))))
        OrbitShelfRow(ReadMargin + 4.dp, 14.dp) {
            items(books, key = { "shelf:${it.id}" }) { book ->
                val missing = remember(book.filePath) { !File(book.filePath).isFile }
                ShelfBook(book.id, book.title, book.coverPath?.let(::File), if (missing) "File missing" else "Local ${book.format.name}",
                    state?.fraction(book), scope.navigation.returnFocus.card("shelf:${book.id}")) {
                    scope.navigation.returnFocus.pending = "shelf:${book.id}"; scope.navigation.book = book
                }
            }
            items(publications, key = { "publication:${it.sourceId}:${it.id}" }) { publication ->
                val focus = "$focusPrefix:${publication.id}"
                ShelfBook(publication.id, publication.title, publication.coverUrl, publication.accessLabel(),
                    modifier = scope.navigation.returnFocus.card(focus)) {
                    scope.navigation.returnFocus.pending = focus; scope.navigation.publication = publication
                }
            }
        }
    }
}

@Composable
private fun ShelfBook(id: String, title: String, cover: Any?, access: String, fraction: Float? = null, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val press = remember { MutableInteractionSource() }
    Column(modifier.width(106.dp).cosmoFocusRing(press, 9.dp).clickable(press, androidx.compose.foundation.LocalIndication.current,
        role = Role.Button, onClickLabel = "Open", onClick = onOpen).testTag("books:shelf-book:$id")) {
        Box(Modifier.size(106.dp, 160.dp).clip(RoundedCornerShape(topStart = 5.dp, topEnd = 9.dp, bottomEnd = 3.dp, bottomStart = 3.dp))) {
            WatchPicture(cover, id, Modifier.fillMaxSize().semantics { if (cover != null) contentDescription = title }, radius = 0.dp)
            if (cover == null) Text(title, style = fonts.title.copy(fontSize = 13.5.sp, lineHeight = 17.sp), color = Color.White, maxLines = 5,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(12.dp))
            Box(Modifier.width(5.dp).height(160.dp).background(Color.Black.copy(alpha = 0.18f)))
            fraction?.let { OrbitMoon(it, look, Modifier.align(Alignment.BottomEnd).padding(8.dp), size = 18.dp, color = Color.White) }
        }
        if (id.startsWith("gutenberg:")) Text(title, style = ReadType.rowTitle(), color = look.ink,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 15.dp))
        Text(access, style = ReadType.meta(), color = look.dim, modifier = Modifier.padding(top = if (id.startsWith("gutenberg:")) 2.dp else 15.dp))
    }
}

/** "11 notes in 3 books". */
internal fun notesLabel(notes: Int, books: Int): String =
    if (notes == 0) "Nothing kept yet" else (if (notes == 1) "1 note" else "$notes notes") + " in " + if (books == 1) "1 book" else "$books books"

/** Notes: every highlight and bookmark, the latest first, as a card in its book's colour. A tap opens the reader there. */
@Composable
internal fun BookNotes(scope: ReadScope) {
    val state by scope.repository.state.collectAsUiState()
    val kept = state.keptNotes(state.books.associateBy { it.id })
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val columns = if (maxWidth >= 840.dp) 2 else 1
        LazyColumn(Modifier.fillMaxSize().testTag("books:notes"), contentPadding = PaddingValues(bottom = scope.bottom), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "heading") { ReadPageHead("Notes", notesLabel(kept.size, kept.map { it.book.id }.distinct().size)) }
            if (kept.isEmpty()) item(key = "empty") {
                ReadEmpty("No notes yet", "Select words in a book to highlight them, or bookmark a page from the reader's tools, to come back to them here.")
            }
            items(kept.chunked(columns), key = { it.first().key }) { pair ->
                Row(Modifier.fillMaxWidth().padding(horizontal = ReadMargin), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { NoteCard(scope, it, Modifier.weight(1f)) }
                    if (pair.size < columns) Box(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun NoteCard(scope: ReadScope, kept: Kept, modifier: Modifier, onOpen: () -> Unit = {}) {
    val fonts = orbitFonts()
    val undo = LocalOrbitUndo.current
    val (fill, ink) = coverFill(kept.book.coverAddress(), kept.book.id)
    val highlight = kept.highlight
    val bookmark = kept.bookmark
    fun remove() = scope.action {
        if (highlight != null) {
            scope.repository.removeHighlight(highlight.id)
            undo.removedThen("Highlight") { scope.repository.restoreHighlight(highlight) }
        } else if (bookmark != null) {
            scope.repository.removeBookmark(bookmark.id)
            undo.removedThen(bookmark.name) { scope.repository.restoreBookmark(bookmark) }
        }
    }
    val press = remember { MutableInteractionSource() }
    Row(modifier.cosmoFocusRing(press, 20.dp).clip(RoundedCornerShape(20.dp)).background(Brush.horizontalGradient(listOf(fill, fill.copy(alpha = 0.8f).compositeOver(Color.Black))))
        .clickable(press, androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClickLabel = "Open in the book") {
            val locator = bookmark?.locator ?: highlight?.locator()
            if (locator != null) { onOpen(); scope.openAt(kept.book, locator) }
        }.testTag("books:note:${highlight?.id ?: bookmark?.id}").padding(start = 16.dp, top = 12.dp, bottom = 14.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f).padding(top = 2.dp)) {
            val words = highlight?.text?.replace(Regex("\\s+"), " ")?.trim() ?: bookmark?.name.orEmpty()
            Text(words, style = if (highlight != null) fonts.body.copy(fontFamily = FontFamily.Serif, fontSize = 16.5.sp, lineHeight = 22.sp) else fonts.title, color = ink,
                maxLines = 6, overflow = TextOverflow.Ellipsis)
            if (highlight != null && highlight.note.isNotBlank()) Text(highlight.note, style = fonts.body, color = ink.copy(alpha = 0.9f), maxLines = 4,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (highlight != null) Box(Modifier.size(8.dp).clip(CircleShape).background(markColor(highlight.style)))
                val place = if (highlight != null) highlight.chapter.ifBlank { "chapter ${highlight.section + 1}" } else "bookmark"
                Text("${kept.book.title}, $place", style = fonts.body.copy(fontSize = 12.5.sp, lineHeight = 16.sp), color = ink.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        OrbitRoundButton(CosmoIcons.Close, if (highlight != null) "Remove highlight" else "Remove bookmark", ink, { remove() }, size = 36.dp, bare = true)
    }
}
