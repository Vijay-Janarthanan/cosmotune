package com.cosmotune.providers

import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.sources.SourceTrackKeys
import com.cosmotune.music.data.sources.TrackMatcher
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
        val waiting = lock.withLock {
            known[key] = Known(code, now())
            looking[key]
        }
        waiting?.complete(code)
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
            val resolved = lock.withLock {
                looking.remove(key)
                // A simultaneous strict match can supply a code while this search is still waiting.
                known[key]?.isrc ?: found.also { known[key] = Known(it, now()) }
            }
            ticket.complete(resolved)
            resolved
        } catch (failure: Throwable) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                lock.withLock { looking.remove(key) }
                ticket.cancel(CancellationException("The ISRC lookup stopped", failure))
            }
            throw failure
        }
    }

    companion object {
        /** The one every source shares. */
        val shared = RecordingCodes()

        /** A previously opened release can still identify a track when a provider's
         * text search is empty. Never transfer an ID between providers or editions. */
        internal fun fromCatalogue(provider: String, target: TrackMatcher.Target, songs: List<Song>): String? {
            val album = target.album?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val title = target.title.trim()
            val artist = target.artist.trim()
            if (target.isVideo || title.isEmpty() || artist.isEmpty() || (target.durationSec ?: 0) <= 0) return null
            return songs.asSequence().filter { row ->
                !row.isVideo && row.recordingIsrc != null &&
                    row.title.trim().equals(title, ignoreCase = true) &&
                    row.artist.trim().equals(artist, ignoreCase = true) &&
                    row.albumName?.trim().equals(album, ignoreCase = true) &&
                    SourceTrackKeys.parse(row.videoId)?.first == "sflx-$provider" &&
                    TrackMatcher.withinSeconds(row, target, 1) && TrackMatcher.score(row, target) != null
            }.mapNotNull { TrackMatcher.normalizeIsrc(it.recordingIsrc) }.distinct().singleOrNull()
        }

        /** A shared film title and composer can describe several different recordings. */
        fun key(title: String, artist: String, durationSec: Int?, album: String? = null): String =
            listOf(title, artist, album.orEmpty(), durationSec?.toString().orEmpty()).joinToString("") {
                val value = it.trim().lowercase()
                "${value.length}:$value"
            }
    }
}
