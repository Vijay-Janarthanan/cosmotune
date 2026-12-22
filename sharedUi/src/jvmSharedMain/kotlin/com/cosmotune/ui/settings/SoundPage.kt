package com.cosmotune.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cosmotune.music.playback.EqLayout
import com.cosmotune.ui.components.CosmoSwitch
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.music.ui.haptics.Haptic
import com.cosmotune.music.ui.haptics.rememberHaptics
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitPillButton
import com.cosmotune.ui.orbit.OrbitSelectChip
import com.cosmotune.ui.orbit.nowRowFill
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.theme.tabular
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * The Sound page's cards (Moonlight): the equaliser as a curve you can pull, how good the stream is and how loud, and how one song
 * blends into the next. They stand at the top of the Playback settings on both hosts, in place of the rows they replace.
 */

/** One connection's stream quality: its [title], its [options] low to high and the chosen one; [inUse] marks the connection in use now. */
@Immutable
class SoundQuality(val title: String, val options: List<String>, val selected: Int, val onSelect: (Int) -> Unit, val inUse: Boolean = false)

/** What the Sound page shows and changes; the hosts fill it from their own settings. */
@Immutable
class SoundPage(
    val equaliserOn: Boolean,
    val onEqualiser: (Boolean) -> Unit,
    /** The seven gains, low to high, in dB: the sliders' own, or what the tone pad makes of the same places. */
    val gains: List<Float>,
    /** A pulled curve: the host puts the sliders in charge and sets them to it. */
    val onGains: (List<Float>) -> Unit,
    val presets: List<Pair<String, Boolean>>,
    val onPreset: (Int) -> Unit,
    /** Opens the whole equaliser (the tone pad, exact numbers, import and export, balance). */
    val onMore: () -> Unit,
    val qualities: List<SoundQuality>,
    val evenLoudness: Boolean,
    val onEvenLoudness: (Boolean) -> Unit,
    val automix: Boolean,
    val onAutomix: (Boolean) -> Unit,
    val blendSeconds: Int,
    val onBlend: (Int) -> Unit,
)

private val EQ_TINT = Color(0xFF1E5D50)
private val QUALITY_TINT = Color(0xFF7A3522)
private val BLEND_TINT = Color(0xFF2E3F7A)
private val CARD = RoundedCornerShape(22.dp)

/** The page's cards: one under the other, or the equaliser beside the other two on a [wide] page. */
@Composable
fun SoundCards(page: SoundPage, wide: Boolean, modifier: Modifier = Modifier) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val pure by com.cosmotune.settings.Extras.settings.pureAudio.collectAsState()
    if (pure) {
        QualityCard(page, fonts, look, modifier.fillMaxWidth().testTag("settings:sound"), pure = true)
        return
    }
    if (wide) Row(modifier.fillMaxWidth().testTag("settings:sound"), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        EqualiserCard(page, fonts, look, Modifier.weight(1.15f))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            QualityCard(page, fonts, look, Modifier.fillMaxWidth())
            BlendCard(page, fonts, look, Modifier.fillMaxWidth())
        }
    } else Column(modifier.fillMaxWidth().testTag("settings:sound"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        EqualiserCard(page, fonts, look, Modifier.fillMaxWidth())
        QualityCard(page, fonts, look, Modifier.fillMaxWidth())
        BlendCard(page, fonts, look, Modifier.fillMaxWidth())
    }
}

@Composable
private fun EqualiserCard(page: SoundPage, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier) {
    Column(modifier.clip(CARD).background(nowRowFill(EQ_TINT, look)).padding(vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Equaliser", style = fonts.section, color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            CosmoSwitch(page.equaliserOn, page.onEqualiser, Modifier.semantics { contentDescription = "Equaliser" })
        }
        EqualiserCurve(page.gains, page.onGains, page.equaliserOn, fonts, look, Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 10.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 14.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            page.presets.forEachIndexed { index, (label, selected) ->
                OrbitSelectChip(label, selected && page.equaliserOn, fonts, look, onClick = { page.onPreset(index) })
            }
        }
        OrbitPillButton("Tone, balance and exact numbers", page.onMore, fonts, look, Modifier.padding(horizontal = 14.dp).padding(top = 12.dp), height = 40.dp)
    }
}

