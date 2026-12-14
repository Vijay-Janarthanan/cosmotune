package com.cosmotune.music.data.canvas

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyPageTest {
    @Test fun `only Spotify's own pages count`() {
        assertTrue(SpotifyToken.isSpotifyPage("https://open.spotify.com/"))
        assertTrue(SpotifyToken.isSpotifyPage("https://accounts.spotify.com/login"))
        for (other in listOf("https://open.spotify.com.evil.example/", "https://notspotify.com/", "http://open.spotify.com/", "javascript:alert(1)", null))
            assertFalse(SpotifyToken.isSpotifyPage(other))
    }
}
