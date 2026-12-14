package com.cosmotune.podio.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.podio.RadioStation
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitCardButton
import com.cosmotune.ui.orbit.OrbitCardColors
import com.cosmotune.ui.orbit.OrbitPlayButton
import com.cosmotune.ui.orbit.PEACH
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.theme.LocalReducedMotion
import kotlin.math.abs

/** The ends of the FM band as the dial shows it. */
private const val FM_LOW = 87.5f
private const val FM_HIGH = 108f

private val FM_IN_NAME = Regex("""(?<![\d.,])(8[7-9]|9\d|10[0-8])(?:[.,](\d{1,2}))?(?![\d.,]*\d)""")

/** The FM frequency a station's [name] carries ("Radio City 98.3" is 98.3, "Fever 104" is 104), or null. */
internal fun stationFrequency(name: String): Float? = FM_IN_NAME.find(name)
    ?.let { (it.groupValues[1] + it.groupValues[2].let { part -> if (part.isEmpty()) "" else ".$part" }).toFloatOrNull() }?.takeIf { it in FM_LOW..FM_HIGH }

/** [name] without the frequency the tuner already shows large: "Radio City 98.3 FM" is "Radio City FM". The whole name when nothing else is left. */
internal fun nameWithoutFrequency(name: String): String =
    FM_IN_NAME.replaceFirst(name, "").replace(Regex("""\s{2,}"""), " ").trim(' ', '-', ',', '|').takeIf { rest -> rest.any(Char::isLetter) && !rest.equals("FM", true) && !rest.equals("MHz", true) } ?: name

/** A frequency as it is written: "98.3", "104". */
internal fun frequencyText(frequency: Float): String = "%.2f".format(java.util.Locale.ROOT, frequency).trimEnd('0').trimEnd('.')

/** Where the needle stands for a station, 0..1: its place in the band, else a place of its own by name, so stations never share one. */
internal fun needleAt(name: String): Float {
    stationFrequency(name)?.let { return 0.06f + 0.88f * (it - FM_LOW) / (FM_HIGH - FM_LOW) }
    return 0.12f + 0.76f * ((name.fold(7) { total, char -> total * 31 + char.code } and 0x7fffffff) % 1000) / 1000f
}

/**
 * Radio's one big card: the tuner. Where the station is, its frequency large (its name when it has none), what is on, the station's
 * buttons, and a dial along the foot whose needle moves to the station. Play is at the top end. [live] is the station that is
 * loaded; any other card is a way to tune in, and [label] says why it is here.
 */
@Composable
internal fun RadioTuner(
    station: RadioStation, env: PodioEnv, m: PodioModel, live: Boolean, song: String?, label: String, onPrevious: (() -> Unit)?, onNext: (() -> Unit)?,
    modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, nextName: String? = null, extra: @Composable RowScope.(OrbitCardColors) -> Unit = {},
) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val colors = stationCardColors(station)
    val ink = colors.ink
    val playing = live && env.playback.playing
    val saved = env.saved.stations.any { it.id == station.id }
    val place = station.state.ifBlank { station.country }
    val frequency = stationFrequency(station.name)
    val on = when {
        live && env.playback.error != null -> "This station disconnected. Press Play to reconnect."
        live && env.playback.loading -> "Tuning in…"
        live && song != null -> song
        else -> ""
    }
    val under = listOf(if (frequency != null) nameWithoutFrequency(station.name) else "", on).filter(String::isNotBlank).joinToString(", ")
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(colors.fill).testTag("podio:tuner")
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = "Open the station page", onClick = onClick) else Modifier),
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.padding(top = 18.dp, start = 74.dp, end = 74.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (live) if (place.isBlank()) "On air" else "On air in $place" else label, style = fonts.body, color = ink.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(frequency?.let(::frequencyText) ?: station.name, textAlign = TextAlign.Center, color = ink, maxLines = if (frequency != null) 1 else 2, overflow = TextOverflow.Ellipsis,
                    style = if (frequency != null) fonts.greeting.copy(fontSize = 54.sp, lineHeight = 58.sp) else fonts.heroTitle.copy(fontSize = 26.sp, lineHeight = 30.sp),
                    modifier = Modifier.padding(top = if (frequency != null) 0.dp else 6.dp).semantics { heading() })
            }
            if (under.isNotBlank()) Text(under, style = fonts.body, color = ink.copy(alpha = 0.86f), maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 22.dp).padding(top = 2.dp))
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onPrevious != null) OrbitCardButton(CosmoIcons.Previous, "Previous station", colors, onPrevious)
                OrbitCardButton(if (saved) CosmoIcons.HeartFill else CosmoIcons.Heart, if (saved) "Remove favourite" else "Save favourite", colors, { m.toggleFavourite(station) }, on = saved)
                if (live) RecordButton(m, station, colors)
                extra(colors)
                if (onNext != null) OrbitCardButton(CosmoIcons.Next, if (nextName.isNullOrBlank()) "Next station" else "Next station, $nextName", colors, onNext)
            }
            TunerDial(station.name, ink, Modifier.padding(top = 10.dp).fillMaxWidth().height(50.dp))
        }
        OrbitPlayButton(playing, { if (live && env.playback.error == null) env.onToggle() else m.playStation(station) }, look,
            Modifier.align(Alignment.TopEnd).padding(14.dp).testTag("podio:card:play"), size = 52.dp)
    }
}

/** The dial: the band's marks, quieter away from the needle, and the needle, which swings to [name]'s place when the station changes. */
@Composable
private fun TunerDial(name: String, ink: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    val target = remember(name) { needleAt(name) }
    val at by animateFloatAsState(target, if (LocalReducedMotion.current) snap() else spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessLow), label = "needle")
    Canvas(modifier) {
        val marks = (size.width / 8.dp.toPx()).toInt().coerceIn(30, 140)
        val gap = size.width / marks
        for (i in 0..marks) {
            val x = i * gap
            val near = 1f - (abs(x / size.width - at) / 0.62f).coerceIn(0f, 1f)
            drawLine(ink.copy(alpha = 0.14f + 0.5f * near), Offset(x, size.height), Offset(x, size.height - (if (i % 5 == 0) 24 else 14).dp.toPx()), 1.6.dp.toPx(), StrokeCap.Round)
        }
        val x = at * size.width
        drawLine(PEACH, Offset(x, size.height), Offset(x, 6.dp.toPx()), 3.5.dp.toPx(), StrokeCap.Round)
        drawCircle(PEACH, 5.dp.toPx(), Offset(x, 6.dp.toPx()))
    }
}
