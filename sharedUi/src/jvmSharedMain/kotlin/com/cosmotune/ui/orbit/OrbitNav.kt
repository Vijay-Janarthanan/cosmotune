package com.cosmotune.ui.orbit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.design.AppModes
import com.cosmotune.design.ShellMetrics
import com.cosmotune.ui.components.CoverImage
import com.cosmotune.ui.kit.modeIcon
import com.cosmotune.ui.kit.modeName
import com.cosmotune.ui.kit.modeShortcutLabel
import com.cosmotune.ui.theme.cosmoPanelGround
import com.cosmotune.ui.theme.tabular
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import com.cosmotune.ui.room.LocalRoomLauncher
import com.cosmotune.ui.theme.LocalCosmoShell
import com.cosmotune.ui.theme.LocalCosmoType
import kotlin.math.cos
import kotlin.math.sin

/*
 * The left navigation's pieces: the floating panel, the modes in one pill, the pages and playlists as rows, and Home's room card
 * made small for the foot.
 */

/** A row's wash while the pointer is on it or presses it: the page's ink, faint. */
private fun wash(look: OrbitLook, hovered: Boolean, pressed: Boolean): Color =
    if (pressed) look.ink.copy(alpha = 0.10f) else if (hovered) look.ink.copy(alpha = 0.06f) else Color.Transparent

/**
 * The window's navigation as a panel that floats over the page: 10 dp off the window's edges, corners of 24 dp, see-through enough
 * that a page's picture shows faintly under it, in the playing cover's colour like the page ([cosmoPanelGround]). From the top: the host's [head] (the name, and the window's caption), the six modes
 * in one pill ([OrbitNavModes]), then the mode's own [content].
 */
@Composable
fun OrbitSidebar(head: @Composable () -> Unit, modifier: Modifier = Modifier, width: Dp = ShellMetrics.DESKTOP_SIDEBAR_DP.dp, modes: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val look = orbitLook()
    BoxWithConstraints(modifier.width(width).fillMaxHeight().padding(start = 10.dp, top = 10.dp, bottom = 10.dp)) {
        val labels = maxHeight >= 730.dp && maxWidth / LocalDensity.current.fontScale >= 196.dp
        Column(
            Modifier.fillMaxSize().clip(PANEL).cosmoPanelGround().border(1.dp, orbitFloatEdge(look), PANEL)
                .padding(start = if (modes) 12.dp else 4.dp, end = if (modes) 12.dp else 4.dp, bottom = 12.dp),
        ) {
            head()
            if (modes) OrbitNavModes(Modifier.padding(bottom = 10.dp), labelled = labels)
            content()
        }
    }
}

/**
 * The modes side by side in one pill, one click each: the open one stands on a brighter plate in the accent, which glides to the one
 * picked. Each names itself and its keys in a tooltip. Nothing without a shell, or with one mode only.
 */
