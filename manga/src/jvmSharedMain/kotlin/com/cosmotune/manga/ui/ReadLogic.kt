package com.cosmotune.manga.ui

import kotlin.math.roundToInt

import com.cosmotune.manga.data.MangaBook
import com.cosmotune.manga.data.MangaChapter
import com.cosmotune.manga.data.MangaLibraryState
import com.cosmotune.manga.data.MangaProgress
import com.cosmotune.manga.data.MangaReaderMode
import com.cosmotune.manga.data.MangaTapZones
import com.cosmotune.manga.data.MangaQueued
import com.cosmotune.manga.data.MangaQueueState
import com.cosmotune.manga.data.listedChapters
import com.cosmotune.manga.data.unlinkedSourceName
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * The decisions behind the Manga and Read screens, kept out of composition so they can be tested on their own: which chapter a
 * series continues with and how its button reads, the Updates and History lists, the reader's tap zones and the labels of a
 * library card.
 */

/**
 * The pages of Manga (the Moonlight board): Home, Updates, Sources and Library in the bar, with History and All sources (the list
 * that turns catalogues on and off) behind them, in the profile menu and the sidebar. The strings are also what
 * [com.cosmotune.ui.blocks.ModeNav.mangaTab] carries between the page and the desktop sidebar.
 */
internal object MangaTabs {
    const val HOME = "Home"
    const val UPDATES = "Updates"
    const val SOURCES = "Sources"
    const val LIBRARY = "Library"
    const val HISTORY = "History"
    const val MANAGE = "All sources"
    val all = listOf(HOME, UPDATES, SOURCES, LIBRARY, HISTORY, MANAGE)

    /** The bottom bar's and the rail's order: four pages beside the round Search button. */
    val bar = listOf(HOME, UPDATES, SOURCES, LIBRARY)

    /** A tab name from the shared channel; one this mode does not have (Read's "Notes", the old "Browse") maps onto its own. */
    fun of(name: String): String = when (name) {
        in all -> name
        "Discover", "Browse" -> SOURCES
        "Shelves" -> LIBRARY
        else -> HOME
    }
}

/** The pages of Read (books): Home, Browse, Shelves and Notes in the bar; Listen (audiobooks) opens from Home and the sidebar. */
internal object BookTabs {
    const val HOME = "Home"
    const val BROWSE = "Browse"
    const val SHELVES = "Shelves"
    const val NOTES = "Notes"
    const val LISTEN = "Listen"
    val all = listOf(HOME, BROWSE, SHELVES, NOTES, LISTEN)
    val bar = listOf(HOME, BROWSE, SHELVES, NOTES)

    fun of(name: String): String = when (name) {
        in all -> name
        "Discover", "Sources" -> BROWSE
        "Library" -> SHELVES
        "Bookmarks" -> NOTES
        else -> HOME
    }
}

/** Manga search's two scopes (board 2): your library, or every source that is on. */
internal const val MANGA_SCOPE_LIBRARY = "library"
internal const val MANGA_SCOPE_SOURCES = "sources"

/** The statuses a series' own details carry (its source's state), as Search's Status offers them. */
internal val MANGA_STATUSES = listOf("ONGOING" to "Ongoing", "FINISHED" to "Finished", "PAUSED" to "On hold")

/**
 * The series of the library that match [query] (the title, another title or an author, in Mihon's search syntax), with [genre] among their own genres (any
 * case) and [status] as their source states it; blank filters keep everything. Nothing typed matches nothing.
 */
internal fun mangaLibrarySearch(books: List<MangaBook>, query: String, genre: String, status: String, sourceNames: Map<String, String> = emptyMap()): List<MangaBook> {
    if (query.isBlank()) return emptyList()
    // Mihon's search syntax ([com.cosmotune.manga.data.MangaLibraryQuery]); plain words match the title, alternate titles and authors.
    return com.cosmotune.manga.data.MangaLibraryQuery.parse(query).filter(books, sourceNames).filter { book ->
        (genre.isBlank() || book.tags.any { it.equals(genre, ignoreCase = true) }) && (status.isBlank() || book.parserData?.state == status)
    }
}

