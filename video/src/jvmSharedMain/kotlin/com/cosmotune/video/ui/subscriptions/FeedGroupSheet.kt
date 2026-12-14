package com.cosmotune.video.ui.subscriptions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitActionPill
import com.cosmotune.ui.orbit.OrbitCheckRow
import com.cosmotune.ui.orbit.OrbitFormField
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitSelectChip
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.sheets.CosmoSheetHeading
import com.cosmotune.ui.sheets.SurfaceSheetSwitch
import com.cosmotune.ui.theme.CosmoSpacing
import com.cosmotune.video.feed.FeedChannelGroup
import com.cosmotune.video.library.Subscription
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_group_all
import com.cosmotune.video.resources.video_group_channels
import com.cosmotune.video.resources.video_group_delete
import com.cosmotune.video.resources.video_group_edit
import com.cosmotune.video.resources.video_group_name
import com.cosmotune.video.resources.video_group_name_hint
import com.cosmotune.video.resources.video_group_new
import com.cosmotune.video.resources.video_group_save
import com.cosmotune.video.resources.video_other_title
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import org.jetbrains.compose.resources.stringResource

/**
 * The one chip that says whose videos the feed shows ("All channels", or the group's name): its menu holds the listener's groups, "New
 * group", "Edit group" while one is picked, and the channels followed on other sites ([otherSites] of them).
 */
@Composable
internal fun FeedGroupMenu(
    groups: List<FeedChannelGroup>,
    picked: FeedChannelGroup?,
    otherSites: Int,
    onSelect: (String?) -> Unit,
    onNew: () -> Unit,
    onEdit: (FeedChannelGroup) -> Unit,
    onOtherSites: () -> Unit,
) {
    val fonts = orbitFonts()
    val look = orbitLook()
    var open by remember { mutableStateOf(false) }
    val all = stringResource(Res.string.video_group_all)
    val edit = stringResource(Res.string.video_group_edit)
    val new = stringResource(Res.string.video_group_new)
    val other = stringResource(Res.string.video_other_title)
    Box {
        OrbitSelectChip(picked?.name ?: all, picked != null, fonts, look, onClick = { open = true }, haptic = false, opens = true)
        OrbitMenu(open, { open = false }, fonts = fonts, look = look, items = buildList {
            add(OrbitMenuItem(all, selected = picked == null) { onSelect(null) })
            groups.forEach { group -> add(OrbitMenuItem(group.name, selected = group.id == picked?.id) { onSelect(group.id) }) }
            if (picked != null) add(OrbitMenuItem(edit, icon = CosmoIcons.Settings) { onEdit(picked) })
            add(OrbitMenuItem(new, icon = CosmoIcons.Plus) { onNew() })
            add(OrbitMenuItem(other, detail = otherSites.takeIf { it > 0 }?.toString(), icon = CosmoIcons.Explore) { onOtherSites() })
        })
    }
}

/** Makes or changes a group: its name and the followed channels in it; Delete when it already exists. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedGroupSheet(
    group: FeedChannelGroup,
    isNew: Boolean,
    channels: List<Subscription>,
    onSave: (FeedChannelGroup) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val fonts = orbitFonts()
    val look = orbitLook()
    var name by remember(group.id) { mutableStateOf(group.name) }
    var picked by remember(group.id) { mutableStateOf(group.channelIds) }
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    SurfaceSheetSwitch(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        CosmoSheetHeading(stringResource(if (isNew) Res.string.video_group_new else Res.string.video_group_edit))
        Column(Modifier.padding(horizontal = CosmoSpacing.margin)) {
            OrbitFormField(
                value = name,
                onValueChange = { name = it.take(40) },
                placeholder = stringResource(Res.string.video_group_name_hint),
                label = stringResource(Res.string.video_group_name),
            )
            Spacer(Modifier.height(16.dp))
            OrbitLabel(stringResource(Res.string.video_group_channels, picked.size), fonts, look.dim)
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(Modifier.heightIn(max = windowHeight * 0.45f).padding(horizontal = CosmoSpacing.margin)) {
            items(channels, key = { it.channelId }) { channel ->
                OrbitCheckRow(
                    title = channel.name,
                    checked = channel.channelId in picked,
                    onChange = { on -> picked = if (on) picked + channel.channelId else picked - channel.channelId },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = CosmoSpacing.margin, end = CosmoSpacing.margin, top = 16.dp, bottom = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End),
        ) {
            if (!isNew) OrbitActionPill(stringResource(Res.string.video_group_delete), onDelete, fonts, look)
            OrbitActionPill(
                stringResource(Res.string.video_group_save),
                { onSave(group.copy(name = name, channelIds = picked)) },
                fonts,
                look,
                primary = true,
                enabled = name.isNotBlank(),
            )
        }
    }
}
