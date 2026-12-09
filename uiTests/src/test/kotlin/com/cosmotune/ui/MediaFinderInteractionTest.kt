package com.cosmotune.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import com.cosmotune.music.data.model.Song
import com.cosmotune.ui.search.MediaFinder
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

class MediaFinderInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val song = Song("test-track", "Local listening", "Test artist", null, "4:20")

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun keyboardOpensTheSelectedLibraryResult() {
        var opened: Song? = null
        compose.setContent {
            PodioTestTheme {
                MediaFinder("listening", {}, listOf(song), emptyList(), emptySet(), { opened = it }, { false },
                    null, { _, _ -> }, null, null, {}, emptyList())
            }
        }
        val row = compose.onNode(hasText(song.title) and hasClickAction())
        row.performSemanticsAction(SemanticsActions.RequestFocus)
        row.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.runOnIdle { assertEquals(song, opened) }
    }

    @Test fun offlinePlanningOnlyQueuesWhatWasSelected() {
        val queued = mutableListOf<Song>()
        compose.setContent {
            PodioTestTheme {
                MediaFinder("", {}, listOf(song), emptyList(), emptySet(), {}, { queued.add(it) },
                    null, { _, _ -> }, null, null, {}, emptyList())
            }
        }
        compose.onNode(hasText("Trip downloads") and hasClickAction()).performClick()
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithText("Queue downloads").performClick()
        compose.runOnIdle { assertEquals(listOf(song), queued) }
    }
}
