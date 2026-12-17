package com.cosmotune.podio.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextOverflow
import com.cosmotune.ui.orbit.OrbitMoon
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.cosmotune.podio.PodioStationCheck
import com.cosmotune.podio.RadioStation
import com.cosmotune.podio.item
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitHeardDisc
import com.cosmotune.ui.orbit.OrbitLogoDisc
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.OrbitPlayButton
import com.cosmotune.ui.orbit.OrbitRing
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.OrbitSongRow
import com.cosmotune.ui.orbit.OrbitStationRecord
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.orbit.orbitRowDisc
import com.cosmotune.ui.theme.LocalReducedMotion
import kotlinx.coroutines.launch

/*
 * Podio's own pieces, built of the Orbit kit: a station as a song row (its logo disc, the heart at its end), a station as a record in
 * a grid with its menu on a hold, an episode as a song row whose disc carries how much is heard, the heart, and the sheet that stays
 * over the full-screen globe.
 */

/** The heart of a station: a round button, solid ink when [saved]. */
@Composable internal fun HeartButton(saved: Boolean, onClick: () -> Unit, look: OrbitLook, ink: Color = look.ink, onInk: Color = look.ground, size: Dp = 40.dp) {
    OrbitRoundButton(if (saved) CosmoIcons.HeartFill else CosmoIcons.Heart, if (saved) "Remove favourite" else "Save favourite", ink, onClick, size = size, on = saved, onInk = onInk)
}

/** A station's logo disc in a row's disc slot, wearing the orbit while it is the one on air. */
@Composable internal fun StationRowDisc(station: RadioStation, onAir: Boolean, playing: Boolean, fonts: OrbitFonts, look: OrbitLook, size: Dp = orbitRowDisc()) {
    Box(Modifier.size(size + 8.dp), contentAlignment = Alignment.Center) {
        OrbitLogoDisc(station.artwork, station.name, size, fonts)
        if (onAir) OrbitRing(size + 8.dp, look.accent, progress = null, spinning = playing, stroke = 1.5.dp, moon = 3.dp)
    }
}

/**
 * A station in a list (the search, the stations under the globe's ring): the flat row with the logo disc, the name over the place,
 * language and stream, or over what is on air while it plays ([onAir]); the heart at the end. A tap plays it; the one that is on
 * is the peach row.
 */
@Composable internal fun StationRow(station: RadioStation, saved: Boolean, current: Boolean, playing: Boolean, onPlay: () -> Unit, onSave: () -> Unit,
    fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier, onAir: String? = null, showHeart: Boolean = true) {
    val line = if (current) onAir?.let { "On air: $it" } ?: "On air now"
        else PodioStationCheck.status(station) ?: PodioFormat.stationMeta(station.placeLine(), station.language, station.codec, station.bitrate)
    // A saved station swipes to the left to be removed (with Undo).
    PodioSwipe(modifier.fillMaxWidth(), endLabel = "Remove", onEnd = if (saved && !current) onSave else null) {
        OrbitSongRow(station.name, line, null, fonts, look, onPlay, Modifier.fillMaxWidth(), now = current, playing = playing,
            discContent = { StationRowDisc(station, current, playing, fonts, look) },
            trailing = if (showHeart) ({ HeartButton(saved, onSave, look) }) else null)
    }
}

/**
 * The stations as a grid of records (board section C, "Stations"): [columns] to a row, each [cell] wide; the one on air wears the
 * orbit. A hold (or a right click) opens the station's menu: save or remove it, play it.
 */
