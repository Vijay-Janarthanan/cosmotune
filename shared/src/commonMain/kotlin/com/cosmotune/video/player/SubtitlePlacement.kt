package com.cosmotune.video.player

import com.cosmotune.video.downloads.SubtitleFiles
import com.cosmotune.video.downloads.SubtitleFormat
import com.cosmotune.video.downloads.VttCue
import com.cosmotune.video.downloads.VttCues

/**
 * Where a subtitle sits after the viewer drags it, and the second line of a second language. The place is a "lift": how far above
 * its usual place the line has been moved, as a fraction of the picture's height (negative: lower). Dragging up lifts, down lowers.
 */
object SubtitlePlacement {
    const val MIN_LIFT = -0.10f
    const val MAX_LIFT = 0.75f

    /** The lift after the finger moved [dyPx] down (negative: up) over a picture [boxPx] high. */
    fun dragged(lift: Float, dyPx: Float, boxPx: Float): Float =
        if (boxPx <= 0f) lift.coerceIn(MIN_LIFT, MAX_LIFT) else (lift - dyPx / boxPx).coerceIn(MIN_LIFT, MAX_LIFT)

    /** A stored lift made safe (a file written by hand, or by a later version). */
    fun safe(lift: Float): Float = if (lift.isNaN()) 0f else lift.coerceIn(MIN_LIFT, MAX_LIFT)

    /** Whether the line has been moved from its usual place (the "Reset position" row shows then). */
    fun moved(lift: Float): Boolean = kotlin.math.abs(safe(lift)) > 0.004f
}

/** The cues of the second subtitle language, read from a file the app fetched itself, and which one shows at a time. */
object SecondSubtitle {
    /** The cues in [text] (WebVTT, SRT, TTML or YouTube's timed text), empty when it holds none or is a format that is not read. */
    fun parse(text: String, mimeType: String? = null, url: String? = null): List<VttCue> {
        val plain = text.removePrefix("\uFEFF")
        val format = SubtitleFormat.of(mimeType, url, plain)
        return runCatching { VttCues.parse(SubtitleFiles.toVtt(plain, format)) }.getOrDefault(emptyList())
    }

    /** What the second line says at [positionMs] when the first line is [delayMs] late (the same delay moves both); null between cues. */
    fun lineAt(cues: List<VttCue>, positionMs: Long, delayMs: Long = 0): String? {
        if (cues.isEmpty()) return null
        val at = positionMs - delayMs
        var low = 0
        var high = cues.size - 1
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cues[mid].startMs <= at) { found = mid; low = mid + 1 } else high = mid - 1
        }
        // Cues may overlap; look a few back for one still showing.
        var i = found
        while (i >= 0 && i > found - 4) {
            if (at < cues[i].endMs) return cues[i].text
            i--
        }
        return null
    }
}
