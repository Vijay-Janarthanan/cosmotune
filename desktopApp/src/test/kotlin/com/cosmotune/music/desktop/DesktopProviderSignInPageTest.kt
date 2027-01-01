package com.cosmotune.music.desktop

import com.cosmotune.providers.*
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class DesktopProviderSignInPageTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun receiptRequiresTheActiveChallengeAndTheSameLocalPage() = runBlocking<Unit> {
        val store = ProviderStore(temporary.newFolder(), object : ProviderFileProtection {
            override fun seal(bytes: ByteArray) = bytes.reversedArray()
            override fun open(bytes: ByteArray) = bytes.reversedArray()
        })
        val pin = MornyeCatalogue.reviewed.getValue("qobuz-web")
        val install = ProviderInstall(ProviderManifest(pin.identity, pin.version,
            type = listOf("metadata_provider", "download_provider"),
            permissions = ProviderPermissions(listOf("api.zarz.moe"), storage = true),
            signedSession = buildJsonObject {
                put("baseUrl", "https://api.zarz.moe/v2")
                put("namespace", "test-browser")
            }), pin.sha256)
        store.update { it.copy(installed = listOf(install)) }
        val calls = AtomicInteger()
        val api = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("api.zarz.moe", request.url.host)
            val reply = when (request.url.encodedPath) {
                "/v2/bootstrap" -> """{"challenge_id":"test-challenge"}"""
                "/v2/session/exchange" -> {
                    calls.incrementAndGet()
                    """{"session_id":"test","session_secret":"test-only","expires_at":"${Instant.now().plusSeconds(3600)}"}"""
                }
                else -> error("Unexpected route")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK")
                .code(200).body(reply.toResponseBody()).build()
        }.build()
        ProviderManager(store, httpClient = api).use { manager ->
            assertFalse(manager.verifyProviderAccess(pin.identity))
            val target = manager.verificationTarget(pin.identity)
            fun open(t: ProviderVerificationTarget) = DesktopProviderSignInPage.open(manager, pin.identity, t, {}) {}
            assertNull(open(target.copy(url = "https://example.org/v2/challenge")))
            assertNull(open(target.copy(packageHash = "0".repeat(64))))
            val browser = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).build()
            requireNotNull(open(target)).use { page ->
                val request = Request.Builder().url(page.address.toString()).build()
                val html = browser.newCall(request).execute().use {
                    assertEquals(200, it.code)
                    assertEquals("no-store", it.header("Cache-Control"))
                    assertEquals("no-referrer", it.header("Referrer-Policy"))
                    it.body.string()
                }
                assertTrue("event.source!==popup" in html)
                assertTrue("event.origin!=='https://api.zarz.moe'" in html)
                val nonce = requireNotNull(Regex("""<script nonce="([a-f0-9-]+)"""").find(html)).groupValues[1]
                val host = "http://${page.address.rawAuthority}"
                fun send(origin: String = host, proof: String = nonce, value: String = "gr_" + "x".repeat(20)): Int {
                    val post = request.newBuilder().header("Origin", origin)
                        .header("X-Cosmotune-Verify", proof).post(value.toRequestBody()).build()
                    return browser.newCall(post).execute().use { it.code }
                }
                assertEquals(403, send(origin = "https://example.org"))
                assertEquals(403, send(proof = "stale"))
                assertEquals(400, send(value = "invalid"))
                assertEquals(0, calls.get())
                assertEquals(204, send())
                assertEquals(1, calls.get())
                assertEquals(ProviderAccessState.CONNECTED, providerAccessState(install, store.state.value.auth[pin.identity]))
            }
        }
    }
}
