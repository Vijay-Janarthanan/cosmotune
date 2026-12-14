package com.cosmotune.ui.nowplaying

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.playback.LivePlayhead
import com.cosmotune.music.playback.PlaybackPosition
import com.cosmotune.music.ui.player.PlayerPlatform
import com.cosmotune.music.ui.player.PlayerScrub
import com.cosmotune.music.ui.player.SystemVolume
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.CoverImage
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitPlayButton
import com.cosmotune.ui.orbit.OrbitProgressLine
import com.cosmotune.ui.orbit.OrbitRing
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.OrbitTooltipPill
import com.cosmotune.ui.orbit.clock
import com.cosmotune.ui.orbit.orbitTooltip
import com.cosmotune.ui.orbit.rememberOrbitTooltipState

/**
 * What the song card shows and does: the song, the playhead, the transport. Built once per recomposition of the screen; the
 * playhead is read only by the pieces that draw it ([progress], the label).
 */
internal class NowPlayingTransport(
    val song: Song,
    val coverUrl: String?,
    val isPlaying: Boolean,
    val position: PlaybackPosition,
    val durationMs: Long,
    val scrub: PlayerScrub,
    val liked: Boolean,
    val shuffle: Boolean,
    val repeatMode: Int,
    val hasPrevious: Boolean,
    val hasNext: Boolean,
    val onPlayPause: () -> Unit,
    /** Previous and next as the person presses them: with their haptics, or the party's "the host has the controls". */
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
    val onToggleShuffle: () -> Unit,
    val onCycleRepeat: () -> Unit,
    val onToggleLike: () -> Unit,
    val onSeekFraction: (Float) -> Unit,
    val onOpenArtist: () -> Unit,
    /** The song is buffering or its stream is being found: the play button wears a circling moon until it is in. */
    val isLoading: Boolean = false,
    /** The playhead run on between readings, so the ring and moon glide; without one they follow the readings (previews, tests). */
    val live: LivePlayhead? = null,
    /** Where the song is in the queue ("2 of 18"), for the card's eyebrow; null when there is no queue to count. */
    val queueLabel: String? = null,
) {
    /** Where the playhead is drawn (0..1): the dragged handle while scrubbing, else the song. Read it in draw. */
    fun progress(): Float = scrub.shown(live?.positionMs() ?: position.positionMs, durationMs)

    /** A seek from a line or the ring: held where it was dropped until the player catches up. */
    fun seek(fraction: Float) {
        scrub.drag(fraction)
        scrub.release(onSeekFraction)
    }
}

/** One round button of a card: [on] fills it; [menu] is drawn beside it, anchored to it (the screen button's popover). */
internal class CardButton(
    val icon: ImageVector,
    val label: String,
    val onClick: () -> Unit,
    val on: Boolean = false,
    val enabled: Boolean = true,
    val menu: (@Composable () -> Unit)? = null,
)

/**
 * The song's name over its artists (a tap opens the artist), with [like] and [more] round at the end: what stands between the picture
 * and the seek line. A long name takes a second line before it is cut.
 */
@Composable
internal fun NowPlayingTitle(t: NowPlayingTransport, fonts: OrbitFonts, look: OrbitLook, like: CardButton, more: @Composable () -> Unit, modifier: Modifier = Modifier) {
    val size = if (t.song.title.length <= 22) 23.sp else 20.sp
    Row(modifier.testTag("nowplaying:title"), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                t.song.title, style = fonts.section.copy(fontSize = size, lineHeight = size * 1.18f), color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("nowplaying:card:title"),
            )
            Text(
                t.song.artist, style = fonts.body.copy(fontSize = 16.sp, lineHeight = 22.sp), color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = t.onOpenArtist),
            )
        }
        LikeButton(like, look)
        more()
    }
}

/**
 * The song at the top of an open panel on the phone: its small cover (a tap goes back to the picture, [onCover]), the name and the
 * artists, like and more.
 */
