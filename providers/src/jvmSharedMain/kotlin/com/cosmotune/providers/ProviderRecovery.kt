package com.cosmotune.providers

/** Process-scoped circuit state. Credential storage and the user's enabled switch are never touched. */
internal class ProviderRecovery(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private data class Failure(val attempts: Int, val retryAt: Long)
    private val failures = LinkedHashMap<String, Failure>()
    @Synchronized fun failed(name: String, rateLimited: Boolean = false, retryAfterMs: Long = 0L) {
        val attempts = ((failures[name]?.attempts ?: 0) + 1).coerceAtMost(8)
        val delay = if (attempts < 2) 0L else (15_000L shl (attempts - 2)).coerceAtMost(120_000)
        // Respect an explicit throttle on the first response, including parallel quality probes.
        val wait = maxOf(delay, if (rateLimited) 30_000L else 0L, retryAfterMs.coerceIn(0, 86_400_000L))
        failures[name] = Failure(attempts, maxOf(failures[name]?.retryAt ?: Long.MIN_VALUE, now() + wait))
    }
    @Synchronized fun remainingMs(name: String): Long = failures[name]?.let { (it.retryAt - now()).coerceAtLeast(0) } ?: 0
    @Synchronized fun due(): List<String> = failures.filterValues { it.retryAt <= now() }.keys.toList()
    @Synchronized fun names(): List<String> = failures.keys.toList()
    @Synchronized fun clear(name: String) { failures.remove(name) }
}

/**
 * Rests a provider that finds recordings but cannot play them. Its searches succeed, which clears [ProviderRecovery] each time, so
 * without this every song asked it for a stream and waited for the same failure. After [SONGS] different recordings failed in a
 * row it is left alone for ten minutes, then twice as long after each further failure, two hours at most. One stream that works
 * ends it.
 */
internal class ProviderStreamRest(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private class Run { val songs = LinkedHashSet<String>(); var rests = 0; var until = 0L }
    private val runs = HashMap<String, Run>()

    @Synchronized fun failed(provider: String, trackId: String) {
        val run = runs.getOrPut(provider) { Run() }
        if (run.songs.size < SONGS) run.songs += ProviderTrackRequest.retryId(provider, trackId)
        if (run.songs.size < SONGS) return
        run.until = now() + (FIRST_REST_MS shl run.rests.coerceAtMost(8)).coerceAtMost(LONGEST_REST_MS)
        run.rests++
    }

    @Synchronized fun worked(provider: String) { runs.remove(provider) }
    @Synchronized fun remainingMs(provider: String): Long = runs[provider]?.let { (it.until - now()).coerceAtLeast(0) } ?: 0
    @Synchronized fun clear() { runs.clear() }

    companion object {
        const val SONGS = 6
        const val FIRST_REST_MS = 10 * 60_000L
        const val LONGEST_REST_MS = 2 * 60 * 60_000L
    }
}

class ProviderBackoffException(val retryAfterMs: Long) :
    java.io.IOException("Provider is resting after a temporary failure. Try again or wait for automatic reconnect."),
    com.cosmotune.music.data.sources.SourceRetry {
    override val retryAtMs = System.currentTimeMillis() + retryAfterMs
}
