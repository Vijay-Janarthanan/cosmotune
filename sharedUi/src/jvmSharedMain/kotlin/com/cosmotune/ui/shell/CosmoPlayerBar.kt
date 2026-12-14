package com.cosmotune.ui.shell

import androidx.compose.runtime.key
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cosmotune.design.PlayerBarMetrics
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.playback.PlaybackPosition
import com.cosmotune.music.playback.rememberLivePlayhead
import com.cosmotune.music.sharedui.resources.Res
import com.cosmotune.music.sharedui.resources.audio_output
import com.cosmotune.music.sharedui.resources.like
import com.cosmotune.music.sharedui.resources.now_playing
import com.cosmotune.music.sharedui.resources.open_lyrics
import com.cosmotune.music.sharedui.resources.queue
import com.cosmotune.music.sharedui.resources.remove_from_liked
import com.cosmotune.music.sharedui.resources.repeat_all
import com.cosmotune.music.sharedui.resources.repeat_off
import com.cosmotune.music.sharedui.resources.repeat_one
import com.cosmotune.music.sharedui.resources.shuffle_off
import com.cosmotune.music.sharedui.resources.shuffle_on
import com.cosmotune.music.sharedui.resources.widget_next
import com.cosmotune.music.sharedui.resources.widget_previous
import com.cosmotune.music.ui.player.PlayerPlatform
import com.cosmotune.music.ui.player.PlayerScrub
import com.cosmotune.music.ui.player.RepeatModes
import com.cosmotune.music.ui.player.rememberPlayerScrub
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.CosmoSlider
import com.cosmotune.ui.components.CoverImage
import com.cosmotune.ui.orbit.OrbitBarMetrics
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitPlayButton
import com.cosmotune.ui.orbit.OrbitProgressLine
import com.cosmotune.ui.orbit.OrbitRing
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.clock
import com.cosmotune.ui.theme.tabular
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.theme.CapsuleLabel
import com.cosmotune.ui.theme.LocalCosmoShell
import com.cosmotune.ui.theme.LocalCosmoType
import dev.chrisbanes.haze.HazeState
import org.jetbrains.compose.resources.stringResource

/**
 * The desktop's player bar: a pill in the playing cover's deep colour ([coverFill], light ink, in both themes) that floats over the
 * page. From the start: shuffle, previous, play, next and repeat; the cover and the song's name (a click on either expands the
 * player) over the [OrbitProgressLine] (tap or drag to seek), with the time at its end; then like, lyrics, queue, devices and the
 * volume. While the song loads a moon circles play.
 *
 * It sits in the window, not in the page: `CosmoDesktopPlayerBarHost` puts it 14 dp above the bottom, clear of the sidebar and of the
 * lyrics or queue column. It reports where it is ([com.cosmotune.ui.theme.CosmoShellState.capsuleBounds]) and what it shows
 * ([CapsuleLabel], with [OrbitBarMetrics.geometry]) for the player that grows out of it, and draws nothing while that player stands in
 * its place.
 *
 * A narrower bar follows [OrbitBarMetrics.plan]. A live radio station has no previous, next, shuffle, repeat, line or lyrics: the bar
 * keeps play, the name, the heart and "Live".
 *
 * [controlsLocked] is a party whose host has taken the controls: previous, next and the seek line then answer with
 * [onBlockedControl] and are drawn a little dimmer. [volumeLabel] names the volume bar for a screen reader. The playhead is read in
 * composition only by the clock, alone; the orbit and the seek line read it while drawing. [hazeState] is kept for the callers:
 * an Orbit card is flat, so nothing is blurred behind it.
 *
 * [embedded] is the same bar drawn inside the open player rather than as the capsule the player grows out of: it neither reports
 * its bounds nor publishes what it shows, is not hidden while the player stands open, and has no click that expands the player.
 */
