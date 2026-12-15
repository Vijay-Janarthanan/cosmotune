package com.cosmotune.reading.ui

import com.cosmotune.ui.orbit.removedThen
import com.cosmotune.ui.collectAsUiState
import com.cosmotune.ui.orbit.WatchPicture
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.cosmotune.manga.ui.*
import com.cosmotune.reading.data.*
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.LocalOrbitUndo
import com.cosmotune.ui.orbit.OrbitCoverTitleCard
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
    var stats by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    var files by remember { mutableStateOf(false) }
    if (stats) ReadingStatsSheet(state, onDismiss = { stats = false })
    if (history) BookHistorySheet(scope, onDismiss = { history = false })
    if (files) BookFilesSheet(scope, onDismiss = { files = false })
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        val week: @Composable () -> Unit = { if (state.readingMs.isNotEmpty()) WeekOfMoons(state, today) { stats = true } }
        LazyColumn(Modifier.fillMaxSize().testTag("books:home"), contentPadding = PaddingValues(bottom = scope.bottom)) {
            item(key = "heading") { ReadPageHead("Read", readHomeLabel(state, today)) }
            if (state.books.isEmpty()) item(key = "empty") {
                ReadEmpty("Your next read starts here", "Import EPUB, PDF, Kindle, FB2, Word, text or comic files, or find books from public libraries and public-domain catalogues.",
                    actionLabel = "Import books", onAction = scope.importBooks)
            }
            if (wide && hero != null) item(key = "top") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1.5f)) { ReadingNow(scope, hero, state) }
                    Box(Modifier.weight(1f)) { week() }
                }
            } else {
                if (hero != null) item(key = "hero") { ReadingNow(scope, hero, state) }
                item(key = "week") { week() }
            }
            if (shelf.isNotEmpty()) {
                item(key = "shelf:title") { ReadSection("On your shelf", onSeeAll = { scope.navigation.select(BookTabs.SHELVES) }) }
                item(key = "shelf") { Ledge(scope, shelf, state) }
            }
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
    val fonts = orbitFonts()
    OrbitCoverTitleCard(
        cover = book.coverPath?.let(::File), colourUrl = book.coverAddress(), key = book.id, label = "Reading now", title = book.title,
        line = book.authors.joinToString(", ").ifBlank { null }, onContinue = { scope.open(book) }, onClick = { scope.navigation.book = book },
        modifier = Modifier.padding(horizontal = ReadMargin, vertical = 4.dp).testTag("books:hero"),
        below = { colors ->
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OrbitMoon(fraction, orbitLook(), size = 18.dp, color = colors.ink)
                Text("${(fraction * 100).toInt()}% read", style = fonts.body, color = colors.ink.copy(alpha = 0.85f), maxLines = 1)
            }
        },
    )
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

/** Books standing on a shelf: their covers at one height, the board under them; the moon on a cover that is started. */
@Composable
private fun Ledge(scope: ReadScope, books: List<ReadingBook>, state: ReadingState) {
    val look = orbitLook()
    val fonts = orbitFonts()
    Box(Modifier.fillMaxWidth().testTag("books:shelf-row")) {
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = ReadMargin - 4.dp).height(13.dp).clip(RoundedCornerShape(5.dp))
            .background(Brush.verticalGradient(listOf(look.ink.copy(alpha = 0.24f), look.ink.copy(alpha = 0.08f)))))
        Box(Modifier.padding(bottom = 10.dp)) {
            OrbitShelfRow(ReadMargin + 4.dp, 14.dp) {
                items(books, key = { "shelf:${it.id}" }) { book ->
                    Box(Modifier.size(106.dp, 160.dp).clip(RoundedCornerShape(topStart = 5.dp, topEnd = 9.dp, bottomEnd = 3.dp, bottomStart = 3.dp))
                        .clickable(role = Role.Button, onClickLabel = "Open") { scope.navigation.book = book }.semantics { contentDescription = book.title }) {
                        WatchPicture(book.coverPath?.let(::File), book.id, Modifier.fillMaxSize(), radius = 0.dp)
                        // A book without a cover says its own name.
                        if (book.coverPath == null) Text(book.title, style = fonts.title.copy(fontSize = 13.5.sp, lineHeight = 17.sp), color = Color.White, maxLines = 5,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(12.dp))
                        Box(Modifier.width(5.dp).height(160.dp).background(Color.Black.copy(alpha = 0.18f)))
                        state.fraction(book)?.let { OrbitMoon(it, look, Modifier.align(Alignment.BottomEnd).padding(8.dp), size = 18.dp, color = Color.White) }
                    }
                }
            }
        }
    }
}

/** A thing kept from a book: a highlight with its note, or a bookmark. */
private class Kept(val key: String, val at: Long, val book: ReadingBook, val highlight: ReadingHighlight? = null, val bookmark: ReadingBookmark? = null)

/** "11 notes in 3 books". */
internal fun notesLabel(notes: Int, books: Int): String =
    if (notes == 0) "Nothing kept yet" else (if (notes == 1) "1 note" else "$notes notes") + " in " + if (books == 1) "1 book" else "$books books"

/** Notes: every highlight and bookmark, the latest first, as a card in its book's colour. A tap opens the reader there. */
@Composable
internal fun BookNotes(scope: ReadScope) {
    val state by scope.repository.state.collectAsUiState()
    val books = state.books.associateBy { it.id }
    val kept = (state.highlights.mapNotNull { mark -> books[mark.bookId]?.let { Kept("highlight:${mark.id}", mark.updatedAtMs, it, highlight = mark) } } +
        state.bookmarks.mapNotNull { mark -> books[mark.bookId]?.let { Kept("mark:${mark.id}", mark.createdAtMs, it, bookmark = mark) } }).sortedByDescending { it.at }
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
private fun NoteCard(scope: ReadScope, kept: Kept, modifier: Modifier) {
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
    Row(modifier.clip(RoundedCornerShape(20.dp)).background(Brush.horizontalGradient(listOf(fill, fill.copy(alpha = 0.8f).compositeOver(Color.Black))))
        .clickable(role = Role.Button, onClickLabel = "Open in the book") {
            val locator = bookmark?.locator ?: highlight?.let { ReadingLocator(it.href, it.progression) }
            if (locator != null) scope.action { scope.repository.saveLocator(kept.book.id, locator); scope.open(kept.book) }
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
