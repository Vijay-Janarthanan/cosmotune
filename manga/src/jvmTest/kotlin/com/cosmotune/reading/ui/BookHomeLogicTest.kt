package com.cosmotune.reading.ui

import com.cosmotune.reading.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BookHomeLogicTest {
    @Test fun browseEditionsReturnsToTheSourceAndSearchNeverLeavesAReaderAboveIt() {
        val first = ReadingPublication("a", "கதை & books / 2?#", sourceId = "openlibrary")
        val navigation = ReadNavigation("Home")
        navigation.publication = first
        navigation.openEdition(first.copy(id = "b"))
        navigation.openRecording("recording")
        assertTrue(navigation.back())
        assertEquals("b", navigation.publication?.id)
        assertTrue(navigation.back())
        assertEquals(first, navigation.publication)
        navigation.openEdition(first.copy(id = "c"))
        navigation.tapSearch()
        assertTrue(navigation.search)
        assertEquals(null, navigation.publication)
        navigation.select("Home")
        assertTrue(navigation.atRoot)
        val url = java.net.URI(librarySearchLink(first.title))
        assertEquals("libbyapp.com", url.host)
        assertEquals(null, url.query)
        assertEquals(null, url.fragment)
        assertEquals(5, url.rawPath.removePrefix("/").split('/').size)
        assertTrue(url.path.contains(first.title))
    }
    @get:Rule val temporary = TemporaryFolder()
    private val book = ReadingBook("first", "Stories", format = ReadingFormat.EPUB, filePath = "stories.epub")
    private val here = ReadingLocator("part-2.xhtml#start", 0.1)
    private val highlight = ReadingHighlight("a", book.id, "part-2.xhtml", 1, 4, "sky", chapter = "The sky", createdAtMs = 2)
    private val bookmark = ReadingBookmark("b", book.id, "Return here", here.copy(resourceHref = "part-2.xhtml#end"), createdAtMs = 1)

    @Test fun notesMatchTheBookAndResourceEvenWithDifferentFragments() {
        val state = ReadingState(books = listOf(book, book.copy(id = "second")), progress = mapOf(book.id to ReadingProgress(book.id, here)),
            highlights = listOf(highlight, highlight.copy(id = "elsewhere", bookId = "second"), highlight.copy(id = "other", href = "part-1.xhtml")),
            bookmarks = listOf(bookmark, bookmark.copy(id = "wrong", bookId = "second"), bookmark.copy(id = "another", locator = ReadingLocator("part-3.xhtml"))))
        val notes = state.chapterNotes(book)
        assertEquals("The sky", notes.place)
        assertEquals("2 notes", notes.count)
        assertEquals(listOf("highlight:a", "mark:b"), notes.items.map { it.key })
        assertFalse(notes.bookWide)
    }

    @Test fun savedEpubTitlesAndWholeBookProgressSurviveRestartWithoutChangingTheLocator() = runBlocking<Unit> {
        val repository = ReadingRepository(temporary.newFolder())
        repository.store.update { it.copy(books = listOf(book)) }
        repository.saveLocator(book.id, here, "The coast", 0.39)
        val state = ReadingRepository(repository.root).state.value
        assertEquals(here, state.progress.getValue(book.id).locator)
        assertEquals("The coast", state.chapterNotes(book).place)
        assertEquals(.39f, state.fraction(book))
        assertEquals("0 notes", state.chapterNotes(book).count)
    }

    @Test fun unnamedLocationsUsePercentageAndPdfNotesMatchOnlyTheSavedPage() {
        val saved = ReadingProgress(book.id, ReadingLocator(progression = 0.42))
        val state = ReadingState(books = listOf(book), progress = mapOf(book.id to saved), highlights = listOf(highlight))
        assertEquals("42% read", state.chapterNotes(book).place)
        assertTrue(state.chapterNotes(book).bookWide)
        val pdf = book.copy(format = ReadingFormat.PDF)
        val page = ReadingLocator(page = 4)
        val reading = state.copy(books = listOf(pdf), progress = mapOf(book.id to saved.copy(locator = page)),
            bookmarks = listOf(bookmark.copy(locator = page), bookmark.copy(id = "other", locator = page.copy(page = 5))))
        assertEquals("Page 5", reading.chapterNotes(pdf).place)
        assertEquals(listOf("mark:b"), reading.chapterNotes(pdf).items.map { it.key })
    }

    @Test fun accessUsesTheOfferedLinkAndOnlyAnExactSourceMatchHidesASavedListing() {
        fun offer(kind: ReadingLinkKind, type: String = "application/epub+zip") = ReadingPublication("entry", book.title,
            links = listOf(ReadingLink("View", "https://example.org/edition", type, kind = kind)))
        assertEquals("Full text", offer(ReadingLinkKind.ACQUIRE).accessLabel())
        assertEquals("Sample", offer(ReadingLinkKind.SAMPLE).accessLabel())
        assertEquals("Library loan", offer(ReadingLinkKind.BORROW).accessLabel())
        assertEquals("Protected", offer(ReadingLinkKind.ACQUIRE, "application/vnd.adobe.adept+xml").accessLabel())
        val listing = offer(ReadingLinkKind.DETAILS)
        assertEquals("Catalogue", listing.accessLabel())
        val state = ReadingState(books = listOf(book), saved = listOf(listing))
        assertEquals(listOf(listing), state.savedForShelf())
        assertTrue(state.copy(books = listOf(book.copy(sourceUrl = listing.links.single().url))).savedForShelf().isEmpty())
    }

    @Test fun aCommunitySearchShowsScanEvidenceAndKeepsPartlyDownloadedCollections() {
        val one = ReadingLink("One", "https://archive.org/download/stories/1.epub", "application/epub+zip", kind = ReadingLinkKind.ACQUIRE)
        val two = one.copy(title = "Two", url = "https://archive.org/download/stories/2.epub")
        val listing = ReadingPublication("archivecommunity:stories", "Stories", listOf("A. Writer"), sourceId = "archivecommunity",
            scanImages = 4, links = listOf(one, two))
        assertEquals("Check edition", listing.accessLabel())
        assertEquals("A. Writer · 4 scan images", listing.editionLine())
        val local = book.copy(acquisition = ReadingAcquisition(listing.sourceId, listing.id, one.url))
        val state = ReadingState(books = listOf(local), saved = listOf(listing))
        assertEquals(local, state.ownedEdition(listing, one))
        assertEquals(null, state.ownedEdition(listing, two))
        assertEquals(null, state.ownedEdition(listing.copy(id = "archivecommunity:other"), one))
        assertEquals(listOf(listing), state.savedForShelf())
        val other = local.copy(id = "other", acquisition = ReadingAcquisition(listing.sourceId, listing.id, two.url))
        assertTrue(state.copy(books = listOf(local, other)).savedForShelf().isEmpty())
    }
}