@Composable
fun CosmoPlayerBar(
    song: Song,
    isPlaying: Boolean,
    isLoading: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    liked: Boolean,
    shuffle: Boolean,
    repeatMode: Int,
    controlsLocked: Boolean,
    lyricsOn: Boolean,
    queueOn: Boolean,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleLike: () -> Unit,
    onSeekFraction: (Float) -> Unit,
    onLyrics: () -> Unit,
    onQueue: () -> Unit,
    onOutput: () -> Unit,
    onExpand: () -> Unit,
    onBlockedControl: () -> Unit,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    volumeLabel: String? = null,
    embedded: Boolean = false,
) {
    val shell = LocalCosmoShell.current
    val capsuleShell = if (embedded) null else shell
    val coverUrl = PlayerPlatform.host.rememberRemoteArtworkUrl(song)
    val scrub = rememberPlayerScrub(song.videoId, position, durationMs)
    val playhead = rememberLivePlayhead(position, isPlaying)
    val type = LocalCosmoType.current
    val fonts = orbitFonts()
    val look = orbitLook()
    val (fill, ink) = coverFill(coverUrl, song.videoId)
    val live = song.videoId.startsWith("podio:radio:")
    val bar = BarInk(fill, ink)

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(OrbitBarMetrics.HEIGHT_DP.dp)
            // Invisible while the player stands in its place: decided in the draw phase, where the overlay decides its card.
            .drawWithContent { if (capsuleShell?.capsuleHidden != true) drawContent() }
            .onGloballyPositioned { capsuleShell?.capsuleBounds = it.boundsInRoot() },
    ) {
        val plan = remember(maxWidth) { OrbitBarMetrics.plan(maxWidth.value) }
        val titleStyle = remember(fonts, type, song.title) { type.forText(barTitleStyle(fonts), song.title) }
        val artistStyle = remember(fonts, type, song.artist) { type.forText(barArtistStyle(fonts), song.artist) }

        // What the morph copies: the words and the picture, and how this bar is built at this width and plan, published as a value
        // so an unchanged song at an unchanged width writes nothing.
        if (capsuleShell != null) {
            val label = remember(song.title, song.artist, coverUrl, plan, maxWidth, titleStyle, artistStyle) {
                CapsuleLabel(song.title, song.artist, coverUrl, OrbitBarMetrics.geometry(plan, maxWidth.value), titleStyle, artistStyle, lineTop = OrbitBarMetrics.WORDS_TOP_DP.dp)
            }
            SideEffect { capsuleShell.capsuleLabel = label }
            DisposableEffect(capsuleShell) { onDispose { capsuleShell.capsuleBounds = null; capsuleShell.capsuleLabel = null } }
        }

        val skips = OrbitBarMetrics.skips(plan, maxWidth.value)
        // A button's tooltip goes over the bar, clear of its top edge, rather than across its lower edge onto the window's foot.
        androidx.compose.runtime.CompositionLocalProvider(
            com.cosmotune.ui.orbit.LocalOrbitTooltipClearance provides ((OrbitBarMetrics.HEIGHT_DP - OrbitBarMetrics.BUTTON_DP) / 2f).dp,
        ) {
            Row(
                Modifier.fillMaxSize().clip(CircleShape).background(fill).padding(horizontal = OrbitBarMetrics.PAD_DP.dp),
                horizontalArrangement = Arrangement.spacedBy(OrbitBarMetrics.GAP_DP.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Transport(plan.shuffleRepeat && !live, skips && !live, shuffle, repeatMode, controlsLocked, isPlaying, isLoading, bar,
                    onPlayPause, onPrevious, onNext, onToggleShuffle, onCycleRepeat, onBlockedControl)
                SongCover(coverUrl, onExpand.takeUnless { embedded })
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SongWords(song, titleStyle, artistStyle, bar, onExpand.takeUnless { embedded }, Modifier.weight(1f))
                        SleepBadge(fonts, ink)
                        when {
                            live -> LiveMark(fonts, ink)
                            plan.tier != PlayerBarMetrics.Tier.MINIMAL -> Clock(position, durationMs, scrub, fonts, ink)
                        }
                    }
                    // A line of its own for each song: a drag held while the song changes ends with it.
                    if (!live) key(song.videoId) { OrbitProgressLine(
                        progress = { scrub.shown(playhead.positionMs(), durationMs) },
                        ink = ink,
                        modifier = Modifier.graphicsLayer { alpha = if (controlsLocked) LOCKED_ALPHA else 1f },
                        onSeek = { fraction -> if (controlsLocked) onBlockedControl() else { scrub.drag(fraction); scrub.release(onSeekFraction) } },
                        moon = 5.dp,
                    ) }
                }
                Tools(live, plan, bar, liked, lyricsOn, queueOn, onToggleLike, onLyrics, onQueue, onOutput, volumeLabel)
            }
        }
    }
}

/** The bar's two colours: the card's deep fill and its light ink (a button that is on is solid ink with the fill as its glyph). */
private class BarInk(val fill: Color, val ink: Color)

/** The cover: a click expands the player. Inside the open player (no [onExpand]) it is just the cover. */
@Composable
private fun SongCover(url: String?, onExpand: (() -> Unit)?) {
    val nowPlaying = stringResource(Res.string.now_playing)
    val size = OrbitBarMetrics.COVER_DP.dp
    val radius = OrbitBarMetrics.COVER_RADIUS_DP.dp
    Box(if (onExpand == null) Modifier else Modifier.clip(RoundedCornerShape(radius)).pointerHoverIcon(PointerIcon.Hand)
        .clickable(onClickLabel = nowPlaying, role = Role.Button, onClick = onExpand).semantics { contentDescription = nowPlaying }) {
        CoverImage(url = url, size = size, radius = radius, shadow = false)
    }
}

