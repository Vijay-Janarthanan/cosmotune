package com.cosmotune.video.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.cosmotune.video.account.AccountState
import com.cosmotune.video.design.VideoMetrics
import com.cosmotune.video.downloads.DownloadState
import com.cosmotune.video.downloads.readLocalBundle
import com.cosmotune.video.graph.LocalVideoGraph
import com.cosmotune.video.feed.FeedChannelGroup
import com.cosmotune.video.feed.FeedGroups
import com.cosmotune.video.home.HomePlanner
import com.cosmotune.video.library.HistoryEntry
import com.cosmotune.video.model.Chapter
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.player.ScrubberGeometry
import com.cosmotune.video.select.ShortsFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A single allocation pass prevents collisions between shelves, including uploads with
 * a different title or thumbnail in the library and subscription feed. */
internal data class HomeSections(
    val hero: VideoItem?,
    val continuing: List<VideoItem>,
    val subscriptions: List<VideoItem>,
    val saved: List<VideoItem>,
    val shorts: List<VideoItem>,
    val more: List<VideoItem>,
)

internal fun homeSections(
    stream: List<VideoItem>,
    history: List<HistoryEntry> = emptyList(),
    resume: Boolean = true,
    subscriptions: List<VideoItem> = emptyList(),
    group: FeedChannelGroup? = null,
    watchLater: List<VideoItem> = emptyList(),
    shorts: List<VideoItem> = emptyList(),
): HomeSections {
    val shown = HashSet<String>()
    val shortIds = shorts.mapTo(HashSet()) { it.id }
    fun regular(item: VideoItem) = item.id.isNotBlank() && item.id !in shortIds && !ShortsFilter.isShort(item)
    fun video(item: VideoItem) = regular(item) && !item.isPlaylistCard
    val byId = stream.associateBy { it.id }
    val recent = if (!resume) emptyList() else history.asSequence()
        .sortedByDescending { it.lastWatchedMs }.distinctBy { it.item.id }
        .filter { video(it.item) && !it.item.isLive && !it.item.isUpcoming }
        .filter { entry -> featuredProgress(byId[entry.item.id] ?: entry.item, entry) != null }
        .toList()
    // A saved entry can stand alone even when the network failed. Prefer updated metadata
    // if this video is also present in the current stream.
    val unfinished = recent.firstOrNull()?.item?.let { byId[it.id] ?: it }
    val hero = unfinished ?: stream.firstOrNull(::video)
    if (hero != null) shown += hero.id
    val continuing = HomePlanner.continueWatching(recent.filter { it.item.id !in shown })
        .map { it.item }.also { items -> items.forEach { shown += it.id } }
    // Claim saves before subscriptions so the bookmark always has a home, even with a single channel.
    val saved = watchLater.asSequence().filter(::video).filter { shown.add(it.id) }.take(12).toList()
    val uploads = HomePlanner.subscriptionsShelf(FeedGroups.itemsOf(subscriptions, group)
        .filter { video(it) && it.id !in shown })
    uploads.forEach { shown += it.id }
    val clips = shorts.filter { it.id.isNotBlank() && ShortsFilter.isShort(it) && shown.add(it.id) }
    return HomeSections(hero, continuing, uploads, saved, clips, stream.filter { regular(it) && shown.add(it.id) })
}

internal data class FeaturedProgress(val positionMs: Long, val durationMs: Long, val chapter: String? = null) {
    val fraction: Float get() = ScrubberGeometry.fraction(positionMs, durationMs)
    val secondsLeft: Long get() = (durationMs - positionMs - 1) / 1_000 + 1

    fun chapterAtPosition(chapters: List<Chapter>): String? =
        chapters.getOrNull(ScrubberGeometry.chapterIndexAt(chapters, positionMs))
            ?.takeIf { it.startMs >= 0 }?.title?.trim()?.takeIf { it.isNotEmpty() }
}

/** The player resumes even before the 10% cutoff for appearing on the Continue watching shelf. */
internal fun featuredProgress(item: VideoItem, history: List<HistoryEntry>, resume: Boolean): FeaturedProgress? {
    if (!resume) return null
    val entry = history.asSequence().filter { it.item.id == item.id }.maxByOrNull { it.lastWatchedMs } ?: return null
    return featuredProgress(item, entry)
}

private fun featuredProgress(item: VideoItem, entry: HistoryEntry): FeaturedProgress? {
    if (item.isLive || item.isUpcoming || item.isPlaylistCard || ShortsFilter.isShort(item)) return null
    val seconds = entry.item.durationSec?.takeIf { it > 0 } ?: item.durationSec
    val duration = entry.durationMs.takeIf { it > 0 } ?: seconds?.takeIf { it in 1L..Long.MAX_VALUE / 1_000 }?.times(1_000) ?: return null
    if (entry.positionMs <= 0 || entry.positionMs >= duration * VideoMetrics.WATCHED_DONE.toDouble()) return null
    return FeaturedProgress(entry.positionMs, duration)
}

/** Show saved time immediately. A chapter can come from playback, a related lookup or a download, never a new watch request. */
@Composable
internal fun rememberFeaturedProgress(
    item: VideoItem,
    history: List<HistoryEntry>,
    resume: Boolean,
    relatedLoaded: Boolean,
    downloaded: Boolean,
    regionKey: String,
    account: AccountState,
): FeaturedProgress? {
    val progress = remember(item, history, resume) { featuredProgress(item, history, resume) } ?: return null
    val graph = LocalVideoGraph.current
    val playback = graph.playback.state.collectAsState()
    val loaded by remember(playback, item.id) {
        derivedStateOf { playback.value.details?.takeIf { it.item.id == item.id }?.chapters?.takeIf { it.isNotEmpty() } }
    }
    var chapters by remember(graph, item.id, regionKey, account, downloaded) { mutableStateOf(emptyList<Chapter>()) }
    LaunchedEffect(graph, item.id, regionKey, account, relatedLoaded, downloaded, loaded) {
        if (loaded != null) return@LaunchedEffect
        val cached = graph.source.cachedChapters(item.id).orEmpty()
        chapters = if (cached.isNotEmpty() || !downloaded) cached else withContext(Dispatchers.IO) {
            graph.downloads.downloads.value.firstOrNull { it.item.id == item.id && it.state is DownloadState.Done }
                ?.readLocalBundle()?.chapters.orEmpty()
        }
    }
    return progress.copy(chapter = progress.chapterAtPosition(loaded ?: chapters))
}
