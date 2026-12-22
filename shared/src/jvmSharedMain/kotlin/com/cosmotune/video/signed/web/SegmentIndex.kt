package com.cosmotune.video.signed.web

/**
 * Which moment of a track each of its bytes belongs to, read from the track's head: an MP4 file's `sidx` box or a WebM file's Cues.
 * A website stream is asked for by time and a player reads by byte, so this is what turns a jump in the file into a request.
 */
internal class SegmentIndex private constructor(private val bytes: LongArray, private val times: LongArray, private val endMs: Long) {
    class Segment(val startByte: Long, val startMs: Long, val endMs: Long)

    /** The segment [byte] lies in; null for a byte before the first one. */
    fun at(byte: Long): Segment? {
        val found = bytes.binarySearch(byte)
        val i = if (found >= 0) found else -found - 2
        if (i < 0) return null
        return Segment(bytes[i], times[i], if (i + 1 < times.size) times[i + 1] else maxOf(endMs, times[i] + 1))
    }

    companion object {
        /** The index in [head], a track's first bytes; null when it holds none that can be read. */
        fun of(head: ByteArray): SegmentIndex? = runCatching { sidx(head) ?: cues(head) }.getOrNull()

        private fun number(data: ByteArray, at: Int, size: Int): Long {
            var value = 0L
            for (i in at until at + size) value = (value shl 8) or (data[i].toLong() and 0xff)
            return value
        }

        private fun sidx(head: ByteArray): SegmentIndex? {
            var at = 0
            while (at + 8 <= head.size) {
                val size = number(head, at, 4)
                val type = String(head, at + 4, 4, Charsets.ISO_8859_1)
                if (size < 8) return null
                if (type != "sidx") {
                    if (at + size > head.size) return null
                    at += size.toInt()
                    continue
                }
                val wide = head[at + 8].toInt() == 1
                val timescale = number(head, at + 16, 4).takeIf { it > 0 } ?: return null
                val field = if (wide) 8 else 4
                var time = number(head, at + 20, field)
                var byte = at + size + number(head, at + 20 + field, field)
                val counts = at + 20 + 2 * field
                val count = number(head, counts + 2, 2).toInt()
                if (count == 0) return null
                val bytes = LongArray(count)
                val times = LongArray(count)
                for (i in 0 until count) {
                    val entry = counts + 4 + i * 12
                    val reference = number(head, entry, 4)
                    // An index of indexes is not something YouTube's tracks have.
                    if (reference and 0x80000000L != 0L) return null
                    bytes[i] = byte
                    times[i] = time * 1000 / timescale
                    byte += reference
                    time += number(head, entry + 4, 4)
                }
                return SegmentIndex(bytes, times, time * 1000 / timescale)
            }
            return null
        }

        private const val SEGMENT = 0x18538067L
        private const val INFO = 0x1549A966L
        private const val TICK = 0x2AD7B1L
        private const val CUES = 0x1C53BB6BL
        private const val CUE_POINT = 0xBBL
        private const val CUE_TIME = 0xB3L
        private const val CUE_POSITIONS = 0xB7L
        private const val CUE_CLUSTER = 0xF1L

        /** Calls [each] with the id, the content's start and its end (never past [end]) of every element from [from] on. */
        private inline fun elements(head: ByteArray, from: Int, end: Int, each: (id: Long, start: Int, end: Int) -> Unit) {
            var at = from
            while (at < end) {
                val idSize = Integer.numberOfLeadingZeros(head[at].toInt() and 0xff) - 23
                if (idSize > 4 || at + idSize >= end) return
                val id = number(head, at, idSize)
                at += idSize
                val sizeSize = Integer.numberOfLeadingZeros(head[at].toInt() and 0xff) - 23
                if (sizeSize > 8 || at + sizeSize > end) return
                val mask = (1L shl (7 * sizeSize)) - 1
                val size = number(head, at, sizeSize) and mask
                at += sizeSize
                val stop = if (size == mask || at + size > end) end else at + size.toInt()
                each(id, at, stop)
                at = stop
            }
        }

        private fun cues(head: ByteArray): SegmentIndex? {
            if (head.size < 4 || number(head, 0, 4) != 0x1A45DFA3L) return null
            var tick = 1_000_000L
            val points = ArrayList<Pair<Long, Long>>()
            elements(head, 0, head.size) { id, base, end ->
                if (id == SEGMENT) elements(head, base, end) { child, start, stop ->
                    if (child == INFO) elements(head, start, stop) { field, a, b -> if (field == TICK) tick = number(head, a, b - a) }
                    if (child == CUES) elements(head, start, stop) { point, a, b ->
                        if (point == CUE_POINT) {
                            var time = -1L
                            var cluster = -1L
                            elements(head, a, b) { field, c, d ->
                                if (field == CUE_TIME) time = number(head, c, d - c)
                                if (field == CUE_POSITIONS) elements(head, c, d) { inner, e, f -> if (inner == CUE_CLUSTER) cluster = number(head, e, f - e) }
                            }
                            if (time >= 0 && cluster >= 0) points += (base + cluster) to time
                        }
                    }
                }
            }
            if (points.isEmpty()) return null
            points.sortBy { it.first }
            return SegmentIndex(LongArray(points.size) { points[it].first }, LongArray(points.size) { points[it].second * tick / 1_000_000 }, 0)
        }
    }
}
