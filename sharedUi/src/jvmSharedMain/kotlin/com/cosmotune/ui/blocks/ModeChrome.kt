package com.cosmotune.ui.blocks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * What the desktop sidebar of Podio and Manga selects: the sidebar rows write it and the page reads it, so the two never disagree.
 * Which mode is open is chosen from the profile menu, as in Music and Video, not from a row here.
 */
object ModeNav {
    val podioTab = kotlinx.coroutines.flow.MutableStateFlow("Home")
    val podioSaved = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** The open station page of Podio on the desktop; the bottom bar sets it when a radio station is clicked. */
    val podioDetail = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Stays pending while the desktop switches into Podio and mounts its episode player. */
    val podioOpenPlayer = kotlinx.coroutines.flow.MutableStateFlow(false)
    val mangaTab = kotlinx.coroutines.flow.MutableStateFlow("Home")
    /** Podio's Search row in the desktop sidebar and the page's search. */
    val podioSearch = ModeSearchNav()
    /** Read's and Manga's Search row in the desktop sidebar and the page's search (one of the two modes is open at a time). */
    val mangaSearch = ModeSearchNav()
}

/**
 * A desktop sidebar's Search row and the mode's search page: the page says whether its search is [open] (the row is lit then), and
 * the row's [tap] asks the page to open its search, or, when it is open already, to clear the box and focus it.
 */
class ModeSearchNav {
    val open = kotlinx.coroutines.flow.MutableStateFlow(false)
    val taps = kotlinx.coroutines.flow.MutableStateFlow(0)
    // Explicit clicks on the current tab do not change a StateFlow. Never replay them into a later visit.
    val reselects = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 1)
    val canGoBack = kotlinx.coroutines.flow.MutableStateFlow(false)
    val back = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    fun tap() { taps.value++ }
}

/** The owning platform supplies the same account/mode menu used by its Music header. */
val LocalModeProfileAction = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

/**
 * Shared native mode chrome: inherits Music's Material bridge, fonts and artwork palette. Modes are switched from the profile menu;
 * [LocalModeProfileAction] keeps that menu available when a phone replaces Music's root.
 * [onMusic] is the fallback for a host that supplies no profile menu.
 */
@Composable
fun ModePageHeader(title: String, subtitle: String, onMusic: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
        }
        val profile = LocalModeProfileAction.current
        if (profile != null) profile()
        else if (onMusic != null) FilledTonalButton(onClick = onMusic) { Text("Music") }
    }
}

@Composable
fun ModeTabs(tabs: List<String>, selectedTab: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        tabs.forEach { tab ->
            val active = selectedTab == tab
            Box(Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp))
                .background(if (active) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                .semantics { selected = active }.clickable(role = Role.Tab) { onSelect(tab) }.padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center) {
                Text(tab, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
