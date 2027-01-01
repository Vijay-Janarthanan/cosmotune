package com.cosmotune.providers
import kotlin.test.*
class ProviderRecoveryTest {
    @Test fun anIsrcLookupAndALibraryRowCannotCountAsTwoDifferentFailedRecordings() {
        for (name in listOf("deezer", "tidal-web", "qobuz-web")) {
            val key = name + "@" + MornyeCatalogue.reviewed.getValue(name).sha256
            val rest = ProviderStreamRest { 100L }
            val prefix = name.removeSuffix("-web")
            repeat(ProviderStreamRest.SONGS - 1) { index ->
                val id = (index + 1).toString()
                rest.failed(key, id)
                rest.failed(key, "$prefix:$id")
            }
            assertEquals(0L, rest.remainingMs(key), name)
            rest.failed(key, "101")
            assertEquals(ProviderStreamRest.FIRST_REST_MS, rest.remainingMs(key), name)
        }
    }

    @Test fun anUnrelatedPackagesIdsRemainDistinct() {
        val key = "deezer@other-package"
        val rest = ProviderStreamRest { 100L }
        repeat(ProviderStreamRest.SONGS / 2) { index ->
            val id = (index + 1).toString()
            rest.failed(key, id)
            rest.failed(key, "deezer:$id")
        }
        assertEquals(ProviderStreamRest.FIRST_REST_MS, rest.remainingMs(key))
    }

    @Test fun gatewayDelaysSurviveShorterFailuresAndNeverBlockAnotherProvider() {
        var now = 100L
        val recovery = ProviderRecovery { now }
        val busy = ProviderResolutionException("server_busy", 429, retrySeconds = 95)
        recovery.failed("tidal-web", retryAfterMs = busy.retryAfterMs)
        now += 1_000L
        recovery.failed("tidal-web", rateLimited = true)
        assertEquals(94_000L, recovery.remainingMs("tidal-web"))
        assertEquals(0L, recovery.remainingMs("qobuz-web"))
        assertEquals(0L, ProviderResolutionException("api_error", 503).retryAfterMs)
        assertEquals(45_000L, ProviderResolutionException("api_error", 503, retrySeconds = 45).retryAfterMs)
        assertEquals(0L, ProviderResolutionException("not_found", 404).retryAfterMs)
        assertEquals(86_400_000L, ProviderResolutionException("server_busy", 429, retrySeconds = Long.MAX_VALUE).retryAfterMs)
        now += 94_000L
        assertEquals(listOf("tidal-web"), recovery.due())
    }

    @Test fun rateLimitedProviderWaitsImmediatelyWithoutPenalisingTheStarter() {
        var now = 42L
        val recovery = ProviderRecovery { now }
        recovery.failed("limited", rateLimited = true)
        assertEquals(30_000L, recovery.remainingMs("limited"))
        assertEquals(0L, recovery.remainingMs("starter"))
        assertTrue(recovery.due().isEmpty())
        now += 30_000
        assertEquals(listOf("limited"), recovery.due())
    }
    @Test fun transientFailuresBackOffAndManualRecoveryClearsOnlyTheirOwnCircuit() {
        var now=100L
        val recovery=ProviderRecovery { now }
        recovery.failed("one"); assertEquals(0L,recovery.remainingMs("one"))
        recovery.failed("one"); assertEquals(15_000L,recovery.remainingMs("one"))
        assertTrue(recovery.due().isEmpty())
        now+=15_000; assertEquals(listOf("one"),recovery.due())
        repeat(20) { recovery.failed("one") }
        assertEquals(120_000L,recovery.remainingMs("one"))
        recovery.failed("two"); recovery.clear("one")
        assertEquals(listOf("two"),recovery.names())
    }
}
