package com.cosmotune.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.components.CosmoSwitch
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMoon
import com.cosmotune.ui.orbit.nowRowFill
import com.cosmotune.ui.orbit.orbitActionFill
import com.cosmotune.ui.orbit.orbitActionInk
import com.cosmotune.ui.sleep.SleepTimerReading
import com.cosmotune.ui.sleep.SleepTimerUi
import com.cosmotune.ui.sleep.rememberSleepTimer
import com.cosmotune.ui.theme.LocalThemeChoice
import com.cosmotune.ui.theme.ThemeChoice

/*
 * The top of the settings home (Moonlight): the four things people change often as small cards that draw what they are set to (the
 * theme, the sound quality, the equaliser, the sleep timer), and the one-line rows under them.
 */

/**
 * What the quick cards show that only the host knows: the stream [quality] in use and how far up the steps it is ([qualityStep], 0 to
 * 1), and the equaliser's [curve] (its seven gains in dB; empty when it is off) with its name. The theme and the sleep timer are the
 * app's own ([LocalThemeChoice], [SleepTimerUi]).
 */
@Immutable
class SettingsQuick(
    val quality: String,
    val qualityStep: Float,
    val onSound: () -> Unit,
    val equaliser: String,
    val curve: List<Float>,
    val onEqualiser: () -> Unit,
)

/** A setting that stands on the home itself under "Playing": a switch ([checked] with [onChange]) or a [value] that opens its page. */
@Immutable
class SettingsQuickRow(
    val icon: ImageVector,
    val tint: Color,
    val title: String,
    val value: String? = null,
    val checked: Boolean? = null,
    val onChange: (Boolean) -> Unit = {},
    val onClick: () -> Unit = {},
)

/**
 * The rows both hosts put under "Playing": Automix, how long one song blends into the next (Automix decides it while it is on),
 * even loudness, and the cover's light on the pages. [onOpen] opens the Playback page, where the rest of them live.
 */
@Composable
fun rememberPlayingRows(automix: Boolean, onAutomix: (Boolean) -> Unit, blendSeconds: Int, loudness: Boolean, onLoudness: (Boolean) -> Unit, onOpen: () -> Unit): List<SettingsQuickRow> {
    val looks = rememberCosmoLookSettings()
    val coverLight by looks.coverColours.collectAsState()
    val extras = com.cosmotune.settings.Extras.settings
    val pure by extras.pureAudio.collectAsState()
    return buildList {
        add(SettingsQuickRow(CosmoIcons.Equaliser, EQ_TINT, SoundExtrasText.PURE_AUDIO, checked = pure, onChange = extras::setPureAudio))
        if (!pure) {
            add(SettingsQuickRow(CosmoIcons.Shuffle, Color(0xFF4C5BD4), "Automix", checked = automix, onChange = onAutomix))
            add(SettingsQuickRow(CosmoIcons.Waveform, Color(0xFF2B8C82), "Blend", value = blendText(automix, blendSeconds), onClick = onOpen))
            add(SettingsQuickRow(CosmoIcons.Volume, Color(0xFFC2552D), "Even loudness", checked = loudness, onChange = onLoudness))
        }
        add(SettingsQuickRow(CosmoIcons.Brightness, Color(0xFF6A5AC8), "Cover light", checked = coverLight, onChange = looks::setCoverColours))
    }
}

internal fun blendText(automix: Boolean, seconds: Int): String = if (automix) "Automatic" else if (seconds <= 0) "Off" else "$seconds sec"

/**
 * The seven gains the equaliser card draws: the sliders' own while they drive the sound ([manual]), else what the tone pad does to the
 * same seven places ([toneX] tilts from warm to bright, [toneY] lifts or scoops the middle). Nothing while the equaliser is off.
 */
fun quickCurve(enabled: Boolean, manual: Boolean, bands: List<Float>, toneX: Int, toneY: Int, focused: Boolean): List<Float> {
    if (!enabled) return emptyList()
    if (manual) return bands
    val gains = com.cosmotune.music.playback.toneCurve(toneX, toneY, focused).gainsDb
    val low = gains[com.cosmotune.music.playback.EqLayout.TONE_LOW]
    val mid = gains[com.cosmotune.music.playback.EqLayout.TONE_MID]
    val high = gains[com.cosmotune.music.playback.EqLayout.TONE_HIGH]
    return listOf(low, low, (low + mid) / 2, mid, (mid + high) / 2, high, high)
}

