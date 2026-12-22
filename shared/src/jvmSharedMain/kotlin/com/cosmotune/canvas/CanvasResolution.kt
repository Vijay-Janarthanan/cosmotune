package com.cosmotune.canvas

import com.cosmotune.music.data.canvas.VideoChoice
import com.opencanvas.core.models.OpenCanvasResolution
import com.opencanvas.core.models.OpenCanvasTrack
import com.opencanvas.core.models.SyncStage
import com.opencanvas.core.stream.isMediaStreamExpired
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeoutOrNull

/** Keep listening for the requested rendition, retaining a synced fallback if resolution times out. */
internal suspend fun Flow<OpenCanvasTrack>.resolvedCanvas(
    timeoutMs: Long, manualVideoId: String? = null, onCandidate: (OpenCanvasTrack) -> Unit = {},
): OpenCanvasTrack? {
    var measured: OpenCanvasTrack? = null
    var selected: OpenCanvasTrack? = null
    withTimeoutOrNull(timeoutMs) {
        collect {
            if (it.videoStreamUrl.isBlank() || isMediaStreamExpired(it.videoStreamUrl) ||
                (manualVideoId != null && it.videoId != manualVideoId)) return@collect
            onCandidate(it)
            if (it.syncStage == SyncStage.MEASURED) measured = it
            else if (it.videoId == manualVideoId) selected = it
        }
    }
    // Only an explicit choice can follow the song's clock without a measurement. Never cache a fabricated map.
    return measured ?: selected?.onSongClock()
}

private fun OpenCanvasTrack.onSongClock() =
    copy(syncStage = SyncStage.NONE, syncSegments = emptyList(), audioOffsetMs = 0L, syncConfidence = 0.0)

/** One short-lived handoff to the picker. Never persist the URL or promote a weak timing match to automatic playback. */
internal class ManualCanvasPreview(private val now: () -> Long = System::currentTimeMillis) {
    private var recording = ""
    private var candidate: OpenCanvasTrack? = null
    private var offeredAt = 0L

    @Synchronized fun offer(trackId: String, preview: OpenCanvasTrack?) {
        recording = trackId
        candidate = preview?.takeIf { it.syncStage != SyncStage.MEASURED && it.videoStreamUrl.isNotBlank() }
        offeredAt = now()
    }

    private fun fresh(trackId: String): OpenCanvasTrack? {
        val time = now()
        return candidate?.takeIf {
            trackId == recording && time - offeredAt in 0L until 90_000L && !isMediaStreamExpired(it.videoStreamUrl, time)
        }
    }

    @Synchronized fun choice(trackId: String) = fresh(trackId)?.let {
        VideoChoice(it.videoId, it.title, "", it.videoDurationMs / 1_000)
    }

    @Synchronized fun take(trackId: String, picked: String, resolution: OpenCanvasResolution): OpenCanvasTrack? {
        val stream = fresh(trackId)?.takeIf { it.videoId == picked && it.resolution == resolution } ?: return null
        candidate = null
        return stream.onSongClock()
    }
}

/** Settings are part of the question: a cached low-resolution URL cannot answer a higher-resolution request. */
fun canvasSongKey(videoId: String, enabled: Boolean, resolution: String, picked: String? = null): String =
    "song|$videoId|opencanvas=$enabled|resolution=$resolution" + if (enabled && picked != null) "|pick=$picked" else ""
