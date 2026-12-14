package com.cosmotune.ui.nowplaying

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.music.playback.recovery.PlaybackReconnectStatus
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.shell.LocalCosmoPlayerDismiss

/** Which panel is open: the lyrics, Up next or Related; [NONE] only on the phone, where a panel can be closed again. */
internal enum class NowPlayingPanel { NONE, LYRICS, UP_NEXT, RELATED }

/**
 * The wide page's top row: the round chevron that closes the player, where the music comes from (a tap goes back there), and what is
 * switched on ([status]: the sleep timer, Automix, casting...) at its end.
 */
@Composable
internal fun NowPlayingTopRow(source: String, onOpenOrigin: () -> Unit, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier, status: @Composable () -> Unit = {}) {
    val dismiss = LocalCosmoPlayerDismiss.current
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        OrbitRoundButton(CosmoIcons.ChevronDown, "Close the player", look.ink, dismiss, size = 44.dp)
        // While a dropped connection is being waited out, the row says so instead of where the music comes from; play spins meanwhile.
        val reconnecting by PlaybackReconnectStatus.reconnecting.collectAsState()
        Box(Modifier.weight(1f)) {
            Text(
                if (reconnecting != null) PlaybackReconnectStatus.LABEL else "From $source", style = fonts.label, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onOpenOrigin).padding(vertical = 10.dp, horizontal = 8.dp),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { status() }
    }
}

/** The round "more" button beside the title and its menu of the rarer actions; [overlay] is a menu one of its lines opens, anchored here. */
@Composable
internal fun MoreButton(more: List<OrbitMenuItem>, fonts: OrbitFonts, look: OrbitLook, size: Dp = 40.dp, overlay: @Composable () -> Unit = {}) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.testTag("nowplaying:more")) {
        OrbitRoundButton(CosmoIcons.More, "More", look.ink, { open = true }, on = open, onInk = look.ground, size = size, touch = 48.dp)
        OrbitMenu(open, { open = false }, more, fonts, look, header = "More")
        overlay()
    }
}
