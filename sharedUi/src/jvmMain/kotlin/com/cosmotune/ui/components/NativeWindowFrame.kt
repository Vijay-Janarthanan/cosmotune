package com.cosmotune.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import com.cosmotune.ui.theme.LocalWindowDensity

/** Measure the slot at the app's interface size. Only the native peer converts its final
 * pixel bounds back to Swing coordinates, using the monitor's actual scale. */
@Composable
fun NativeWindowFrame(modifier: Modifier, content: @Composable (Modifier) -> Unit) {
    val windowDensity = LocalWindowDensity.current ?: LocalDensity.current
    Box(modifier) {
        CompositionLocalProvider(LocalDensity provides windowDensity) {
            content(Modifier.fillMaxSize())
        }
    }
}
