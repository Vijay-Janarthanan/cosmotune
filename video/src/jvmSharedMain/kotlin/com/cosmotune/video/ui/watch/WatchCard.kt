package com.cosmotune.video.ui.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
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
import com.cosmotune.ui.orbit.OrbitBiteCard
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.OrbitPlayButton
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.clock
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.video.graph.LocalVideoGraph
import com.cosmotune.video.player.LiveWindow
import com.cosmotune.video.player.PlaybackUiState
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.VideoPlayback
import com.cosmotune.video.player.controller.VideoPlayerController
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_badge_live
import com.cosmotune.video.resources.video_captions
import com.cosmotune.video.resources.video_download
import com.cosmotune.video.resources.video_go_live
import com.cosmotune.video.resources.video_next
import com.cosmotune.video.resources.video_player_settings
import com.cosmotune.video.resources.video_previous
import com.cosmotune.video.resources.video_seek_back
import com.cosmotune.video.resources.video_seek_forward
import com.cosmotune.video.resources.video_skip_segment
import com.cosmotune.video.resources.video_skipped
import com.cosmotune.video.resources.video_theatre
import com.cosmotune.video.resources.video_undo
import com.cosmotune.video.resources.video_watch_cinema
import com.cosmotune.video.resources.video_watch_cinema_detail
import com.cosmotune.video.resources.video_watch_fill
import com.cosmotune.video.resources.video_watch_fill_detail
import com.cosmotune.video.resources.video_watch_mini
import com.cosmotune.video.resources.video_watch_mini_detail
import com.cosmotune.video.resources.video_watch_paused
import com.cosmotune.video.resources.video_watch_playing
import com.cosmotune.video.resources.video_watch_screen
import com.cosmotune.video.resources.video_watch_theatre_detail
import com.cosmotune.video.resources.video_watch_whole
import com.cosmotune.video.resources.video_watch_whole_detail
import com.cosmotune.video.ui.VideoIcons
import com.cosmotune.video.ui.player.Playhead
import com.cosmotune.video.ui.player.PlayerScrubber
import com.cosmotune.video.ui.player.goToLive
import com.cosmotune.video.ui.player.showsGoLive
import com.cosmotune.video.ui.player.PlayerSettingsMenu
import com.cosmotune.video.ui.player.PlayerSettingsSheet
import com.cosmotune.video.ui.player.PlayerStatsSwitch
import com.cosmotune.video.ui.player.RunPlayhead
import com.cosmotune.video.ui.player.TickMode
import com.cosmotune.video.ui.player.preferredSubtitle
import com.cosmotune.video.ui.player.rememberPlayhead
import com.cosmotune.video.ui.player.segmentName
import kotlinx.coroutines.delay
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
 * title as shown ([title], DeArrow's when on; a tap on it is [onTitle], the phone's description) and the buttons the picture does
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
) {
    val state by playback.state.collectAsState()
    val (fill, ink) = coverFill(thumbnail, key)
    var screenOpen by remember { mutableStateOf(false) }
    Box(modifier.fillMaxWidth().clip(CARD_SHAPE).background(fill).testTag("video:watch:card")) {
        Column(Modifier.fillMaxWidth().padding(start = if (wide) 24.dp else 20.dp, top = 20.dp, end = if (wide) 24.dp else 20.dp, bottom = if (wide) 16.dp else 14.dp)) {
            WatchCardLabel(state, fonts, ink)
            WatchCardTitle(title, fonts, ink, if (wide) 22 else 21, if (wide) WIDE_TITLE_LINES else 2, onTitle, Modifier.padding(top = if (wide) 8.dp else 10.dp))
            Box(Modifier.padding(top = 12.dp)) {
                WatchCardButtons(playback, state, ink, fill, screen, wide, onDownload, downloaded, screenOpen = screenOpen, onScreenOpen = { screenOpen = it })
            }
        }
    }
}

/** The card's corners: Home's colour card without its bite (play is on the picture now). */
private val CARD_SHAPE = RoundedCornerShape(34.dp)

/** "PLAYING · 1080P" (PAUSED; "● LIVE" for a stream). The time is on the picture. */
@Composable
private fun WatchCardLabel(state: PlaybackUiState, fonts: OrbitFonts, ink: Color) {
    val head = when {
        state.live -> "● " + stringResource(Res.string.video_badge_live)
        state.playing -> stringResource(Res.string.video_watch_playing)
        else -> stringResource(Res.string.video_watch_paused)
    }
    val text = listOfNotNull(head, state.quality?.label).joinToString(" · ").uppercase()
    Text(text, style = fonts.label, color = ink.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun WatchCardTitle(title: String, fonts: OrbitFonts, ink: Color, sizeSp: Int, lines: Int, onTitle: (() -> Unit)?, modifier: Modifier) {
    Text(
        title, style = fonts.heroTitle.copy(fontSize = sizeSp.sp, lineHeight = (sizeSp + 3).sp), color = ink, maxLines = lines, overflow = TextOverflow.Ellipsis,
        modifier = modifier.semantics { heading() }.clip(RoundedCornerShape(10.dp))
            .then(if (onTitle != null) Modifier.clickable(role = Role.Button, onClick = onTitle) else Modifier),
    )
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
        OrbitRoundButton(CosmoIcons.Next, stringResource(Res.string.video_next), if (next) ink else ink.copy(alpha = 0.4f), { if (next) playback.playNext() }, onInk = fill)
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
