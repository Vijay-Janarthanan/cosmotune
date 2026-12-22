package com.cosmotune.music.data.innertube

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackRoutesTest {
    @Test fun rememberOnlyProvenRoutesOnTheirOriginalNetworkAndExpireThem() {
        var now = 0L
        val memory = PlaybackRouteMemory { now }
        assertFalse(memory.begin(null))
        assertTrue(memory.begin(11))
        memory.finish(11, false)
        assertFalse(memory.hasPreference())
        assertFalse(memory.begin(11))
        now += 90_000
        assertTrue(memory.begin(11))
        memory.finish(11, true)
        assertTrue(memory.prefersIpv4(11))
        assertFalse(memory.prefersIpv4(22))
        assertTrue(memory.begin(22))
        memory.finish(22, false)
        assertTrue(memory.prefersIpv4(11))
        now += 15 * 60_000
        assertFalse(memory.prefersIpv4(11))
        assertFalse(memory.hasPreference())
    }

    @Test fun keepNativeAndThirdPartyDnsWhenTheTrialIsInapplicable() {
        val v4 = InetAddress.getByName("192.0.2.2")
        val v6 = InetAddress.getByName("2001:db8::2")
        val all = listOf(v6, v4)
        assertEquals(listOf(v4), PlaybackRoutes.ipv4First("rr1.googlevideo.com", all))
        assertEquals(listOf(v6), PlaybackRoutes.ipv4First("www.youtube.com", listOf(v6)))
        assertEquals(all, PlaybackRoutes.ipv4First("notyoutube.com", all))
        assertTrue(PlaybackRoutes.mayRetry("https://rr1.googlevideo.com/videoplayback?ip=2001%3Adb8%3A%3A2"))
        assertFalse(PlaybackRoutes.mayRetry("https://rr1.googlevideo.com/videoplayback?ip=192.0.2.2"))
        assertFalse(PlaybackRoutes.mayRetry("https://googlevideo.com.example.org/videoplayback?ip=::1"))
        assertFalse(PlaybackRoutes.mayRetry("http://rr1.googlevideo.com/videoplayback?ip=::1"))
    }
}
