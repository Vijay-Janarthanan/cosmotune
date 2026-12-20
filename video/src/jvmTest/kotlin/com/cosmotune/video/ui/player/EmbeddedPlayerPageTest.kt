package com.cosmotune.video.ui.player

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class EmbeddedPlayerPageTest {
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()

    private fun request(url: String, method: String = "GET"): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(2))
            .method(method, HttpRequest.BodyPublishers.noBody()).build()
        return client.send(request, HttpResponse.BodyHandlers.ofString())
    }

    @Test fun privateDocumentHasTheActualLoopbackOriginAndStopsServingOnClose() {
        val address = EmbeddedPlayerPage.start { "Player at $it" }.use { page ->
            val uri = URI(page.url)
            assertEquals("127.0.0.1", uri.host)
            val response = request(page.url)
            assertEquals(200, response.statusCode())
            assertEquals("Player at http://127.0.0.1:${uri.port}", response.body())
            val headers = response.headers()
            assertEquals("no-store", headers.firstValue("Cache-Control").get())
            assertEquals("strict-origin-when-cross-origin", headers.firstValue("Referrer-Policy").get())
            assertTrue("frame-ancestors 'none'" in headers.firstValue("Content-Security-Policy").get())
            page.url
        }
        assertFailsWith<IOException> { request(address) }
    }

    @Test fun pathAndHostAreBoundToOneSession() {
        EmbeddedPlayerPage.start { "first" }.use { page ->
            val uri = URI(page.url)
            EmbeddedPlayerPage.start { "second" }.use { other ->
                val otherUri = URI(other.url)
                assertNotEquals(uri.path, otherUri.path)
                assertEquals(404, request(uri.resolve(otherUri.path).toString()).statusCode())
                assertFalse(page.allowsNavigation(other.url))
            }
            for (address in listOf(uri.resolve("/").toString(), page.url + "/extra", page.url + "?other")) {
                assertEquals(404, request(address).statusCode())
            }
            assertEquals(404, request(page.url, "POST").statusCode())
            Socket().use { socket ->
                socket.connect(InetSocketAddress(uri.host, uri.port), 2_000)
                socket.soTimeout = 2_000
                socket.getOutputStream().write("GET ${uri.path} HTTP/1.1\r\nHost: other.invalid\r\nConnection: close\r\n\r\n".toByteArray())
                assertTrue(socket.getInputStream().bufferedReader().readLine().startsWith("HTTP/1.1 404"))
            }
        }
    }

    @Test fun navigationIsLimitedToThePrivateDocumentAndPlayerFrames() {
        EmbeddedPlayerPage.start { "player" }.use { page ->
            val embed = "https://www.youtube.com/embed/jNQXAC9IVRw"
            for (address in listOf(page.url, "about:blank", "about:srcdoc", embed, "$embed?enablejsapi=1")) {
                assertTrue(page.allowsNavigation(address), address)
            }
            for (address in listOf(
                "https://www.youtube.com/watch?v=jNQXAC9IVRw", "https://accounts.google.com/", "https://other.invalid",
                "https://www.youtube.com.evil.invalid/embed/jNQXAC9IVRw", "https://www.youtube.com@other.invalid/embed/jNQXAC9IVRw",
                "$embed/../watch", "$embed%2Fwatch", embed.replace("https:", "http:"), page.url + "/other",
                "file:///etc/passwd", "javascript:alert(1)", "data:text/html,test", "intent://watch",
            )) assertFalse(page.allowsNavigation(address), address)
        }
    }
}
