package com.cosmotune.music.widget

import com.cosmotune.music.data.model.Song
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewRecoveryTest {
    private val song = Song("abc_def-123", "Track", "Artist", null)

    @Test fun retriesOneUnstartedRecordingAndReportsOnlyTypes() = runBlocking {
        val attempts = mutableListOf<Boolean>()
        val messages = mutableListOf<String>()
        previewWithRecovery(song, { messages += it }) { alternate, started ->
            attempts += alternate
            if (!alternate) throw IOException("secret-url", IllegalArgumentException("secret-header"))
            started()
        }
        assertEquals(listOf(false, true), attempts)
        assertEquals(listOf("IOException / IllegalArgumentException"), messages)
    }

    @Test fun doesNotRestartAfterPlaybackOrCancellationOrSubstituteVideos() = runBlocking {
        for (case in listOf("playing", "cancelled", "video", "missing artist")) {
            var calls = 0
            val item = song.copy(isVideo = case == "video", artist = if (case == "missing artist") "" else song.artist)
            val result = runCatching {
                previewWithRecovery(item, {}) { _, started ->
                    calls++
                    if (case == "playing") started()
                    if (case == "cancelled") throw CancellationException()
                    throw IOException()
                }
            }
            assertTrue(result.isFailure)
            assertEquals(1, calls)
        }
    }
}