@Composable
internal fun NowPlayingHead(t: NowPlayingTransport, fonts: OrbitFonts, look: OrbitLook, like: CardButton, onCover: () -> Unit, more: @Composable () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.testTag("nowplaying:head"), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.clip(RoundedCornerShape(9.dp)).clickable(role = Role.Button, onClick = onCover).semantics(mergeDescendants = true) { contentDescription = "Back to the cover" },
        ) { CoverImage(t.coverUrl, 48.dp, 9.dp, shadow = false) }
        Column(Modifier.weight(1f)) {
            Text(t.song.title, style = fonts.title.copy(fontSize = 16.sp, lineHeight = 21.sp), color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                t.song.artist, style = fonts.body, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = t.onOpenArtist),
            )
        }
        LikeButton(like, look)
        more()
    }
}

@Composable
private fun LikeButton(like: CardButton, look: OrbitLook) =
    OrbitRoundButton(like.icon, like.label, if (like.on) look.accent else look.ink, like.onClick, on = false, enabled = like.enabled, size = 40.dp, touch = 48.dp, toggled = like.on)

/** The one seek line, with the time played under its start, the measured [quality] in the middle and the time left at its end. */
@Composable
internal fun NowPlayingSeek(t: NowPlayingTransport, fonts: OrbitFonts, look: OrbitLook, quality: (@Composable (Color) -> Unit)?, modifier: Modifier = Modifier) {
    Column(modifier.testTag("nowplaying:card:seek")) {
        SongSeekLine(t, look.ink, fonts)
        CardTimes(t, fonts, look.dim, quality)
    }
}

/**
 * The line's times, the only text that reads the playhead, so it alone recomposes as the song moves; while the line is dragged they
 * show where the drop will land.
 */
@Composable
private fun CardTimes(t: NowPlayingTransport, fonts: OrbitFonts, ink: Color, quality: (@Composable (Color) -> Unit)?) {
    val at = t.position.positionMs
    val ms = if (t.durationMs > 0) (t.scrub.shown(at, t.durationMs) * t.durationMs).toLong() else at
    Box(Modifier.fillMaxWidth().heightIn(min = 32.dp).testTag("nowplaying:card:times")) {
        Text(clock(ms), style = fonts.label, color = ink, modifier = Modifier.align(Alignment.CenterStart))
        if (quality != null) Box(Modifier.align(Alignment.Center)) { quality(ink) }
        if (t.durationMs > 0) Text("-" + clock((t.durationMs - ms).coerceAtLeast(0L)), style = fonts.label, color = ink, modifier = Modifier.align(Alignment.CenterEnd))
    }
}

/**
 * Back, play and next: play the one big round button in the accent, the other two bare beside it. [start] and [end] (shuffle and
 * repeat, where the page is wide) stand at the row's ends.
 */
@Composable
internal fun NowPlayingButtons(
    t: NowPlayingTransport, look: OrbitLook, previous: CardButton, next: CardButton, modifier: Modifier = Modifier, play: Dp = 76.dp, start: CardButton? = null, end: CardButton? = null,
) {
    @Composable fun skip(b: CardButton) = OrbitRoundButton(b.icon, b.label, look.ink, b.onClick, enabled = b.enabled, size = 56.dp, bare = true, glyph = 36.dp)
    @Composable fun side(b: CardButton) = OrbitRoundButton(b.icon, b.label, look.ink, b.onClick, enabled = b.enabled, size = 40.dp, touch = 48.dp, on = b.on, onInk = look.ground, bare = true, glyph = 21.dp, toggled = b.on)
    Row(modifier.fillMaxWidth().height(play + 12.dp).testTag("nowplaying:transport"), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        if (start != null) side(start) else Spacer(Modifier.width(0.dp))
        skip(previous)
        NowPlayingPlayButton(t, look, play, play + 12.dp)
        skip(next)
        if (end != null) side(end) else Spacer(Modifier.width(0.dp))
    }
}

