package com.cosmotune.music.playback.smart

/** How long a song Automix still measures. A longer one is a mix or a recording of a concert, and gets the plain crossfade. */
object AnalysisLimit {
    const val MAX_SECONDS = 15 * 60
    fun tooLong(seconds: Double): Boolean = seconds > MAX_SECONDS
}

/**
 * Brings a song down to the analyser's rate while it is being decoded, half a minute at a time, so the whole song is never held at
 * its full rate. Each piece is resampled with a second of the song on either side, which is thrown away again: the pieces join
 * without a seam. [resample] is the filter, given a block and the two rates.
 */
class PiecewiseResampler(
    private val inputRate: Int,
    private val outputRate: Int,
    private val resample: (FloatArray, Double, Double) -> FloatArray?,
) {
    private val block = FloatArray((PIECE + 2 * MARGIN) * inputRate)
    private var filled = 0
    private var first = true
    private val pieces = ArrayList<FloatArray>()

    /** False when the filter gave nothing, after which the rest is not worth decoding. */
    fun add(samples: FloatArray): Boolean {
        var at = 0
        while (at < samples.size) {
            val count = minOf(samples.size - at, block.size - filled)
            samples.copyInto(block, filled, at, at + count)
            filled += count
            at += count
            if (filled == block.size && !piece(last = false)) return false
        }
        return true
    }

    /** The whole song at the new rate, or null when there was none or the filter failed. */
    fun finish(): FloatArray? {
        if (filled == 0 || !piece(last = true)) return null
        val out = FloatArray(pieces.sumOf { it.size })
        var at = 0
        for (piece in pieces) {
            piece.copyInto(out, at)
            at += piece.size
        }
        pieces.clear()
        return out
    }

    private fun piece(last: Boolean): Boolean {
        val out = resample(if (filled == block.size) block else block.copyOf(filled), inputRate.toDouble(), outputRate.toDouble()) ?: return false
        val from = if (first) 0 else MARGIN * outputRate
        val to = if (last) out.size else minOf(out.size, (PIECE + MARGIN) * outputRate)
        if (to > from) pieces += out.copyOfRange(from, to)
        first = false
        if (!last) {
            block.copyInto(block, 0, PIECE * inputRate, filled)
            filled -= PIECE * inputRate
        }
        return true
    }

    private companion object {
        const val PIECE = 30
        const val MARGIN = 1
    }
}
