package com.cosmotune.ui.watch

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.OrbitSelectChip
import com.cosmotune.ui.sheets.CosmoAlertDialog
import com.cosmotune.watch.WatchStreamFilter
import com.cosmotune.watch.WatchStreamSort
import com.cosmotune.watch.WatchSourcePreferences
import com.cosmotune.watch.model.Stream

private enum class FilterMenu { AUDIO, QUALITY, SORT, MORE }

@Composable
internal fun WatchSourceFilters(
    streams: List<Stream>, filter: WatchStreamFilter, count: Int, compact: Boolean,
    fonts: OrbitFonts, look: OrbitLook, saved: WatchSourcePreferences, save: (WatchSourcePreferences) -> Unit,
    update: (WatchStreamFilter) -> Unit,
) {
    var menu by remember { mutableStateOf<FilterMenu?>(null) }
    val close = { menu = null }
    val extra = listOfNotNull(filter.providerId, filter.subtitleLanguage).size + if (filter.under4GB) 1 else 0
    if (streams.isEmpty() && !filter.hasFilters && saved == WatchSourcePreferences()) return
    val counts = remember(streams, filter) { filter.qualityCounts(streams) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(if (count == streams.size) "$count available" else "$count of ${streams.size}",
                style = fonts.section.copy(fontSize = if (compact) 17.sp else 20.sp, lineHeight = 24.sp),
                color = look.ink, modifier = Modifier.padding(vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite })
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.weight(1f, fill = false)) {
                    SourcePill(filter.audioLanguage ?: "All audio", null, fonts, look, Modifier.testTag("watch:source:audio"),
                        opens = true, selected = filter.audioLanguage != null) { menu = FilterMenu.AUDIO }
                    if (menu == FilterMenu.AUDIO) {
                        val languages = remember(streams) { WatchStreamFilter.audioLanguages(streams) }
                        FilterChoices("Audio language", languages, filter.audioLanguage, fonts, look, close) { update(filter.copy(audioLanguage = it)) }
                    }
                }
                Box {
                    SourcePill(null, CosmoIcons.Sort, fonts, look, Modifier.testTag("watch:source:sort"),
                        label = "Sort sources, ${filter.sort.label}", selected = filter.sort != WatchStreamSort.RECOMMENDED) { menu = FilterMenu.SORT }
                    if (menu == FilterMenu.SORT) OrbitMenu(true, close, fonts = fonts, look = look, header = "Sort sources",
                        items = WatchStreamSort.entries.map { sort -> OrbitMenuItem(sort.label, selected = filter.sort == sort) { update(filter.copy(sort = sort)) } })
                }
                SourcePill(null, Icons.Rounded.Tune, fonts, look, Modifier.testTag("watch:source:more"),
                    label = if (extra == 0) "Filters" else "$extra filters active", selected = extra > 0) { menu = FilterMenu.MORE }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WatchChoice("All  ${counts.values.sum()}", filter.quality == null, fonts, look) { update(filter.copy(quality = null)) }
                counts.forEach { (quality, matches) ->
                    WatchChoice("$quality  $matches", filter.quality == quality, fonts, look,
                        Modifier.testTag("watch:source:chip:$quality")) {
                        update(filter.copy(quality = quality))
                    }
                }
            }
            Box {
                SourcePill(null, CosmoIcons.ChevronDown, fonts, look, Modifier.testTag("watch:source:quality"),
                    label = "Video quality", fill = Color.Transparent) { menu = FilterMenu.QUALITY }
                if (menu == FilterMenu.QUALITY) FilterChoices("Video quality", counts.keys, filter.quality, fonts, look, close, counts) {
                    update(filter.copy(quality = it))
                }
            }
            if (filter.hasFilters && count > 0) SourcePill(null, CosmoIcons.Close, fonts, look, label = "Reset filters") {
                update(WatchStreamFilter(sort = filter.sort))
            }
        }
        val order = filter.providerOrder.mapNotNull { id -> streams.firstOrNull { it.source.pluginId == id }?.source?.pluginName }
        val active = listOfNotNull(filter.audioLanguage, filter.maxHeight?.let { "Up to ${it}p" },
            filter.subtitleLanguage?.let { "$it subtitles" }, order.takeIf { it.isNotEmpty() }?.joinToString(" → "))
        if (active.isNotEmpty()) Text(active.joinToString(" · "), style = fonts.body, color = look.dim)
    }
    if (menu == FilterMenu.MORE) MoreSourceFilters(streams, filter, fonts, look, close, saved, save) { update(it); close() }
}

