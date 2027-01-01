package com.cosmotune.providers

import java.io.File
import kotlinx.serialization.json.*
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class ReviewedCatalogueTest {
    @Test fun optionalDeviceDenialStillRequiresTheProvidersOwnInteractiveChallenge() = runBlocking<Unit> {
        val root = File(System.getenv("COSMOTUNE_REVIEWED_PACKAGES") ?: return@runBlocking)
        val pin = MornyeCatalogue.reviewed.getValue("qobuz-web")
        val store = ProviderStore(temp.newFolder(), object : ProviderFileProtection {
            override fun seal(bytes: ByteArray) = bytes.reversedArray()
            override fun open(bytes: ByteArray) = bytes.reversedArray()
        })
        val catalog = """{"version":1,"scopes":[{"basePath":"/v2","namespace":"zarz-v2","packages":[{"id":"${pin.identity}","version":"${pin.version}","sha256":"${pin.sha256}"}]}]}"""
        var starts = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            assertEquals("api.zarz.moe", req.url.host)
            var status = 200
            val body = when (req.url.encodedPath) {
                "/.well-known/mornye-device-catalog.json" -> catalog
                "/v2/bootstrap" -> {
                    starts++
                    if (req.header("X-Mornye-Device-Proof") != null) {
                        status = 403
                        """{"code":"FORBIDDEN"}"""
                    } else """{"challenge_id":"individual"}"""
                }
                else -> error("No grant or session may be requested by this test")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(status).message("reply")
                .body(body.toResponseBody()).build()
        }.build()
        ProviderManager(store, httpClient = client).use { manager ->
            val installed = manager.trust(manager.inspect { File(root, pin.downloadUrl.substringAfterLast('/')).inputStream() }, MornyeCatalogue.address)
            fun approved(json: String) = ProviderDeviceVerification.approved(Json.parseToJsonElement(json).jsonObject, installed)
            assertTrue(approved(catalog))
            assertFalse(approved(catalog.replace("zarz-v2", "another")))
            assertFalse(approved(catalog.replace(pin.sha256, "0".repeat(64))))
            assertFalse(approved(catalog.replace(pin.version, "0.0.0")))
            assertFalse(manager.verifyProviderAccess(pin.identity))
            val target = manager.verificationTarget(pin.identity)
            assertTrue(target.url.contains("id=individual"))
            val auth = store.state.value.auth[pin.identity]
            assertEquals(ProviderAccessState.VERIFICATION_REQUIRED, providerAccessState(installed, auth))
            assertNull(auth?.get("pending")?.jsonObject?.get("deviceKey"))
            assertFalse(manager.verifyProviderAccess(pin.identity))
            assertEquals(2, starts, "Continue should reuse the outstanding challenge")
            // A later 428 on an already verified installation can leave a blocked
            // session after the human challenge expires. Restarting that check
            // must not repeat the rejected device enrolment.
            store.update { state ->
                val previous = state.auth.getValue(pin.identity)
                val session = previous.getValue("signedSession").jsonObject
                val blocked = JsonObject(session + mapOf(
                    "session_id" to JsonPrimitive("previous-session"),
                    "session_secret" to JsonPrimitive("fixture-secret"),
                    "expires_at" to JsonPrimitive(java.time.Instant.now().plusSeconds(3600).toString()),
                    "blocked" to JsonPrimitive(true),
                ))
                val updated = JsonObject((previous - "pending") + ("signedSession" to blocked))
                state.copy(auth = state.auth + (pin.identity to updated))
            }
            assertFalse(manager.verifyProviderAccess(pin.identity))
            assertEquals(3, starts)
            assertTrue(manager.verificationTarget(pin.identity).url.contains("id=individual"))
            assertEquals(ProviderAccessState.VERIFICATION_REQUIRED, providerAccessState(installed, store.state.value.auth[pin.identity]))
            manager.remove(pin.identity)
            assertNull(store.state.value.deviceVerification)
        }
    }

    @Test fun sharedDeviceReceiptStillNeedsTheOperatorToIssueEachSession() = runBlocking<Unit> {
        val root = File(System.getenv("COSMOTUNE_REVIEWED_PACKAGES") ?: return@runBlocking)
        val pins = listOf("qobuz-web", "beatport").map { MornyeCatalogue.reviewed.getValue(it) }
        val protected = object : ProviderFileProtection {
            override fun seal(bytes: ByteArray) = bytes.reversedArray()
            override fun open(bytes: ByteArray) = bytes.reversedArray()
        }
        val profile = temp.newFolder()
        val store = ProviderStore(profile, protected)
        val deviceReceipt = "1777777777000.sess_" + "a".repeat(20) + "." + "b".repeat(43)
        val catalog = buildJsonObject {
            put("version", 1)
            putJsonArray("scopes") { addJsonObject {
                put("basePath", "/v2"); put("namespace", "zarz-v2")
                putJsonArray("packages") { pins.forEach { pin -> addJsonObject {
                    put("id", pin.identity); put("version", pin.version); put("sha256", pin.sha256)
                } } }
            } }
        }
        var key: String? = null
        var starts = 0
        var scopes = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            assertEquals("api.zarz.moe", req.url.host)
            fun issued(owner: String) = buildJsonObject {
                put("session_id", owner); put("session_secret", "fixture-$owner")
                put("expires_at", java.time.Instant.now().plusSeconds(7200).toString())
                put("device_receipt", deviceReceipt)
            }
            val reply = when (req.url.encodedPath) {
                "/.well-known/mornye-device-catalog.json" -> { scopes++; catalog }
                "/v2/bootstrap" -> {
                    val publicKey = assertNotNull(req.header("x-mornye-device-key"))
                    assertEquals(43, publicKey.length)
                    assertEquals(86, req.header("x-mornye-device-proof")?.length)
                    starts++
                    if (starts == 1) {
                        key = publicKey
                        buildJsonObject { put("device_verification", 1); put("challenge_id", "fixture-1") }
                    } else {
                        assertEquals(key, publicKey)
                        assertEquals(deviceReceipt, req.header("x-mornye-device-receipt"))
                        issued("second")
                    }
                }
                "/v2/session/exchange" -> {
                    val body = okio.Buffer().also { req.body!!.writeTo(it) }.readUtf8()
                    assertEquals(86, Json.parseToJsonElement(body).jsonObject["device_proof"]?.jsonPrimitive?.content?.length)
                    issued("first")
                }
                else -> error("Unexpected request")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("ok")
                .body(reply.toString().toResponseBody()).build()
        }.build()
        ProviderManager(store, httpClient = client).use { manager ->
            pins.forEach { pin ->
                manager.trust(manager.inspect { File(root, pin.downloadUrl.substringAfterLast('/')).inputStream() }, MornyeCatalogue.address)
            }
            assertFalse(manager.verifyProviderAccess("qobuz-web"))
            val target = manager.verificationTarget("qobuz-web")
            manager.completeAuthentication("qobuz-web", "grant=gr_" + "q".repeat(23), target)
        }
        val reopened = ProviderStore(profile, protected)
        ProviderManager(reopened, httpClient = client).use { manager ->
            assertTrue(manager.verifyProviderAccess("beatport"))
            fun id(name: String) = reopened.state.value.auth.getValue(name).getValue("signedSession").jsonObject["session_id"]
            assertEquals(JsonPrimitive("first"), id("qobuz-web"))
            assertEquals(JsonPrimitive("second"), id("beatport"))
            assertEquals(2, starts)
            assertTrue(scopes > 0)
            manager.clearAuthentication("beatport")
            assertEquals(JsonPrimitive(true), reopened.state.value.auth.getValue("beatport")["deviceDisconnected"])
            assertEquals(JsonPrimitive("first"), id("qobuz-web"))
            manager.remove("beatport")
            assertNotNull(reopened.state.value.deviceVerification)
            manager.remove("qobuz-web")
            assertNull(reopened.state.value.deviceVerification)
        }
    }

    @get:Rule val temp = TemporaryFolder()
    @Test fun immutableAddressesOnlyForTheReviewedRepositoryAndDigest() {
        val pins = MornyeCatalogue.reviewed
        assertEquals(8, pins.size)
        val pin = pins.getValue("amazon")
        val rolling = pin.copy(downloadUrl = "https://example.org/amazon.sflx")
        val index = ProviderRepositoryIndex(extensions = listOf(rolling))
        assertEquals(index, MornyeCatalogue.resolve("https://example.org", index))
        assertEquals(pin, MornyeCatalogue.resolve(MornyeCatalogue.address, index).extensions.single())
        val newer = index.copy(extensions = listOf(rolling.copy(version = "99.0", sha256 = "f".repeat(64))))
        assertEquals(newer, MornyeCatalogue.resolve(MornyeCatalogue.address, newer))
    }
    @Test fun inspectRealPackagesWhenProvided() = runBlocking {
        val folder = System.getenv("COSMOTUNE_REVIEWED_PACKAGES") ?: return@runBlocking
        val store = ProviderStore(temp.newFolder(), UnsealedProviderFiles)
        val root = File(folder)
        val previous = File(root.parentFile, "baseline")
        val entries = MornyeCatalogue.reviewed.values
        val registry = File(root.parentFile, "registry.json")
        val upgrade = previous.isDirectory && registry.isFile
        // Replay actual publisher bytes under the intended URLs, with no credentials or network access.
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url.toString()
            val source = if (url == MornyeCatalogue.address) registry else {
                require(entries.any { it.downloadUrl == url })
                File(root, request.url.pathSegments.last())
            }
            Response.Builder().request(request).code(200).message("OK").protocol(Protocol.HTTP_1_1)
                .body(source.readBytes().toResponseBody()).build()
        }.build()
        ProviderManager(store, repositoryClient = client).use { manager ->
            for (pin in entries) {
                val file = File(if (upgrade) previous else root, pin.downloadUrl.substringAfterLast('/'))
                val reviewed = manager.inspect { file.inputStream() }
                assertEquals(pin.identity, reviewed.manifest.name)
                if (upgrade) assertTrue(ProviderManager.compareVersions(pin.version, reviewed.manifest.version) > 0)
                manager.trust(reviewed, MornyeCatalogue.address)
                manager.setEnabled(pin.identity, false)
            }
            if (upgrade) {
                val updater = ProviderAutoUpdater()
                val results = updater.check(manager, force = true)
                assertEquals(8, results.size)
                results.forEach { (name, outcome) ->
                    println("$name $outcome")
                    when (outcome) {
                        is UpdateOutcome.Held -> {
                            val review = updater.downloadHeld(manager, name)
                            assertEquals(MornyeCatalogue.reviewed.getValue(name).sha256, review.sha256)
                            manager.trust(review, MornyeCatalogue.address)
                        }
                        is UpdateOutcome.Updated -> Unit
                        else -> fail("Expected an upgrade for $name, got $outcome")
                    }
                }
            }
            assertEquals(8, store.state.value.installed.size)
            store.state.value.installed.forEach { install ->
                val pin = MornyeCatalogue.reviewed.getValue(install.manifest.name)
                assertEquals(pin.sha256, install.sha256)
                assertEquals(pin.version, install.manifest.version)
                assertFalse(install.enabled)
            }
        }
    }
}
