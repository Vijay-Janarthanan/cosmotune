package com.cosmotune.providers

import java.net.InetAddress
import java.net.UnknownHostException
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Test
import kotlin.test.*

class ProviderNetworkTest {
    @Test fun slowFirstAudioByteHasItsOwnReadBudgetAndDoesNotExtendSearches() {
        MockWebServer().use { server ->
            val times = mutableListOf<Int>()
            val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
                times += chain.readTimeoutMillis()
                chain.proceed(chain.request())
            }.build()
            val net = ProviderNetwork(ProviderPermissions(listOf("localhost"), allowHttp = true), true, client)
            repeat(2) { server.enqueue(MockResponse().setBody("test")) }
            for (audio in listOf(true, false)) {
                net.withResponse(server.url("/").toString(), buildJsonObject {}, media = audio) {
                    assertEquals("test", it.body.string())
                }
            }
            assertEquals(listOf(60_000, 15_000), times)
        }
    }

    @Test fun explicitlyTypedJsonKeepsThePackagesMediaTypeAndUtf8Body() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("{}"))
            val network = ProviderNetwork(ProviderPermissions(network = listOf("localhost"), allowHttp = true), true)
            val payload = """{"title":"இசை"}"""
            network.request(server.url("/catalogue").toString(), buildJsonObject {
                put("method", "POST"); put("body", payload)
                putJsonObject("headers") { put("Content-Type", "application/json") }
            })
            val req = server.takeRequest()
            assertEquals("application/json", req.getHeader("Content-Type"))
            assertEquals(payload, req.body.readUtf8())
        } finally { server.close() }
    }

    @Test fun watchPublicHttpsGrantStillBlocksPlaintextAndPrivateAddresses() {
        val network = ProviderNetwork(ProviderPermissions(), publicInternet = true)
        assertEquals("example.com", network.address("https://example.com/video").host)
        assertFailsWith<IllegalArgumentException> { network.address("http://example.com/video") }
        assertFails { network.address("https://127.0.0.1/private") }
        assertFails { network.address("https://192.168.1.2/private") }
        network.cancel()
        assertFailsWith<IllegalArgumentException> { ProviderManifest("test", "1.0.0", type = listOf("metadata_provider"), permissions = ProviderPermissions(network = listOf("*"))).validate() }
    }
    private val permissions = ProviderPermissions(network = listOf("localhost", "example.com", "*.example.org", "127.0.0.1"))
    private fun tls(): Pair<HandshakeCertificates, OkHttpClient> {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        val server = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val client = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        return server to OkHttpClient.Builder().sslSocketFactory(client.sslSocketFactory(), client.trustManager).build()
    }

    @Test fun undeclaredDomainsAndPrivateLiteralOrReboundAddressesAreRejected() {
        val network = ProviderNetwork(permissions)
        assertFailsWith<IllegalArgumentException> { network.address("https://unlisted.example/") }
        assertFailsWith<IllegalArgumentException> { network.address("https://example.org/") }
        assertEquals("a.example.org", network.address("https://a.example.org/").host)
        assertFailsWith<UnknownHostException> { network.address("https://127.0.0.1/") }
        assertFailsWith<UnknownHostException> { ProviderNetwork.validateAddresses(listOf(InetAddress.getByName("10.0.0.1")), false) }
        assertFailsWith<UnknownHostException> { ProviderNetwork.validateAddresses(listOf(InetAddress.getByName("100.64.0.1")), false) }
        assertFailsWith<IllegalArgumentException> { network.address("https://user:password@example.com/") }
        assertFailsWith<IllegalArgumentException> { network.address("http://example.com/") }
    }

    @Test fun redirectsCannotForwardSourceHeadersToAnotherOriginAndCookiesStayPerProvider() {
        val (tls, client) = tls()
        MockWebServer().use { first -> MockWebServer().use { second ->
            first.useHttps(tls.sslSocketFactory(), false); second.useHttps(tls.sslSocketFactory(), false)
            first.enqueue(MockResponse().setResponseCode(302).addHeader("Location", second.url("/final")))
            second.enqueue(MockResponse().setBody("ok").addHeader("Set-Cookie", "source=value; Path=/; Secure"))
            val network = ProviderNetwork(permissions, true, client)
            val options = buildJsonObject { putJsonObject("headers") { put("X-Account-Credential", "private"); put("Cookie", "manual=private") } }
            assertTrue(network.request(first.url("/").toString(), options).getValue("ok").jsonPrimitive.boolean)
            assertEquals("private", first.takeRequest().getHeader("X-Account-Credential"))
            val redirected = second.takeRequest()
            assertNull(redirected.getHeader("X-Account-Credential"))
            assertNull(redirected.getHeader("Cookie"))
            second.enqueue(MockResponse().setBody("own"))
            network.request(second.url("/again").toString(), JsonObject(emptyMap()))
            assertEquals("source=value", second.takeRequest().getHeader("Cookie"))
            second.enqueue(MockResponse().setBody("other"))
            ProviderNetwork(permissions, true, client).request(second.url("/other-provider").toString(), JsonObject(emptyMap()))
            assertNull(second.takeRequest().getHeader("Cookie"))
        } }
    }

    @Test fun customUrlGrantsOnlyItsSavedOriginAndPreservesThePrivateNetworkBoundary() {
        val endpoint = ProviderSetting("endpoint", default = JsonPrimitive("https://default.example/"), grantsNetwork = true)
        val manifest = ProviderManifest("fixture", "1.0", type = listOf("download_provider"), settings = listOf(endpoint)).validate()
        assertTrue(manifest.networkGrants(mapOf("endpoint" to endpoint.default)).isEmpty())
        val grants = manifest.networkGrants(mapOf("endpoint" to JsonPrimitive("https://mirror.example:8443/api")))
        val network = ProviderNetwork(manifest.permissions, configuredOrigins = grants)
        assertEquals("https://mirror.example:8443/stream", network.fork().address("https://mirror.example:8443/stream").toString())
        assertFailsWith<IllegalArgumentException> { network.address("https://mirror.example/stream") }
        assertFailsWith<IllegalArgumentException> { network.address("https://other.mirror.example:8443/stream") }
        val privateGrant = manifest.networkGrants(mapOf("endpoint" to JsonPrimitive("https://127.0.0.1:8443/")))
        assertFailsWith<UnknownHostException> { ProviderNetwork(manifest.permissions, configuredOrigins = privateGrant).address("https://127.0.0.1:8443/") }
    }

    @Test fun chunkedMetadataIsBoundedAndCancellationPreventsFutureRequests() {
        val (tls, client) = tls()
        MockWebServer().use { server ->
            server.useHttps(tls.sslSocketFactory(), false)
            server.enqueue(MockResponse().setChunkedBody("x".repeat(ProviderNetwork.MAX_METADATA_BYTES + 1), 4096))
            val network = ProviderNetwork(permissions, true, client)
            assertFailsWith<IllegalArgumentException> { network.request(server.url("/").toString(), JsonObject(emptyMap())) }
            network.cancel()
            assertFailsWith<IllegalStateException> { network.request(server.url("/").toString(), JsonObject(emptyMap())) }
            assertEquals(1, server.requestCount)
        }
    }
}
