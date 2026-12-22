package com.cosmotune.ui.kit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.cosmotune.design.AppMode
import com.cosmotune.design.AppModes
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMoon
import com.cosmotune.ui.orbit.OrbitTooltipPill
import com.cosmotune.ui.orbit.orbitActionFill
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.orbit.orbitTooltip
import com.cosmotune.ui.orbit.rememberOrbitTooltipState
import com.cosmotune.ui.theme.LocalCosmoShell
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.music.sharedui.resources.Res
import com.cosmotune.music.sharedui.resources.cosmo_mode_switch
import org.jetbrains.compose.resources.stringResource

/*
 * Switching modes the Moonlight way (the board's "Dock" and "Modes"): a round button with Cosmotune's crescent at the start of the
 * dock (and at the head of the rail), which opens a sheet of six cards. Each card wears its mode's colour and shows what was left
 * open there, when the host knows ([LocalModeGlances]).
 */

/** The shape of the picture a mode card shows: a record, a poster or a wide still. */
enum class ModeArt { ROUND, POSTER, WIDE }

/**
 * What was left open in a mode: one [line] ("22 min left", "Chapter 9"), its [art], and how far through it is ([fraction], drawn as
 * the moon).
 */
@Immutable
class ModeGlance(val line: String, val art: String? = null, val shape: ModeArt = ModeArt.ROUND, val fraction: Float? = null)

/** What each mode was left on, read while the sheet is open; null where no host gives it (the cards then say what the mode is for). */
val LocalModeGlances = staticCompositionLocalOf<(@Composable () -> Map<AppMode, ModeGlance>)?> { null }

/** A host such as Android TV may own the active mode through its own navigation bar. */
val LocalHostSwitchesModes = staticCompositionLocalOf { false }

/** A mode's colour on its card. */
internal fun modeColor(mode: AppMode): Color = when (mode) {
    AppMode.MUSIC, AppMode.LIBRARY -> Color(0xFF2C5C96)
    AppMode.VIDEO -> Color(0xFF8F6126)
    AppMode.WATCH -> Color(0xFF27447A)
    AppMode.PODIO -> Color(0xFF80521F)
    AppMode.READ -> Color(0xFF8C2434)
    AppMode.MANGA -> Color(0xFFB0301E)
}

/** What a mode is for, on a card with nothing left open. */
private fun modeLine(mode: AppMode): String = when (mode) {
    AppMode.MUSIC -> "Songs and albums"
    AppMode.VIDEO -> "Videos and Shorts"
    AppMode.WATCH -> "Films, TV and live"
    AppMode.PODIO -> "Radio & podcasts"
    AppMode.READ -> "Books and PDFs"
    AppMode.MANGA -> "Manga and novels"
    AppMode.LIBRARY -> "Everything you saved"
}

/** Cosmotune's crescent, in one colour. */
val CosmoCrescent: ImageVector by lazy {
    ImageVector.Builder(name = "CosmoCrescent", defaultWidth = 28.dp, defaultHeight = 28.dp, viewportWidth = 93f, viewportHeight = 93f).apply {
        addGroup(translationX = -13.5f, translationY = -13.5f)
        addPath(addPathNodes("M96.66,29.08 A44,44 0 1,0 105.07,76.73 A1.5,1.5 0 0,0 103.27,74.7 A22,22 0 0,1 84.52,71.56 A1,1 0 0,0 83.1,71.85 A22,23 0 1,1 77.89,40.9 A1,1 0 0,0 79.32,40.7 A22,22 0 0,1 95.67,31.61 A1.5,1.5 0 0,0 96.66,29.08 Z"), fill = SolidColor(Color.Black))
        addPath(addPathNodes("M75.88,48.01 A13.75,13.75 0 1,0 79.07,66.06 A22,22 0 0,1 75.88,48.01 Z"), fill = SolidColor(Color.Black))
        clearGroup()
    }.build()
}

/**
 * The round mode button: the crescent in the accent on [fill], [size] across, opening the mode sheet and storing the mode chosen (every
 * host switches with it). Draws nothing without the look's shell.
 */
@Composable
fun KitModeButton(size: Dp, fill: Color, modifier: Modifier = Modifier) {
    if (LocalHostSwitchesModes.current) return
    val settings = LocalCosmoShell.current?.settings ?: return
    val mode by settings.mode.collectAsState()
    var open by remember { mutableStateOf(false) }
    KitModeRound(mode, size, fill, onClick = { open = true }, modifier = modifier)
    if (open) KitModeSheet(current = mode, onSelect = settings::setMode, onDismiss = { open = false })
}