@Composable
private fun QualityCard(page: SoundPage, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier, pure: Boolean = false) {
    Column(modifier.clip(CARD).background(nowRowFill(QUALITY_TINT, look)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        page.qualities.forEach { quality ->
            Choice(quality.title, if (quality.inUse) "In use" else null, fonts, look) {
                CosmoSettingsSegmented(quality.options, quality.selected, quality.onSelect)
            }
        }
        if (pure) {
            Text("Pure Audio is on. Your saved sound and transition settings will apply again when you turn it off.",
                style = fonts.body, color = look.ink)
        } else Choice("Loudness", if (page.evenLoudness) "Songs play at one level" else "Each song as it was made", fonts, look) {
            CosmoSettingsSegmented(listOf("As made", "Even"), if (page.evenLoudness) 1 else 0, { page.onEvenLoudness(it == 1) })
        }
    }
}

@Composable
private fun Choice(title: String, note: String?, fonts: OrbitFonts, look: OrbitLook, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = fonts.title, color = look.ink, maxLines = 1, modifier = Modifier.weight(1f))
            if (note != null) Text(note, style = fonts.label, color = look.ink.copy(alpha = 0.76f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        content()
    }
}

/** How one song blends into the next: two discs that close in on each other as the blend grows, how long it is, and the choices. */
@Composable
private fun BlendCard(page: SoundPage, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier) {
    Column(modifier.clip(CARD).background(nowRowFill(BLEND_TINT, look)).padding(vertical = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) {
                Text(if (page.automix) "Automix" else if (page.blendSeconds <= 0) "No blend" else "${page.blendSeconds} sec", style = fonts.greeting.tabular(), color = look.ink, maxLines = 1)
                Text(
                    if (page.automix) "Finds the right moment and length for each pair of songs" else "How long one song blends into the next",
                    style = fonts.body, color = look.ink.copy(alpha = 0.76f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            val share = if (page.automix) 0.5f else page.blendSeconds.coerceIn(0, 12) / 12f
            Canvas(Modifier.size(width = 92.dp, height = 48.dp)) {
                val r = size.height / 2
                val gap = (size.width - r * 2) * (1f - 0.62f * share)
                val left = (size.width - gap) / 2
                drawCircle(look.accent, r * 0.94f, Offset(left, r))
                drawCircle(look.ink.copy(alpha = 0.42f), r * 0.94f, Offset(left + gap, r))
                for (x in listOf(left, left + gap)) drawCircle(nowRowFill(BLEND_TINT, look), r * 0.2f, Offset(x, r))
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp).padding(top = 14.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OrbitSelectChip("Automix", page.automix, fonts, look, onClick = { page.onAutomix(true) })
            // A length chosen in the full list of settings keeps its place among them.
            (BLENDS + page.blendSeconds).distinct().sorted().forEach { seconds ->
                OrbitSelectChip(if (seconds == 0) "Off" else "$seconds sec", !page.automix && page.blendSeconds == seconds, fonts, look,
                    onClick = { page.onAutomix(false); page.onBlend(seconds) })
            }
        }
    }
}

private val BLENDS = listOf(0, 3, 6, 9, 12)

/** How close to a point a press has to land to take hold of it; anywhere else the page scrolls as usual. */
private val GRAB = 34.dp

/** How near flat a pulled point snaps to flat. */
private const val FLAT_DB = 0.6f
private const val RANGE_DB = EqLayout.MANUAL_RANGE_DB

/**
 * The seven [gains] (dB, low to high) as one smooth line with a round handle on each and its place in hertz under it. Pulling a handle
 * up or down calls [onChange] with the whole curve; with the keyboard, Up and Down move the focused one. While not [enabled] the line
 * is dim and has no handles.
 */
@Composable
fun EqualiserCurve(gains: List<Float>, onChange: (List<Float>) -> Unit, enabled: Boolean, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier) {
    val places = EqLayout.MANUAL_BANDS_HZ
    val shown = remember(gains) { List(places.size) { gains.getOrElse(it) { 0f } } }
    val latest by rememberUpdatedState(shown)
    val change by rememberUpdatedState(onChange)
    val haptics = rememberHaptics()
    var held by remember { mutableIntStateOf(-1) }
    fun set(band: Int, db: Float) {
        val value = (if (abs(db) < FLAT_DB) 0f else (db * 2).roundToInt() / 2f).coerceIn(-RANGE_DB, RANGE_DB)
        if (value == latest[band]) return
        if (value == 0f) haptics.play(Haptic.Tick)
        change(latest.toMutableList().also { it[band] = value })
    }
    Column(modifier) {
        Box(Modifier.fillMaxWidth().height(150.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val pad = HANDLE.toPx()
                val room = size.height / 2 - pad
                val step = size.width / places.size
                fun x(i: Int) = step * (i + 0.5f)
                fun y(i: Int) = size.height / 2 - shown[i] / RANGE_DB * room
                for (line in -1..1) {
                    val at = size.height / 2 - line * room
                    drawLine(look.ink.copy(alpha = if (line == 0) 0.2f else 0.09f), Offset(0f, at), Offset(size.width, at), 1.dp.toPx())
                }
                val path = Path().apply {
                    moveTo(0f, y(0)); lineTo(x(0), y(0))
                    for (i in 1 until places.size) cubicTo(x(i) - step / 2, y(i - 1), x(i) - step / 2, y(i), x(i), y(i))
                    lineTo(size.width, y(places.lastIndex))
                }
                val under = Path().apply { addPath(path); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
                val ink = if (enabled) look.accent else look.ink.copy(alpha = 0.4f)
                drawPath(under, Brush.verticalGradient(listOf(ink.copy(alpha = 0.36f), ink.copy(alpha = 0f))))
                drawPath(path, ink, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
                if (enabled) for (i in places.indices) {
                    if (held == i) drawCircle(look.accent.copy(alpha = 0.34f), HANDLE.toPx() * 1.9f, Offset(x(i), y(i)))
                    drawCircle(Color.Black.copy(alpha = 0.22f), HANDLE.toPx() + 1.dp.toPx(), Offset(x(i), y(i) + 1.dp.toPx()))
                    drawCircle(Color.White, HANDLE.toPx(), Offset(x(i), y(i)))
                }
            }
            Row(Modifier.fillMaxSize()) {
                places.forEachIndexed { band, hz ->
                    val focus = remember { MutableInteractionSource() }
                    val active by rememberUpdatedState(enabled)
                    Box(
                        Modifier.weight(1f).fillMaxHeight()
                            .semantics {
                                contentDescription = "${spokenHz(hz)} hertz"
                                stateDescription = "${gainText(shown[band])} decibels"
                                progressBarRangeInfo = ProgressBarRangeInfo(shown[band], -RANGE_DB..RANGE_DB)
                                if (enabled) setProgress { set(band, it); true } else disabled()
                            }
                            .onKeyEvent { event ->
                                val by = when (event.key) { Key.DirectionUp -> 1f; Key.DirectionDown -> -1f; else -> return@onKeyEvent false }
                                if (!active) return@onKeyEvent false
                                // A step of one whole decibel always leaves flat, where half of one would snap back to it.
                                if (event.type == KeyEventType.KeyDown) set(band, latest[band] + by)
                                true
                            }
                            .focusable(enabled, focus)
                            .cosmoFocusRing(focus, 14.dp, floating = true)
                            .pointerInput(band) {
                                val pad = HANDLE.toPx()
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    val room = size.height / 2 - pad
                                    val at = size.height / 2 - latest[band] / RANGE_DB * room
                                    if (!active || room <= 0f || abs(down.position.y - at) > GRAB.toPx()) return@awaitEachGesture
                                    down.consume()
                                    // The point keeps its distance from the finger, so taking hold of it moves nothing.
                                    val grip = at - down.position.y
                                    held = band
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent()
                                            val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                                            pointer.consume()
                                            if (!pointer.pressed) break
                                            set(band, (size.height / 2 - (pointer.position.y + grip)) / room * RANGE_DB)
                                        }
                                    } finally {
                                        held = -1
                                    }
                                }
                            },
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            places.forEachIndexed { i, hz ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    // While a point is held its value stands where its place is written.
                    Text(if (held == i) gainText(shown[i]) else shortHz(hz), style = fonts.label.tabular(), color = if (held == i) look.ink else look.ink.copy(alpha = 0.76f),
                        maxLines = 1, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

private val HANDLE = 7.5.dp

internal fun shortHz(hz: Float): String = if (hz >= 1000f) decimal(hz / 1000f) + "k" else hz.roundToInt().toString()
private fun spokenHz(hz: Float): String = hz.roundToInt().toString()
internal fun gainText(db: Float): String = (if (db > 0) "+" else "") + decimal(db)
private fun decimal(value: Float): String = if (value % 1f == 0f) value.roundToInt().toString() else ((value * 10).roundToInt() / 10f).toString()
