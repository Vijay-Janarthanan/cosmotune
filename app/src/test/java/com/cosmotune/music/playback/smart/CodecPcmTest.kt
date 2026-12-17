package com.cosmotune.music.playback.smart

import android.media.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class CodecPcmTest {
    private val pcm = CodecPcm()

    @Test fun nativePcmWidthsAndFloatKeepFrameCountAndStereoOrder() {
        fun check(encoding: Int, write: ByteBuffer.() -> Unit) {
            val input = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            input.putInt(0x11223344)
            write(input)
            val end = input.position()
            val block = pcm.read(input, 4, end - 4, 2, encoding)
            assertEquals(end, input.position())
            assertEquals(1, block.frameCount)
            assertArrayEquals(floatArrayOf(-0.5f, 0.5f), pcm.stereoSamples(block), 0f)
        }
        check(AudioFormat.ENCODING_PCM_8BIT) { put(64).put(192.toByte()) }
        check(AudioFormat.ENCODING_PCM_16BIT) { putShort(-16384).putShort(16384) }
        check(AudioFormat.ENCODING_PCM_24BIT_PACKED) { put(byteArrayOf(0, 0, -64, 0, 0, 64)) }
        check(AudioFormat.ENCODING_PCM_32BIT) { putInt(-1073741824).putInt(1073741824) }
        check(AudioFormat.ENCODING_PCM_FLOAT) { putFloat(-0.5f).putFloat(0.5f) }
    }

    @Test fun monoIsWidenedAndTheLastShortBufferDoesNotExposeStaleSamples() {
        val bytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(-1f).putFloat(0.25f)
        val block = pcm.read(bytes, 0, 8, 1, AudioFormat.ENCODING_PCM_FLOAT)
        assertArrayEquals(floatArrayOf(-1f, -1f, 0.25f, 0.25f), pcm.stereoSamples(block), 0f)
        val tail = pcm.read(bytes, 4, 4, 1, AudioFormat.ENCODING_PCM_FLOAT)
        assertSame(block, tail)
        assertArrayEquals(floatArrayOf(0.25f, 0.25f), pcm.stereoSamples(tail).copyOf(tail.frameCount * 2), 0f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun malformedStereoFrameIsRejected() {
        pcm.read(ByteBuffer.allocate(3), 0, 3, 2, AudioFormat.ENCODING_PCM_24BIT_PACKED)
    }
}
