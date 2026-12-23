package com.cosmotune.ui.search

import kotlin.test.Test
import kotlin.test.assertEquals

/** The dock's search field answers the typist at once, whatever its page says a moment later ([EchoText]). */
class EchoTextTest {
    @Test fun aLateAnswerNeverTakesBackNewerLetters() {
        val words = EchoText("")
        words.type("h"); words.type("he"); words.type("hel")
        words.answer("h")
        assertEquals("hel", words.text)
        words.answer("hel")
        assertEquals("hel", words.text)
    }

    @Test fun anAnswerHeardTwiceNeverTakesBackNewerLetters() {
        val words = EchoText("")
        words.type("h"); words.type("he")
        words.answer("he")
        words.type("hel")
        words.answer("he")
        assertEquals("hel", words.text)
    }

    @Test fun aWordThePageChoseReplacesWhatWasTyped() {
        val words = EchoText("")
        words.type("hel")
        words.answer("hel")
        words.answer("hello again")
        assertEquals("hello again", words.text)
    }

    @Test fun clearedByThePageTheFieldIsEmpty() {
        val words = EchoText("old")
        words.type("older")
        words.answer("older")
        words.answer("")
        assertEquals("", words.text)
    }
}
