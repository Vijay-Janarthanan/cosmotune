package com.cosmotune.ui.live

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.cosmotune.settings.PreferencesStore
import java.util.prefs.Preferences

private val processWide: LiveNowSettings by lazy {
    LiveNowSettings(PreferencesStore(Preferences.userRoot().node("com.cosmotune.desktop").node("live")))
}

@Composable
actual fun rememberLiveNowSettings(): LiveNowSettings = remember { processWide }
