package com.cosmotune.music.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class YouTubeLengthTest {
    @Test fun theMediaAddressStatesTheLength() {
        assertEquals(200, youTubeLengthOf("https://rr1.googlevideo.com/videoplayback?expire=1&itag=251&dur=200.041&lmt=2"))
        assertEquals(234, youTubeLengthOf("https://rr1.googlevideo.com/videoplayback?dur=233.6"))
    }

    @Test fun anAddressWithoutOneHasNoLength() {
        assertNull(youTubeLengthOf("https://rr1.googlevideo.com/videoplayback?itag=251"))
        assertNull(youTubeLengthOf("https://example.com/a?endur=12"))
    }
}
