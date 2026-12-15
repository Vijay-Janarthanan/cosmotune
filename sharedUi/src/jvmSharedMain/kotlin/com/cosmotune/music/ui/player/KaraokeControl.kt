package com.cosmotune.music.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.audio.KaraokeDsp
import com.cosmotune.ui.components.CosmoIcons

/**
 * Karaoke on the lyrics: a round microphone button that opens a slider for how far the singing is turned down
 * ([KaraokeDsp.level]). Shown when the lyrics are word-timed, and while karaoke is on, so it can always be turned off.
 */
@Composable
internal fun KaraokeControl(wordTimed: Boolean, modifier: Modifier = Modifier) {
    val level by KaraokeDsp.level.collectAsState()
    if (!wordTimed && level == 0f) return
    var open by remember { mutableStateOf(false) }
    val on = level > 0f
    Row(
        modifier.clip(CircleShape).background(Color.Black.copy(alpha = if (open) 0.82f else 0.35f)).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AnimatedVisibility(open, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Voice", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp, modifier = Modifier.padding(start = 12.dp, end = 6.dp))
                Slider(
                    value = 1f - level,
                    onValueChange = { KaraokeDsp.level.value = 1f - it },
                    modifier = Modifier.width(150.dp).semantics {
                        contentDescription = "Singing volume"
                        stateDescription = "${((1f - level) * 100).toInt()} percent"
                    },
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.25f)),
                )
            }
        }
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (on) Color.White else Color.Transparent)
                .clickable(role = Role.Button, onClickLabel = if (open) "Close karaoke" else "Open karaoke") { open = !open }
                .semantics { contentDescription = if (on) "Karaoke on" else "Karaoke" },
            contentAlignment = Alignment.Center,
        ) { Icon(CosmoIcons.Mic, null, tint = if (on) Color.Black else Color.White, modifier = Modifier.size(22.dp)) }
    }
}
