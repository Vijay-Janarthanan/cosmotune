package com.cosmotune.music.desktop

import com.cosmotune.music.data.model.QueueTier
import com.cosmotune.music.data.model.SearchFilter
import com.cosmotune.music.data.model.SearchResult
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.recommendations.LocalPreferenceLearning
import com.cosmotune.music.data.recommendations.MusicBlocks
import com.cosmotune.music.playback.AutoplayStation

/** Most Autoplay-suggested tracks kept queued ahead of the current one at once. */
const val MAX_QUEUED_AUTOPLAY = 10

/** The station that keeps playing when the queue runs out. */
internal object DesktopAutoplay {

    /** The same deterministic party supplier election used by the phone. */
    fun supplierId(party: DesktopListenTogether.State): String? {
        if (!party.inParty) return null
        val host = party.members.firstOrNull { it.isHost && it.connected }?.memberId
        if (party.hostOnlyControl) return host
        return host ?: party.members.asSequence()
            .filter { it.connected }
            .minByOrNull { it.memberId }
            ?.memberId
    }

    fun enabled(party: DesktopListenTogether.State, localPreference: Boolean): Boolean =
        if (party.inParty) party.playback.autoplayEnabled else localPreference

    /** Same re-arm rule as the phone when a queue edit exposes the current track as the tail. */
    fun queueNeedsRefresh(
        enabled: Boolean,
        repeatAll: Boolean,
        currentIndex: Int,
        itemCount: Int,
        loadInProgress: Boolean,
    ): Boolean = enabled &&
        !repeatAll &&
        !loadInProgress &&
        currentIndex >= 0 &&
        currentIndex == itemCount - 1

    /** The YouTube id to seed a station on. */
    suspend fun youtubeSeedFor(song: Song): String? {
        if (DesktopMusicSources.hasYouTubeOriginal(song)) return song.videoId
        val query = DesktopTrackMatcher.queries(song).firstOrNull() ?: return null
        // YouTube specifically, not the configured sources.
        return DesktopSearchClient.search(query, SearchFilter.SONGS)
            .getOrNull()
            ?.mapNotNull { result ->
                when (result) {
                    is SearchResult.Track -> result.song
                    is SearchResult.TopTrack -> result.song
                    is SearchResult.Browse -> null
                }
            }
            ?.let { DesktopTrackMatcher.best(it, song) }
            ?.videoId
    }

    /** The desktop's station; see [AutoplayStation]. */
    private val station = AutoplayStation(
        fetch = { song ->
            val seed = youtubeSeedFor(song)
            if (seed == null) {
                DesktopTrackLog.log("autoplay: no YouTube match to seed a station on for '${song.title}'")
                Result.success(emptyList())
            } else {
                DesktopSearchClient.radio(seed, song).onSuccess {
                    DesktopTrackLog.log("autoplay: station for '${song.title}' offered ${it.size} tracks")
                }
            }
        },
        allowed = { !LocalPreferenceLearning.lessLikeThis(it) && MusicBlocks.allows(it) },
        memory = { com.cosmotune.music.playback.AutoplayMemory.shared },
    )

    /**
     * One batch of station tracks to append after [existing]. [seedSong] is the song playing, at [index] in [queue]; the station
     * is the one of the last song the listener chose there.
     */
    suspend fun tracksFor(
        existing: List<Song>,
        seedSong: Song,
        limit: Int = MAX_QUEUED_AUTOPLAY,
        queue: List<Song> = listOf(seedSong.copy(queueTier = QueueTier.CONTEXT)),
        index: Int = 0,
        preferLanguage: Boolean = false,
    ): Result<List<Song>> {
        val preferred = if (preferLanguage) com.cosmotune.music.playback.preferredMusicSuggestions() else emptyList()
        val extra = station.next(queue, index, existing, limit, preferred).getOrElse { return Result.failure(it) }
        if (extra.isEmpty()) return Result.success(emptyList())
        return Result.success(extra.map { it.copy(queueTier = QueueTier.AUTOPLAY, radioName = seedSong.radioName) })
    }
}
