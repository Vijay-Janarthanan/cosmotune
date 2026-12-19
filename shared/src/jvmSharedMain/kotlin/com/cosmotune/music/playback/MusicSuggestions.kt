package com.cosmotune.music.playback

import com.cosmotune.music.data.model.PlaybackSourceType
import com.cosmotune.music.data.model.QueueTier
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.isUnresolvedSpotify
import com.cosmotune.music.data.recommendations.DiscoveryPreferences
import com.cosmotune.music.data.recommendations.DiscoveryRegion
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

/**
 * Home loads the new pools asynchronously. Wait for usable tracks from that exact catalogue, keeping the original queue
 * intact when the source is down or everything it offered was already in the queue.
 */
suspend fun refreshedMusicSuggestions(
    region: DiscoveryRegion, queue: List<Song>, current: Int, alreadyOffered: List<Song>,
): Map<Int, Song> {
    if (queue.getOrNull(current)?.isMusicTrack != true ||
        (current + 1 until queue.size).none { queue[it].isMusicSuggestion }) return emptyMap()
    return withContext(Dispatchers.Default) {
        withTimeoutOrNull(15_000) {
            MusicCandidateService.updates.map {
                val candidates = suggestionCandidates(MusicCandidateService.snapshot(region), region.musicLanguage)
                    .filter { MusicBlocks.allows(it) && !LocalPreferenceLearning.lessLikeThis(it) }
                suggestionEdits(queue, current, candidates, alreadyOffered)
            }.first { it.isNotEmpty() }
        }.orEmpty().takeIf {
            val active = DiscoveryPreferences.state.value
            active.country == region.country && active.musicLanguage == region.musicLanguage
        }.orEmpty()
    }
}
