package com.cosmotune.music.desktop

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Optional read-only device test. No playback requests, output device, library edits or scrobbles. */
class LocalSongDecodeTest {
    @Test fun localTrackDecodesBeforeAndAfterASeek() {
        val path = System.getenv("COSMOTUNE_TEST_LOCAL_TRACK") ?: return
        require(File(path).isFile)
        val decoder = DesktopAudioDecoder()
        try {
            decoder.open(path, requested = DesktopPcmFormat(48_000, 2, 4, true)).getOrThrow()
            val format = decoder.outputFormat
            fun sample() {
                var peak = 0f
                var frames = 0
                while (frames < format.sampleRate * 5) {
                    val block = assertNotNull(decoder.readSamples())
                    for (value in block) {
                        assertTrue(value.isFinite())
                        peak = maxOf(peak, abs(value))
                    }
                    frames += block.size / format.channels
                }
                assertTrue(peak > .0001f)
                println("Decoded $frames frames at ${format.sampleRate} Hz with ${format.channels} channels")
            }
            sample()
            assertTrue(decoder.seek(30_000_000L))
            sample()
        } finally { decoder.close() }
    }
}
