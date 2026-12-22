package com.cosmotune.video.signed.web

import com.cosmotune.video.signed.FakeSignedHttp
import com.cosmotune.video.signed.PlayerJson
import com.cosmotune.video.signed.SignedFixtures
import com.cosmotune.video.signed.SignedPlayback
import com.cosmotune.video.signed.SignedPlayerClient
import com.cosmotune.video.signed.SignedPlayerResolver
import com.cosmotune.video.signed.VideoMediaCheck
import com.cosmotune.video.signed.web.WebStreams.readsWebStreams
import com.metrolist.innertubex.sabr.SabrBootstrap
import com.metrolist.innertubex.sabr.SabrChunk
import com.metrolist.innertubex.sabr.SabrFailureKind
import com.metrolist.innertubex.sabr.SabrProtocolException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request

class WebLadderTest {
    private val picture = FakeTrack()
    private val sound = FakeTrack(size = 300)
    private val started = CopyOnWriteArrayList<Pair<SabrBootstrap, Boolean>>()
    private var refuse = false
    private val transport = WebTransport { session: SabrBootstrap, isPicture: Boolean, startMs: Long, _: () -> Long ->
        started += session to isPicture
        val chunks: Flow<SabrChunk> = if (refuse) flow { throw SabrProtocolException("reload", SabrFailureKind.RELOAD_PLAYER) } else (if (isPicture) picture else sound).from(startMs).asFlow()
        chunks
    }
    private val client = OkHttpClient.Builder().readsWebStreams().build()

    /** A website answer: one combined stream with an address, the full qualities without one, and the streaming address. */
    private fun website() = """
        {"playabilityStatus":{"status":"OK"},
         "videoDetails":{"videoId":"fakevideo01","title":"A film","author":"Me","channelId":"UCme","lengthSeconds":"200"},
         "playerConfig":{"mediaCommonConfig":{"mediaUstreamerRequestConfig":{"videoPlaybackUstreamerConfig":"AAECAw=="}}},
         "streamingData":{"expiresInSeconds":"21540","serverAbrStreamingUrl":"https://r1.googlevideo.com/videoplayback?expire=1800021540&sabr=1&n=throttled",
           "formats":[{"itag":18,"url":"https://r1.googlevideo.com/videoplayback?expire=1800021540&itag=18","mimeType":"video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"","width":640,"height":360,"fps":30,"bitrate":500000}],
           "adaptiveFormats":[
             {"itag":137,"mimeType":"video/mp4; codecs=\"avc1.640028\"","width":1920,"height":1080,"fps":30,"bitrate":4000000,"contentLength":"${picture.length}","lastModified":"1700000000000001","approxDurationMs":"${picture.durationMs}","initRange":{"start":"0","end":"87"},"indexRange":{"start":"88","end":"599"}},
             {"itag":136,"mimeType":"video/mp4; codecs=\"avc1.4d401f\"","width":1280,"height":720,"fps":30,"bitrate":2000000,"contentLength":"${picture.length}","lastModified":"1700000000000002","approxDurationMs":"${picture.durationMs}"},
             {"itag":140,"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":130000,"audioSampleRate":"44100","audioChannels":2,"contentLength":"${sound.length}","lastModified":"1700000000000003","approxDurationMs":"${sound.durationMs}"}
           ]}}
    """.trimIndent()

    private suspend fun answer(http: FakeSignedHttp, check: VideoMediaCheck? = null): SignedPlayback =
        SignedPlayerResolver(SignedFixtures.session(), { SignedFixtures.scope() }, http, { video, _ -> com.cosmotune.music.data.innertube.potoken.SessionBoundTokens.Tokens("cGxheWVy", "c3RyZWFt") },
            com.cosmotune.video.signed.FakeCipher(), { SignedFixtures.NOW_MS }, mediaCheck = check, webLadder = WebLadder(transport)).resolve("fakevideo01", SignedPlayerClient.SIGNED)

    private fun read(url: String, range: String?) = client.newCall(Request.Builder().url(url).apply { range?.let { header("Range", it) } }.build()).execute()