@Composable
private fun FilterChoices(
    title: String, options: Collection<String>, selected: String?, fonts: OrbitFonts, look: OrbitLook,
    close: () -> Unit, counts: Map<String, Int>? = null, select: (String?) -> Unit,
) {
    OrbitMenu(true, close, fonts = fonts, look = look, header = title, items = buildList {
        val all = counts?.let { "All · ${it.values.sum()}" } ?: "All"
        add(OrbitMenuItem(all, selected = selected == null) { select(null) })
        options.forEach { value ->
            val count = counts?.get(value)
            add(OrbitMenuItem(
                title = if (count != null) "$value · $count" else value,
                selected = selected == value, enabled = count != 0, testTag = "watch:source:option:$value",
            ) { select(value) })
        }
        if (options.isEmpty()) add(OrbitMenuItem("Not reported by providers", enabled = false) {})
    })
}

@Composable
private fun MoreSourceFilters(
    streams: List<Stream>, filter: WatchStreamFilter, fonts: OrbitFonts, look: OrbitLook,
    close: () -> Unit, saved: WatchSourcePreferences, save: (WatchSourcePreferences) -> Unit, apply: (WatchStreamFilter) -> Unit,
) {
    var draft by remember { mutableStateOf(filter.copy(maxHeight = filter.preferences().maxHeight, quality = null)) }
    val count = remember(streams, draft) { draft.copy(sort = WatchStreamSort.RECOMMENDED).applyTo(streams).size }
    val providers = remember(streams) { streams.map { it.source }.distinctBy { it.pluginId } }
    val subtitles = remember(streams) { WatchStreamFilter.subtitleLanguages(streams) }
    CosmoAlertDialog(
        onDismissRequest = close, title = "Filter sources", confirmLabel = if (count == 1) "Show 1 result" else "Show $count results",
        onConfirm = { apply(draft) }, dismissLabel = "Clear all", onDismiss = { apply(WatchStreamFilter(sort = filter.sort)) },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Audio", style = fonts.title, color = look.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OrbitSelectChip("Any", draft.audioLanguage == null, fonts, look, onClick = { draft = draft.copy(audioLanguage = null) })
                (WatchStreamFilter.audioLanguages(streams) + listOfNotNull("Tamil", "English", draft.audioLanguage)).distinct().forEach { language ->
                    OrbitSelectChip(language, draft.audioLanguage == language, fonts, look, onClick = { draft = draft.copy(audioLanguage = language) })
                }
            }
            Text("Maximum resolution", style = fonts.title, color = look.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(null, 480, 720, 1080, 1440, 2160).forEach { height ->
                    OrbitSelectChip(height?.let { "${it}p" } ?: "Any", draft.maxHeight == height, fonts, look,
                        onClick = { draft = draft.copy(maxHeight = height) })
                }
            }
            Text("Provider", style = fonts.title, color = look.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OrbitSelectChip("All", draft.providerId == null, fonts, look, onClick = { draft = draft.copy(providerId = null) })
                providers.forEach { source ->
                    OrbitSelectChip(source.pluginName, draft.providerId == source.pluginId, fonts, look,
                        onClick = { draft = draft.copy(providerId = source.pluginId) })
                }
            }
            Text("Subtitles", style = fonts.title, color = look.ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OrbitSelectChip("Any", draft.subtitleLanguage == null, fonts, look, onClick = { draft = draft.copy(subtitleLanguage = null) })
                (subtitles + listOfNotNull("Tamil", "English", draft.subtitleLanguage)).distinct().forEach { language ->
                    OrbitSelectChip(language, draft.subtitleLanguage == language, fonts, look,
                        onClick = { draft = draft.copy(subtitleLanguage = language) })
                }
            }
            if (subtitles.isEmpty()) Text("No subtitle languages reported.", style = fonts.body, color = look.dim)
            Text("Provider order", style = fonts.title, color = look.ink)
            Text("Select in priority order. Select again to remove.", style = fonts.body, color = look.dim)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OrbitSelectChip("Automatic", draft.providerOrder.isEmpty(), fonts, look, onClick = { draft = draft.copy(providerOrder = emptyList()) })
                providers.forEach { source ->
                    val id = source.pluginId
                    val index = draft.providerOrder.indexOf(id)
                    OrbitSelectChip(if (index < 0) source.pluginName else "${index + 1}. ${source.pluginName}", index >= 0, fonts, look,
                        onClick = { draft = draft.copy(providerOrder = if (index >= 0) draft.providerOrder - id else draft.providerOrder + id) })
                }
            }
            OrbitSelectChip(if (draft.preferences() == saved) "Saved for this profile" else "Save for this profile",
                draft.preferences() == saved, fonts, look, onClick = { save(draft.preferences()); apply(draft) })
            OrbitSelectChip("Under 4 GB", draft.under4GB, fonts, look, onClick = { draft = draft.copy(under4GB = !draft.under4GB) })
        }
    }
}
