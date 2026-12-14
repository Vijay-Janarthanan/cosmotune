package com.cosmotune.video.ui.blocks

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import com.cosmotune.ui.theme.LocalCosmoType
import com.cosmotune.video.design.Age
import com.cosmotune.video.design.AgeUnit
import com.cosmotune.video.design.VideoText
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_age_days
import com.cosmotune.video.resources.video_age_hours
import com.cosmotune.video.resources.video_age_minutes
import com.cosmotune.video.resources.video_age_months
import com.cosmotune.video.resources.video_age_now
import com.cosmotune.video.resources.video_age_weeks
import com.cosmotune.video.resources.video_age_years
import com.cosmotune.video.resources.video_dl_done_cd
import com.cosmotune.video.resources.video_views
import com.cosmotune.video.resources.video_views_none
import com.cosmotune.video.resources.video_watching
import com.cosmotune.video.ui.branding.rememberWholeVideoLabel
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.orbit.OrbitMoon
import com.cosmotune.ui.orbit.liveRed
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.video.resources.video_badge_live
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/*
 * The words under a video's title ("Channel, 1.2M views, 3 days ago") and the text styles the cards share.
 */

/** What stands between the parts of a line of facts ("Slow Roads, 412K views, 2 days ago"). */
internal const val META_JOIN = ", "

/** The clock the cards print ages against; a screen (or a render) may provide its own, the default is the wall clock read once per card. */
internal val LocalVideoNowMs = compositionLocalOf<Long?> { null }

/** "Now" for a card: [LocalVideoNowMs], else the wall clock at the card's first composition (a list does not tick). */
@Composable
internal fun rememberNowMs(): Long = LocalVideoNowMs.current ?: remember { System.currentTimeMillis() }

/**
 * The meta line of a video as one string (spec 5.0): the channel when [showChannel] is set and the item has one, then the views
 * ("1.2M views", "No views"; "1.2K watching" for a live stream) and the age ("3 days ago") against [nowMs]. A live stream has no age
 * and an upcoming one has no views: it shows the source's own text ("Premieres in 2 days"). An item with only an upload text
 * (the feed's, or the source's) shows that text in the age's place. Parts the item has no data for are left out; an item with
 * none of them gives an empty string.
 */
@Composable
fun MetaLine(item: VideoItem, nowMs: Long, showChannel: Boolean = true): String {
    val channel = if (showChannel) item.channelName?.takeIf { it.isNotBlank() } else null
    val views = viewsOf(item)
    val age = ageOf(item, nowMs)
    return remember(channel, views, age) { listOfNotNull(channel, views, age).joinToString(META_JOIN) }
}

/** "1.2M views", "No views", "1.2K watching" for a live stream; null when the source gave no number. */
@Composable
private fun viewsOf(item: VideoItem): String? {
    val count = item.viewCount
    return when {
        item.isUpcoming -> null
        item.isLive -> count?.let { stringResource(Res.string.video_watching, VideoText.compact(it)) }
        count == null -> null
        count <= 0L -> stringResource(Res.string.video_views_none)
        else -> stringResource(Res.string.video_views, VideoText.compact(count))
    }
}

/** "3 days ago", or the source's own words for a premiere or a date it only gave as text; a live stream has none. */
@Composable
private fun ageOf(item: VideoItem, nowMs: Long): String? {
    val uploadedAtMs = item.uploadedAtMs
    return when {
        item.isLive -> null
        item.isUpcoming -> item.uploadedText?.takeIf { it.isNotBlank() }
        uploadedAtMs != null -> ageText(VideoText.age(uploadedAtMs, nowMs))
        else -> item.uploadedText?.takeIf { it.isNotBlank() }
    }
}

/**
 * The line under a small card's or a row's title ("Desk Lab, 2 days ago"): the channel when [showChannel] is set, the views of a live
 * stream or of a card with no channel, the age, SponsorBlock's whole-video label ("Sponsored"), and "Downloaded" for a [downloaded]
 * video. The length is on the picture. A live card's red "Live" is the card's own.
 */
@Composable
fun CardMetaLine(item: VideoItem, nowMs: Long, showChannel: Boolean = true, downloaded: Boolean = false): String {
    val channel = if (showChannel) item.channelName?.takeIf { it.isNotBlank() } else null
    // A mix or playlist card says its byline ("Names and more") and nothing else.
    if (item.playlist != null) return item.channelName.orEmpty()
    val views = if (item.isLive || channel == null) viewsOf(item)?.replace(' ', '\u00A0') else null
    // A row may need two lines: the words of one fact stay together, so the line breaks after a comma.
    val age = ageOf(item, nowMs)?.replace(' ', '\u00A0')
    val mark = if (downloaded) stringResource(Res.string.video_dl_done_cd) else null
    val whole = rememberWholeVideoLabel(item)
    return remember(channel, views, age, whole, mark) { listOfNotNull(channel, views, age, whole, mark).joinToString(META_JOIN) }
}

/**
 * [meta] as every small card and row of Video writes it: a red "Live" first for a [live] stream, and a small moon before the words
 * once some of the video was watched ([watched]), in place of a bar under the picture.
 */
@Composable
internal fun VideoMetaText(meta: String, live: Boolean, watched: Float?, modifier: Modifier = Modifier, maxLines: Int = 1) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val liveWord = stringResource(Res.string.video_badge_live)
    val line = buildAnnotatedString {
        if (live) {
            withStyle(SpanStyle(color = liveRed(look), fontWeight = FontWeight.Bold)) { append(liveWord) }
            if (meta.isNotBlank()) append(META_JOIN)
        }
        append(meta)
    }
    if (line.isEmpty() && watched == null) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (watched != null) OrbitMoon(watched, look, Modifier.padding(end = 6.dp), size = 13.dp)
        Text(line, style = fonts.body.copy(fontSize = 12.sp, lineHeight = 16.sp), color = look.dim, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
    }
}

/** An [Age] in words, through the plural strings. */
@Composable
private fun ageText(age: Age): String = when (age.unit) {
    AgeUnit.NOW -> stringResource(Res.string.video_age_now)
    AgeUnit.MINUTES -> pluralStringResource(Res.plurals.video_age_minutes, age.count, age.count)
    AgeUnit.HOURS -> pluralStringResource(Res.plurals.video_age_hours, age.count, age.count)
    AgeUnit.DAYS -> pluralStringResource(Res.plurals.video_age_days, age.count, age.count)
    AgeUnit.WEEKS -> pluralStringResource(Res.plurals.video_age_weeks, age.count, age.count)
    AgeUnit.MONTHS -> pluralStringResource(Res.plurals.video_age_months, age.count, age.count)
    AgeUnit.YEARS -> pluralStringResource(Res.plurals.video_age_years, age.count, age.count)
}

/** A card or row title: the One `rowTitle`, taller lines for the scripts that need them. */
@Composable
internal fun rememberTitleStyle(text: String): TextStyle {
    val type = LocalCosmoType.current
    return remember(type, text) { type.forText(type.rowTitle, text) }
}

/** A meta line: the One `meta`. */
@Composable
internal fun rememberMetaStyle(text: String): TextStyle {
    val type = LocalCosmoType.current
    return remember(type, text) { type.forText(type.meta, text) }
}
