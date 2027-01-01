package com.cosmotune.providers

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class ProviderAccessRequiredTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun packageBytes(answer: String): ByteArray = ByteArrayOutputStream().use { output ->
        val manifest = """{"name":"fixture","version":"1.0.0","type":["metadata_provider","download_provider"],"permissions":{"network":[]}}"""
        val script = """registerExtension({searchTracks:function(){return $answer;},getDownloadUrl:function(){return $answer;},getTrack:function(){return $answer;}});"""
        ZipOutputStream(output).use { zip -> listOf("manifest.json" to manifest, "index.js" to script).forEach { (name, text) ->
            zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
        } }
        output.toByteArray()
    }

    @Test fun blockedStreamStopsAutomaticPassesUntilRetryOrNewCredentials() = runBlocking<Unit> {
        val store = ProviderStore(temporary.newFolder(), UnsealedProviderFiles)
        ProviderManager(store).use { manager ->
            manager.trust(manager.inspect { packageBytes("{success:false,error_type:'verification_required'}").inputStream() })
            var attempts = 0
            repeat(3) {
                assertFailsWith<ProviderAccessRequiredException> {
                    manager.checkAutomaticAccess("fixture")
                    attempts++
                    manager.stream("fixture", "song")
                }
            }
            assertEquals(1, attempts)
            manager.checkAutomaticAccess("another")
            manager.retryProvider("fixture")
            manager.checkAutomaticAccess("fixture")
            assertFailsWith<ProviderAccessRequiredException> { manager.stream("fixture", "song") }
            store.update { old -> old.copy(auth = old.auth + ("fixture" to kotlinx.serialization.json.buildJsonObject {
                put("access_token", kotlinx.serialization.json.JsonPrimitive("renewed"))
            })) }
            manager.checkAutomaticAccess("fixture")
            assertTrue(store.state.value.installed.single().enabled)
        }
    }

    @Test fun explicitRetryDelayStopsTheNextStreamWithoutAskingForVerification() = runBlocking<Unit> {
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            val refusal = "{success:false,error_type:'api_error',error_message:'HTTP 503',retry_after_seconds:95}"
            manager.trust(manager.inspect { packageBytes(refusal).inputStream() })
            val error = assertFailsWith<ProviderResolutionException> { manager.stream("fixture", "one") }
            assertEquals(95_000L, error.retryAfterMs)
            assertFalse(error.needsProviderAccess())
            val paused = assertFailsWith<ProviderBackoffException> { manager.stream("fixture", "two") }
            assertTrue(paused.retryAfterMs in 1..95_000L)
            assertFalse(paused.needsProviderAccess())
        }
    }

    @Test fun upstreamRefusalOnlyStopsAutomaticAttemptsForTheSameRecording() = runBlocking<Unit> {
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            val refusal = "{success:false,error_type:'api_error',error_message:'HTTP 503'}"
            manager.trust(manager.inspect { packageBytes(refusal).inputStream() })
            val before = System.currentTimeMillis()
            val first = assertFailsWith<ProviderResolutionException> { manager.stream("fixture", "one") }
            assertEquals(0L, first.retryAfterMs)
            val deadline = assertNotNull(first.retryAtMs)
            assertTrue(deadline in (before + 30_000)..(System.currentTimeMillis() + 30_000))
            val held = assertFailsWith<ProviderResolutionException> { manager.checkAutomaticAccess("fixture", "one") }
            assertEquals(503, held.httpStatus)
            assertEquals(deadline, held.retryAtMs)
            manager.checkAutomaticAccess("fixture", "two")
            manager.retryProvider("fixture")
            manager.checkAutomaticAccess("fixture", "one")
        }
    }

    @Test fun backgroundSearchAndPlaybackNeverQueueVerificationEvenWithAutoOpenEnabled() = runBlocking<Unit> {
        val coordinator = ProviderAutoVerification.coordinator
        val wasEnabled = coordinator.autoOpen.value
        val wasForeground = coordinator.foregrounded
        try {
            coordinator.setForeground(false)
            coordinator.setAutoOpen(true)
            ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
                manager.trust(manager.inspect { packageBytes("{success:false,error_type:'verification_required'}").inputStream() })
                repeat(2) {
                    assertFailsWith<ProviderAccessRequiredException> { manager.search("fixture", "Song") }
                    assertEquals(ProviderVerificationStatus.NEEDS_USER, coordinator.status("fixture"))
                    assertFailsWith<ProviderAccessRequiredException> { manager.stream("fixture", "song-$it") }
                    assertEquals(ProviderVerificationStatus.NEEDS_USER, coordinator.status("fixture"))
                    assertNull(coordinator.request.value)
                }
            }
        } finally {
            coordinator.setAutoOpen(wasEnabled)
            coordinator.setForeground(wasForeground)
        }
    }

    @Test fun aRejectedSessionIsDistinctFromAnEmptyCatalogueAndDoesNotLeakTheResponse() = runBlocking<Unit> {
        val failure = "(function(){throw Error('Failed to get access token: HTTP 400 private-payload')})()"
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            manager.trust(manager.inspect { packageBytes(failure).inputStream() })
            val error = assertFailsWith<IllegalStateException> { manager.search("fixture", "Song") }
            assertFalse(error.needsProviderAccess())
            val message = assertNotNull(manager.errors.value["fixture"])
            assertTrue("session" in message && "HTTP 400" in message)
            assertFalse("private-payload" in message)
            assertTrue(manager.store.state.value.installed.single().enabled)
        }
    }

    @Test fun rejectedClientSessionsExposeOnlyTheStatusAndBackOffInsteadOfRetryingEverySong() = runBlocking<Unit> {
        val failure = "(function(){throw Error('Failed to get client token: HTTP 400 private-payload')})()"
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            manager.trust(manager.inspect { packageBytes(failure).inputStream() })
            val source = manager.addonSearchSources().single()
            repeat(2) {
                val error = assertFailsWith<IllegalStateException> { source.search("Song", 10) }
                assertEquals("Provider session unavailable (HTTP 400)", error.message)
            }
            assertFailsWith<ProviderBackoffException> { manager.search("fixture", "Another song") }
            assertTrue(manager.store.state.value.installed.single().enabled)
        }
    }

    @Test fun verificationFlagsAndProtocolCodesStayActionableAcrossSearchTrackAndStream() = runBlocking<Unit> {
        for (answer in listOf(
            "{ok:false,needsVerification:true,error:'VERIFY_REQUIRED',auth_url:''}",
            "{success:false,error_type:'verification_required'}",
            "{success:false,errorType:'auth_required'}",
            "{requires_verification:true}",
            "{verification_required:true}",
            "{success:false,error_code:'ACCESS_REQUIRED'}",
        )) {
            ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
                manager.trust(manager.inspect { packageBytes(answer).inputStream() })
                assertFailsWith<ProviderAccessRequiredException>(answer) { manager.search("fixture", "Song") }
                assertFailsWith<ProviderAccessRequiredException>(answer) { manager.track("fixture", "track") }
                val failure = assertFailsWith<ProviderAccessRequiredException>(answer) { manager.stream("fixture", "track") }
                assertEquals("Provider sign-in or verification required", failure.message)
                assertEquals("Provider sign-in or verification required", manager.errors.value["fixture"])
            }
        }
    }

    @Test fun anActualApiFailureRemainsADiagnosticFailureRatherThanEmptySearchOrVerification() = runBlocking<Unit> {
        val answer = "{success:false,error_type:'api_error',error_message:'HTTP 404 at https://operator.invalid/private?grant=fixture-secret'}"
        ProviderManager(ProviderStore(temporary.newFolder(), UnsealedProviderFiles)).use { manager ->
            manager.trust(manager.inspect { packageBytes(answer).inputStream() })
            val failure = assertFailsWith<ProviderResolutionException> { manager.search("fixture", "Song") }
            assertEquals("api_error", failure.errorType)
            assertEquals(404, failure.httpStatus)
            assertFalse(failure.message.orEmpty().contains("fixture-secret"))
            assertFalse(failure.message.orEmpty().contains("operator.invalid"))
        }
    }
}
