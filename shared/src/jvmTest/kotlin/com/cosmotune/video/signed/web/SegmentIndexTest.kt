package com.cosmotune.video.signed.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SegmentIndexTest {
    @Test
    fun anMp4HeadSaysWhichMomentAByteBelongsTo() {
        val head = box("ftyp", ByteArray(12)) + box("moov", ByteArray(60)) + sidx(listOf(500 to 4_000L, 700 to 6_000L, 300 to 2_000L))
        val index = SegmentIndex.of(head)!!
        val first = head.size.toLong()
        assertEquals(listOf(0L, 4_000L, 10_000L), listOf(first, first + 500, first + 1_200).map { index.at(it)!!.startMs })
        // The last byte of a segment is still that segment's.
        assertEquals(0L, index.at(first + 499)!!.startMs)
        assertEquals(first + 500, index.at(first + 900)!!.startByte)
        assertEquals(12_000L, index.at(first + 1_400)!!.endMs)
    }

    @Test
    fun aWebmHeadSaysWhichMomentAByteBelongsTo() {
        val head = webmHead(listOf(0L to 900L, 5_000L to 2_900L, 10_000L to 7_900L))
        // Cluster positions count from the Segment's first content byte: after the EBML header (4 + 8 + 20) and the Segment's own 12.
        val base = 44L
        val index = SegmentIndex.of(head)!!
        assertEquals(listOf(0L, 5_000L, 10_000L), listOf(base + 900, base + 2_900, base + 7_900).map { index.at(it)!!.startMs })
        assertEquals(5_000L, index.at(base + 7_899)!!.startMs)
    }

    @Test
    fun aHeadWithoutAnIndexGivesNone() {
        assertNull(SegmentIndex.of(box("ftyp", ByteArray(12)) + box("moov", ByteArray(60))))
        assertNull(SegmentIndex.of(ByteArray(0)))
        assertNull(SegmentIndex.of(ByteArray(300) { -1 }))
    }
}
