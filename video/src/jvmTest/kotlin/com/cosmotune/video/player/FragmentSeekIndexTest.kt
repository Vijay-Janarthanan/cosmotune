package com.cosmotune.video.player

import java.nio.ByteBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FragmentSeekIndexTest {
    private fun words(vararg values: Int): ByteArray = ByteBuffer.allocate(4 * values.size).apply {
        values.forEach { putInt(it) }
    }.array()
    private fun box(type: String, body: ByteArray) = words(8 + body.size) + type.toByteArray() + body
    private val movie = box("moov", box("trak", box("tkhd", words(0, 0, 0, 7)) +
        box("mdia", box("mdhd", words(0, 0, 0, 90_000)) + box("hdlr", words(0, 0, 0x76696465)))))
    private fun fragment(time: Int, track: Int = 7) =
        box("moof", box("traf", box("tfhd", words(0, track)) + box("tfdt", words(0x01000000, 0, time))))
    private fun index(data: ByteArray): LocalSeekIndex? {
        val file = kotlin.io.path.createTempFile(suffix = ".mp4").toFile()
        return try {
            file.writeBytes(data)
            FragmentSeekIndex.read(file)
        } finally { file.delete() }
    }

    @Test fun followsTrackClockAndSkipsPayloadAndNonVideoFragments() {
        val first = movie + fragment(0) + box("mdat", fragment(100)) + fragment(180_000, 99)
        val result = assertNotNull(index(first + fragment(270_000)))
        assertContentEquals(longArrayOf(movie.size.toLong(), first.size.toLong()), result.positions)
        assertContentEquals(longArrayOf(0, 3_000_000), result.timesUs)
    }

    @Test fun leavesInvalidAndSingleFragmentFilesUnchanged() {
        assertNull(index(movie + fragment(0)))
        assertNull(index(movie + fragment(0) + fragment(0)))
        assertNull(index(movie + fragment(0) + fragment(90_000).dropLast(1).toByteArray()))
    }
}
