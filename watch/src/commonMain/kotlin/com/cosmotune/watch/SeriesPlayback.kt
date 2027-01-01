package com.cosmotune.watch

import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.Season
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProgress

/** Date-only metadata is a local calendar day. Only a timestamp with a zone identifies an instant. */
val Episode.premiereMs: Long? get() = airDate?.takeIf { it.length > 10 }?.let {
    runCatching { kotlin.time.Instant.parse(it).toEpochMilliseconds() }.getOrNull()
}

internal expect fun localPremiere(epochMs: Long): String
val Episode.localAirDate: String? get() = premiereMs?.let(::localPremiere) ?: airDate?.take(10)

fun Episode.isReleased(today: String, nowMs: Long = kotlin.time.Clock.System.now().toEpochMilliseconds()): Boolean {
    premiereMs?.let { return nowMs >= it }
    val date = airDate?.take(10) ?: return true
    return date.length != 10 || date[4] != '-' || date[7] != '-' || date <= today
}

/** A completed episode leaves Continue, but its series can still have an upcoming or playable successor. */
suspend fun WatchRepository.followedSeries(): List<TitleSummary> = mergeWatchTitles(
    (continueWatching.value.map { it.summary } + myList.value.map { it.summary } +
        history().mapNotNull { it.summary }).filter { it.type == TitleType.SERIES }
).take(40)

/**
 * One decision for details, Home and the player. [after] is the episode currently playing. When supplied,
 * never return a replay, a future episode or an episode before it. Fetch only the seasons needed to decide.
 * Progress must belong to this series. Its series key can be any of the title's confirmed aliases.
 */
internal suspend fun resolveSeriesPlayback(
    seasons: List<Season>,
    progress: Collection<WatchProgress>,
    today: String,
    after: WatchKey? = null,
    nowMs: Long = kotlin.time.Clock.System.now().toEpochMilliseconds(),
    episodes: suspend (Int) -> List<Episode>,
): NextUp? {
    if (after != null && ((after.season ?: 0) <= 0 || after.episode == null)) return null
    val marks = progress.filter { (it.key.season ?: 0) > 0 && it.key.episode != null }
        .sortedBy { it.updatedAtMs }.associateBy { it.key.season to it.key.episode }
    val latest = marks.values.maxByOrNull { it.updatedAtMs }
    val anchor = after ?: latest?.key
    val firstSeason = anchor?.season ?: 1
    val numbered = seasons.map { it.number }.filter { it > 0 }.distinct().sorted()
    val order = if (numbered.isEmpty() && seasons.isEmpty()) listOf(firstSeason) else numbered
    if (order.isEmpty()) return null
    var future: Episode? = null
    var replay: Episode? = null
    for (season in order.filter { it >= firstSeason }) {
        val listed = episodes(season).filter { it.season == season }.sortedBy { it.number }
        if (listed.isEmpty() && seasons.any { it.number == season && it.episodeCount > 0 }) return null
        for (episode in listed) {
            val released = episode.isReleased(today, nowMs)
            if (released && replay == null) replay = episode
            if (anchor != null && season == firstSeason) {
                val position = episode.number.compareTo(anchor.episode ?: 0)
                if (position < 0 || position == 0 && (after != null || latest?.completed == true)) continue
            }
            val mark = marks[season to episode.number]
            if (mark?.completed == true) continue
            if (released) return NextUp(episode, mark, resume = (mark?.positionMs ?: 0L) > 0)
            if (future == null) future = episode
        }
    }
    if (after != null) return null
    future?.let { return NextUp(it, null, resume = false, upcoming = true) }
    if (latest == null) return null
    for (season in order.takeWhile { it < firstSeason }) {
        val first = episodes(season).filter { it.season == season && it.isReleased(today, nowMs) }.minByOrNull { it.number }
        if (first != null) { replay = first; break }
    }
    return replay?.let { NextUp(it, null, resume = false, watchAgain = true) }
}
