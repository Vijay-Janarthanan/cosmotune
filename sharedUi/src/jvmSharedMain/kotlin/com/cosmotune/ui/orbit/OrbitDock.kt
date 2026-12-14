package com.cosmotune.ui.orbit

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.design.CapsuleGeometry
import com.cosmotune.ui.components.cosmoFocusRing

/*
 * The phone's dock (the Moonlight board's "Dock"): the small player, one pill in a touch of the cover's colour that fades towards its
 * end, over a row of three pieces: the round mode button, the tabs in one pill (the chosen one on the accent) and the round Search.
 */

/**
 * The small player in dp: a 58 dp pill, a 38 dp disc in a 46 dp orbit 6 dp in, a 36 dp round next button, and the 42 dp play button
 * 8 dp in from the end.
 */
internal object OrbitMiniMetrics {
    const val HEIGHT_DP = 58f
    const val RADIUS_DP = HEIGHT_DP / 2f
    const val PAD_START_DP = 6f
    const val RING_DP = 46f
    const val DISC_DP = 38f
    const val GAP_DP = 11f
    const val BUTTON_DP = 36f
    const val PLAY_DP = 42f
    const val PLAY_GAP_DP = 6f
    const val END_DP = 8f
    /** The touch target of the small player's buttons and play: 48 dp round the drawn circles. */
    const val TOUCH_DP = 48f

    val shape = androidx.compose.foundation.shape.RoundedCornerShape(RADIUS_DP.dp)

    /**
     * What the small player looks like to the player that grows out of it: its corners, the disc centred in its orbit, round, and the
     * words from the end of the orbit's gap to the next button.
     */
    val geometry = CapsuleGeometry(
        cornerRadiusDp = RADIUS_DP,
        coverInsetLeftDp = PAD_START_DP + (RING_DP - DISC_DP) / 2f,
        coverInsetTopDp = (HEIGHT_DP - DISC_DP) / 2f,
        coverSizeDp = DISC_DP,
        coverRadiusDp = DISC_DP / 2f,
        textStartDp = PAD_START_DP + RING_DP + GAP_DP,
        textEndDp = END_DP + PLAY_DP + PLAY_GAP_DP + BUTTON_DP + 8f,
    )
}

/** The tab bar in dp: 62 high, round ends, 5 dp inside; a tab fills the rest. The round buttons beside it are as tall. */
internal object OrbitDockMetrics {
    const val BAR_DP = 62f
    const val PAD_DP = 5f
    const val TAB_DP = 52f
    const val GAP_DP = 8f
}

/** The tab bar's ground: the chip's ink at 8 % laid over the page's ground, so it is solid over whatever scrolls under it. */
internal fun orbitDockFill(look: OrbitLook): Color = look.ink.copy(alpha = if (look.dark) 0.10f else 0.07f).compositeOver(look.ground)

/**
 * One tab with a visible label and one accessibility name, including the unread count. The pill under the chosen one is the bar's
 * ([orbitGlide]): it glides from tab to tab.
 */
@Composable
internal fun OrbitDockTab(
    label: String,
    icon: ImageVector,
    selectedIcon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    fonts: OrbitFonts,
    look: OrbitLook,
    modifier: Modifier = Modifier,
    interaction: MutableInteractionSource,
    count: Int? = null,
    small: Boolean = false,
) {
    val ink by animateColorAsState(if (selected) orbitActionInk(look) else look.ink.copy(alpha = 0.86f), tween(180), label = "tab-ink")
    // Hover or keyboard focus names the tab with its count ("Releases, 3 new"), which the short label under the icon leaves out.
    val tooltip = rememberOrbitTooltipState()
    Column(
        modifier
            .heightIn(min = OrbitDockMetrics.TAB_DP.dp)
            .widthIn(min = OrbitDockMetrics.TAB_DP.dp)
            .cosmoFocusRing(interaction, (OrbitDockMetrics.TAB_DP / 2).dp, floating = true)
            .clip(CircleShape)
            .orbitTooltip(tooltip, enabled = count != null && count > 0)
            .selectable(selected = selected, interactionSource = interaction, indication = null, role = Role.Tab, onClick = onClick)
            .semantics { contentDescription = orbitTabName(label, count) }
            .padding(horizontal = if (small) 1.dp else 3.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Box {
            Icon(if (selected) selectedIcon else icon, contentDescription = null, tint = ink, modifier = Modifier.size(22.dp))
            if (count != null && count > 0) OrbitBadge(count, look, Modifier.align(Alignment.TopEnd).offset(x = 8.dp, y = (-6).dp).clearAndSetSemantics {}, ring = if (selected) orbitActionFill(look) else orbitDockFill(look), onAction = selected)
        }
        Text(label, modifier = Modifier.clearAndSetSemantics {}, style = fonts.chip.copy(fontSize = if (small) 9.5.sp else 10.5.sp, lineHeight = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight(650)),
            color = ink, maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center, overflow = TextOverflow.Ellipsis)
        OrbitTooltipPill(tooltip, orbitTabName(label, count))
    }
}

/** What a screen reader hears for a tab with a count: "Releases, 3 new". */
internal fun orbitTabName(label: String, count: Int?): String = if (count != null && count > 0) "$label, $count new" else label

/**
 * The count badge of a tab or a rail item: 18 dp high, peach with dark ink, at least round; [ring] (the bar's fill) is a 2.5 dp ring
 * of the ground under it so it stands clear of the icon it sits on. [onAction]: it sits on the chosen tab's peach, so the two colours
 * change places.
 */
@Composable
fun OrbitBadge(count: Int, look: OrbitLook, modifier: Modifier = Modifier, ring: Color? = null, onAction: Boolean = false) {
    val fonts = orbitFonts()
    Box(
        modifier
            .then(if (ring != null) Modifier.background(ring, CircleShape).padding(2.5.dp) else Modifier)
            .height(18.dp).widthIn(min = 18.dp).clip(CircleShape).background(if (onAction) orbitActionInk(look) else if (look.dark) PEACH else Color(0xFFE0662C))
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            orbitCountText(count), style = fonts.chip.copy(fontSize = 11.sp, lineHeight = 12.sp, fontWeight = androidx.compose.ui.text.font.FontWeight(800)),
            color = if (onAction) orbitActionFill(look) else Color(0xFF2A1607), maxLines = 1,
        )
    }
}

/** A 36 dp round button of the small player, in its card's [ink], with a 48 dp touch target round it. */
@Composable
internal fun OrbitMiniButton(icon: ImageVector, label: String, ink: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    OrbitRoundButton(icon, label, ink, onClick, modifier, size = OrbitMiniMetrics.BUTTON_DP.dp, touch = OrbitMiniMetrics.TOUCH_DP.dp)
}
