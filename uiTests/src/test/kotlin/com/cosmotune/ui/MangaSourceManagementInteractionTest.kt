package com.cosmotune.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.cosmotune.manga.data.KotatsuSource
import com.cosmotune.manga.data.MangaRepository
import com.cosmotune.manga.data.MangaStore
import com.cosmotune.manga.ui.MangaApp
import com.cosmotune.ui.theme.CosmoColors
import com.cosmotune.ui.theme.CosmoPaletteState
import com.cosmotune.ui.theme.CosmoBrandPalettes
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.theme.LocalCosmoType
import com.cosmotune.ui.theme.rememberCosmoType
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertTrue

class MangaSourceManagementInteractionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temporary = TemporaryFolder()

    @Test fun largeTextSourceManagementKeepsFiltersAndNamedSwitchesReachable() {
        val repository = MangaRepository(MangaStore(temporary.newFolder()))
        val source = KotatsuSource.catalogue().first { it.title == "MANGA Plus English" && it.language == "en" }
        val colors = CosmoColors::class.java.getConstructor(CosmoPaletteState::class.java)
            .newInstance(CosmoPaletteState(CosmoBrandPalettes.of(true), true))
        compose.setContent {
            CompositionLocalProvider(LocalCosmoColors provides colors, LocalCosmoType provides rememberCosmoType(), LocalDensity provides Density(1f, 1.5f)) {
                MaterialTheme { Box(Modifier.requiredWidth(400.dp)) { MangaApp(repository = repository) } }
            }
        }
        compose.onNode(hasNavTab("Library")).performClick()
        compose.onNodeWithTag("manga:options").performClick()
        compose.onNodeWithText("Manage sources", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("manga:sources:list").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("manga:sources:list").performScrollToNode(hasTestTag("manga:sources:query"))
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("manga:sources:query"))).performTextInput("MANGA Plus")
        // The language is chosen with its chip (the free-text field next to them is gone).
        compose.onAllNodes(hasText("English") and isSelectable()).onFirst().performScrollTo().performClick()
        compose.onNodeWithTag("manga:sources:list").performScrollToNode(hasTestTag("manga:source:${source.id}"))
        // Visiting Home and managing sources must leave this an explicit choice.
        compose.onNodeWithTag("manga:source:${source.id}").assertContentDescriptionEquals("MANGA Plus English (en)").assertIsToggleable().assertIsOff().performClick()
        compose.waitUntil(10_000) { repository.store.state.value.sources.any { it.id == source.id && it.enabled } }
        compose.onNodeWithTag("manga:source:${source.id}").assertIsOn()
        compose.onNode(hasNavTab("Library")).performClick()
        assertTrue(MangaStore(repository.store.root).state.value.sources.any { it.id == source.id && it.enabled })
    }
}
