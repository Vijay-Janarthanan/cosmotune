package com.cosmotune.video.ui.blocks

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.OrbitTooltipPill
import com.cosmotune.ui.orbit.PEACH
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitTooltip
import com.cosmotune.ui.orbit.rememberOrbitTooltipState
import com.cosmotune.video.design.VideoText
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_home_remove_later
import com.cosmotune.video.resources.video_home_save_later
import com.cosmotune.video.resources.video_home_saved
import com.cosmotune.video.resources.video_home_time_chapter
import com.cosmotune.video.resources.video_home_time_left
import com.cosmotune.video.ui.VideoIcons
import com.cosmotune.video.ui.home.FeaturedProgress
import org.jetbrains.compose.resources.stringResource

/** Keep the same focus target when the bookmark expands to show its saved state. */
@Composable
internal fun BoxScope.FeaturedBookmark(saved: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(if (saved) Res.string.video_home_remove_later else Res.string.video_home_save_later)
    val tooltip = rememberOrbitTooltipState()
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier.align(Alignment.TopEnd).padding(9.dp)
            .testTag("video:lead-bookmark")
            .semantics { contentDescription = label }
            .orbitTooltip(tooltip)
            .toggleable(value = saved, interactionSource = interaction, indication = null, role = Role.Checkbox) { onToggle() }
            .padding(4.dp),
    ) {
        Row(
            Modifier.heightIn(min = 40.dp).cosmoFocusRing(interaction, 20.dp, floating = true)
                .clip(CircleShape).background(Color.Black.copy(alpha = 0.85f))
                .indication(interaction, LocalIndication.current).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (saved) VideoIcons.BookmarkFilled else VideoIcons.Bookmark, contentDescription = null,
                tint = if (saved) PEACH else Color.White, modifier = Modifier.size(20.dp))
            if (saved) Text(stringResource(Res.string.video_home_saved), color = PEACH, style = orbitFonts().label,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clearAndSetSemantics { })
        }
        OrbitTooltipPill(tooltip, label)
    }
}

@Composable
internal fun BoxScope.FeaturedProgressLabel(progress: FeaturedProgress) {
    val time = VideoText.duration(progress.secondsLeft)
    val label = if (progress.chapter == null) stringResource(Res.string.video_home_time_left, time)
        else stringResource(Res.string.video_home_time_chapter, time, progress.chapter)
    Row(
        // Leave the play button its full corner even with a long chapter or enlarged text.
        Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 68.dp, bottom = 17.dp)
            .background(Color.Black.copy(alpha = 0.85f), CircleShape)
            .padding(start = 10.dp, end = 12.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(CosmoIcons.Clock, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
        Text(label, style = orbitFonts().label.copy(fontSize = 13.sp), color = Color.White,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    Box(Modifier.align(Alignment.BottomStart).testTag("video:lead-progress").fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.35f))) {
        Box(Modifier.fillMaxWidth(progress.fraction).fillMaxHeight().background(PEACH, CircleShape))
    }
}
