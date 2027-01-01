package com.cosmotune.ui.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.*
import com.cosmotune.ui.sheets.CosmoDialog
import com.cosmotune.watch.ChannelFacets
import com.cosmotune.watch.ChannelFilter
import com.cosmotune.watch.Facet
import com.cosmotune.watch.LanguageCodes
import java.util.Locale

private enum class LivePanel(val title: String) {
    Filters("Filters"), Country("Country"), Language("Languages"), Category("Category"), Provider("Source"),
}

internal fun ChannelFilter.cleared() = ChannelFilter(webcams = webcams)
internal fun ChannelFilter.atHome() = this == cleared()
private fun qualityLabel(height: Int) = when (height) {
    2160 -> "4K"
    1080 -> "Full HD"
    720 -> "HD"
    else -> "Any quality"
}

private fun flag(id: String): String {
    val code = if (id.equals("uk", ignoreCase = true)) "GB" else id.uppercase(Locale.ROOT)
    if (code.length != 2 || code.any { it !in 'A'..'Z' }) return ""
    return code.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
}

internal fun languageName(id: String, fallback: String = id): String {
    val language = Locale.forLanguageTag(LanguageCodes.normalise(id))
    return language.getDisplayLanguage(Locale.ENGLISH).takeUnless { it.isBlank() || it == language.language } ?: fallback
}

private fun Facet.label(panel: LivePanel) = when (panel) {
    LivePanel.Language -> {
        val locale = Locale.forLanguageTag(LanguageCodes.normalise(id))
        val english = languageName(id, name)
        val native = locale.getDisplayLanguage(locale)
        if (native.isBlank() || native == locale.language || native.equals(english, true)) english else "$english · $native"
    }
    LivePanel.Country -> "${flag(id)}  $name".trim()
    else -> name
}

private fun ChannelFacets?.options(panel: LivePanel) = when (panel) {
    LivePanel.Country -> this?.countries.orEmpty()
    LivePanel.Language -> this?.languages.orEmpty()
    LivePanel.Category -> this?.categories.orEmpty()
    LivePanel.Provider -> this?.providers.orEmpty()
    LivePanel.Filters -> emptyList()
}

private fun ChannelFilter.label(panel: LivePanel, facets: ChannelFacets?): String? {
    val id = when (panel) {
        LivePanel.Country -> country
        LivePanel.Category -> category
        LivePanel.Provider -> pluginId
        LivePanel.Language -> return languages.takeIf { it.isNotEmpty() }?.joinToString(", ") { languageName(it) }
        LivePanel.Filters -> null
    } ?: return null
    return facets.options(panel).firstOrNull { it.id == id }?.label(panel) ?: id
}

private fun ChannelFilter.chosen(panel: LivePanel, value: String) = when (panel) {
    LivePanel.Country -> country == value
    LivePanel.Language -> value in languages
    LivePanel.Category -> category == value
    LivePanel.Provider -> pluginId == value
    LivePanel.Filters -> false
}

private fun ChannelFilter.choose(panel: LivePanel, value: String?) = when (panel) {
    LivePanel.Country -> copy(country = value)
    LivePanel.Category -> copy(category = value)
    LivePanel.Provider -> copy(pluginId = value)
    LivePanel.Language -> copy(languages = when {
        value == null -> emptySet()
        value in languages -> languages - value
        else -> languages + value
    })
    LivePanel.Filters -> this
}

/** Like the other Orbit chips, with a focus ring for a TV remote and room to grow with the font. */
@Composable
private fun LiveChip(
    title: String, on: Boolean, fonts: OrbitFonts, look: OrbitLook,
    tag: String, icon: ImageVector? = null, opens: Boolean = false, onClick: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    val ink = if (on) look.ground else look.ink
    Row(
        Modifier.testTag("live:$tag").heightIn(min = 48.dp).cosmoFocusRing(press, 22.dp)
            .clip(CircleShape).background(if (on) look.ink else look.chip)
            .clickable(press, androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClick = onClick)
            .semantics { selected = on }
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(18.dp), if (on) ink else look.accent)
        Text(title, style = fonts.chip, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (opens) Icon(CosmoIcons.ChevronDown, null, Modifier.size(16.dp), ink)
    }
}

