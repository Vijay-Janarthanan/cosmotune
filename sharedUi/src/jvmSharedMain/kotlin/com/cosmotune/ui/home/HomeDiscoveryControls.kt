package com.cosmotune.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cosmotune.music.data.recommendations.DiscoveryPreferences
import com.cosmotune.music.data.recommendations.DiscoveryLead
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitChip
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.OrbitRing
import com.cosmotune.ui.orbit.LocalOrbitUndo
import com.cosmotune.ui.orbit.OrbitUndoHost
import com.cosmotune.ui.orbit.rememberOrbitUndo
import com.cosmotune.ui.orbit.showThen
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.theme.CosmoSpacing
import com.cosmotune.ui.theme.LocalCosmoColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keep every choice in view. Large text and long country names can wrap onto a second line. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeDiscoveryControls(onRefresh: () -> Unit, onCreatePlaylist: (() -> Unit)? = null) {
    val selected by DiscoveryPreferences.state.collectAsStateWithLifecycle()
    val host = LocalOrbitUndo.current
    val undo = host ?: rememberOrbitUndo()
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val countries = DiscoveryPreferences.countries
    val languages = DiscoveryPreferences.languages
    fun save(value: com.cosmotune.music.data.recommendations.DiscoveryRegion, refresh: Boolean = true) {
        if (saving || value == selected) return
        saving = true; error = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) { DiscoveryPreferences.save(value) }
                if (refresh) {
                    DiscoveryPreferences.undoable.value?.takeIf { it.region == value }?.let { change ->
                        undo.showThen(change.label) {
                            try {
                                withContext(Dispatchers.IO) { DiscoveryPreferences.undo(change) }
                                onRefresh()
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (_: Exception) { error = true }
                        }
                    }
                    onRefresh()
                }
            }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (_: Exception) { error = true }
            finally { saving = false }
        }
    }
    val fonts = orbitFonts()
    val look = orbitLook()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val compact = maxWidth < 840.dp && onCreatePlaylist != null
            val small = maxWidth < 380.dp
            val inset = if (small) 8.dp else CosmoSpacing.margin
            val gap = if (small) 4.dp else 6.dp
            val lead = when (selected.lead) {
                DiscoveryLead.PERSONAL -> if (small) "Mixes" else "My mixes"
                DiscoveryLead.REGIONAL -> "Regional"
                DiscoveryLead.FOLLOWING -> "Artists"
            }
            val language = languages.find { it.first == selected.musicLanguage }?.second ?: selected.languageLabel
            val playlistLabel = if (language.length >= 8 && maxWidth < 460.dp) "" else "Playlist"
            val country = when (selected.country) {
                "GB" -> "UK"
                "US" -> "US"
                else -> selected.countryLabel
            }
            val padding = if (small) 6.dp else if (maxWidth < 420.dp) 10.dp else 12.dp
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = inset),
                horizontalArrangement = Arrangement.spacedBy(gap),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DiscoveryPicker("home:lead", "Show first", selected.lead.label, selected.lead.name,
                    DiscoveryLead.entries.map { it.name to it.label }, !saving, fonts, look, lead.takeIf { compact }, padding) {
                    save(selected.copy(lead = DiscoveryLead.valueOf(it)), refresh = false)
                }
                DiscoveryPicker("home:country", "Region", selected.countryLabel, selected.country, countries, !saving, fonts, look,
                    country.takeIf { compact }, padding) { save(selected.copy(country = it)) }
                DiscoveryPicker(
                    "home:language", "Language", language, selected.musicLanguage, languages, !saving, fonts, look,
                    language.takeIf { compact }, padding,
                ) { save(selected.copy(musicLanguage = it)) }
                if (onCreatePlaylist != null) {
                    val modifier = Modifier.testTag("home:make-playlist")
                    if (compact) CompactChoice(playlistLabel, "Make my playlist", onCreatePlaylist, fonts, look, padding, modifier, add = true)
                    else OrbitChip(
                        "Make my playlist", fonts, look, onCreatePlaylist, modifier,
                        leading = { Icon(CosmoIcons.Plus, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    )
                }
            }
        }
        if (host == null) OrbitUndoHost(undo, Modifier.padding(horizontal = CosmoSpacing.margin))
        if (saving) OrbitRing(20.dp, look.ink, progress = null, spinning = true, stroke = 1.5.dp, moon = 3.dp,
            modifier = Modifier.align(Alignment.CenterHorizontally).semantics { contentDescription = "Saving" })
        if (error) {
            Text(
                "Could not save discovery preferences. Try again.", style = fonts.body, color = Color(LocalCosmoColors.current.palette.danger),
                modifier = Modifier.padding(horizontal = CosmoSpacing.margin),
            )
        }
    }
}

@Composable
private fun CompactChoice(
    label: String, description: String, onClick: () -> Unit, fonts: OrbitFonts, look: OrbitLook,
    padding: Dp, modifier: Modifier, add: Boolean = false, enabled: Boolean = true,
) {
    Row(
        modifier.heightIn(min = 40.dp).clip(CircleShape).background(look.chip)
            .semantics { contentDescription = description }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = if (label.isEmpty()) 12.dp else padding),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (add) Icon(CosmoIcons.Plus, null, Modifier.size(if (label.isEmpty()) 16.dp else 14.dp), tint = look.ink)
        if (label.isNotEmpty()) Text(label, color = look.ink, style = if (padding <= 6.dp) fonts.chip.copy(fontSize = 13.sp) else fonts.chip)
        if (!add) Icon(CosmoIcons.ChevronDown, null, Modifier.size(14.dp), tint = look.dim)
    }
}

/** A chip that names its choice ("Region: India") with a chevron, and opens its list in the Orbit menu, the chosen one solid ink. */
@Composable
private fun DiscoveryPicker(
    tag: String,
    title: String,
    value: String,
    current: String,
    options: List<Pair<String, String>>,
    enabled: Boolean,
    fonts: OrbitFonts,
    look: OrbitLook,
    compactLabel: String?,
    padding: Dp,
    onSelect: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        val chip = Modifier.testTag(tag).alpha(if (enabled) 1f else 0.45f)
        if (compactLabel != null) CompactChoice(compactLabel, "$title: $value", { expanded = true }, fonts, look, padding, chip, enabled = enabled)
        else OrbitChip(
            "$title: $value", fonts, look, onClick = { if (enabled) expanded = true },
            modifier = chip,
            trailing = { Icon(CosmoIcons.ChevronDown, contentDescription = null, tint = look.dim, modifier = Modifier.size(16.dp)) },
            leading = null,
        )
        OrbitMenu(
            open = expanded,
            onDismiss = { expanded = false },
            items = options.map { (id, label) -> OrbitMenuItem(label, selected = id == current, testTag = "$tag:$id") { onSelect(id) } },
            fonts = fonts,
            look = look,
            header = title,
        )
    }
}
