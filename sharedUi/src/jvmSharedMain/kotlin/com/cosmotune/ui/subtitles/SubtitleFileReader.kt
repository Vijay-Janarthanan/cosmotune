package com.cosmotune.ui.subtitles

import java.io.File
import java.net.URI
import java.util.zip.GZIPInputStream

private const val MAX_FILE_BYTES = 8 * 1024 * 1024

/**
 * A subtitle file's text: from the web, or from a path or `file:` address on this device (gzip is opened). Blocks, so call it off the
 * main thread. Gives up on a file over 8 MB.
 */
fun readSubtitleFileText(address: String): String {
    val bytes = when {
        address.startsWith("http://") || address.startsWith("https://") -> {
            val connection = URI(address).toURL().openConnection().apply {
                connectTimeout = 15_000; readTimeout = 20_000; setRequestProperty("User-Agent", "Cosmotune")
            }
            connection.getInputStream().use { it.readNBytes(MAX_FILE_BYTES) }
        }
        address.startsWith("file:") -> File(URI(address)).inputStream().use { it.readNBytes(MAX_FILE_BYTES) }
        else -> File(address).inputStream().use { it.readNBytes(MAX_FILE_BYTES) }
    }
    val plain = if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) GZIPInputStream(bytes.inputStream()).use { it.readNBytes(MAX_FILE_BYTES * 2) } else bytes
    return String(plain, Charsets.UTF_8)
}
