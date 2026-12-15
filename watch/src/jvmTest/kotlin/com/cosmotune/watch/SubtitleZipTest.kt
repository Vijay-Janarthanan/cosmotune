package com.cosmotune.watch

import com.cosmotune.watch.player.SubtitleZip
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SubtitleZipTest {
    private fun zip(vararg files: Pair<String, String>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z -> files.forEach { (name, text) -> z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() } }
    }.toByteArray()

    @Test fun theSubtitleInsideAZipIsTakenOut() {
        val (format, bytes) = SubtitleZip.subtitleIn(zip("readme.txt" to "hello", "Film.en.srt" to "1\n00:00:01,000 --> 00:00:02,000\nHi\n"))!!
        assertEquals("srt", format)
        assertEquals("1\n00:00:01,000 --> 00:00:02,000\nHi\n", String(bytes))
    }

    @Test fun aZipWithNoSubtitleGivesNothingAndPlainTextIsNotAZip() {
        assertNull(SubtitleZip.subtitleIn(zip("readme.txt" to "hello")))
        assertNull(SubtitleZip.subtitleIn("WEBVTT\n".toByteArray()))
    }

    @Test fun aZipLinkIsKnownByItsFormatOrAddress() {
        assertEquals(true, SubtitleZip.looksZipped("zip", "https://x/sub"))
        assertEquals(true, SubtitleZip.looksZipped(null, "https://x/Film.en.zip?token=1"))
        assertEquals(false, SubtitleZip.looksZipped("srt", "https://x/Film.srt"))
    }
}
