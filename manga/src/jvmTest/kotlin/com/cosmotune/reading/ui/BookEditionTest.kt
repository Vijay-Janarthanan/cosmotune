package com.cosmotune.reading.ui

import com.cosmotune.reading.data.*
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class BookEditionTest {
    @get:Rule val temporary = TemporaryFolder()
    private val original = "CHAPTER I\n\nThe white sail.\n\nA bell.\n\nThe missing line.\n"

    @Test fun missingOriginalCopiesOnlyUniqueQuotesAndLinkedBookmarksAndReopensAtThatPassage() = runBlocking<Unit> {
        val root = temporary.newFolder()
        val repo = ReadingRepository(root)
        val first = repo.importFile("Story.txt") { original.byteInputStream() }
        val second = repo.importFile("Revised.txt") {
            "CHAPTER I\n\nA bell.\n\nCHAPTER II\n\nA bell. 🌊 The white sail.\n".byteInputStream()
        }
        val mark = repo.saveHighlight(first.id, "a", 0, 14, "The white sail", ReadingMarkStyle.PINK, 0.5, note = "Here")
        repo.saveHighlight(first.id, "a", 20, 26, "A bell", ReadingMarkStyle.BLUE, 0.6)
        repo.saveHighlight(first.id, "a", 40, 56, "The missing line", ReadingMarkStyle.GREEN, 0.7)
        repo.saveBookmark(first.id, "Sail", mark.locator())
        repo.saveBookmark(first.id, "Other", ReadingLocator("b", 0.7))
        repo.saveLocator(first.id, mark.locator())
        assertTrue(File(first.filePath).delete())
        assertFailsWith<IllegalArgumentException> { repo.openDocument(first.id) }
        val plan = repo.reviewEdition(first, second)
        assertEquals(2, plan.count)
        assertEquals(3, plan.unmatched)
        assertTrue(repo.state.value.opened.isEmpty())
        val copy = plan.highlights.getValue(mark)
        val doc = repo.inspectDocument(second.id) as ReadingDocument.Epub
        val text = ReadingEpubContent(doc, "https://publication.invalid/").chapterText(doc.spine[copy.section])
        assertEquals(1, copy.section)
        assertEquals(mark.text, text.substring(copy.start, copy.end))
        repo.copyEdition(plan)
        val restored = ReadingRepository(root).state.value
        assertTrue(mark in restored.highlights)
        assertEquals("Here", restored.highlights.single { it.bookId == second.id }.note)
        assertEquals(copy.locator(), restored.progress.getValue(second.id).locator)
        assertEquals(copy.locator(), restored.bookmarks.single { it.bookId == second.id }.locator)
        assertEquals(mark.locator(), restored.progress.getValue(first.id).locator)
        assertEquals(0, repo.reviewEdition(first, second).count)
        val recovered = repo.importFile("Moved.txt") { original.byteInputStream() }
        assertEquals(first.id, recovered.id)
        assertEquals(first.title, recovered.title)
        assertIs<ReadingDocument.Epub>(repo.openDocument(first.id))
        assertEquals(2, repo.state.value.books.size)
    }

    @Test fun changesAfterPreviewNeverOverwriteNewNotesOrASeparatePlace() = runBlocking<Unit> {
        val repo = ReadingRepository(temporary.newFolder())
        val first = repo.importFile("Story.txt") { original.byteInputStream() }
        val next = repo.importFile("Edited.txt") { (original + "\nCHAPTER II\n\nOne more.").byteInputStream() }
        val href = (repo.inspectDocument(first.id) as ReadingDocument.Epub).spine.first().href
        val mark = repo.saveHighlight(first.id, href, 0, 14, "The white sail", ReadingMarkStyle.GREEN, .1)
        repo.saveBookmark(first.id, "One", ReadingLocator(href, .2))
        repo.saveLocator(first.id, mark.locator())
        repo.saveLocator(next.id, ReadingLocator(href, .9))
        val plan = repo.reviewEdition(first, next)
        assertEquals(1, plan.bookmarks.size)
        assertNull(plan.place)
        val copy = plan.highlights.getValue(mark)
        repo.saveHighlight(next.id, copy.href, copy.start, copy.end, copy.text, ReadingMarkStyle.BLUE, .3, note = "Other note")
        assertFailsWith<IllegalStateException> { repo.copyEdition(plan) }
        assertEquals(.9, repo.state.value.progress.getValue(next.id).locator.progression)
        assertEquals("Other note", repo.state.value.highlights.single { it.bookId == next.id }.note)
        assertEquals(1, repo.state.value.bookmarks.size)
    }

    @Test fun recoveringANoteKeepsTheOtherEditionsExistingPositionAcrossReopen() = runBlocking<Unit> {
        val repo = ReadingRepository(temporary.newFolder())
        val first = repo.importFile("Story.txt") { original.byteInputStream() }
        val next = repo.importFile("Story.txt") { (original + "\nCHAPTER II\n\nOne more.").byteInputStream() }
        val href = (repo.inspectDocument(first.id) as ReadingDocument.Epub).spine.first().href
        val mark = repo.saveHighlight(first.id, href, 0, 14, "The white sail", ReadingMarkStyle.BLUE, .1)
        repo.saveBookmark(first.id, "The sail", mark.locator())
        repo.saveLocator(first.id, mark.locator())
        val secondChapter = (repo.inspectDocument(next.id) as ReadingDocument.Epub).spine.last().href
        val independent = ReadingLocator(secondChapter, .8)
        repo.saveLocator(next.id, independent, "Second", .94)
        val plan = repo.reviewEdition(first, next)
        assertEquals(2, plan.count)
        repo.copyEdition(plan)
        assertNull(plan.destination(mark.locator(), repo.state.value))
        val restored = ReadingRepository(repo.root)
        for (id in listOf(next.id, first.id, next.id)) assertEquals(id, restored.openDocument(id).book.id)
        val state = restored.state.value
        assertEquals(mark.locator(), state.progress.getValue(first.id).locator)
        assertEquals(independent, state.progress.getValue(next.id).locator)
        assertEquals(.94, state.progress.getValue(next.id).overall)
        val copied = state.bookmarks.single { it.bookId == next.id }
        assertNotEquals(mark.id, copied.locator.highlightId)
        assertEquals(plan.highlights.getValue(mark).id, copied.locator.highlightId)
    }
}
