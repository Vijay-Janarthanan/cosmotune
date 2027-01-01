package com.cosmotune.reading.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class RecordingAlternativesTest {
    @get:Rule val temporary = TemporaryFolder()
    private val first = ReadingAudiobook("archiveaudio:first", "Moon Stories Book 2 (Narrated by Ray Green)",
        author = "A. Writer", source = ReadingAudioSource.ARCHIVE, remoteId = "first",
        tracks = listOf(ReadingAudioTrack("https://archive.org/download/first/part.mp3", durationMs = 36_000_000)))

    @Test fun creditSuffixesDoNotDiscardVolumesOrIgnoreConflictingAuthors() {
        assertEquals("Moon Stories Book 2", RecordingMatch.title(first))
        assertTrue(RecordingMatch.sameBook(first, first.copy(title = "Moon Stories Book 2 ( Read By Pat Red)", author = "Writer, A.")))
        assertTrue(RecordingMatch.sameBook(first, first.copy(title = "Moon Stories Book 2 (Version 3)")))
        assertFalse(RecordingMatch.sameBook(first, first.copy(title = "Moon Stories Book 3 ( Read By Pat Red)")))
        assertFalse(RecordingMatch.sameBook(first, first.copy(title = "Moon Stories Book 2 Part 1 Audiobook")))
        assertFalse(RecordingMatch.sameBook(first, first.copy(author = "Another Writer")))
        assertFalse(RecordingMatch.sameBook(first, first.copy(title = "Book 2 Moon Stories")))
    }

    @Test fun fullTitleLookupRechecksAccessAndEachRecordingKeepsItsOwnPlaceAfterRestart() = runBlocking<Unit> {
        var restricted = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            check(req.url.host == "archive.org" && req.header("Authorization") == null)
            val body = if (req.url.encodedPath == "/advancedsearch.php") {
                val query = req.url.queryParameter("q").orEmpty()
                check("opensource_audio" in query && "Moon Stories Book 2" in query && "Ray Green" !in query)
                val docs = listOf("first", "second", "wrong", "short", "part").joinToString { id ->
                    """{"identifier":"$id","title":"Moon Stories Book 2 Unabridged","collection":["opensource_audio"]}"""
                }
                """{"response":{"docs":[$docs]}}"""
            } else {
                check(req.url.encodedPath.startsWith("/metadata/"))
                val id = req.url.pathSegments.last()
                val author = if (id == "wrong") "X. Writer" else "A. Writer"
                val length = if (id == "short") "30" else "36000"
                val title = if (id == "part") "Moon Stories Book 2 Part 1 Unabridged" else "Moon Stories Book 2 ( Read By Pat Red)"
                """{"metadata":{"identifier":"$id","mediatype":"audio","collection":["opensource_audio"],
                    "access-restricted-item":$restricted,"title":"$title","creator":"$author"},
                    "files":[{"name":"part.mp3","source":"original","format":"VBR MP3","length":"$length","size":"500000000"}]}"""
            }
            Response.Builder().protocol(Protocol.HTTP_1_1).request(req).code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val root = temporary.newFolder()
        val repo = ReadingRepository(root, client = client)
        repo.audio.addRecording(first)
        repo.audio.savePosition(first.id, 16_000_000)
        val other = repo.audio.alternatives(first).single()
        assertEquals("second", other.remoteId)
        assertEquals(1, repo.state.value.audiobooks.size)
        restricted = true
        assertFails { repo.audio.addRecording(other) }
        restricted = false
        assertEquals(0L, repo.audio.addRecording(other).positionMs)
        repo.audio.savePosition(other.id, 1_200_000)
        val reopened = ReadingRepository(root, client = client)
        assertEquals(16_000_000L, reopened.audio.addRecording(first).positionMs)
        assertEquals(1_200_000L, reopened.audio.addRecording(other).positionMs)
        assertEquals(2, reopened.state.value.audiobooks.size)
    }

    @Test fun noLookupOfDeviceOrPrivateServerTitles() = runBlocking<Unit> {
        val client = OkHttpClient.Builder().addInterceptor { error("Unexpected catalogue query") }.build()
        val repo = ReadingRepository(temporary.newFolder(), client = client)
        assertTrue(repo.audio.alternatives(first.copy(source = ReadingAudioSource.DEVICE)).isEmpty())
        assertTrue(repo.audio.alternatives(first.copy(source = ReadingAudioSource.AUDIOBOOKSHELF)).isEmpty())
    }
}
