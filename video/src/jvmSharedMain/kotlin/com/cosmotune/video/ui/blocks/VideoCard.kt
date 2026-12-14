package com.cosmotune.video.ui.blocks

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.theme.CosmoSpacing
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_more
import org.jetbrains.compose.resources.stringResource

/**
 * A video as a card across the page (a single search result): the picture, then the channel's disc beside the title and the line. It
 * stands in the page's 16 dp margin with 12 dp after it, so a list needs no padding of its own.
 *
 * A tap calls [onClick]; a hold, a right click and the screen reader's "More options" call [onMore] (the video sheet).
 * [watchedFraction] puts a moon before the line, [title] stands in for the item's (a DeArrow title), [downloaded] says so in the
 * line, [onAvatarClick] opens the channel. On a wide page the grid ([videoGridItems]) draws the same card in its cells.
 */
@Composable
fun VideoCard(
    item: VideoItem,
    onClick: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    watchedFraction: Float? = null,
    title: String = item.title,
    downloaded: Boolean = false,
    onAvatarClick: (() -> Unit)? = null,
) {
    VideoCardBody(item, onClick, onMore, modifier.padding(horizontal = CosmoSpacing.margin).padding(bottom = CARD_AFTER), watchedFraction, title, downloaded, onAvatarClick = onAvatarClick)
}

/**
 * The one card anatomy: the phone's [VideoCard] stands it in the page's margin, the wide grid in a cell ([width] unspecified: the
 * cell's width), a shelf at its card width. [avatar] false leaves the channel's disc out (a shelf, where the channel is in the meta).
 */
@Composable
internal fun VideoCardBody(
    item: VideoItem,
    onClick: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier,
    watchedFraction: Float?,
    title: String,
    downloaded: Boolean,
    onAvatarClick: (() -> Unit)? = null,
    width: Dp = Dp.Unspecified,
    avatar: Boolean = true,
) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val meta = CardMetaLine(item, rememberNowMs(), downloaded = downloaded)
    val more = stringResource(Res.string.video_more)
    val hover = rememberCardHover()
    if (!item.isPlaylistCard) PreResolveOnHover(hover, item)
    Column(
        with(hover) { modifier.then(if (width == Dp.Unspecified) Modifier.fillMaxWidth() else Modifier.width(width)).track() }
            .semantics { customActions = listOf(CustomAccessibilityAction(more) { onMore(); true }) }
            .videoClickable(CARD_RADIUS, onClick, onMore),
    ) {
        ThumbnailFrame(item.thumbnailUrl, with(hover) { Modifier.fillMaxWidth().aspectRatio(16f / 9f).lifted() }, CARD_SHAPE,
            badge = badgeText(item), badgeLive = item.isLive && item.playlist == null)
        Row(Modifier.padding(top = 9.dp, bottom = 4.dp)) {
            if (avatar && !item.isPlaylistCard) {
                val tap = if (onAvatarClick != null) Modifier.clip(CircleShape).clickable(role = Role.Button, onClick = onAvatarClick) else Modifier
                ChannelAvatar(item.channelAvatarUrl, CARD_AVATAR, tap, name = item.channelName)
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = fonts.title.copy(fontSize = 14.sp, lineHeight = 18.sp), color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 4.dp))
                VideoMetaText(meta, live = item.isLive, watched = watchedFraction, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

private val CARD_RADIUS = 16.dp
private val CARD_SHAPE = RoundedCornerShape(CARD_RADIUS)

/** The room after a card of a list (12 dp, so two to three cards show on a phone's screen). */
private val CARD_AFTER = 12.dp

/** The channel's disc beside a card's words (the board's 32 dp). */
private val CARD_AVATAR = 32.dp
