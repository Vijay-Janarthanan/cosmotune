package com.cosmotune.music.playback

internal object UpgradeRecovery {
    fun position(before: Long, current: Long, offsetMs: Long, duration: Long, ended: Boolean): Long {
        val aligned = if (ended || current < 0) before else current - offsetMs
        return aligned.coerceIn(0L, (duration - 1).coerceAtLeast(0L))
    }
}