/** The genres the library's series carry, each once (the first spelling), in order, for Search's Genre. */
internal fun mangaSearchGenres(books: List<MangaBook>): List<String> =
    books.flatMap { it.tags }.map(String::trim).filter(String::isNotEmpty).distinctBy(String::lowercase).sortedBy(String::lowercase).take(60)

/** What the series page's main button does: open [chapter] (null when the series has no chapters yet), labelled [label]. */
internal data class MangaContinue(val chapter: MangaChapter?, val label: String, val resumes: Boolean)

/**
 * The chapter a series continues with. A chapter in progress comes first; after a finished one, the next chapter of the same
 * edition ([MangaBook.nextChapter]'s rule: same language, branch and scanlator); otherwise the first unread chapter of that
 * edition, and its first chapter when everything is read. The label names the chapter by its number when the source gives one
 * ("Continue chapter 12"), never just "Read", which is the name a local comic gives its only chapter.
 */
internal fun mangaContinue(book: MangaBook, state: MangaLibraryState): MangaContinue {
    val ordered = book.listedChapters()
    if (ordered.isEmpty()) return MangaContinue(null, "Refresh chapters", resumes = false)
    val progress = state.progress[book.id]?.takeIf { it.bookId == book.id }
    val inProgress = progress?.let { saved -> ordered.find { it.id == saved.chapterId && it.bookId == book.id && it.sourceId == book.sourceId } }
    if (progress != null && inProgress == null) return MangaContinue(null, "Saved chapter unavailable", resumes = false)
    if (progress != null && inProgress != null && !progress.finished) return MangaContinue(inProgress, "Continue " + chapterName(inProgress), resumes = true)
    val edition = if (inProgress == null) ordered else ordered.filter { it.sameEdition(inProgress) }
    val after = inProgress?.let { current -> edition.getOrNull(edition.indexOf(current) + 1) }
    val target = after ?: edition.firstOrNull { it.id !in state.readChapters }
    return when {
        target != null && (progress != null || ordered.any { it.id in state.readChapters }) -> MangaContinue(target, "Continue " + chapterName(target), resumes = true)
        target != null -> MangaContinue(target, "Start reading", resumes = false)
        else -> MangaContinue(edition.first(), "Read again", resumes = false)
    }
}

private fun MangaChapter.sameEdition(other: MangaChapter): Boolean =
    bookId == other.bookId && sourceId == other.sourceId && language == other.language && branch == other.branch && scanlator == other.scanlator

/** "chapter 12" when the source numbers its chapters, "chapter 4.5" for a half chapter, else "reading" (the title says the rest). */
internal fun chapterName(chapter: MangaChapter): String = when {
    chapter.number <= 0f -> "reading"
    chapter.number % 1f == 0f -> "chapter ${chapter.number.toInt()}"
    else -> "chapter ${chapter.number}"
}

/** What a chapter's tile says: its number ("99", "4.5"), else its place in the list ([fallback], from 1). */
internal fun chapterNumber(chapter: MangaChapter, fallback: Int): String = when {
    chapter.number <= 0f -> fallback.toString()
    chapter.number % 1f == 0f -> chapter.number.toInt().toString()
    else -> chapter.number.toString()
}

/** The line under a chapter's title: the reading position, else the upload date, the scanlator and the edition. */
internal fun chapterSubtitle(chapter: MangaChapter, progress: MangaProgress?, read: Boolean, zone: ZoneId = ZoneId.systemDefault()): String {
    val position = progress?.takeIf { it.chapterId == chapter.id && !read && it.pageCount > 0 }?.let { mangaPlace(it, chapter.text) }
    val date = chapter.uploadDate.takeIf { it > 0 }?.let { DATE.format(Instant.ofEpochMilli(it).atZone(zone)) }
    return listOfNotNull(position, date, chapter.scanlator?.takeIf { it.isNotBlank() }, chapter.language.takeIf { it.isNotBlank() }).joinToString(", ")
}

