package com.cosmotune.video.player.android

import java.io.EOFException
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MovieByteRangesTest {
    @Test fun cappedResponsesReportTheWholeMovieAndContinueAtTheFirstMissingByte() {
        val movie = ByteArray(29) { (it + 1).toByte() }
        val opens = mutableListOf<Long>()
        var body = ByteArray(0).inputStream()
        fun reply(position: Long): String {
            opens += position
            val start = position.toInt()
            val end = minOf(movie.size, start + 7)
            body = movie.inputStream(start, end - start)
            return "bytes $position-${end - 1}/${movie.size}"
        }
        val ranges = assertNotNull(MovieByteRanges.open(0, reply(0), ::reply) { out, offset, size ->
            body.read(out, offset, minOf(3, size))
        })
        assertEquals(29L, ranges.length)
        val result = ByteArray(movie.size)
        var copied = 0
        while (copied < result.size) {
            val count = ranges.read(result, copied, result.size - copied)
            assertTrue(count > 0)
            copied += count
        }
        assertContentEquals(movie, result)
        assertEquals(0, ranges.read(result, 0, 0))
        assertEquals(-1, ranges.read(result, 0, 1))
        assertEquals(listOf(0L, 7L, 14L, 21L, 28L), opens)
    }

    @Test fun aSeekPastFourGiBUsesAbsoluteOffsetsAndReportsOnlyTheRemainingLength() {
        val start = 4_294_967_301L
        val ranges = assertNotNull(MovieByteRanges.open(start, "bytes $start-4294967302/4294967309", { at ->
            assertEquals(start + 2, at)
            "bytes 4294967303-4294967308/4294967309"
        }) { _, _, length -> length })
        val buffer = ByteArray(10)
        assertEquals(8L, ranges.length)
        assertEquals(2, ranges.read(buffer, 0, 10))
        assertEquals(6, ranges.read(buffer, 2, 8))
        assertEquals(-1, ranges.read(buffer, 0, 1))
    }

    @Test fun ignoredOrUnknownRangesNeverTriggerATailProbe() {
        val headers = mapOf("content-range" to listOf("BYTES 0-9/100"))
        assertEquals("BYTES 0-9/100", MovieByteRanges.contentRange(headers))
        assertNull(MovieByteRanges.contentRange(mapOf("Accept-Ranges" to listOf("bytes"))))
        for (value in listOf(null, "bytes 0-4/*", "bytes 0-12/12", "bytes 5-3/6", "bytes 0-5/9223372036854775808")) {
            assertNull(MovieByteRanges.open(0, value, { error("no continuation") }) { _, _, _ -> error("no body") })
        }
    }

    @Test fun inconsistentResponsesNeverSpliceWrongBytesIntoASeek() {
        assertFailsWith<IOException> {
            MovieByteRanges.open(5, "bytes 0-3/10", { null }) { _, _, _ -> error("wrong position") }
        }
        for (response in listOf(null, "bytes 0-3/10", "bytes 4-7/11", "bytes 5-7/10")) {
            val ranges = assertNotNull(MovieByteRanges.open(0, "bytes 0-3/10", { response }) { _, _, length -> length })
            val buffer = ByteArray(10)
            assertEquals(4, ranges.read(buffer, 0, 10))
            assertFailsWith<IOException> { ranges.read(buffer, 4, 6) }
        }
    }

    @Test fun earlyEndOfBodyIsRecoverableInsteadOfEndingTheMovie() {
        val ranges = assertNotNull(MovieByteRanges.open(0, "bytes 0-9/100", { error("no retry loop") }) { _, _, _ -> -1 })
        assertFailsWith<EOFException> { ranges.read(ByteArray(10), 0, 10) }
    }
}
