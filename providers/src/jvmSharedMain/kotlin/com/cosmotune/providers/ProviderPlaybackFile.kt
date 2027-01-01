package com.cosmotune.providers

import com.cosmotune.audio.DeliveredAudio
import com.cosmotune.music.data.downloads.ValidatedMusicTransfer
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlinx.serialization.json.*
import okhttp3.Response

/**
 * Read-only view of a seekable recording for the SDK's playback operation.
 * Keep only its opening bytes. Later requests use the provider's own transport
 * and the same rendition. No signed URL, headers or partial file go to a player.
 */
internal class ProviderPlaybackFile private constructor(
    val path: File, val size: Long, val info: ProviderMediaInfo, val head: ByteArray,
    private val url: String, private val headers: JsonObject, private val validator: String?,
) {
    fun copyRange(network: ProviderNetwork, start: Long, end: Long, out: OutputStream, onProgress: () -> Unit = {}) {
        require(start in 0..end && end < size)
        if (start < head.size) {
            out.write(head, start.toInt(), minOf(head.size.toLong(), end + 1).toInt() - start.toInt())
            out.flush()
            onProgress()
        }
        var next = maxOf(start, head.size.toLong())
        if (next > end) return
        // An open-ended decoder read can outlive the transport's per-call timeout.
        // Bound the amount requested upstream and revalidate every continuation.
        val buffer = ByteArray(BLOCK)
        while (next <= end) {
            check(!network.isCancelled)
            val last = minOf(end, next + TRANSFER_WINDOW - 1)
            network.withResponse(url, range(headers, next, last, validator), media = true) { response ->
                require(validate(response, next, last, size) == size && identity(response) == validator) {
                    "Provider audio changed while streaming"
                }
                val input = response.body.byteStream()
                var remaining = last - next + 1
                while (remaining > 0) {
                    check(!network.isCancelled)
                    val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    require(read > 0) { "Incomplete provider audio range" }
                    out.write(buffer, 0, read)
                    out.flush()
                    onProgress()
                    remaining -= read
                }
            }
            next = last + 1
        }
    }

    fun materialize(network: ProviderNetwork, progress: (Long, Long?) -> Unit) {
        ProviderMediaTransfer(network, size).download(url, path, headers, null, progress)
        require(path.length() == size) { "Provider audio changed during preparation" }
    }

    companion object {
        private const val BLOCK = 65536
        private const val TRANSFER_WINDOW = 2L * 1024 * 1024
        private val contentRange = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")
        private fun identity(response: Response) =
            response.header("ETag")?.takeIf { it.startsWith('"') && it.endsWith('"') }
                ?: response.header("Last-Modified")

        private fun range(headers: JsonObject, start: Long, end: Long, tag: String? = null) = buildJsonObject {
            putJsonObject("headers") {
                headers.forEach { (name, value) ->
                    if (!name.equals("range", true) && !name.equals("if-range", true)) put(name, value)
                }
                put("Range", "bytes=$start-$end")
                if (tag != null) put("If-Range", tag)
            }
        }

        private fun validate(response: Response, start: Long, end: Long, maximum: Long): Long {
            require(response.code == 206 && response.header("Content-Encoding").orEmpty().let { it.isEmpty() || it.equals("identity", true) })
            val fields = requireNotNull(contentRange.matchEntire(response.header("Content-Range").orEmpty())).groupValues
            val size = fields[3].toLong()
            val last = minOf(end, size - 1)
            require(size in 1..maximum && start <= last && fields[1].toLong() == start && fields[2].toLong() == last)
            val count = response.body.contentLength()
            require(count < 0 || count == last - start + 1)
            return size
        }

        /** A server ignoring Range still gets only one request. Use its original response for file preparation. */
        fun open(network: ProviderNetwork, url: String, path: File, headers: JsonObject, maximum: Long,
                 allowM4a: Boolean, progress: (Long, Long?) -> Unit): ProviderPlaybackFile? {
            val last = minOf(maximum, BLOCK.toLong()) - 1
            return network.withResponse(url, range(headers, 0, last), media = true) { response ->
                if (response.code == 200) {
                    ValidatedMusicTransfer(exchange = { fields, consume ->
                        require(fields.isEmpty())
                        consume(response)
                    }, checkCancelled = { check(!network.isCancelled) }, protect = { it.ownerOnly() },
                        maxBytes = maximum).download(url, path, progress)
                    return@withResponse null
                }
                if (response.code == 416 || response.code == 405) return@withResponse null
                val size = validate(response, 0, last, maximum)
                val head = response.body.source().readByteArray(minOf(size, last + 1))
                if (head.size.toLong() == size) {
                    path.outputStream().use { it.write(head) }
                    path.ownerOnly()
                    return@withResponse null
                }
                val tag = identity(response)
                val info = parse(head, size, allowM4a) { offset, end ->
                    network.withResponse(url, range(headers, offset, end, tag), media = true) { tail ->
                        require(validate(tail, offset, end, size) == size && identity(tail) == tag)
                        tail.body.source().readByteArray(end - offset + 1)
                    }
                } ?: return@withResponse null
                ProviderPlaybackFile(path, size, info, head, url, headers, tag)
            }
        }

        // Confirm the format and duration from the actual STREAMINFO or movie box.
        // Don't treat an extension, a declared tier or an MP4 wrapper as a codec.
        private fun parse(head: ByteArray, size: Long, allowM4a: Boolean, read: (Long, Long) -> ByteArray): ProviderMediaInfo? {
            if (head.size < 42) return null
            val data = ByteBuffer.wrap(head)
            val audio: DeliveredAudio
            val ms: Long
            when {
                data.getInt(0) == 0x664c6143 && (data.getInt(4) and Int.MAX_VALUE) == 34 -> {
                    audio = DeliveredAudio.inspect(head) ?: return null
                    val samples = data.getLong(18) and 0xfffffffffL
                    ms = samples * 1000 / (audio.sampleRate ?: return null)
                }
                allowM4a && data.getInt(4) == 0x66747970 -> {
                    val movie = movieHeader(head, size, read) ?: return null
                    val text = String(movie, Charsets.ISO_8859_1)
                    if (listOf("enca", "sinf", "pssh", "vide", "mvex").any { it in text }) return null
                    val mvhd = text.indexOf("mvhd")
                    if (mvhd < 4 || mvhd + 36 > movie.size) return null
                    val version = movie[mvhd + 4].toInt()
                    if (version !in 0..1) return null
                    val metadata = ByteBuffer.wrap(movie)
                    val scale = metadata.getInt(mvhd + if (version == 1) 24 else 16)
                    val ticks = if (version == 1) metadata.getLong(mvhd + 28) else metadata.getInt(mvhd + 20).toLong()
                    if (scale <= 0 || ticks !in 1..Long.MAX_VALUE / 1000) return null
                    ms = ticks * 1000 / scale
                    audio = DeliveredAudio.inspect(head.copyOf(8) + movie) ?: return null
                    if (audio.codec !in setOf("alac", "aac")) return null
                }
                else -> return null
            }
            if (ms !in 1000..86_400_000 || (audio.sampleRate ?: 0) !in 8_000..768_000 ||
                (audio.channels ?: 0) !in 1..8 || audio.lossless == true && (audio.bitsPerSample ?: 0) !in 8..32) return null
            return ProviderMediaInfo(audio.codec ?: return null, audio.sampleRate ?: return null,
                audio.channels ?: return null, audio.bitsPerSample ?: 0, ms, size * 8000 / ms, audio.container)
        }

        private fun movieHeader(head: ByteArray, size: Long, read: (Long, Long) -> ByteArray): ByteArray? {
            val data = ByteBuffer.wrap(head)
            var offset = 0L
            repeat(16) {
                if (offset + 8 > head.size) {
                    // Non-fast-start M4A. Only fetch a bounded metadata tail after mdat.
                    if (size - offset !in 8..512L * 1024) return null
                    val tail = read(offset, size - 1)
                    return tail.takeIf { ByteBuffer.wrap(it).getInt(4) == 0x6d6f6f76 }
                }
                val pos = offset.toInt()
                val length = data.getInt(pos).toLong() and 0xffffffffL
                if (length < 8 || length > size - offset) return null
                if (data.getInt(pos + 4) == 0x6d6f6f76) {
                    if (length > 512L * 1024) return null
                    return if (offset + length <= head.size) head.copyOfRange(pos, pos + length.toInt())
                        else read(offset, offset + length - 1)
                }
                offset += length
            }
            return null
        }
    }
}
