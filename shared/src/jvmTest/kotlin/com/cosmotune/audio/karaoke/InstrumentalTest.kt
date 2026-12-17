package com.cosmotune.audio.karaoke

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InstrumentalTest {
    @Test fun carriesStereoAcrossChunkBoundariesWithoutDroppingFrames() {
        val target = File.createTempFile("karaoke", ".wav")
        try {
            var calls = 0
            val separator = ChunkSeparator { _, _, l, r ->
                calls++
                l.fill(0.1f)
                r.fill(-0.1f)
            }
            RandomAccessFile(target, "rw").use { file ->
                val writer = InstrumentalWriter(MdxModel.MDX_9482, separator, file, {}, {})
                val block = FloatArray(2048) { if (it % 2 == 0) 0.5f else -0.5f }
                repeat(300) { writer.append(block, block.size, 44_100) }
                writer.finish()
            }
            assertEquals(2, calls)
            val wave = ByteBuffer.wrap(target.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(300 * 1024 * 4, wave.getInt(40))
            assertEquals(44 + wave.getInt(40), wave.capacity())
            for (at in listOf(0, 254975, 254976, 307199)) {
                val left = wave.getShort(44 + 4 * at).toInt()
                assertTrue(left in 12990..13000)
                assertEquals(-left, wave.getShort(46 + 4 * at).toInt())
            }
        } finally {
            target.delete()
        }
    }

    @Test fun resamplingKeepsTimeAndRejectsCorruptModel() {
        val target = File.createTempFile("karaoke", ".wav")
        try {
            RandomAccessFile(target, "rw").use { file ->
                val writer = InstrumentalWriter(MdxModel.MDX_9482, ChunkSeparator { _, _, _, _ -> }, file, {}, {})
                repeat(100) { writer.append(FloatArray(960), 960, 48_000) }
                writer.finish()
                assertEquals(44L + 44_100L * 4, file.length())
                assertFalse(VocalModel.verified(target))
                file.setLength(29_704_436L)
                assertFalse(VocalModel.verified(target))
            }
        } finally {
            target.delete()
        }
    }
}