internal fun LazyListScope.stationGrid(key: String, stations: List<RadioStation>, columns: Int, cell: Dp, side: Dp, env: PodioEnv, m: PodioModel,
    fonts: OrbitFonts, look: OrbitLook) {
    val width = columns.coerceAtLeast(1)
    items((stations.size + width - 1) / width, key = { "$key-" + stations[it * width].id }) { index ->
        val row = stations.subList(index * width, minOf((index + 1) * width, stations.size))
        Row(Modifier.fillMaxWidth().padding(horizontal = side).padding(top = if (index == 0) 4.dp else 14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            row.forEach { station -> StationTile(station, env, m, fonts, look, cell) }
            repeat(width - row.size) { Spacer(Modifier.width(cell + 12.dp)) }
        }
    }
}

/** One station of a grid or a shelf: its record, and its menu on a hold. */
@Composable internal fun StationTile(station: RadioStation, env: PodioEnv, m: PodioModel, fonts: OrbitFonts, look: OrbitLook, size: Dp) {
    var menu by remember { mutableStateOf(false) }
    val onAir = env.playback.id == station.item().id
    val saved = env.saved.stations.any { it.id == station.id }
    Box {
        OrbitStationRecord(station.name, if (onAir) "On air" else PodioStationCheck.status(station) ?: station.shortPlace(), station.artwork, fonts, look, onClick = { m.playStation(station) },
            onAir = onAir, playing = onAir && env.playback.playing, onLongClick = { menu = true }, size = size)
        OrbitMenu(menu, { menu = false }, listOf(
            OrbitMenuItem(if (onAir) "Playing" else "Play", icon = CosmoIcons.Play, enabled = !onAir) { m.playStation(station) },
            OrbitMenuItem(if (saved) "Remove from your stations" else "Save to your stations", icon = if (saved) CosmoIcons.HeartFill else CosmoIcons.Heart) { m.toggleFavourite(station) },
            OrbitMenuItem("Edit station") { m.editStation(env.saved.stations.first { it.id == station.id }) }.takeIf { saved },
        ).filterNotNull(), fonts, look, header = station.name)
    }
}

/** What a download button shows for an episode. */
internal enum class DownloadMark { NONE, AVAILABLE, RUNNING, DONE }

/**
 * An episode as a slim row: its cover, the title, "Today, 48 min" under it with the accent dot in front when it is [fresh], and a
 * small waveform of how much is [heard] once it was started. At the end: play and pause for the one that is on ([now], the coloured
 * row), else its download ([playEnd] puts Play there instead, where the list is for listening), and a full moon once it is finished.
 * A tap plays it (or resumes); a hold (or a right click) opens its sheet ([onMore]). [end] replaces the button.
 */
@Composable internal fun EpisodeRow(title: String, meta: String, artUrl: String?, heard: Float, now: Boolean, playing: Boolean, progress: (() -> Float?)?,
    download: DownloadMark, onPlay: () -> Unit, onDownload: () -> Unit, onMore: (() -> Unit)?, fonts: OrbitFonts, look: OrbitLook,
    modifier: Modifier = Modifier, fresh: Boolean = false, onToggle: (() -> Unit)? = null, playEnd: Boolean = false, end: (@Composable RowScope.() -> Unit)? = null) {
    val art = artUrl?.takeIf(String::isNotBlank)
    val started = heard > 0f && heard < 1f
    val tall = com.cosmotune.ui.orbit.orbitRowHeight() + (if (started) 12.dp else 4.dp)
    OrbitSongRow(title, meta, art, fonts, look, onPlay, modifier.fillMaxWidth(), now = now, playing = playing, progress = progress, onLongClick = onMore, height = tall,
        icon = Icons.Outlined.Podcasts, titleContent = { Text(title, style = fonts.title, color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        subtitleContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (fresh && !now) Box(Modifier.size(7.dp).clip(CircleShape).background(look.accent).semantics { contentDescription = "New" })
                if (meta.isNotBlank()) Text(meta, style = fonts.body, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (started) HeardWave(title, heard, look, Modifier.padding(top = 4.dp, end = 10.dp).fillMaxWidth().height(12.dp))
        },
        trailing = {
            when {
                end != null -> end()
                now && onToggle != null -> OrbitPlayButton(playing, onToggle, look, size = 36.dp)
                heard >= 1f && playEnd -> OrbitMoon(1f, look, Modifier.padding(horizontal = 6.dp), size = 22.dp)
                playEnd -> OrbitPlayButton(false, onPlay, look, size = 36.dp)
                else -> EpisodeDownloadButton(download, onDownload, look)
            }
        })
}

/** How much of an episode is heard as a small waveform of its own (the same for the same [title]): the heard bars in the accent. */
@Composable internal fun HeardWave(title: String, heard: Float, look: OrbitLook, modifier: Modifier = Modifier) {
    val seed = remember(title) { (title.fold(7) { total, char -> total * 31 + char.code } and 0xffff) / 4096f }
    androidx.compose.foundation.Canvas(modifier.semantics { contentDescription = "${(heard * 100).toInt()} percent heard" }) {
        val step = 5.dp.toPx()
        val bars = (size.width / step).toInt().coerceAtLeast(1)
        val width = 2.5.dp.toPx()
        for (i in 0 until bars) {
            val tall = kotlin.math.abs(kotlin.math.sin(i * 0.9f + seed) * kotlin.math.cos(i * 0.37f + seed * 2)).coerceAtLeast(0.2f) * size.height
            drawRoundRect(if (i < bars * heard) look.accent else look.ink.copy(alpha = 0.22f), androidx.compose.ui.geometry.Offset(i * step, (size.height - tall) / 2),
                androidx.compose.ui.geometry.Size(width, tall), androidx.compose.ui.geometry.CornerRadius(width / 2))
        }
    }
}

/** The download at an episode row's end: start, a ring while it runs (a tap cancels), or the filled mark once it is on the device. */
@Composable internal fun EpisodeDownloadButton(download: DownloadMark, onDownload: () -> Unit, look: OrbitLook) {
    when (download) {
        DownloadMark.NONE -> Spacer(Modifier.width(8.dp))
        DownloadMark.AVAILABLE -> OrbitRoundButton(CosmoIcons.Download, "Download episode", look.ink, onDownload, size = 36.dp)
        DownloadMark.RUNNING -> Box(Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Cancel episode download", onClick = onDownload),
            contentAlignment = Alignment.Center) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = "Downloading, tap to cancel" }, color = look.accent, strokeWidth = 2.dp)
        }
        DownloadMark.DONE -> Box(Modifier.size(36.dp).semantics { contentDescription = "Episode downloaded"; disabled() }, contentAlignment = Alignment.Center) {
            Icon(CosmoIcons.Downloaded, null, tint = look.accent, modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * A row that does something when it is swiped and springs back: right ([onStart], "Play next" on an episode, "Seen" in Following)
 * or left ([onEnd], "Remove" in the queue). What the swipe will do shows in the strip the row leaves.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable internal fun PodioSwipe(modifier: Modifier = Modifier, startLabel: String? = null, onStart: (() -> Unit)? = null, endLabel: String? = null,
    onEnd: (() -> Unit)? = null, content: @Composable () -> Unit) {
    if (onStart == null && onEnd == null) { Box(modifier) { content() }; return }
    val look = orbitLook()
    val fonts = com.cosmotune.ui.orbit.orbitFonts()
    val start by rememberUpdatedState(onStart)
    val finish by rememberUpdatedState(onEnd)
    val state = androidx.compose.material3.rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            when (value) {
                androidx.compose.material3.SwipeToDismissBoxValue.StartToEnd -> start?.invoke()
                androidx.compose.material3.SwipeToDismissBoxValue.EndToStart -> finish?.invoke()
                else -> {}
            }
            false
        },
        positionalThreshold = { distance -> distance * 0.35f },
    )
    androidx.compose.material3.SwipeToDismissBox(state = state, modifier = modifier, enableDismissFromStartToEnd = onStart != null, enableDismissFromEndToStart = onEnd != null,
        backgroundContent = {
            val toEnd = state.dismissDirection == androidx.compose.material3.SwipeToDismissBoxValue.StartToEnd
            val label = if (toEnd) startLabel else endLabel
            // Drawn only in the strip the row has left: at rest the row stands on the page's own ground, untinted.
            Box(Modifier.fillMaxSize().drawWithContent {
                    val offset = runCatching { state.requireOffset() }.getOrDefault(0f)
                    if (offset == 0f) return@drawWithContent
                    val left = if (offset > 0f) 0f else size.width + offset
                    val right = if (offset > 0f) offset else size.width
                    clipRect(left = left, top = 0f, right = right, bottom = size.height) {
                        drawRoundRect(look.accent.copy(alpha = 0.18f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(16.dp.toPx()))
                        this@drawWithContent.drawContent()
                    }
                }.padding(horizontal = 20.dp),
                contentAlignment = if (toEnd) Alignment.CenterStart else Alignment.CenterEnd) {
                if (label != null) androidx.compose.material3.Text(label, style = fonts.chip, color = look.ink)
            }
        }) { content() }
}

/**
 * A sheet that stays over a full-bleed map (Radio Garden's station list): it rests at [peek], a drag on its [header] (or a tap on the
 * handle) moves it between [peek], about half the room and the whole of it, and a fling goes on to the next stop
 * ([PodioFormat.snap]). A list in [content] scrolls the sheet open first and, back at its top, closes it again (nested scrolling).
 * [expand] asks for the middle stop from outside (a chip that needs the list). The handle is a button for screen readers, "Show
 * stations" or "Hide stations".
 */
@Composable internal fun MapSheet(peek: Dp, maxHeight: Dp, modifier: Modifier = Modifier, expand: Int = 0,
    header: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val look = orbitLook()
    val density = LocalDensity.current
    val reduced = LocalReducedMotion.current
    val scope = rememberCoroutineScope()
    val peekPx = with(density) { peek.toPx() }
    val maxPx = with(density) { maxHeight.toPx() }.coerceAtLeast(peekPx)
    val anchors = remember(peekPx, maxPx) { listOf(peekPx, (maxPx * .55f).coerceAtLeast(peekPx), maxPx) }
    val stored = rememberSaveable { mutableStateOf(-1f) }
    fun now(): Float = if (stored.value < 0f) peekPx else stored.value.coerceIn(peekPx, maxPx)
    suspend fun settle(target: Float) {
        if (reduced) stored.value = target else animate(now(), target) { value, _ -> stored.value = value }
    }
    LaunchedEffect(expand) { if (expand > 0 && now() < anchors[1] - 1f) settle(anchors[1]) }
    val open = now() > peekPx + 1f
    val drag = rememberDraggableState { delta -> stored.value = (now() - delta).coerceIn(peekPx, maxPx) }
    val nested = remember(peekPx, maxPx, reduced) { object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            val height = now()
            if (available.y >= 0f || height >= maxPx) return Offset.Zero
            val next = (height - available.y).coerceAtMost(maxPx)
            stored.value = next
            return Offset(0f, height - next)
        }
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            val height = now()
            if (available.y <= 0f || height <= peekPx) return Offset.Zero
            val next = (height - available.y).coerceAtLeast(peekPx)
            stored.value = next
            return Offset(0f, height - next)
        }
        override suspend fun onPreFling(available: Velocity): Velocity {
            val height = now()
            if (height <= peekPx + 1f || height >= maxPx - 1f) return Velocity.Zero
            settle(PodioFormat.snap(height, available.y, anchors))
            return available
        }
    } }
    Column(modifier.fillMaxWidth().height(with(density) { now().toDp() })
        .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)).background(look.ground).testTag("podio:sheet")) {
        Column(Modifier.fillMaxWidth().draggable(drag, Orientation.Vertical, onDragStopped = { velocity -> settle(PodioFormat.snap(now(), velocity, anchors)) })) {
            Box(Modifier.fillMaxWidth().height(24.dp)
                .clickable(role = Role.Button, onClickLabel = if (open) "Hide stations" else "Show stations") {
                    scope.launch { settle(if (open) peekPx else anchors[1]) }
                }.semantics { contentDescription = if (open) "Hide stations" else "Show stations" }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp, 4.dp).clip(CircleShape).background(look.ink.copy(alpha = .3f)))
            }
            header()
        }
        Column(Modifier.fillMaxWidth().weight(1f).nestedScroll(nested), content = content)
    }
}

internal fun RadioStation.placeLine(): String = listOf(state, country).filter(String::isNotBlank).distinct().joinToString(", ")

/** The shortest useful place of a station under its disc: the state or the country, else the language. */
internal fun RadioStation.shortPlace(): String = state.ifBlank { country }.ifBlank { language.replaceFirstChar { it.uppercase() } }
