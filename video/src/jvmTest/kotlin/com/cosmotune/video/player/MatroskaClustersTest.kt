package com.cosmotune.video.player

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MatroskaClustersTest {
    private fun index(vararg values: Int): LocalSeekIndex? {
        val file = kotlin.io.path.createTempFile(suffix = ".mkv").toFile()
        return try {
            file.writeBytes(values.map { it.toByte() }.toByteArray())
            MatroskaClusters.read(file)
        } finally { file.delete() }
    }

    @Test fun readsRealClusterOffsetsAndRespectsTimestampScale() {
        val result = requireNotNull(index(
            0x18,0x53,0x80,0x67,0xff,
            0x15,0x49,0xa9,0x66,0x87,0x2a,0xd7,0xb1,0x83,0x1e,0x84,0x80,
            0x1f,0x43,0xb6,0x75,0x83,0xe7,0x81,0,
            0x1f,0x43,0xb6,0x75,0x84,0xe7,0x82,0x03,0xe8,
        ))
        assertContentEquals(longArrayOf(17, 25), result.positions)
        assertContentEquals(longArrayOf(0, 2_000_000), result.timesUs)
        assertEquals(4_000_000L, result.duration(-1))
        assertEquals(3_900_000L, result.duration(3_900_000))
    }

    @Test fun neverScansAnIncompleteOrUnboundedCluster() {
        assertNull(index(0x18,0x53,0x80,0x67,0xff,0x1f,0x43,0xb6,0x75,0xff))
        assertNull(index(0x18,0x53,0x80,0x67,0xff,0x1f,0x43,0xb6,0x75,0x88,0xe7,0x81,0))
        assertNull(index(0))
    }
}
