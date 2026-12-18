package com.cosmotune.ui.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.PlayerIcons
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.WatchRoundButton
import com.cosmotune.ui.videoplayer.PlayerLayerLayout
import com.cosmotune.ui.videoplayer.PlayerScrub
import com.cosmotune.ui.videoplayer.PlayerSeekBar
import com.cosmotune.ui.videoplayer.PlayerSpec
import com.cosmotune.ui.videoplayer.rememberPlayerFrame
import com.cosmotune.watch.LiveNowItem
import com.cosmotune.watch.LiveShift
import com.cosmotune.watch.WatchPlayerState
import com.cosmotune.watch.watchLanguageLabel
import com.cosmotune.watch.model.Channel
import kotlinx.coroutines.delay

/** Use the stream we actually opened and the selected track. A list of available languages is not a track selection. */
internal fun inlineSourceLine(state: WatchPlayerState): String {
    val stream = state.stream ?: return ""
    val track = state.audioTracks.firstOrNull { it.selected }
    val audio = track?.label?.let(::watchLanguageLabel) ?: track?.language?.let(::watchLanguageLabel)
        ?: stream.audioLanguages.singleOrNull()?.let(::watchLanguageLabel)
        ?: when (track?.channels) { 1 -> "Mono"; 2 -> "Stereo"; else -> null }
    return listOfNotNull(stream.source.pluginName, stream.height?.takeIf { it > 0 }?.let { if (it == 2160) "4K" else "${it}p" },
        stream.hdr, audio).filter(String::isNotBlank).distinct().joinToString(" · ")
}

internal fun watchSkipDestination(at: Long, duration: Long, forward: Boolean): Long =
    (at + if (forward) 30_000L else -10_000L).coerceIn(0L, duration.coerceAtLeast(0L))

/** The phone keeps the transport below the frame so the picture and subtitles have the full 16:9 area. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WatchInlineControls(
    state: WatchPlayerState, spec: PlayerSpec, controls: WatchPlayerControls, fonts: OrbitFonts, look: OrbitLook,
    programme: String?, channels: List<LiveNowItem>, onChannel: (Channel) -> Unit,
) {
    val seekable = spec.durationMs > 0
    val others = remember(channels, state.target?.key) { channels.filterNot { it.channel.key == state.target?.key } }
    Column(Modifier.fillMaxWidth().testTag("watch:card"), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            if (state.isLive) {
                WatchRoundButton(CosmoIcons.ChevronLeft, "Previous channel", look,
                    { controls.previousChannel?.invoke() }, enabled = controls.previousChannel != null, size = 48.dp)
            } else WatchRoundButton(CosmoIcons.Replay10, "Back 10 seconds", look,
                { spec.onSeek(watchSkipDestination(spec.position(), spec.durationMs, false)) }, enabled = seekable, size = 48.dp)
            Box(Modifier.background(look.ink, CircleShape)) {
                WatchRoundButton(if (spec.playing) CosmoIcons.Pause else CosmoIcons.Play, if (spec.playing) "Pause" else "Play",
                    look, spec.onPlayPause, ink = look.ground, size = 58.dp)
            }
            if (state.isLive) {
                WatchRoundButton(CosmoIcons.ChevronRight, "Next channel", look,
                    { controls.nextChannel?.invoke() }, enabled = controls.nextChannel != null, size = 48.dp)
            } else WatchRoundButton(CosmoIcons.Forward30, "Ahead 30 seconds", look,
                { spec.onSeek(watchSkipDestination(spec.position(), spec.durationMs, true)) }, enabled = seekable, size = 48.dp)
        }
        val line = if (state.isLive && !programme.isNullOrBlank()) programme else inlineSourceLine(state)
        if (line.isNotBlank()) Text(line, style = fonts.body, color = look.dim, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp))
        if (seekable) WatchInlineSeek(spec, fonts, look)
        FlowRow(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (state.isLive) {
                WatchRoundButton(CosmoIcons.Replay, "Jump to live", look, {
                    if (LiveShift.isBehind(spec.durationMs, spec.position())) spec.onSeek(spec.durationMs)
                    else controls.retry?.invoke()
                }, size = 44.dp)
                if (!controls.remote) WatchRoundButton(CosmoIcons.Volume, if (state.muted) "Unmute" else "Mute",
                    look, controls.toggleMute, on = state.muted, size = 44.dp)
                if (others.isNotEmpty()) Box {
                    var open by remember { mutableStateOf(false) }
                    WatchCardChip("Channels", look.ink, fonts, { open = true }, icon = CosmoIcons.Queue)
                    OrbitMenu(open, { open = false }, others.map { item ->
                        OrbitMenuItem(item.channel.name, item.now?.title) { onChannel(item.channel) }
                    }, fonts, look, header = "Also on now")
                }
            } else if (!controls.remote) PlayerSourcesButton(state, controls, fonts, look)
            if (!controls.remote) TrackMenu(spec, fonts, look)
            spec.onFullScreen?.let { full ->
                WatchRoundButton(PlayerIcons.FullScreen, "Full screen", look, full, Modifier.testTag("player:fullscreen"), size = 46.dp)
            }
        }
    }
}

@Composable
private fun TrackMenu(spec: PlayerSpec, fonts: OrbitFonts, look: OrbitLook) {
    var open by remember { mutableStateOf(false) }
    Box {
        WatchCardChip("Audio & subtitles", look.ink, fonts, { open = true }, icon = CosmoIcons.Lyrics)
        if (open) {
            val groups = spec.settings.filter { it.title == "Audio" || it.title == "Subtitles" }.sortedBy { it.title }
            OrbitMenu(true, { open = false }, groups.flatMap { group ->
                listOf(OrbitMenuItem(group.title, null, group.icon, enabled = false) {}) + group.items
            }, fonts, look, header = "Audio & subtitles", width = 330.dp)
        }
    }
}

@Composable
private fun WatchInlineSeek(spec: PlayerSpec, fonts: OrbitFonts, look: OrbitLook) {
    val scrub = remember(spec.title) { PlayerScrub() }
    val current by rememberUpdatedState(spec)
    var position by remember(spec.title) { mutableLongStateOf(spec.position()) }
    LaunchedEffect(spec.title) {
        while (true) {
            position = current.position()
            delay(400)
        }
    }
    val shown = scrub.drag.value?.let { (it * spec.durationMs).toLong() } ?: position
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(longClock(shown), style = fonts.body, color = look.ink)
        PlayerSeekBar(spec, PlayerLayerLayout.FULL, scrub, rememberPlayerFrame(spec.playing || scrub.picked != null), {},
            { position = current.position() }, Modifier.weight(1f).height(44.dp), hoverable = true)
        Text(longClock(spec.durationMs), style = fonts.body, color = look.dim)
    }
}
