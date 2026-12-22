package com.cosmotune.music.ui.tv.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import com.cosmotune.music.data.model.artworkAt
import com.cosmotune.music.ui.tv.theme.TvDimensions
import com.cosmotune.music.ui.tv.theme.TvGlass
import com.cosmotune.music.ui.tv.theme.TvThemeColors
import com.cosmotune.music.ui.tv.theme.TvType
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.coverFill

/**
 * A release, track, episode or station. The intact cover and the right-hand backdrop share a
 * single bounded image request when the catalogue has no separate landscape art. The title and
 * actions sit on the dark part of the wash, even when the artwork itself is white.
 *
 * Only the actions take focus. Their row scrolls independently on small displays and at large
 * interface sizes. The header grows with its text so a second title line cannot hide the action.
 */
@Composable
internal fun TvColourCard(
    cover: String?,
    key: String,
    label: String,
    title: String,
    subtitle: String?,
    action: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: String? = null,
    description: String? = null,
    underTabs: Boolean = false,
    glyph: ImageVector = CosmoIcons.Waveform,
    actionIcon: ImageVector = CosmoIcons.Play,
    actionEnabled: Boolean = true,
    actionModifier: Modifier = Modifier,
    progress: (() -> Float)? = null,
    fallback: (@Composable BoxScope.() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val palette = TvThemeColors.current
    val ground = palette.ground
    val (tint, _) = coverFill(cover, key)
    val wash = if (palette.tintsCanvas) lerp(ground, tint, 0.6f) else ground
    val context = LocalPlatformContext.current
    val request = remember(cover, context) {
        cover?.takeIf { it.isNotBlank() }?.let {
            ImageRequest.Builder(context).data(it.artworkAt(960)).size(960, 960).build()
        }
    }
    val painter = rememberAsyncImagePainter(request)
    val state by painter.state.collectAsState()
    val loaded = state is AsyncImagePainter.State.Success
    BoxWithConstraints(modifier.fillMaxWidth().background(wash)) {
        val wide = maxWidth >= 800.dp
        val coverSize = (maxWidth * 0.19f).coerceIn(96.dp, if (underTabs) 206.dp else 166.dp)
        val shape = RoundedCornerShape(12.dp)
        Box(Modifier.matchParentSize()) {
            val art = Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(0.58f)
            if (loaded) Image(painter, null, art, contentScale = ContentScale.Crop, alpha = 0.58f)
            if (!backdrop.isNullOrBlank()) {
                AsyncImage(backdrop, null, art, contentScale = ContentScale.Crop)
            }
            Box(Modifier.matchParentSize()
                .background(Brush.horizontalGradient(
                    0f to lerp(ground, wash, 0.6f),
                    0.43f to wash,
                    0.66f to ground.copy(alpha = 0.80f),
                    1f to ground.copy(alpha = 0.06f),
                ))
                .background(Brush.verticalGradient(
                    0f to ground.copy(alpha = if (underTabs) 0.62f else 1f),
                    0.38f to Color.Transparent,
                    0.62f to Color.Transparent,
                    1f to ground,
                )),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(
                start = TvDimensions.SafeMarginHorizontal, end = TvDimensions.SafeMarginHorizontal,
                top = if (underTabs) TvDimensions.ContentTop + 6.dp else 12.dp,
                bottom = if (underTabs) 22.dp else 12.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(if (wide) 28.dp else 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(coverSize).shadow(14.dp, shape).clip(shape)
                    .background(TvGlass.Placeholder).border(1.dp, TvGlass.Hairline, shape),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    loaded -> Image(painter, null, Modifier.matchParentSize(), contentScale = ContentScale.Fit)
                    fallback != null -> fallback()
                    else -> Icon(glyph, null, Modifier.size(coverSize * 0.32f), tint = TvGlass.Peach)
                }
            }
            Column(Modifier.weight(1f)) {
                val textWidth = Modifier.fillMaxWidth(if (wide) 0.72f else 0.88f)
                Row(textWidth, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Icon(glyph, null, Modifier.size(16.dp), tint = TvGlass.Peach)
                    Text(
                        label.uppercase(), color = TvGlass.Peach,
                        style = TvType.Label.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                val titleSize = when {
                    !wide -> 24
                    title.length > 24 -> 28
                    else -> 36
                }
                Text(
                    title, textWidth.padding(top = 5.dp).semantics { heading() },
                    style = TvType.LargeTitle.copy(fontSize = titleSize.sp, lineHeight = (titleSize + 6).sp),
                    color = TvGlass.Ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) Text(
                    subtitle, textWidth.padding(top = 5.dp), style = TvType.Headline,
                    color = TvGlass.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (!description.isNullOrBlank()) Text(
                    description, textWidth.padding(top = 5.dp), style = TvType.Callout,
                    color = TvGlass.Ink.copy(alpha = 0.8f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (progress != null) TvPlaybackLine(progress, Modifier.padding(top = 11.dp).fillMaxWidth(0.62f))
                Row(
                    Modifier.padding(top = 9.dp).offset(x = (-8).dp)
                        .horizontalScroll(rememberScrollState()).padding(8.dp).focusGroup(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    TvButton(action, onAction, actionModifier, icon = actionIcon, enabled = actionEnabled, isPrimary = true)
                    actions()
                }
            }
        }
    }
}

/** Read the live playhead only in draw. Updating progress never recomposes the surrounding shelf. */
@Composable
internal fun TvPlaybackLine(progress: () -> Float, modifier: Modifier = Modifier) {
    Canvas(modifier.height(4.dp).clip(RoundedCornerShape(2.dp))) {
        drawRect(TvGlass.Ink.copy(alpha = 0.28f))
        drawRect(TvGlass.Peach, size = size.copy(width = size.width * progress().coerceIn(0f, 1f)))
    }
}
