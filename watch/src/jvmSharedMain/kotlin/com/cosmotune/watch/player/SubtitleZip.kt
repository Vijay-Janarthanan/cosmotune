package com.cosmotune.watch.player

import java.util.zip.ZipInputStream

/**
 * Subtitles that come packed in a ZIP (as some subtitle sites and add-ons send them): the player cannot read a ZIP, so the
 * first subtitle file inside is taken out and played from this device instead.
 */
object SubtitleZip {
    private val FORMATS = setOf("srt", "vtt", "ass", "ssa")
    private const val MAX_BYTES = 8 * 1024 * 1024

    /** Whether a subtitle with [format] at [url] is a ZIP to unpack first. */
    fun looksZipped(format: String?, url: String?): Boolean =
        format.equals("zip", ignoreCase = true) || url?.substringBefore('?')?.lowercase()?.endsWith(".zip") == true

    fun isZip(bytes: ByteArray) = bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
        bytes[2] == 3.toByte() && bytes[3] == 4.toByte()

    /** The first subtitle file in the ZIP [bytes] as its format ("srt") and contents, or null when it is not a ZIP or holds none. */
    fun subtitleIn(bytes: ByteArray): Pair<String, ByteArray>? {
        if (!isZip(bytes)) return null
        return runCatching {
            ZipInputStream(bytes.inputStream()).use { zip ->
                generateSequence { zip.nextEntry }.forEach { entry ->
                    val format = entry.name.substringAfterLast('.', "").lowercase()
                    if (!entry.isDirectory && format in FORMATS) return@runCatching format to zip.readNBytes(MAX_BYTES)
                }
                null
            }
        }.getOrNull()
    }
}
