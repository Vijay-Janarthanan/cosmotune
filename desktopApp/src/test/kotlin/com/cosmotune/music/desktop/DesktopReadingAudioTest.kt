package com.cosmotune.music.desktop

import com.cosmotune.reading.ui.ReadingAudioHost
import com.cosmotune.reading.ui.ReadingAudioItem
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.*

class DesktopReadingAudioTest {
    private fun item(id: String, url: String) =
        ReadingAudioItem(ReadingAudioHost.itemId(id, 0), "Chapter", "Author", url, null).song()

    @Test fun booksOpenTheExactNarrationWithoutMusicLookupsOrMusicDownloads() = runBlocking {
        val url = "https://archive.org/download/example/chapter01.mp3"
        val song = item("librivox:example", url)
        val live = DesktopMusicSources.resolveLive(song).getOrThrow()
        assertEquals(url, live.stream.url)
        assertEquals("Audiobook", DesktopMusicSources.sourceNameFor(live.stream))
        assertNull(live.pendingSubstitute)
        assertFalse(DesktopMusicSources.hasYouTubeOriginal(song))
        assertFalse(DesktopMusicSources.mayServeFromAddon(song))
        assertNull(DesktopMusicSources.upgradeFor(song, live.stream))
        assertNull(DesktopSourceRegistry.previewNext(song, null))
        assertTrue(DesktopMusicSources.resolve(song, forDownload = true).isFailure)
        assertTrue(DesktopMusicSources.resolveLive(song, excludedSourceId = live.stream.sourceId).isFailure)
    }

    @Test fun audiobookUrlsAreDirectAndMissingOrInvalidSourcesFailClosed() = runBlocking {
        val chapter = item("librivox:123", "https://example.org/track.mp3")
        assertEquals(chapter.localUri, DesktopMusicSources.resolve(chapter).getOrThrow().url)
        assertTrue(DesktopMusicSources.resolveLive(chapter.copy(localUri = null)).isFailure)
        assertTrue(DesktopMusicSources.resolveLive(chapter.copy(localUri = "ftp://example.org/book")).isFailure)
        assertTrue(DesktopMusicSources.resolveLive(item("librivox:123", "https://user@example.org/track.mp3")).isFailure)
    }

    @Test fun resumingALongRemoteMp3SkipsTheEarlierChapters() {
        // MPEG-1 Layer III silent frames, 128 kbps at 32 kHz, 36 ms each. No Xing seek table.
        val frame = ByteArray(576)
        byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x98.toByte(), 0).copyInto(frame)
        val block = ByteArray(frame.size * 32) { frame[it % frame.size] }
        val size = block.size * 1_800L
        val sent = AtomicLong()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        // The demuxer can request the trailer before closing its first connection.
        val handlers = Executors.newCachedThreadPool()
        server.executor = handlers
        server.createContext("/book.mp3") { request ->
            val range = request.requestHeaders.getFirst("Range")
            val start = range?.substringAfter("bytes=")?.substringBefore('-')?.toLongOrNull() ?: 0L
            request.responseHeaders.add("Content-Type", "audio/mpeg")
            request.responseHeaders.add("Accept-Ranges", "bytes")
            if (range != null) request.responseHeaders.add("Content-Range", "bytes $start-${size - 1}/$size")
            try {
                request.sendResponseHeaders(if (range == null) 200 else 206, size - start)
                var at = start
                while (at < size) {
                    val offset = (at % block.size).toInt()
                    val count = block.size - offset
                    request.responseBody.write(block, offset, count)
                    sent.addAndGet(count.toLong())
                    at += count
                }
            } catch (_: java.io.IOException) {
                // Seeking or closing the decoder abandons the preceding response.
            } finally {
                request.close()
            }
        }
        server.start()
        val decoder = DesktopAudioDecoder()
        try {
            val url = "http://127.0.0.1:${server.address.port}/book.mp3"
            decoder.open(url, requested = DesktopPcmFormat(32_000, 2, 2), audiobook = true).getOrThrow()
            assertTrue(decoder.seek(1_950_000_000L))
            assertNotNull(decoder.read())
            println("Long MP3 seek served ${sent.get()} of $size bytes including probe requests")
            assertTrue(sent.get() < size / 2, "Read ${sent.get()} of $size bytes before resuming")
        } finally {
            decoder.close()
            server.stop(0)
            handlers.shutdownNow()
        }
    }
}
