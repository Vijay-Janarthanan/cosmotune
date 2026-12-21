package com.cosmotune.video.player.android

import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException

/**
 * Some servers cap even an open-ended Range request. Media3 needs the bytes remaining in the whole
 * movie to locate its index, while OkHttp only knows the length of the current response body.
 * Continue only at a verified response boundary. A truncated body goes through Media3's retry policy.
 */
internal class MovieByteRanges private constructor(
    first: Part,
    private val reopen: (Long) -> String?,
    private val upstream: Reader,
) {
    fun interface Reader {
        fun read(buffer: ByteArray, offset: Int, length: Int): Int
    }

    private data class Part(val start: Long, val endExclusive: Long, val total: Long)

    private val total = first.total
    private var position = first.start
    private var endExclusive = first.endExclusive
    val length = total - position

    fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position == total) return -1
        if (position == endExclusive) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            val part = parse(reopen(position))
            if (part == null || part.start != position || part.total != total) throw IOException("Inconsistent movie range")
            endExclusive = part.endExclusive
        }
        val count = upstream.read(buffer, offset, minOf(length.toLong(), endExclusive - position).toInt())
        if (count < 0) throw EOFException("Incomplete movie range")
        position += count
        return count
    }

    companion object {
        private val bytes = Regex("""bytes\s+(\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)

        private fun parse(header: String?): Part? {
            val match = bytes.matchEntire(header?.trim() ?: return null) ?: return null
            val start = match.groupValues[1].toLongOrNull() ?: return null
            val last = match.groupValues[2].toLongOrNull() ?: return null
            val total = match.groupValues[3].toLongOrNull() ?: return null
            return if (start <= last && last < total) Part(start, last + 1, total) else null
        }

        fun contentRange(headers: Map<String, List<String>>): String? =
            headers.entries.firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }?.value?.singleOrNull()

        /** Without a known total, leave the original data source in charge of signalling EOF. */
        fun open(start: Long, header: String?, reopen: (Long) -> String?, upstream: Reader): MovieByteRanges? {
            val first = parse(header) ?: return null
            if (first.start != start) throw IOException("Movie range starts at the wrong position")
            return MovieByteRanges(first, reopen, upstream)
        }
    }
}
