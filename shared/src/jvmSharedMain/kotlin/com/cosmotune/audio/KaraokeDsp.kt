package com.cosmotune.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Karaoke: turns the singing down. A lead voice is mixed in the middle of a stereo song, so the middle (left plus right)
 * is split into the voice's range (about 150 Hz to 7 kHz, by two Butterworth filters) and the rest; only the voice's range
 * is lowered, by [process]'s amount, so the bass, the kick drum's thump and the cymbals stay, and anything panned to the
 * sides is untouched. A change of amount glides over about 50 ms, so moving the slider never clicks. Stereo only.
 */
class KaraokeDsp(sampleRate: Int) {
    private val highPass = Biquad.highPass(sampleRate, LOW_HZ)
    private val lowPass = Biquad.lowPass(sampleRate, HIGH_HZ)
    private val step = 1f / (sampleRate * GLIDE_SECONDS)
    private var current = 0f

    /** Whether a block at [amount] would be changed (the glide back to nothing included). */
    fun active(amount: Float): Boolean = amount > 0f || current > 0f

    /** Lowers the voice in [count] interleaved stereo samples of [samples], in place; [amount] is 0 (none) to 1 (all of it). */
    fun process(samples: FloatArray, count: Int, amount: Float) {
        val target = amount.coerceIn(0f, 1f)
        if (target == 0f && current == 0f) return
        if (current == 0f) { highPass.reset(); lowPass.reset() }
        var i = 0
        while (i + 1 < count) {
            current = when {
                current < target -> minOf(target, current + step)
                current > target -> maxOf(target, current - step)
                else -> current
            }
            val left = samples[i]
            val right = samples[i + 1]
            val mid = (left + right) * 0.5f
            val side = (left - right) * 0.5f
            val voice = lowPass.next(highPass.next(mid.toDouble())).toFloat()
            val kept = mid - current * voice
            samples[i] = kept + side
            samples[i + 1] = kept - side
            i += 2
        }
    }

    fun reset() {
        highPass.reset(); lowPass.reset(); current = 0f
    }

    /** A second-order filter (RBJ's cookbook), transposed direct form II. */
    private class Biquad(private val b0: Double, private val b1: Double, private val b2: Double, private val a1: Double, private val a2: Double) {
        private var z1 = 0.0
        private var z2 = 0.0

        fun next(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        fun reset() { z1 = 0.0; z2 = 0.0 }

        companion object {
            private val Q = 1 / sqrt(2.0)

            fun highPass(rate: Int, hz: Double): Biquad {
                val w = 2 * PI * hz / rate; val alpha = sin(w) / (2 * Q); val c = cos(w); val a0 = 1 + alpha
                return Biquad((1 + c) / 2 / a0, -(1 + c) / a0, (1 + c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
            }

            fun lowPass(rate: Int, hz: Double): Biquad {
                val w = 2 * PI * hz / rate; val alpha = sin(w) / (2 * Q); val c = cos(w); val a0 = 1 + alpha
                return Biquad((1 - c) / 2 / a0, (1 - c) / a0, (1 - c) / 2 / a0, -2 * c / a0, (1 - alpha) / a0)
            }
        }
    }

    companion object {
        private const val LOW_HZ = 150.0
        private const val HIGH_HZ = 7_000.0
        private const val GLIDE_SECONDS = 0.05f

        /** How far the singing is turned down now, 0 to 1: the lyrics screen's slider. Not kept between runs. */
        val level = MutableStateFlow(0f)
    }
}
