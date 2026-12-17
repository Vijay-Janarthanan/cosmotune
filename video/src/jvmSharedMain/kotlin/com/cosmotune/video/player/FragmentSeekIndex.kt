package com.cosmotune.video.player

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Local fMP4 without an mfra or sidx. Only seek to actual moof headers with a matching
 * track's tfdt decode time. Never guess a byte offset from the average bitrate. */
internal object FragmentSeekIndex {
    private data class Track(var id: Int = 0, var scale: Long = 0, var video: Boolean = false)

    fun read(file: File): LocalSeekIndex? = try {
        if (!file.isFile) null else RandomAccessFile(file, "r").use { input ->
            var selected: Track? = null
            val positions = mutableListOf<Long>()
            val times = mutableListOf<Long>()
            var budget = 50_000
            fun scan(end: Long, parent: String, track: Track? = null, fragment: Long = 0L) {
                while (input.filePointer < end) {
                    val offset = input.filePointer
                    require(--budget > 0 && !Thread.currentThread().isInterrupted && end - offset >= 8)
                    val size = input.readInt().toLong() and 0xffff_ffffL
                    val type = String(ByteArray(4).also(input::readFully), Charsets.ISO_8859_1)
                    val length = when (size) {
                        0L -> end - offset
                        1L -> input.readLong()
                        else -> size
                    }
                    val body = input.filePointer
                    require(length >= body - offset && length <= end - offset)
                    val next = offset + length
                    fun version(): Int {
                        require(next - body >= 4)
                        return (input.readInt() ushr 24).also { require(it in 0..1) }
                    }
                    fun field(pos: Long): Int {
                        require(pos <= next - body - 4)
                        input.seek(body + pos)
                        return input.readInt()
                    }
                    when {
                        parent.isEmpty() && type == "moov" -> scan(next, type)
                        parent == "moov" && type == "trak" -> {
                            val candidate = Track()
                            scan(next, type, candidate)
                            if (candidate.id > 0 && candidate.scale > 0 && (selected == null || candidate.video)) selected = candidate
                        }
                        parent == "trak" && type == "tkhd" -> track!!.id = field(if (version() == 0) 12 else 20)
                        parent == "trak" && type == "mdia" -> scan(next, type, track)
                        parent == "mdia" && type == "mdhd" -> track!!.scale = field(if (version() == 0) 12 else 20).toLong() and 0xffff_ffffL
                        parent == "mdia" && type == "hdlr" -> track!!.video = field(8) == 0x76696465
                        parent.isEmpty() && type == "moof" && selected != null -> scan(next, type, fragment = offset)
                        parent == "moof" && type == "traf" -> scan(next, type, Track(), fragment)
                        parent == "traf" && type == "tfhd" -> track!!.id = field(4)
                        parent == "traf" && type == "tfdt" && track?.id == selected?.id -> {
                            val ticks = if (version() == 0) field(4).toLong() and 0xffff_ffffL else {
                                require(next - body >= 12)
                                input.readLong()
                            }
                            require(ticks in 0L..Long.MAX_VALUE / 1_000_000)
                            val timeUs = ticks * 1_000_000 / selected!!.scale
                            require(timeUs > (times.lastOrNull() ?: -1) && fragment > (positions.lastOrNull() ?: -1))
                            times += timeUs
                            positions += fragment
                        }
                    }
                    input.seek(next)
                }
            }
            scan(input.length(), "")
            if (times.size < 2) null else LocalSeekIndex(positions.toLongArray(), times.toLongArray())
        }
    } catch (_: IOException) { null }
      catch (_: IllegalArgumentException) { null }
      catch (_: SecurityException) { null }
}