@Composable
fun OrbitNavModes(modifier: Modifier = Modifier, labelled: Boolean = false) {
    val settings = LocalCosmoShell.current?.settings ?: return
    val look = orbitLook()
    val mode by settings.mode.collectAsState()
    val modes = AppModes.shown()
    if (modes.size < 2) return
    if (labelled) {
        val fonts = orbitFonts()
        Column(modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            modes.chunked(2).forEachIndexed { row, items ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items.forEachIndexed { col, item ->
                        val name = modeName(item)
                        val press = remember { MutableInteractionSource() }
                        val hover by press.collectIsHoveredAsState()
                        val on = item == mode
                        val ink = if (on) orbitActionInk(look) else look.ink
                        OrbitTooltip(name, Modifier.weight(1f), shortcut = modeShortcutLabel(row * 2 + col)) {
                            Row(Modifier.fillMaxWidth().height(40.dp).cosmoFocusRing(press, 13.dp, floating = true)
                                .clip(RoundedCornerShape(13.dp))
                                .background(if (on) orbitActionFill(look) else if (hover) look.row else look.chip)
                                .selectable(selected = on, interactionSource = press, indication = null, role = Role.Tab) { settings.setMode(item) }
                                .semantics { contentDescription = name }.pointerHoverIcon(PointerIcon.Hand)
                                .padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                                Icon(modeIcon(item), null, Modifier.size(16.dp), tint = ink)
                                Text(name, color = ink, style = fonts.chip.copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (items.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        return
    }
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(look.chip).padding(3.dp)
            .orbitGlide(modes.indexOf(mode), modes.size, if (look.dark) look.ink.copy(alpha = 0.16f) else look.ground.copy(alpha = 1f), corner = 11.dp).selectableGroup(),
    ) {
        modes.forEachIndexed { index, item ->
            val name = modeName(item)
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            val on = item == mode
            OrbitTooltip(name, Modifier.weight(1f), shortcut = modeShortcutLabel(index)) {
                Box(
                    Modifier.height(34.dp).cosmoFocusRing(interaction, 11.dp, floating = true)
                        .selectable(selected = on, interactionSource = interaction, indication = null, role = Role.Tab) { settings.setMode(item) }
                        .pointerHoverIcon(PointerIcon.Hand),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(modeIcon(item), contentDescription = name, tint = if (on) look.accent else look.ink.copy(alpha = if (hovered) 1f else 0.72f), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/**
 * A page of the navigation: a 38 dp row with its glyph in the accent and its name; the [selected] one stands on the chip fill, a
 * little heavier. [aside] is a short fact at the end (the queued downloads, how many sources are on).
 */
@Composable
fun OrbitNavChip(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, aside: String? = null) {
    val look = orbitLook()
    val fonts = orbitFonts()
    val type = LocalCosmoType.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .height(ROW)
            .cosmoFocusRing(interaction, ROW_RADIUS)
            .clip(RoundedCornerShape(ROW_RADIUS))
            .background(if (selected) look.chip else wash(look, hovered, pressed))
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick)
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = look.accent, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(11.dp))
        val style = fonts.chip.copy(fontSize = 14.5.sp, fontWeight = FontWeight(if (selected) 680 else 580))
        Text(label, style = type.forText(style, label), color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (aside != null) Text(aside, style = fonts.label.tabular(), color = look.dim, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
    }
}

/** A heading of the navigation ("Your playlists"), small and dim. */
@Composable
fun OrbitNavSectionLabel(text: String, modifier: Modifier = Modifier) {
    val look = orbitLook()
    Text(text, style = orbitFonts().label, color = look.dim, maxLines = 1, modifier = modifier)
}

/**
 * A playlist of the navigation (or a channel, its picture [round]): a 26 dp cover (the queue glyph without one) and its name, on the
 * same 38 dp row as the pages. [subtitle] (the song count) is told to a screen reader and not drawn.
 */
@Composable
fun OrbitNavPlaylist(title: String, subtitle: String?, imageUrl: String?, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, round: Boolean = false) {
    val look = orbitLook()
    val fonts = orbitFonts()
    val type = LocalCosmoType.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier
            .fillMaxWidth()
            .height(ROW)
            .cosmoFocusRing(interaction, ROW_RADIUS)
            .clip(RoundedCornerShape(ROW_RADIUS))
            .background(if (selected) look.chip else wash(look, hovered, pressed))
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .semantics { if (subtitle != null) stateDescription = subtitle }
            .pointerHoverIcon(PointerIcon.Hand)
            .padding(start = 7.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val shape = if (round) CircleShape else RoundedCornerShape(6.dp)
        if (imageUrl != null) {
            CoverImage(url = imageUrl, size = PLAYLIST_COVER, radius = if (round) PLAYLIST_COVER / 2 else 6.dp, shadow = false)
        } else {
            Box(Modifier.size(PLAYLIST_COVER).clip(shape).background(look.chip), contentAlignment = Alignment.Center) {
                Icon(CosmoIcons.Queue, contentDescription = null, tint = look.dim, modifier = Modifier.size(14.dp))
            }
        }
        val titleStyle = fonts.chip.copy(fontSize = 14.sp, fontWeight = FontWeight(if (selected) 680 else 560))
        Text(title, style = type.forText(titleStyle, title), color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/**
 * Home's indigo room card made small, for the foot of the navigation: the live dot and "LIVE ROOM · n", "Your room", and the room
 * drawn as a small system at its corner (a moon per person). A click opens the room, after [onOpen] (the profile drawer closes
 * itself there, so the room is not left under it). Nothing outside a room.
 */
@Composable
fun OrbitNavRoomCard(modifier: Modifier = Modifier, onOpen: () -> Unit = {}) {
    val room = LocalRoomLauncher.current?.takeIf { it.inRoom } ?: return
    val fonts = orbitFonts()
    val tone = roomCardColors(orbitLook())
    Box(
        modifier.fillMaxWidth().height(96.dp).clip(RoundedCornerShape(26.dp)).background(tone.fill)
            .clickable(role = Role.Button) { onOpen(); room.openRoom() }.pointerHoverIcon(PointerIcon.Hand),
    ) {
        Canvas(Modifier.align(Alignment.TopEnd).offset(x = 40.dp, y = (-44).dp).size(140.dp)) {
            val c = center
            drawCircle(tone.ink.copy(alpha = 0.16f), 30.dp.toPx(), c, style = Stroke(1.dp.toPx()))
            drawCircle(tone.ink.copy(alpha = 0.16f), 54.dp.toPx(), c, style = Stroke(1.dp.toPx()))
            drawCircle(tone.ink.copy(alpha = 0.22f), 13.dp.toPx(), c)
            val colors = listOf(Color(0xFFE9875A), Color(0xFF5B8C6A), Color(0xFF8B6CC9), Color(0xFFD9A441), Color(0xFF4F8FD9), Color(0xFFC96C9A))
            repeat(room.memberCount.coerceIn(1, 6)) { i ->
                val r = if (i % 2 == 0) 54.dp.toPx() else 30.dp.toPx()
                val a = Math.toRadians(115.0 + i * 40.0)
                drawCircle(colors[i % colors.size], 8.dp.toPx(), c + Offset((r * cos(a)).toFloat(), (r * sin(a)).toFloat()))
            }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(tone.live))
                Spacer(Modifier.width(8.dp))
                Text("Live room, ${room.memberCount} here", style = fonts.label, color = tone.dim, maxLines = 1)
            }
            Spacer(Modifier.height(6.dp))
            Text("Your room", style = fonts.section.copy(fontSize = 17.sp, lineHeight = 20.sp), color = tone.ink, maxLines = 1)
        }
    }
}

private val PANEL = RoundedCornerShape(24.dp)
private val ROW = 38.dp
private val ROW_RADIUS = 11.dp
private val PLAYLIST_COVER = 26.dp
