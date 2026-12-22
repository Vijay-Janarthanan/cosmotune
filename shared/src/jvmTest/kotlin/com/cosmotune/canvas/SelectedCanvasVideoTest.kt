package com.cosmotune.canvas

import com.cosmotune.music.data.canvas.CanvasArtwork
import com.cosmotune.music.data.canvas.CanvasVideoPicks
import com.cosmotune.music.data.canvas.OpenCanvasProvider
import com.cosmotune.music.data.canvas.SelectedCanvasVideo
import com.cosmotune.music.data.canvas.refreshCanvasVideo
import com.cosmotune.video.model.StreamSet
import com.cosmotune.video.signed.SignedPlayback
import com.cosmotune.video.signed.SignedPlayerClient
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.source.VideoSourceError
import com.opencanvas.core.models.OpenCanvasResolution
import com.opencanvas.core.models.SyncStage
import com.opencanvas.core.stream.SyncOffset
import com.opencanvas.core.stream.SyncStore
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SelectedCanvasVideoTest {
    private val title = "Dekho Na"
    private val artist = "Alka Yagnik, Udit Narayan"
    private val recording = "spmrzwUtG8U"
    private val id = "aYm91X8ZTGw"
    private val now = FakeVideoSource.NOW_MS
    private val quality = OpenCanvasResolution.HD_720P
    private val headers = mapOf("User-Agent" to "Video", "Origin" to "https://www.youtube.com", "Referer" to "https://www.youtube.com/")
    private val set = FakeVideoSource.streamSetFor(assertNotNull(FakeVideoSource.sampleItem("fakevideo01")), now)
        .copy(requestHeaders = headers + mapOf("Cookie" to "private", "Authorization" to "private"))
    private var account: Pair<Long, String?>? = 1L to "channel"
    private var pick: String? = id

    private fun result(videoId: String = id, formats: StreamSet = set, client: SignedPlayerClient = SignedPlayerClient.WEB, status: String = "OK") =
        SignedPlayback(client, buildJsonObject {
            putJsonObject("videoDetails") { put("videoId", videoId) }
            putJsonObject("playabilityStatus") { put("status", status) }
        }, formats)

    private fun selection(resolve: suspend (String, Set<SignedPlayerClient>) -> SignedPlayback) =
        SelectedCanvasVideo(title, artist, id, { pick }, { account }, resolve, { now })

    @Test fun onlyActiveManualSelectionsCanUseAnExistingVideoSession() = runTest {
        assertNull(SelectedCanvasVideo.forLookup(title, artist, null, background = false))
        assertNull(SelectedCanvasVideo.forLookup(title, artist, CanvasVideoPicks.NO_VIDEO, background = false))
        assertNull(SelectedCanvasVideo.forLookup(title, artist, id, background = true))
        account = null
        var calls = 0
        assertNull(selection { _, _ -> calls++; result() }.stream(quality))
        assertEquals(0, calls)
    }

    @Test fun savedMapKeepsItsExactPickTimingAndVideoHeadersAfterAnonymousFailure() = runTest {
        val directory = Files.createTempDirectory("selected-video").toFile()
        try {
            SyncStore(directory).put(recording, id, SyncOffset(1_350L, 0.90))
            val chosen = selection { requested, _ ->
                assertEquals(id, requested)
                result()
            }
            val track = assertNotNull(chosen.track(recording, quality, directory))
            assertEquals(id, track.videoId)
            assertEquals(1_350L, track.syncMap().offsetNear(19_000L))
            assertEquals(SyncStage.MEASURED, track.syncStage)
            assertEquals(headers, track.videoHeaders)
            assertEquals(set.videoOnly.single { it.itag == 136 }.url, track.videoStreamUrl)
            val other = assertNotNull(selection { _, _ -> result() }.track("other", quality, directory))
            assertEquals(SyncStage.NONE, other.syncStage)
            assertEquals(0L, other.syncMap().offsetNear(19_000L))
            assertNull(SyncStore(directory).verifiedVideoFor(recording))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun rejectsWrongVideoExpiredAddressOrChangeOfAccountChannelOrPick() = runTest {
        assertNull(selection { _, _ -> result("another") }.stream(quality))
        assertNull(selection { _, _ -> result(status = "UNPLAYABLE") }.stream(quality))
        assertNull(selection { _, _ -> result(formats = set.copy(expiresAtMs = now)) }.stream(quality))
        assertNull(selection { _, _ -> account = 2L to "channel"; result() }.stream(quality))
        assertNull(selection { _, _ -> account = 2L to "other"; result() }.stream(quality))
        assertNull(selection { _, _ -> pick = "another"; result() }.stream(quality))
        pick = id
        assertFailsWith<CancellationException> { selection { _, _ -> throw CancellationException() }.stream(quality) }
    }

    @Test fun failedOpenGetsADifferentRenditionOfTheSameSelection() = runTest {
        var calls = 0
        val chosen = selection { requested, refused ->
            assertEquals(id, requested)
            if (++calls == 1) result() else {
                assertEquals(setOf(SignedPlayerClient.WEB), refused)
                result(client = SignedPlayerClient.TV_OLD)
            }
        }
        val first = assertNotNull(chosen.stream(quality))
        val canvas = CanvasArtwork(first.url, videoId = id, selection = chosen)
        val retry = assertNotNull(refreshCanvasVideo(canvas, first.url))
        assertNotEquals(first.url, retry.url)
        assertEquals(set.muxed.single().url, retry.url)
        assertEquals(headers, retry.headers)
        assertEquals(2, calls)
    }

    @Test fun verificationStopsRetriesAndLeavesThePersistedPickIntact() = runTest {
        val directory = Files.createTempDirectory("canvas-picks").toFile()
        try {
            CanvasVideoPicks.keepIn(directory)
            CanvasVideoPicks.set(title, artist, id)
            var calls = 0
            val chosen = selection { _, _ -> calls++; throw VideoSourceError.BotCheck("verification") }
            assertNull(chosen.stream(quality))
            assertNull(chosen.stream(quality))
            assertTrue(chosen.verificationRequired)
            assertEquals(1, calls)
            OpenCanvasProvider.playbackFailed(CanvasArtwork("unavailable", videoId = id, selection = chosen))
            assertEquals(OpenCanvasProvider.Lookup.VERIFICATION_REQUIRED,
                OpenCanvasProvider.status.value[OpenCanvasProvider.lookupKey(title, artist)])
            CanvasVideoPicks.keepIn(null)
            assertNull(CanvasVideoPicks.pick(title, artist))
            CanvasVideoPicks.keepIn(directory)
            assertEquals(id, CanvasVideoPicks.pick(title, artist))
        } finally {
            CanvasVideoPicks.keepIn(null)
            directory.deleteRecursively()
        }
    }
}
