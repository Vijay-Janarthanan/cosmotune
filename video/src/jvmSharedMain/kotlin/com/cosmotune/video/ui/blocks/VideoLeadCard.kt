package com.cosmotune.video.ui.blocks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitMoon
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.theme.tabular
import com.cosmotune.video.design.VideoText
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_badge_live
import com.cosmotune.video.resources.video_local_resume
import com.cosmotune.video.resources.video_more
import com.cosmotune.video.resources.video_play
import com.cosmotune.video.ui.home.FeaturedProgress
import com.cosmotune.video.ui.home.HeroArt
import org.jetbrains.compose.resources.stringResource

/**
 * The one large card of a page (Home's first video, the newest of Following): the picture across the card with a see-through round
 * Play in its corner, and under it, on the picture's own colour, the channel's disc, the two-line title with the length at its end,
 * and the line ("Slow Roads, 412K views, 2 days ago"), led by a moon once some of it was watched. Everything else on the page is
 * small. A tap plays, the disc opens the channel ([onChannel]), the dots, a hold and a right click open the video's menu ([onMore]),
 * where Watch later and Save are. Home also offers Watch later on the picture, alongside any saved progress.
 */
@Composable
internal fun VideoLeadCard(
    item: VideoItem,
    onPlay: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    onChannel: (() -> Unit)? = null,
    watchedFraction: Float? = null,
    progress: FeaturedProgress? = null,
    inWatchLater: Boolean = false,
    onWatchLater: (() -> Unit)? = null,
) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val (fill, ink) = coverFill(item.thumbnailUrl, item.id)
    val more = stringResource(Res.string.video_more)
    val hover = rememberCardHover()
    // Keep the two thumbnail controls in the same vertical path as the bookmark expands.
    val bookmark = remember { FocusRequester() }
    val playButton = remember { FocusRequester() }
    PreResolveOnHover(hover, item)
    Column(
        with(hover) { modifier.fillMaxWidth().track() }
            .focusProperties { if (onWatchLater != null) down = bookmark }
            .semantics { customActions = listOf(CustomAccessibilityAction(more) { onMore(); true }) }
            .videoClickable(LEAD_RADIUS, onPlay, onMore, surface = Modifier.clip(LEAD_SHAPE).background(fill))
            .testTag("video:lead"),
    ) {
        Box(Modifier.clip(LEAD_SHAPE)) {
            HeroArt(item, with(hover) { Modifier.fillMaxWidth().aspectRatio(16f / 9f).lifted() }, LEAD_SHAPE, badge = false)
            if (onWatchLater != null) {
                FeaturedBookmark(inWatchLater, onWatchLater, Modifier.focusRequester(bookmark).focusProperties { down = playButton })
            }
            if (progress != null) FeaturedProgressLabel(progress)
            Box(Modifier.align(Alignment.BottomEnd).padding(12.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape)) {
                val play = if (progress == null) stringResource(Res.string.video_play)
                    else stringResource(Res.string.video_local_resume, VideoText.duration(progress.positionMs / 1_000))
                OrbitRoundButton(CosmoIcons.Play, play, Color.White, onPlay,
                    modifier = Modifier.focusRequester(playButton).focusProperties { if (onWatchLater != null) up = bookmark },
                    size = 44.dp, touch = 48.dp, bare = true)
            }
        }
        Row(Modifier.padding(start = 14.dp, top = 12.dp, end = 8.dp, bottom = 12.dp), verticalAlignment = Alignment.Top) {
            if (!item.channelName.isNullOrBlank() || item.channelAvatarUrl != null) {
                val tap = if (onChannel != null) Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onChannel) else Modifier
                ChannelAvatar(item.channelAvatarUrl, 34.dp, tap, name = item.channelName)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(item.title, style = fonts.title.copy(fontSize = 16.sp, lineHeight = 20.sp), color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val live = if (item.isLive) stringResource(Res.string.video_badge_live) else null
                val line = listOfNotNull(live, MetaLine(item, rememberNowMs()).takeIf { it.isNotEmpty() }).joinToString(META_JOIN)
                if (line.isNotEmpty()) Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (watchedFraction != null) OrbitMoon(watchedFraction, look, size = 14.dp, color = ink)
                    Text(line, style = fonts.body.copy(fontSize = 12.5.sp, lineHeight = 16.sp), color = ink.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                val seconds = item.durationSec?.takeIf { it > 0 } ?: progress?.durationMs?.div(1_000)
                val length = seconds?.takeIf { it > 0 && !item.isLive && !item.isUpcoming }?.let { VideoText.duration(it) }
                if (length != null) Text(length, style = fonts.body.copy(fontSize = 13.sp, lineHeight = 20.sp).tabular(), color = ink.copy(alpha = 0.85f), maxLines = 1, modifier = Modifier.padding(end = 6.dp))
                OrbitRoundButton(CosmoIcons.More, more, ink, onMore, size = 34.dp, bare = true)
            }
        }
    }
}

/**
 * A wide page's first block: the large card with the next few videos as small rows beside it ([rows], null when there are none, and
 * the card then keeps to [LEAD_ALONE]).
 */
@Composable
internal fun VideoLeadWide(card: @Composable (Modifier) -> Unit, rows: (@Composable () -> Unit)?, modifier: Modifier = Modifier) {
    if (rows == null) {
        card(modifier.widthIn(max = LEAD_ALONE))
        return
    }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        card(Modifier.weight(1f).widthIn(max = LEAD_ALONE))
        Column(Modifier.weight(1f)) { rows() }
    }
}

/** How many videos stand as small rows right after the large card, beside it on a wide page. */
internal const val LEAD_ROWS = 4

private val LEAD_RADIUS = 26.dp
private val LEAD_SHAPE = RoundedCornerShape(LEAD_RADIUS)
private val LEAD_ALONE = 620.dp