@Composable
private fun DirectorySearch(value: String, hint: String, tag: String, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier, change: (String) -> Unit) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    OrbitSearchPill(value, change, {}, hint, fonts, look, remember { FocusRequester() },
        modifier.testTag(tag).semantics { contentDescription = hint },
        height = 48.dp + 18.dp * (scale - 1f))
}

@Composable
internal fun LiveControls(
    filter: ChannelFilter, facets: ChannelFacets?, frame: WatchFrame, fonts: OrbitFonts, look: OrbitLook,
    onChange: (ChannelFilter) -> Unit,
) {
    var sheet by remember { mutableStateOf<LivePanel?>(null) }
    val panelActive = filter.copy(favouritesOnly = false, query = null) != filter.cleared()
    val largeText = LocalDensity.current.fontScale > 1.25f
    val compact = !frame.wide || largeText
    val country = filter.label(LivePanel.Country, facets)
    val languages = filter.label(LivePanel.Language, facets)
    val genre = filter.category
    val queryHint = if (filter.webcams) "Search webcams" else "Search channels"
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = frame.side), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            DirectorySearch(filter.query.orEmpty(), queryHint, "live:search", fonts, look, Modifier.weight(1f)) {
                onChange(filter.copy(query = it.takeUnless(String::isEmpty)))
            }
            if (compact && !largeText && !filter.webcams) {
                LiveChip("Language", languages != null, fonts, look, "Language", opens = true) { sheet = LivePanel.Language }
            }
            if (!compact) {
                LiveChip("Country", country != null, fonts, look, "Country", opens = true) { sheet = LivePanel.Country }
                if (!filter.webcams) LiveChip("Language", languages != null, fonts, look, "Language", opens = true) { sheet = LivePanel.Language }
                LiveChip("Category", genre != null, fonts, look, "Category", opens = true) { sheet = LivePanel.Category }
            }
            if (!compact) LiveChip("Filters", panelActive, fonts, look, "Filters", icon = CosmoIcons.Sort) { sheet = LivePanel.Filters }
        }
        OrbitChipRow(frame.side) {
            LiveChip(if (filter.webcams) "Channels" else "All", !filter.webcams && !filter.favouritesOnly && genre == null, fonts, look, "channels") {
                onChange(if (filter.webcams) ChannelFilter() else filter.copy(favouritesOnly = false, category = null))
            }
            if (compact) LiveChip("Filters", panelActive, fonts, look, "Filters", icon = CosmoIcons.Sort) { sheet = LivePanel.Filters }
            LiveChip("Webcams", filter.webcams, fonts, look, "webcams") { if (!filter.webcams) onChange(ChannelFilter(webcams = true)) }
            LiveChip("Favourites", filter.favouritesOnly, fonts, look, "favourites", icon = CosmoIcons.Pin) {
                onChange(filter.copy(favouritesOnly = !filter.favouritesOnly))
            }
            if (largeText && !filter.webcams) LiveChip("Language", languages != null, fonts, look, "Language", opens = true) { sheet = LivePanel.Language }
            QuickPicks(filter, facets, fonts, look, onChange)
            if (compact) {
                LiveChip("Category", genre != null, fonts, look, "Category", opens = true) { sheet = LivePanel.Category }
                LiveChip("Country", country != null, fonts, look, "Country", opens = true) { sheet = LivePanel.Country }
            }
        }
        if (panelActive) OrbitChipRow(frame.side) {
            LiveChip("Clear filters", false, fonts, look, "clear", icon = CosmoIcons.Close) {
                onChange(filter.cleared().copy(query = filter.query))
            }
            for (panel in listOf(LivePanel.Country, LivePanel.Language, LivePanel.Category, LivePanel.Provider)) {
                val caption = filter.label(panel, facets) ?: continue
                val label = if (panel == LivePanel.Language && filter.languages.size > 2) "${filter.languages.size} languages" else caption
                LiveChip(label, true, fonts, look, "chosen:$panel", opens = true) { sheet = panel }
            }
            if (filter.minHeight > 0) LiveChip(qualityLabel(filter.minHeight), true, fonts, look, "chosen:resolution", icon = CosmoIcons.Close) { onChange(filter.copy(minHeight = 0)) }
            if (filter.workingOnly) LiveChip("Verified here", true, fonts, look, "chosen:working", icon = CosmoIcons.Close) { onChange(filter.copy(workingOnly = false)) }
            if (filter.guideOnly) LiveChip("With listings", true, fonts, look, "chosen:guide", icon = CosmoIcons.Close) { onChange(filter.copy(guideOnly = false)) }
        }
    }
    sheet?.let { start ->
        LiveFilterDialog(start, filter, facets, fonts, look, onChange, onClose = { sheet = null })
    }
}

