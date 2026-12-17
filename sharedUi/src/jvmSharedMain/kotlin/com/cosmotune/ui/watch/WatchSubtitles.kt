package com.cosmotune.ui.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitSelectChip
import com.cosmotune.ui.orbit.OrbitSwitch
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.subtitles.readSubtitleFileText
import com.cosmotune.ui.subtitles.subtitleDrag
import com.cosmotune.watch.SecondLineCues
import com.cosmotune.watch.LanguageCodes
import com.cosmotune.watch.WatchSecondLine
import com.cosmotune.watch.model.Subtitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.cosmotune.watch.WatchEngine
import com.cosmotune.watch.SubtitleBackground
import com.cosmotune.watch.SubtitleAlignment
import com.cosmotune.watch.SubtitleMotion
import com.cosmotune.watch.SubtitleColour
import com.cosmotune.watch.SubtitleFont
import com.cosmotune.watch.WatchSubtitleStyle

/** The three lines of the editor's preview. */
private const val PREVIEW_LINE = "The harbour lights came on\none by one."
private const val PREVIEW_SECOND = "The same line in your second language"
/** The languages offered for the second line, by the code the subtitle lists use. */
private val SECOND_LANGUAGES = listOf(
    "en" to "English", "es" to "Spanish", "fr" to "French", "de" to "German", "pt" to "Portuguese", "it" to "Italian",
    "hi" to "Hindi", "ta" to "Tamil", "ja" to "Japanese", "ko" to "Korean", "zh" to "Chinese", "ar" to "Arabic",
)
private val HEIGHT_NAMES = listOf("Lowest", "Low", "Middle", "High", "Higher", "Top")

/**
 * The subtitles of what [engine] plays, drawn over the picture in [style] (the engines hand their cues to the app and draw none
 * themselves). Fills the box it is put in, which is the picture's own frame. Dragging the words moves them: [onStyle] gets the style
 * with the new height when the finger lifts. With [style]'s second language set, the file of that language among [subtitles] (not the
 * language of the one selected, [selectedId]) is read by the app and its line is drawn smaller above the first, moved by [delayMs] like it.
 */
@Composable
fun BoxScope.WatchEngineSubtitles(
    engine: WatchEngine,
    style: WatchSubtitleStyle,
    subtitles: List<Subtitle> = emptyList(),
    selectedId: String? = null,
    delayMs: Long = 0,
    bottomClearance: Dp = 0.dp,
    onStyle: ((WatchSubtitleStyle) -> Unit)? = null,
) {
    val cues by engine.cues.collectAsState()
    val file = remember(subtitles, selectedId, style.secondLanguage) { WatchSecondLine.pick(subtitles, selectedId, style.secondLanguage) }
    val secondCues by produceState(SecondLineCues.None, file?.url) {
        value = SecondLineCues.None
        val address = file?.url ?: return@produceState
        value = withContext(Dispatchers.IO) { runCatching { SecondLineCues.parse(readSubtitleFileText(address), file.format, address) }.getOrDefault(SecondLineCues.None) }
    }
    var second by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(secondCues, delayMs) {
        if (secondCues.isEmpty) { second = null; return@LaunchedEffect }
        while (true) {
            val now = secondCues.lineAt(engine.positionMs(), delayMs)
            if (now != second) second = now
            delay(150)
        }
    }
    if (cues.isEmpty()) return
    WatchSubtitleText(cues.joinToString("\n") { it.text.trim() }, style, second = second, bottomClearance = bottomClearance, onStyle = onStyle)
}

/**
 * [text] as subtitles in [style]: centred, [WatchSubtitleStyle.liftPercent] of the box above its foot, at most 80 % of its width.
 * [second], when there is one, is drawn smaller above it. With [onStyle] the words can be dragged up and down.
 */
