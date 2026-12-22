package com.cosmotune.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.providers.LapsedSourcesNotice
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test

class LapsedSourcesNoticeTest {
    @get:Rule val rule = createComposeRule()

    /** The room the card leaves for the player bar was part of the card's window: Next did nothing while it showed. */
    @Test
    fun thePlayerBarUnderTheCardStillTakesClicks() {
        var bar = 0
        var reconnect = 0
        var notNow = 0
        rule.setContent {
            PodioTestTheme { Box(Modifier.fillMaxSize()) {
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(96.dp).testTag("bar").clickable { bar++ })
                LapsedSourcesNotice(listOf("Amazon Music", "Tidal"), { reconnect++ }, { notNow++ })
            } }
        }
        rule.mainClock.advanceTimeBy(6_000)
        rule.onNodeWithText("Amazon Music and Tidal need a quick check before better copies can play.").assertIsDisplayed()
        rule.onNodeWithTag("bar").performClick()
        assertEquals(1, bar, "the player bar was covered")
        rule.onNodeWithText("Reconnect").performClick()
        rule.onNodeWithText("Not now").performClick()
        assertEquals(1 to 1, reconnect to notNow)
    }
}
