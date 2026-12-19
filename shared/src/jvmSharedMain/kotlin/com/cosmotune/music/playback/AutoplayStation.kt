package com.cosmotune.music.playback

import com.cosmotune.music.data.model.Song
import java.util.LinkedHashMap
import kotlinx.coroutines.CancellationException

/**
 * AutoPlay's station, kept on the song the listener chose.
 *
 * AutoPlay tops its queue up by a song at every track change. Asking for a fresh station from whatever plays then is a walk: each
 * suggestion picks the next one, and twenty songs on the queue had little to do with the song it began with. So the station is
 * [anchor]ed on the last song the listener chose, kept for the top-ups that follow, and only when it is used up does it carry on
 * from the song playing.
 *
 * [fetch] answers a song's station; [allowed] is asked again at every top-up, since a kept station may hold a song turned down since.
 */
class AutoplayStation(
    private val fetch: suspend (Song) -> Result<List<Song>>,
    private val allowed: (Song) -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
    private val memory: () -> AutoplayMemory? = { null },
) {
    private class Kept(val songs: List<Song>, val atMs: Long)
    private val kept = object : LinkedHashMap<String, Kept>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Kept>?) = size > KEPT_STATIONS
    }

    /** Up to [limit] songs to queue after [queue], whose song at [index] plays; nothing that is in [existing] already. */
    suspend fun next(queue: List<Song>, index: Int, existing: List<Song>, limit: Int, preferred: List<Song> = emptyList()): Result<List<Song>> {
        val chosen = anchor(queue, index) ?: return Result.success(emptyList())
        val playing = queue.getOrNull(index) ?: chosen
        val remembered = memory()
        remembered?.played(playing)
        // What AutoPlay queued last counts towards an artist's share, or one song at a time would never reach the limit.
        val recent = queue.takeLast(QueueBuilder.ARTIST_WINDOW - 1).filter { it.fromAutoplay }
        val out = mutableListOf<Song>()
        if (preferred.isNotEmpty()) {
            val fitting = preferred.filter(allowed)
            out += QueueBuilder.extend(existing, remembered?.order(fitting) ?: fitting, limit, chosen, recent)
        }
        var failure: Throwable? = null
        var answered = out.isNotEmpty()
        for (seed in listOf(chosen, playing).distinctBy { it.videoId }) {
            if (out.size >= limit) break
            val songs = station(seed).getOrElse { failure = it; null } ?: continue
            answered = true
            val fitting = songs.filter(allowed)
            out += QueueBuilder.extend(existing + out, remembered?.order(fitting) ?: fitting, limit - out.size, seed, recent + out)
        }
        remembered?.offered(out)
        return if (answered) Result.success(out) else Result.failure(failure ?: IllegalStateException("No station"))
    }

    private suspend fun station(seed: Song): Result<List<Song>> {
        synchronized(kept) { kept[seed.videoId] }?.takeIf { now() - it.atMs < KEEP_MS }?.let { return Result.success(it.songs) }
        val answer = try { fetch(seed) } catch (cancelled: CancellationException) { throw cancelled } catch (error: Exception) { Result.failure(error) }
        answer.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        answer.getOrNull()?.takeIf { it.isNotEmpty() }?.let { synchronized(kept) { kept[seed.videoId] = Kept(it, now()) } }
        return answer
    }

    companion object {
        private const val KEPT_STATIONS = 4
        private const val KEEP_MS = 6 * 60 * 60_000L

        /** The last song at or before [index] that AutoPlay did not queue: what the listener chose; the song itself when none is left. */
        fun anchor(queue: List<Song>, index: Int): Song? {
            val at = index.coerceAtMost(queue.lastIndex)
            return (at downTo 0).firstOrNull { !queue[it].fromAutoplay }?.let(queue::get) ?: queue.getOrNull(at)
        }
    }
}
