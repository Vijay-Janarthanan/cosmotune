package com.cosmotune.canvas

import com.opencanvas.core.models.OpenCanvasResolution
import com.opencanvas.core.stream.InnerTubeBackend
import com.opencanvas.core.stream.InnerTubeClient
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** YouTube gives some visitors addresses that stop after their first minute: a song's video must not be played from those. */
class SongVideoAddressesTest {
    private val asked = CopyOnWriteArrayList<String>()

    /** A YouTube whose visitors `v1`, `v2`… get addresses that stop early when [stops] says so. */
    private fun backend(stops: (visitor: Int) -> Boolean): InnerTubeBackend {
        var visitors = 0
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = if ("visitor_id" in request.url.encodedPath) {
                """{"responseContext":{"visitorData":"v${++visitors}"}}"""
            } else {
                val visitor = request.header("X-Goog-Visitor-Id").orEmpty()
                asked += visitor
                val experiment = if (stops(visitor.drop(1).toInt())) "1%2C52227522" else "1%2C52227521"
                """{"playabilityStatus":{"status":"OK"},"streamingData":{"adaptiveFormats":[{"itag":137,"mimeType":"video/mp4; codecs=\"avc1.640028\"",
                    "url":"https://r1.googlevideo.com/videoplayback?itag=137&visitor=$visitor&fexp=$experiment","width":1920,"height":1080}]}}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        return InnerTubeBackend(http, InnerTubeClient.VISIONOS)
    }

    private fun InnerTubeBackend.address(video: String) = runBlocking { resolveVideo(video, OpenCanvasResolution(maxHeight = 1080, maxWidth = 1920, label = "1080p")) }!!.url

    @Test fun aVisitorWhoseAddressesStopEarlyIsReplacedForThisSongAndTheNext() {
        val backend = backend { it == 1 }
        assertTrue("visitor=v2" in backend.address("aaaaaaaaaaa"))
        assertTrue("visitor=v2" in backend.address("bbbbbbbbbbb"))
        assertEquals(listOf("v1", "v2", "v2"), asked)
    }

    @Test fun whenTheNextVisitorsStopEarlyTooTheAddressIsStillGiven() {
        assertTrue("fexp=" in backend { true }.address("aaaaaaaaaaa"))
        assertEquals(2, asked.size, "asked twice, not again and again")
    }
}
