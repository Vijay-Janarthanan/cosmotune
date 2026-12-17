package com.cosmotune.video.player

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

internal class LocalSeekIndex(val positions: LongArray, val timesUs: LongArray) {
    fun duration(declaredUs: Long): Long =
        if (declaredUs > timesUs.last()) declaredUs else timesUs.last() + timesUs.last() / timesUs.lastIndex
}

/** Fallback for downloaded WebM/MKV files with no Cues. Skip encoded blocks by size,
 * never search compressed bytes for a marker. Decline malformed or unbounded indexes. */
internal object MatroskaClusters {
        private const val SEGMENT = 0x18538067L
        private const val INFO = 0x1549A966L
        private const val SCALE = 0x2AD7B1L
        private const val CLUSTER = 0x1F43B675L
        private const val TIMESTAMP = 0xE7L

        fun read(file: File): LocalSeekIndex? = try {
            if (!file.isFile) null else RandomAccessFile(file, "r").use { input ->
                var scaleNs = 1_000_000L
                val times = ArrayList<Long>()
                val offsets = ArrayList<Long>()
                var budget = 40_000
                fun scan(end: Long, parent: Long) {
                    while (input.filePointer < end) {
                        require(--budget > 0 && !Thread.currentThread().isInterrupted)
                        val position = input.filePointer
                        val id = input.variable(id = true)
                        val size = input.variable(id = false)
                        val start = input.filePointer
                        if (size < 0) require(id == SEGMENT && parent == 0L)
                        require(start <= end && size <= end - start)
                        val next = if (size < 0) end else start + size
                        when {
                            parent == 0L && id == SEGMENT -> scan(next, id)
                            parent == SEGMENT && (id == CLUSTER || id == INFO) -> {
                                val before = times.size
                                scan(next, id)
                                if (id == CLUSTER) {
                                    require(times.size > before)
                                    offsets += position
                                }
                            }
                            parent == INFO && id == SCALE -> {
                                require(times.isEmpty())
                                scaleNs = input.unsigned(size)
                                require(scaleNs > 0)
                            }
                            parent == CLUSTER && id == TIMESTAMP -> {
                                val value = input.unsigned(size)
                                require(value <= Long.MAX_VALUE / scaleNs)
                                val timeUs = value * scaleNs / 1_000
                                require(timeUs > (times.lastOrNull() ?: -1L))
                                times += timeUs
                                return
                            }
                        }
                        input.seek(next)
                    }
                }
                scan(input.length(), 0)
                if (times.size < 2) null else LocalSeekIndex(offsets.toLongArray(), times.toLongArray())
            }
        } catch (_: IOException) { null }
          catch (_: SecurityException) { null }
          catch (_: IllegalArgumentException) { null }

        private fun RandomAccessFile.unsigned(length: Long): Long {
            require(length in 1L..8L)
            var value = 0L
            repeat(length.toInt()) { value = (value shl 8) or readUnsignedByte().toLong() }
            require(value >= 0)
            return value
        }

        private fun RandomAccessFile.variable(id: Boolean): Long {
            val first = readUnsignedByte()
            val marker = Integer.highestOneBit(first)
            require(marker != 0 && (!id || marker >= 16))
            val extra = 7 - Integer.numberOfTrailingZeros(marker)
            var value = (if (id) first else first xor marker).toLong()
            repeat(extra) { value = (value shl 8) or readUnsignedByte().toLong() }
            return if (!id && value == (1L shl (7 * (extra + 1))) - 1) -1 else value
        }
}
