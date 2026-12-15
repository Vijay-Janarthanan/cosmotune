package com.cosmotune.music.data.lyrics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SubsonicLyricsTest {
    private fun parse(json: String) = SubsonicLyrics.parse(Json.parseToJsonElement(json).jsonObject)

    @Test fun wordTimedCuesBecomeWordsWithTheirSyllables() {
        val lines = parse("""{"lyricsList":{"structuredLyrics":[
            {"kind":"translation","lang":"eng","synced":true,"line":[{"start":0,"value":"ignored"},{"start":10,"value":"ignored"}]},
            {"kind":"main","lang":"eng","synced":true,"offset":-100,"line":[{"start":1000,"value":"Hel lo there"},{"start":3000,"value":"Again"}],
             "cueLine":[{"index":0,"start":1000,"end":2500,"value":"Hello there","cue":[
                {"start":1000,"end":1300,"value":"Hel"},{"start":1300,"end":1600,"value":"lo"},{"start":1600,"end":1700,"value":" "},
                {"start":1700,"end":2500,"value":"there"}]}]}]}}""")!!
        assertEquals(listOf(1100L, 3100L), lines.map { it.timeMs })
        assertEquals("Hello there", lines[0].text)
        assertEquals(listOf("Hello", "there"), lines[0].words.map { it.text })
        assertEquals(1100L, lines[0].words[0].startMs)
        assertEquals(1700L, lines[0].words[0].endMs)
        assertEquals(2, lines[0].words[0].syllables.size)
        assertEquals("Again", lines[1].text)
        assertEquals(emptyList(), lines[1].words)
    }

    @Test fun lineTimedLyricsKeepTheirLines() {
        val lines = parse("""{"lyricsList":{"structuredLyrics":[{"lang":"eng","synced":true,"line":[{"start":0,"value":"One"},{"start":2000,"value":"Two"}]}]}}""")!!
        assertEquals(listOf("One", "Two"), lines.map { it.text })
    }

    @Test fun plainLyricsAreUntimedAndNothingIsNull() {
        val plain = parse("""{"lyricsList":{"structuredLyrics":[{"lang":"eng","synced":false,"line":[{"value":"One"},{"value":"Two"}]}]}}""")!!
        assertEquals(listOf(0L, 0L), plain.map { it.timeMs })
        assertNull(parse("""{"lyricsList":{}}"""))
    }
}
