package com.cosmotune.ui.watch

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.search.CosmoSearchFilter

/** A full-width chip when a phone divides a row evenly, or a fitted chip beside other filters. */
@Composable
internal fun WatchChoice(
    label: String, active: Boolean, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier,
    menu: String? = null, sort: Boolean = false, onClick: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    val ink = if (active) look.ground else look.ink
    Row(
        modifier.widthIn(max = 255.dp).heightIn(min = 42.dp).cosmoFocusRing(press, 22.dp).clip(CircleShape)
            .background(if (active) look.ink else look.chip)
            .clickable(press, LocalIndication.current, role = if (menu == null) Role.Tab else Role.DropdownList,
                onClickLabel = menu?.let { "Choose $it" }, onClick = onClick)
            .semantics { selected = active }.padding(horizontal = 13.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (sort) Icon(CosmoIcons.Sort, null, tint = ink, modifier = Modifier.size(17.dp))
        Text(label, style = fonts.chip.copy(fontSize = 14.sp, lineHeight = 18.sp), color = ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (menu != null) Icon(CosmoIcons.ChevronDown, null, tint = ink, modifier = Modifier.size(15.dp))
    }
}

@Composable
internal fun WatchFilterMenu(
    filter: CosmoSearchFilter, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier, fill: Boolean = false,
) {
    var open by remember(filter.id) { mutableStateOf(false) }
    val sort = filter.id == "sort"
    val chosen = filter.options.firstOrNull { it.id == filter.selected }?.label
    val label = if (filter.active || sort) chosen ?: filter.label else filter.label
    Box(modifier) {
        WatchChoice(label, filter.active, fonts, look,
            (if (fill) Modifier.fillMaxWidth() else Modifier.widthIn(max = 216.dp)).testTag("search:filter:${filter.id}"),
            menu = filter.label, sort = sort) { open = true }
        if (open) OrbitMenu(true, { open = false }, fonts = fonts, look = look, header = filter.label,
            items = filter.options.map { option ->
                OrbitMenuItem(option.label, selected = option.id == filter.selected) { filter.onSelect(option.id) }
            })
    }
}

internal fun watchTitleCount(count: Int) = if (count == 1) "1 title" else "$count titles"
