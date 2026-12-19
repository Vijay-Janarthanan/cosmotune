package com.cosmotune.podio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cosmotune.podio.PodioCatalogue
import com.cosmotune.podio.PodioGuide
import com.cosmotune.podio.RadioStation
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.kit.KitSheet
import com.cosmotune.ui.orbit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Refresh at the next programme boundary. Key the state itself so switching stations clears stale titles immediately. */
@Composable
fun rememberPodioGuide(catalogue: PodioCatalogue, stream: String?): PodioGuide? {
    var guide by remember(catalogue, stream) { mutableStateOf<PodioGuide?>(null) }
    LaunchedEffect(catalogue, stream) {
        if (stream.isNullOrBlank()) return@LaunchedEffect
        while (isActive) {
            val rows = catalogue.stationSchedule(stream)
            if (rows.isEmpty()) break
            val fetched = System.currentTimeMillis()
            do {
                val now = System.currentTimeMillis()
                val window = PodioGuide.at(rows, now)
                guide = window
                val boundary = window?.now?.endMs ?: window?.next?.startMs ?: now + 300_000
                delay((minOf(boundary, fetched + 900_000) - now).coerceAtLeast(1_000))
            } while (isActive && System.currentTimeMillis() - fetched < 900_000)
            guide = null
        }
    }
    return guide
}

@Composable
internal fun EpisodePickup(m: PodioModel, env: PodioEnv, entry: InboxEpisode, modifier: Modifier) {
    val item = entry.item()
    val loaded = env.playback.id == item.id
    val playing = loaded && env.playback.playing
    val duration = env.playback.durationMs.takeIf { loaded && it > 0 } ?: (item.durationSeconds * 1000)
    val position = if (loaded && !env.playback.loading) env.playback.positionMs else env.saved.progress[item.id] ?: 0L
    val remaining = PodioFormat.remaining(position, duration)
    val meta = listOf(remaining.ifBlank { if (position > 0) PodioFormat.clock(position) + " played" else "" },
        PodioFormat.duration(duration / 1000)).filter(String::isNotBlank).joinToString(" · ")
    val fonts = orbitFonts()
    val (fill, ink) = coverFill(item.artwork.takeIf(String::isNotBlank), entry.episode.title)
    val action = if (playing) "Playing" else if (position > 0) "Continue" else "Up next"
    val count = env.queue.entries.size
    Row(modifier.widthIn(max = 610.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(fill)
        .testTag("podio:continue").padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button,
            onClickLabel = if (playing) "Pause episode" else "Play episode") {
            if (loaded && env.playback.error == null) env.onToggle() else m.playEpisode(entry)
        }.padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OrbitLogoDisc(item.artwork, item.title, 44.dp, fonts)
            Column(Modifier.weight(1f)) {
                Text(listOf(action, entry.show.title.ifBlank { item.author }).filter(String::isNotBlank).joinToString(" · "),
                    style = fonts.label, color = ink.copy(alpha = .82f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.title, style = fonts.title, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (meta.isNotEmpty()) Text(meta, style = fonts.body, color = ink.copy(alpha = .88f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(Modifier.clip(RoundedCornerShape(14.dp)).testTag("podio:home:queue")
            .clickable(role = Role.Button, onClickLabel = "Open Up next, " + episodeCount(count).ifBlank { "empty" }) { m.queueOpen = true }
            .heightIn(min = 48.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(CosmoIcons.Queue, "Up next", Modifier.size(21.dp), tint = ink)
            Text(count.toString(), style = fonts.chip, color = ink)
        }
    }
}

@Composable
internal fun StationPickup(m: PodioModel, env: PodioEnv, station: RadioStation, onAir: OnAir, timer: PodioTimer?, modifier: Modifier) {
    val fonts = orbitFonts()
    val colors = stationCardColors(station)
    val guide = rememberPodioGuide(m.catalogue, station.url)
    var showGuide by remember(station.id) { mutableStateOf(false) }
    var showTuner by remember(station.id) { mutableStateOf(false) }
    val title = when {
        env.playback.error != null -> "Disconnected · Tap play to retry"
        env.playback.loading -> "Tuning in…"
        else -> guide?.now?.title ?: onAir.song ?: station.name
    }
    val meta = listOfNotNull(station.language.ifBlank { station.shortPlace() }.takeIf(String::isNotBlank),
        guide?.now?.until()).joinToString(" · ")
    Column(modifier.widthIn(max = 760.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.widthIn(max = 610.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.fill)
            .padding(horizontal = 10.dp, vertical = 8.dp).testTag("podio:on-air"), verticalAlignment = Alignment.CenterVertically) {
            OrbitPlayButton(env.playback.playing, { if (env.playback.error == null) env.onToggle() else m.playStation(station) },
                orbitLook(), Modifier.testTag("podio:on-air:toggle"), size = 44.dp)
            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button, onClickLabel = "Station details", onClick = onAir.onOpen).padding(horizontal = 10.dp, vertical = 4.dp)) {
                val label = if (env.playback.playing) "On now" else "Live radio"
                Text(if (title == station.name) label else "$label · ${station.name}", style = fonts.label,
                    color = colors.ink.copy(alpha = .82f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(title, style = fonts.title, color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (meta.isNotBlank()) Text(meta, style = fonts.body, color = colors.ink.copy(alpha = .88f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (guide != null) Text("Guide", style = fonts.chip, color = colors.ink, modifier = Modifier
                .clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { showGuide = true }.padding(horizontal = 8.dp, vertical = 15.dp))
            OrbitRoundButton(CosmoIcons.ChevronDown, if (showTuner) "Hide tuner" else "Show tuner", colors.ink, { showTuner = !showTuner },
                size = 40.dp, bare = true, modifier = Modifier.testTag("podio:on-air:tuner"))
        }
        if (showTuner) RadioTuner(station, env, m, true, onAir.song, "", onAir.onPrevious, onAir.onNext, onClick = onAir.onOpen,
            nextName = onAir.nextName) { if (timer != null) SleepTimerChip(timer, episode = false, card = it) }
    }
    if (showGuide && guide != null) KitSheet({ showGuide = false }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(station.name, style = fonts.section, color = orbitLook().ink)
            listOf("On now" to guide.now, "Up next" to guide.next).forEach { (label, slot) ->
                if (slot != null) Column {
                    Text("$label · ${slot.timeRange()}", style = fonts.label, color = orbitLook().dim)
                    Text(slot.title, style = fonts.title, color = orbitLook().ink)
                }
            }
        }
    }
}
