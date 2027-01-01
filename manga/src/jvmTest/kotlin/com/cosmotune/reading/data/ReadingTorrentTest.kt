package com.cosmotune.reading.data

import com.cosmotune.watch.TorrentJob
import com.cosmotune.watch.WatchDownload
import com.cosmotune.watch.WatchDownloads
import com.cosmotune.watch.model.WatchKey
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.*

class ReadingTorrentTest {
    @get:Rule val temporary = TemporaryFolder()
    private val hash = "ab".repeat(20)

    private fun shelf(vararg paths: String, status: WatchDownload.Status = WatchDownload.Status.DONE): WatchDownloads {
        val item = WatchDownload("download", WatchKey.item("torrent", "$hash:0"), "Stories", fileName = "book",
            status = status, torrent = TorrentJob(hash, paths.indices.toList(), paths.toList()))
        File(temporary.root, "downloads.json").writeText(Json.encodeToString(listOf(item)))
        return WatchDownloads(temporary.root, OkHttpClient())
    }

    private fun file(path: String) = File(temporary.root, path).apply {
        parentFile.mkdirs()
        writeBytes(byteArrayOf(1, 2, 3))
    }

    @Test fun importsOnlyCompletedSelectedBookFilesAndKeepsChapterOrder() {
        val paths = arrayOf("Part 10.mp3", "Part 2.mp3", "Cover.jpg", "Novel.epub", "Trailer.mp4")
        paths.forEach { file("book/Stories/$it") }
        file("book/Stories/Not selected.pdf")
        val saved = shelf(*paths)
        assertEquals(listOf("Novel.epub"), saved.readingTransfers(audio = false).map { it.name })
        val book = saved.readingTransfers(audio = true).single()
        assertEquals(listOf("Part 2.mp3", "Part 10.mp3"), book.files.map { it.name })
        assertEquals("Stories", book.name)
        assertTrue(shelf(*paths, status = WatchDownload.Status.PAUSED).readingTransfers(audio = false).isEmpty())
    }

    @Test fun keepsSeparateBooksInAPackAndHidesBrokenTrackLists() {
        file("book/First/1.mp3")
        file("book/Second/1.mp3")
        file("book/Third.m4b")
        file("book/Fourth.m4b")
        val items = shelf("First/1.mp3", "First/2.mp3", "Second/1.mp3", "Third.m4b", "Fourth.m4b")
            .readingTransfers(audio = true)
        assertEquals(setOf("Second", "Third.m4b", "Fourth.m4b"), items.map { it.name }.toSet())
    }

    @Test fun overlappingSelectionsForOneBookOfferEachFinishedChapterOnce() {
        val names = listOf("Chapter 1.mp3", "Chapter 2.mp3", "Chapter 10.mp3")
        names.forEach { file("book/$it") }
        fun selection(id: String, vararg indexes: Int) =
            WatchDownload(id, WatchKey.item("torrent", "$hash:0"), "Stories", fileName = "book",
                status = WatchDownload.Status.DONE,
                torrent = TorrentJob(hash, indexes.toList(), indexes.map(names::get)))
        val jobs = listOf(selection("second", 0, 2), selection("first", 0, 1))
        File(temporary.root, "downloads.json").writeText(Json.encodeToString(jobs))
        val items = WatchDownloads(temporary.root, OkHttpClient()).readingTransfers(audio = true)
        assertEquals(names, items.single().files.map { it.name })
    }

    @Test fun addingNewChaptersKeepsTheBookAndListeningPosition() = kotlinx.coroutines.runBlocking {
        val parts = (1..3).map { file("book/Chapter $it.mp3") }
        val reader = ReadingRepository(temporary.newFolder())
        suspend fun add(count: Int) = reader.audio.addFromDevice("Stories", ReadingTransfer("Stories", parts.take(count)).audioFiles())
        val first = add(2)
        reader.audio.savePosition(first.id, 1_200L)
        val updated = add(3)
        assertEquals(first.id, updated.id)
        assertEquals(1_200L, updated.positionMs)
        assertEquals(parts.map { it.absolutePath }, updated.tracks.map { it.url })
        add(2)
        assertEquals(updated, reader.state.value.audiobooks.single())
    }

    @Test fun skipsUnselectedFilesOutsideTheJobAndIncompleteOrSampleBooks() {
        file("book/Novel.pdf")
        file("book/Preview.epub")
        file("book/Book - sample.mp3")
        file("book/zero.pdf").writeBytes(byteArrayOf())
        val other = file("book-other/unrelated.epub")
        val saved = shelf("../book-other/unrelated.epub", other.path, "zero.pdf", "Preview.epub", "Missing.pdf", "Book - sample.mp3", "Novel.pdf")
        assertEquals(listOf("Novel.pdf"), saved.readingTransfers(audio = false).map { it.name })
        assertTrue(saved.readingTransfers(audio = true).isEmpty())
    }
}
