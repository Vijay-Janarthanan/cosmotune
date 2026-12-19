package com.cosmotune.reading.ui

import androidx.compose.ui.input.key.Key
import com.cosmotune.reading.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class BookReadingModesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun readerRemotesAndKeyboardsCanOpenToolsAndTurnWithoutTakingVolumeKeys() {
        for (key in listOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter)) assertEquals(ReaderKey.TOOLS, readerKey(key, false))
        for (key in listOf(Key.DirectionDown, Key.PageDown, Key.Spacebar)) assertEquals(ReaderKey.DOWN, readerKey(key, false))
        for (key in listOf(Key.DirectionUp, Key.PageUp)) assertEquals(ReaderKey.UP, readerKey(key, false))
        assertEquals(ReaderKey.PREVIOUS, readerKey(Key.DirectionLeft, false))
        assertEquals(ReaderKey.NEXT, readerKey(Key.DirectionRight, false))
        assertNull(readerKey(Key.VolumeUp, false))
        assertNull(readerKey(Key.VolumeDown, false))
        assertNull(readerKey(Key.Tab, true))
        assertEquals(ReaderKey.UP, readerKey(Key.VolumeUp, true))
        assertEquals(ReaderKey.DOWN, readerKey(Key.VolumeDown, true))
    }

    @Test fun keyTurnsScrollBeforeCrossingBoundariesAndNeverSkipAnUnloadedChapter() = runBlocking<Unit> {
        val spine = listOf("title.xhtml", "one.xhtml", "two.xhtml")
        val page = ReadingPageControl()
        page.loaded(spine.first())
        var response: String? = "edge"
        page.evaluator = { response }
        assertNull(page.turnByKey(ReaderKey.UP, spine, 0))
        assertEquals(ReadingLocator(spine[1]), page.turnByKey(ReaderKey.DOWN, spine, 0))
        assertNull(page.turnByKey(ReaderKey.DOWN, spine, 1))
        page.loaded(spine[1])
        response = ""
        assertNull(page.turnByKey(ReaderKey.DOWN, spine, 1))
        assertNull(page.turnByKey(ReaderKey.UP, spine, 1))
        assertEquals(ReadingLocator(spine[2]), page.turnByKey(ReaderKey.NEXT, spine, 1))
        assertEquals(ReadingLocator(spine.first()), page.turnByKey(ReaderKey.PREVIOUS, spine, 1))
        response = "edge"
        assertEquals(ReadingLocator(spine.first(), 1.0), page.turnByKey(ReaderKey.UP, spine, 1))
        page.loaded(spine.last())
        assertNull(page.turnByKey(ReaderKey.DOWN, spine, 2))
        assertNull(page.turnByKey(ReaderKey.TOOLS, spine, 2))
        response = null
        assertNull(page.turnByKey(ReaderKey.UP, spine, 2))
        page.evaluator = { page.loaded(spine.first()); "edge" }
        assertNull(page.turnByKey(ReaderKey.UP, spine, 2))
    }

    @Test fun rulerParagraphAndPaperTurnScriptsAreWholeScripts() {
        val scripts = mapOf("ruler" to ReadingEpubScripts.ruler(2), "ruler-off" to ReadingEpubScripts.ruler(0), "paragraph" to ReadingEpubScripts.paragraph(1),
            "paragraph-off" to ReadingEpubScripts.paragraphOff, "curl" to ReadingEpubScripts.page(true, curl = true), "curl-back" to ReadingEpubScripts.page(false, curl = true),
            "slide" to ReadingEpubScripts.page(true, slide = true),
            "key-down" to ReadingEpubScripts.screenOrEdge(true, false, false), "key-up" to ReadingEpubScripts.screenOrEdge(false, true, true))
        // Kept for a syntax check outside the test (node --check); each is one expression that gives a string.
        val out = java.io.File("build/reading-scripts").apply { mkdirs() }
        scripts.forEach { (name, script) ->
            java.io.File(out, "$name.js").writeText("var r=$script;\n")
            assertEquals(script.count { it == '(' }, script.count { it == ')' }, name)
            assertEquals(script.count { it == '{' }, script.count { it == '}' }, name)
            assertTrue(script.startsWith("(function("), name)
        }
        assertContains(ReadingEpubScripts.page(true, curl = true), "rotateY")
        assertFalse(ReadingEpubScripts.page(true, slide = true).contains("rotateY"))
    }

    @Test fun batteryChargeIsReadFromEachDesktopsTool() {
        assertEquals(81, readingBatteryFrom("Now drawing from 'Battery Power'\n -InternalBattery-0 (id=1)	81%; discharging; 4:10 remaining"))
        assertEquals(64, readingBatteryFrom("64\n\n"))
        assertNull(readingBatteryFrom(""))
        assertNull(readingBatteryFrom(null))
        assertNull(readingBatteryFrom("140"))
    }

    @Test fun fontFilesJoinTheirFamilyByName() {
        assertEquals(Triple("Literata", 700, true), ReadingFont.parse("Literata-BoldItalic"))
        assertEquals(Triple("Open Dyslexic", 400, false), ReadingFont.parse("OpenDyslexic-Regular"))
        assertEquals(Triple("Source Serif", 600, false), ReadingFont.parse("SourceSerif-SemiBold"))
        ReadingFonts.known = listOf(ReadingFont("a".repeat(32), "L", "ttf", "Literata", 400, false), ReadingFont("b".repeat(32), "L", "ttf", "Literata", 700, true))
        ReadingFonts.directory = temporary.root.also { java.io.File(it, "a".repeat(32) + ".ttf").writeBytes(ByteArray(80)) }
        val script = ReadingEpubScripts.preferences(ReadingPreferences(fontFamily = "font:" + "a".repeat(32)), false, "https://o/")
        assertTrue("font-weight:700;font-style:italic" in script && "font-weight:400;font-style:normal" in script)
        val eInk = ReadingEpubScripts.preferences(ReadingPreferences(theme = ReadingTheme.DARK, eInk = true), true)
        assertTrue("background:#ffffff" in eInk && "animation:none" in eInk)
        ReadingFonts.known = emptyList(); ReadingFonts.directory = null
    }

    @Test fun speedReadingWalksTheWordsWithTheirFocusLetter() {
        val words = speedWords(listOf(SpokenSentence(0, 9, "Call me Ishmael."), SpokenSentence(10, 20, "Some years ago")), 0)
        assertEquals(listOf("Call", "me", "Ishmael.", "Some", "years", "ago"), words)
        assertEquals(listOf(0, 1, 2), listOf("a", "word", "Ishmael").map(::focusLetter))
        assertEquals(listOf("Some", "years", "ago"), speedWords(listOf(SpokenSentence(0, 9, "Call me."), SpokenSentence(10, 20, "Some years ago")), 1))
    }

    @Test fun stylesAreSavedReplacedAndRemoved() = runBlocking<Unit> {
        val repository = ReadingRepository(temporary.newFolder())
        repository.saveProfile("Night", ReadingPreferences(theme = ReadingTheme.BLACK))
        repository.saveProfile("night", ReadingPreferences(theme = ReadingTheme.GREY, fontScale = 1.4f))
        assertEquals(listOf(ReadingTheme.GREY), repository.state.value.profiles.map { it.preferences.theme })
        repository.saveProfile("Night", ReadingPreferences(), remove = true)
        assertTrue(repository.state.value.profiles.isEmpty())
    }
}
