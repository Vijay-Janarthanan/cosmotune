package com.cosmotune.music.desktop

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.cosmotune.music.data.innertube.StreamResolver
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class DesktopAudioFileTransferTest {
    @get:Rule val temporary = TemporaryFolder()
    private class Server(handler: (HttpExchange) -> Unit) : AutoCloseable {
        private val executor = Executors.newCachedThreadPool { Thread(it, "download-fixture").apply { isDaemon = true } }
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            this.executor = this@Server.executor
            createContext("/") { request -> try { handler(request) } finally { request.close() } }; start()
        }
        val url get() = "http://127.0.0.1:${server.address.port}/audio?private-token"
        override fun close() { server.stop(0); executor.shutdownNow() }
    }
    private fun checkpoint(target: File, url: String) {
        File(target.parentFile, target.name + ".part").writeText("abc")
        val hash = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        File(target.parentFile, target.name + ".checkpoint").writeText("""{"urlHash":"$hash","validator":"\"same\""}""")
    }

    @Test fun `verification and a stalled lookup do not prevent a later permitted download`() = runBlocking {
        val payload = ByteArray(32768) { it.toByte() }
        val seen = mutableListOf<String>()
        Server { request ->
            request.sendResponseHeaders(200, payload.size.toLong())
            request.responseBody.use { it.write(payload) }
        }.use { server ->
            val result = DesktopSourceRegistry.firstDownloadOffer(
                listOf("locked", "slow", "available", "unused"), perSourceMs = 150,
            ) { source ->
                seen += source
                when (source) {
                    "locked" -> error("VERIFY_REQUIRED")
                    "slow" -> awaitCancellation()
                    else -> DesktopStream(server.url, sourceId = source)
                }
            }
            assertEquals(listOf("locked", "slow", "available"), seen)
            val saved = DesktopAudioFileTransfer.save(assertNotNull(result).url, emptyMap(),
                temporary.root.resolve("alternative.flac"), "Test")
            assertContentEquals(payload, saved.readBytes())
        }
    }

    @Test fun `cancelling a download during lookup never selects another source`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val attempts = mutableListOf<Int>()
        val job = launch {
            DesktopSourceRegistry.firstDownloadOffer(listOf(1, 2)) { source ->
                attempts += source
                started.complete(Unit)
                awaitCancellation()
            }
        }
        withTimeout(5_000) { started.await() }
        job.cancelAndJoin()
        assertEquals(listOf(1), attempts)
    }
    private fun HttpExchange.reply(code: Int, body: String, etag: String = "\"same\"", range: String? = null) {
        responseHeaders.add("ETag", etag); range?.let { responseHeaders.add("Content-Range", it) }
        sendResponseHeaders(code, body.length.toLong()); responseBody.use { it.write(body.toByteArray()) }
    }

    @Test fun youtubeDownloadsUseTheirOwnFormatAndQualityForTheOriginalRecording() = runBlocking<Unit> {
        for (aac in listOf(false, true)) {
            val stream = DesktopSourceRegistry.youTubeDownload("picked", "STANDARD", aac) { id, ceiling, requireM4a ->
                assertEquals("picked", id)
                assertEquals(128, ceiling)
                assertEquals(aac, requireM4a)
                StreamResolver.Stream("https://example.org/audio?c=IOS", 125, if (aac) "audio/mp4" else "audio/webm")
            }
            assertEquals(if (aac) "m4a" else "webm", stream.format.codec)
            assertEquals(125, stream.format.kbps)
            assertTrue(stream.windowedReads)
            assertTrue(stream.headers.containsKey("User-Agent"))
        }
        assertFailsWith<IllegalStateException> {
            DesktopSourceRegistry.youTubeDownload("picked", "HIGH", true) { _, ceiling, aac ->
                assertEquals(Int.MAX_VALUE, ceiling)
                assertTrue(aac)
                error("No AAC")
            }
        }
    }

    @Test fun boundedRequestsOnlyPublishACompleteFileAndReportTheFullLength() = runBlocking<Unit> {
        val calls = AtomicInteger()
        Server { request ->
            val start = calls.getAndIncrement() * 3
            val end = minOf(start + 2, 6)
            assertEquals("bytes=$start-$end", request.requestHeaders.getFirst("Range"))
            request.reply(206, "abcdefg".substring(start, end + 1), range = "bytes $start-$end/7")
        }.use { server ->
            val target = File(temporary.newFolder(), "song.m4a")
            DesktopAudioFileTransfer.save(server.url, emptyMap(), target, "fixture", windowBytes = 3L) { _, total ->
                assertEquals(7L, total)
            }
            assertEquals("abcdefg", target.readText())
            assertEquals(3, calls.get())
        }
    }

    @Test fun changedLengthsOrRenditionsBetweenWindowsCannotReplaceAnExistingFile() = runBlocking<Unit> {
        for (changedSize in listOf(false, true)) {
            val calls = AtomicInteger()
            Server { request ->
                if (calls.getAndIncrement() == 0) request.reply(206, "abc", range = "bytes 0-2/6")
                else if (changedSize) request.reply(206, "def", range = "bytes 3-5/8")
                else request.reply(206, "def", etag = "\"changed\"", range = "bytes 3-5/6")
            }.use { server ->
                val target = File(temporary.newFolder(), "song.webm").apply { writeText("saved") }
                assertFailsWith<IllegalArgumentException> {
                    DesktopAudioFileTransfer.save(server.url, emptyMap(), target, "fixture", windowBytes = 3L)
                }
                assertEquals("saved", target.readText())
                assertEquals(2, calls.get())
            }
        }
    }

    @Test fun resumeOnlyAppendsTheSameRenditionAtItsExactOffset() = runBlocking<Unit> {
        Server { request ->
            assertEquals("bytes=3-", request.requestHeaders.getFirst("Range"))
            assertEquals("\"same\"", request.requestHeaders.getFirst("If-Range"))
            assertEquals("identity", request.requestHeaders.getFirst("Accept-Encoding"))
            request.reply(206, "def", range = "bytes 3-5/6")
        }.use { server ->
            val target = File(temporary.newFolder(), "song.flac")
            checkpoint(target, server.url)
            DesktopAudioFileTransfer.save(server.url, emptyMap(), target, "fixture")
            assertEquals("abcdef", target.readText())
            assertFalse(File(target.parentFile, target.name + ".checkpoint").exists())
        }
    }

    @Test fun changedValidatorOrWrongOffsetCannotPublishOrDamageAnExistingFile() = runBlocking<Unit> {
        for ((etag, range) in listOf("\"changed\"" to "bytes 3-5/6", "\"same\"" to "bytes 2-4/5")) {
            Server { it.reply(206, "def", etag, range) }.use { server ->
                val target = File(temporary.newFolder(), "song.flac").apply { writeText("completed original") }
                checkpoint(target, server.url)
                assertFailsWith<IllegalArgumentException> { DesktopAudioFileTransfer.save(server.url, emptyMap(), target, "fixture") }
                assertEquals("completed original", target.readText())
                assertFalse(File(target.parentFile, target.name + ".part").exists())
            }
        }
    }

    @Test fun serverIgnoringRangeStartsACleanFileAndForeignRedirectGetsNoCredentials() = runBlocking<Unit> {
        Server { request ->
            assertNull(request.requestHeaders.getFirst("X-Source-Key"))
            assertNull(request.requestHeaders.getFirst("Authorization"))
            request.reply(200, "new recording", etag = "\"new\"")
        }.use { destination ->
            Server { request ->
                assertEquals("private", request.requestHeaders.getFirst("X-Source-Key"))
                request.responseHeaders.add("Location", destination.url); request.sendResponseHeaders(302, -1)
            }.use { origin ->
                val target = File(temporary.newFolder(), "song.m4a")
                checkpoint(target, origin.url)
                DesktopAudioFileTransfer.save(origin.url, mapOf("X-Source-Key" to "private", "Authorization" to "Bearer secret"), target, "fixture")
                assertEquals("new recording", target.readText())
            }
        }
    }

    @Test fun cancellingABlockedReadReleasesItsWorkerAndRetainsAValidatedRetry() = runBlocking<Unit> {
        val release = CountDownLatch(1)
        val firstBytes = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        Server { request ->
            if (calls.incrementAndGet() == 1) {
                request.responseHeaders.add("ETag", "\"same\""); request.sendResponseHeaders(200, 6)
                request.responseBody.write("abc".toByteArray()); request.responseBody.flush()
                release.await(5, TimeUnit.SECONDS)
            } else request.reply(206, "def", range = "bytes 3-5/6")
        }.use { server ->
            val target = File(temporary.newFolder(), "song.flac")
            val task = async { DesktopAudioFileTransfer.save(server.url, emptyMap(), target, "fixture") { done, _ ->
                if (done >= 3) firstBytes.complete(Unit)
            } }
            try {
                withTimeout(5_000) { firstBytes.await() }
                withTimeout(2_000) { task.cancelAndJoin() }
                assertFalse(target.exists())
                assertEquals("abc", File(target.parentFile, target.name + ".part").readText())
                assertFalse(File(target.parentFile, target.name + ".checkpoint").readText().contains("private-token"))
                DesktopAudioFileTransfer.save(server.url, emptyMap(), target, "fixture")
                assertEquals("abcdef", target.readText())
            } finally { release.countDown(); task.cancelAndJoin() }
        }
    }

    @Test fun downloadNamesDistinguishRecordingSourceAndQuality() {
        val base = DesktopDownloadManager.downloadIdentity("recording", "source", "HIGH", "m4a")
        assertEquals(base, DesktopDownloadManager.downloadIdentity("recording", "source", "HIGH", "m4a"))
        assertNotEquals(base, DesktopDownloadManager.downloadIdentity("other", "source", "HIGH", "m4a"))
        assertNotEquals(base, DesktopDownloadManager.downloadIdentity("recording", "other", "HIGH", "m4a"))
        assertNotEquals(base, DesktopDownloadManager.downloadIdentity("recording", "source", "LOSSLESS", "m4a"))
    }
}