/** The title and, after it on the same line, the artist. A long title leaves the artist at least a third of the line. */
@Composable
private fun SongWords(song: Song, titleStyle: TextStyle, artistStyle: TextStyle, bar: BarInk, onExpand: (() -> Unit)?, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.CenterStart) {
        BoxWithConstraints(Modifier.clip(RoundedCornerShape(6.dp)).then(if (onExpand == null) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand)
            .clickable(onClickLabel = stringResource(Res.string.now_playing), role = Role.Button, onClick = onExpand))) {
            val longest = if (song.artist.isBlank()) maxWidth else maxWidth * 0.66f
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(song.title, style = titleStyle, color = bar.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alignByBaseline().widthIn(max = longest))
                if (song.artist.isNotBlank()) Text(song.artist, style = artistStyle, color = bar.ink.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.alignByBaseline())
            }
        }
    }
}

/** "Live" with its red dot, where a song has its time. */
@Composable
private fun LiveMark(fonts: OrbitFonts, ink: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(Color(0xFFE5484D)))
        Text("Live", style = fonts.label, color = ink.copy(alpha = 0.85f))
    }
}

/**
 * The name of the volume bar for a screen reader, for the bar that sits inside the open player: the desktop has the word in its
 * own catalogue and sharedUi has none, so the host that mounts the player provides it (null: the bar is unnamed).
 */
val LocalPlayerVolumeLabel = staticCompositionLocalOf<String?> { null }

/** The title: 14 sp, the Orbit text face, its line 18. */
private fun barTitleStyle(fonts: OrbitFonts) = fonts.title.copy(fontSize = 14.sp, fontWeight = FontWeight(700), lineHeight = 18.sp)

/** The artist: the same size, lighter. */
private fun barArtistStyle(fonts: OrbitFonts) = fonts.body.copy(fontSize = 14.sp, lineHeight = 18.sp)

/** Shuffle, previous, play, next and repeat; without room for them, play with [skips] or play alone. */
@Composable
private fun Transport(
    withShuffleAndRepeat: Boolean,
    skips: Boolean,
    shuffle: Boolean,
    repeatMode: Int,
    locked: Boolean,
    playing: Boolean,
    loading: Boolean,
    bar: BarInk,
    onPlayPause: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onBlockedControl: () -> Unit,
) {
    val look = orbitLook()
    val dimmed = Modifier.graphicsLayer { alpha = if (locked) LOCKED_ALPHA else 1f }
    Row(horizontalArrangement = Arrangement.spacedBy(OrbitBarMetrics.BUTTON_GAP_DP.dp), verticalAlignment = Alignment.CenterVertically) {
        if (withShuffleAndRepeat) {
            OrbitRoundButton(
                CosmoIcons.Shuffle, stringResource(if (shuffle) Res.string.shuffle_on else Res.string.shuffle_off),
                bar.ink, onToggleShuffle, size = BUTTON, on = shuffle, onInk = bar.fill, bare = true,
            )
        }
        if (skips) OrbitRoundButton(CosmoIcons.Previous, stringResource(Res.string.widget_previous), bar.ink, { if (locked) onBlockedControl() else onPrevious() }, dimmed, size = BUTTON, bare = true)
        Box(Modifier.size(OrbitBarMetrics.PLAY_DP.dp), contentAlignment = Alignment.Center) {
            OrbitPlayButton(playing, onPlayPause, look, size = OrbitBarMetrics.PLAY_DP.dp)
            if (loading) OrbitRing((OrbitBarMetrics.PLAY_DP + 8f).dp, bar.ink, progress = null, spinning = true, stroke = 1.5.dp, moon = 3.dp, modifier = Modifier.requiredSize((OrbitBarMetrics.PLAY_DP + 8f).dp))
        }
        if (skips) OrbitRoundButton(CosmoIcons.Next, stringResource(Res.string.widget_next), bar.ink, { if (locked) onBlockedControl() else onNext() }, dimmed, size = BUTTON, bare = true)
        if (withShuffleAndRepeat) {
            OrbitRoundButton(
                if (repeatMode == RepeatModes.ONE) CosmoIcons.RepeatOne else CosmoIcons.Repeat,
                stringResource(
                    when (repeatMode) {
                        RepeatModes.OFF -> Res.string.repeat_off
                        RepeatModes.ONE -> Res.string.repeat_one
                        else -> Res.string.repeat_all
                    },
                ),
                bar.ink, onCycleRepeat, size = BUTTON, on = repeatMode != RepeatModes.OFF, onInk = bar.fill, bare = true,
            )
        }
    }
}

