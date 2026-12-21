package com.cosmotune.music.playback

import com.cosmotune.music.data.model.PlaybackSourceType
import com.cosmotune.music.data.model.QueueTier
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.isUnresolvedSpotify
import com.cosmotune.music.data.recommendations.DiscoveryPreferences
import com.cosmotune.music.data.recommendations.DiscoveryChange
import com.cosmotune.music.data.recommendations.LocalPreferenceLearning
import com.cosmotune.music.data.recommendations.MusicBlocks
import com.cosmotune.music.data.recommendations.MusicCandidate
import com.cosmotune.music.data.recommendations.MusicCandidateOrigin
import com.cosmotune.music.data.recommendations.MusicCandidateService
import com.cosmotune.music.playback.QueueTimeline.asQueueEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Generated mixes are played as a context, unlike AutoPlay. Album and saved playlist contexts are never suggestions. */
const val HOME_MIX_ID = "discovery:home-mix"

val Song.isMusicTrack: Boolean
    get() = videoId.isNotBlank() && !isUnresolvedSpotify && !videoId.startsWith("podio:") && !videoId.startsWith("read:audio:")

val Song.isMusicSuggestion: Boolean
    get() = fromAutoplay || (queueTier == QueueTier.CONTEXT &&
        playbackSourceType == PlaybackSourceType.HOME && playbackSourceId == HOME_MIX_ID)

/** Same distinction as DiscoveryFeed. Catalogue language metadata wins over a language-specific search match. */
internal fun suggestionCandidates(rows: List<MusicCandidate>, language: String): List<Song> {
    val matches = if (language.isEmpty()) rows else {
        rows.filter { it.language.equals(language, ignoreCase = true) } +
            rows.filter { it.language == null && it.origin == MusicCandidateOrigin.LANGUAGE_CATALOGUE }
    }
    return matches.asSequence().map { it.song }.filter { it.isMusicTrack && !it.isVideo }
        .distinctBy { it.videoId }.take(80).toList()
}

/** Prefer the current discovery catalogue on subsequent station top-ups without issuing a second network request. */
suspend fun preferredMusicSuggestions(): List<Song> {
    val region = DiscoveryPreferences.state.value
    if (region.musicLanguage.isEmpty()) return emptyList()
    return withContext(Dispatchers.Default) {
        suggestionCandidates(MusicCandidateService.snapshot(region), region.musicLanguage)
    }
}

/** Only replace future suggestions for which a fresh recording is ready. Leave every other queue entry in its original slot. */
internal fun suggestionEdits(
    queue: List<Song>, current: Int, candidates: List<Song>, alreadyOffered: List<Song> = emptyList(),
): Map<Int, Song> {
    val playing = queue.getOrNull(current)?.takeIf { it.isMusicTrack } ?: return emptyMap()
    val slots = (current + 1 until queue.size).takeWhile { queue[it].isMusicTrack }.filter { queue[it].isMusicSuggestion }
    if (slots.isEmpty()) return emptyMap()
    val replacements = QueueBuilder.extend(queue + alreadyOffered, candidates, slots.size, playing)
    return slots.zip(replacements).associate { (index, song) ->
        val old = queue[index]
        index to song.copy(
            playbackSource = old.playbackSource, playbackSourceType = old.playbackSourceType,
            playbackSourceId = old.playbackSourceId, radioName = old.radioName, queueEntryId = null,
        ).asQueueEntry(old.queueTier)
    }
}

/** One per player. Match by immutable entry id, never by position or recording id. A skip, removal, manual
 * promotion or a new queue between an edit and Undo therefore wins over the old suggestion. */
class MusicSuggestionEdits {
    private var applied: DiscoveryChange? = null
    private var originals = emptyMap<String, Song>()

    fun remember(change: DiscoveryChange, queue: List<Song>, edits: Map<Int, Song>) {
        applied = change.takeIf { it.undoOf == null }
        originals = if (applied == null) emptyMap() else edits.entries.mapNotNull { (i, song) ->
            song.queueEntryId?.let { it to queue[i] }
        }.toMap()
    }

    suspend fun replacements(
        change: DiscoveryChange, queue: List<Song>, current: Int, alreadyOffered: List<Song>,
    ): Map<Int, Song> {
        if (change.undoOf == null) return refreshedMusicSuggestions(change, queue, current, alreadyOffered)
        if (applied !== change.undoOf || queue.getOrNull(current)?.isMusicTrack != true) return emptyMap()
        return buildMap {
            for (i in current + 1 until queue.size) {
                val row = queue[i]
                if (!row.isMusicTrack) break
                if (!row.isMusicSuggestion) continue
                val original = originals[row.queueEntryId ?: continue] ?: continue
                if (original.queueTier == row.queueTier && MusicBlocks.allows(original) && !LocalPreferenceLearning.lessLikeThis(original)) {
                    put(i, original)
                }
            }
        }
    }
}

/** Wait for usable tracks from this exact catalogue. Keep the queue intact if the source is down. */
private suspend fun refreshedMusicSuggestions(
    change: DiscoveryChange, queue: List<Song>, current: Int, alreadyOffered: List<Song>,
): Map<Int, Song> {
    val region = change.region
    if (queue.getOrNull(current)?.isMusicTrack != true ||
        (current + 1 until queue.size).none { queue[it].isMusicSuggestion }) return emptyMap()
    return withContext(Dispatchers.Default) {
        withTimeoutOrNull(15_000) {
            MusicCandidateService.updates.map {
                val rows = MusicCandidateService.snapshot(region)
                // A country-only change must wait for its new chart or provider pool. A cached
                // local library is always available, even before Home starts its new request.
                val pool = if (region.musicLanguage.isBlank() && change.previous.country != region.country) {
                    rows.filter { it.origin == MusicCandidateOrigin.REGION_CHART || it.origin == MusicCandidateOrigin.PROVIDER }
                } else rows
                val candidates = suggestionCandidates(pool, region.musicLanguage)
                    .filter { MusicBlocks.allows(it) && !LocalPreferenceLearning.lessLikeThis(it) }
                suggestionEdits(queue, current, candidates, alreadyOffered)
            }.first { it.isNotEmpty() }
        }.orEmpty().takeIf {
            val active = DiscoveryPreferences.state.value
            active.country == region.country && active.musicLanguage == region.musicLanguage
        }.orEmpty()
    }
}
