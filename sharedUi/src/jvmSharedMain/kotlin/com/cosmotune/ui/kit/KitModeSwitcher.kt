package com.cosmotune.ui.kit

import androidx.compose.foundation.background
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.cosmotune.design.AppMode
import com.cosmotune.design.AppModes
import com.cosmotune.music.sharedui.resources.Res
import com.cosmotune.music.sharedui.resources.cosmo_mode_manga
import com.cosmotune.music.sharedui.resources.cosmo_mode_music
import com.cosmotune.music.sharedui.resources.cosmo_mode_podio
import com.cosmotune.music.sharedui.resources.cosmo_mode_read
import com.cosmotune.music.sharedui.resources.cosmo_mode_switch
import com.cosmotune.music.sharedui.resources.cosmo_mode_video
import com.cosmotune.music.sharedui.resources.cosmo_mode_watch
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.AutoAwesomeMosaic
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import com.cosmotune.music.sharedui.resources.library
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.theme.LocalCosmoShell
import org.jetbrains.compose.resources.stringResource

/*
 * The mode switcher (DESIGN_SYSTEM.md 4.2): one control, in the same place, with the same behaviour in every mode. On the phone the
 * round button at the start of the dock opens the mode sheet ([KitModeButton]; the pill here is for the few pages without a dock); on the desktop
 * the sidebar holds all of them in one pill (`OrbitNavModes`), and Ctrl (Cmd on macOS) + 1 to 6 switches directly. Modes keep their own back stacks; the order is fixed (AppModes.switcherOrder) and the
 * unavailable ones are hidden.
 */

/** A mode's glyph. */
fun modeIcon(mode: AppMode): ImageVector = when (mode) {
    AppMode.MUSIC -> androidx.compose.material.icons.Icons.Rounded.MusicNote
    AppMode.VIDEO -> CosmoIcons.Video
    AppMode.PODIO -> androidx.compose.material.icons.Icons.Outlined.Podcasts
    AppMode.READ -> androidx.compose.material.icons.Icons.AutoMirrored.Outlined.MenuBook
    AppMode.MANGA -> androidx.compose.material.icons.Icons.Outlined.AutoAwesomeMosaic
    AppMode.LIBRARY -> CosmoIcons.Library
    AppMode.WATCH -> androidx.compose.material.icons.Icons.Rounded.Movie
}

/** A mode's name. */
@Composable
fun modeName(mode: AppMode): String = stringResource(
    when (mode) {
        AppMode.MUSIC -> Res.string.cosmo_mode_music
        AppMode.VIDEO -> Res.string.cosmo_mode_video
        AppMode.PODIO -> Res.string.cosmo_mode_podio
        AppMode.READ -> Res.string.cosmo_mode_read
        AppMode.MANGA -> Res.string.cosmo_mode_manga
        AppMode.LIBRARY -> Res.string.library
        AppMode.WATCH -> Res.string.cosmo_mode_watch
    },
)

/**
 * The mode pill as an Orbit chip: 40 dp (a 48 dp target), round, the chip fill, the mode's glyph, its name in the chip face and a
 * chevron in the dim ink; [collapsed] (a scrolled bar, the tablet rail) shows the glyph and the chevron only. A tap is [onClick]
 * (open the mode sheet).
 */
@Composable
fun KitModePill(mode: AppMode, onClick: () -> Unit, modifier: Modifier = Modifier, collapsed: Boolean = false) {
    val look = com.cosmotune.ui.orbit.orbitLook()
    val fonts = com.cosmotune.ui.orbit.orbitFonts()
    val name = modeName(mode)
    val switchLabel = stringResource(Res.string.cosmo_mode_switch)
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .height(40.dp)
            .cosmoFocusRing(interaction, 20.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(look.chip)
            .clickable(interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClickLabel = switchLabel, onClick = onClick)
            .semantics { contentDescription = "$name, $switchLabel" }
            .padding(start = 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(modeIcon(mode), contentDescription = null, tint = look.ink, modifier = Modifier.size(20.dp))
        if (!collapsed) Text(name, style = fonts.chip, color = look.ink, maxLines = 1)
        Icon(CosmoIcons.ChevronDown, contentDescription = null, tint = look.dim, modifier = Modifier.size(16.dp))
    }
}

/**
 * The phone's switcher in one piece: the [KitModePill] of the stored mode, which opens [KitModeSheet] and stores the mode chosen
 * (`CosmoLookSettings.setMode`, so every host switches with it). Draws nothing without the look's shell (no theme above).
 */
@Composable
fun KitModeSwitcher(modifier: Modifier = Modifier, collapsed: Boolean = false) {
    if (LocalHostSwitchesModes.current) return
    val settings = LocalCosmoShell.current?.settings ?: return
    val mode by settings.mode.collectAsState()
    var open by remember { mutableStateOf(false) }
    KitModePill(mode, onClick = { open = true }, modifier = modifier, collapsed = collapsed)
    if (open) KitModeSheet(current = mode, onSelect = settings::setMode, onDismiss = { open = false })
}

/** The shortcut a mode's line names: "⌘1" on macOS, "Ctrl+1" elsewhere; none past the sixth (the keys stop at 6). */
fun modeShortcutLabel(index: Int, mac: Boolean = com.cosmotune.ui.orbit.orbitIsMac): String? =
    if (index in 0 until 6) com.cosmotune.ui.orbit.orbitShortcut("${index + 1}", mac) else null

/**
 * The desktop's mode shortcuts: Ctrl (or Cmd) + 1 to 6 switches to that mode of the switcher's order. For a window's
 * `onPreviewKeyEvent`; true when the key was a mode shortcut and the mode was set.
 */
fun modeShortcut(event: KeyEvent, onSelect: (AppMode) -> Unit): Boolean {
    if (event.type != KeyEventType.KeyDown || !(event.isCtrlPressed || event.isMetaPressed)) return false
    val digit = when (event.key) {
        Key.One -> 1; Key.Two -> 2; Key.Three -> 3; Key.Four -> 4; Key.Five -> 5; Key.Six -> 6
        else -> return false
    }
    val mode = AppModes.forShortcut(digit) ?: return false
    onSelect(mode)
    return true
}
