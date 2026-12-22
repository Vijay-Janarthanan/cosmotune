package com.cosmotune.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.cosmotune.design.AppMode
import com.cosmotune.design.AppModes
import com.cosmotune.ui.kit.KitModeSheetContent
import com.cosmotune.ui.theme.*
import org.junit.Rule
import org.junit.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ModeChooserInteractionTest {
    @get:Rule val compose = createComposeRule()

    @Test fun everyModeStaysReachableInAShortWindowWithDoubleSizeText() = checkModes(false)

    @Test fun androidSheetCanOwnTheScrollForAllSixModes() = checkModes(true)

    private fun checkModes(hostScrolls: Boolean) {
        val colors = CosmoColors::class.java.getConstructor(CosmoPaletteState::class.java)
            .newInstance(CosmoPaletteState(CosmoBrandPalettes.of(true), true))
        val selections = mutableListOf<AppMode>()
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(LocalCosmoColors provides colors, LocalCosmoType provides rememberCosmoType(),
                    LocalDensity provides Density(1f, 2f), LocalReducedMotion provides true) {
                    val host = Modifier.size(320.dp, 350.dp)
                    Box(if (hostScrolls) host.verticalScroll(rememberScrollState()) else host) {
                        KitModeSheetContent(AppMode.MUSIC, { selections.add(it) }, {}, emptyMap())
                    }
                }
            }
        }
        val modes = AppModes.shown()
        assertEquals(6, modes.size)
        for (mode in modes) {
            compose.onNodeWithTag("mode:card:${mode.name.lowercase()}").performScrollTo().assertIsDisplayed()
                .assertHasClickAction().requestFocus().performKeyInput { pressKey(Key.Enter) }
        }
        compose.runOnIdle { assertEquals(modes, selections) }
    }
}
