package com.cosmotune.ui.fullscreen

/** A manual playback adjustment expires two hours after the last gesture, even across successive videos. */
internal data class PlayerBrightness(val level: Float, val adjustedAtMs: Long) {
    fun activeLevel(nowMs: Long): Float? = level.takeIf { nowMs - adjustedAtMs in 0 until 7_200_000L }

    companion object {
        fun system(normalized: Float?, legacy: Int): Float {
            if (normalized != null && normalized in 0f..1f) return normalized
            val maximum = when (legacy) {
                in 0..255 -> 255
                in 256..1023 -> 1023
                in 1024..4095 -> 4095
                in 4096..10000 -> 10000
                else -> return 0.5f
            }
            return legacy.toFloat() / maximum
        }
    }
}
