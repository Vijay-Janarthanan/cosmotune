package com.cosmotune.ui.nowplaying

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.settings.KeyValueStore
import com.cosmotune.ui.theme.CosmoShellState
import com.cosmotune.ui.theme.LocalCosmoColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
class PracticeLineTest {
    private fun SemanticsNode.flatten(): List<SemanticsNode> = listOf(this) + children.flatMap { it.flatten() }

    @Test fun tamilAndHindiWrapAtDoubleScale() {
        val colors = CosmoShellState(CosmoLookSettings(object : KeyValueStore {
            override fun getBoolean(key: String, default: Boolean) = default
            override fun putBoolean(key: String, value: Boolean) = Unit
        }), dark = true).coverColors
        for (words in listOf("தமிழ் மொழிப் பயிற்சி", "हिन्दी भाषा का अभ्यास")) {
            val scene = ImageComposeScene(width = 312, height = 900, density = Density(1f, 2f)) {
                CompositionLocalProvider(LocalCosmoColors provides colors) {
                    PracticeLine(words, "Pronunciation\nMeaning of the original")
                }
            }
            try {
                scene.render()
                val texts = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.flatten() }
                    .filter { it.config.getOrNull(SemanticsProperties.Text)?.isNotEmpty() == true }
                assertEquals(3, texts.size)
                assertTrue(texts.all { it.boundsInRoot.width <= 312f && it.boundsInRoot.height > 0 })
                assertTrue(texts.zipWithNext().all { (a, b) -> a.boundsInRoot.bottom <= b.boundsInRoot.top })
            } finally { scene.close() }
        }
    }
}
