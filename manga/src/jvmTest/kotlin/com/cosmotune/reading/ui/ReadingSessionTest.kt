package com.cosmotune.reading.ui

import com.cosmotune.reading.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class ReadingSessionTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun shortSessionsAreCountedOnceAcrossPauseAndIdle() {
        var now = 0L
        val clock = ReadingClock(180_000L) { now }
        clock.resume()
        now += 45_000
        assertEquals(45_000L, clock.drain(true))
        assertEquals(0L, clock.drain(true))
        now += 9_000
        clock.resume()
        now += 200_000
        assertEquals(180_000L, clock.drain(false))
        clock.speech(true)
        now += 4_000
        assertEquals(4_000L, clock.drain(true))
    }

    @Test fun vocabularyKeepsBothPassagesOfflineWithoutChangingHighlights() = runBlocking {
        val root = temp.newFolder()
        val repo = ReadingRepository(root)
        val books = listOf("one", "two").map { ReadingBook(it, it, format = ReadingFormat.EPUB, filePath = it) }
        val mark = ReadingHighlight("mark", "one", "chapter", 2, 4, "ab")
        repo.store.update { it.copy(books = books, highlights = listOf(mark)) }
        (books + books.first()).forEach { repo.saveWord("தமிழ்", "ta", it.id, ReadingLocator("chapter", textOffset = 50), "Tamil") }
        val reopened = ReadingRepository(root)
        assertEquals(2, reopened.state.value.vocabulary.single().passages.size)
        reopened.clearVocabulary()
        assertEquals(listOf(mark), reopened.state.value.highlights)
        assertTrue(reopened.state.value.vocabulary.isEmpty())
    }
}
