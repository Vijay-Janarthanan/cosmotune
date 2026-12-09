package com.cosmotune.music.data.sources

import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

/** A bounded, on-device comparison of two audio excerpts. No fingerprint or samples are sent anywhere. */
object RecordingFingerprint {
    data class Sample(val mono: FloatArray, val rate: Int)
    enum class Result(val label: String) {
        MATCH("The sampled audio matches"),
        UNCONFIRMED("The sampled audio could not confirm a match"),
        INSUFFICIENT("Could not read enough audio from both files"),
    }

    const val SECONDS = 24
    private const val RATE = 4_000
    private const val FRAME = 160 // 40 ms
    private val bands = intArrayOf(100, 200, 325, 550, 925, 1450)

    fun compare(first: Sample?, second: Sample?): Result {
        val left = first?.let(::features) ?: return Result.INSUFFICIENT
        val right = second?.let(::features) ?: return Result.INSUFFICIENT
        val score = (-50..50).maxOf { offset ->
            val a = maxOf(-offset, 0)
            val b = maxOf(offset, 0)
            val frames = minOf(left.size - a, right.size - b)
            if (frames < 250) return@maxOf 0.0
            // Both halves must agree, so a common intro alone cannot confirm a recording.
            minOf(correlation(left, right, a, b, frames / 2),
                correlation(left, right, a + frames / 2, b + frames / 2, frames / 2))
        }
        return if (score >= 0.84) Result.MATCH else Result.UNCONFIRMED
    }

    private fun features(sample: Sample): Array<DoubleArray>? {
        if (sample.rate < RATE || sample.mono.size.toLong() < 10L * sample.rate) return null
        val step = sample.rate.toDouble() / RATE
        val count = minOf(sample.mono.size.toDouble() / step, RATE * SECONDS.toDouble()).toInt()
        val reduced = DoubleArray(count) { i ->
            val start = (i * step).toInt()
            val end = ((i + 1) * step).toInt().coerceAtMost(sample.mono.size)
            var sum = 0.0
            for (j in start until end) sum += sample.mono[j].toDouble().takeIf(Double::isFinite) ?: 0.0
            sum / (end - start).coerceAtLeast(1)
        }
        val coefficients = bands.map { 2 * cos(2 * Math.PI * it / RATE) }
        val levels = Array(count / FRAME) { frame ->
            DoubleArray(coefficients.size) { band ->
                var previous = 0.0
                var older = 0.0
                for (i in frame * FRAME until (frame + 1) * FRAME) {
                    val next = reduced[i] + coefficients[band] * previous - older
                    older = previous
                    previous = next
                }
                val energy = previous * previous + older * older - coefficients[band] * previous * older
                ln(1e-5 + energy.coerceAtLeast(0.0))
            }
        }
        return Array(levels.size - 1) { i -> DoubleArray(bands.size) { j -> levels[i + 1][j] - levels[i][j] } }
    }

    private fun correlation(a: Array<DoubleArray>, b: Array<DoubleArray>, startA: Int, startB: Int, frames: Int): Double {
        var dot = 0.0
        var left = 0.0
        var right = 0.0
        repeat(frames) { frame ->
            for (band in bands.indices) {
                val x = a[startA + frame][band]
                val y = b[startB + frame][band]
                dot += x * y
                left += x * x
                right += y * y
            }
        }
        return if (minOf(left, right) < frames * 0.1) 0.0 else dot / sqrt(left * right)
    }
}