/** One row of the Updates tab: a chapter found by an update check that is still new. */
internal data class MangaUpdateEntry(val book: MangaBook, val chapter: MangaChapter)

/** The new chapters of the library's series, newest upload first, then by series and chapter order. */
internal fun mangaUpdates(state: MangaLibraryState): List<MangaUpdateEntry> =
    state.books.flatMap { book -> book.listedChapters().filter { it.id in state.newChapters }.map { MangaUpdateEntry(book, it) } }
        .sortedWith(compareByDescending<MangaUpdateEntry> { it.chapter.uploadDate }.thenBy { it.book.title.lowercase() }.thenBy { it.chapter.volume }.thenBy { it.chapter.number })

/** A day of the Updates tab ("Today", "Yesterday", a date; "Earlier" for chapters whose source gives no date) and its chapters. */
internal data class MangaUpdateDay(val label: String, val entries: List<MangaUpdateEntry>)

internal fun mangaUpdateDays(state: MangaLibraryState, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): List<MangaUpdateDay> {
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return mangaUpdates(state).groupBy { entry ->
        entry.chapter.uploadDate.takeIf { it > 0 }?.let { dayLabel(Instant.ofEpochMilli(it).atZone(zone).toLocalDate(), today) } ?: "Earlier"
    }.map { (label, entries) -> MangaUpdateDay(label, entries) }
}

/** The Updates tab's series view (Komikku's grouped updates): each series with its new chapters, the newest upload first. */
internal fun mangaUpdatesBySeries(state: MangaLibraryState): List<Pair<MangaBook, List<MangaUpdateEntry>>> =
    mangaUpdates(state).groupBy { it.book.id }.values.map { it.first().book to it }
        .sortedByDescending { (_, entries) -> entries.maxOf { it.chapter.uploadDate } }

/**
 * When the next chapter of [book] can be expected (Mihon's release estimate): the last upload plus the middle gap between its
 * last uploads. Null for a finished series, or one with fewer than three dated chapters or no steady rhythm (gaps over 60 days).
 */
internal fun mangaNextRelease(book: MangaBook): Long? {
    if (book.parserData?.state == "FINISHED") return null
    val dates = book.chapters.map { it.uploadDate }.filter { it > 0 }.distinct().sorted().takeLast(8)
    if (dates.size < 3) return null
    val gaps = dates.zipWithNext { a, b -> b - a }.sorted()
    val middle = gaps[gaps.size / 2]
    if (middle <= 0 || middle > 60L * 86_400_000L) return null
    return dates.last() + middle
}

/** The coming chapters for Updates' Upcoming list: series with an estimate within [daysAhead] days of [nowMs], soonest first. */
internal fun mangaUpcoming(state: MangaLibraryState, nowMs: Long = System.currentTimeMillis(), daysAhead: Int = 30): List<Pair<MangaBook, Long>> =
    state.books.filter { it.sourceId != "local" }.mapNotNull { book -> mangaNextRelease(book)?.let { book to it } }
        .filter { (_, at) -> at in (nowMs - 7L * 86_400_000L)..(nowMs + daysAhead * 86_400_000L) }.sortedBy { it.second }

/** "Expected today", "Expected in 3 days", "Expected 2 days ago" (late): the line under an upcoming series. */
internal fun expectedLabel(atMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val days = Math.round((atMs - nowMs) / 86_400_000.0).toInt()
    return when {
        days == 0 -> "Expected today"
        days == 1 -> "Expected tomorrow"
        days > 1 -> "Expected in $days days"
        days == -1 -> "Expected yesterday"
        else -> "Expected ${-days} days ago"
    }
}

/** "just now", "12 min ago", "3 h ago", "2 days ago": how long ago [thenMs] was, for "Library last updated …". */
internal fun agoLabel(thenMs: Long, nowMs: Long = System.currentTimeMillis()): String {
    val minutes = ((nowMs - thenMs).coerceAtLeast(0L) / 60_000L)
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> "$minutes min ago"
        minutes < 48 * 60 -> "${minutes / 60} h ago"
        else -> "${minutes / (24 * 60)} days ago"
    }
}