@Composable
fun BoxScope.WatchSubtitleText(
    text: String,
    style: WatchSubtitleStyle,
    fonts: OrbitFonts = orbitFonts(),
    second: String? = null,
    bottomClearance: Dp = 0.dp,
    onStyle: ((WatchSubtitleStyle) -> Unit)? = null,
) {
    val s = style.coerced()
    BoxWithConstraints(Modifier.matchParentSize().testTag("watch:subtitles")) {
        val size = s.textSize(maxHeight.value)
        val imported = remember(s.fontPath) { s.fontPath?.let(::subtitleFontFamily) }
        val family = when (s.font) {
            SubtitleFont.APP -> fonts.text; SubtitleFont.SERIF -> FontFamily.Serif; SubtitleFont.MONO -> FontFamily.Monospace
            SubtitleFont.YOURS -> imported ?: fonts.text
        }
        val horizontal = when (s.alignment) {
            SubtitleAlignment.LEFT -> AbsoluteAlignment.Left
            SubtitleAlignment.CENTRE -> Alignment.CenterHorizontally
            SubtitleAlignment.RIGHT -> AbsoluteAlignment.Right
        }
        val position = when (s.alignment) {
            SubtitleAlignment.LEFT -> AbsoluteAlignment.BottomLeft
            SubtitleAlignment.CENTRE -> Alignment.BottomCenter
            SubtitleAlignment.RIGHT -> AbsoluteAlignment.BottomRight
        }
        val alignText = when (s.alignment) {
            SubtitleAlignment.LEFT -> TextAlign.Left
            SubtitleAlignment.CENTRE -> TextAlign.Center
            SubtitleAlignment.RIGHT -> TextAlign.Right
        }
        val plainShadow = s.background == SubtitleBackground.NONE && !s.outline
        fun baseOf(px: Float) = TextStyle(fontFamily = family, fontWeight = if (s.bold) FontWeight.Bold else FontWeight(500), fontSize = px.sp,
            lineHeight = (px * 1.28f).sp, textAlign = alignText,
            shadow = if (plainShadow) Shadow(Color.Black, Offset(0f, 1f), 6f) else null)
        val back = Color.Black.copy(alpha = s.backgroundPercent / 100f)
        val words: @Composable (String, Float, Modifier) -> Unit = { line, px, m ->
            val base = baseOf(px)
            Box(m) {
                if (s.outline) Text(line, style = base.copy(drawStyle = Stroke(width = px / 6f), shadow = null), color = Color.Black, maxLines = 3)
                Text(line, style = base, color = Color(s.colour.argb), maxLines = 3)
            }
        }
        val stack: @Composable (Modifier) -> Unit = { m ->
            Column(m, horizontalAlignment = horizontal, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!second.isNullOrBlank()) words(second.trim(), size * SECOND_SCALE, Modifier)
                words(text, size, Modifier)
            }
        }
        // While a finger drags, the words follow it from here; the style is kept when the finger lifts.
        var liveLift by remember(s.liftPercent) { mutableFloatStateOf(s.liftPercent.toFloat()) }
        val boxPx = constraints.maxHeight.toFloat()
        val keep by rememberUpdatedState(onStyle)
        val drag = if (onStyle == null) Modifier else Modifier.subtitleDrag(
            onDelta = { dy -> liveLift = WatchSubtitleStyle.draggedLift(liveLift, dy, boxPx) },
            onEnd = { keep?.invoke(s.copy(liftPercent = liveLift.roundToInt())) },
        )
        val lift = maxOf(maxHeight * (liveLift / 100f), bottomClearance.coerceAtMost(maxHeight * 0.53f))
        val wideAs = maxWidth
        val progress = remember(text, s.motion) { Animatable(if (s.motion == SubtitleMotion.NONE) 1f else 0f) }
        LaunchedEffect(progress) {
            if (s.motion != SubtitleMotion.NONE) progress.animateTo(1f, tween(140))
        }
        val placed = Modifier.align(position).padding(bottom = lift).then(drag).graphicsLayer {
            alpha = progress.value
            if (s.motion == SubtitleMotion.RISE) translationY = 6.dp.toPx() * (1f - progress.value)
        }
        val inset = placed.padding(horizontal = wideAs * 0.05f).widthIn(max = wideAs * 0.8f)
        when (s.background) {
            SubtitleBackground.BAND -> Box(placed.fillMaxWidth().background(back).padding(vertical = 4.dp, horizontal = wideAs * 0.07f),
                contentAlignment = position) { stack(Modifier.widthIn(max = wideAs * 0.86f)) }
            SubtitleBackground.BOX -> stack(inset
                .background(back, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
            SubtitleBackground.NONE -> stack(inset)
        }
    }
}

/** The second language's line is this much of the first's size. */
private const val SECOND_SCALE = 0.8f

/**
 * The subtitle look editor: a live preview on a dark still, then size, colour, what is behind the words and how strong, the face and
 * the height, each a row of chips under its label, then Outline and Bold. Every change shows at once and is kept by [onChange].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WatchSubtitleEditor(style: WatchSubtitleStyle, onChange: (WatchSubtitleStyle) -> Unit, fonts: OrbitFonts, look: OrbitLook,
    /** Picks a font file and keeps it; null where fonts cannot be imported. */
    onImportFont: (() -> Unit)? = null, fontMessage: String? = null) {
    val s = style.coerced()
    val group: @Composable (String, @Composable () -> Unit) -> Unit = { label, content ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OrbitLabel(label, fonts, look.dim, Modifier.padding(start = 6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // The preview: a dusk still drawn by the app, so it never depends on what plays.
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(18.dp))
            .background(Brush.verticalGradient(listOf(Color(0xFF3B4A6B), Color(0xFF9A6A5A), Color(0xFF2A2522)))).testTag("watch:subtitles:preview")) {
            WatchSubtitleText(PREVIEW_LINE, s, fonts, second = if (s.secondLanguage != null) PREVIEW_SECOND else null)
        }
        group("Size") { WatchSubtitleStyle.SIZES.forEach { v -> OrbitSelectChip("$v%", s.sizePercent == v, fonts, look, onClick = { onChange(s.copy(sizePercent = v)) }, haptic = false) } }
        group("Colour") { SubtitleColour.entries.forEach { c -> OrbitSelectChip(c.label, s.colour == c, fonts, look, onClick = { onChange(s.copy(colour = c)) }, haptic = false) } }
        group("Behind the words") { SubtitleBackground.entries.forEach { b -> OrbitSelectChip(b.label, s.background == b, fonts, look, onClick = { onChange(s.copy(background = b)) }, haptic = false) } }
        if (s.background != SubtitleBackground.NONE) group("Background strength") {
            WatchSubtitleStyle.BACKGROUNDS.forEach { v -> OrbitSelectChip("$v%", s.backgroundPercent == v, fonts, look, onClick = { onChange(s.copy(backgroundPercent = v)) }, haptic = false) }
        }
        group("Face") {
            SubtitleFont.entries.filter { it != SubtitleFont.YOURS }.forEach { f -> OrbitSelectChip(f.label, s.font == f, fonts, look, onClick = { onChange(s.copy(font = f)) }, haptic = false) }
            // An imported font is chosen again by its name; "Import a font" picks another file.
            if (style.fontPath != null) OrbitSelectChip(style.fontName ?: "Your font", s.font == SubtitleFont.YOURS, fonts, look,
                onClick = { onChange(s.copy(font = SubtitleFont.YOURS)) }, haptic = false)
            if (onImportFont != null) OrbitSelectChip("Import a font", false, fonts, look, onClick = onImportFont, haptic = false)
        }
        fontMessage?.let { Text(it, style = fonts.body, color = look.dim, modifier = Modifier.padding(start = 6.dp)) }
        group("Alignment") {
            SubtitleAlignment.entries.forEach { a -> OrbitSelectChip(a.label, s.alignment == a, fonts, look, onClick = { onChange(s.copy(alignment = a)) }, haptic = false) }
        }
        group("Cue animation") {
            SubtitleMotion.entries.forEach { effect -> OrbitSelectChip(effect.label, s.motion == effect, fonts, look, onClick = { onChange(s.copy(motion = effect)) }, haptic = false) }
        }
        group("Height above the bottom") {
            WatchSubtitleStyle.LIFTS.forEachIndexed { i, v ->
                OrbitSelectChip(HEIGHT_NAMES[i], s.liftPercent == v, fonts, look, onClick = { onChange(s.copy(liftPercent = v)) }, haptic = false)
            }
        }
        group("Second language") {
            OrbitSelectChip("Off", s.secondLanguage == null, fonts, look, onClick = { onChange(s.copy(secondLanguage = null)) }, haptic = false)
            SECOND_LANGUAGES.forEach { (code, name) ->
                OrbitSelectChip(name, s.secondLanguage?.let { LanguageCodes.same(it, code) } == true, fonts, look, onClick = { onChange(s.copy(secondLanguage = code)) }, haptic = false)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Outline", style = fonts.title, color = look.ink, modifier = Modifier.weight(1f).padding(start = 6.dp))
            OrbitSwitch(s.outline, { onChange(s.copy(outline = it)) }, look, "Outline")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Bold", style = fonts.title, color = look.ink, modifier = Modifier.weight(1f).padding(start = 6.dp))
            OrbitSwitch(s.bold, { onChange(s.copy(bold = it)) }, look, "Bold")
        }
        if (s.moved) com.cosmotune.ui.orbit.WatchCardChip("Reset position", look.ink, fonts, onClick = { onChange(s.withUsualHeight()) })
        if (s != WatchSubtitleStyle()) com.cosmotune.ui.orbit.WatchCardChip("Back to the usual look", look.ink, fonts, onClick = { onChange(WatchSubtitleStyle()) })
    }
}
