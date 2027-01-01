package com.cosmotune.ui.nowplaying

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.playback.smart.TransitionAudition
import com.cosmotune.music.playback.smart.TransitionAudition.Choice
import com.cosmotune.settings.Extras
import com.cosmotune.ui.orbit.*
import com.cosmotune.ui.sheets.CosmoAlertDialog
import kotlinx.coroutines.*

@Composable
fun TransitionPreviewEntry(from: Song, to: Song, modifier: Modifier = Modifier) {
    val join = remember(from.videoId, to.videoId) { TransitionAudition.Join(from.videoId, to.videoId) }
    if (!join.valid || from.isVideoOrigin || to.isVideoOrigin) return
    val pure by Extras.settings.pureAudio.collectAsState()
    val saved by TransitionAudition.selection.collectAsState()
    val edit = saved?.takeIf { it.join == join }
    var open by remember(join) { mutableStateOf(false) }
    OrbitSheetButton(if (pure) "Preview off · Pure Audio" else edit?.choice?.label ?: "Preview transition",
        { open = true }, modifier, enabled = !pure)
    if (!open || pure) return
    val host = TransitionAudition.host
    val scope = rememberCoroutineScope()
    var choice by remember(join) { mutableStateOf(edit?.choice ?: Choice.STANDARD) }
    var task by remember(join) { mutableStateOf<Job?>(null) }
    var prepared by remember(join) { mutableStateOf(false) }
    var failed by remember(join) { mutableStateOf(false) }
    LaunchedEffect(join, host, task) {
        while (task == null && isActive) {
            prepared = host?.canPrepare(join) == true
            delay(500)
        }
    }
    CosmoAlertDialog(onDismissRequest = { open = false }, overline = "Up next", title = "Preview transition",
        message = "${from.title} → ${to.title}. Try an equal-power fade or a clean cut. Only this pair changes.",
        dismissLabel = "Done", onDismiss = { open = false }, maxWidth = 480.dp) {
        val wide = Modifier.fillMaxWidth()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice.entries.forEach { option ->
                OrbitSheetButton(option.label, { choice = option }, wide, primary = choice == option, enabled = task == null)
            }
            if (failed || !prepared) Text("This pair is unavailable. Both songs must be seekable and ready on this device.",
                style = orbitFonts().body, color = orbitLook().dim)
            if (task != null) OrbitSheetButton("Stop preview", { task?.cancel() }, wide)
            else OrbitSheetButton("Hear transition", {
                failed = false
                task = scope.launch(start = CoroutineStart.LAZY) {
                    try { failed = host?.preview(TransitionAudition.Edit(join, choice)) != true }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { failed = true }
                    finally { task = null }
                }
                task?.start()
            }, wide, enabled = prepared)
            OrbitSheetButton("Use for this pair", { TransitionAudition.choose(join, choice); open = false },
                wide, enabled = prepared && !failed && task == null)
            if (edit != null) OrbitSheetButton("Use playback settings", {
                TransitionAudition.choose(join, null); open = false
            }, wide, enabled = task == null)
        }
    }
}