/** One row of the History tab: the last chapter read in a series, and where. */
internal data class MangaHistoryEntry(val book: MangaBook, val chapter: MangaChapter?, val progress: MangaProgress)

/** A day of the History tab: "Today", "Yesterday" or the date, and its rows, most recent first. */
internal data class MangaHistoryDay(val label: String, val entries: List<MangaHistoryEntry>)

/** The library's reading history grouped by day, most recent first. Series no longer in the library are left out. */
internal fun mangaHistory(state: MangaLibraryState, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): List<MangaHistoryDay> {
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return state.progress.values.sortedByDescending { it.updatedAtMs }.mapNotNull { progress ->
        val book = state.books.find { it.id == progress.bookId } ?: return@mapNotNull null
        MangaHistoryEntry(book, book.chapters.find { it.id == progress.chapterId }, progress)
    }.groupBy { dayLabel(Instant.ofEpochMilli(it.progress.updatedAtMs).atZone(zone).toLocalDate(), today) }
        .map { (label, entries) -> MangaHistoryDay(label, entries) }
}

/** Whether a History row matches [query]: its series, its alternate titles or its chapter title contain it, ignoring case. */
internal fun mangaHistoryMatches(entry: MangaHistoryEntry, query: String): Boolean {
    val term = query.trim()
    if (term.isEmpty()) return true
    return (listOf(entry.book.title) + entry.book.parserData?.alternateTitles.orEmpty() + listOfNotNull(entry.chapter?.title)).any { it.contains(term, ignoreCase = true) }
}

internal fun dayLabel(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> if (day.year == today.year) SHORT_DAY.format(day) else DATE.format(day)
}

/** The library card's line: "3 unread, 1 new", "Caught up", or nothing while the chapters are not known yet. */
internal fun mangaLibraryLine(book: MangaBook, state: MangaLibraryState): String? {
    if (book.chapters.isEmpty()) return null
    val unread = book.chapters.count { it.id !in state.readChapters }
    val fresh = book.chapters.count { it.id in state.newChapters }
    return if (unread == 0) "Caught up" else "$unread unread" + if (fresh > 0) ", $fresh new" else ""
}

/** What the line under a library cover says: the unread chapters and the chapters on this device. */
internal data class MangaCoverCounts(val unread: Int, val downloaded: Int)

internal fun mangaCoverCounts(book: MangaBook, state: MangaLibraryState): MangaCoverCounts = MangaCoverCounts(
    unread = book.chapters.count { it.id !in state.readChapters },
    downloaded = if (book.sourceId == "local") 0 else book.chapters.count { state.downloads.containsKey(it.id) },
)

/** "3 unread, 2 downloaded" under a library cover; null when there is neither. */
internal fun mangaCountsLine(counts: MangaCoverCounts): String? = listOfNotNull(
    counts.unread.takeIf { it > 0 }?.let { "$it unread" },
    counts.downloaded.takeIf { it > 0 }?.let { "$it downloaded" },
).joinToString(", ").ifEmpty { null }

/**
 * The library in the order its options sheet chose: last read (the default), title, added, the most unread first, the newest
 * chapter first (by upload date), or the most chapters first.
 */
internal fun mangaLibraryOrder(books: List<MangaBook>, sort: String, state: MangaLibraryState): List<MangaBook> = when (sort) {
    "title" -> books.sortedBy { it.title.lowercase() }
    "added" -> books.sortedByDescending { it.addedAtMs }
    "unread" -> books.sortedByDescending { book -> book.chapters.count { it.id !in state.readChapters } }
    "latest" -> books.sortedByDescending { book -> book.chapters.maxOfOrNull { it.uploadDate } ?: 0L }
    "chapters" -> books.sortedByDescending { it.chapters.size }
    else -> books.sortedByDescending { state.progress[it.id]?.updatedAtMs ?: it.addedAtMs }
}