/** Like, lyrics and queue (the last two not for a live station), devices and the volume: the bar's end. */
@Composable
private fun Tools(
    live: Boolean,
    plan: PlayerBarMetrics.Plan,
    bar: BarInk,
    liked: Boolean,
    lyricsOn: Boolean,
    queueOn: Boolean,
    onToggleLike: () -> Unit,
    onLyrics: () -> Unit,
    onQueue: () -> Unit,
    onOutput: () -> Unit,
    volumeLabel: String?,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(OrbitBarMetrics.BUTTON_GAP_DP.dp), verticalAlignment = Alignment.CenterVertically) {
        if (plan.like) {
            OrbitRoundButton(
                if (liked) CosmoIcons.HeartFill else CosmoIcons.Heart,
                stringResource(if (liked) Res.string.remove_from_liked else Res.string.like),
                bar.ink, onToggleLike, size = BUTTON, on = liked, onInk = bar.fill, bare = true,
            )
        }
        if (!live) {
            OrbitRoundButton(CosmoIcons.Lyrics, stringResource(Res.string.open_lyrics), bar.ink, onLyrics, size = BUTTON, on = lyricsOn, onInk = bar.fill, bare = true)
            OrbitRoundButton(CosmoIcons.Queue, stringResource(Res.string.queue), bar.ink, onQueue, size = BUTTON, on = queueOn, onInk = bar.fill, bare = true)
        }
        if (plan.output) OrbitRoundButton(CosmoIcons.Devices, stringResource(Res.string.audio_output), bar.ink, onOutput, size = BUTTON, bare = true)
        if (plan.volume) {
            Spacer(Modifier.width(OrbitBarMetrics.VOLUME_GAP_DP.dp))
            VolumeBar(volumeLabel ?: LocalPlayerVolumeLabel.current, bar.ink)
        }
    }
}

/**
 * Where the song is over its length, "1:52 / 4:05", in figures of one width (where the line's moon was dropped, until the player
 * gets there). It reads the playhead itself, so it alone recomposes with it.
 */
@Composable
private fun Clock(position: PlaybackPosition, durationMs: Long, scrub: PlayerScrub, fonts: OrbitFonts, ink: Color) {
    val shownMs = (scrub.shown(position.positionMs, durationMs) * durationMs).toLong()
    Text(
        "${clock(shownMs)} / ${clock(durationMs)}",
        style = fonts.label.tabular(),
        color = ink.copy(alpha = 0.78f),
        maxLines = 1,
    )
}

/**
 * A running sleep timer, small beside the clock: the moon and "23:41" (or "End of song") in the bar's ink. A click opens the
 * timer's menu (the time left, Extend, Turn off). Nothing while no timer runs.
 */
@Composable
private fun SleepBadge(fonts: OrbitFonts, ink: Color, modifier: Modifier = Modifier) {
    val reading = com.cosmotune.ui.sleep.rememberSleepTimer() ?: return
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.clip(CircleShape).clickable { open = true }.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(CosmoIcons.Timer, contentDescription = "Sleep timer", tint = ink.copy(alpha = 0.85f), modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(5.dp))
            Text(reading.short("End of song"), style = fonts.label.tabular(), color = ink.copy(alpha = 0.85f), maxLines = 1)
        }
        com.cosmotune.ui.sleep.SleepTimerMenu(open, { open = false }, fonts, orbitLook())
    }
}

/** The volume: its glyph and a 92 dp compact [CosmoSlider] in the card's ink, on the host's system volume. */
@Composable
private fun VolumeBar(label: String?, ink: Color) {
    val volume = PlayerPlatform.host.volume
    val level by volume.level.collectAsStateWithLifecycle()
    Icon(if (level < 0.5f) CosmoIcons.VolumeLow else CosmoIcons.Volume, contentDescription = null, tint = ink, modifier = Modifier.size(OrbitBarMetrics.VOLUME_ICON_DP.dp))
    Spacer(Modifier.width(OrbitBarMetrics.VOLUME_GAP_DP.dp))
    CosmoSlider(level, onValueChange = volume::set, modifier = Modifier.width(OrbitBarMetrics.VOLUME_DP.dp), contentDescription = label, compact = true, ink = ink)
}

private val BUTTON = OrbitBarMetrics.BUTTON_DP.dp
private const val LOCKED_ALPHA = 0.5f