/** The pill of icons at the page's foot: lyrics, video, devices, sleep and Up next. The one that is open is a solid round. */
@Composable
internal fun NowPlayingFoot(buttons: List<CardButton>, look: OrbitLook, modifier: Modifier = Modifier, spread: Boolean = true) {
    Row(
        modifier.clip(CircleShape).background(look.ink.copy(alpha = 0.10f)).padding(horizontal = 10.dp, vertical = 4.dp).testTag("nowplaying:foot"),
        horizontalArrangement = if (spread) Arrangement.SpaceBetween else Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        for (b in buttons) Box {
            OrbitRoundButton(b.icon, b.label, look.ink, b.onClick, enabled = b.enabled, size = 48.dp, on = b.on, onInk = look.ground, bare = true, glyph = 22.dp, toggled = b.on)
            b.menu?.invoke()
        }
    }
}

/** Shuffle, repeat and "keep playing similar songs" as three equal buttons over the phone's Up next. */
@Composable
internal fun NowPlayingModes(buttons: List<CardButton>, look: OrbitLook, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().testTag("nowplaying:modes"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (b in buttons) {
            val tip = rememberOrbitTooltipState()
            Box(
                Modifier.weight(1f).height(44.dp).clip(CircleShape).background(if (b.on) look.ink else look.ink.copy(alpha = 0.13f)).orbitTooltip(tip)
                    .clickable(enabled = b.enabled, role = Role.Checkbox, onClickLabel = b.label, onClick = b.onClick)
                    .semantics { toggleableState = ToggleableState(b.on) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(b.icon, b.label, tint = if (b.on) look.ground else look.ink, modifier = Modifier.size(21.dp))
                OrbitTooltipPill(tip, b.label, null)
            }
        }
    }
}

/**
 * The mouse wheel over a volume control: a notch up raises it, a notch down lowers it, by 5 %. [level] is read when the wheel
 * turns, not when composed, so the modifier does not restart as the level moves.
 */
@Composable
internal fun Modifier.volumeWheel(level: () -> Float, set: (Float) -> Unit): Modifier {
    val read by rememberUpdatedState(level)
    val write by rememberUpdatedState(set)
    return pointerInput(Unit) { awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            if (event.type == PointerEventType.Scroll) {
                val change = event.changes.firstOrNull() ?: continue
                write((read() - change.scrollDelta.y * VOLUME_WHEEL_STEP).coerceIn(0f, 1f))
                change.consume()
            }
        }
    } }
}

private const val VOLUME_WHEEL_STEP = 0.05f

/**
 * The host's volume as a short line with its moon, the speaker before it (desktop). [source] is the volume to drive; null is the
 * host's own. The mouse wheel over it changes the volume.
 */
@Composable
internal fun OrbitVolume(ink: Color, modifier: Modifier = Modifier, source: SystemVolume? = null) {
    val volume = source ?: PlayerPlatform.host.volume
    val level by volume.level.collectAsStateWithLifecycle()
    Row(modifier.volumeWheel({ level }, volume::set).testTag("volume:line"), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (level < 0.4f) CosmoIcons.VolumeLow else CosmoIcons.Volume, "Volume", tint = ink.copy(alpha = 0.8f), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        OrbitProgressLine({ level }, ink, Modifier.width(104.dp), onSeek = volume::set, moon = 5.dp, live = true)
    }
}

/**
 * Play / pause, and while the song loads ([NowPlayingTransport.isLoading]) the moon circling it, as the player bar and the mini player show it: a press that is still on its way never looks like one that did
 * nothing. [ring] is the bite's own diameter, so the orbit runs in the gap between the button and the card.
 */
@Composable
internal fun NowPlayingPlayButton(t: NowPlayingTransport, look: OrbitLook, size: Dp, ring: Dp) {
    // The button's own size, so the bite places the button where it always was; the ring spills out round it, centred.
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        if (t.isLoading) {
            OrbitRing(ring, look.accent, progress = null, spinning = true, stroke = 1.5.dp, moon = 3.dp,
                modifier = Modifier.requiredSize(ring).semantics { contentDescription = "Loading" })
        }
        OrbitPlayButton(t.isPlaying, t.onPlayPause, look, size = size)
    }
}