@Composable
private fun QuickPicks(filter: ChannelFilter, facets: ChannelFacets?, fonts: OrbitFonts, look: OrbitLook, onChange: (ChannelFilter) -> Unit) {
    val local = facets?.countries?.firstOrNull { it.yours }
    if (local != null) LiveChip(local.name, local.id == filter.country, fonts, look, "local") {
        onChange(filter.copy(country = local.id.takeUnless { it == filter.country }))
    }
    val picks = if (filter.webcams) facets?.categories.orEmpty().take(4)
    else listOf("News", "Sports").mapNotNull { name -> facets?.categories?.firstOrNull { it.id.equals(name, ignoreCase = true) } }
    for (item in picks) {
        LiveChip(item.name, item.id == filter.category, fonts, look, "quick:${item.id}") {
            onChange(filter.copy(category = item.id.takeUnless { it == filter.category }))
        }
    }
    if (!filter.webcams) facets?.languages?.firstOrNull { it.yours }?.let { language ->
        LiveChip(languageName(language.id, language.name), language.id in filter.languages, fonts, look, "local-language") {
            onChange(filter.choose(LivePanel.Language, language.id))
        }
    }
}

@Composable
private fun LiveFilterDialog(
    start: LivePanel, selected: ChannelFilter, facets: ChannelFacets?, fonts: OrbitFonts, look: OrbitLook,
    change: (ChannelFilter) -> Unit, onClose: () -> Unit,
) {
    var panel by remember { mutableStateOf(start) }
    fun back() { if (panel == start) onClose() else panel = start }
    CosmoDialog(onDismiss = ::back, maxWidth = 580.dp) {
        Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(horizontal = 16.dp, vertical = 12.dp).testTag("live:filter-panel")) {
            val focus = remember { FocusRequester() }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (panel != start) OrbitRoundButton(CosmoIcons.ChevronLeft, "Back to filters", look.ink, ::back, size = 44.dp)
                Text(panel.title, color = look.ink, style = if (LocalDensity.current.fontScale > 1.25f) fonts.title else fonts.section, modifier = Modifier.weight(1f).semantics { heading() },
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                OrbitPillButton("Done", onClose, fonts, look, Modifier.focusRequester(focus).testTag("live:done"), primary = true)
            }
            // Focus a button, never the keyboard, when opening the dialog with a remote.
            LaunchedEffect(panel) { focus.requestFocus() }
            key(panel) {
                if (panel == LivePanel.Filters) {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val choices = listOf(LivePanel.Country, LivePanel.Language, LivePanel.Category, LivePanel.Provider)
                            .filterNot { selected.webcams && (it == LivePanel.Language || it == LivePanel.Provider) }
                        items(choices) { choice ->
                            val label = selected.label(choice, facets)
                            FilterRow(choice.title, label ?: "Any", fonts, look, "live:open:$choice") { panel = choice }
                        }
                        if (!selected.webcams) item {
                            OrbitLabel("Minimum quality", fonts, look.dim, Modifier.padding(top = 14.dp, start = 8.dp))
                        }
                        if (!selected.webcams) item {
                            OrbitChipRow(0.dp) {
                                listOf(0, 720, 1080, 2160).forEach { n ->
                                    LiveChip(if (n == 0) "Any" else qualityLabel(n), selected.minHeight == n, fonts, look, "quality:$n") {
                                        change(selected.copy(minHeight = n))
                                    }
                                }
                            }
                        }
                        item {
                            FilterRow("Verified here", "Only streams that played successfully on this device", fonts, look,
                                "live:working", selected.workingOnly) { change(selected.copy(workingOnly = !selected.workingOnly)) }
                        }
                        if (!selected.webcams) item {
                            FilterRow("With listings", "Only channels with programme information", fonts, look, "live:guide-only",
                                selected.guideOnly) { change(selected.copy(guideOnly = !selected.guideOnly)) }
                        }
                        item {
                            OrbitPillButton("Clear filters", { change(selected.cleared().copy(query = selected.query)) }, fonts, look,
                                Modifier.fillMaxWidth().padding(top = 8.dp).testTag("live:clear-dialog"))
                        }
                    }
                } else {
                    var words by remember { mutableStateOf("") }
                    var globe by remember { mutableStateOf(false) }
                    val values = remember(facets, panel, words) {
                        facets.options(panel).filter { words.isBlank() || it.label(panel).contains(words.trim(), true) || it.id.contains(words.trim(), true) }
                    }
                    val many = panel == LivePanel.Language
                    LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        item {
                            DirectorySearch(words, "Find ${panel.title.lowercase()}", "live:find:$panel", fonts, look,
                                Modifier.padding(bottom = 4.dp)) { words = it }
                        }
                        if (panel == LivePanel.Country) item {
                            LiveChip(if (globe) "Hide globe" else "Explore globe", globe, fonts, look, "globe", CosmoIcons.Explore) { globe = !globe }
                        }
                        if (globe) item {
                            LiveCountryGlobe(values, selected.country, { change(selected.copy(country = it)); back() }, fonts, look, Modifier.fillMaxWidth())
                        }
                        item {
                            FilterRow(if (many) "Any language" else "All", if (many) "Choose one or more. A channel can match any of them." else null, fonts, look,
                                "live:any:$panel", selected.label(panel, facets) == null) {
                                change(selected.choose(panel, null))
                                if (!many) back()
                            }
                        }
                        if (values.isEmpty()) item {
                            Text(if (facets == null) "Loading…" else "No matches. Try clearing a filter.", style = fonts.body,
                                color = look.dim, modifier = Modifier.padding(14.dp))
                        }
                        items(values, key = { it.id }) { facet ->
                            val on = selected.chosen(panel, facet.id)
                            val unit = if (selected.webcams) "webcam" else "channel"
                            FilterRow(facet.label(panel), "%,d %s".format(facet.count, if (facet.count == 1) unit else "${unit}s"),
                                fonts, look, "live:option:$panel:${facet.id}", on) {
                                change(selected.choose(panel, if (!many && on) null else facet.id))
                                if (!many) back()
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterRow(
    title: String, detail: String?, fonts: OrbitFonts, look: OrbitLook, tag: String, on: Boolean? = null, click: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).testTag(tag).cosmoFocusRing(press, 16.dp).clip(RoundedCornerShape(16.dp))
            .background(if (on == true) look.chip else Color.Transparent)
            .clickable(press, androidx.compose.foundation.LocalIndication.current, role = if (on == null) Role.Button else Role.Checkbox, onClick = click)
            .semantics { if (on != null) toggleableState = ToggleableState(on) }.padding(vertical = 8.dp, horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = fonts.title.copy(fontSize = 15.sp, lineHeight = 19.sp), color = look.ink)
            if (detail != null) Text(detail, style = fonts.body.copy(fontSize = 13.sp, lineHeight = 17.sp), color = look.dim)
        }
        if (on == null) Icon(CosmoIcons.ChevronRight, null, Modifier.size(20.dp), look.dim)
        else OrbitCheckMark(on, look)
    }
}
