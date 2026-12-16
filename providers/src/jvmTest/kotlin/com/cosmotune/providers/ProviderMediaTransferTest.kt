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

    @Test fun pieceSizesOutsideSensibleBoundsAreRefused() {
        val files = ProviderFiles(temporary.newFolder(), ProviderNetwork(ProviderPermissions(listOf("localhost")), true))
        for (options in listOf(buildJsonObject { put("chunked", true); put("chunkSize", 1024) }, buildJsonObject { put("chunked", true); put("chunkSize", 64 * 1024 * 1024) },
            buildJsonObject { put("chunked", "yes") })) {
            assertFailsWith<IllegalArgumentException> { files.call("download", JsonArray(listOf(JsonPrimitive("https://localhost/a"), JsonPrimitive("a.webm"), options))) }
        }
    }
}
