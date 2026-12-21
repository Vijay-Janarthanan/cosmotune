package com.cosmotune.music.data.recommendations

import com.cosmotune.music.data.YtMusicRepository
import com.cosmotune.music.data.innertube.Innertube
import com.cosmotune.music.data.innertube.InnertubeParser
import com.cosmotune.music.data.model.*
import kotlinx.coroutines.*

/** Independent bounded discovery pools; unavailable network sources never clear useful local results. */
object DiscoveryFeed {
    fun order(shelves: List<HomeShelf>): List<HomeShelf> = shelves.sortedBy {
        when {
            it.sourceId?.startsWith("discovery:language:") == true -> 0
            it.sourceId?.startsWith("discovery:charts:") == true -> 1
            it.sourceId?.startsWith("discovery:mix:") == true -> 2
            it.sourceId?.startsWith("sflx-") == true -> 3
            else -> 4
        }
    }

    fun homeOrder(shelves: List<HomeShelf>, lead: DiscoveryLead): List<HomeShelf> = order(shelves).sortedBy { shelf ->
        val id = shelf.sourceId.orEmpty()
        val first = when (lead) {
            DiscoveryLead.PERSONAL -> id == "discovery:mix:daily_mix" || id == "discovery:mix:rediscover"
            DiscoveryLead.REGIONAL -> id.startsWith("discovery:language:") || id.startsWith("discovery:charts:")
            DiscoveryLead.FOLLOWING -> id == "discovery:mix:followed_releases"
        }
        if (first) 0 else 1
    }

    /** Older caches identify language and chart rows directly, even without a catalogue stamp. */
    internal fun matchesCatalogue(shelf: HomeShelf, region: DiscoveryRegion): Boolean {
        val id = shelf.sourceId.orEmpty()
        return when {
            id.startsWith("discovery:language:") -> region.musicLanguage.isNotBlank() &&
                id.removePrefix("discovery:language:").substringBefore(':') == region.musicLanguage
            id.startsWith("discovery:charts:") -> id.removePrefix("discovery:charts:").substringBefore(':') == region.country
            else -> true
        }
    }

    /** A restored Home may predate the listener's latest catalogue choice. */
    fun homeShelves(cached: List<HomeShelf>, personal: List<HomeShelf>, region: DiscoveryRegion): List<HomeShelf> {
        val replacing = personal.mapNotNull { it.sourceId }.toSet()
        // produceState can still contain the last completed personal result while the new one loads.
        val combined = cached.filterNot { it.sourceId in replacing } + personal
        val kept = combined.filter { matchesCatalogue(it, region) }
        return homeOrder(kept, region.lead)
    }

    suspend fun personalShelves(region: DiscoveryRegion): List<HomeShelf> = withContext(Dispatchers.Default) {
        val all = MusicCandidateService.snapshot(region)
        val context = MusicCandidateService.context()
        val language = if (region.musicLanguage.isBlank()) emptyList() else {
            val verified = all.filter { it.language?.equals(region.musicLanguage, true) == true }
            val search = all.filter { it.language == null && it.origin == MusicCandidateOrigin.LANGUAGE_CATALOGUE }
            listOf(verified to true, search to false).mapNotNull { (pool, confirmed) ->
                val songs = pool.map { it.song }
                val scores = LocalRecommendations.localScores(context.history.firstOrNull() ?: context.library.firstOrNull(), songs)
                val byTrack = songs.indices.associate { songs[it].videoId to scores[it] }
                val selected = MusicDiscoveryRanker.select(pool, context, MusicPlaylistKind.REGION, limit = 30,
                    hidden = LocalPreferenceLearning::lessLikeThis, adjustment = { byTrack[it.videoId] ?: 0f })
                if (selected.isEmpty()) null else HomeShelf(
                    if (confirmed) "Discover ${region.languageLabel}" else "Matches for ${region.languageLabel}",
                    selected.map { row -> val song = row.song; ShelfItem(song.title, song.artist, song.thumbnailUrl, song.videoId, null, song) },
                    subtitle = if (confirmed) "Songs the catalogues list in ${region.languageLabel}" else "Found by searching for ${region.languageLabel} music",
                    sourceId = "discovery:language:${region.musicLanguage}:${if (confirmed) "stated" else "search"}")
            }
        }
        // Quick Play, Deep Cuts and Year Mix come from the listener's own plays; Quick Play starts from the local ranker's order.
        val quick = if (context.history.size < HomeMixes.QUICK_PLAY) emptyList() else
            MusicDiscoveryRanker.select(all, context, MusicPlaylistKind.DAILY_MIX, limit = HomeMixes.MAX_QUICK_QUEUE,
                hidden = LocalPreferenceLearning::lessLikeThis).map { it.song }.filter(MusicBlocks::allows)
        language + MusicCandidateService.shelves(region) + HomeMixes.shelves(quick)
    }

    suspend fun load(region: DiscoveryRegion, publish: (List<HomeShelf>) -> Unit) = coroutineScope {
        personalShelves(region).takeIf { it.isNotEmpty() }?.let(publish)
        launch {
            try {
                val shelves = withTimeoutOrNull(10_000) {
                    Innertube.discoveryChartsPage(region.country, InnertubeParser::parseDiscoveryCharts).take(8).map { shelf ->
                        shelf.copy(title = "${region.countryLabel} charts, ${shelf.title}", sourceId = "discovery:charts:${region.country}")
                    }
                }.orEmpty()
                if (shelves.isNotEmpty()) publish(shelves)
                val direct = shelves.flatMap { it.items }.mapNotNull { it.song }
                val songs = if (direct.isNotEmpty()) direct else shelves.flatMap { it.items }.mapNotNull { it.browseId }.distinct().take(2).map { id -> async {
                    try { withTimeoutOrNull(4_000) { YtMusicRepository.browseSongs(id).getOrThrow().songs.take(30) }.orEmpty() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { emptyList() }
                } }.awaitAll().flatten()
                MusicCandidateService.ingest("charts:${region.country}", region, songs.take(100).mapIndexed { rank, song ->
                    MusicCandidate(song, MusicCandidateOrigin.REGION_CHART, rank, explanation = "${region.countryLabel} music charts; language not supplied")
                })
                personalShelves(region).takeIf { it.isNotEmpty() }?.let(publish)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Cached and independent pools remain usable. */ }
        }
        launch { MusicCandidateService.refresh(region) { personalShelves(region).takeIf { it.isNotEmpty() }?.let(publish) } }
    }
}
