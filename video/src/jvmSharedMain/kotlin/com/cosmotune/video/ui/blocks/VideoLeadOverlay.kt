package com.cosmotune.video.ui.blocks

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.OrbitMoon
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.PEACH
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.theme.tabular
import com.cosmotune.video.design.VideoText
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_badge_live
import com.cosmotune.video.resources.video_badge_upcoming
import com.cosmotune.video.resources.video_dl_resume
import com.cosmotune.video.resources.video_home_play_video
import com.cosmotune.video.resources.video_home_remove_later
import com.cosmotune.video.resources.video_home_save_later
import com.cosmotune.video.resources.video_home_time_chapter
import com.cosmotune.video.resources.video_home_time_left
import com.cosmotune.video.resources.video_local_resume
import com.cosmotune.video.resources.video_more
import com.cosmotune.video.ui.VideoIcons
import com.cosmotune.video.ui.home.FeaturedProgress
import com.cosmotune.video.ui.home.HeroArt
import org.jetbrains.compose.resources.stringResource

/** Keep the whole video frame clear. Only the caption grows with the title and playback controls. */
@Composable
internal fun VideoSpotlight(
    item: VideoItem, fill: Color, ink: Color, progress: FeaturedProgress?, watchedFraction: Float?,
    saved: Boolean, onWatchLater: () -> Unit, onPlay: () -> Unit, onChannel: (() -> Unit)?, onMore: () -> Unit,
    modifier: Modifier,
) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val more = stringResource(Res.string.video_more)
    val bookmark = remember { FocusRequester() }
    val play = remember { FocusRequester() }
    val fontScale = LocalDensity.current.fontScale
    BoxWithConstraints(
        modifier.fillMaxWidth().focusProperties { down = bookmark }
            .semantics { customActions = listOf(CustomAccessibilityAction(more) { onMore(); true }) }
            .videoClickable(26.dp, onPlay, onMore, surface = Modifier.clip(RoundedCornerShape(26.dp)).background(fill)
                .drawBehind {
                    val origin = Offset(size.width * 0.76f, size.height * 0.42f)
                    for (factor in listOf(0.34f, 0.46f, 0.58f)) {
                        drawCircle(ink.copy(alpha = 0.07f), size.width * factor, origin,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                    }
                })
            .testTag("video:lead"),
    ) {
        val cardWidth = maxWidth
        val wide = cardWidth >= 680.dp && cardWidth.value / fontScale.coerceAtLeast(1f) >= 510f
        val shortResume = progress != null && (cardWidth < 420.dp || fontScale > 1.12f)
        val artwork: @Composable (Modifier) -> Unit = { placement ->
            HeroArt(item, placement.aspectRatio(16f / 9f).testTag("video:lead-art"),
                RoundedCornerShape(16.dp), badge = false, highResolution = true)
        }
        val details: @Composable (Modifier) -> Unit = { placement ->
            Column(
                placement.testTag("video:lead-details"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val size = when {
                    wide && cardWidth >= 980.dp && item.title.length < 44 -> 35.sp
                    wide && cardWidth >= 840.dp -> 29.sp
                    item.title.length < 40 -> 25.sp
                    else -> 22.sp
                }
                Text(item.title, style = fonts.heroTitle.copy(fontSize = size, lineHeight = size * 1.19f),
                    color = ink, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                val duration = item.durationSec?.takeIf { it > 0 } ?: progress?.durationMs?.div(1_000)
                val badge = when {
                    item.isLive -> stringResource(Res.string.video_badge_live)
                    item.isUpcoming -> stringResource(Res.string.video_badge_upcoming)
                    else -> duration?.takeIf { it > 0 }?.let { VideoText.duration(it) }
                }
                val channel = item.channelName?.takeIf { it.isNotBlank() }
                val meta = MetaLine(item, rememberNowMs(), showChannel = false)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    val tap = remember { MutableInteractionSource() }
                    val link = if (onChannel != null) Modifier.cosmoFocusRing(tap, 10.dp)
                        .clickable(tap, LocalIndication.current, role = Role.Button, onClick = onChannel) else Modifier
                    if (channel != null || item.channelAvatarUrl != null) Row(
                        Modifier.weight(1f, fill = false).then(link).heightIn(min = 36.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (item.channelAvatarUrl != null) ChannelAvatar(item.channelAvatarUrl, 28.dp, Modifier, name = channel)
                        if (channel != null) Text(channel, style = fonts.title, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (watchedFraction != null) OrbitMoon(watchedFraction, look, size = 14.dp, color = PEACH)
                    if (badge != null) Text(badge, style = fonts.title.tabular(), color = ink, maxLines = 1)
                }
                if (progress != null) {
                    val time = VideoText.duration(progress.secondsLeft)
                    val label = if (progress.chapter == null) stringResource(Res.string.video_home_time_left, time)
                        else stringResource(Res.string.video_home_time_chapter, time, progress.chapter)
                    Text(label, style = fonts.body.copy(fontSize = 14.sp, lineHeight = 19.sp), color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Box(Modifier.testTag("video:lead-progress").fillMaxWidth().height(4.dp).background(ink.copy(alpha = 0.35f), CircleShape)) {
                        Box(Modifier.fillMaxWidth(progress.fraction).fillMaxHeight().background(PEACH, CircleShape))
                    }
                } else if ((wide || item.isUpcoming || channel == null) && meta.isNotBlank()) {
                    Text(meta, style = fonts.body, color = ink.copy(alpha = 0.9f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Row(Modifier.fillMaxWidth().padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val press = remember { MutableInteractionSource() }
                    val playLabel = if (progress == null) stringResource(Res.string.video_home_play_video)
                        else stringResource(Res.string.video_local_resume, VideoText.duration(progress.positionMs / 1_000))
                    Row(
                        Modifier.weight(1f, fill = !wide).focusRequester(play).focusProperties { up = bookmark }
                            .heightIn(min = 48.dp).cosmoFocusRing(press, 24.dp).clip(CircleShape).background(PEACH)
                            .semantics { contentDescription = playLabel }
                            .clickable(press, LocalIndication.current, role = Role.Button, onClick = onPlay)
                            .padding(horizontal = if (wide) 22.dp else 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    ) {
                        Icon(CosmoIcons.Play, null, tint = Color.Black, modifier = Modifier.size(20.dp))
                        Text(if (shortResume) stringResource(Res.string.video_dl_resume) else playLabel, style = fonts.title,
                            color = Color.Black, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    OrbitRoundButton(
                        if (saved) VideoIcons.BookmarkFilled else VideoIcons.Bookmark,
                        stringResource(if (saved) Res.string.video_home_remove_later else Res.string.video_home_save_later),
                        ink, onWatchLater,
                        modifier = Modifier.focusRequester(bookmark).focusProperties { down = play }.testTag("video:lead-bookmark"),
                        size = 48.dp, on = saved, toggled = saved, onInk = Color.Black,
                    )
                    OrbitRoundButton(CosmoIcons.More, more, ink, onMore, size = 48.dp)
                }
            }
        }
        if (wide) {
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                details(Modifier.weight(1f).padding(vertical = 10.dp))
                if (item.thumbnailUrl != null) artwork(Modifier.width(minOf(768.dp, cardWidth * 0.52f)))
            }
        } else {
            Column(Modifier.fillMaxWidth().padding(10.dp)) {
                if (item.thumbnailUrl != null) artwork(Modifier.fillMaxWidth())
                details(Modifier.fillMaxWidth().padding(start = 7.dp, end = 7.dp, top = 14.dp, bottom = 6.dp))
            }
        }
    }
}
