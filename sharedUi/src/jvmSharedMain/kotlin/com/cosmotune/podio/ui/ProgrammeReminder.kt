package com.cosmotune.podio.ui

import androidx.compose.runtime.*
import com.cosmotune.podio.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One current programme. Verify publisher data at alert time and again before switching playback. */
@Composable
fun ProgrammeReminder(library: PodioLibrary, catalogue: PodioCatalogue, playingId: String?, positionMs: Long,
    tune: (RadioStation) -> Unit, resume: (PodioQueueEntry, Long) -> Unit) {
    val state by library.state.collectAsState()
    val scope = rememberCoroutineScope()
    if (!com.cosmotune.music.ui.rememberIsForeground()) return
    val request = state.reminder ?: return
    val slot = request.programme
    val currentId by rememberUpdatedState(playingId)
    val currentPosition by rememberUpdatedState(positionMs)
    var visible by remember(request) { mutableStateOf(false) }
    var busy by remember(request) { mutableStateOf(false) }
    suspend fun update(next: PodioReminder?): Boolean = withContext(Dispatchers.IO) {
        var matched = false
        library.update { old ->
            matched = old.reminder == request
            if (matched) old.copy(reminder = next) else old
        }
        matched
    }
    suspend fun verify() = request.live(catalogue.stationSchedule(request.station.url), System.currentTimeMillis())
    LaunchedEffect(request) {
        val at = if (request.tuned) slot.endMs else slot.startMs
        while (at > System.currentTimeMillis()) delay((at - System.currentTimeMillis()).coerceIn(1L, 60_000L))
        if (request.tuned) {
            if (request.resume == null || currentId != request.station.item().id) update(null)
            else visible = true
        } else if (!verify()) update(null)
        else {
            visible = true
            while (visible) {
                delay((slot.endMs - System.currentTimeMillis()).coerceIn(1L, 60_000L))
                if (System.currentTimeMillis() >= slot.endMs || !verify()) { visible = false; update(null) }
            }
        }
    }
    if (!visible) return
    fun dismiss() { visible = false; scope.launch { update(null) } }
    com.cosmotune.ui.sheets.CosmoAlertDialog(
        onDismissRequest = ::dismiss,
        title = if (request.tuned) "Return to your podcast?" else slot.title,
        message = if (request.tuned) request.resume?.episode?.title.orEmpty() else "${request.station.name} · ${slot.timeRange()}",
        confirmLabel = if (request.tuned) "Resume" else "Tune in", confirmEnabled = !busy,
        onConfirm = {
            busy = true
            scope.launch {
                if (request.tuned) {
                    val episode = request.resume
                    if (episode != null && update(null)) resume(episode, request.positionMs)
                } else if (!verify()) update(null)
                else {
                    val episode = library.queue().state.value.resumable(state, currentId)
                    val position = if (episode?.id == currentId) currentPosition else state.progress[episode?.id] ?: 0L
                    if (update(request.copy(tuned = true, resume = episode, positionMs = position))) tune(request.station)
                }
            }
        },
        dismissLabel = "Dismiss", onDismiss = ::dismiss,
    )
}