    @Test fun aWebsiteAnswerGivesItsFullQualities() = runTest {
        val http = FakeSignedHttp().apply { answer(SignedPlayerClient.WEB, website()) }
        val streams = answer(http).streams
        assertEquals(listOf(1080, 720), streams.videoOnly.map { it.height })
        assertEquals(listOf(140), streams.audio.map { it.itag })
        assertEquals(88L, streams.videoOnly.first().index?.start)
        assertEquals(listOf(18), streams.muxed.map { it.itag })
        assertEquals(1_800_021_540_000L, streams.expiresAtMs)
        assertTrue((streams.videoOnly.map { it.url } + streams.audio.map { it.url }).all(WebStreams::isWebStream))
        assertTrue(started.isEmpty(), "nothing streams before a player reads")

        read(streams.videoOnly[1].url, "bytes=0-1999").use {
            assertEquals(206, it.code)
            assertEquals("bytes 0-1999/${picture.length}", it.header("Content-Range"))
            assertContentEquals(picture.bytes(0, 2_000), it.body.bytes())
        }
        val (session, isPicture) = started.single()
        assertTrue(isPicture)
        assertEquals(136, session.selectedVideoFormat?.itag)
        assertTrue("n=solved" in session.serverAbrStreamingUrl)
        assertContentEquals("player".toByteArray(), session.poToken)
        read(streams.audio.single().url, null).use {
            assertEquals(200, it.code)
            assertContentEquals(sound.bytes(0, sound.length.toInt()), it.body.bytes())
        }
        assertEquals(140, started.last().first.audioFormat.itag)
    }

    @Test fun aRefusedWebsiteStreamAnswersLikeAnAddressThatStoppedWorking() = runTest {
        refuse = true
        val http = FakeSignedHttp().apply { answer(SignedPlayerClient.WEB, website()) }
        val url = answer(http).streams.videoOnly.first().url
        assertEquals(403, read(url, "bytes=0-99").use { it.code })
        assertEquals(403, read("https://web-stream.cosmotune.invalid/gone/0", "bytes=0-99").use { it.code })
        assertEquals(416, read(url, "bytes=${picture.length}-").use { it.code })
    }

    @Test fun theFullQualitiesAreThereWhenTheCombinedStreamIsMissingOrRefused() = runTest {
        val refusing = VideoMediaCheck { 403 }
        val refused = FakeSignedHttp().apply { answer(SignedPlayerClient.WEB, website()) }
        assertEquals(listOf(1080, 720), answer(refused, refusing).streams.videoOnly.map { it.height })
        val without = FakeSignedHttp().apply { answer(SignedPlayerClient.WEB, website().replace(Regex("\"formats\":\\[.*]"), "\"formats\":[]")) }
        assertEquals(listOf(1080, 720), answer(without).streams.videoOnly.map { it.height })
    }

    @Test fun aStreamBeingReadOutlivesManyOthers() = runTest {
        val long = FakeTrack(size = 20_000)
        fun publish() = WebStreams.publish(listOf(WebStreams.Spec(long.length, long.durationMs, "video/mp4", null, 60_000, 20_000) { at, _, _ -> long.from(at).asFlow() })).single()
        val playing = publish()
        read(playing, "bytes=0-").use { response ->
            val source = response.body.source()
            var at = 0L
            repeat(200) { n ->
                publish()
                if (n % 20 == 0) { assertContentEquals(long.bytes(at, 40_000), source.readByteArray(40_000)); at += 40_000 }
            }
        }
        assertEquals(206, read(playing, "bytes=0-99").use { it.code })
    }

    @Test fun aClientWithOrdinaryAddressesIsStillPreferred() = runTest {
        val http = FakeSignedHttp().apply {
            answer(SignedPlayerClient.WEB, website())
            answer(SignedPlayerClient.TV_OLD, PlayerJson.PLAYABLE)
            takes(SignedPlayerClient.TV_OLD, 1_500)
        }
        assertEquals(SignedPlayerClient.TV_OLD, answer(http).client)
    }

    @Test fun theFullQualitiesReplaceACombinedStreamAlreadyInHand() = runTest {
        val http = FakeSignedHttp().apply {
            answer(SignedPlayerClient.WEB_EMBEDDED, PlayerJson.MUXED_ONLY)
            answer(SignedPlayerClient.WEB, website())
            takes(SignedPlayerClient.WEB, 300)
        }
        val playback = answer(http)
        assertEquals(SignedPlayerClient.WEB, playback.client)
        assertEquals(2, playback.streams.videoOnly.size)
    }

    @Test fun aWebsiteAnswerThatCannotBeStreamedKeepsItsCombinedStream() = runTest {
        val http = FakeSignedHttp().apply { answer(SignedPlayerClient.WEB, website().replace("AAECAw==", "")) }
        assertEquals(listOf(18), answer(http).streams.muxed.map { it.itag })
        val broken = FakeSignedHttp().apply { answer(SignedPlayerClient.WEB, website().replace("r1.googlevideo.com/videoplayback?expire=1800021540&sabr", "example.com/x?sabr")) }
        assertTrue(answer(broken).streams.videoOnly.isEmpty())
    }
}
