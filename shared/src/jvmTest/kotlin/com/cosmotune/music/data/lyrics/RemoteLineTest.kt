package com.cosmotune.music.data.lyrics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemoteLineTest {
    @Test fun followsHostOffsetAndSuppressesUntimedText() {
        val lines = listOf(LyricLine(500, "One"), LyricLine(2000, "Two", sungUntilMs = 2400))
        assertNull(remoteLine(lines, 400, 0))
        assertEquals("One", remoteLine(lines, 2100, 200))
        assertEquals("Two", remoteLine(lines, 2100, 0))
        assertNull(remoteLine(lines, 3000, 0))
        assertNull(remoteLine(listOf(LyricLine(0, "Plain text")), 2000, 0))
    }

    @Test fun noPrivateIdentifiersEnterHandoffLinks() {
        assertEquals("ABC_def-123", publicHandoffId("ABC_def-123"))
        assertNull(publicHandoffId("local:12345"))
        assertNull(publicHandoffId("https://server/track?key=test"))
        assertNull(publicHandoffId(null))
    }
}
