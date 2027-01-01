package com.cosmotune.video.ui.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.OrbitActionPill
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.video.design.VideoText
import com.cosmotune.video.player.PlaybackUiState
import com.cosmotune.video.player.VideoPlayback
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_description
import com.cosmotune.video.resources.video_chapters
import com.cosmotune.video.resources.video_badge_live
import com.cosmotune.video.resources.video_badge_upcoming
import com.cosmotune.video.resources.video_download
import com.cosmotune.video.resources.video_next
import com.cosmotune.video.resources.video_previous
import com.cosmotune.video.resources.video_theatre
import com.cosmotune.video.resources.video_watch_cinema
import com.cosmotune.video.resources.video_watch_cinema_detail
import com.cosmotune.video.resources.video_watch_fill
import com.cosmotune.video.resources.video_watch_fill_detail
import com.cosmotune.video.resources.video_watch_failed
import com.cosmotune.video.resources.video_watch_mini
import com.cosmotune.video.resources.video_watch_mini_detail
import com.cosmotune.video.resources.video_watch_paused
import com.cosmotune.video.resources.video_watch_playing
import com.cosmotune.video.resources.video_watch_embedded
import com.cosmotune.video.resources.video_watch_retry_native
import com.cosmotune.video.resources.video_watch_screen
import com.cosmotune.video.resources.video_watch_theatre_detail
import com.cosmotune.video.resources.video_watch_whole
import com.cosmotune.video.resources.video_watch_whole_detail
import org.jetbrains.compose.resources.stringResource

/*
 * The watch page's colour card (Orbit board B, "Video watch page"): the video's own colour, flat, under the whole video. The mono
 * line ("PLAYING · 1080P"), the title in the wide face, and the round buttons the picture does not have (previous, next, download,
 * the screen button with Whole, Fill, Cinema). Play, the seek line, captions, settings and SponsorBlock's Skip moved onto the
 * picture (the player-controls board the owner approved on 2026-11-30).
 */

/** The most lines the desktop card's title takes before it is cut. */
private const val WIDE_TITLE_LINES = 6

/** What the screen button offers and what it does: the page's view, Cinema, theatre (wide), picture-in-picture where there is one. */
internal class WatchScreen(
    val fill: Boolean,
    val onFill: (Boolean) -> Unit,
    val onCinema: () -> Unit,
    val theatre: Boolean?,
    val onTheatre: () -> Unit,
    val onMini: (() -> Unit)?,
)

/**
 * The card for the video [playback] plays, its colour from [thumbnail] ([key] picks the stand-in while it loads): the mono line, the
 * title as shown ([title], DeArrow's when on; a tap on it is [onTitle], the description) and the buttons the picture does
 * not have (previous and next, the download on the desktop, the screen menu). Play, the seek line, captions, settings and
 * SponsorBlock's Skip are on the picture now (the player-controls board the owner approved on 2026-11-30), so nothing shows twice.
 * [onDownload] is the download button (null hides it, as for a live stream). [wide] lays it out as the desktop's card.
 */
