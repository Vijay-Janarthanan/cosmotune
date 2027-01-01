package com.cosmotune.reading.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class CommunityAudioTest {
    @get:Rule val temporary = TemporaryFolder()
    private val track = """{"name":"Moon Stories.mp3","source":"original","format":"VBR MP3","length":"5:35:32","size":"82410022"}"""
    private var recordFiles = track
    private var restricted = false
    private var earlierVolumes = ""
    private val requests = java.util.concurrent.CopyOnWriteArrayList<String>()

    private fun reader(): ReadingRepository {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            check(req.url.host == "archive.org" && req.header("Authorization") == null)
            requests.add(req.url.encodedPath)
            val body = when {
                req.url.encodedPath.startsWith("/metadata/volume") -> """{"metadata":{"private":true}}"""
                req.url.encodedPath == "/metadata/full" ->
                    """{"metadata":{"identifier":"full","mediatype":"audio","title":"Moon Stories Unabridged",
                       "collection":["opensource_audio"],"access-restricted-item":$restricted},"files":[$recordFiles]}"""
                req.url.queryParameter("q").orEmpty().contains("opensource_audio") ->
                    """{"response":{"docs":[
                    {"identifier":"score","title":"Moon Stories Soundtrack","subject":["music"]},
                    {"identifier":"podcast","title":"Moon Stories Audiobook Review"},
                    {"identifier":"other","title":"Other stories unabridged"},
                    $earlierVolumes
                    {"identifier":"full","title":"Moon Stories Unabridged","collection":["opensource_audio"]}
                    ]}}"""
                req.url.encodedPath == "/advancedsearch.php" -> """{"response":{"docs":[]}}"""
                else -> error("Unrequested media or unrelated record")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody()).build()
        }.build()
        return ReadingRepository(temporary.newFolder(), client = client)
    }

    @Test fun listenOffersAnIdentifiedRecordingWithDurationAndOnlyAddsItOnRequest() = runBlocking {
        val repo = reader()
        val found = repo.audio.recordings("Moon Stories").single()
        assertEquals("Internet Archive", found.source.label)
        assertEquals(20_132_000L, found.durationMs)
        assertTrue(repo.state.value.audiobooks.isEmpty())
        val added = repo.audio.addRecording(found)
        assertEquals("https://archive.org/download/full/Moon%20Stories.mp3", added.tracks.single().url)
        assertEquals(added, repo.state.value.audiobooks.single())
        assertFalse(requests.any { it.startsWith("/download/") })
        restricted = true
        assertFails { repo.audio.ready(added) }
        Unit
    }

    @Test fun listenRejectsSamplesPrivateTracksMissingLengthsAndMixedBooks() = runBlocking {
        val repo = reader()
        for (files in listOf(track.replace("Stories.mp3", "Stories-sample.mp3"),
            track.replace("5:35:32", "0"), track.replace(""""source"""", """"private":true,"source""""),
            track + "," + track.replace("Moon Stories.mp3", "Other book.mp3"))) {
            recordFiles = files
            assertTrue(repo.audio.recordings("Moon Stories").isEmpty())
        }
        assertTrue(requests.contains("/metadata/full"))
    }

    @Test fun emptyBrowseDoesNotRequestCommunityData() = runBlocking {
        reader().audio.recordings("")
        assertEquals(listOf("/advancedsearch.php"), requests.toList())
    }

    @Test fun aSeriesSearchChecksBeyondTheFirstFourCandidateVolumes() = runBlocking {
        earlierVolumes = (2..8).joinToString("") { n ->
            """{"identifier":"volume$n","title":"Moon Stories Book $n Unabridged","collection":["opensource_audio"]},"""
        }
        assertEquals("full", reader().audio.recordings("Moon Stories").single().remoteId)
        assertFalse(requests.any { it.startsWith("/download/") })
    }
}
