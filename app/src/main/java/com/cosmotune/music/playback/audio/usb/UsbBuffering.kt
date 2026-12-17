package com.cosmotune.music.playback.audio.usb

import kotlinx.coroutines.flow.MutableStateFlow

/** Session setting. The active AudioTrack keeps its existing buffer while playing. */
internal object UsbBuffering {
    val targetMs = MutableStateFlow(0)

    fun size(
        target: Int, minimumBytes: Int, defaultBytes: Int,
        frameSize: Int, rate: Int, speed: Double,
    ): Int {
        if (target !in 100..500 || frameSize !in 1..32 || rate !in 8_000..768_000 ||
            !speed.isFinite() || speed !in 0.1..8.0 || minimumBytes < 1) return defaultBytes
        val frames = kotlin.math.ceil(rate * target.toDouble() * maxOf(1.0, speed) / 1_000).toLong()
        val minimumFrames = (minimumBytes.toLong() + frameSize - 1) / frameSize
        val bytes = maxOf(frames, minimumFrames) * frameSize
        return if (bytes <= 8 * 1024 * 1024) bytes.toInt() else defaultBytes
    }
}
