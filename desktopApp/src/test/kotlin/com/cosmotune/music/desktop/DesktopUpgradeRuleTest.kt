package com.cosmotune.music.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The owner asked on 2026-12-09 for a catalogue's 320 kbps copy to replace YouTube's Opus partway through a song. */
class DesktopUpgradeRuleTest {
    private val webm = "https://rr1.example.invalid/videoplayback?itag=251&mime=audio%2Fwebm&clen=1"
    private val mp4 = "https://rr1.example.invalid/videoplayback?itag=140&mime=audio%2Fmp4&clen=1"

    @Test
    fun `a YouTube address names its codec through its container`() {
        assertEquals("opus", DesktopStreamClient.youTubeCodecOf(webm))
        assertEquals("aac", DesktopStreamClient.youTubeCodecOf(mp4))
        assertEquals(null, DesktopStreamClient.youTubeCodecOf("https://example.invalid/a.flac"))
    }

    @Test
    fun `a 320 kbps catalogue copy replaces YouTube's Opus as the address describes it`() {
        val youTube = DesktopStreamFormat(codec = DesktopStreamClient.youTubeCodecOf(webm), kbps = 114)
        assertTrue(DesktopSourceRegistry.worthSwapping(DesktopStreamFormat(codec = "aac", kbps = 320), youTube))
        assertFalse(DesktopSourceRegistry.worthSwapping(DesktopStreamFormat(codec = "aac", kbps = 160), youTube))
        assertFalse(DesktopSourceRegistry.worthSwapping(DesktopStreamFormat(codec = "aac", kbps = 320), DesktopStreamFormat(codec = "opus", kbps = null)))
    }
}
