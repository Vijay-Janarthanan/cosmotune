package com.cosmotune.music.data.innertube

import com.cosmotune.music.data.MonotonicClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/** Availability belongs to this login. Do not make a slow or broken preferred
 * route add another request to every track in a queue. */
internal class MusicAccountStarts(private val clock: () -> Long = { MonotonicClock.nowMs() }) {
    private var failures = 0
    private var pausedUntil = Long.MIN_VALUE

    @Synchronized fun available() = clock() >= pausedUntil
    @Synchronized fun reset() {
        failures = 0
        pausedUntil = Long.MIN_VALUE
    }
    @Synchronized fun record(played: Boolean) {
        if (played) reset()
        else if (++failures >= 3) {
            failures = 0
            pausedUntil = clock() + 30 * 60_000L
        }
    }
}

/** Requests return null on a miss. Both paths validate media before returning.
 * The resolver owns the jobs so a slow, cancelled HTTP read cannot hold up audio. */
internal suspend fun <T : Any> firstPlayableMusic(
    scope: CoroutineScope,
    headStartMs: Long,
    account: suspend () -> T?,
    normal: suspend () -> T?,
): T? {
    val preferred = scope.async { account() }
    try {
        if (withTimeoutOrNull(headStartMs) { preferred.join() } != null) {
            return preferred.await() ?: normal()
        }
        val fallback = scope.async { normal() }
        try {
            val done = select {
                preferred.onAwait { preferred }
                fallback.onAwait { fallback }
            }
            return done.await() ?: if (done === preferred) fallback.await() else preferred.await()
        } finally {
            fallback.cancel()
        }
    } finally {
        preferred.cancel()
    }
}