/** The library's filters (Mihon's): each one on keeps only the series that match it; several on keep the series matching all. */
internal object MangaLibraryFilters {
    const val UNREAD = "unread"; const val DOWNLOADED = "downloaded"; const val STARTED = "started"; const val COMPLETED = "completed"; const val TRACKED = "tracked"
    const val BOOKMARKED = "bookmarked"
    val all = listOf(UNREAD, DOWNLOADED, STARTED, COMPLETED, TRACKED, BOOKMARKED)
    fun label(filter: String): String = when (filter) {
        UNREAD -> "Unread"; DOWNLOADED -> "Downloaded"; STARTED -> "Started"; COMPLETED -> "Finished"; BOOKMARKED -> "Bookmarked"; else -> "Tracked"
    }
}

/**
 * What kind of comic a series is, for the library's Type filter: what its genres say (manhwa, manhua, webtoon, comic), else the
 * language it is in (Korean manhwa, Chinese manhua, Japanese manga); null when nothing says.
 */
internal fun mangaType(book: MangaBook): String? {
    val words = book.tags.map { it.lowercase() }
    return when {
        words.any { "manhwa" in it } -> "Manhwa"
        words.any { "manhua" in it } -> "Manhua"
        words.any { "webtoon" in it } -> "Webtoon"
        words.any { it == "comic" || it == "comics" || "western" in it } -> "Comic"
        words.any { it == "manga" || "japanese" in it } -> "Manga"
        book.language.startsWith("ko") -> "Manhwa"
        book.language.startsWith("zh") -> "Manhua"
        book.language.startsWith("ja") -> "Manga"
        else -> null
    }
}

/** The genres worth a chip in the library's options: the most common ones across the library, at most [limit]. */
internal fun mangaLibraryGenres(books: List<MangaBook>, limit: Int = 16): List<String> =
    books.flatMap { book -> book.tags.map { it.trim() }.filter { it.isNotBlank() }.distinctBy { it.lowercase() } }
        .groupingBy { it.lowercase() }.eachCount().entries.sortedByDescending { it.value }.take(limit)
        .map { entry -> books.flatMap { it.tags }.first { it.trim().lowercase() == entry.key }.trim() }

/** Keeps the series with any of [genres] (all when empty) and of any of [types] (all when empty). */
internal fun mangaGenreFilter(books: List<MangaBook>, genres: Set<String>, types: Set<String>): List<MangaBook> = books.filter { book ->
    (genres.isEmpty() || book.tags.any { tag -> genres.any { it.equals(tag.trim(), true) } }) && (types.isEmpty() || mangaType(book) in types)
}

internal fun mangaLibraryFilter(books: List<MangaBook>, filters: Set<String>, state: MangaLibraryState): List<MangaBook> = books.filter { book ->
    filters.all { filter -> when (filter) {
        MangaLibraryFilters.UNREAD -> book.chapters.any { it.id !in state.readChapters }
        MangaLibraryFilters.DOWNLOADED -> book.sourceId == "local" || book.chapters.any { state.downloads.containsKey(it.id) }
        MangaLibraryFilters.STARTED -> book.chapters.any { it.id in state.readChapters } || state.progress.containsKey(book.id)
        MangaLibraryFilters.COMPLETED -> book.parserData?.state == "FINISHED"
        MangaLibraryFilters.TRACKED -> state.tracks[book.id].orEmpty().isNotEmpty()
        MangaLibraryFilters.BOOKMARKED -> book.chapters.any { it.id in state.bookmarks }
        else -> true
    } }
}

/** The Continue row's line: "Chapter 9, Page 6 of 22" while a chapter is open, else "Next: Chapter 10". */
internal fun mangaContinueLine(book: MangaBook, state: MangaLibraryState): String? {
    val chapter = mangaContinue(book, state).chapter ?: return null
    val name = chapterName(chapter).takeIf { it != "reading" }?.replaceFirstChar(Char::uppercase) ?: chapter.title
    val progress = mangaSavedPage(book, chapter, state)
    return if (progress != null) "$name, " + mangaPlace(progress, chapter.text) else "Next: $name"
}

