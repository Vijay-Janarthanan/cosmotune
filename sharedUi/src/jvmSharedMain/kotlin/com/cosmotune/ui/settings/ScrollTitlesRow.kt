package com.cosmotune.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.cosmotune.ui.orbit.OrbitSwitchRow

const val SCROLL_TITLES_TITLE = "Scroll long titles"
const val SCROLL_TITLES_LINE = "Off: a title too long for its line is cut with an ellipsis and stays still"

/** The Look and colours switch for scrolling titles; on by default. */
@Composable
fun ScrollTitlesRow() {
    val look = rememberCosmoLookSettings()
    val scroll by look.scrollTitles.collectAsState()
    OrbitSwitchRow(
        title = SCROLL_TITLES_TITLE,
        detail = SCROLL_TITLES_LINE,
        checked = scroll,
        onChange = look::setScrollTitles,
        description = SCROLL_TITLES_TITLE,
    )
}
