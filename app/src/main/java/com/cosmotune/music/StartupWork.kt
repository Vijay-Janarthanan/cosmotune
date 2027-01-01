package com.cosmotune.music

import kotlin.concurrent.thread
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// Only fixed phase names and monotonic elapsed times go to the developer log.
internal fun logStartupTime(phase: String, started: Long) {
    if (BuildConfig.DEBUG) {
        android.util.Log.i("CosmotuneStartup", "$phase ms=${android.os.SystemClock.elapsedRealtime() - started}")
    }
}

internal inline fun <T> measureStartup(phase: String, work: () -> T): T {
    if (!BuildConfig.DEBUG) return work()
    val started = android.os.SystemClock.elapsedRealtime()
    return work().also { logStartupTime(phase, started) }
}

/** Open independent stores in parallel. Joining publishes the result and propagates the original failure. */
internal class StartupWork<T>(name: String, open: () -> T) {
    private var result: Result<T>? = null
    private val worker = thread(name = name) { result = runCatching { open() } }

    fun join(): T {
        worker.join()
        return checkNotNull(result).getOrThrow()
    }
}

/** Only the launcher window waits for its first traversal. Other controller owners can connect immediately. */
internal suspend fun <T> holdPlaybackBinding(ready: Job?, open: () -> T, release: (T) -> Unit) {
    ready?.join()
    currentCoroutineContext().ensureActive()
    val binding = open()
    try {
        awaitCancellation()
    } finally {
        release(binding)
    }
}
