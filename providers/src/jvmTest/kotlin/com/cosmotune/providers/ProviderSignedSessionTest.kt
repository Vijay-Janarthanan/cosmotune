package com.cosmotune.providers

import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class ProviderSignedSessionTest {
    @get:Rule val temporary = TemporaryFolder()
    private val fixedNow = 1_792_800_000_123L

    private suspend fun withCatalogue(f: Fixture, check: suspend (ProviderManager) -> Unit) {
        val script = """
            registerExtension({
              searchTracks: function(q) {
                if (q === 'ordinary') return [];
                var answer = session.signedFetch('GET', '/songs');
                if (q === 'throws') throw new Error('provider refused');
                if (q === 'generic') return {success:false, error_type:'api_error'};
                if (q === 'fallback') return [{id:'1', title:'Alternative', artist:'Singer'}];
                return [];
              },
              checkAvailability: function() {
                session.signedFetch('GET', '/songs');
                return {available:false};
              }
            });
        """.trimIndent()
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bytes).use { zip ->
            val manifest = Json.encodeToString(ProviderManifest.serializer(), f.install.manifest)
            for ((file, content) in listOf("manifest.json" to manifest, "index.js" to script)) {
                zip.putNextEntry(java.util.zip.ZipEntry(file))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles), httpClient = f.http).use { manager ->
            manager.trust(manager.inspect { bytes.toByteArray().inputStream() })
            manager.saveSwitches("fixture", enabled = true, localNetwork = true, artwork = false)
            check(manager)
        }
    }

    @Test fun signedCatalogueOutageSurvivesScriptErrorsAndDoesNotTriggerVerification() = runBlocking<Unit> {
        Fixture().use { f ->
            f.clock = System.currentTimeMillis()
            f.enqueue()
            withCatalogue(f) { manager ->
                for (query in listOf("generic", "throws")) {
                    f.enqueue(buildJsonObject { put("code", "PROVIDER_UNAVAILABLE"); put("origin", "provider") }, 503)
                    val failure = assertFailsWith<ProviderResolutionException> { manager.search("fixture", query) }
                    assertEquals(503, failure.httpStatus)
                    assertFalse(failure.needsProviderAccess())
                    assertTrue(manager.search("fixture", "ordinary").isEmpty())
                }
                f.enqueue(buildJsonObject { put("code", "PROVIDER_UNAVAILABLE"); put("origin", "provider") }, 503)
                assertEquals("Alternative", manager.search("fixture", "fallback").single().title)
                assertNull(ProviderAutoVerification.coordinator.request.value)
            }
        }
    }

    @Test fun catalogueVerificationSurvivesAPackageThrowOrAnEmptySearchWithoutPoisoningFallbacks() = runBlocking<Unit> {
        Fixture().use { f ->
            f.enqueue(buildJsonObject { put("challenge_id", "verify-this-device") })
            withCatalogue(f) { manager ->
                for (query in listOf("throws", "empty")) {
                    assertFailsWith<ProviderAccessRequiredException> { manager.search("fixture", query) }
                    assertEquals("Provider sign-in or verification required", manager.errors.value["fixture"])
                }
                assertFailsWith<ProviderAccessRequiredException> {
                    manager.byIsrc("fixture", "INABC0112345", "Song", "Artist")
                }
                assertEquals("Alternative", manager.search("fixture", "fallback").single().title)
                assertTrue(manager.search("fixture", "ordinary").isEmpty())
                assertEquals(1, f.server.requestCount)
                assertNull(ProviderAutoVerification.coordinator.request.value)
            }
        }
    }
    private inner class Fixture(refresh: Boolean = false) : AutoCloseable {
        val server = MockWebServer()
        var clock = fixedNow
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
        init { server.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(), false); server.start() }
        val config = buildJsonObject {
            put("namespace", "fixture"); put("baseUrl", server.url("/v2").toString())
            put("schemeLabel", "TEST-HMAC-V1"); put("headerPrefix", "X-Test-"); put("appVersion", "fixture@1")
            put("callbackUrl", "cosmotune://provider-auth/session-grant")
            if (refresh) putJsonObject("endpoints") { put("refresh", "/session/refresh") }
        }
        val install = ProviderInstall(ProviderManifest("fixture", "1.0.0", type = listOf("metadata_provider"),
            permissions = ProviderPermissions(listOf("localhost"), storage = true), signedSession = config), "0".repeat(64), allowLocalNetwork = true)
        val store = ProviderStore(temporary.newFolder(), UnsealedProviderFiles)
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val timeouts = mutableListOf<Pair<String, Int>>()
        val http = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
            .addInterceptor { chain -> timeouts.add(chain.request().url.encodedPath to chain.readTimeoutMillis()); chain.proceed(chain.request()) }.build()
        val network = ProviderNetwork(install.manifest.permissions, true, http)
        init { runBlocking { store.update { it.copy(installed = listOf(install)) } } }
        val session = ProviderSignedSession(install, store, network) { clock }
        fun record(id: String = "session-fixture", secret: String = "secret-fixture", lifetime: Long = 7_200_000) = buildJsonObject {
            put("session_id", id); put("session_secret", secret); put("expires_at", Instant.ofEpochMilli(clock + lifetime).toString())
        }
        fun enqueue(body: JsonObject = record(), status: Int = 200) { server.enqueue(MockResponse().setResponseCode(status).setBody(body.toString())) }
        fun fetch(method: String = "GET", path: String = "/songs", body: String = "", headers: JsonObject = JsonObject(emptyMap())) =
            session.call("signedFetch", buildJsonArray { add(method); add(path); add(body); add(headers) }).jsonObject
        fun received() = requireNotNull(server.takeRequest(3, TimeUnit.SECONDS))
        override fun close() { network.cancel(); server.close() }
    }

    @Test fun signaturesMatchThePinnedIndependentNodeProtocolVector() {
        // Fixture generated by the pinned upstream signedHeaders function, not this implementation.
        val headers = ProviderSignedSession.headers("TEST-HMAC-V1", "X-Test-", 300, "fixture@1", "extension",
            "session-fixture", "secret-fixture", "POST", "https://example.com/v2/a%20b?ignored=yes".toHttpUrl(),
            """{"hello":"world"}""", fixedNow, "0123456789abcdef0123456789abcdef")
        assertEquals("2026-10-24T00:00:00.123Z", headers["X-Test-Timestamp"])
        assertEquals("93a23971a914e5eacbf0a8d25154cda309c3c1c72fbb9914d47c60f3cb681588", headers["X-Test-Body-SHA256"])
        assertEquals("uKWKnHEIr-jd-aRrbvlk-sLZ_0Q-4NvnjjqORPgmeqs", headers["X-Test-Signature"])
    }

    @Test fun preparingAudioHasABoundedLongerResponseDeadlineWhileMetadataKeepsItsDeadline() {
        Fixture().use { f ->
            f.enqueue(); f.enqueue(buildJsonObject { put("success", true) }); f.enqueue(buildJsonObject { put("success", true) })
            assertEquals(JsonPrimitive(true), f.fetch("POST", "/dl/qbz", "{}", buildJsonObject { put("X-Test-Ticket", "ticket") })["ok"])
            assertEquals(JsonPrimitive(true), f.fetch()["ok"])
            assertEquals(listOf("/v2/bootstrap" to 15_000, "/v2/dl/qbz" to 60_000, "/v2/songs" to 15_000), f.timeouts)
            f.received(); assertEquals("ticket", f.received().getHeader("X-Test-Ticket")); f.received()
        }
    }

    @Test fun bootstrapAndSignedRequestsUseRealTlsAndCannotOverrideTheSignature() {
        Fixture().use { f ->
            f.enqueue(); f.enqueue(buildJsonObject { put("songs", true) })
            val response = f.fetch("POST", "/songs", """{"hello":"world"}""", buildJsonObject {
                put("x-test-signature", "forged"); put("X-Trace", "trace"); put("x-test-ticket", "operation-ticket")
                put("X-Test-Session", "forged-session"); put("CONTENT-TYPE", "text/plain")
            })
            assertEquals(JsonPrimitive(true), response["ok"])
            val bootstrap = f.received(); val sent = f.received()
            assertEquals("/v2/bootstrap", bootstrap.requestUrl!!.encodedPath)
            assertEquals("fixture@1", bootstrap.requestUrl!!.queryParameter("app_version"))
            assertTrue(bootstrap.requestUrl!!.queryParameter("install_id")!!.matches(Regex("[0-9a-f]{32}")))
            assertNull(bootstrap.getHeader("X-Test-Signature"))
            assertEquals("/v2/songs", sent.path); assertEquals("trace", sent.getHeader("X-Trace"))
            assertEquals("session-fixture", sent.getHeader("X-Test-Session"))
            assertEquals("operation-ticket", sent.getHeader("X-Test-Ticket"), "The one-use download ticket must survive signing")
            assertEquals("application/json; charset=utf-8", sent.getHeader("Content-Type"))
            assertNotEquals("forged", sent.getHeader("X-Test-Signature"))
            assertTrue(sent.getHeader("X-Test-Nonce")!!.matches(Regex("[0-9a-f]{32}")))
            assertEquals("93a23971a914e5eacbf0a8d25154cda309c3c1c72fbb9914d47c60f3cb681588", sent.getHeader("X-Test-Body-SHA256"))
            assertEquals(JsonPrimitive(true), f.session.call("status", JsonArray(emptyList())).jsonObject["authenticated"])
            assertFalse(f.session.call("status", JsonArray(emptyList())).toString().contains("secret-fixture"))
        }
    }

    @Test fun overlappingManagersShareOneBootstrapAndTheSameVerificationProof() {
        Fixture().use { f ->
            val started = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            f.server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    started.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    return MockResponse().setBody("""{"challenge_id":"one-owned-challenge"}""")
                }
            }
            val reopened = ProviderStore(f.store.root, UnsealedProviderFiles)
            val secondSession = ProviderSignedSession(f.install, reopened, f.network) { f.clock }
            val first = java.util.concurrent.CompletableFuture.supplyAsync { f.fetch() }
            val second = java.util.concurrent.FutureTask {
                secondSession.call("signedFetch", buildJsonArray { add("GET"); add("/songs") }).jsonObject
            }
            val secondThread = Thread(second, "Overlapping provider bootstrap").apply { isDaemon = true }
            try {
                assertTrue(started.await(3, TimeUnit.SECONDS))
                secondThread.start()
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
                // Wait for the second call to reach the shared gate (or incorrectly send
                // another request), rather than relying on an arbitrary response delay.
                while (secondThread.state != Thread.State.BLOCKED && f.server.requestCount < 2 && System.nanoTime() < deadline) Thread.sleep(5)
                assertTrue(secondThread.state == Thread.State.BLOCKED || f.server.requestCount >= 2)
            } finally { release.countDown() }
            val firstResult = first.get(3, TimeUnit.SECONDS)
            val secondResult = second.get(3, TimeUnit.SECONDS)
            assertEquals(1, f.server.requestCount, "Replacement managers must not replace a challenge while another caller is creating it")
            assertEquals(JsonPrimitive(true), firstResult["needsVerification"])
            assertEquals(firstResult["open_auth_url"], secondResult["open_auth_url"])
            assertEquals(f.store.state.value.auth, reopened.state.value.auth)
        }
    }

    private fun challenge(f: Fixture): Pair<String, String> {
        f.enqueue(buildJsonObject { put("challenge_id", "operator-challenge") })
        val response = f.fetch()
        assertEquals(JsonPrimitive(true), response["needsVerification"])
        val url = response.getValue("open_auth_url").jsonPrimitive.content.toHttpUrl()
        val nested = java.net.URI(url.queryParameter("cb"))
        val state = nested.rawQuery.substringAfter("state=")
        f.received()
        return "cosmotune://provider-auth/session-grant?grant=fixture-grant&state=$state" to state
    }

    @Test fun operatorChallengeRequiresItsExactUnexpiredOneUseProofBeforeGrantExchange() {
        Fixture().use { f ->
            val (callback, state) = challenge(f)
            val before = f.store.state.value.auth
            listOf(callback.replace("state=", "state=wrong"), callback.replace("/session-grant?", "/wrong?"),
                "$callback&state=$state", "$callback&code=ambiguous").forEach {
                assertFailsWith<IllegalArgumentException> { f.session.completeCallback(it) }
            }
            assertEquals(before, f.store.state.value.auth)
            f.session.completeCallback(callback)
            assertFailsWith<IllegalArgumentException> { f.session.completeCallback(callback) }
            assertEquals(JsonPrimitive(true), f.fetch()["needsVerification"], "Received grants must not be overwritten by another challenge")
            assertEquals(1, f.server.requestCount)
            f.enqueue()
            assertEquals(JsonPrimitive(true), f.session.call("completeGrant", JsonArray(emptyList())).jsonObject["success"])
            val exchange = f.received(); assertEquals("/v2/session/exchange", exchange.path)
            assertEquals("fixture-grant", Json.parseToJsonElement(exchange.body.readUtf8()).jsonObject["grant"]?.jsonPrimitive?.content)
            assertNull(f.store.state.value.auth["fixture"]?.get("grant")); assertNull(f.store.state.value.auth["fixture"]?.get("pending"))
            assertFailsWith<IllegalArgumentException> { f.session.completeCallback(callback) }
            val reopened = ProviderSignedSession(f.install, f.store, f.network) { f.clock }
            assertEquals(JsonPrimitive(true), reopened.call("status", JsonArray(emptyList())).jsonObject["authenticated"])
        }
    }

    @Test fun expiryAndDisconnectInvalidateChallengesAndLateOperatorResponses() = runBlocking<Unit> {
        Fixture().use { f ->
            val (callback, _) = challenge(f)
            f.clock += 180_001
            assertFailsWith<IllegalArgumentException> { f.session.completeCallback(callback) }
            f.session.call("clear", JsonArray(emptyList()))
            assertNull(f.store.state.value.auth["fixture"]?.get("pending"))
        }
        Fixture().use { f ->
            f.session.call("status", JsonArray(emptyList()))
            val original = f.store.state.value.auth["fixture"]
            // Bootstrap is slow enough to let native Disconnect supersede its protected epoch.
            f.server.enqueue(MockResponse().setBody(f.record().toString()).setBodyDelay(400, TimeUnit.MILLISECONDS))
            supervisorScope {
                val pending = async(Dispatchers.IO) { f.fetch() }
                withContext(Dispatchers.IO) { f.received() }
                ProviderManager(f.store).use { it.clearAuthentication("fixture") }
                assertFailsWith<IllegalStateException> { pending.await() }
            }
            assertNotEquals(original, f.store.state.value.auth["fixture"])
            assertNull(f.store.state.value.auth["fixture"]?.get("signedSession"))
        }
    }

    @Test fun gatewayResetGetsOneFreshSessionAndProviderErrorsDoNotSilentlyReconnect() {
        Fixture().use { f ->
            f.enqueue()
            f.enqueue(buildJsonObject { put("origin", "gateway"); put("code", "SESSION_INVALID"); put("action", "bootstrap_session") }, 401)
            f.enqueue(f.record("session-new", "secret-new")); f.enqueue(buildJsonObject { put("ok", true) })
            assertEquals(JsonPrimitive(true), f.fetch()["ok"])
            val requests = (1..4).map { f.received() }
            assertEquals("session-fixture", requests[1].getHeader("X-Test-Session"))
            assertEquals("session-new", requests[3].getHeader("X-Test-Session"))
            assertNotEquals(requests[1].getHeader("X-Test-Nonce"), requests[3].getHeader("X-Test-Nonce"))
            f.enqueue(buildJsonObject { put("origin", "provider"); put("code", "SESSION_INVALID"); put("action", "bootstrap_session") }, 401)
            assertEquals(JsonPrimitive(401), f.fetch()["status"])
            f.received(); assertEquals(5, f.server.requestCount)
        }
    }

    @Test fun nearExpiryRefreshChangesTheSigningSessionAndRejectsEscapedEndpointsAndRedirects() {
        Fixture(refresh = true).use { f ->
            f.enqueue(f.record(lifetime = 1_800_000)); f.enqueue(f.record("refreshed", "new-secret")); f.enqueue(buildJsonObject { put("songs", true) })
            f.fetch()
            val requests = (1..3).map { f.received() }
            assertEquals("/v2/session/refresh", requests[1].path)
            assertEquals("session-fixture", requests[1].getHeader("X-Test-Session"))
            assertEquals("refreshed", requests[2].getHeader("X-Test-Session"))
            listOf("../outside", "%2e%2e/outside", "//elsewhere.test/v2/songs", "https://elsewhere.test/v2/songs",
                f.server.url("/other/songs").toString()).forEach { assertFailsWith<IllegalArgumentException> { f.session.endpoint(it) } }
            f.server.enqueue(MockResponse().setResponseCode(307).addHeader("Location", "/v2/redirected"))
            assertEquals(JsonPrimitive(307), f.fetch()["status"])
            f.received(); assertEquals(4, f.server.requestCount)
        }
    }

    @Test fun aDueSessionIsRenewedSilentlyAndOnlyWhenDue() {
        Fixture(refresh = true).use { f ->
            // Two hours left: nothing to renew, no request.
            f.enqueue(f.record(lifetime = 7_200_000))
            f.session.call("beginVerification", JsonArray(emptyList()))
            f.received()
            assertFalse(f.session.refreshIfDue())
            assertEquals(1, f.server.requestCount)
            // Under an hour left: renewed with a request signed by the current session, without any window.
            f.clock += 6_000_000
            f.enqueue(f.record("renewed", "renewed-secret", lifetime = 7_200_000))
            assertTrue(f.session.refreshIfDue())
            val refresh = f.received()
            assertEquals("/v2/session/refresh", refresh.path)
            assertEquals("session-fixture", refresh.getHeader("X-Test-Session"))
            val saved = f.store.state.value.auth["fixture"]?.get("signedSession")?.jsonObject
            assertEquals("renewed", saved?.get("session_id")?.jsonPrimitive?.content)
            assertEquals(ProviderAccessState.CONNECTED, providerAccessState(f.install, f.store.state.value.auth["fixture"], nowMs = f.clock))
        }
    }

    @Test fun aFailedRenewalKeepsTheCurrentSessionAndAnExpiredOneIsNotRenewed() {
        Fixture(refresh = true).use { f ->
            f.enqueue(f.record(lifetime = 1_800_000))
            f.session.call("beginVerification", JsonArray(emptyList()))
            f.received()
            f.enqueue(buildJsonObject { put("error", "busy") }, 503)
            assertFalse(f.session.refreshIfDue())
            f.received()
            assertEquals("session-fixture", f.store.state.value.auth["fixture"]?.get("signedSession")?.jsonObject?.get("session_id")?.jsonPrimitive?.content,
                "the session still valid for half an hour is kept")
            f.clock += 3_600_000
            assertFalse(f.session.refreshIfDue(), "an expired session is bootstrapped again, not renewed")
            assertEquals(2, f.server.requestCount)
        }
    }

    @Test fun withoutARefreshEndpointNothingIsRenewed() {
        Fixture().use { f ->
            f.enqueue(f.record(lifetime = 1_800_000))
            f.session.call("beginVerification", JsonArray(emptyList()))
            f.received()
            assertFalse(f.session.refreshIfDue())
            assertEquals(1, f.server.requestCount)
        }
    }

    @Test fun signedSessionSdkExistsOnlyForConfiguredProvidersAndIncludesTheGrantAction() = runBlocking<Unit> {
        Fixture().use { f ->
            val host = ProviderMetadataHost(f.install, f.store, f.network)
            val config = buildJsonObject {
                put("signedSession", true); putJsonObject("permissions") { putJsonArray("network") { add("localhost") }; put("storage", true) }
            }
            createProviderScriptSession("registerExtension({probe:function(){return session.status();}});", config, host::bridge, f.network::cancel).use {
                assertTrue("completeGrant" in it.methods)
                assertEquals(JsonPrimitive(false), Json.parseToJsonElement(it.invoke("probe", JsonArray(emptyList()))).jsonObject["authenticated"])
            }
        }
    }

    @Test fun verificationBlocksAnOldSessionAndReusesTheSamePendingChallenge() {
        Fixture().use { f ->
            f.enqueue()
            f.enqueue(buildJsonObject { put("origin", "gateway"); put("code", "VERIFY_REQUIRED"); put("action", "verify") }, 428)
            f.enqueue(buildJsonObject { put("challenge_id", "verify-again") })
            val first = f.fetch()
            assertEquals(JsonPrimitive(true), first["needsVerification"])
            assertEquals(JsonPrimitive(false), f.session.call("status", JsonArray(emptyList())).jsonObject["authenticated"])
            assertEquals(first["open_auth_url"], f.fetch()["open_auth_url"])
            assertEquals(3, f.server.requestCount)
        }
    }

    @Test fun recheckingAfterExpiredChallengeRetainsInstallationAndRequiresFreshCallback() {
        Fixture().use { f ->
            f.enqueue()
            f.enqueue(buildJsonObject { put("origin", "gateway"); put("code", "VERIFY_REQUIRED"); put("action", "verify") }, 428)
            f.enqueue(buildJsonObject { put("challenge_id", "expired-check") })
            val expired = f.fetch()["open_auth_url"]
            val installId = f.received().requestUrl!!.queryParameter("install_id")
            assertFalse(installId.isNullOrBlank())
            f.received()
            f.received()
            f.clock += 180_001
            f.enqueue(buildJsonObject { put("challenge_id", "fresh-check") })
            assertFalse(f.session.verifyInteractively())
            assertEquals(installId, f.received().requestUrl!!.queryParameter("install_id"))
            val fresh = f.fetch().getValue("open_auth_url")
            assertNotEquals(expired, fresh)
            assertEquals(JsonPrimitive(false), f.session.call("status", JsonArray(emptyList())).jsonObject["authenticated"])
            val state = java.net.URI(fresh.jsonPrimitive.content.toHttpUrl().queryParameter("cb")).rawQuery.substringAfter("state=")
            f.session.completeCallback("cosmotune://provider-auth/session-grant?grant=fixture-grant&state=$state")
            f.enqueue(f.record("new-session"))
            assertTrue(f.session.verifyInteractively())
            val reopened = ProviderSignedSession(f.install, f.store, f.network) { f.clock }
            assertEquals(JsonPrimitive(true), reopened.call("status", JsonArray(emptyList())).jsonObject["authenticated"])
        }
    }

    @Test fun failedChallengeMintRetainsVerificationForMissingExpiredAndBlockedSessions() {
        for (state in listOf("missing", "expired", "blocked")) Fixture().use { f ->
            if (state == "expired") {
                f.enqueue(); f.enqueue(buildJsonObject { put("songs", true) }); f.fetch()
                f.clock += 7_200_001
            }
            if (state == "blocked") {
                f.enqueue()
                f.enqueue(buildJsonObject { put("origin", "gateway"); put("code", "VERIFY_REQUIRED"); put("action", "verify") }, 428)
            }
            f.enqueue(buildJsonObject { put("error", "CHALLENGE_UNAVAILABLE") }, 503)
            val response = f.fetch()
            assertEquals(JsonPrimitive(true), response["needsVerification"], state)
            assertEquals(JsonPrimitive(false), response["ok"], state)
            assertEquals(JsonPrimitive("VERIFY_REQUIRED"), response["error"], state)
            assertEquals(JsonPrimitive(""), response["open_auth_url"], state)
            val status = f.session.call("status", JsonArray(emptyList())).jsonObject
            assertEquals(JsonPrimitive(false), status["authenticated"], state)
            assertEquals(JsonPrimitive(true), status["verification_required"], state)
            assertFalse(response.toString().contains("secret-fixture"))
            // A later operator recovery can create the actual human-verification challenge.
            f.enqueue(buildJsonObject { put("challenge_id", "recovered") })
            assertTrue(f.fetch().getValue("open_auth_url").jsonPrimitive.content.isNotBlank())
        }
    }

    @Test fun cancellationDuringChallengeMintDoesNotBecomeVerificationRequired() {
        Fixture().use { f ->
            f.server.enqueue(MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE))
            val pending = java.util.concurrent.CompletableFuture.supplyAsync { runCatching { f.fetch() } }
            f.received()
            f.network.cancel()
            val result = pending.get(3, TimeUnit.SECONDS)
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("cancelled", true))
        }
    }

    @Test fun upstreamFailureIsNotTreatedAsABadTokenOrAsAnOrdinaryBadRequest() = runBlocking<Unit> {
        Fixture().use { f ->
            f.clock = System.currentTimeMillis()
            f.enqueue()
            withCatalogue(f) { manager ->
                f.enqueue(buildJsonObject { put("error", "upstream stream request failed") }, 400)
                val upstream = assertFailsWith<ProviderResolutionException> { manager.search("fixture", "generic") }
                assertEquals(400, upstream.httpStatus)
                assertEquals("upstream_failure", upstream.errorType)
                assertFalse(upstream.needsProviderAccess())
                f.enqueue(buildJsonObject { put("error", "invalid track") }, 400)
                val invalid = assertFailsWith<ProviderResolutionException> { manager.search("fixture", "generic") }
                assertEquals("api_error", invalid.errorType)
            }
        }
    }

    @Test fun unavailableStatusIsScopedToTheLastSignedFetchInOneOperation() {
        Fixture().use { f ->
            f.clock = System.currentTimeMillis()
            val host = ProviderMetadataHost(f.install, f.store, f.network)
            fun fetch(status: Int) {
                f.enqueue(buildJsonObject {
                    if (status == 503) { put("origin", "provider"); put("code", "PROVIDER_UNAVAILABLE") }
                }, status)
                val answer = Json.parseToJsonElement(host.bridge("session.signedFetch", """["GET","/songs"]"""))
                assertEquals(status, answer.jsonObject.getValue("value").jsonObject.getValue("status").jsonPrimitive.int)
            }
            host.beginOperation()
            f.enqueue()
            fetch(503)
            assertEquals(503, host.lastUnavailableStatus)
            assertFalse(host.verificationRequested)
            fetch(200)
            assertNull(host.lastUnavailableStatus)
            fetch(429)
            assertEquals(429, host.lastUnavailableStatus)
            host.beginOperation()
            assertNull(host.lastUnavailableStatus)
            fetch(404)
            assertNull(host.lastUnavailableStatus)
        }
    }

    @Test fun theOperatorBusyContractCanOmitOptionalFieldsAndLimitsEachRetryChain() {
        Fixture().use { f ->
            f.enqueue()
            val busy = buildJsonObject { put("code", "V2_BUSY") }
            repeat(4) { f.enqueue(busy, 429) }
            f.enqueue(buildJsonObject { put("ready", true) })
            assertEquals(JsonPrimitive(true), f.fetch()["ok"])
            f.enqueue(JsonObject(busy + ("retryable" to JsonPrimitive(false))), 429)
            assertEquals(JsonPrimitive(429), f.fetch()["status"])
            assertEquals(7, f.server.requestCount)
        }
    }

    @Test fun packagesReceiveCanonicalErrorFieldsAndBothRetryAfterSpellings() {
        Fixture().use { f ->
            f.enqueue()
            f.enqueue(buildJsonObject {
                put("code", "RATE_LIMITED"); put("origin", "gateway")
                put("retryable", false); put("retry_mode", "never"); put("retry_after", 31)
            }, 429)
            val result = f.fetch()
            assertEquals(JsonPrimitive("RATE_LIMITED"), result["code"])
            assertEquals(result["code"], result["error_code"])
            assertEquals(JsonPrimitive("never"), result["retryMode"])
            assertEquals(JsonPrimitive(false), result["retryHandled"])
            assertEquals(JsonPrimitive(31), result["retryAfterSeconds"])
            assertEquals(result["retryAfterSeconds"], result["retry_after_seconds"])
            assertEquals(2, f.server.requestCount)
        }
    }

    @Test fun providerRetriesPreserveTheOperationAndUseFreshNonces() {
        Fixture().use { f ->
            f.enqueue()
            repeat(2) { f.enqueue(buildJsonObject {
                put("origin", "provider"); put("code", "PROVIDER_UNAVAILABLE"); put("retryable", true)
                put("retry_mode", "same_operation"); put("retry_after_seconds", 1)
            }, 503) }
            f.enqueue(buildJsonObject { put("songs", true) })
            assertEquals(JsonPrimitive(true), f.fetch("POST", "/songs", "{}")["ok"])
            f.received()
            val requests = (1..3).map { f.received() }
            assertTrue(requests.all { it.method == "POST" && it.path == "/v2/songs" && it.body.readUtf8() == "{}" })
            assertEquals(3, requests.map { it.getHeader("X-Test-Nonce") }.distinct().size)
        }
    }

    @Test fun busyGatewayCanAskToRepeatTheSameOperationButRateLimitsAreFinal() {
        Fixture().use { f ->
            f.enqueue()
            val busy = buildJsonObject {
                put("origin", "gateway"); put("code", "V2_BUSY"); put("retryable", true)
                put("retry_mode", "same_operation"); put("retry_after_seconds", 1)
            }
            f.enqueue(busy, 503)
            f.enqueue(buildJsonObject { put("ready", true) })
            assertEquals(JsonPrimitive(true), f.fetch("POST", "/dl/fixture", "{}")["ok"])
            f.received()
            repeat(2) { assertEquals("/v2/dl/fixture", f.received().path) }
            f.enqueue(JsonObject(busy + ("code" to JsonPrimitive("RATE_LIMITED"))), 429)
            f.enqueue(JsonObject(busy + ("retry_mode" to JsonPrimitive("never"))), 503)
            f.enqueue(JsonObject(busy + ("retry_after_seconds" to JsonPrimitive(3600))), 503)
            assertEquals(JsonPrimitive(429), f.fetch()["status"])
            assertEquals(JsonPrimitive(503), f.fetch()["status"])
            assertEquals(JsonPrimitive(503), f.fetch()["status"])
            assertEquals(6, f.server.requestCount)
        }
    }

    @Test fun appOwnedGrantCallbackAutomaticallyExchangesAndKeepsOlderSdkCallsCompatible() = runBlocking<Unit> {
        Fixture().use { f ->
            f.clock = System.currentTimeMillis()
            val install = f.install.copy(manifest = f.install.manifest.copy(signedSession = JsonObject(f.config - "callbackUrl")))
            f.store.update { it.copy(installed = listOf(install)) }
            ProviderManager(f.store, httpClient = f.http).use { manager ->
                val route = ProviderNativeAuthRoute("com.cosmotune.tv")
                manager.configureNativeAuthentication(route::allows, "com.cosmotune.tv://provider-auth/session-grant")
                val client = ProviderSignedSession(install, f.store, f.network) { f.clock }
                f.enqueue(buildJsonObject { put("challenge_id", "app-owned-fixture") })
                val result = client.call("signedFetch", buildJsonArray { add("GET"); add("/songs") }).jsonObject
                val challenge = result.getValue("open_auth_url").jsonPrimitive.content.toHttpUrl()
                val nested = challenge.queryParameter("cb")!!
                assertTrue(nested.startsWith("com.cosmotune.tv://provider-auth/session-grant?"))
                assertTrue(manager.prepareBrowserAuthentication("fixture").automaticCallback)
                val callback = nested + "&grant=app-owned-grant"
                f.enqueue()
                assertEquals("fixture", manager.completeRoutedAuthentication(callback))
                assertNull(manager.completeRoutedAuthentication(callback))
                assertEquals(JsonPrimitive(true), client.call("status", JsonArray(emptyList())).jsonObject["authenticated"])
                assertNull(f.store.state.value.auth["fixture"]?.get("pending"))
                assertEquals(JsonPrimitive(true), client.call("completeGrant", JsonArray(emptyList())).jsonObject["success"])
                f.received()
                assertEquals("app-owned-grant", Json.parseToJsonElement(f.received().body.readUtf8()).jsonObject["grant"]?.jsonPrimitive?.content)
                assertFailsWith<IllegalArgumentException> { manager.prepareBrowserAuthentication("fixture") }
            }
        }
    }

    @Test fun nativeVerificationStartsWithoutAnExtensionButtonAndFailedExchangeCanBeRetried() = runBlocking<Unit> {
        Fixture().use { f ->
            f.clock = System.currentTimeMillis()
            ProviderManager(f.store, httpClient = f.http).use { manager ->
                assertTrue(f.install.manifest.settings.isEmpty())
                f.enqueue(buildJsonObject { put("challenge_id", "native-entry") })
                assertFalse(manager.verifyProviderAccess("fixture"))
                val address = requireNotNull(manager.authenticationUrl("fixture")).toHttpUrl()
                assertFalse(manager.verifyProviderAccess("fixture"), "Opening settings must reuse the pending challenge")
                assertEquals(1, f.server.requestCount)
                val callback = address.queryParameter("cb")!! + "&grant=native-grant"
                assertFailsWith<IllegalArgumentException> { f.session.call("completeGrant", buildJsonArray { add("unverified-grant") }) }
                f.enqueue(buildJsonObject { put("error", "temporary") }, 503)
                assertFailsWith<IllegalArgumentException> { manager.completeAuthentication("fixture", callback) }
                assertEquals(JsonPrimitive(true), f.store.state.value.auth["fixture"]?.get("pending")?.jsonObject?.get("completed"))
                f.enqueue()
                assertTrue(manager.verifyProviderAccess("fixture"))
                assertNull(f.store.state.value.auth["fixture"]?.get("pending"))
                assertNull(f.store.state.value.auth["fixture"]?.get("grant"))
                val requests = (1..3).map { f.received() }
                assertEquals(listOf("/v2/bootstrap", "/v2/session/exchange", "/v2/session/exchange"), requests.map { it.requestUrl!!.encodedPath })
                assertTrue(requests.drop(1).all { Json.parseToJsonElement(it.body.readUtf8()).jsonObject["grant"] == JsonPrimitive("native-grant") })
            }
        }
    }

    @Test fun desktopVerificationReturnsOverLoopbackAndWaitsForTheOperatorExchange() = runBlocking<Unit> {
        Fixture().use { f ->
            f.clock = System.currentTimeMillis()
            val install = f.install.copy(manifest = f.install.manifest.copy(signedSession = JsonObject(f.config - "callbackUrl")))
            f.store.update { it.copy(installed = listOf(install)) }
            ProviderManager(f.store, httpClient = f.http).use { manager ->
                f.enqueue(buildJsonObject { put("challenge_id", "desktop-entry") })
                assertFalse(manager.verifyProviderAccess("fixture"))
                val redirect = requireNotNull(manager.authenticationUrl("fixture")).toHttpUrl().queryParameter("cb")!!
                assertEquals("127.0.0.1", java.net.URI(redirect).host)
                manager.prepareBrowserAuthentication("fixture").use { browser ->
                    assertTrue(browser.automaticCallback)
                    // The former five-second callback budget could cut off a legitimate exchange.
                    f.server.enqueue(MockResponse().setBody(f.record().toString()).setBodyDelay(6, TimeUnit.SECONDS))
                    withContext(Dispatchers.IO) {
                        val request = java.net.URI("$redirect&grant=desktop-grant").toURL().openConnection(java.net.Proxy.NO_PROXY) as java.net.HttpURLConnection
                        request.readTimeout = 15_000
                        try { assertEquals(200, request.responseCode); request.inputStream.close() } finally { request.disconnect() }
                    }
                    assertNotNull(f.store.state.value.auth["fixture"]?.get("signedSession")?.jsonObject?.get("session_secret"))
                    assertNull(f.store.state.value.auth["fixture"]?.get("pending"))
                    f.received()
                    assertEquals("/v2/session/exchange", f.received().path)
                }
            }
        }
    }

    @Test fun restartingAnExpiredVerificationReplacesItsOldGrantAndProof() {
        Fixture().use { f ->
            val (callback, _) = challenge(f)
            f.session.completeCallback(callback)
            f.clock += 180_001
            f.enqueue(buildJsonObject { put("challenge_id", "fresh-entry") })
            assertEquals(JsonPrimitive(false), f.session.call("beginVerification", JsonArray(emptyList())).jsonObject["authenticated"])
            assertNull(f.store.state.value.auth["fixture"]?.get("grant"))
            assertFailsWith<IllegalArgumentException> { f.session.completeCallback(callback) }
            assertEquals(2, f.server.requestCount)
        }
    }

    @Test fun anExplicitManualGrantUsesTheSelectedInstallAndTheOperatorsExpiryValidation() = runBlocking<Unit> {
        Fixture().use { f ->
            f.clock = System.currentTimeMillis()
            val (callback, _) = challenge(f)
            f.clock += 180_001
            assertFailsWith<IllegalArgumentException> { f.session.completeCallback(callback) }
            val installId = f.session.call("status", JsonArray(emptyList())).jsonObject["install_id"]
            ProviderManager(f.store, httpClient = f.http).use { manager ->
                assertFailsWith<IllegalArgumentException> { manager.completeAuthentication("fixture", "grant=fixture&state=untrusted") }
                f.enqueue(buildJsonObject { put("code", "GRANT_EXPIRED"); put("secret", "must-not-appear") }, 400)
                val rejected = assertFailsWith<ProviderVerificationException> { manager.completeAuthentication("fixture", "grant=expired-grant") }
                assertEquals(400, rejected.httpStatus)
                assertEquals("GRANT_EXPIRED", rejected.operatorCode)
                assertFalse(rejected.message.orEmpty().contains("must-not-appear"))
                f.enqueue()
                manager.completeAuthentication("fixture", "grant=valid-manual-grant")
                val requests = (1..2).map { f.received() }
                val sent = Json.parseToJsonElement(requests.last().body.readUtf8()).jsonObject
                assertEquals(JsonPrimitive("valid-manual-grant"), sent["grant"])
                assertEquals(installId, sent["install_id"])
                assertEquals(3, f.server.requestCount)
                assertNull(f.store.state.value.auth["fixture"]?.get("pending"))
                assertNull(f.store.state.value.auth["fixture"]?.get("grant"))
                assertNotNull(f.store.state.value.auth["fixture"]?.get("signedSession")?.jsonObject?.get("session_secret"))
            }
        }
    }

    @Test fun anEmbeddedBrowserCannotReturnToAChangedPackageOrDisconnectedSession() = runBlocking<Unit> {
        Fixture().use { f ->
            ProviderManager(f.store, httpClient = f.http).use { manager ->
                f.enqueue(buildJsonObject { put("challenge_id", "owned-window") })
                assertFalse(manager.verifyProviderAccess("fixture"))
                val target = manager.verificationTarget("fixture")
                val auth = f.store.state.value.auth
                f.store.update { old -> old.copy(installed = listOf(f.install.copy(sha256 = "1".repeat(64)))) }
                assertFailsWith<IllegalArgumentException> { manager.completeAuthentication("fixture", "grant=late-grant", target) }
                assertEquals(auth, f.store.state.value.auth)
                f.store.update { old -> old.copy(installed = listOf(f.install)) }
                manager.clearAuthentication("fixture")
                assertFailsWith<IllegalArgumentException> { manager.completeAuthentication("fixture", "grant=late-grant", target) }
                assertEquals(1, f.server.requestCount, "A stale browser must not send its grant to any operator")
            }
        }
    }

    @Test fun packageReviewRejectsUnsafeSignedSessionConfigurationBeforeTrust() {
        Fixture().use { f ->
            fun invalid(config: JsonObject) = assertFailsWith<IllegalArgumentException> { f.install.manifest.copy(signedSession = config).validate() }
            invalid(JsonObject(f.config + ("baseUrl" to JsonPrimitive("http://localhost/v2"))))
            invalid(JsonObject(f.config + ("baseUrl" to JsonPrimitive("https://undeclared.invalid/v2"))))
            invalid(JsonObject(f.config + ("headerPrefix" to JsonPrimitive("X-Test-\r\n"))))
            invalid(JsonObject(f.config + ("namespace" to JsonPrimitive(""))))
            invalid(JsonObject(f.config + ("callbackUrl" to JsonPrimitive("file:///tmp/code"))))
            invalid(JsonObject(f.config + ("endpoints" to buildJsonObject { put("exchange", "../outside") })))
            assertFailsWith<IllegalArgumentException> {
                f.install.manifest.copy(permissions = f.install.manifest.permissions.copy(storage = false)).validate()
            }
            assertEquals(f.install.manifest, f.install.manifest.validate())
        }
    }


}
