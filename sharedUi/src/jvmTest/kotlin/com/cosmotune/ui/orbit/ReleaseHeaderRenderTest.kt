package com.cosmotune.ui.orbit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.Density
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.theme.CosmoColors
import com.cosmotune.ui.theme.CosmoPaletteState
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.theme.LocalCosmoType
import com.cosmotune.ui.theme.LocalReducedMotion
import com.cosmotune.ui.theme.rememberCosmoType
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoilApi::class)
class ReleaseHeaderRenderTest {
    @Test fun allActionsStayVisibleInCompactAndWideAlbumHeaders() {
        // Optional local art for manual inspection. No provider or network is needed to measure the controls.
        val picture = System.getenv("COSMOTUNE_PREVIEW_COVER")?.let { path ->
            Image.makeFromEncoded(File(path).readBytes()).use { Bitmap.makeFromImage(it).asImage() }
        }
        for (width in listOf(248, 288, 328, 560, 780)) {
            val dark = width != 288 && width != 560
            val colors = CosmoColors(CosmoPaletteState(com.cosmotune.theme.OnePalette.of(dark, false), dark))
            val measured = mutableSetOf<String>()
            var headerHeight = 0
            fun button(name: String) = Modifier.onGloballyPositioned { node ->
                val left = node.positionInRoot().x
                assertTrue(left >= 0 && left + node.size.width <= width, "$name at $width dp")
                assertTrue(node.size.width >= 44, "$name was squeezed at $width dp")
                measured.add(name)
            }
            val scene = ImageComposeScene(width, 780, Density(1f, if (width < 320) 1.5f else 1f)) {
                MaterialTheme {
                    CompositionLocalProvider(
                        LocalInspectionMode provides (picture != null),
                        LocalAsyncImagePreviewHandler provides if (picture == null) {
                            LocalAsyncImagePreviewHandler.current
                        } else AsyncImagePreviewHandler { picture },
                        LocalCosmoColors provides colors, LocalCosmoType provides rememberCosmoType(), LocalReducedMotion provides true,
                    ) {
                        Box(Modifier.fillMaxSize().background(Color(colors.palette.backgroundTop))) {
                            OrbitReleaseCard(
                                cover = null, label = "Album · 2022 · 5 songs", title = "Vikram",
                                credit = "Anirudh Ravichander", onCredit = {}, playing = true, onPlay = {},
                                modifier = Modifier.fillMaxWidth().onGloballyPositioned { headerHeight = it.size.height },
                                lead = {
                                    OrbitHeaderButton(CosmoIcons.Heart, "Save", it, {}, button("Save"))
                                    OrbitHeaderButton(CosmoIcons.Download, "Download", it, {}, button("Download"))
                                },
                            ) {
                                OrbitHeaderButton(CosmoIcons.Shuffle, "Shuffle", it, {}, button("Shuffle"))
                                OrbitHeaderButton(CosmoIcons.MoreVertical, "More", it, {}, button("More"))
                            }
                        }
                    }
                }
            }
            try {
                scene.render(0)
                if (picture != null) {
                    val out = File("build/release-header").apply { mkdirs() }
                    scene.render(500_000_000L)
                    val data = requireNotNull(scene.render(2_000_000_000L).encodeToData(EncodedImageFormat.PNG))
                    File(out, "$width.png").writeBytes(data.bytes)
                }
                assertEquals(setOf("Save", "Download", "Shuffle", "More"), measured)
                assertTrue(headerHeight in 1..779, "Header height at $width dp")
            } finally {
                scene.close()
            }
        }
    }
}
