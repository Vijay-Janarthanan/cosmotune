package com.cosmotune.audio

import kotlinx.coroutines.*
import kotlinx.coroutines.selects.select
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Time budget for one background starter. Foreground playback never waits for this timer. */
const val STARTER_PRELOAD_TIMEOUT_MS = 30_000L

/** Per-request hint shared by first-play and already-buffered queue upgrades. */
class PlaybackMatchQuality : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<PlaybackMatchQuality>
    @Volatile var hiRes = false
        internal set
}

/** A catalogue hint only keeps a matching request alive. Only the returned format can win. */
suspend fun reportPlaybackMatch(hiRes: Boolean) {
    currentCoroutineContext()[PlaybackMatchQuality]?.hiRes = hiRes
}

/** The winning decoder input and the still running requests that can improve it. */
class PlaybackStart<T : Any>(val first: T, val upgrade: Deferred<T?>?)

/**
 * Race independent providers once. A quick winner must not cancel a busy lossless
 * provider and make the player repeat the same expensive request. The receiver
 * owns the pending lookup and cancels it when the recording changes.
 */
suspend fun <T : Any> startPlaybackRace(
    scope: CoroutineScope,
    quick: List<suspend () -> T?>,
    preferred: List<suspend () -> T?>,
    final: (T) -> Boolean,
    timeoutMs: Long = 90_000,
    onFailure: (Exception) -> Unit = {},
    losslessDepth: (T) -> Int? = { null },
): PlaybackStart<T>? {
    val matches = mutableMapOf<Deferred<T?>, PlaybackMatchQuality>()
    fun launch(request: suspend () -> T?): Deferred<T?> {
        val quality = PlaybackMatchQuality()
        return scope.async(quality) {
            try {
                withTimeoutOrNull(timeoutMs) { request() }
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                null
            } catch (e: Exception) {
                onFailure(e)
                null
            }
        }.also { matches[it] = quality }
    }
    val fast = quick.map { launch(it) }
    val waiting = preferred.map { launch(it) }.toMutableList()
    val active = (fast + waiting).toMutableList()
    suspend fun takeOne(jobs: MutableList<Deferred<T?>>): T? {
        val completed = select { jobs.forEach { d -> d.onAwait { d } } }
        jobs.remove(completed)
        if (jobs !== waiting) waiting.remove(completed)
        return completed.await()
    }
    // Briefly allow other catalogues to match. A known hi-res match may need
    // seconds to prepare. Keep playing while it finishes under its original deadline.
    suspend fun higherThanCd(): T? {
        suspend fun higher(onlyMatched: Boolean): T? {
            while (waiting.isNotEmpty()) {
                if (onlyMatched && waiting.none { it.isCompleted || matches[it]?.hiRes == true }) break
                val next = takeOne(waiting) ?: continue
                if (final(next) && (losslessDepth(next) ?: 0) >= 24) return next
            }
            return null
        }
        return withTimeoutOrNull(500L) { higher(false) } ?: higher(true)
    }
    var transferred = false
    try {
        while (active.isNotEmpty()) {
            val stream = takeOne(active) ?: continue
            val startedLossless = final(stream)
            if (waiting.isEmpty() || startedLossless && losslessDepth(stream) != 16) return PlaybackStart(stream, null)
            val pending = scope.async {
                if (startedLossless) return@async higherThanCd()
                var alternative: T? = null
                while (waiting.isNotEmpty()) {
                    val next = takeOne(waiting) ?: continue
                    if (final(next)) {
                        if (losslessDepth(next) == 16) return@async higherThanCd() ?: next
                        return@async next
                    }
                    if (alternative == null) alternative = next
                }
                alternative
            }
            // Also handle cancellation before the continuation starts running.
            pending.invokeOnCompletion { waiting.forEach { it.cancel() } }
            transferred = true
            return PlaybackStart(stream, pending)
        }
        return null
    } finally {
        fast.forEach { it.cancel() }
        if (!transferred) waiting.forEach { it.cancel() }
    }
}
