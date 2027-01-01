package com.cosmotune.ui.nowplaying

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cosmotune.lyrics.LyricPractice
import com.cosmotune.music.data.lyrics.LyricLine
import com.cosmotune.music.ui.haptics.rememberHaptics
import com.cosmotune.music.ui.player.rememberLyricsTranslation
import com.cosmotune.settings.Extras
import com.cosmotune.settings.SongMarks
import com.cosmotune.ui.orbit.*
import com.cosmotune.ui.sheets.CosmoAlertDialog

@Composable
fun LyricPracticeDialog(songId: String, lines: List<LyricLine>, picks: Set<Int>, positionMs: Long,
                        durationMs: Long, offsetMs: Int, onStart: (Long) -> Unit, onDismiss: () -> Unit) {
    val sung = remember(lines) { lines.indices.filter { lines[it].text.isNotBlank() && lines[it].timeMs >= 0 } }
    if (sung.isEmpty()) return
    var first by remember(lines, picks) { mutableIntStateOf(
        picks.minOrNull()?.let { sung.indexOf(it) }?.takeIf { it >= 0 }
            ?: sung.indexOfLast { lines[it].timeMs + offsetMs <= positionMs }.coerceAtLeast(0)) }
    var count by remember(lines, picks) { mutableIntStateOf(picks.size.coerceIn(1, sung.size - first)) }
    var leadIn by remember { mutableStateOf(false) }
    val indices = sung.subList(first, first + count)
    val passage = LyricPractice.passage(songId, lines, indices.toSet(), offsetMs, durationMs, leadIn)
    val versions = rememberLyricsTranslation(songId, lines, null, false, "", rememberHaptics())
    val loop by Extras.settings.abLoop.collectAsState()
    CosmoAlertDialog(onDismissRequest = onDismiss, overline = "Lyrics", title = "Practice these lines",
        message = "Choose a first line and extend the passage. The queue stays in place.",
        dismissLabel = "Done", onDismiss = onDismiss, maxWidth = 560.dp) {
        val fonts = orbitFonts()
        val ink = orbitLook()
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            indices.forEach { index ->
                PracticeLine(lines[index].text, versions.subLines?.getOrNull(index)?.text)
            }
            val large = androidx.compose.ui.platform.LocalDensity.current.fontScale >= 1.5f
            if (large) {
                OrbitSheetButton("Earlier", { first-- }, Modifier.fillMaxWidth(), enabled = first > 0)
                OrbitSheetButton("Later", { first++ }, Modifier.fillMaxWidth(), enabled = first + count < sung.size)
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OrbitSheetButton("Earlier", { first-- }, Modifier.weight(1f), enabled = first > 0)
                OrbitSheetButton("Later", { first++ }, Modifier.weight(1f), enabled = first + count < sung.size)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OrbitSheetButton("− Line", { count-- }, Modifier.weight(1f), enabled = count > 1)
                OrbitSheetButton("+ Line", { count++ }, Modifier.weight(1f), enabled = first + count < sung.size)
            }
            OrbitSheetButton(if (leadIn) "Lead-in · 1.5 s" else "Lead-in · Off", { leadIn = !leadIn }, Modifier.fillMaxWidth())
            OrbitSheetButton(if (versions.showingRomanization) "Hide pronunciation" else "Show pronunciation", versions.toggleRomanization, Modifier.fillMaxWidth())
            OrbitSheetButton(if (versions.showingTranslation) "Hide meaning" else "Show meaning", versions.toggleTranslation, Modifier.fillMaxWidth())
            if (passage == null) Text("Choose consecutive timed lines covering at least one second.", style = fonts.body, color = ink.dim)
            else OrbitSheetButton("Practice ${SongMarks.time(passage.startMs)} – ${SongMarks.time(passage.endMs!!)}", {
                Extras.settings.setAbLoop(passage)
                onStart(passage.startMs)
            }, Modifier.fillMaxWidth(), primary = true)
            if (loop?.songId == songId) OrbitSheetButton("Stop repeating", { Extras.settings.setAbLoop(null) }, Modifier.fillMaxWidth())
        }
    }
}

/** Each script wraps independently, including when the system doubles the text size. */
@Composable
internal fun PracticeLine(original: String, subtitles: String?) {
    val fonts = orbitFonts()
    val look = orbitLook()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(original, style = fonts.title, color = look.ink)
        subtitles?.lineSequence()?.filter { it.isNotBlank() && it != original }?.forEach {
            Text(it, style = fonts.body, color = look.dim)
        }
    }
}