private val SOUND_TINT = Color(0xFF7A3522)
private val EQ_TINT = Color(0xFF1E5D50)
private val SLEEP_TINT = Color(0xFF3B3470)
private val CARD = RoundedCornerShape(22.dp)

/** The four cards: one row of four when [wide], else the theme, two side by side, and the sleep timer. */
@Composable
internal fun SettingsQuickCards(quick: SettingsQuick, fonts: OrbitFonts, look: OrbitLook, wide: Boolean, modifier: Modifier = Modifier) {
    val pure by com.cosmotune.settings.Extras.settings.pureAudio.collectAsState()
    val sound: @Composable (Modifier) -> Unit = { m ->
        QuickCard("Sound quality", quick.quality, SOUND_TINT, fonts, look, quick.onSound, m.testTag("settings:quick:sound")) { QualitySteps(quick.qualityStep, look) }
    }
    val equaliser: @Composable (Modifier) -> Unit = { m ->
        QuickCard("Equaliser", if (pure) "Paused" else quick.equaliser, EQ_TINT, fonts, look, quick.onEqualiser, m.testTag("settings:quick:equaliser")) {
            SettingsCurve(if (pure) emptyList() else quick.curve, look, Modifier.fillMaxWidth().height(54.dp))
        }
    }
    if (wide) Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ThemeCard(fonts, look, Modifier.weight(1.5f).height(WIDE_CARD))
        sound(Modifier.weight(1f).height(WIDE_CARD))
        equaliser(Modifier.weight(1f).height(WIDE_CARD))
        SleepCard(fonts, look, Modifier.weight(1.25f).height(WIDE_CARD), stacked = true)
    } else Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ThemeCard(fonts, look, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            sound(Modifier.weight(1f).height(116.dp))
            equaliser(Modifier.weight(1f).height(116.dp))
        }
        SleepCard(fonts, look, Modifier.fillMaxWidth(), stacked = false)
    }
}

private val WIDE_CARD = 132.dp

