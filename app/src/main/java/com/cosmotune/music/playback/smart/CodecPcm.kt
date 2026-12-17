package com.cosmotune.music.playback.smart

import android.media.AudioFormat
import com.cosmotune.music.playback.audio.AudioBlock
import com.cosmotune.music.playback.audio.PcmBoundary
import com.cosmotune.music.playback.audio.PcmEncoding
import java.nio.ByteBuffer

/** One reusable buffer per decoder. Android's 24/32-bit codes differ from Media3's. */
internal class CodecPcm {
    private var block: AudioBlock? = null
    private var stereo = FloatArray(0)

    fun read(buffer: ByteBuffer, offset: Int, size: Int, channels: Int, encoding: Int): AudioBlock {
        require(channels in 1..32 && size > 0)
        val input = buffer.duplicate().apply {
            position(offset)
            limit(offset + size)
        }
        val format = when (encoding) {
            AudioFormat.ENCODING_PCM_8BIT -> null // unsigned
            AudioFormat.ENCODING_PCM_16BIT -> PcmEncoding.PCM_16BIT
            AudioFormat.ENCODING_PCM_24BIT_PACKED -> PcmEncoding.PCM_24BIT_PACKED
            AudioFormat.ENCODING_PCM_32BIT -> PcmEncoding.PCM_32BIT
            AudioFormat.ENCODING_PCM_FLOAT -> PcmEncoding.PCM_FLOAT
            else -> error("Unsupported decoded PCM format $encoding")
        }
        val frameSize = format?.bytesPerFrame(channels) ?: channels
        require(size % frameSize == 0) { "Incomplete PCM frame" }
        val frames = size / frameSize
        val out = block?.takeIf { it.channelCount == channels && it.capacityFrames >= frames }
            ?: AudioBlock(channels, frames).also { block = it }
        if (format == null) {
            for (i in 0 until size) out.samples[i] = ((input.get().toInt() and 255) - 128) / 128f
            out.reset(frames)
        } else {
            PcmBoundary.decode(input, format, out)
        }
        return out
    }

    /** MDX consumes stereo, including a duplicated channel when the source is mono. */
    fun stereoSamples(input: AudioBlock): FloatArray {
        if (input.channelCount == 2) return input.samples
        require(input.channelCount == 1)
        if (stereo.size < input.frameCount * 2) stereo = FloatArray(input.frameCount * 2)
        for (i in 0 until input.frameCount) {
            stereo[2 * i] = input.samples[i]
            stereo[2 * i + 1] = input.samples[i]
        }
        return stereo
    }
}
