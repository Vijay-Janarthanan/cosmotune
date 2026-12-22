package com.cosmotune.music.data

import com.cosmotune.music.data.YouTubeHttp3.asksYouTubeOverHttp3
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Which questions to YouTube go over HTTP/3, and what happens when that connection cannot be had. */
class YouTubeHttp3Test {
    private class Engine(var answer: (Int) -> Http3Engine.Answer = { ok("over http/3") }) : Http3Engine {
        val urls = mutableListOf<String>()
        var headers = emptyList<Pair<String, String>>()
        var body = ""
        var timeoutMs = 0L
        override fun call(url: String, headers: List<Pair<String, String>>, body: ByteArray, timeoutMs: Long, cancelled: () -> Boolean): Http3Engine.Answer {
            urls += url
            this.headers = headers
            this.body = body.decodeToString()
            this.timeoutMs = timeoutMs
            return answer(urls.size)
        }
    }

    private val engine = Engine()
    private var ordinary = 0
    private var offline = false
    private var now = 1_000L

    private fun client(proxy: ProxySelector? = DIRECT): OkHttpClient {
        YouTubeHttp3.engine = engine
        YouTubeHttp3.clock = { now }
        // The last interceptor stands in for the ordinary connection.
        return OkHttpClient.Builder().asksYouTubeOverHttp3(proxy).addInterceptor(Interceptor { chain ->
            ordinary++
            if (offline) throw java.net.UnknownHostException("no network")
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_2).code(200).message("").body("ordinary".toResponseBody()).build()
        }).build()
    }

    private fun OkHttpClient.ask(url: String = PLAYER, build: Request.Builder.() -> Unit = {}): Response =
        newCall(Request.Builder().url(url).post("{\"videoId\":\"x\"}".toRequestBody()).apply(build).build()).execute()

    @AfterTest fun restore() {
        YouTubeHttp3.reset()
        PrivateDnsResolver.choice = PrivateDns.OFF
    }

    @Test fun `asking for a video goes over HTTP 3 with its headers and body`() {
        engine.answer = { Http3Engine.Answer(200, listOf(":status" to "200", "content-type" to "application/json", "set-cookie" to "a=1", "set-cookie" to "b=2"), "{}".encodeToByteArray()) }
        val answer = client().ask { header("X-Goog-Visitor-Id", "v").header("Cookie", "SID=1").header("Authorization", "SAPISIDHASH x").header("Accept-Encoding", "gzip") }
        assertEquals("{}", answer.body.string())
        assertEquals(Protocol.HTTP_3, answer.protocol)
        assertEquals(listOf("a=1", "b=2"), answer.headers("Set-Cookie"))
        assertEquals("{\"videoId\":\"x\"}", engine.body)
        assertTrue(engine.headers.containsAll(listOf("X-Goog-Visitor-Id" to "v", "Cookie" to "SID=1", "Authorization" to "SAPISIDHASH x")))
        assertTrue(engine.headers.none { it.first.equals("Accept-Encoding", true) }, "the connection packs and unpacks for itself")
        assertEquals(0, ordinary)
    }

    @Test fun `the visitor id and Music's player are asked the same way`() {
        val client = client()
        client.ask("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false").close()
        client.ask("https://music.youtube.com/youtubei/v1/player").close()
        client.ask("https://youtubei.googleapis.com/youtubei/v1/player?id=1").close()
        assertEquals(3, engine.urls.size)
    }

    @Test fun `everything else keeps the ordinary connection`() {
        val client = client()
        client.ask("https://www.youtube.com/youtubei/v1/browse").close()
        client.ask("https://example.com/youtubei/v1/player").close()
        client.ask("http://www.youtube.com/youtubei/v1/player").close()
        client.newCall(Request.Builder().url(PLAYER).build()).execute().close()
        assertEquals(0, engine.urls.size)
        assertEquals(4, ordinary)
    }

    @Test fun `a proxy and private DNS are never gone around`() {
        val proxied = object : ProxySelector() {
            override fun select(uri: URI?) = listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("127.0.0.1", 9050)))
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
        }
        client(proxied).ask().close()
        PrivateDnsResolver.choice = PrivateDns.CLOUDFLARE
        client().ask().close()
        PrivateDnsResolver.choice = PrivateDns.OFF
        val before = ProxySelector.getDefault()
        try {
            ProxySelector.setDefault(proxied)
            client(null).ask().close()
            client(DIRECT).ask().close()
        } finally {
            ProxySelector.setDefault(before)
        }
        assertEquals(0, engine.urls.size)
        assertEquals(4, ordinary)
    }

    @Test fun `a failure or a server error is asked again over the ordinary connection`() {
        val client = client()
        engine.answer = { Http3Engine.Answer(503, emptyList(), ByteArray(0)) }
        assertEquals("ordinary", client.ask().body.string())
        engine.answer = { Http3Engine.Answer(302, listOf("location" to "https://www.youtube.com/"), ByteArray(0)) }
        assertEquals("ordinary", client.ask().body.string())
        engine.answer = { throw IllegalStateException("not an IOException") }
        assertEquals("ordinary", client.ask().body.string())
        assertEquals(3, engine.urls.size)
    }

    @Test fun `a network that blocks it is left alone for a while and then tried again`() {
        val client = client()
        engine.answer = { throw IOException("blocked") }
        repeat(5) { client.ask().close() }
        assertEquals(1, engine.urls.size, "a network it never worked on is waited for once")
        now += YouTubeHttp3.PAUSE_MS + 1
        engine.answer = { ok("back") }
        assertEquals("back", client.ask().body.string())
    }

    @Test fun `one failure between answers does not pause it`() {
        val client = client()
        engine.answer = { n -> if (n % 2 == 0) throw IOException("blip") else ok("fine") }
        repeat(6) { client.ask().close() }
        assertEquals(6, engine.urls.size)
    }

    @Test fun `being offline does not count against it`() {
        val client = client()
        engine.answer = { throw IOException("no network") }
        offline = true
        repeat(3) { assertFailsWith<IOException> { client.ask() } }
        offline = false
        engine.answer = { ok("back") }
        assertEquals("back", client.ask().body.string())
    }

    @Test fun `a hurried caller keeps half its time for the ordinary connection`() {
        val client = client()
        client.ask().close()
        assertEquals(YouTubeHttp3.ATTEMPT_MS, engine.timeoutMs)
        YouTubeHttp3.reset()
        val hurried = client().newBuilder().callTimeout(java.time.Duration.ofSeconds(2)).build()
        engine.answer = { throw java.net.SocketTimeoutException("slow") }
        assertEquals("ordinary", hurried.ask().body.string())
        assertEquals(1_000L, engine.timeoutMs)
        engine.answer = { ok("fine") }
        assertEquals("fine", hurried.ask().body.string(), "one short wait is no proof that it is blocked")
    }

    @Test fun `once it has worked, two failures in a row pause it`() {
        val client = client()
        client.ask().close()
        engine.answer = { throw IOException("the network changed") }
        repeat(5) { client.ask().close() }
        assertEquals(3, engine.urls.size)
    }

    @Test fun `a cancelled question ends without the ordinary connection`() {
        val client = client()
        lateinit var call: okhttp3.Call
        engine.answer = { call.cancel(); throw IOException("Canceled") }
        call = client.newCall(Request.Builder().url(PLAYER).post(ByteArray(0).toRequestBody()).build())
        assertFailsWith<IOException> { call.execute() }
        assertEquals(0, ordinary)
    }

    @Test fun `without an engine nothing changes`() {
        val client = client()
        YouTubeHttp3.engine = null
        assertEquals("ordinary", client.ask().body.string())
    }

    private companion object {
        const val PLAYER = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        fun ok(text: String) = Http3Engine.Answer(200, listOf("content-type" to "application/json"), text.encodeToByteArray())
        val DIRECT = object : ProxySelector() {
            override fun select(uri: URI?) = listOf(Proxy.NO_PROXY)
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
        }
    }
}
