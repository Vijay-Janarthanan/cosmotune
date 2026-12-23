package com.cosmotune.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.settings.PreferencesStore
import java.util.prefs.Preferences

// Our own child of the desktop settings node, apart from the app's own keys and from an installed copy of the upstream app.
private val processWide: CosmoLookSettings by lazy {
    CosmoLookSettings(PreferencesStore(Preferences.userRoot().node("com.cosmotune.desktop").node("look")))
}

/** The process's look settings outside composition (the desktop's "Keep downloaded" pass); the same one the screens use. */
fun cosmoLookSettings(): CosmoLookSettings = processWide

@Composable
actual fun rememberCosmoLookSettings(): CosmoLookSettings = remember { processWide }
