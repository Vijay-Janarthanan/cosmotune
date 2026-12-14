package com.cosmotune.providers

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProviderStreamRestTest {
    private var now = 1_000L
    private val rest = ProviderStreamRest { now }
    private fun fail(songs: IntRange, provider: String = "a") = songs.forEach { rest.failed(provider, "song-$it") }

    @Test fun aSourceThatPlaysNothingIsLeftAloneLongerEachTime() {
        fail(1..5)
        assertEquals(0L, rest.remainingMs("a"), "five songs may be bad luck")
        fail(6..6)
        assertEquals(10 * 60_000L, rest.remainingMs("a"))
        now += 10 * 60_000L
        assertEquals(0L, rest.remainingMs("a"), "then it is asked once more")
        fail(7..7)
        assertEquals(20 * 60_000L, rest.remainingMs("a"))
        fail(8..40)
        assertEquals(2 * 60 * 60_000L, rest.remainingMs("a"), "never longer than two hours")
    }

    @Test fun oneSongTriedAgainAndAgainIsOneSong() {
        repeat(30) { rest.failed("a", "same") }
        assertEquals(0L, rest.remainingMs("a"))
    }

    @Test fun aStreamThatWorksEndsItAndOtherSourcesAreNotTouched() {
        fail(1..6); fail(1..2, "b")
        assertTrue(rest.remainingMs("a") > 0)
        assertEquals(0L, rest.remainingMs("b"))
        rest.worked("a")
        assertEquals(0L, rest.remainingMs("a"))
        fail(1..5)
        assertEquals(0L, rest.remainingMs("a"), "the count starts again")
    }
}