/** [KitModeButton]'s circle alone. */
@Composable
internal fun KitModeRound(mode: AppMode, size: Dp, fill: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val look = orbitLook()
    val switch = stringResource(Res.string.cosmo_mode_switch)
    val name = modeName(mode)
    val interaction = remember { MutableInteractionSource() }
    val tooltip = rememberOrbitTooltipState()
    Box(
        modifier.size(size).cosmoFocusRing(interaction, size / 2, floating = true).clip(CircleShape).background(fill)
            .orbitTooltip(tooltip)
            .selectable(selected = false, interactionSource = interaction, indication = LocalIndication.current, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "$name, $switch" }
            .testTag(MODE_BUTTON_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Icon(CosmoCrescent, contentDescription = null, tint = look.accent, modifier = Modifier.size(size * 0.46f))
        OrbitTooltipPill(tooltip, switch)
    }
}

/** The mode sheet: the six cards, the [current] one ringed. A tap switches and closes. */
@Composable
fun KitModeSheet(current: AppMode, onSelect: (AppMode) -> Unit, onDismiss: () -> Unit) {
    com.cosmotune.ui.orbit.OrbitPickerSheet(onDismiss = onDismiss) { KitModeSheetContent(current, onSelect, onDismiss) }
}

/** What [KitModeSheet] holds, on its own so a render can draw it without the sheet's window. [glances] stands in for the host's. */
@Composable
fun KitModeSheetContent(current: AppMode, onSelect: (AppMode) -> Unit, onDismiss: () -> Unit, glances: Map<AppMode, ModeGlance>? = null) {
    val found = glances ?: LocalModeGlances.current?.invoke().orEmpty()
    val look = orbitLook()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = maxWidth / LocalDensity.current.fontScale
        val columns = when {
            available >= 576.dp -> 3
            available >= 314.dp -> 2
            else -> 1
        }
        // Android's sheet already scrolls and measures its children with unbounded height.
        // Standalone and constrained hosts still need a scroller for large text.
        val scrolling = if (constraints.hasBoundedHeight) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(
            Modifier.fillMaxWidth().then(scrolling).padding(horizontal = 12.dp)
                .padding(top = 4.dp, bottom = 12.dp).selectableGroup().testTag("mode:sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            for (line in AppModes.shown().chunked(columns)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (mode in line) ModeCard(mode, mode == current, found[mode], look, Modifier.weight(1f)) { onSelect(mode); onDismiss() }
            }
        }
    }
}

@Composable
private fun ModeCard(mode: AppMode, chosen: Boolean, glance: ModeGlance?, look: OrbitLook, modifier: Modifier, onClick: () -> Unit) {
    val fonts = orbitFonts()
    val name = modeName(mode)
    val color = modeColor(mode)
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier
            .heightIn(min = 124.dp)
            .cosmoFocusRing(interaction, 26.dp)
            .then(if (chosen) Modifier.border(BorderStroke(3.dp, orbitActionFill(look)), shape).padding(3.dp) else Modifier)
            .clip(if (chosen) RoundedCornerShape(23.dp) else shape)
            .background(Brush.linearGradient(listOf(color, Color.Black.copy(alpha = 0.34f).compositeOver(color))))
            .selectable(selected = chosen, interactionSource = interaction, indication = LocalIndication.current, role = Role.Tab, onClick = onClick)
            .testTag("mode:card:${mode.name.lowercase()}"),
    ) {
        // The picture peeks out of the top corner, cut by the card.
        Box(Modifier.align(Alignment.TopEnd)) { ModePicture(mode, glance) }
        if (glance?.art != null) Box(Modifier.matchParentSize().background(
            Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .46f)))))
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(top = 34.dp).padding(if (chosen) 12.dp else 15.dp),
            verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            val fraction = glance?.fraction
            Box(Modifier.padding(bottom = 7.dp)) {
                if (fraction != null) OrbitMoon(fraction, look, size = 20.dp, color = Color.White)
                else Icon(modeIcon(mode), contentDescription = null, tint = Color.White, modifier = Modifier.size(21.dp))
            }
            Column {
                Text(name, style = fonts.title.copy(fontSize = androidx.compose.ui.unit.TextUnit(16f, androidx.compose.ui.unit.TextUnitType.Sp)), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(glance?.line ?: modeLine(mode), style = fonts.label, color = Color.White.copy(alpha = 0.86f),
                    maxLines = if (glance == null) 2 else 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun ModePicture(mode: AppMode, glance: ModeGlance?) {
    val art = glance?.art
    if (art == null) {
        Icon(modeIcon(mode), contentDescription = null, tint = Color.White.copy(alpha = 0.16f), modifier = Modifier.offset(x = 12.dp, y = (-10).dp).size(84.dp))
        return
    }
    val place = when (glance.shape) {
        ModeArt.ROUND -> Modifier.offset(x = 12.dp, y = (-12).dp).requiredSize(88.dp).clip(CircleShape)
        ModeArt.POSTER -> Modifier.offset(x = (-6).dp, y = (-14).dp).rotate(11f).requiredSize(54.dp, 80.dp).clip(RoundedCornerShape(10.dp))
        ModeArt.WIDE -> Modifier.offset(x = 16.dp, y = (-4).dp).rotate(-8f).requiredSize(104.dp, 70.dp).clip(RoundedCornerShape(14.dp))
    }
    AsyncImage(art, contentDescription = null, contentScale = ContentScale.Crop, modifier = place)
}

/** The test tag of the dock's and the rail's mode button. */
const val MODE_BUTTON_TAG = "nav:mode"
