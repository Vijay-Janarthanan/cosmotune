package com.cosmotune.watch

import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamProtocol
import com.cosmotune.watch.model.StreamSource
import com.cosmotune.watch.model.Subtitle
import com.cosmotune.watch.model.SubtitleOrigin
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugins.servers.JellyfinPlugin
import com.cosmotune.watch.plugins.servers.ServerSession
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A Jellyfin server's own subtitle choice is honoured, and it is told when a copy stops. Made-up titles, loopback server. */
class JellyfinPlaybackTest {
    private fun item(defaultIndex: String) = """{"Items":[{"Id":"i1","Name":"Moon Harbour","MediaSources":[{"Id":"ms1","Container":"mkv",
        $defaultIndex "MediaStreams":[
        {"Type":"Video","Index":0,"Height":1080,"Codec":"h264"},
        {"Type":"Audio","Index":1,"Language":"jpn","Codec":"aac","IsDefault":true},
        {"Type":"Subtitle","Index":2,"Language":"eng","Codec":"subrip","IsExternal":true,"DisplayTitle":"English"},
        {"Type":"Subtitle","Index":3,"Language":"fra","Codec":"subrip","IsExternal":false,"DisplayTitle":"French"}]}]}]}"""

    private suspend fun streams(s: TestServer, defaultIndex: String): List<Stream> {
        s.json("/Users/u1/Items", item(defaultIndex))
        val plugin = JellyfinPlugin("jf-1", "Home", s.http(), s.base, ServerSession("tok", "u1"))
        return plugin.streams(PlayTarget.Item(WatchKey("jf-1:i1"), "jf-1", "i1", "Moon Harbour"))
    }

    @Test fun aSideLoadedDefaultSubtitleIsMarkedOnTheCopy() = runBlocking<Unit> {
        TestServer().use { s ->
            val direct = streams(s, """"DefaultSubtitleStreamIndex":2,""").first()
            assertEquals("jf-1:i1:2", direct.defaultSubtitleId)
            assertNull(direct.defaultSubtitleLanguage)
            assertEquals(listOf("jf-1:i1:2"), direct.subtitles.map { it.id })
        }
    }

    @Test fun aDefaultInsideTheVideoIsKnownByItsLanguage() = runBlocking<Unit> {
        TestServer().use { s ->
            val direct = streams(s, """"DefaultSubtitleStreamIndex":3,""").first()
            assertNull(direct.defaultSubtitleId)
            assertEquals("fra", direct.defaultSubtitleLanguage)
        }
    }

    @Test fun noServerDefaultMeansNoChoice() = runBlocking<Unit> {
        TestServer().use { s ->
            for (none in listOf("", """"DefaultSubtitleStreamIndex":-1,""")) {
                val direct = streams(s, none).first()
                assertNull(direct.defaultSubtitleId)
                assertNull(direct.defaultSubtitleLanguage)
            }
        }
    }

    private val outside = Subtitle("engine:7", null, "fra", "French", "srt", SubtitleOrigin.EMBEDDED, trackId = "7")
    private val outsideSdh = Subtitle("engine:8", null, "fr", "French SDH", "srt", SubtitleOrigin.EMBEDDED, hearingImpaired = true, trackId = "8")
    private val file = Subtitle("jf-1:i1:2", "http://x/2.srt", "eng", "English", "srt", SubtitleOrigin.SERVER)
    private fun copy(id: String? = null, language: String? = null) = Stream(StreamSource("jf-1", "Home", "JF"), "Direct play", url = "http://x/v",
        protocol = StreamProtocol.PROGRESSIVE, defaultSubtitleId = id, defaultSubtitleLanguage = language)

    @Test fun thePlayerPicksTheServersFileThenTheTrackByLanguage() {
        assertEquals(file, ServerDefaultSubtitle.pick(copy(id = "jf-1:i1:2"), listOf(outside, file)))
        assertEquals(outside, ServerDefaultSubtitle.pick(copy(language = "fra"), listOf(outsideSdh, outside, file)))
        assertEquals(outsideSdh, ServerDefaultSubtitle.pick(copy(language = "fr"), listOf(outsideSdh, file)))
        assertNull(ServerDefaultSubtitle.pick(copy(language = "deu"), listOf(outside, file)))
        assertNull(ServerDefaultSubtitle.pick(copy(), listOf(outside, file)))
        assertNull(ServerDefaultSubtitle.pick(null, listOf(outside, file)))
    }

    @Test fun movingOnTellsTheServerWhereTheCopyStopped() = runBlocking<Unit> {
        TestServer().use { s ->
            s.json("/Sessions/Playing/Stopped", "{}")
            val plugin = JellyfinPlugin("jf-1", "Home", s.http(), s.base, ServerSession("tok", "u1"))
            val stream = copy().copy(url = "${s.base}/Videos/i1/stream?static=true&MediaSourceId=ms1", serverItemId = "i1")
            plugin.playbackStopped(stream, 1_500_000)
            val request = s.requests.single { it.path == "/Sessions/Playing/Stopped" }
            assertEquals("POST", request.method)
            assertEquals("tok", request.getHeader("X-Emby-Token"))
            val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
            assertEquals("i1", body["ItemId"]!!.jsonPrimitive.content)
            assertEquals("ms1", body["MediaSourceId"]!!.jsonPrimitive.content)
            assertEquals("15000000000", body["PositionTicks"]!!.jsonPrimitive.content)
        }
    }

    @Test fun aCopyThatIsNotTheServersSendsNothing() = runBlocking<Unit> {
        TestServer().use { s ->
            val plugin = JellyfinPlugin("jf-1", "Home", s.http(), s.base, ServerSession("tok", "u1"))
            plugin.playbackStopped(copy(), 1_000)
            assertTrue(s.requests.isEmpty())
        }
    }
}
