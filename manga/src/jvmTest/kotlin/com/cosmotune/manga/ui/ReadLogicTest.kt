package com.cosmotune.manga.ui

import com.cosmotune.manga.data.MangaBook
import com.cosmotune.manga.data.MangaChapter
import com.cosmotune.manga.data.MangaLibraryState
import com.cosmotune.manga.data.MangaParserBookData
import com.cosmotune.manga.data.MangaProgress
import com.cosmotune.manga.data.MangaReaderMode
import com.cosmotune.manga.data.MangaSourceConfig
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReadLogicTest {
    private val utc = ZoneOffset.UTC
    private fun chapter(n: Int, language: String = "en", date: Long = 0) = MangaChapter("c$n", "book", "src", "Chapter $n", "u$n", n.toFloat(), language, uploadDate = date)
    private val book = MangaBook("book", "src", "A series", chapters = listOf(chapter(1), chapter(2), chapter(3)))

    @Test fun librarySearchMatchesTitlesOtherTitlesAndAuthorsAndFiltersByTheSeriesOwnGenreAndStatus() {
        fun series(id: String, title: String, tags: List<String>, state: String?, authors: List<String> = emptyList(), other: Set<String> = emptySet()) =
            MangaBook(id, "src", title, tags = tags, authors = authors, parserData = state?.let { MangaParserBookData("u", alternateTitles = other, state = it) })
        val books = listOf(
            series("a", "Berserk", listOf("Action", "Dark fantasy"), "FINISHED", authors = listOf("Kentaro Miura")),
            series("b", "Vagabond", listOf("Action", "Historical"), "PAUSED", other = setOf("バガボンド")),
            series("c", "Yotsuba&!", listOf("Comedy"), "ONGOING"),
            series("d", "Local comic", emptyList(), null),
        )
        assertEquals(listOf("a"), mangaLibrarySearch(books, "berserk", "", "").map { it.id })
        assertEquals(listOf("a"), mangaLibrarySearch(books, "miura", "", "").map { it.id }, "the author counts")
        assertEquals(listOf("b"), mangaLibrarySearch(books, "バガボンド", "", "").map { it.id }, "another title counts")
        assertEquals(emptyList(), mangaLibrarySearch(books, " ", "", ""), "nothing typed asks nothing")
        assertEquals(listOf("a", "b"), mangaLibrarySearch(books, "a", "action", "").map { it.id }, "a genre is matched whatever its case")
        assertEquals(listOf("b"), mangaLibrarySearch(books, "a", "Action", "PAUSED").map { it.id })
        assertEquals(emptyList(), mangaLibrarySearch(books, "local", "", "ONGOING"), "a series with no status is never one of a status")
        assertEquals(listOf("Action", "Comedy", "Dark fantasy", "Historical"), mangaSearchGenres(books))
    }

    @Test fun aSeriesNeverReadStartsAtItsFirstChapter() {
        val next = mangaContinue(book, MangaLibraryState(books = listOf(book)))
        assertEquals("c1", next.chapter?.id)
        assertEquals("Start reading", next.label)
    }

    @Test fun onlyAnUntouchedLibraryUsesPublicMetadata() {
        val clean = MangaLibraryState()
        assertTrue(clean.showMangaPreview())
        assertTrue(!clean.copy(books = listOf(book)).showMangaPreview())
        assertTrue(!clean.copy(sourceSetupConsidered = true).showMangaPreview())
        assertTrue(!clean.copy(sources = listOf(MangaSourceConfig("src", name = "Disabled", enabled = false))).showMangaPreview())
    }

    @Test fun aChapterInProgressIsContinuedByItsNumber() {
        val state = MangaLibraryState(books = listOf(book), progress = mapOf("book" to MangaProgress("book", "c2", page = 3, pageCount = 20)))
        val next = mangaContinue(book, state)
        assertEquals("c2", next.chapter?.id)
        assertEquals("Continue chapter 2", next.label)
    }

    @Test fun afterAFinishedChapterTheNextOneOfTheSameEditionFollows() {
        val mixed = book.copy(chapters = book.chapters + chapter(4, language = "ta"))
        val state = MangaLibraryState(books = listOf(mixed), readChapters = setOf("c1", "c2", "c3"),
            progress = mapOf("book" to MangaProgress("book", "c3", page = 19, pageCount = 20)))
        // Chapter 4 belongs to another edition. Reading it requires choosing it on the series page.
        assertEquals(MangaContinue(book.chapters.first(), "Read again", resumes = false), mangaContinue(mixed, state))
        val english = book.copy(chapters = book.chapters + chapter(4))
        val englishState = state.copy(books = listOf(english), progress = mapOf("book" to MangaProgress("book", "c2", page = 19, pageCount = 20)))
        assertEquals("Continue chapter 3", mangaContinue(english, englishState).label)
    }

    @Test fun theSavedPageAndNewCountBelongToOneEditionAndOneSource() {
        val current = chapter(2).copy(scanlator = "Group A", branch = "Main")
        val fresh = current.copy(id = "new", number = 3f)
        val alternatives = listOf(fresh.copy(id = "ta", language = "ta"), fresh.copy(id = "other", branch = "Other"),
            fresh.copy(id = "group", scanlator = "Group B"), fresh.copy(id = "source", sourceId = "elsewhere"))
        val mixed = book.copy(language = "multi", chapters = listOf(current, fresh) + alternatives)
        val position = MangaProgress(book.id, current.id, page = 5, pageCount = 22)
        val state = MangaLibraryState(books = listOf(mixed), progress = mapOf(book.id to position), newChapters = (alternatives + fresh).map { it.id }.toSet())
        assertEquals("Chapter 2 · p. 6" to "English · 1 new", mangaPosterLines(mixed, state))
        assertEquals("Page 6 of 22 · 16 pages left", mangaProgressDetail(position, text = false))
        assertEquals("English · 2 unread", mangaPosterLines(mixed, state.copy(newChapters = emptySet())).second)
        val done = state.copy(progress = mapOf(book.id to position.copy(page = 21, reachedEnd = true)), readChapters = setOf(current.id))
        assertEquals("Chapter 3" to "English · 1 new", mangaPosterLines(mixed, done))
        val missing = mixed.copy(chapters = alternatives)
        assertEquals(null, mangaContinue(missing, state).chapter)
        assertEquals(0f, mangaChapterFraction(missing, state))
        assertEquals("Saved chapter unavailable", mangaPosterLines(missing, state).first)
    }

    @Test fun textAndUnlabelledChaptersDoNotInventAPageOrLanguage() {
        val novel = chapter(1).copy(language = "", text = true)
        val series = book.copy(language = "multi", chapters = listOf(novel))
        val position = MangaProgress(book.id, novel.id, page = 1, pageCount = 5)
        val state = MangaLibraryState(books = listOf(series), progress = mapOf(book.id to position))
        assertEquals("Chapter 1 · 40% read" to "1 unread", mangaPosterLines(series, state))
        assertEquals("40% read", mangaProgressDetail(position, text = true))
        assertEquals("Page 4 of 5 · 1 page left", mangaProgressDetail(position.copy(page = 3), text = false))
        assertEquals(null, mangaEditionLanguage(series, novel.copy(language = "Fan group")))
        assertEquals("English", mangaEditionLanguage(series, novel.copy(language = "English")))
        assertEquals("English", mangaEditionLanguage(series.copy(language = "en"), novel))
        assertEquals("No chapters yet", mangaPosterLines(series.copy(chapters = emptyList()), state).first)
    }

    @Test fun everythingReadOffersToReadAgainAndALocalComicIsNeverJustRead() {
        val state = MangaLibraryState(books = listOf(book), readChapters = setOf("c1", "c2", "c3"))
        assertEquals("Read again", mangaContinue(book, state).label)
        val local = MangaBook("local", "local", "Evening story", chapters = listOf(MangaChapter("local:chapter", "local", "local", "Read", "")))
        val reading = MangaLibraryState(books = listOf(local), progress = mapOf("local" to MangaProgress("local", "local:chapter", 1, 3)))
        assertEquals("Continue reading", mangaContinue(local, reading).label)
        assertEquals("Refresh chapters", mangaContinue(book.copy(chapters = emptyList()), state).label)
    }

    @Test fun updatesAreTheNewChaptersByDayNewestFirst() {
        val today = LocalDate.of(2026, 11, 4).atStartOfDay(utc).toInstant().toEpochMilli() + 3_600_000
        val yesterday = today - 86_400_000
        val series = book.copy(chapters = listOf(chapter(1, date = yesterday), chapter(2, date = today), chapter(3)))
        val state = MangaLibraryState(books = listOf(series), newChapters = setOf("c1", "c2", "c3"))
        val days = mangaUpdateDays(state, nowMs = today, zone = utc)
        assertEquals(listOf("Today", "Yesterday", "Earlier"), days.map { it.label })
        assertEquals(listOf("c2"), days.first().entries.map { it.chapter.id })
        assertTrue(mangaUpdates(state.copy(newChapters = emptySet())).isEmpty())
    }

    @Test fun historyGroupsTheLastChapterOfEachSeriesByDay() {
        val now = LocalDate.of(2026, 11, 4).atTime(12, 0).toInstant(utc).toEpochMilli()
        val other = MangaBook("other", "src", "Other", chapters = listOf(MangaChapter("o1", "other", "src", "One", "o1", 1f)))
        val state = MangaLibraryState(books = listOf(book, other), progress = mapOf(
            "book" to MangaProgress("book", "c2", 0, 10, updatedAtMs = now - 60_000),
            "other" to MangaProgress("other", "o1", 0, 10, updatedAtMs = now - 3 * 86_400_000L),
            "gone" to MangaProgress("gone", "x", 0, 10, updatedAtMs = now),
        ))
        val days = mangaHistory(state, nowMs = now, zone = utc)
        assertEquals(2, days.size, "a series no longer in the library is left out")
        assertEquals("Today", days[0].label)
        assertEquals("c2", days[0].entries.single().chapter?.id)
        assertTrue(days[1].label != "Today" && days[1].label != "Yesterday", "three days ago is named by its date")
    }

    @Test fun theTapZonesTurnPagesAtTheEdgesAndMirrorForRightToLeft() {
        assertEquals(ReaderTap.PREVIOUS, readerTap(10f, 300f, MangaReaderMode.PAGES_LTR))
        assertEquals(ReaderTap.NEXT, readerTap(290f, 300f, MangaReaderMode.PAGES_LTR))
        assertEquals(ReaderTap.MENU, readerTap(150f, 300f, MangaReaderMode.PAGES_LTR))
        assertEquals(ReaderTap.NEXT, readerTap(10f, 300f, MangaReaderMode.PAGES_RTL))
        assertEquals(ReaderTap.PREVIOUS, readerTap(290f, 300f, MangaReaderMode.PAGES_RTL))
        assertEquals(ReaderTap.MENU, readerTap(10f, 300f, MangaReaderMode.WEBTOON), "a webtoon scrolls; a tap only shows the chrome")
        assertEquals(ReaderTap.MENU, readerTap(10f, 0f, MangaReaderMode.PAGES_LTR))
    }

    @Test fun libraryLinesBadgesAndLabels() {
        val state = MangaLibraryState(books = listOf(book), readChapters = setOf("c1"), newChapters = setOf("c3"))
        assertEquals("2 unread, 1 new", mangaLibraryLine(book, state))
        assertEquals("Caught up", mangaLibraryLine(book, state.copy(readChapters = setOf("c1", "c2", "c3"))))
        assertEquals(null, mangaLibraryLine(book.copy(chapters = emptyList()), state))
        assertEquals("ES", titleInitials("  Evening   story time"))
        assertEquals("chapter 4.5", chapterName(chapter(4).copy(number = 4.5f)))
        assertEquals("Right to left", readerModeLabel(MangaReaderMode.PAGES_RTL))
    }

    @Test fun chapterLinesShowThePositionOnlyWhileTheChapterIsUnread() {
        val progress = MangaProgress("book", "c2", 4, 12)
        assertEquals("Page 5 of 12, en", chapterSubtitle(chapter(2), progress, read = false, zone = utc))
        assertEquals("en", chapterSubtitle(chapter(2), progress, read = true, zone = utc))
        assertEquals("en", chapterSubtitle(chapter(1), progress, read = false, zone = utc))
    }

    @Test fun tabsMapEveryChannelValueOntoTheirMode() {
        assertEquals(listOf("Home", "Updates", "Sources", "Library"), MangaTabs.bar)
        assertEquals(listOf("Home", "Browse", "Shelves", "Notes"), BookTabs.bar)
        assertEquals(MangaTabs.SOURCES, MangaTabs.of("Discover"))
        assertEquals(MangaTabs.SOURCES, MangaTabs.of("Browse"))
        assertEquals(MangaTabs.HOME, MangaTabs.of("Notes"))
        assertEquals(BookTabs.NOTES, BookTabs.of("Bookmarks"))
        assertEquals(BookTabs.SHELVES, BookTabs.of("Library"))
        assertEquals(BookTabs.HOME, BookTabs.of("Updates"))
        assertEquals(BookTabs.BROWSE, BookTabs.of("Discover"))
        assertEquals("just now", agoLabel(1_000, 30_000))
        assertEquals("2 h ago", agoLabel(0, 2 * 3_600_000L + 5))
        assertEquals("3 days ago", agoLabel(0, 3 * 86_400_000L))
    }
}
