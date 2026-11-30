package com.cosmotune.music.data.lyrics

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * LRCLIB's word-synced answer carries a `lyricsfile` field: Lyricsfile 1.0 (YAML, https://github.com/tranxuanthang/lyricsfile) with
 * `lines`, each with `text`, `start_ms`, `end_ms` and `words` (`text`, `start_ms`, optional `end_ms`). It becomes enhanced LRC
 * ([Lyricsfile.toEnhancedLrc]) and goes through the same reader as any other word-timed lyrics. Made-up song.
 */
class LyricsfileTest {
    private val sample = """
        version: '1.0'
        metadata:
          title: Paper Boats
          artist: Example Band
          duration_ms: 90000
        lines:
          - text: 'Sailing on the tide'
            start_ms: 12000
            end_ms: 15500
            words:
              - text: 'Sailing '
                start_ms: 12000
                end_ms: 12800
              - text: 'on '
                start_ms: 12800
              - text: 'the '
                start_ms: 13200
                end_ms: 13600
              - text: 'tide'
                start_ms: 13600
          - text: "She said \"hello\" and I'm gone"
            start_ms: 20000
            words:
              - text: "She said \"hello\" and I'm gone"
                start_ms: 20000
          - text: 'It''s plain, no words'
            start_ms: 30000
            end_ms: 33000
        plain: |
          Sailing on the tide
          It's plain, no words
    """.trimIndent()

    private fun hit(extra: String): kotlinx.serialization.json.JsonObject = Json.parseToJsonElement(
        """{"trackName":"Paper Boats","artistName":"Example Band","duration":90,$extra}""",
    ).jsonObject

    private fun asJson(text: String) = JsonPrimitive(text).toString()

    @Test fun wordTimedLinesComeOutOfTheYaml() {
        val lines = LrcLib.parseLyricsfile(sample)!!.filter { !it.isGap }
        assertEquals(3, lines.size)
        val first = lines[0]
        assertEquals(12_000L, first.timeMs)
        assertEquals("Sailing on the tide", first.text)
        assertEquals(listOf("Sailing", "on", "the", "tide"), first.words.map { it.text.trim() })
        assertEquals(listOf(12_000L, 12_800L, 13_200L, 13_600L), first.words.map { it.startMs })
        assertTrue(first.isWordSynced)
    }

    @Test fun lastWordEndsWhereTheLineEnds() {
        val tide = LrcLib.parseLyricsfile(sample)!!.first { it.text.startsWith("Sailing") }.words.last()
        assertEquals(15_500L, tide.endMs)
    }

    @Test fun lineWithoutWordsStaysLineSynced() {
        val plain = LrcLib.parseLyricsfile(sample)!!.first { it.text.startsWith("It's") }
        assertEquals("It's plain, no words", plain.text)
        assertEquals(30_000L, plain.timeMs)
        assertTrue(plain.words.isEmpty())
    }

    @Test fun quotedTextIsUnescaped() {
        val line = LrcLib.parseLyricsfile(sample)!!.first { it.text.startsWith("She") }
        assertEquals("She said \"hello\" and I'm gone", line.text)
    }

    @Test fun enhancedLrcIsWhatTheReaderGets() {
        val lrc = Lyricsfile.toEnhancedLrc(sample)!!
        assertTrue("[00:12.000]<00:12.000>Sailing <00:12.800>on <00:13.200>the <00:13.600>tide<00:15.500>" in lrc, lrc)
        assertTrue("[00:30.000]It's plain, no words" in lrc, lrc)
    }

    @Test fun wrappedQuotedTextIsJoined() {
        val yaml = "version: '1.0'\nlines:\n  - text: 'A long line that the writer\n      wrapped halfway'\n    start_ms: 1000\n"
        assertEquals("A long line that the writer wrapped halfway", LrcLib.parseLyricsfile(yaml)!!.single { !it.isGap }.text)
    }

    @Test fun emptyWordsListAndOtherVersionsAreNotUsed() {
        val line = LrcLib.parseLyricsfile("version: '1.0'\nlines:\n  - text: 'Hi there'\n    start_ms: 1000\n    words: []\n")!!.single { !it.isGap }
        assertEquals(1_000L, line.timeMs)
        assertNull(LrcLib.parseLyricsfile(sample.replace("version: '1.0'", "version: '2.0'")))
        assertNull(LrcLib.parseLyricsfile("not yaml at all"))
        assertNull(LrcLib.parseLyricsfile(""))
        assertNull(LrcLib.parseLyricsfile("version: '1.0'\nlines: []\n"))
    }

    @Test fun aHitWithOnlyALyricsfileIsStillWordTimed() {
        val best = assertNotNull(LrcLib.bestHit(listOf(hit(""""syncedLyrics":null,"plainLyrics":"x","lyricsfile":${asJson(sample)}""")), "Paper Boats", "Example Band", 90_000))
        assertTrue(best.timed)
        assertTrue(LrcLib.parseLrc(best.text).any { it.isWordSynced })
    }

    @Test fun wordTimingBeatsLineTimingWhenBothComeBack() {
        val best = LrcLib.bestHit(listOf(hit(""""syncedLyrics":"[00:12.00] Sailing on the tide","lyricsfile":${asJson(sample)}""")), "Paper Boats", "Example Band", 90_000)!!
        assertTrue(LrcLib.parseLrc(best.text).first { !it.isGap }.isWordSynced)
    }

    @Test fun aBrokenLyricsfileFallsBackToTheLineSyncedLrc() {
        val best = LrcLib.bestHit(listOf(hit(""""syncedLyrics":"[00:12.00] Sailing on the tide","lyricsfile":"version: '9'"""")), "Paper Boats", "Example Band", 90_000)!!
        assertEquals(12_000L, LrcLib.parseLrc(best.text).first { !it.isGap }.timeMs)
    }

    @Test fun searchResultsUseTheWordTimingToo() {
        val found = LrcLib.parseSearch("[" + hit(""""syncedLyrics":null,"plainLyrics":"a\nb","lyricsfile":${asJson(sample)}""") + "]")
        assertTrue(found.single().synced)
        assertTrue(found.single().lines.any { it.isWordSynced })
    }
}
