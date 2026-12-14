package com.cosmotune.music.desktop

/** How far into a song is a play, at the most: half of it, or three minutes of a long one. */
private const val PLAYED_AFTER_MS = 180_000L

/** A song back under this much of the way there has started again. */
private const val STARTED_AGAIN_SHARE = 4

/**
 * Says when the song being heard counts as one more play, once for each time it is played: a pause or a small step back is the same
 * play, the song coming round again (later in the queue, on repeat, or started over) is a new one.
 */
internal class DesktopPlayCount {
    private var song: String? = null
    private var counted = false
    private var last = 0L

    /** [songId] is at [positionMs] now. True the once this play of it counts. */
    fun heard(songId: String, positionMs: Long, durationMs: Long): Boolean {
        val enough = if (durationMs > 0L) minOf(durationMs / 2, PLAYED_AFTER_MS) else PLAYED_AFTER_MS
        if (songId != song || positionMs < enough / STARTED_AGAIN_SHARE || last - positionMs >= enough) {
            song = songId
            counted = false
        }
        last = positionMs
        if (counted || positionMs < enough) return false
        counted = true
        return true
    }
}
