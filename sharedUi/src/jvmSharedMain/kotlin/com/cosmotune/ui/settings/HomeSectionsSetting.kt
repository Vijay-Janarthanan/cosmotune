package com.cosmotune.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitActionPill
import com.cosmotune.ui.orbit.OrbitSwitchRow
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook

const val HOME_SECTIONS_TITLE = "Home sections"
const val HOME_SECTIONS_LINE = "Choose what Home shows"

/** How many shelves show before "Show all". */
private const val SHELVES_SHOWN = 6

/**
 * Look and colours, Home sections (the upstream's Content preferences): a switch for the top card, the chips (quick links and moods)
 * and each shelf Home has shown, so a section the listener never uses can go. Turning one off takes it off Home at once.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun HomeSectionsSetting(modifier: Modifier = Modifier) {
    val settings = rememberCosmoLookSettings()
    val hidden by settings.hiddenHome.collectAsState()
    val shelves by settings.homeShelves.collectAsState()
    val order by settings.homeOrder.collectAsState()
    val labels by settings.homeLabels.collectAsState()
    var arranging by remember { mutableStateOf(false) }
    var showAll by remember { mutableStateOf(false) }
    val fonts = orbitFonts()
    val look = orbitLook()
    Column(modifier.fillMaxWidth()) {
        CosmoSettingsRow(icon = CosmoIcons.Home, title = HOME_SECTIONS_TITLE, subtitle = HOME_SECTIONS_LINE)
        Column(
            Modifier.padding(start = CosmoSettingsInsets.side, end = CosmoSettingsInsets.side, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val fixed = listOf(CosmoLookSettings.HOME_PICK_UP to "Pick up where you left off", CosmoLookSettings.HOME_CHIPS to "Quick links and moods")
            val sorted = order.sorted(shelves) { it }
            val listed = fixed + sorted.map { it to (labels[it] ?: it) }
            if (sorted.isNotEmpty()) OrbitActionPill(if (arranging) "Done" else "Arrange shelves", { arranging = !arranging }, fonts, look)
            (if (showAll) listed else listed.take(SHELVES_SHOWN + fixed.size)).forEach { (id, title) ->
                androidx.compose.runtime.key(id) {
                OrbitSwitchRow(
                    title = if (id in order.pinned) "$title · Pinned" else title,
                    checked = id !in hidden,
                    onChange = { shown -> settings.setHomeSectionHidden(id, !shown) },
                    description = "Show $title on Home",
                )
                if (arranging && id in sorted) {
                    val pin = id in order.pinned
                    val group = sorted.filter { (it in order.pinned) == pin }
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OrbitActionPill(if (pin) "Unpin" else "Pin", { settings.pinHomeShelf(id) }, fonts, look)
                        OrbitActionPill("Move up", { settings.moveHomeShelf(id, -1) }, fonts, look, enabled = group.first() != id)
                        OrbitActionPill("Move down", { settings.moveHomeShelf(id, 1) }, fonts, look, enabled = group.last() != id)
                    }
                }
                }
            }
            if (listed.size > SHELVES_SHOWN + fixed.size) {
                OrbitActionPill(if (showAll) "Show fewer" else "Show all ${listed.size}", { showAll = !showAll }, fonts, look)
            }
        }
    }
}