/** Some parsers put the release group's name in the language field. Only report a language we can identify. */
internal fun mangaEditionLanguage(book: MangaBook, chapter: MangaChapter?): String? {
    for (tag in listOfNotNull(chapter?.language, book.language)) {
        val raw = tag.trim()
        if (raw.isBlank() || raw.equals("multi", true)) continue
        val locale = Locale.forLanguageTag(raw.replace('_', '-'))
        val name = locale.getDisplayLanguage(Locale.ENGLISH)
        if (name.isNotBlank() && !name.equals(locale.language, ignoreCase = true)) return languageName(locale.toLanguageTag())
        languageNames[raw.lowercase(Locale.ROOT)]?.let { return it }
    }
    return null
}

private val languageNames by lazy {
    Locale.getISOLanguages().map { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }.associateBy { it.lowercase(Locale.ROOT) }
}

/** Matching by the saved chapter id avoids showing an old page after a refresh or on the next chapter. */
internal fun mangaSavedPage(book: MangaBook, chapter: MangaChapter, state: MangaLibraryState): MangaProgress? =
    state.progress[book.id]?.takeIf {
        it.bookId == book.id && chapter.bookId == book.id && chapter.sourceId == book.sourceId && it.chapterId == chapter.id &&
            !it.finished && it.page in 0 until it.pageCount
    }

/** Only count chapters of the displayed edition. The update check alone marks a chapter as new. */
internal fun mangaEditionCount(book: MangaBook, chapter: MangaChapter, state: MangaLibraryState): String {
    val unread = book.chapters.filter { it.sameEdition(chapter) && it.id !in state.readChapters }
    val fresh = unread.count { it.id in state.newChapters }
    return when {
        fresh > 0 -> "$fresh new"
        unread.isEmpty() -> "Caught up"
        else -> "${unread.size} unread"
    }
}

/** The cover opens the series, where there is room for both the saved page and how much is left. */
internal fun mangaProgressDetail(progress: MangaProgress, text: Boolean): String {
    val place = mangaPlace(progress, text)
    if (text) return place
    return "$place · ${mangaPagesLeft(progress)}"
}

internal fun mangaPagesLeft(progress: MangaProgress): String = when (val left = progress.pageCount - progress.page - 1) {
    0 -> "Last page"
    1 -> "1 page left"
    else -> "$left pages left"
}

/** The same chapter the Continue button opens, with its saved page and edition. */
internal fun mangaPosterLines(book: MangaBook, state: MangaLibraryState, next: MangaContinue = mangaContinue(book, state)): Pair<String, String> {
    val chapter = next.chapter ?: return (if (book.chapters.isEmpty()) "No chapters yet" else next.label) to mangaSourceLine(book, state)
    val name = chapterName(chapter).takeIf { it != "reading" }?.replaceFirstChar(Char::uppercase) ?: chapter.title
    val progress = mangaSavedPage(book, chapter, state)
    val position = when {
        progress == null -> name
        chapter.text -> "$name · ${mangaPlace(progress, true)}"
        chapter.number <= 0f && book.sourceId == "local" -> "Page ${progress.page + 1}"
        else -> "$name · p. ${progress.page + 1}"
    }
    val edition = mangaEditionLanguage(book, chapter) ?: if (book.sourceId == "local") "Imported" else null
    return position to listOfNotNull(edition, mangaEditionCount(book, chapter, state)).joinToString(" · ")
}

/** How far into the chapter being read [book] is, 0 to 1 (0 when none is open). */
internal fun mangaChapterFraction(book: MangaBook, state: MangaLibraryState): Float {
    val progress = state.progress[book.id] ?: return 0f
    val chapter = book.chapters.find { it.id == progress.chapterId } ?: return 0f
    return mangaSavedPage(book, chapter, state)?.let { (it.page + 1f) / it.pageCount } ?: 0f
}

