package com.cosmotune.music.data.sources

import kotlin.test.*

class RecentSaavnResultsTest {
    @Test fun entriesAreSingleUseAndOnlyFreshExactIdsAreReturned() {
        var time = 0L
        val entries = RecentSaavnResults<String> { time }
        entries.offer("one", "first")
        entries.offer("two", "next")
        assertNull(entries.take("wrong"))
        assertEquals("first", entries.take("one"))
        assertNull(entries.take("one"))
        time += 120001
        assertNull(entries.take("two"))
        repeat(201) { entries.offer("song$it", "item") }
        assertNull(entries.take("song0"))
        assertEquals("item", entries.take("song200"))
    }
}
