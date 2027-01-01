package com.cosmotune.music.desktop

import com.cosmotune.audio.PlaybackMatchQuality
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/** Keep completed offers when a sibling stalls, and release a useful upgrade without waiting for it. */
internal suspend fun awaitSourceOffer(
    requests: List<suspend () -> DesktopStream?>,
    timeoutMs: Long,
    better: (DesktopStream?, DesktopStream) -> DesktopStream,
    upgrading: Boolean = false,
    ready: (DesktopStream) -> Boolean,
): DesktopStream? = coroutineScope {
    val running = requests.associate { request ->
        val match = PlaybackMatchQuality()
        async(match) { request() } to match
    }.toMutableMap()
    var best: DesktopStream? = null
    try {
        withTimeoutOrNull(timeoutMs) {
            while (running.isNotEmpty()) {
                val done = select { running.keys.forEach { request -> request.onAwait { request } } }
                running.remove(done)
                done.await()?.let { best = better(best, it) }
                val offer = best ?: continue
                if (!ready(offer)) continue
                // A preloaded starter is already audible. Keep a matching, higher-depth
                // request alive within this call's deadline. Never hold up first playback.
                if (upgrading && !offer.format.isDolbyAtmos &&
                    (!offer.format.isLossless || (offer.format.bitDepth ?: 0) < 24) &&
                    running.values.any { it.hiRes }) continue
                break
            }
        }
        best
    } finally {
        running.keys.forEach { it.cancel() }
    }
}
