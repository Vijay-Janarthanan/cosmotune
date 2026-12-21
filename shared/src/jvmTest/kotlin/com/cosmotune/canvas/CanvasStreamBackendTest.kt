package com.cosmotune.canvas

import com.cosmotune.music.data.canvas.CanvasStreamBackend
import com.cosmotune.music.data.canvas.recoverCanvasStream
import com.opencanvas.core.stream.StreamInfo
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.source.VideoSourceError
import com.opencanvas.core.models.OpenCanvasResolution
import com.opencanvas.core.stream.StreamBackend
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CanvasStreamBackendTest {
    private val primary = object : StreamBackend {
        override suspend fun resolveVideo(videoId: String, resolution: OpenCanvasResolution) = null
    }
    private val id = "fakevideo01"
    private val now = FakeVideoSource.NOW_MS
    private val set = FakeVideoSource.streamSetFor(assertNotNull(FakeVideoSource.sampleItem(id)), now)
    private val quality = OpenCanvasResolution.HD_720P

    @Test fun expiredPrimaryAndFailedAudioStillUseAvailableVideoFormats() = runTest {
        val unavailable = object : StreamBackend {
            override suspend fun resolveVideo(videoId: String, resolution: OpenCanvasResolution) =
                StreamInfo("https://example.org/stale?expire=100")
            override suspend fun resolveAudio(videoId: String): Nothing = throw java.io.IOException("timed out")
        }
        var calls = 0
        val backend = CanvasStreamBackend(unavailable, { now }) { calls++; set }
        val video = assertNotNull(backend.resolveVideo(id, quality))
        assertTrue("stale" !in video.url)
        assertEquals(set.muxed.single().url, backend.resolveAudio(id)?.url)
        assertEquals(1, calls)
    }

    @Test fun individualUrlsCanExpireBeforeTheWholeAnswer() = runTest {
        val expired = "https://example.org/media?expire=100"
        val backend = CanvasStreamBackend(primary, { now }) {
            set.copy(videoOnly = set.videoOnly.map { it.copy(url = expired) },
                muxed = set.muxed.map { it.copy(url = expired) }, audio = emptyList())
        }
        assertNull(backend.resolveVideo(id, quality))
        assertNull(backend.resolveAudio(id))
    }

    @Test fun openingFailureGetsOneDifferentRenditionOfTheSameVideoWithItsOwnHeaders() = runTest {
        val failed = "https://example.test/1080"
        val alternative = StreamInfo("https://example.test/360", headers = mapOf("User-Agent" to "360"))
        var calls = 0
        val retry = recoverCanvasStream(id, failed) { videoId, size ->
            calls++
            assertEquals(id, videoId)
            assertEquals(OpenCanvasResolution.LOW_360P, size)
            alternative
        }
        assertEquals(1, calls)
        assertEquals(alternative, retry)
        assertNull(recoverCanvasStream(null, failed) { _, _ -> error("No song video") })
        assertNull(recoverCanvasStream(id, failed) { _, _ -> StreamInfo(failed) })
        assertNull(recoverCanvasStream(id, failed) { _, _ -> StreamInfo("https://example.test/360?expire=1") })
        assertNull(recoverCanvasStream(id, failed) { _, _ -> throw java.io.IOException("offline") })
    }

    @Test fun timingAndPictureShareOneFreshResultWithItsHeaders() = runTest {
        var calls = 0
        val backend = CanvasStreamBackend(primary, { now }) { calls++; delay(50); set }
        val timing = async { backend.resolveAudio(id) }
        val picture = async { backend.resolveVideo(id, quality) }
        assertEquals(set.muxed.single().url, timing.await()?.url)
        val video = assertNotNull(picture.await())
        assertTrue(video.height in 1..720)
        assertEquals(set.requestHeaders, video.headers)
        assertEquals(1, calls)
        backend.forget(id)
        backend.resolveVideo(id, quality)
        assertEquals(2, calls)
    }

    @Test fun verificationStopsFurtherAnonymousLookupsAndExpiredUrlsAreRejected() = runTest {
        var time = now
        var calls = 0
        val backend = CanvasStreamBackend(primary, { time }) {
            if (++calls == 1) throw VideoSourceError.BotCheck("unavailable")
            set.copy(expiresAtMs = now)
        }
        assertNull(backend.resolveAudio(id))
        backend.forget(id)
        assertNull(backend.resolveVideo("other", quality))
        assertEquals(1, calls)
        time += 130_000L
        assertNull(backend.resolveVideo(id, quality))
        assertEquals(2, calls)
    }
}