@Composable
internal fun WatchTransportCard(
    playback: VideoPlayback,
    title: String,
    thumbnail: String?,
    key: String,
    screen: WatchScreen,
    wide: Boolean,
    fonts: OrbitFonts,
    look: OrbitLook,
    modifier: Modifier = Modifier,
    onTitle: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    downloaded: Boolean = false,
    descriptionPreview: String? = null,
    chapter: String? = null,
    onChapters: (() -> Unit)? = null,
) {
    val state by playback.state.collectAsState()
    val (fill, ink) = coverFill(thumbnail, key)
    var screenOpen by remember { mutableStateOf(false) }
    Box(modifier.fillMaxWidth().clip(CARD_SHAPE).background(fill).testTag("video:watch:card")) {
        Column(Modifier.fillMaxWidth().padding(horizontal = if (wide) 20.dp else 16.dp, vertical = 14.dp)) {
            val tap = remember { MutableInteractionSource() }
            val openDetails = if (onTitle != null) Modifier.cosmoFocusRing(tap, 8.dp).clickable(
                interactionSource = tap, indication = androidx.compose.foundation.LocalIndication.current,
                role = Role.Button, onClickLabel = stringResource(Res.string.video_description), onClick = onTitle,
            ) else Modifier
            Column(Modifier.then(openDetails)) {
                val size = if (wide) 22 else 21
                Text(
                    title, style = fonts.heroTitle.copy(fontSize = size.sp, lineHeight = (size + 6).sp), color = ink,
                    maxLines = when {
                        onTitle == null -> Int.MAX_VALUE
                        wide -> WIDE_TITLE_LINES
                        else -> 2
                    }, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() },
                )
                if (wide && !descriptionPreview.isNullOrBlank()) {
                    Text(
                        descriptionPreview, style = fonts.body, color = ink.copy(alpha = 0.88f), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
            WatchCardLabel(state, fonts, ink)
            val navigator = com.cosmotune.video.ui.shell.LocalVideoNavigator.current
            val transport = com.cosmotune.ui.modes.LocalSongVideoTransport.current
            val session = navigator.songSession?.takeIf { it.videoId == key }
            if (session != null && transport != null && transport.currentId() == session.songId) {
                fun moment(): Long? = playback.positionMs().takeIf {
                    state.error == null && state.item?.id == key && state.status == com.cosmotune.video.player.PlayerStatus.READY
                }
                val matched by androidx.compose.runtime.produceState(false, session, state.status, state.error) {
                    while (true) {
                        value = session.mappedSongMs(moment()) != null
                        kotlinx.coroutines.delay(250)
                    }
                }
                com.cosmotune.ui.orbit.WatchCardChip(
                    if (matched) "Back to song" else "Back to song · Previous position", ink, fonts,
                    onClick = {
                        if (session.restore(transport, moment(), playback::stop)) {
                            navigator.songSession = null
                            navigator.pop()
                        }
                    },
                    modifier = Modifier.padding(top = 8.dp).testTag("video:back-to-song"),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WatchCardButtons(playback, state, ink, fill, screen, wide, onDownload, downloaded, screenOpen = screenOpen, onScreenOpen = { screenOpen = it })
                if (onChapters != null && state.embedded == null) {
                    val picker = remember { MutableInteractionSource() }
                    val label = stringResource(Res.string.video_chapters)
                    Row(Modifier.weight(1f, fill = false).testTag("video:watch:open-chapters")
                        .heightIn(min = 44.dp).cosmoFocusRing(picker, 22.dp).clip(CircleShape).background(ink.copy(alpha = 0.12f))
                        .clickable(picker, androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClickLabel = label, onClick = onChapters)
                        .padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(CosmoIcons.List, null, tint = ink, modifier = Modifier.size(18.dp))
                        Text(chapter?.takeIf { it.isNotBlank() } ?: label, style = fonts.chip, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** The card's corners: Home's colour card without its bite (play is on the picture now). */
private val CARD_SHAPE = RoundedCornerShape(26.dp)

/** "Playing, 1080p" (Paused; "● Live" for a stream). The time is on the picture. */
@Composable
private fun WatchCardLabel(state: PlaybackUiState, fonts: OrbitFonts, ink: Color) {
    val head = when {
        state.item?.isUpcoming == true -> stringResource(Res.string.video_badge_upcoming)
        state.error != null -> stringResource(Res.string.video_watch_failed)
        state.live -> "● " + stringResource(Res.string.video_badge_live)
        state.playing -> stringResource(Res.string.video_watch_playing)
        else -> stringResource(Res.string.video_watch_paused)
    }
    val player = if (state.embedded != null) stringResource(Res.string.video_watch_embedded)
        else state.quality?.label?.takeIf { state.error == null }
    val length = state.durationMs.takeIf { it > 0 && !state.live && state.item?.isUpcoming != true }?.let { VideoText.duration(it / 1000L) }
    val text = listOfNotNull(head, player, length).joinToString(" · ")
    Text(text, style = fonts.label, color = ink.copy(alpha = 0.88f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
}

/**
 * The card's round buttons: previous and next (next faded without a queue), download on the desktop (the card's [onDownload], solid
 * once [downloaded]), and the screen button with its menu (Whole, Fill, theatre on the desktop, full screen, the mini player). The
 * phone leaves the download to the actions under the card.
 */
@Composable
private fun WatchCardButtons(
    playback: VideoPlayback,
    state: PlaybackUiState,
    ink: Color,
    fill: Color,
    screen: WatchScreen,
    wide: Boolean,
    onDownload: (() -> Unit)?,
    downloaded: Boolean,
    screenOpen: Boolean,
    onScreenOpen: (Boolean) -> Unit,
) {
    val fonts = com.cosmotune.ui.orbit.orbitFonts()
    val look = com.cosmotune.ui.orbit.orbitLook()
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        OrbitRoundButton(CosmoIcons.Previous, stringResource(Res.string.video_previous), ink, { playback.playPrevious() }, onInk = fill)
        val next = state.queue.isNotEmpty() || state.autoplay
        OrbitRoundButton(CosmoIcons.Next, stringResource(Res.string.video_next), ink, { playback.playNext() }, enabled = next, onInk = fill)
        if (state.embedded != null) {
            OrbitRoundButton(CosmoIcons.Expand, stringResource(Res.string.video_watch_cinema), ink, screen.onCinema, onInk = fill)
            OrbitActionPill(
                stringResource(Res.string.video_watch_retry_native), playback::retryNative, fonts, look,
                modifier = Modifier.testTag("video:watch:retry-native"),
            )
            return@Row
        }
        if (wide && onDownload != null) {
            OrbitRoundButton(if (downloaded) CosmoIcons.Downloaded else CosmoIcons.Download, stringResource(Res.string.video_download), ink, onDownload, on = downloaded, onInk = fill)
        }
        Box {
            OrbitRoundButton(CosmoIcons.Canvas, stringResource(Res.string.video_watch_screen), ink, { onScreenOpen(true) }, onInk = fill, modifier = Modifier.testTag("video:watch:screen"))
            OrbitMenu(
                open = screenOpen, onDismiss = { onScreenOpen(false) }, fonts = fonts, look = look, header = stringResource(Res.string.video_watch_screen),
                items = buildList {
                    add(OrbitMenuItem(stringResource(Res.string.video_watch_whole), stringResource(Res.string.video_watch_whole_detail), selected = !screen.fill && screen.theatre != true) {
                        screen.onFill(false); if (screen.theatre == true) screen.onTheatre()
                    })
                    add(OrbitMenuItem(stringResource(Res.string.video_watch_fill), stringResource(Res.string.video_watch_fill_detail), selected = screen.fill && screen.theatre != true) {
                        screen.onFill(true); if (screen.theatre == true) screen.onTheatre()
                    })
                    if (screen.theatre != null) {
                        add(OrbitMenuItem(stringResource(Res.string.video_theatre), stringResource(Res.string.video_watch_theatre_detail), selected = screen.theatre) { screen.onTheatre() })
                    }
                    add(OrbitMenuItem(stringResource(Res.string.video_watch_cinema), stringResource(Res.string.video_watch_cinema_detail)) { screen.onCinema() })
                    val mini = screen.onMini
                    add(OrbitMenuItem(stringResource(Res.string.video_watch_mini), stringResource(Res.string.video_watch_mini_detail), enabled = mini != null) { mini?.invoke() })
                },
            )
        }
    }
}