@Composable
private fun QuickCard(title: String, value: String, tint: Color, fonts: OrbitFonts, look: OrbitLook, onClick: () -> Unit, modifier: Modifier, picture: @Composable () -> Unit) {
    Column(modifier.clip(CARD).background(nowRowFill(tint, look)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { picture() }
        Text(title, style = fonts.title, color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        Text(value, style = fonts.label, color = look.ink.copy(alpha = 0.76f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Six rising bars, lit up to [step] (0 to 1). */
@Composable
private fun QualitySteps(step: Float, look: OrbitLook) {
    Canvas(Modifier.size(width = 92.dp, height = 46.dp)) {
        val w = 10.dp.toPx()
        val gap = (size.width - w * 6) / 5
        repeat(6) { i ->
            val h = size.height * (0.16f + 0.84f * i / 5f)
            val lit = (i + 1) / 6f <= step + 0.01f
            drawRoundRect(if (lit) look.accent else look.ink.copy(alpha = 0.18f), Offset(i * (w + gap), size.height - h), Size(w, h), CornerRadius(w / 2))
        }
    }
}

/** The equaliser's [gains] (dB, low to high) as one smooth line with its light under it; a flat line when there are none. */
@Composable
fun SettingsCurve(gains: List<Float>, look: OrbitLook, modifier: Modifier = Modifier) {
    val on = gains.any { it != 0f }
    Canvas(modifier) {
        val values = gains.ifEmpty { List(7) { 0f } }
        val stroke = 2.5.dp.toPx()
        val line = Path()
        val step = size.width / (values.size - 1).coerceAtLeast(1)
        fun y(i: Int) = size.height / 2 - values[i].coerceIn(-12f, 12f) / 12f * (size.height / 2 - stroke)
        line.moveTo(0f, y(0))
        for (i in 1 until values.size) line.cubicTo((i - 0.5f) * step, y(i - 1), (i - 0.5f) * step, y(i), i * step, y(i))
        val under = Path().apply { addPath(line); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
        val ink = if (on) look.accent else look.ink.copy(alpha = 0.4f)
        drawPath(under, Brush.verticalGradient(listOf(ink.copy(alpha = 0.34f), ink.copy(alpha = 0f))))
        drawPath(line, ink, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

/** The theme as three small screens: the device's own (half and half), dark and light. The chosen one is ringed in the accent. */
@Composable
private fun ThemeCard(fonts: OrbitFonts, look: OrbitLook, modifier: Modifier) {
    val host = LocalThemeChoice.current ?: return
    val choice = host.collect()
    Row(
        modifier.clip(CARD).background(look.chip).padding(10.dp).selectableGroup().testTag("settings:quick:theme"),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((option, label) in listOf(ThemeChoice.SYSTEM to "Auto", ThemeChoice.DARK to "Dark", ThemeChoice.LIGHT to "Light")) {
            val on = option == choice
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).selectable(on, role = Role.RadioButton) { host.choose(option) }.padding(2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SmallScreen(option, look, Modifier.fillMaxWidth().height(52.dp)
                    .then(if (on) Modifier.border(BorderStroke(2.dp, look.accent), RoundedCornerShape(13.dp)) else Modifier).padding(3.dp))
                Text(label, style = fonts.label, color = if (on) look.accent else look.ink, maxLines = 1, modifier = Modifier.padding(top = 5.dp, bottom = 3.dp))
            }
        }
    }
}

@Composable
private fun SmallScreen(option: ThemeChoice, look: OrbitLook, modifier: Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(10.dp)).border(1.dp, look.ink.copy(alpha = 0.14f), RoundedCornerShape(10.dp))) {
        fun face(dark: Boolean) {
            val ink = if (dark) Color.White else Color.Black
            drawRect(if (dark) Color(0xFF0E0E10) else Color(0xFFFBFAF9))
            val u = size.height / 10
            drawRoundRect(ink.copy(alpha = 0.42f), Offset(u, u * 1.4f), Size(u * 4.4f, u), CornerRadius(u))
            drawRoundRect(Color(0xFFE08A5C), Offset(u, u * 3.2f), Size(u * 3f, u * 3f), CornerRadius(u * 0.8f))
            drawRoundRect(Color(0xFF2B4F86), Offset(u * 4.7f, u * 3.2f), Size(u * 3f, u * 3f), CornerRadius(u * 0.8f))
            drawRoundRect(ink.copy(alpha = 0.24f), Offset(u, u * 7.4f), Size(size.width - u * 2, u * 1.4f), CornerRadius(u))
        }
        if (option != ThemeChoice.SYSTEM) face(option == ThemeChoice.DARK) else {
            face(false)
            val half = Path().apply {
                moveTo(size.width * 0.62f, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height); lineTo(size.width * 0.38f, size.height); close()
            }
            clipPath(half) { face(true) }
        }
    }
}

/** The sleep timer: the moon empties as the time runs out, and 15, 30 or 60 minutes start it. While it runs, Off stands in their place. */
@Composable
private fun SleepCard(fonts: OrbitFonts, look: OrbitLook, modifier: Modifier, stacked: Boolean) {
    val control = SleepTimerUi.control ?: return
    val reading = rememberSleepTimer(control)
    val minutes by control.minutes.collectAsState()
    val left = reading?.remainingMs?.let { ms -> minutes?.takeIf { it > 0 }?.let { (ms / 60_000f / it).coerceIn(0f, 1f) } } ?: if (reading?.afterTrack == true) 1f else 0f
    val words: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            Text("Sleep timer", style = fonts.title, color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(reading?.line(SleepTimerReading.AFTER_THIS_SONG) ?: "Off", style = fonts.label, color = look.ink.copy(alpha = 0.76f), maxLines = 1)
        }
    }
    val choices: @Composable () -> Unit = {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (reading != null) SleepChoice("Off", "Turn off the sleep timer", fonts, look) { control.cancel() }
            else listOf(15, 30, 60).forEach { m -> SleepChoice("$m", "Stop in $m minutes", fonts, look) { control.start(m) } }
        }
    }
    val card = modifier.clip(CARD).background(nowRowFill(SLEEP_TINT, look)).testTag("settings:quick:sleep")
    if (stacked) Column(card.padding(14.dp)) {
        Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            OrbitMoon(left, look, size = 40.dp, spoken = false); choices()
        }
        words(Modifier)
    } else Row(card.heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        words(Modifier.weight(1f))
        OrbitMoon(left, look, size = 32.dp, spoken = false)
        choices()
    }
}

@Composable
private fun SleepChoice(text: String, said: String, fonts: OrbitFonts, look: OrbitLook, onClick: () -> Unit) {
    Box(
        Modifier.size(width = 44.dp, height = 40.dp).clip(CircleShape).background(look.ink.copy(alpha = 0.12f)).clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = said },
        contentAlignment = Alignment.Center,
    ) { Text(text, style = fonts.label, color = look.ink, textAlign = TextAlign.Center, maxLines = 1) }
}

// ---- rows -----------------------------------------------------------------------------------------------------------------------

/** One group of one-line rows under its name: a single card in a touch of the page's colour, hairlines from where the words start. */
@Composable
internal fun SettingsGroupCard(title: String, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier, rows: List<@Composable () -> Unit>) {
    if (rows.isEmpty()) return
    Column(modifier.fillMaxWidth()) {
        if (title.isNotEmpty()) Text(title, style = fonts.title, color = look.dim, modifier = Modifier.padding(start = 6.dp, bottom = 7.dp), maxLines = 1)
        Column(Modifier.fillMaxWidth().clip(CARD).background(look.row).border(0.7.dp, look.ink.copy(alpha = 0.07f), CARD)) {
            rows.forEachIndexed { i, row ->
                if (i > 0) Spacer(Modifier.fillMaxWidth().padding(start = 53.dp).height(0.7.dp).drawBehind { drawRect(look.ink.copy(alpha = 0.1f)) })
                row()
            }
        }
    }
}

/**
 * One 50 dp settings row: a 32 dp round icon in its own [tint], the [title], and at its end what it is set to: a switch when [checked]
 * is set, else [value] with a chevron. [selected] (not null: the row is a tab beside its page) rings the one that is open.
 */
@Composable
internal fun SettingsLine(
    icon: ImageVector,
    tint: Color,
    title: String,
    fonts: OrbitFonts,
    look: OrbitLook,
    modifier: Modifier = Modifier,
    value: String? = null,
    checked: Boolean? = null,
    onChange: (Boolean) -> Unit = {},
    selected: Boolean? = null,
    badge: String? = null,
    onClick: () -> Unit = {},
) {
    val action = when {
        checked != null -> Modifier.toggleable(checked, role = Role.Switch, onValueChange = onChange)
        selected != null -> Modifier.selectable(selected, role = Role.Tab, onClick = onClick)
        else -> Modifier.clickable(role = Role.Button, onClick = onClick)
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 50.dp).then(if (selected == true) Modifier.background(orbitActionFill(look)) else Modifier).then(action)
            .padding(start = 9.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val ink = if (selected == true) orbitActionInk(look) else look.ink
        Box(Modifier.size(32.dp).clip(CircleShape).background(Brush.linearGradient(listOf(tint, tint.copy(alpha = 0.72f)))), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(17.dp))
        }
        Text(title, style = fonts.title, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (badge != null) Text(badge, style = fonts.label, color = if (selected == true) ink else look.accent, maxLines = 1)
        else if (value != null) Text(value, style = fonts.label, color = if (selected == true) ink else look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.widthIn(max = 170.dp))
        // The row itself is the switch to a screen reader and to a tap; the drawn one answers a tap on it too.
        if (checked != null) CosmoSwitch(checked, onChange, Modifier.clearAndSetSemantics { })
        else Icon(CosmoIcons.ChevronRight, contentDescription = null, tint = if (selected == true) ink else look.dim, modifier = Modifier.size(16.dp))
    }
}
