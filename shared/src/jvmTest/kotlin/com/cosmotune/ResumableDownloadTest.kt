package com.cosmotune

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import okhttp3.OkHttpClient

class ResumableDownloadTest {
    private val bytes = ByteArray(300_000) { (it % 251).toByte() }

    private fun server(ranges: Boolean, seen: MutableList<String?> = mutableListOf()): HttpServer =
        HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/app.apk") { exchange ->
                val range = exchange.requestHeaders.getFirst("Range")
                seen += range
                val from = range?.takeIf { ranges }?.removePrefix("bytes=")?.substringBefore('-')?.toInt()
                if (from != null) {
                    exchange.responseHeaders.add("Content-Range", "bytes $from-${bytes.size - 1}/${bytes.size}")
                    exchange.sendResponseHeaders(206, (bytes.size - from).toLong())
                    exchange.responseBody.use { it.write(bytes, from, bytes.size - from) }
                } else {
                    exchange.sendResponseHeaders(200, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
            }
            start()
        }

    private fun url(server: HttpServer) = "http://127.0.0.1:${server.address.port}/app.apk"

    @Test fun aPartFileIsContinuedFromWhereItStopped() {
        val seen = mutableListOf<String?>()
        val server = server(ranges = true, seen)
        try {
            val folder = createTempDirectory().toFile()
            val target = File(folder, "app.apk")
            File(folder, "app.apk.part").writeBytes(bytes.copyOf(100_000))
            var last = 0f
            val done = ResumableDownload.fetch(OkHttpClient(), url(server), target, { last = it }, { false })
            assertEquals(target, done)
            assertContentEquals(bytes, target.readBytes())
            assertEquals(listOf<String?>("bytes=100000-"), seen)
            assertEquals(1f, last)
            assertFalse(File(folder, "app.apk.part").exists())
        } finally { server.stop(0) }
    }

    @Test fun aServerThatIgnoresTheRangeStartsTheFileAgain() {
        val server = server(ranges = false)
        try {
            val folder = createTempDirectory().toFile()
            val target = File(folder, "app.apk")
            File(folder, "app.apk.part").writeBytes(ByteArray(5_000) { 7 })
            ResumableDownload.fetch(OkHttpClient(), url(server), target, { }, { false })
            assertContentEquals(bytes, target.readBytes())
        } finally { server.stop(0) }
    }

    @Test fun aCancelledDownloadKeepsWhatItHasForNextTime() {
        val server = server(ranges = true)
        try {
            val folder = createTempDirectory().toFile()
            val target = File(folder, "app.apk")
            var reads = 0
            assertNull(ResumableDownload.fetch(OkHttpClient(), url(server), target, { }, { ++reads > 2 }))
            assertFalse(target.exists())
            assertEquals(true, File(folder, "app.apk.part").length() > 0)
        } finally { server.stop(0) }
    }

    @Test fun aPartThatIsAlreadyWholeIsFinishedNotThrownAway() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/app.apk") { exchange -> exchange.sendResponseHeaders(416, -1); exchange.close() }
            start()
        }
        try {
            val folder = createTempDirectory().toFile()
            val target = File(folder, "app.apk")
            File(folder, "app.apk.part").writeBytes(bytes)
            ResumableDownload.fetch(OkHttpClient(), url(server), target, { }, { false })
            assertContentEquals(bytes, target.readBytes())
        } finally { server.stop(0) }
    }
}
