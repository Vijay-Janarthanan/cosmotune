package com.cosmotune.music.desktop

import com.cosmotune.music.data.innertube.StreamResolver
import com.cosmotune.music.data.innertube.PlaybackRoutes
import com.cosmotune.music.playback.recovery.PlaybackFailures
import okhttp3.Request
import java.io.EOFException
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Reads a remote file in bounded windows rather than as one open-ended request. */
internal class DesktopRangeStream(
    private val url: String,
    private val headers: Map<String, String> = emptyMap(),
    private val windowBytes: Int = DEFAULT_WINDOW,
) {

    /** Total length in bytes, or -1 until the first response has stated one. */
    var length: Long = -1L
        private set

    private var position = 0L
    private var window = ByteArray(0)

    /** Where [window] starts in the file; -1 when nothing is held. */
    private var windowStart = -1L

    /**
     * Why the last window could not be fetched, or null when it was. A failed fetch ends the read
     * exactly as the end of the file does, so the decoder asks this to tell the two apart.
     */
    @Volatile var failure: java.io.IOException? = null
        private set

    /** Where the next read will come from. */
    fun position(): Long = position

    fun seek(offset: Long) {
        position = offset.coerceAtLeast(0)
    }

    /**
     * Fills up to [count] bytes at the current position, returning how many — or -1 at the end of
     * the file.
     */
    fun read(into: ByteArray, count: Int): Int {
        if (count <= 0) return 0
        if (length >= 0 && position >= length) return -1
        if (!holds(position) && !fetchWindowFor(position)) return -1
        val offset = (position - windowStart).toInt()
        val available = window.size - offset
        if (available <= 0) return -1
        val taken = minOf(count, available)
        System.arraycopy(window, offset, into, 0, taken)
        position += taken
        return taken
    }

    private fun holds(at: Long): Boolean =
        windowStart >= 0 && at >= windowStart && at < windowStart + window.size

    /** Fetches the window containing [at]. */
    private fun fetchWindowFor(at: Long): Boolean {
        // A CDN can cap its window below the requested size, including after a seek.
        // Starting at the missing byte ensures even the shortest valid answer covers it.
        val start = at
        val end = start + windowBytes - 1
        val request = Request.Builder().url(url).apply {
            if (headers.keys.none { it.equals("User-Agent", true) } && !url.contains("googlevideo.com"))
                header("User-Agent", "Cosmotune/1.0 (https://github.com/Vijay-Janarthanan/cosmotune; audio playback)")
            headers.forEach { (name, value) -> header(name, value) }
        }.header("Range", "bytes=$start-$end")
            .header("Accept-Encoding", "identity").build()
        val client = PlaybackRoutes.clientFor(url)
        repeat(2) { attempt ->
            try {
                val call = client.newCall(request)
                call.timeout().timeout(20, TimeUnit.SECONDS)
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        if (attempt == 0 && PlaybackFailures.retryRange(status = response.code,
                                retryAfter = response.header("Retry-After") != null)) return@repeat
                        failure = DesktopStreamException("range request answered ${response.code}", httpStatus = response.code)
                        StreamResolver.onPlaybackRefused(url, response.code)
                        return false
                    }
                    val stated = response.header("Content-Range")
                    val first = stated?.substringAfter("bytes ")?.substringBefore('-')?.trim()?.toLongOrNull()
                    if (response.code == 206 && first != start) throw IOException("Unexpected audio range")
                    val body = response.body
                    val source = body.source()
                    if (response.code == 200 && start > 0L) source.skip(start)
                    val expected = stated?.substringAfterLast('/')?.trim()?.toLongOrNull()
                        ?: if (response.code == 200) body.contentLength() else length
                    val bytes = source.readByteArrayAtMost(windowBytes)
                    if (bytes.isEmpty() && expected > at) throw EOFException("Truncated audio range")
                    if (expected < 0 && response.code == 206 && bytes.isEmpty()) throw EOFException("Empty audio range")
                    windowStart = start
                    length = if (expected < 0 && response.code == 200 && bytes.size < windowBytes) start + bytes.size else expected
                    window = bytes
                    failure = null
                    return holds(at)
                }
            } catch (e: IOException) {
                if (attempt == 0 && PlaybackFailures.retryRange(e)) return@repeat
                failure = DesktopStreamException(
                    "range request failed: ${e.javaClass.simpleName}",
                    network = PlaybackFailures.isNetworkException(e) || e is EOFException,
                    cause = e,
                )
                return false
            }
        }
        return false
    }

    private fun okio.BufferedSource.readByteArrayAtMost(limit: Int): ByteArray {
        val bytes = okio.Buffer()
        while (bytes.size < limit && read(bytes, limit - bytes.size) != -1L) { /* bounded read */ }
        return bytes.readByteArray()
    }

    private companion object {
        /** Comfortably inside what Google will serve. */
        const val DEFAULT_WINDOW = 512 * 1024
    }
}
