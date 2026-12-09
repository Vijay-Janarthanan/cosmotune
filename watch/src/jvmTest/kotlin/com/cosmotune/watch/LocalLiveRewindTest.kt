package com.cosmotune.watch

import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LocalLiveRewindTest {
    private val base = "https://example.org/channel/index.m3u8".toHttpUrl()
    private val playlist = """
        #EXTM3U
        #EXT-X-MEDIA-SEQUENCE:200
        #EXT-X-TARGETDURATION:8
        #EXTINF:7.5,
        segment200.ts
        #EXTINF:7.3,
        segment201.ts
    """.trimIndent()

    @Test fun clearSegmentsKeepTheirSequenceAndResolveAgainstTheSource() {
        val parsed = assertNotNull(LocalLiveRewind.parse(playlist, base))
        assertEquals(8L, parsed.target)
        assertEquals(listOf(200L, 201L), parsed.segments.map { it.sequence })
        assertEquals("https://example.org/channel/segment200.ts", parsed.segments.first().url.toString())
    }

    @Test fun unsupportedPlaylistsCanContinueDirectWithoutBeingCached() {
        listOf("#EXT-X-KEY:METHOD=AES-128", "#EXT-X-ENDLIST", "#EXT-X-MAP:URI=\"init.mp4\"", "#EXT-X-DISCONTINUITY").forEach { tag ->
            assertNull(LocalLiveRewind.parse("$playlist\n$tag", base))
        }
        assertNull(LocalLiveRewind.parse(playlist.replace("segment200.ts", "http://example.org/segment200.ts"), base))
    }
}
