package com.cosmotune.ui

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.cosmotune.ui.settings.ManualUpdateCheck
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

class ManualUpdateInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun aPendingCheckIgnoresRepeatClicksAndFailureCanBeRetried() {
        val pending = CompletableDeferred<Unit>()
        var checks = 0
        compose.setContent {
            ManualUpdateCheck({
                when (++checks) {
                    1 -> { pending.await(); error("offline") }
                    2 -> null
                    else -> "1.2.3"
                }
            }) { message, check -> Text(message, Modifier.clickable(onClick = check)) }
        }
        compose.onNodeWithText("Look for a newer version", substring = true).performClick()
        compose.onNodeWithText("Checking for updates…").performClick()
        compose.runOnIdle { assertEquals(1, checks); pending.complete(Unit) }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Try again", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Try again", substring = true).performClick()
        compose.onNodeWithText("You're up to date").performClick()
        compose.onNodeWithText("Cosmotune 1.2.3 is available").assertExists()
    }
}
