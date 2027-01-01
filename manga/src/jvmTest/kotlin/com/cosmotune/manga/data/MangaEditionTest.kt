package com.cosmotune.manga.data

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class MangaEditionTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun chapter(source: String, number: Int, language: String = "en", group: String = "A", volume: Int = 1) =
        MangaChapter("$source:$language:$group:$volume:$number", "$source:atlas", source, "Chapter $number", "/$number",
            number.toFloat(), language, volume = volume, scanlator = group)
    private fun atlas(source: String, parts: List<MangaChapter>) = MangaBook("$source:atlas", source, "Atlas", chapters = parts)

    @Test fun withdrawnChapterIsRecoveredAfterSyncAndOnlySelectedTranslationReceivesMarks() = runBlocking<Unit> {
        val root = temporary.newFolder()
        val store = MangaStore(root)
        val old = atlas("a", listOf(chapter("a", 1), chapter("a", 2), chapter("a", 3), chapter("a", 3, "ta")))
        store.save(old)
        store.progress(MangaProgress(old.id, old.chapters[1].id, 7, 20, pageOffsetPx = 230))
        store.markRead(old.chapters[0], true)
        store.markRead(old.chapters.last(), true)
        store.update { it.copy(bookmarks = setOf(old.chapters[0].id), collections = listOf(MangaCollection("books", "Series", setOf(old.id)))) }
        val reduced = old.copy(chapters = old.chapters - old.chapters[1])
        store.refreshed(reduced)
        val hint = assertNotNull(reduced.savedHint(store.state.value))
        assertEquals(2f, reduced.firstGap(hint.translation)?.number)
        val synced = SyncMangaLibrary.apply(MangaLibraryState(), SyncMangaLibrary.snapshot(store.state.value), emptySet())
        assertEquals(hint, synced.books.single().savedHint(synced))

        val target = atlas("b", listOf(chapter("b", 1, "ta"), chapter("b", 1), chapter("b", 1, group = "B"),
            chapter("b", 2, volume = 2), chapter("b", 2), chapter("b", 3)))
        val plan = store.state.value.planEdition(reduced, target, hint.translation, hint)
        assertEquals(target.chapters[4], plan.chapter)
        assertEquals(setOf(target.chapters[1].id), plan.read)
        assertEquals(plan.read, plan.bookmarked)
        assertEquals(7, plan.place?.page)
        val repository = MangaRepository(store)
        assertFailsWith<IllegalStateException> { repository.switchEdition(plan) }
        assertEquals(listOf(reduced), store.state.value.books, "an unavailable provider must leave the source untouched")
        val files = (0..4).map { n ->
            val file = File(root, "cache/network/$n.image")
            ImageIO.write(BufferedImage(8, 12, BufferedImage.TYPE_INT_RGB), "png", file)
            MangaPage("page$n", localFile = file.path)
        }
        store.update { it.copy(downloads = mapOf(target.chapters[4].id to files)) }
        val opening = File(requireNotNull(files.last().localFile))
        val image = opening.readBytes()
        opening.writeText("not an image")
        assertFailsWith<IllegalStateException> { repository.switchEdition(plan) }
        assertEquals(listOf(reduced), store.state.value.books)
        opening.writeBytes(image)
        repository.switchEdition(plan)
        val after = MangaStore(root).state.value
        assertEquals(setOf(old.id, target.id), after.books.map { it.id }.toSet())
        assertEquals(7, after.progress.getValue(old.id).page)
        assertEquals(4, after.progress.getValue(target.id).page)
        assertEquals(5, after.progress.getValue(target.id).pageCount)
        assertEquals(0, after.progress.getValue(target.id).pageOffsetPx)
        assertEquals(setOf(old.id, target.id), after.collections.single().bookIds)
        assertEquals(setOf(old.chapters[0].id, old.chapters.last().id, target.chapters[1].id), after.readChapters)
        assertTrue(target.chapters[1].id in after.bookmarks)
        assertEquals(files, after.downloads[target.chapters[4].id])
    }

    @Test fun ambiguousNumbersNeverGuessAndTranslationsRetainIndependentPositionsAcrossDevices() = runBlocking<Unit> {
        val store = MangaStore(temporary.newFolder())
        val english = chapter("a", 1)
        val tamil = chapter("a", 1, "ta")
        val book = atlas("a", listOf(english, tamil))
        store.save(book)
        store.progress(MangaProgress(book.id, english.id, 3, 10))
        store.progress(MangaProgress(book.id, tamil.id, 5, 12))
        val state = store.state.value
        assertEquals(3, state.placeFor(english)?.page)
        assertEquals(5, state.placeFor(tamil)?.page)
        val tablet = SyncMangaLibrary.apply(MangaLibraryState(), SyncMangaLibrary.snapshot(state), emptySet())
        assertEquals(3, tablet.placeFor(english)?.page)
        assertEquals(5, tablet.placeFor(tamil)?.page)
        assertEquals(3, state.planEdition(book, book, english.translation).place?.page)
        val duplicate = chapter("b", 1)
        val target = atlas("b", listOf(duplicate, duplicate.copy(id = "second-upload")))
        assertNull(state.planEdition(book, target, english.translation).chapter)
        assertEquals(listOf(book to tamil), mangaNewToDownload(state, setOf(english.id, tamil.id)))
    }

    @Test fun sameEditionRefreshKeepsTheExactUnnumberedChapterAndItsMarks() {
        val first = chapter("a", 1, volume = 0).copy(title = "Special", number = -1f)
        val last = first.copy(id = "a:last", url = "/last")
        val book = atlas("a", listOf(first, last))
        val updated = last.copy(url = "/updated")
        val refreshed = book.copy(chapters = listOf(updated, first))
        val state = MangaLibraryState(readChapters = setOf(first.id), bookmarks = setOf(last.id))
            .withPlace(MangaProgress(book.id, first.id, 3, 9, chapter = first.hint()))
        val plan = state.planEdition(book, refreshed, last.translation, last.hint())
        assertEquals(updated, plan.chapter)
        assertNull(plan.place, "a different chapter with the same title has its own page")
        assertEquals(setOf(first.id), plan.read)
        assertEquals(setOf(last.id), plan.bookmarked)
        fun resolve(vararg chapters: MangaChapter) =
            state.planEdition(book, book.copy(chapters = chapters.toList()), last.translation, last.hint()).chapter
        assertNull(resolve(first), "a withdrawn ID cannot fall back to its namesake")
        assertNull(resolve(last, updated), "the ID must be unique")
        assertNull(resolve(last.copy(sourceId = "other")))
        assertNull(resolve(last.copy(bookId = "other")))
        assertNull(resolve(last.copy(scanlator = "B")))
    }

    @Test fun sameIdInAnotherSeriesOrTranslationDoesNotDisambiguateMatchingTitles() {
        val chapter = chapter("a", 1, volume = 0).copy(title = "Special", number = -1f)
        val book = atlas("a", listOf(chapter))
        val state = MangaLibraryState()
        for (other in listOf(chapter.copy(bookId = "b:atlas", sourceId = "b"), chapter.copy(scanlator = "B"))) {
            val target = MangaBook(other.bookId, other.sourceId, "Atlas", chapters = listOf(other, other.copy(id = "second")))
            assertNull(state.planEdition(book, target, other.translation, chapter.hint()).chapter)
        }
    }

    @Test fun legacyProgressSurvivesFirstRefreshAndAnUnknownPlaceIsNeverGuessed() = runBlocking<Unit> {
        val store = MangaStore(temporary.newFolder())
        val book = atlas("a", listOf(chapter("a", 2)))
        val removed = book.copy(chapters = emptyList())
        val other = atlas("b", listOf(chapter("b", 1), chapter("b", 2)))
        val saved = MangaProgress(book.id, book.chapters.single().id, 4, 13)
        store.update { it.copy(books = listOf(book), progress = mapOf(book.id to saved)) }
        val edition = other.chapters.last().translation
        assertNull(store.state.value.planEdition(removed, other, edition).chapter)
        store.refreshed(removed)
        val plan = store.state.value.planEdition(removed, other, edition)
        assertEquals(other.chapters.last(), plan.chapter)
        assertEquals(4, plan.place?.page)
    }

    @Test fun incompleteDownloadCanBeRepairedThenOpenedAfterSourceRemovesIt() = runBlocking<Unit> {
        MockWebServer().use { server ->
            val store = MangaStore(temporary.newFolder())
            val chapter = chapter("net", 1)
            val book = atlas("net", listOf(chapter))
            store.save(book)
            store.source(MangaSourceConfig("net", "mihon", "Test source"))
            val repository = MangaRepository(store) { config, _ -> object : MangaSource {
                override val config = config
                override suspend fun browse(query: String, offset: Int) = MangaBrowsePage(emptyList(), null)
                override suspend fun details(book: MangaBook) = book.copy(chapters = emptyList())
                override suspend fun pages(chapter: MangaChapter) = listOf(MangaPage("one", server.url("/page").toString()))
            } }
            repeat(2) { server.enqueue(MockResponse().setBody("page data").setHeader("Content-Type", "image/png")) }
            repository.download(chapter) { _, _ -> }
            val file = File(requireNotNull(repository.pages(chapter).single().localFile))
            file.writeText("part")
            repository.checkDownloads()
            assertTrue(chapter.id in store.state.value.incompleteDownloads)
            assertFalse(chapter.id in store.state.value.downloads)
            repository.download(chapter) { _, _ -> }
            assertTrue(store.state.value.incompleteDownloads.isEmpty())
            assertEquals(listOf(chapter), repository.chapters(book).chapters)
            store.update { it.copy(sources = emptyList()) }
            val restored = MangaRepository(MangaStore(store.root))
            val kept = restored.pages(chapter).single()
            assertEquals("page data", restored.pageFile(kept, "net").readText())
            assertEquals(2, server.requestCount)
            assertTrue(file.delete())
            restored.checkDownloads()
            assertTrue(chapter.id in restored.store.state.value.incompleteDownloads)
        }
    }
}
