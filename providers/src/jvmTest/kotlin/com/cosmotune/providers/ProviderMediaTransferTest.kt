package com.cosmotune.providers

import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class ProviderMediaTransferTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun transport(server: MockWebServer): ProviderNetwork {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(tls.sslSocketFactory(), false)
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val client = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
        return ProviderNetwork(ProviderPermissions(listOf("localhost")), true, client)
    }
    private fun checkpoint(target: File, url: String, prefix: String, validator: String = "\"edition-one\"") {
        File(target.parentFile, target.name + ".part").writeText(prefix)
        val hash = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        File(target.parentFile, target.name + ".checkpoint").writeText(buildJsonObject { put("urlHash", hash); put("validator", validator) }.toString())
    }

    private fun playableFlac(): ByteArray {
        val data = ByteArray(900_000) { (it % 239).toByte() }
        "fLaC".toByteArray().copyInto(data)
        byteArrayOf(0x80.toByte(), 0, 0, 34).copyInto(data, 4)
        java.nio.ByteBuffer.wrap(data).putLong(18, (44100L shl 44) or (1L shl 41) or (15L shl 36) or 4_410_000L)
        return data
    }

    private fun part(bytes: ByteArray, from: Int, to: Int, tag: String = "edition-one") =
        MockResponse().setResponseCode(206).addHeader("ETag", "\"$tag\"")
            .addHeader("Content-Range", "bytes $from-$to/${bytes.size}")
            .setBody(okio.Buffer().write(bytes, from, to - from + 1))

    @Test fun playbackInspectsOneRangeAndPublishesNoCompleteFile() {
        MockWebServer().use { server ->
            val network = transport(server)
            val files = ProviderFiles(temporary.newFolder(), network)
            val audio = playableFlac()
            ProviderPreparedMedia.create(files).use { prepared ->
                files.playbackDirectory = prepared.directory
                val path = prepared.outputPath + ".flac"
                server.enqueue(part(audio, 0, 65535))
                val result = files.call("download", buildJsonArray { add(server.url("/stream").toString()); add(path) }).jsonObject
                assertEquals("bytes=0-65535", server.takeRequest().getHeader("Range"))
                assertEquals(audio.size.toLong(), result.getValue("size").jsonPrimitive.long)
                assertFalse(File(path).exists())
                val arg = buildJsonArray { add(path) }
                assertTrue(files.call("exists", arg).jsonPrimitive.boolean)
                assertEquals(audio.size.toLong(), files.call("getSize", arg).jsonObject.getValue("size").jsonPrimitive.long)
                val info = ProviderMediaProcessing(files, null) { false }.probe(path)
                assertEquals(100000L, info.durationMs)
                assertEquals(44100, info.sampleRate)
                assertEquals(16, info.bitDepth)
                assertEquals(1, server.requestCount)
            }
        }
    }

    @Test fun playbackReusesThePrefixAndSeeksDirectlyWithoutLeakingTheUrlOrLoadingTheMiddle() {
        MockWebServer().use { server ->
            val network = transport(server)
            val files = ProviderFiles(temporary.newFolder(), network)
            val audio = playableFlac()
            ProviderMediaProxy().use { relay ->
                val local = ProviderPreparedMedia.create(files).use { prepared ->
                    files.playbackDirectory = prepared.directory
                    val path = prepared.outputPath + ".flac"
                    server.enqueue(part(audio, 0, 65535))
                    files.call("download", buildJsonArray { add(server.url("/stream?private=marker").toString()); add(path) })
                    val playback = requireNotNull(files.streaming(File(path)))
                    files.playbackDirectory = null
                    assertNull(files.streaming(File(path)))
                    relay.registerPlayback("sample", playback, network.fork())
                }
                assertFalse(local.contains("marker"))
                val http = OkHttpClient()
                fun read(range: String) = http.newCall(okhttp3.Request.Builder().url(local).header("Range", range).build()).execute()
                http.newCall(okhttp3.Request.Builder().url(local).head().build()).execute().use {
                    assertEquals(200, it.code)
                    assertEquals(audio.size.toString(), it.header("Content-Length"))
                }
                read("bytes=0-4095").use { assertContentEquals(audio.copyOfRange(0, 4096), it.body.bytes()) }
                read("bytes=1000000-").use { assertEquals(416, it.code) }
                assertEquals(1, server.requestCount)
                server.takeRequest()
                server.enqueue(part(audio, 65536, 66411))
                read("bytes=64400-66411").use {
                    assertEquals(206, it.code)
                    assertContentEquals(audio.copyOfRange(64400, 66412), it.body.bytes())
                }
                assertEquals("bytes=65536-66411", server.takeRequest().getHeader("Range"))
                server.enqueue(part(audio, 898000, 899999))
                read("bytes=-2000").use { assertContentEquals(audio.copyOfRange(898000, 900000), it.body.bytes()) }
                val seek = server.takeRequest()
                assertEquals("bytes=898000-899999", seek.getHeader("Range"))
                assertEquals("\"edition-one\"", seek.getHeader("If-Range"))
                server.enqueue(part(audio, 70000, 70999, "changed"))
                assertFails { read("bytes=70000-70999").use { it.body.bytes() } }
                relay.revoke("sample")
                read("bytes=0-1").use { assertFalse(it.isSuccessful) }
                assertEquals(4, server.requestCount)
            }
        }
    }

    @Test fun longPlaybackUsesBoundedContiguousRequestsWithoutGapsOrOverlaps() {
        MockWebServer().use { server ->
            val network = transport(server)
            val bytes = playableFlac().copyOf(2 * 1024 * 1024 + 65536 + 301)
            val split = bytes.size - 301
            bytes.fill(71, split - 20, split)
            bytes.fill(89, split)
            server.enqueue(part(bytes, 0, 65535))
            server.enqueue(part(bytes, 65536, split - 1))
            server.enqueue(part(bytes, split, bytes.lastIndex))
            val remote = requireNotNull(ProviderPlaybackFile.open(network, server.url("/long").toString(),
                temporary.newFolder().resolve("track.flac"), JsonObject(emptyMap()), bytes.size.toLong(), false) { _, _ -> })
            val output = java.io.ByteArrayOutputStream()
            remote.copyRange(network, 0, bytes.lastIndex.toLong(), output)
            assertContentEquals(bytes, output.toByteArray())
            assertEquals(3, server.requestCount)
            assertEquals("bytes=0-65535", server.takeRequest().getHeader("Range"))
            assertEquals("bytes=65536-${split - 1}", server.takeRequest().getHeader("Range"))
            assertEquals("bytes=$split-${bytes.lastIndex}", server.takeRequest().getHeader("Range"))
        }
    }

    @Test fun serverIgnoringRangesUsesItsFirstResponseOnceAndOrdinaryDownloadsStayWhole() {
        MockWebServer().use { server ->
            val network = transport(server)
            val files = ProviderFiles(temporary.newFolder(), network)
            val audio = playableFlac()
            for (playback in listOf(true, false)) {
                ProviderPreparedMedia.create(files).use { prepared ->
                    files.playbackDirectory = prepared.directory.takeIf { playback }
                    val path = prepared.outputPath + ".flac"
                    server.enqueue(MockResponse().setBody(okio.Buffer().write(audio)))
                    files.call("download", buildJsonArray { add(server.url("/file").toString()); add(path) })
                    assertNull(files.streaming(File(path)))
                    assertContentEquals(audio, File(path).readBytes())
                    assertEquals(if (playback) "bytes=0-65535" else null, server.takeRequest().getHeader("Range"))
                }
            }
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun appleM4aReadsTheMovieMetadataAtTheEndAndOnlyTheRequestedHeaderBytes() {
        MockWebServer().use { server ->
            val network = transport(server)
            val files = ProviderFiles(temporary.newFolder(), network)
            val audio = ByteArray(900_000)
            val data = java.nio.ByteBuffer.wrap(audio)
            val movie = 899800
            data.putInt(16).put("ftyp".toByteArray())
            data.position(16); data.putInt(movie - 16).put("mdat".toByteArray())
            data.position(movie); data.putInt(200).put("moov".toByteArray())
            data.putInt(48).put("mvhd".toByteArray())
            data.putInt(movie + 28, 1000).putInt(movie + 32, 111000)
            data.position(movie + 56); data.putInt(64).put("stsd".toByteArray())
            val entry = movie + 72
            data.position(entry); data.putInt(36).put("alac".toByteArray())
            data.putShort(entry + 24, 2).putShort(entry + 26, 16).putInt(entry + 32, 44100 shl 16)
            ProviderPreparedMedia.create(files).use { prepared ->
                files.playbackDirectory = prepared.directory
                files.allowPlaybackM4a = true
                val path = prepared.outputPath + ".m4a"
                server.enqueue(part(audio, 0, 65535))
                server.enqueue(part(audio, movie, 899999))
                files.call("download", buildJsonArray { add(server.url("/track").toString()); add(path) })
                val remote = requireNotNull(files.streaming(File(path)))
                assertEquals("alac", remote.info.codec)
                assertEquals(111000L, remote.info.durationMs)
                val result = files.call("readBytes", buildJsonArray {
                    add(path); addJsonObject { put("offset", 0); put("length", 8); put("encoding", "hex") }
                }).jsonObject
                assertEquals("0000001066747970", result.getValue("data").jsonPrimitive.content)
                assertEquals(2, server.requestCount)
            }
        }
    }

    @Test fun resumeRequiresTheSameValidatorAndAnExactContiguousRange() {
        MockWebServer().use { server ->
            val network = transport(server)
            val target = File(temporary.newFolder(), "recording.m4a")
            val url = server.url("/audio?private-signed-token").toString()
            checkpoint(target, url, "abc")
            server.enqueue(MockResponse().setResponseCode(206).addHeader("ETag", "\"edition-one\"")
                .addHeader("Content-Range", "bytes 3-5/6").setBody("def"))
            ProviderMediaTransfer(network, 100).download(url, target)
            assertEquals("abcdef", target.readText())
            val request = server.takeRequest()
            assertEquals("bytes=3-", request.getHeader("Range"))
            assertEquals("\"edition-one\"", request.getHeader("If-Range"))
            assertFalse(File(target.parentFile, target.name + ".checkpoint").exists())
        }
    }

    @Test fun ignoredRangeRestartsWithoutAppendingAnotherRecording() {
        MockWebServer().use { server ->
            val network = transport(server)
            val target = File(temporary.newFolder(), "song.flac")
            val url = server.url("/song").toString()
            checkpoint(target, url, "old")
            server.enqueue(MockResponse().addHeader("ETag", "\"new\"").setBody("new recording"))
            ProviderMediaTransfer(network, 100).download(url, target)
            assertEquals("new recording", target.readText())
        }
    }

    @Test fun mismatchedRangeOrValidatorNeverReplacesAnExistingCompleteFile() {
        MockWebServer().use { server ->
            val network = transport(server)
            val target = File(temporary.newFolder(), "song.flac").apply { writeText("complete original") }
            val url = server.url("/song").toString()
            for ((range, validator) in listOf("bytes 2-5/6" to "\"edition-one\"", "bytes 3-5/6" to "\"other\"", "bytes 3-4/6" to "\"edition-one\"")) {
                checkpoint(target, url, "abc")
                server.enqueue(MockResponse().setResponseCode(206).addHeader("ETag", validator).addHeader("Content-Range", range).setBody("def"))
                assertFailsWith<IllegalArgumentException> { ProviderMediaTransfer(network, 100).download(url, target) }
                assertEquals("complete original", target.readText())
                assertFalse(File(target.parentFile, target.name + ".part").exists())
            }
        }
    }

    @Test fun chunkedOversizeAndCancellationCannotPublishAnIncompleteDownload() {
        MockWebServer().use { server ->
            val network = transport(server)
            val target = File(temporary.newFolder(), "song.m4a")
            server.enqueue(MockResponse().setChunkedBody("123456789", 2))
            assertFailsWith<IllegalArgumentException> { ProviderMediaTransfer(network, 8).download(server.url("/").toString(), target) }
            assertFalse(target.exists())
            server.enqueue(MockResponse().addHeader("ETag", "\"one\"").setBody("data"))
            assertFailsWith<IllegalStateException> { ProviderMediaTransfer(network, 8).download(server.url("/cancel").toString(), target) { _, _ -> network.cancel() } }
            assertFalse(target.exists())
        }
    }
    /** Serves [body] the way a media host does: each Range request gets exactly its slice. */
    private fun ranged(body: ByteArray, etag: (Int) -> String = { "\"one\"" }, total: (Int) -> Int = { body.size },
        slice: (Long, Long) -> Pair<Long, Long> = { s, e -> s to e }) = object : Dispatcher() {
        var served = 0
        override fun dispatch(request: RecordedRequest): MockResponse {
            val asked = Regex("bytes=([0-9]+)-([0-9]+)").matchEntire(request.getHeader("Range").orEmpty()) ?: return MockResponse().setResponseCode(400)
            val (start, end) = slice(asked.groupValues[1].toLong(), minOf(asked.groupValues[2].toLong(), body.size - 1L))
            val turn = served++
            return MockResponse().setResponseCode(206).addHeader("ETag", etag(turn))
                .addHeader("Content-Range", "bytes $start-$end/${total(turn)}")
                .setBody(okio.Buffer().write(body.copyOfRange(start.toInt(), end.toInt() + 1)))
        }
    }

    @Test fun chunkedDownloadsAskForEachPieceInTurnAndPublishTheWholeRecording() {
        MockWebServer().use { server ->
            val body = ByteArray(150_000) { (it % 251).toByte() }
            server.dispatcher = ranged(body)
            val network = transport(server)
            val root = temporary.newFolder()
            val options = buildJsonObject { putJsonObject("headers") { put("Referer", "https://www.youtube.com/") }; put("chunked", true); put("chunkSize", 65_536) }
            val result = ProviderFiles(root, network).call("download", JsonArray(listOf(JsonPrimitive(server.url("/videoplayback?sig=x").toString()), JsonPrimitive("song.webm"), options))).jsonObject
            assertEquals(150_000L, result["size"]?.jsonPrimitive?.long)
            assertContentEquals(body, File(root, "song.webm").readBytes())
            assertEquals(listOf("bytes=0-65535", "bytes=65536-131071", "bytes=131072-196607"), List(3) { server.takeRequest().getHeader("Range") })
            assertFalse(File(root, "song.webm.part").exists())
        }
    }

    @Test fun aHostThatIgnoresRangesStillGivesTheWholeRecordingInOneResponse() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().addHeader("ETag", "\"one\"").setBody("whole recording"))
            val target = File(temporary.newFolder(), "song.webm")
            ProviderMediaTransfer(transport(server), 100).download(server.url("/").toString(), target, chunkSize = 4)
            assertEquals("whole recording", target.readText())
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun aGapAChangedRecordingOrAnOversizeTotalNeverPublishesAPieceworkFile() {
        val body = "0123456789".toByteArray()
        val broken = listOf(
            ranged(body, slice = { s, e -> if (s == 4L) 5L to e else s to e }),
            ranged(body, etag = { if (it == 1) "\"two\"" else "\"one\"" }),
            ranged(body, total = { if (it == 1) 12 else 10 }),
        )
        for (dispatcher in broken) MockWebServer().use { server ->
            server.dispatcher = dispatcher
            val target = File(temporary.newFolder(), "song.webm")
            assertFailsWith<IllegalArgumentException> { ProviderMediaTransfer(transport(server), 100).download(server.url("/").toString(), target, chunkSize = 4) }
            assertFalse(target.exists()); assertFalse(File(target.parentFile, "song.webm.part").exists())
        }
        MockWebServer().use { server ->
            server.dispatcher = ranged(body)
            val target = File(temporary.newFolder(), "song.webm")
            assertFailsWith<IllegalArgumentException> { ProviderMediaTransfer(transport(server), 8).download(server.url("/").toString(), target, chunkSize = 4) }
            assertFalse(target.exists())
        }
    }

    @Test fun appleTransferCanRequestPerItemByteProgress() {
        MockWebServer().use { server ->
            val network = transport(server)
            val root = temporary.newFolder()
            server.enqueue(MockResponse().setBody("test audio payload"))
            val options = buildJsonObject {
                put("trackItemBytes", true); put("resume", false)
                put("maxAttempts", 1); put("persistentCheckpoint", false)
            }
            val reply = ProviderFiles(root, network).call("download", buildJsonArray {
                add(server.url("/audio").toString()); add("audio.m4a"); add(options)
            }).jsonObject
            assertEquals(18, reply.getValue("size").jsonPrimitive.int)
            assertEquals("test audio payload", File(root, "audio.m4a").readText())
        }
    }

    @Test fun pieceSizesOutsideSensibleBoundsAreRefused() {
        val files = ProviderFiles(temporary.newFolder(), ProviderNetwork(ProviderPermissions(listOf("localhost")), true))
        for (options in listOf(buildJsonObject { put("chunked", true); put("chunkSize", 1024) }, buildJsonObject { put("chunked", true); put("chunkSize", 64 * 1024 * 1024) },
            buildJsonObject { put("chunked", "yes") }, buildJsonObject { put("trackItemBytes", "true") },
            buildJsonObject { put("trackItemBytes", 1) })) {
            assertFailsWith<IllegalArgumentException> { files.call("download", JsonArray(listOf(JsonPrimitive("https://localhost/a"), JsonPrimitive("a.webm"), options))) }
        }
    }
}
