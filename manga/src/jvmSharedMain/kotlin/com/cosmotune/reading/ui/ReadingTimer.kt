package com.cosmotune.reading.ui

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Uses an elapsed clock. Drain clears the interval synchronously, before any asynchronous disk write. */
internal class ReadingClock(
    private val idleAfterMs: Long? = null,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private var since: Long? = null
    private var lastMove = 0L
    private var elapsed = 0L
    private var speaking = false

    fun resume() {
        if (since == null) { lastMove = now(); since = lastMove }
    }

    private fun advance(time: Long) {
        val start = since ?: return
        val end = if (idleAfterMs == null || speaking) time else minOf(time, lastMove + idleAfterMs)
        elapsed += (end - start).coerceAtLeast(0)
        since = time
    }

    fun move() { val time = now(); advance(time); lastMove = time }
    fun speech(on: Boolean) { if (on != speaking) { advance(now()); speaking = on } }
    fun drain(pause: Boolean): Long {
        advance(now())
        if (pause) since = null
        return elapsed.also { elapsed = 0 }
    }
}

@Composable
internal fun ReadingTimer(id: String, enabled: Boolean = true, clock: ReadingClock = remember(id) { ReadingClock() },
    progress: Double = 0.0, save: suspend (Long, Double) -> Unit) {
    if (!enabled) return
    val current by rememberUpdatedState(progress)
    val record by rememberUpdatedState(save)
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val from = remember(clock) { mutableDoubleStateOf(progress) }
    fun flush(pause: Boolean) {
        val ms = clock.drain(pause)
        val covered = current - from.doubleValue
        from.doubleValue = current
        val write = record
        // Disposal can cancel the scope before a dispatched launch starts. Enter the write now,
        // keeping it a child of the composition while protecting the already drained interval.
        if (ms > 0) scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) { runCatching { write(ms, covered) } }
        }
    }
    DisposableEffect(clock, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> clock.resume()
                Lifecycle.Event.ON_PAUSE -> flush(true)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); flush(true) }
    }
    LaunchedEffect(clock) { while (true) { delay(60_000); flush(false) } }
}
