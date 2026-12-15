package com.cosmotune.audio

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class KaraokeDspTest {
    private val rate = 48_000

    /** One second of interleaved stereo: [left] and [right] tones of [hz]. */
    private fun tone(hz: Double, left: Double, right: Double) = FloatArray(rate * 2) { i ->
        val s = sin(2 * PI * hz * (i / 2) / rate)
        (if (i % 2 == 0) left * s else right * s).toFloat()
    }

    /** The loudness of the last half second (the filters and the glide have settled by then). */
    private fun rms(samples: FloatArray): Double {
        val tail = samples.copyOfRange(samples.size / 2, samples.size)
        return sqrt(tail.sumOf { it.toDouble() * it } / tail.size)
    }

    private fun run(samples: FloatArray, amount: Float): FloatArray {
        val dsp = KaraokeDsp(rate)
        val out = samples.copyOf()
        var at = 0
        while (at < out.size) {
            val n = minOf(1024, out.size - at)
            val block = out.copyOfRange(at, at + n)
            dsp.process(block, n, amount)
            block.copyInto(out, at)
            at += n
        }
        return out
    }

    @Test fun atZeroTheSoundIsUntouched() {
        val input = tone(1000.0, 0.5, 0.3)
        assertContentEquals(input, run(input, 0f))
    }

    @Test fun aVoiceInTheMiddleIsTurnedDown() {
        val input = tone(1000.0, 0.5, 0.5)
        val out = run(input, 1f)
        assertTrue(rms(out) < 0.15 * rms(input), "centre voice ${rms(out)} of ${rms(input)}")
    }

    @Test fun halfWayIsAboutHalf() {
        val input = tone(1000.0, 0.5, 0.5)
        val ratio = rms(run(input, 0.5f)) / rms(input)
        assertTrue(ratio in 0.4..0.65, "ratio $ratio")
    }

    @Test fun whatIsPannedToTheSidesStays() {
        val input = tone(1000.0, 0.5, -0.5)
        val out = run(input, 1f)
        assertTrue(rms(out) > 0.95 * rms(input), "side ${rms(out)} of ${rms(input)}")
    }

    @Test fun theBassInTheMiddleStays() {
        val input = tone(50.0, 0.5, 0.5)
        val out = run(input, 1f)
        assertTrue(rms(out) > 0.7 * rms(input), "bass ${rms(out)} of ${rms(input)}")
    }
}
