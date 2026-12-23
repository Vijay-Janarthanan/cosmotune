package com.cosmotune.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.cosmotune.ui.orbit.LocalOrbitHeaderSlot
import com.cosmotune.ui.orbit.OrbitCollapsedHeader
import com.cosmotune.ui.orbit.OrbitHeaderSlot
import com.cosmotune.ui.orbit.PublishCollapsedHeader
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CollapsedHeaderSlotTest {
    @get:Rule val compose = createComposeRule()

    private fun heading(title: String, playing: Boolean = false) = OrbitCollapsedHeader(null, title, null, playing, null, null)

    @Test fun aPageTakesItsHeadingBackWhenItLeavesHoweverOftenItWasDrawnAgain() {
        val slot = OrbitHeaderSlot()
        var open by mutableStateOf(true)
        var playing by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalOrbitHeaderSlot provides slot) { if (open) PublishCollapsedHeader(heading("An album", playing)) }
        }
        compose.runOnIdle { playing = true }
        compose.runOnIdle { assertEquals(true, slot.header?.playing); open = false }
        compose.runOnIdle { assertNull(slot.header, "the next page's top bar shows no album") }
    }

    @Test fun aPageThatLeavesNeverTakesTheNextPagesHeading() {
        val slot = OrbitHeaderSlot()
        var first by mutableStateOf(true)
        var second by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalOrbitHeaderSlot provides slot) {
                if (first) PublishCollapsedHeader(heading("First"))
                if (second) PublishCollapsedHeader(heading("Second"))
            }
        }
        compose.runOnIdle { second = true }
        compose.runOnIdle { first = false }
        compose.runOnIdle { assertEquals("Second", slot.header?.title) }
    }
}
