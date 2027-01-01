package com.cosmotune.music.playback.recovery

/**
 * A sink accepting silent buffers is healthy. Only a previously active sink that stops accepting
 * data while the local clock advances is suspect. A seek, pause or output change disarms the
 * timer but keeps the retry budget for the current track.
 */
class AudioDelivery(private val stallMs: Long = 12_000L) {
    sealed interface Action {
        data object Continue : Action
        data class Reopen(val positionMs: Long) : Action
        data object Stop : Action
    }

    private var track: String? = null
    private var delivered = 0L
    private var atMs = 0L
    private var position = -1L
    private var retried = false

    fun suspendSampling() { position = -1L }

    fun sample(id: String?, localPlaying: Boolean, positionMs: Long, bytes: Long, nowMs: Long): Action {
        if (track != id) {
            track = id
            retried = false
            suspendSampling()
        }
        if (id == null || !localPlaying || bytes <= 0L) {
            suspendSampling()
            return Action.Continue
        }
        if (bytes != delivered || position < 0L || positionMs < position) {
            delivered = bytes
            position = positionMs
            atMs = nowMs
        } else if (positionMs > position && nowMs - atMs >= stallMs) {
            val resume = position
            suspendSampling()
            if (retried) return Action.Stop
            retried = true
            return Action.Reopen(resume)
        }
        return Action.Continue
    }

    fun ended(id: String, positionMs: Long, durationMs: Long, endBytes: Long? = null): Action {
        // A decoder can jump its clock straight to the container duration on EOF. A sampled
        // position is stronger evidence when the active sink has accepted nothing since then.
        val credible = if (endBytes == delivered && position >= 0 && positionMs - position >= stallMs) position else positionMs
        if (id != track || !shortEnd(credible * 1000L, durationMs * 1000L)) return Action.Continue
        if (retried) return Action.Stop
        retried = true
        suspendSampling()
        return Action.Reopen(credible)
    }

    companion object {
        /** A short write advances the desktop playback clock only by complete accepted frames. */
        fun acceptedFrames(written: Int, requested: Int, frameBytes: Int): Int =
            if (frameBytes <= 0 || requested <= 0) 0 else written.coerceIn(0, requested) / frameBytes

        // Allow encoder padding and imprecise container durations. Live streams have no known end.
        fun shortEnd(deliveredUs: Long, durationUs: Long?): Boolean =
            durationUs != null && deliveredUs >= 0 && durationUs - deliveredUs > 2_000_000L
    }
}
