package com.cosmotune.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import com.cosmotune.browse.BrowseSplit
import com.cosmotune.music.data.YtMusicRepository
import com.cosmotune.music.data.model.BrowseType
import com.cosmotune.music.data.model.MoodGenreSection
import com.cosmotune.music.data.model.SearchFilter
import com.cosmotune.music.data.model.SearchResult
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.data.model.UiState
import com.cosmotune.music.data.recommendations.DiscoveryRegion
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/** Publishes a small mood shelf independently of the account Home feed. */
@Composable
fun rememberMoodMixes(explore: UiState<List<MoodGenreSection>>?, region: DiscoveryRegion): List<ShelfItem> {
    val moods = remember(explore) {
        (explore as? UiState.Success)?.let { BrowseSplit.moods(it.data).take(3) }.orEmpty()
            .map { it.copy(thumbnailUrl = null, stripeColor = null) }
    }
    val mixes by produceState<List<ShelfItem>>(emptyList(), moods, region.musicLanguage) {
        value = emptyList()
        value = coroutineScope {
            moods.map { mood -> async {
                val language = region.languageLabel.takeIf { region.musicLanguage.isNotBlank() }
                val local = language?.let { label ->
                    withTimeoutOrNull(4_000L) {
                        YtMusicRepository.search("$label ${mood.title} music", SearchFilter.PLAYLISTS).getOrNull()
                            ?.filterIsInstance<SearchResult.Browse>()?.firstOrNull { it.item.type == BrowseType.PLAYLIST }?.item
                    }?.let { ShelfItem(it.title, mood.title, it.thumbnailUrl, null, it.browseId) }
                }
                local ?: withTimeoutOrNull(5_000L) {
                    YtMusicRepository.moodGenreShelves(mood.browseId, mood.params).getOrNull()?.asSequence()
                        ?.flatMap { it.items.asSequence() }
                        ?.firstOrNull { it.browseId?.startsWith("VL") == true && it.videoId == null }
                        ?.copy(subtitle = mood.title)
                }
            } }.awaitAll().filterNotNull().distinctBy { it.browseId }
        }
    }
    return mixes
}