/** The series on Manga's Home: the ones being read, the latest first, then those with new chapters, then the ones not started. */
internal fun mangaHomeSeries(state: MangaLibraryState, limit: Int = 12): List<MangaBook> {
    val reading = state.books.filter { book -> state.progress[book.id]?.let { !it.finished || mangaContinue(book, state).resumes } == true }
        .sortedByDescending { state.progress[it.id]?.updatedAtMs ?: 0L }
    val fresh = state.books.filter { book -> book.chapters.any { it.id in state.newChapters } }
    val rest = state.books.filter { it.id !in state.progress }.sortedByDescending { it.addedAtMs }
    return (reading + fresh + rest).distinctBy { it.id }.take(limit)
}

/** Where a chapter was left: "Page 6 of 22", or for a text chapter how far through it is ("40% read"). */
internal fun mangaPlace(progress: MangaProgress, text: Boolean): String =
    if (text) "${((progress.page + 1) * 100 / progress.pageCount.coerceAtLeast(1)).coerceIn(1, 100)}% read" else "Page ${progress.page + 1} of ${progress.pageCount}"

/** How many new chapters [days] hold in all, for the Updates tab's count and the mode switcher's line. */
internal fun mangaNewCount(state: MangaLibraryState): Int = mangaUpdates(state).size

/**
 * The line a download queue shows for [items] (all of it, or one series' part): the chapter being fetched and its pages, how many
 * more wait, and how many failed; "Paused" while the queue is held.
 */
internal fun mangaQueueLine(items: List<MangaQueued>, queue: MangaQueueState): String {
    val running = items.find { it.chapter.id == queue.running }
    val waiting = items.count { it.error == null && it.chapter.id != queue.running }
    val failed = items.count { it.error != null }
    return listOfNotNull(
        if (queue.paused) "Paused" else running?.let { "Downloading " + it.chapter.title + if (it.total > 0) ": ${it.done} of ${it.total} pages" else "" },
        waiting.takeIf { it > 0 }?.let { if (running != null && !queue.paused) "$it more waiting" else "$it waiting" },
        failed.takeIf { it > 0 }?.let { "$it failed" },
    ).joinToString(", ")
}

/** What a tap on a page does: turn back, turn forward, or show and hide the reader's chrome. */
internal enum class ReaderTap { PREVIOUS, NEXT, MENU }

/**
 * The reader's tap zones (Mihon's default for paged reading): the outer thirds turn the page, the middle third shows or hides
 * the chrome. In right-to-left reading the left edge goes forward. A webtoon scrolls, so every tap shows or hides the chrome.
 */
internal fun readerTap(x: Float, width: Float, mode: MangaReaderMode): ReaderTap = readerTap(x, 0.5f, width, 1f, mode, MangaTapZones.THIRDS, false)

/**
 * The reader's tap zones in the layout the listener chose (Mihon's layouts): [MangaTapZones.THIRDS], the outer thirds turn the
 * page; [MangaTapZones.L_SHAPED], the top band and the left side go back, the bottom band and the right side go on;
 * [MangaTapZones.KINDLE], the left strip goes back and the rest under the top band goes on; [MangaTapZones.EDGE], both sides go
 * on and the bottom middle goes back; [MangaTapZones.OFF], every tap shows or hides the chrome. The middle always shows the
 * chrome. Right to left mirrors the layout; [invert] swaps back and on. A webtoon scrolls, so in it every tap is the chrome's.
 */
internal fun readerTap(x: Float, y: Float, width: Float, height: Float, mode: MangaReaderMode, zones: MangaTapZones, invert: Boolean): ReaderTap {
    if (mode == MangaReaderMode.WEBTOON || width <= 0f || height <= 0f || zones == MangaTapZones.OFF) return ReaderTap.MENU
    val fx = (x / width).let { if (mode == MangaReaderMode.PAGES_RTL) 1f - it else it }
    val fy = y / height
    val left = fx < 1f / 3f; val right = fx > 2f / 3f; val top = fy < 1f / 3f; val bottom = fy > 2f / 3f
    val forward: Boolean? = when (zones) {
        MangaTapZones.THIRDS -> if (left) false else if (right) true else null
        MangaTapZones.L_SHAPED -> when { top || (left && !bottom) -> false; bottom || right -> true; else -> null }
        MangaTapZones.KINDLE -> when { top -> null; left -> false; else -> true }
        MangaTapZones.EDGE -> when { left || right -> true; bottom -> false; else -> null }
        MangaTapZones.OFF -> null
    }
    return when (forward) { null -> ReaderTap.MENU; true -> if (invert) ReaderTap.PREVIOUS else ReaderTap.NEXT; false -> if (invert) ReaderTap.NEXT else ReaderTap.PREVIOUS }
}

