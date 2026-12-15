package com.cosmotune.providers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The ISRC of the song being matched, found once and shared by every catalogue that can only be asked by it.
 *
 * From some regions a catalogue refuses every search (Amazon Music answers "Service error"; Deezer's search gives empty pages
 * from countries it is closed in) while it still finds one recording by its ISRC. The ISRC comes from a catalogue whose
 * search does work there and whose row already passed the strict match, so the lookup names exactly that recording.
 * Several catalogues ask for the same song at once: the first one looks, the rest wait for its answer, and a song with no code
 * is not looked for again for [missMs].
 */
class RecordingCodes(private val missMs: Long = 10 * 60_000L, private val now: () -> Long = System::currentTimeMillis) {
    private class Known(val isrc: String?, val at: Long)

    private val lock = Mutex()
    private val known = object : LinkedHashMap<String, Known>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Known>) = size > 500
    }
    private val looking = HashMap<String, CompletableDeferred<String?>>()

    /** Records an ISRC a matched row carried, so nobody has to look for it. */
    suspend fun remember(key: String, isrc: String?) {
        val code = com.cosmotune.music.data.sources.TrackMatcher.normalizeIsrc(isrc) ?: return
        lock.withLock { known[key] = Known(code, now()) }
    }

    /** [key]'s ISRC: known, being looked for by another caller, or looked for now by [find]. */
    suspend fun isrcFor(key: String, find: suspend () -> String?): String? {
        val (mine, waiting) = lock.withLock {
            known[key]?.let { hit ->
                if (hit.isrc != null || now() - hit.at < missMs) return hit.isrc
                known.remove(key)
            }
            looking[key]?.let { return@withLock null to it }
            CompletableDeferred<String?>().also { looking[key] = it } to null
        }
        if (waiting != null) return try { waiting.await() } catch (cancelled: CancellationException) {
            // The one looking was stopped, not this caller: look again.
            if (mine == null && waiting.isCancelled) isrcFor(key, find) else throw cancelled
        }
        val ticket = requireNotNull(mine)
        return try {
            val found = com.cosmotune.music.data.sources.TrackMatcher.normalizeIsrc(find())
            lock.withLock { known[key] = Known(found, now()); looking.remove(key) }
            ticket.complete(found)
            found
        } catch (failure: Throwable) {
            lock.withLock { looking.remove(key) }
            ticket.cancel(CancellationException("The ISRC lookup stopped", failure))
            throw failure
        }
    }

    companion object {
        /** The one every source shares. */
        val shared = RecordingCodes()

        /** One song's key: its title, its lead credit and its length to the nearest five seconds. */
        fun key(title: String, artist: String, durationSec: Int?): String =
            listOf(title.trim().lowercase(), artist.substringBefore(',').trim().lowercase(), ((durationSec ?: 0) / 5).toString()).joinToString("|")
    }
}
