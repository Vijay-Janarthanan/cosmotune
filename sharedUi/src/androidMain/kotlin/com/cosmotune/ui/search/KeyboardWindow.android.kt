package com.cosmotune.ui.search

import android.view.Window
import android.view.WindowManager.LayoutParams
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import com.cosmotune.music.ui.theme.findWindow
import java.util.WeakHashMap

/** How many parts of each window hold it now: a mode flip can bring the next one in before the last one leaves. */
private val holders = WeakHashMap<Window, Int>()

private fun Window.meetKeyboard() {
    // In an edge-to-edge window "resize" resizes nothing: it only delivers the keyboard's insets, on every Android version. "Pan" is
    // named rather than left unspecified, which would keep the last choice in the attached view.
    @Suppress("DEPRECATION")
    val adjust = if ((holders[this] ?: 0) > 0) LayoutParams.SOFT_INPUT_ADJUST_RESIZE else LayoutParams.SOFT_INPUT_ADJUST_PAN
    setSoftInputMode((attributes.softInputMode and LayoutParams.SOFT_INPUT_MASK_ADJUST.inv()) or adjust)
}

@Composable
actual fun HoldWindowForKeyboard(hold: Boolean) {
    if (!hold) return
    val view = LocalView.current
    val window = remember(view) { findWindow(view) } ?: return
    DisposableEffect(window) {
        holders[window] = (holders[window] ?: 0) + 1
        window.meetKeyboard()
        onDispose {
            holders[window] = ((holders[window] ?: 1) - 1).coerceAtLeast(0)
            window.meetKeyboard()
        }
    }
    // Turning the phone can bring the activity's own choice back after this was composed.
    val orientation = LocalConfiguration.current.orientation
    val open = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(window, orientation, open) { window.meetKeyboard() }
}
