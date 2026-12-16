package com.cosmotune.providers

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import kotlinx.serialization.json.*
import com.cosmotune.music.data.downloads.ValidatedMusicTransfer

/** Provider bytes keep their declared-host transport; range validation is shared with native downloads. */
internal class ProviderMediaTransfer(private val network: ProviderNetwork, private val maxBytes: Long = 512L * 1024 * 1024) {
    /** With [chunkSize], the recording is asked for one byte range at a time, as hosts that throttle whole-file requests expect. */
    fun download(url: String, destination: File, headers: JsonObject = JsonObject(emptyMap()),
        chunkSize: Long? = null, onProgress: (Long, Long?) -> Unit = { _, _ -> }): File =
        if (chunkSize != null) pieces(url, destination, headers, chunkSize, onProgress) else ValidatedMusicTransfer(
            exchange = { range, read -> network.withResponse(url, request(headers, range), media = true, consume = read) },
            checkCancelled = { check(!network.isCancelled) { "Provider media cancelled" } },
            protect = { it.ownerOnly() }, maxBytes = maxBytes,
        ).download(url, destination, onProgress)

    private fun request(headers: JsonObject, range: Map<String, String>) = buildJsonObject { putJsonObject("headers") {
        headers.forEach { (name, value) -> if (!name.equals("Range", true) && !name.equals("If-Range", true)) put(name, value) }
        range.forEach { (name, value) -> put(name, value) }
    } }

    private fun pieces(url: String, destination: File, headers: JsonObject, chunkSize: Long, onProgress: (Long, Long?) -> Unit): File {
        require(chunkSize > 0 && maxBytes > 0)
        val parent = requireNotNull(destination.parentFile)
        check(parent.isDirectory || parent.mkdirs()); parent.ownerOnly()
        val part = File(parent, destination.name + ".part")
        require(!Files.isSymbolicLink(part.toPath()))
        // Pieces are never resumed from an earlier attempt, so an old checkpoint must not vouch for these bytes.
        File(parent, destination.name + ".checkpoint").delete()
        try {
            var written = 0L
            var total: Long? = null
            var validator: String? = null
            FileOutputStream(part, false).use { output ->
                part.ownerOnly()
                while (total == null || written < total!!) {
                    check(!network.isCancelled) { "Provider media cancelled" }
                    val start = written
                    val last = start + chunkSize - 1
                    network.withResponse(url, request(headers, mapOf("Range" to "bytes=$start-$last")), media = true) { response ->
                        require(response.header("Content-Encoding").let { it == null || it.equals("identity", true) }) { "Download server encoded a byte range" }
                        val tag = response.header("ETag") ?: response.header("Last-Modified")
                        val expected: Long?
                        if (response.code == 200 && start == 0L) {
                            // The host ignored the range and sent the whole recording at once.
                            require(response.header("Content-Range") == null) { "Download server returned an unexpected content range" }
                            expected = response.body.contentLength().takeIf { it >= 0 }
                            require(expected == null || expected in 1..maxBytes) { "Music download exceeds its size limit" }
                        } else {
                            require(response.code == 206) { "Music download request failed" }
                            val range = RANGE.matchEntire(response.header("Content-Range").orEmpty())
                            require(range != null) { "Download server returned an invalid content range" }
                            val (first, end, size) = range.groupValues.drop(1).map { requireNotNull(it.toLongOrNull()) }
                            require(first == start && end in first..last && end < size) { "Download server returned a discontinuous media range" }
                            require(total == null || total == size) { "Music download changed between pieces" }
                            require(start == 0L || tag == validator) { "Music download changed between pieces" }
                            require(size <= maxBytes) { "Music download exceeds its size limit" }
                            expected = end - first + 1
                            total = size
                        }
                        validator = tag
                        var piece = 0L
                        response.body.byteStream().use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                check(!network.isCancelled) { "Provider media cancelled" }
                                val count = input.read(buffer)
                                if (count < 0) break
                                require(written <= maxBytes - count && (expected == null || piece <= expected - count)) { "Music download exceeds its declared length" }
                                output.write(buffer, 0, count); written += count; piece += count
                                onProgress(written, total ?: expected)
                            }
                        }
                        require(piece > 0 && (expected == null || piece == expected)) { "Music download ended early" }
                        if (response.code == 200) total = written
                    }
                }
                output.fd.sync()
            }
            check(!network.isCancelled) { "Provider media cancelled" }
            ProviderStore.move(part, destination)
            destination.ownerOnly()
            return destination
        } finally { part.delete() }
    }

    private companion object { val RANGE = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)") }
}
