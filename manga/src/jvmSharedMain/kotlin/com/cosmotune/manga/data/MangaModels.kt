package com.cosmotune.manga.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable
data class MangaBook(
    val id: String,
    val sourceId: String,
    val title: String,
    val url: String = "",
    val coverUrl: String? = null,
    val authors: List<String> = emptyList(),
    val description: String = "",
    val tags: List<String> = emptyList(),
    val language: String = "",
    val chapters: List<MangaChapter> = emptyList(),
    val addedAtMs: Long = System.currentTimeMillis(),
    val parserData: MangaParserBookData? = null,
    val sourceMemo: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class MangaParserBookData(
    val publicUrl: String,
    val alternateTitles: Set<String> = emptySet(),
    val rating: Float = -1f,
    val contentRating: String? = null,
    val state: String? = null,
    val tagKeys: Map<String, String> = emptyMap(),
)

@Serializable
data class MangaChapter(
    val id: String,
    val bookId: String,
    val sourceId: String,
    val title: String,
    val url: String,
    val number: Float = 0f,
    val language: String = "",
    val archiveFile: String? = null,
    val volume: Int = 0,
    val scanlator: String? = null,
    val uploadDate: Long = 0,
    val branch: String? = null,
    val sourceMemo: JsonObject = JsonObject(emptyMap()),
    /** A text chapter (a novel's): the reader lays out its words ([MangaTextSource]) instead of showing page images. */
    val text: Boolean = false,
    val thumbnailUrl: String? = null,
)

@Serializable
data class MangaPage(
    val id: String,
    val url: String? = null,
    val localFile: String? = null,
    val archiveFile: String? = null,
    val archiveEntry: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val requestMethod: String = "GET",
    /** Local manifest only. Older downloads have no recorded length. */
    val savedBytes: Long? = null,
)

@Serializable
/** Paged left to right or right to left, paged top to bottom (Mihon's vertical pager), or one long strip. Added values go last. */
enum class MangaReaderMode { PAGES_LTR, PAGES_RTL, WEBTOON, PAGES_VERTICAL }

/** How a page fills the reader in the paged modes: whole page on screen, or full width with the rest scrolled. Webtoon always fits width. */
@Serializable
enum class MangaReaderFit { PAGE, WIDTH }

@Serializable enum class MangaReaderFilter { NONE, GREY, INVERT, SEPIA }
@Serializable enum class MangaTapZones { THIRDS, L_SHAPED, KINDLE, EDGE, OFF }
@Serializable enum class MangaReaderBackground { BLACK, GREY, WHITE }

/**
 * The spreads of a chapter of [count] pages read two at a time: pairs of page indices, the first page alone when [coverAlone]
 * (a cover is a single page), and a last page without a partner alone.
 */
fun mangaSpreads(count: Int, coverAlone: Boolean): List<List<Int>> {
    if (count <= 0) return emptyList()
    val result = ArrayList<List<Int>>()
    var index = 0
    if (coverAlone) { result += listOf(0); index = 1 }
    while (index < count) { result += if (index + 1 < count) listOf(index, index + 1) else listOf(index); index += 2 }
    return result
}

/**
 * The pages of a chapter as the reader shows them one at a time when wide pages are split (Mihon's split double pages): each view
 * is page index × 4 plus its part, 0 for the whole page, 1 its left half, 2 its right half. A wide page gives two views, its
 * right half first when reading right to left. [wide] says which pages are known to be wider than tall.
 */
fun mangaSplitViews(count: Int, wide: (Int) -> Boolean, rightToLeft: Boolean): List<List<Int>> = (0 until count).flatMap { index ->
    if (!wide(index)) listOf(listOf(index * 4)) else if (rightToLeft) listOf(listOf(index * 4 + 2), listOf(index * 4 + 1)) else listOf(listOf(index * 4 + 1), listOf(index * 4 + 2))
}

@Serializable
data class MangaProgress(
    val bookId: String,
    val chapterId: String,
    val page: Int,
    val pageCount: Int,
    val mode: MangaReaderMode = MangaReaderMode.PAGES_RTL,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val reachedEnd: Boolean = mode != MangaReaderMode.WEBTOON && pageCount > 0 && page >= pageCount - 1,
    val pageOffsetPx: Int = 0,
    /** Enough to find a withdrawn chapter on a different device without sharing provider URLs or request data. */
    val chapter: MangaChapterHint? = null,
) {
    val finished: Boolean get() = pageCount > 0 && reachedEnd
}

@Serializable
data class MangaSourceConfig(
    val id: String,
    val kind: String = "kotatsu",
    val name: String,
    val language: String = "",
    val baseUrl: String = "",
    val settings: Map<String, String> = emptyMap(),
    val enabled: Boolean = true,
)

@Serializable
data class MangaLibraryState(
    val version: Int = 1,
    val books: List<MangaBook> = emptyList(),
    val progress: Map<String, MangaProgress> = emptyMap(),
    val sources: List<MangaSourceConfig> = emptyList(),
    /** Persisted even after the last subscription is removed, so discovery never reinstalls an unwanted default. */
    val sourceSetupConsidered: Boolean = false,
    val downloads: Map<String, List<MangaPage>> = emptyMap(),
    val cacheLimitBytes: Long = 256L * 1024 * 1024,
    val readerMode: MangaReaderMode = MangaReaderMode.PAGES_RTL,
    val extensionStores: List<MangaExtensionStore> = emptyList(),
    val readChapters: Set<String> = emptySet(),
    val activeBookId: String? = null,
    val activeChapterId: String? = null,
    val readerFit: MangaReaderFit = MangaReaderFit.PAGE,
    /** Chapters found by the last library update checks and not yet opened or read. */
    val newChapters: Set<String> = emptySet(),
    val collections: List<MangaCollection> = emptyList(),
    /** Zero disables automatic updates; supported choices are daily or weekly. */
    val updateIntervalHours: Int = 0,
    /** Signed built-in parser fixes, independent of scheduled chapter/library checks. */
    val parserAutoUpdates: Boolean = true,
    val lastUpdateAttemptMs: Long = 0,
    val lastUpdateCompletedMs: Long = 0,
    val lastUpdateNewChapters: Int = 0,
    val lastUpdateFailures: Int = 0,
    /** The reader's page brightness, 0.3 to 1 (a dimming over the pages, under the system's own). */
    val readerBrightness: Float = 1f,
    /** How solid the reader's card is, 0.4 to 1: lower lets the page show through it (Tsuki's transparent reader). */
    val readerControlsOpacity: Float = 1f,
    /** Keep the screen on while a chapter is open. */
    val readerKeepScreenOn: Boolean = true,
    /** Show "6 / 22" at the foot of the page while the reader's card is hidden. */
    val readerPageNumber: Boolean = true,
    /** Cut the plain white or black margins off each page. */
    val readerCrop: Boolean = false,
    /** Turn a wide page sideways so it fills a tall screen. */
    val readerRotateWide: Boolean = false,
    /** Two pages side by side in the paged modes when the window is wider than tall; [readerCoverAlone] keeps the first page alone. */
    val readerSpread: Boolean = false,
    val readerCoverAlone: Boolean = true,
    /** Manga asks for the device's screen lock (PIN, pattern or fingerprint) when it opens, where the device has one. */
    val lockManga: Boolean = false,
    /** Manga's screens are kept out of screenshots, screen recording and the recent-apps preview. */
    val secureScreen: Boolean = false,
    /** Manga's own PIN for the lock where the computer has no sign-in prompt to ask for ([MangaLockPin]'s salted hash). */
    val lockPin: String? = null,
    /** The listener's own WebDAV folder the library syncs with ([MangaWebDavSync]), or null. */
    val webDav: MangaWebDav? = null,
    /** How text chapters look and turn ([MangaNovelStyle]). */
    val novelStyle: MangaNovelStyle = MangaNovelStyle(),
    /** Page images blanked out in the reader, by their content ([MangaHiddenImages]). */
    val hiddenImages: Map<String, MangaHiddenImage> = emptyMap(),
    /** Mihon's continuous vertical: the webtoon strip with a gap between pages. */
    val readerWebtoonGaps: Boolean = false,
    /** Pages the reader fetches ahead of the one shown (Mihon's preload): 0, 2, 4 or 8. */
    val readerPreloadPages: Int = 2,
    /** Pages ahead and chapters ahead are fetched only on Wi-Fi or another unmetered network. */
    val aheadOnWifiOnly: Boolean = false,
    /** Each finished download is also written as a CBZ archive in [cbzFolder] (or the platform's Manga folder) ([MangaCbz]). */
    val saveCbz: Boolean = false,
    val cbzSplitTall: Boolean = false,
    val cbzFolder: String? = null,
    /** Page storage is emptied each time Manga starts (Mihon's clear chapter cache on launch); downloads stay. */
    val clearCacheOnStart: Boolean = false,
    /** Library cards name their source and language in the line under the cover (Komikku's source and language badges). */
    val libraryCardSource: Boolean = false,
    /** Sources pinned to the top of Browse, in the order they were pinned. */
    val pinnedSources: List<String> = emptyList(),
    /** Searches kept for each source, newest first, shown as chips under its search field. */
    val savedSearches: Map<String, List<String>> = emptyMap(),
    /** A computer shares its downloaded chapters as an OPDS catalogue on the home network; [opdsKey] is the address's secret part. */
    val opdsServer: Boolean = false,
    val opdsKey: String? = null,
    /** When each chapter was finished, by chapter id (for Statistics); the newest 20,000. */
    val readLog: Map<String, Long> = emptyMap(),
    /** Time spent in the reader per day ("2026-11-23" to milliseconds), the last 400 days. */
    val readingTime: Map<String, Long> = emptyMap(),
    /** E-ink screens (Kotatsu's E-Ink settings): pages turn at once with no sliding, in high contrast, with a black flash between them when [readerEInkFlash]. */
    val readerEInk: Boolean = false,
    val readerEInkFlash: Boolean = false,
    /** A wide (double) page shows as two pages, one half after the other. */
    val readerSplitWide: Boolean = false,
    /** A colour filter over the pages: none, grey, inverted or sepia. */
    val readerFilter: MangaReaderFilter = MangaReaderFilter.NONE,
    /** What shows around a page that does not fill the screen. */
    val readerBackground: MangaReaderBackground = MangaReaderBackground.BLACK,
    /** Where a tap on a page turns it, and whether back and on are swapped. */
    val readerTapZones: MangaTapZones = MangaTapZones.THIRDS,
    val readerTapInvert: Boolean = false,
    /** The volume keys turn pages while reading. */
    val readerVolumeKeys: Boolean = false,
    /** The reading direction and scale chosen in the reader for one series (Mihon's per-series reader settings), by series id. */
    val seriesMode: Map<String, MangaReaderMode> = emptyMap(),
    val seriesFit: Map<String, MangaReaderFit> = emptyMap(),
    /** The listener's own note on a series, by series id. */
    val notes: Map<String, String> = emptyMap(),
    /** Chapters the listener bookmarked. */
    val bookmarks: Set<String> = emptySet(),
    /** Going on to the next chapter skips chapters already read. */
    val skipReadChapters: Boolean = false,
    /** Covers the listener chose for a series (a page set as cover), by series id: a file in the library's covers folder. */
    val customCovers: Map<String, String> = emptyMap(),
    /** Titles the listener gave a series, kept over the source's when the series refreshes. */
    val titleEdits: Map<String, String> = emptyMap(),
    /** The collection a series joins when it is added to the library ("" for none). */
    val defaultCollection: String = "",
    /** The series the last library update could not check, with the reason (Komikku's update errors). */
    val updateFailures: Map<String, String> = emptyMap(),
    /** Incognito: reading saves no place, no history and no read marks, and nothing is sent to reading lists. */
    val incognito: Boolean = false,
    /** Device-only preference, excluded from exports and cloud records. */
    val privateSeries: Set<String> = emptySet(),
    /** Read marks from a Mihon series are merged once so a re-import cannot reverse a later local edit. */
    val mihonImported: Set<String> = emptySet(),
    val pendingTracks: List<PendingMangaTrack> = emptyList(),
    /** Library updates skip series that are finished and fully read. */
    val updateSkipFinished: Boolean = true,
    /** Reading lists signed in to, by service ([MangaTrackers]). */
    val trackerAccounts: Map<String, MangaTrackerAccount> = emptyMap(),
    /** The reading-list entries each series is linked to, by series id. */
    val tracks: Map<String, List<MangaTrack>> = emptyMap(),
    /** Series whose last finished chapter could not be sent to a reading list or to Komga. */
    val trackFailures: Set<String> = emptySet(),
    /** Browse's feed: the sources' order, and the sources whose shelf is hidden. */
    val feedOrder: List<String> = emptyList(),
    val feedHidden: Set<String> = emptySet(),
    /** Series marked "Not interested": never suggested again in For you. */
    val notInterested: Set<String> = emptySet(),
    /** Read chapters that came from another device for a series whose chapter list this device has not loaded yet. */
    val syncedRead: Map<String, Set<String>> = emptyMap(),
    /** New chapters found by an update are downloaded at once. */
    val autoDownloadNew: Boolean = false,
    /** How many chapters ahead of the one being read are downloaded (0 is off). */
    val downloadAhead: Int = 0,
    /** A downloaded chapter is removed from the device once it is read. */
    val deleteAfterRead: Boolean = false,
    /** Finished Komga chapters are marked read on the Komga server too. */
    val serverWriteBack: Boolean = true,
    /** Other translations of the same series keep independent reading positions. */
    val editionPlaces: Map<String, List<MangaProgress>> = emptyMap(),
    /** Previously downloaded chapters whose files must be fetched again on this device. */
    val incompleteDownloads: Set<String> = emptySet(),
)

fun MangaLibraryState.isPrivate(bookId: String?) = incognito || (bookId != null && bookId in privateSeries)

/** A collection (Mihon's category); a [hidden] one keeps its series out of All, and shows them only when it is chosen. */
@Serializable data class MangaCollection(val id: String, val name: String, val bookIds: Set<String> = emptySet(), val hidden: Boolean = false)

fun MangaLibraryState.collectionBooks(selection: String): List<MangaBook> = when (selection) {
    "" -> books.filter { book -> collections.none { it.hidden && book.id in it.bookIds } }
    "unassigned" -> books.filter { book -> collections.none { book.id in it.bookIds } }
    else -> books.filter { it.id in collections.find { collection -> collection.id == selection }?.bookIds.orEmpty() }
}

/** Reading statistics (Mihon's and Readest's): totals, the last seven days, and the series read most. */
data class MangaStats(val series: Int, val chapters: Int, val chaptersWeek: Int, val timeMs: Long, val timeWeekMs: Long, val daysRead: Int,
    val top: List<Pair<MangaBook, Int>>)

fun mangaStats(state: MangaLibraryState, nowMs: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): MangaStats {
    val weekAgo = nowMs - 7L * 86_400_000L
    val today = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val week = (0..6).map { today.minusDays(it.toLong()).toString() }.toSet()
    val byBook = state.books.map { book -> book to book.chapters.count { it.id in state.readChapters } }.filter { it.second > 0 }
    return MangaStats(
        series = state.books.size,
        chapters = state.readChapters.size,
        chaptersWeek = state.readLog.values.count { it >= weekAgo },
        timeMs = state.readingTime.values.sum(),
        timeWeekMs = state.readingTime.filterKeys { it in week }.values.sum(),
        daysRead = state.readingTime.count { it.value > 0 },
        top = byBook.sortedByDescending { it.second }.take(5),
    )
}

/** The year's reading for the yearly recap: time read each day, and the series with the most chapters read that year. */
fun mangaYearRecap(state: MangaLibraryState, year: Int, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): com.cosmotune.recap.YearRecap {
    val readThatYear = state.readLog.filterValues { java.time.Instant.ofEpochMilli(it).atZone(zone).year == year }.keys
    val top = state.books.map { book -> book.title to book.chapters.count { it.id in readThatYear } }
        .filter { it.second > 0 }.sortedByDescending { it.second }.take(3)
    return com.cosmotune.recap.YearRecaps.of(year, state.readingTime, top)
}

/** "3 h 20 min", "45 min", "under a minute": a reading time for Statistics. */
fun mangaDuration(ms: Long): String {
    val minutes = ms / 60_000
    return when { minutes < 1 -> "under a minute"; minutes < 60 -> "$minutes min"; else -> "${minutes / 60} h" + if (minutes % 60 > 0) " ${minutes % 60} min" else "" }
}

/** The result of a library update check so far: [failures] maps a series id to the reason its source could not be checked. */
data class MangaUpdateReport(val checked: Int, val total: Int, val newChapters: Int, val updatedSeries: Int, val failures: Map<String, String>)

/**
 * The chapter the reader goes on to after [current] (Mihon's skip rules): the next of the same edition, past chapters with the
 * same number as one already passed (a second upload of it), and past read ones when [skipRead] is on.
 */
fun MangaBook.nextChapter(current: MangaChapter, read: Set<String>, skipRead: Boolean): MangaChapter? {
    val edition = chapters.filter { it.language == current.language && it.branch == current.branch && it.scanlator == current.scanlator }
        .sortedWith(compareBy({ it.volume }, { it.number }))
    val index = edition.indexOfFirst { it.id == current.id }
    if (index < 0) return null
    return edition.drop(index + 1).firstOrNull { (current.number <= 0f || it.number != current.number) && (!skipRead || it.id !in read) }
}

/** Continue the same edition without jumping to another translation or restarting a missing chapter. */
fun MangaBook.nextChapter(current: MangaChapter): MangaChapter? {
    val edition = chapters.filter {
        it.language == current.language && it.branch == current.branch && it.scanlator == current.scanlator
    }.sortedWith(compareBy({ it.volume }, { it.number }))
    val index = edition.indexOfFirst { it.id == current.id }
    return if (index < 0) null else edition.getOrNull(index + 1)
}

@Serializable
data class MangaExtensionStore(val indexUrl: String, val name: String, val signingKey: String, val website: String = "")

data class MangaSourceDescriptor(val id: String, val title: String, val language: String, val kind: String = "kotatsu")
@Serializable data class MangaBrowsePage(val books: List<MangaBook>, val nextOffset: Int?)

interface MangaSource {
    val config: MangaSourceConfig
    val verificationWebsite: String? get() = config.baseUrl.takeIf { it.isNotBlank() }
    suspend fun browse(query: String = "", offset: Int = 0): MangaBrowsePage
    suspend fun details(book: MangaBook): MangaBook
    suspend fun pages(chapter: MangaChapter): List<MangaPage>
    /** Catalogue languages a multi-language source can filter by (BCP 47 tags); the choice is [MANGA_LANGUAGE_SETTING]. */
    suspend fun languages(): List<String> = emptyList()
    /** Series the source itself suggests next to [book] ("Related"); empty where it has no such list. */
    suspend fun related(book: MangaBook): List<MangaBook> = emptyList()
    /** The orders this source can list its catalogue in besides its default; see [catalogue]. */
    val orders: Set<MangaListOrder> get() = emptySet()
    /** The catalogue in [order] (newest updates, most popular, top of the day, week or month); [browse] is the default order. */
    suspend fun catalogue(order: MangaListOrder, offset: Int = 0): MangaBrowsePage = browse("", offset)
}

/** The orders a catalogue can be listed in for Browse's feed and its top lists. */
enum class MangaListOrder { LATEST, POPULAR, TOP_DAY, TOP_WEEK, TOP_MONTH }

/** Source setting holding the chosen catalogue language of a multi-language source; blank means the source's default. */
const val MANGA_LANGUAGE_SETTING = "cosmotune.locale"

/** The edition a chapter belongs to: its translation branch, else its language. Blank when the source names none. */
val MangaChapter.edition: String get() = branch?.takeIf { it.isNotBlank() } ?: language

/** The editions of a series in first-seen order; a series with fewer than two needs no edition filter. */
fun MangaBook.editions(): List<String> = chapters.map { it.edition }.filter { it.isNotBlank() }.distinct()

/**
 * The chapters of a series as the series page lists them: one [edition] (blank for all), oldest or newest first by volume and number
 * (ties keep the source's order), optionally without the chapters in [read].
 */
fun MangaBook.listedChapters(edition: String = "", newestFirst: Boolean = false, unreadOnly: Boolean = false, read: Set<String> = emptySet()): List<MangaChapter> {
    val ordered = chapters.withIndex().sortedWith(compareBy({ it.value.volume }, { it.value.number }, { it.index })).map { it.value }
    return (if (newestFirst) ordered.reversed() else ordered)
        .filter { edition.isBlank() || it.edition == edition }
        .filter { !unreadOnly || it.id !in read }
}

/** Whether the device is on a metered network (mobile data, a hotspot); the phone sets it, a computer never is. */
object MangaNetwork {
    @Volatile var metered: () -> Boolean = { false }

    /** True when fetching ahead is allowed under [MangaLibraryState.aheadOnWifiOnly]. */
    fun aheadAllowed(state: MangaLibraryState): Boolean = !state.aheadOnWifiOnly || !runCatching { metered() }.getOrDefault(false)
}
