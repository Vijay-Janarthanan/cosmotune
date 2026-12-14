package com.cosmotune.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertTrue

/** Now Playing takes its colours from the cover: whatever the cover, the page's white words and its dim ones read on them ([playerMeshOf]). */
class PlayerMeshTest {
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    private fun contrast(ink: Color, ground: Color): Double {
        val over = ink.compositeOver(ground)
        val a = over.luminance().toDouble(); val b = ground.luminance().toDouble()
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }

    private val covers: Map<String, IntArray> = run {
        fun paint(at: (x: Int, y: Int) -> Int) = IntArray(32 * 32) { at(it % 32, it / 32) }
        mapOf(
            "white" to paint { _, _ -> rgb(255, 255, 255) },
            "black" to paint { _, _ -> rgb(0, 0, 0) },
            "yellow" to paint { _, _ -> rgb(250, 214, 40) },
            "grey ramp" to paint { x, y -> ((x + y) * 4).let { rgb(it, it, it) } },
            "sunset" to paint { _, y -> if (y < 16) rgb(24, 48, 96) else rgb(236, 148, 104) },
            "neon" to paint { x, _ -> if (x in 12..18) rgb(40, 180, 255) else rgb(8, 8, 18) },
        )
    }

    @Test fun theWordsReadOnEveryCoversColours() {
        for ((name, pixels) in covers) {
            val mesh = playerMeshOf(pixels)
            for (ground in listOf(mesh.base, mesh.top, mesh.side)) {
                assertTrue(contrast(Color.White, ground) >= 4.5, "$name: white on $ground")
                assertTrue(contrast(Color.White.copy(alpha = 0.72f), ground) >= 4.5, "$name: dim words on $ground")
            }
        }
    }
}
