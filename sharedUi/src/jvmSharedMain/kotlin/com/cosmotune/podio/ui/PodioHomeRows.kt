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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cosmotune.podio.PodioCatalogue
import com.cosmotune.podio.PodioGuide
import com.cosmotune.podio.PodioProgramme
import com.cosmotune.podio.PodioReminder
import com.cosmotune.podio.hasPodioGuide
import com.cosmotune.podio.localInfo
import com.cosmotune.podio.RadioStation
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.trackCardActivation
import com.cosmotune.ui.kit.KitSheet
import com.cosmotune.ui.orbit.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Refresh at the next programme boundary. Key the state itself so switching stations clears stale titles immediately. */
@Composable
fun rememberPodioGuide(catalogue: PodioCatalogue, stream: String?): PodioGuide? {
    var rows by remember(catalogue, stream) { mutableStateOf(emptyList<PodioProgramme>()) }
    var guide by remember(catalogue, stream) { mutableStateOf<PodioGuide?>(null) }
    LaunchedEffect(catalogue, stream) {
        if (stream.isNullOrBlank() || !hasPodioGuide(stream)) return@LaunchedEffect
        while (isActive) {
            val fresh = catalogue.stationSchedule(stream)
            val until = fresh.maxOfOrNull { it.endMs } ?: 0L
            val now = System.currentTimeMillis()
            if (until > now) rows = fresh
            // Keep still-valid rows through a temporary outage and refetch at the end of the broadcast day.
            delay(if (until > now) (until - now).coerceIn(1_000L, 900_000L) else 300_000L)
        }
    }
    LaunchedEffect(catalogue, stream, rows) {
        while (isActive) {
            val now = System.currentTimeMillis()
            val window = PodioGuide.at(rows, now)
            guide = window
            val boundary = window?.now?.endMs ?: window?.next?.startMs ?: break
            delay((boundary - now).coerceAtLeast(1L))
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
    val action = if (playing) "Playing" else if (position > 0) "Continue" else "Up next"
    val count = env.queue.entries.size
    val toggle = { if (loaded && env.playback.error == null) env.onToggle() else m.playEpisode(entry) }
    val head = com.cosmotune.music.playback.rememberLivePlayheadOf(position, playing && !env.playback.loading, resetKey = item.id)
    OrbitCoverTitleCard(
        cover = item.artwork, colourUrl = item.artwork.takeIf(String::isNotBlank), key = item.id,
        label = action, title = item.title, line = entry.show.title.ifBlank { item.author }, square = true,
        onContinue = null, onClick = toggle, modifier = modifier, cardModifier = Modifier.testTag("podio:continue"),
        corner = { OrbitPlayButton(playing, toggle, orbitLook(), actionLabel = if (playing) "Pause episode" else "Play episode") },
        below = { colors ->
            if (meta.isNotEmpty()) Text(meta, style = fonts.body, color = colors.ink.copy(alpha = .88f), maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            if (duration > 0L) OrbitProgressLine({ head.fraction(duration) }, colors.ink,
                Modifier.padding(horizontal = 6.dp, vertical = 4.dp), moon = 4.dp)
        },
        chips = { colors ->
            OrbitCardChip(if (count > 0) "Up next · $count" else "Up next", colors, { m.queueOpen = true },
                modifier = Modifier.testTag("podio:home:queue"), icon = CosmoIcons.Queue)
        },
    )
}

@Composable
internal fun StationPickup(m: PodioModel, env: PodioEnv, station: RadioStation, onAir: OnAir, timer: PodioTimer?, modifier: Modifier) {
    val fonts = orbitFonts()
    val colors = stationCardColors(station)
    val guide = rememberPodioGuide(m.catalogue, station.url)
    var showGuide by remember(station.id) { mutableStateOf(false) }
    var showTuner by remember(station.id) { mutableStateOf(false) }
    val input = LocalInputModeManager.current
    val detailsFocus = remember { FocusRequester() }
    LaunchedEffect(station.id) {
        val previous = m.returnToStation
        m.returnToStation = null
        if (previous == station.id && input.inputMode == InputMode.Keyboard) {
            withFrameNanos { }
            runCatching { detailsFocus.requestFocus() }
        }
    }
    fun details() {
        m.returnToStation = station.id.takeIf { input.inputMode == InputMode.Keyboard }
        onAir.onOpen()
    }
    val title = when {
        env.playback.error != null -> "Disconnected · Tap play to retry"
        env.playback.loading -> "Tuning in…"
        else -> guide?.now?.title ?: onAir.song ?: station.name
    }
    val meta = listOfNotNull(guide?.now?.until(), station.localInfo().takeIf(String::isNotBlank)).joinToString(" · ")
    Column(modifier.widthIn(max = 760.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.fill)
            .padding(horizontal = 10.dp, vertical = 8.dp).testTag("podio:on-air"), verticalAlignment = Alignment.CenterVertically) {
            OrbitPlayButton(env.playback.playing, { if (env.playback.error == null) env.onToggle() else m.playStation(station) },
                orbitLook(), Modifier.testTag("podio:on-air:toggle"), size = 44.dp)
            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                .focusRequester(detailsFocus).trackCardActivation().testTag("podio:on-air:details")
                .clickable(role = Role.Button, onClickLabel = "Station details", onClick = ::details).padding(horizontal = 10.dp, vertical = 4.dp)) {
                val label = if (env.playback.playing) "On now" else "Live radio"
                Text(if (title == station.name) label else "$label · ${station.name}", style = fonts.label,
                    color = colors.ink.copy(alpha = .82f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(title, style = fonts.title, color = colors.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (meta.isNotBlank()) Text(meta, style = fonts.body, color = colors.ink.copy(alpha = .88f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                guide?.next?.let { next ->
                    Text("Next · ${next.timeRange()} · ${next.title}", style = fonts.body, color = colors.ink.copy(alpha = .88f),
                        modifier = Modifier.padding(top = 4.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (guide != null) Text("Guide", style = fonts.chip, color = colors.ink, modifier = Modifier
                .clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = "Show station guide") { showGuide = true }
                .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 15.dp))
            OrbitRoundButton(CosmoIcons.ChevronDown, if (showTuner) "Hide tuner" else "Show tuner", colors.ink, { showTuner = !showTuner },
                size = 40.dp, bare = true, modifier = Modifier.testTag("podio:on-air:tuner"))
        }
        if (showTuner) RadioTuner(station, env, m, true, onAir.song, "", onAir.onPrevious, onAir.onNext, onClick = ::details,
            nextName = onAir.nextName) { if (timer != null) SleepTimerChip(timer, episode = false, card = it) }
    }
    if (showGuide && guide != null) KitSheet({ showGuide = false }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(station.name, style = fonts.section, color = orbitLook().ink)
            listOf("On now" to guide.now, "Up next" to guide.next).forEach { (label, slot) ->
                if (slot != null) Column {
                    Text("$label · ${slot.timeRange()}", style = fonts.label, color = orbitLook().dim)
                    Text(slot.title, style = fonts.title, color = orbitLook().ink)
                    if (slot == guide.next) {
                        val reminder = PodioReminder(station, slot)
                        val active = env.saved.reminder == reminder
                        OrbitSelectChip(if (active) "Cancel reminder" else if (env.saved.reminder == null) "Remind me" else "Replace reminder",
                            active, fonts, orbitLook(), {
                                m.save { it.copy(reminder = if (active) null else reminder) }
                            }, haptic = false, modifier = Modifier.testTag("podio:programme:remind"))
                        Text("Tune in only when you choose. Keep Podio open for in-app alerts.", style = fonts.body, color = orbitLook().dim)
                    }
                }
            }
        }
    }
}
