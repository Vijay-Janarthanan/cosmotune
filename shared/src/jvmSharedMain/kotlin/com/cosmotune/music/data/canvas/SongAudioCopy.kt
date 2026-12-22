package com.cosmotune.music.data.canvas

import com.cosmotune.music.data.DebugLog
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.sources.TrackMatcher
import kotlinx.coroutines.CancellationException

/**
 * Which YouTube upload holds the audio a song's video is lined up against. A song of YouTube's is that upload. One from a provider's
 * catalogue or JioSaavn has an id YouTube does not know, so the same recording is looked for there, by the same strict matching that
 * chooses what to play. Everything else (an addon's own row, a file) keeps its id: no search is made on its behalf.
 */
class SongAudioCopy(private val search: suspend (query: String) -> List<Song>) {
    private val found = object : LinkedHashMap<String, String>(REMEMBERED, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>) = size > REMEMBERED
    }

    /** The upload for [trackId] when that takes no search; null when it has not been looked for, or was not found. */
    fun known(trackId: String): String? = if (fromCatalogue(trackId)) synchronized(found) { found[trackId] } else trackId

    /** The upload for [trackId], searched for once per song; null when YouTube has no copy that is surely this recording. */
    suspend fun idFor(trackId: String, title: String, artist: String, album: String?, durationSec: Long): String? {
        known(trackId)?.let { return it }
        if (title.isBlank()) return null
        val target = TrackMatcher.Target(title, artist, durationSec.toInt().takeIf { it > 0 }, album)
        for (query in TrackMatcher.queries(target)) {
            val rows = try {
                search(query)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DebugLog.d("OpenCanvas", "the song's YouTube copy: search failed (${e.javaClass.simpleName})")
                return null
            }
            val copy = TrackMatcher.best(rows, target) ?: continue
            synchronized(found) { found[trackId] = copy.videoId }
            return copy.videoId
        }
        DebugLog.d("OpenCanvas", "the song's YouTube copy: none is surely this recording")
        return null
    }

    private fun fromCatalogue(id: String) = id.startsWith("src:sflx-") || id.startsWith("jiosaavn:")

    private companion object {
        const val REMEMBERED = 200
    }
}
