package com.cosmotune.music.data

import com.cosmotune.music.data.webdav.WebDavAuth
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import okhttp3.Request

class TransportClientTest {
    @Test fun onlyTheListenersOwnServerIsSentTheWebDavLogin() {
        var seen: String? = null
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                seen = exchange.requestHeaders.getFirst("Authorization")
                exchange.sendResponseHeaders(200, -1); exchange.close()
            }
            start()
        }
        val request = Request.Builder().url("http://127.0.0.1:${server.address.port}/").build()
        WebDavAuth.update("127.0.0.1", "Basic dXNlcjpwYXNz")
        try {
            Http.transportClient.newCall(request).execute().use { assertEquals(200, it.code) }
            assertNull(seen, "an add-on must not receive the saved login")
            Http.client.newCall(request).execute().use { assertEquals(200, it.code) }
            assertEquals("Basic dXNlcjpwYXNz", seen)
        } finally { WebDavAuth.update(null, null); server.stop(0) }
    }
}