/** The name of a reading mode, as the reading-mode sheet lists it. */
internal fun readerModeLabel(mode: MangaReaderMode): String = when (mode) {
    MangaReaderMode.PAGES_LTR -> "Left to right"
    MangaReaderMode.PAGES_RTL -> "Right to left"
    MangaReaderMode.PAGES_VERTICAL -> "Top to bottom"
    MangaReaderMode.WEBTOON -> "Webtoon"
}

/** Two initials of a title, for a cover that has not loaded or does not exist. */
internal fun titleInitials(title: String): String =
    title.trim().split(Regex("\\s+")).take(2).mapNotNull { it.firstOrNull()?.uppercaseChar()?.toString() }.joinToString("")

private val DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())
private val SHORT_DAY = DateTimeFormatter.ofPattern("EEEE, d MMM", Locale.getDefault())

/** The page a vertical slider of [height] points at, [y] from its top: the top is the first page and the foot the last. */
internal fun readerSeekPage(y: Float, height: Float, count: Int): Int =
    if (count <= 1 || height <= 0f) 0 else ((y / height).coerceIn(0f, 1f) * (count - 1)).roundToInt()

/**
 * A hold while choosing chapters: with nothing chosen, or on a chosen one, it toggles that one; otherwise it adds every chapter
 * from [anchor] (the last one chosen) to [held] in the list's order.
 */
internal fun mangaHoldSelect(selection: Set<String>, order: List<String>, anchor: String?, held: String): Set<String> {
    if (selection.isEmpty() || held in selection || anchor == null || anchor !in selection) return if (held in selection) selection - held else selection + held
    val from = order.indexOf(anchor); val to = order.indexOf(held)
    if (from < 0 || to < 0) return selection + held
    return selection + order.subList(minOf(from, to), maxOf(from, to) + 1)
}

/** "MangaDex, EN": a series' source and language for its card's line; a comic imported from a file says Imported. */
internal fun mangaSourceLine(book: MangaBook, state: com.cosmotune.manga.data.MangaLibraryState): String {
    val source = if (book.sourceId == "local") "Imported" else state.sources.find { it.id == book.sourceId }?.name ?: book.unlinkedSourceName() ?: book.sourceId.substringAfter(':')
    val language = book.language.takeIf { it.isNotBlank() && it != "multi" }?.uppercase()
    return listOfNotNull(source, language).joinToString(", ")
}

/** Browse's sources with the pinned ones first, in the order they were pinned, then the rest in [rest]'s order. */
internal fun mangaPinnedFirst(sources: List<com.cosmotune.manga.data.MangaSourceConfig>, pinned: List<String>): List<com.cosmotune.manga.data.MangaSourceConfig> =
    pinned.mapNotNull { id -> sources.find { it.id == id } } + sources.filter { it.id !in pinned }

/** Pins [sourceId], or unpins it when it is pinned. */
internal fun mangaTogglePin(pinned: List<String>, sourceId: String): List<String> = if (sourceId in pinned) pinned - sourceId else pinned + sourceId

/** Keeps [query] for [sourceId] (newest first, up to 20), or forgets it when it is kept already. */
internal fun mangaToggleSavedSearch(saved: Map<String, List<String>>, sourceId: String, query: String): Map<String, List<String>> {
    val text = query.trim().take(200)
    if (text.isEmpty()) return saved
    val current = saved[sourceId].orEmpty()
    val next = if (current.any { it.equals(text, true) }) current.filterNot { it.equals(text, true) } else (listOf(text) + current).take(20)
    return if (next.isEmpty()) saved - sourceId else saved + (sourceId to next)
}
