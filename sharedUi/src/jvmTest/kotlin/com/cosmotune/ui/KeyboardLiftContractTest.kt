package com.cosmotune.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The keyboard moves a page once. An open search's field stands in the dock and rides on the keyboard by itself, so Android must not push
 * the window up as well: both together put the field in the middle of the screen, over the suggestions. Music and Watch each said so for
 * themselves and Video, Podio, Read and Manga never did, so it is said once, where the riding is done.
 */
class KeyboardLiftContractTest {
    private val ui = "sharedUi/src/jvmSharedMain/kotlin/com/cosmotune/ui"
    private fun code(path: String) = SourceContract.code(SourceContract.read(path))

    private fun phoneSources(): List<File> = listOf("app/src/main/java", "sharedUi/src", "video/src", "watch/src", "manga/src").flatMap { folder ->
        File(SourceContract.root, folder).walkTopDown().filter { it.isFile && it.extension == "kt" && "Test" !in it.path }.toList()
    }

    @Test fun theDockOfEveryModeHoldsTheWindowWhileItCarriesTheField() {
        val dock = code("$ui/shell/CosmoBottomChrome.kt")
        assertTrue("HoldWindowForKeyboard(field != null)" in dock, "the dock that lifts itself also stops the window from moving")
    }

    @Test fun onlyOnePlaceSetsHowTheWindowMeetsTheKeyboard() {
        val files = phoneSources()
        assertTrue(files.size > 500, "the phone's sources are read (found ${files.size})")
        val setters = files.filter { "setSoftInputMode(" in SourceContract.code(it.readText()) }.map { it.name }
        assertEquals(listOf("KeyboardWindow.android.kt"), setters)
        val android = code("sharedUi/src/androidMain/kotlin/com/cosmotune/ui/search/KeyboardWindow.android.kt")
        // "Unspecified" would keep the last explicit choice, and boxes low on other pages would then stay under the keyboard.
        assertTrue("SOFT_INPUT_ADJUST_PAN" in android, "the window moves again for the pages that do not make room themselves")
    }

    @Test fun pagesThatMakeRoomThemselvesHoldTheWindowToo() {
        assertTrue("HoldWindowForKeyboard(" in code("$ui/room/RoomScreen.kt"), "the room's chat box stands on the keyboard by its insets")
        assertTrue("HoldWindowForKeyboard(" in code("app/src/main/java/com/cosmotune/video/host/PhoneModeHost.kt"), "Watch's search")
        assertFalse("imePadding()" in code("app/src/main/java/com/cosmotune/podio/PhonePodioPage.kt"), "Podio's dock already rides on the keyboard")
    }
}
