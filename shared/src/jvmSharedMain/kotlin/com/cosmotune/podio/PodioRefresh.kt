package com.cosmotune.podio

import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@kotlinx.serialization.Serializable
data class PodioFeedCheck(val successMs: Long = 0, val failed: Boolean = false)

/**
 * The refresh of followed shows that runs in the background (Android's scheduled work, the desktop while it is open) and from
 * Following: each followed feed is read again, and an episode is new when the show's feed did not have it at the last refresh.
 * A show refreshed for the first time (just followed, or the first refresh ever) reports nothing: it only learns its episodes.
 */
object PodioRefresh {
    /** How many of a show's newest episode ids are remembered between refreshes. */
    const val KNOWN_PER_SHOW = 60

    data class Found(val episode: PodcastEpisode, val show: PodcastShow)

    /** What one refresh found, and what the library should remember for the next. */
    data class Result(val found: List<Found>, val known: Map<String, List<String>>)

    /** The newest episodes of a feed first; those without a readable date keep the feed's order after them. */
    fun newestFirst(episodes: List<PodcastEpisode>): List<PodcastEpisode> =
        episodes.withIndex().sortedWith(compareByDescending<IndexedValue<PodcastEpisode>> { publishedAt(it.value.published) ?: Long.MIN_VALUE }.thenBy { it.index })
            .map { it.value }

    /**
     * Compares [feeds] (a followed show and its episodes, as read now) with [known] (each show's episode ids at the last refresh).
     * Shows that failed to load are simply absent from [feeds] and keep what was known of them.
     */
    fun diff(known: Map<String, List<String>>, feeds: List<Pair<PodcastShow, List<PodcastEpisode>>>): Result {
        val found = ArrayList<Found>()
        val next = known.toMutableMap()
        for ((show, episodes) in feeds) {
            val newest = newestFirst(episodes).take(KNOWN_PER_SHOW)
            val ids = newest.map { it.item().id }
            val before = known[show.id]
            if (before != null) {
                val old = before.toSet()
                newest.filter { it.item().id !in old }.forEach { found += Found(it, show) }
            }
            // What was known stays known (a feed that shows fewer episodes this time must not bring old ones back as new).
            next[show.id] = (ids + before.orEmpty()).distinct().take(KNOWN_PER_SHOW)
        }
        return Result(found, next)
    }

    /**
     * What the page saw (Following's list, a part of each feed) added to what is known, so the background refresh does not
     * announce what the person has already seen. A show the refresh has never read is left for it to learn in full.
     */
    fun learn(known: Map<String, List<String>>, seen: List<Pair<PodcastShow, List<PodcastEpisode>>>): Map<String, List<String>> =
        known + seen.filter { (show, _) -> show.id in known }.associate { (show, episodes) ->
            show.id to (newestFirst(episodes).map { it.item().id } + known.getValue(show.id)).distinct().take(KNOWN_PER_SHOW)
        }

    // Inbox and background checks together never use more than four connections.
    private val permits = Semaphore(4)

    fun rotation(shows: List<PodcastShow>, cursor: String?, count: Int): List<PodcastShow> {
        val start = shows.indexOfFirst { it.id == cursor }.coerceAtLeast(0)
        return List(minOf(shows.size, count)) { shows[(start + it) % shows.size] }
    }

    /** The cursor is the next show id, so inserting a new subscription does not reset the rotation. */
    suspend fun refreshBatch(library: PodioLibrary, catalogue: PodioCatalogue, shows: List<PodcastShow>, inbox: Boolean,
        nowMs: Long = System.currentTimeMillis()): List<Found> = withContext(Dispatchers.IO) {
        if (shows.isEmpty()) return@withContext emptyList()
        val saved = library.state.value
        val batch = rotation(shows, if (inbox) saved.inboxCursor else saved.backgroundCursor, if (inbox) 40 else 60)
        val next = shows[(shows.indexOf(batch.last()) + 1) % shows.size].id
        val fetched = coroutineScope {
            batch.map { show -> async { permits.withPermit {
                try {
                    val feed = catalogue.feed(show.feed)
                    val episodes = newestFirst(feed.episodes).take(KNOWN_PER_SHOW).map {
                        if (it.artwork.isEmpty()) it.copy(artwork = feed.show.artwork) else it
                    }
                    library.saveFeed(show, episodes)
                    show to episodes
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
            } } }.awaitAll()
        }
        val feeds = fetched.filterNotNull()
        var found = emptyList<Found>()
        library.update { old ->
            val checks = old.feedChecks.toMutableMap()
            batch.forEachIndexed { index, show ->
                checks[show.id] = if (fetched[index] == null) PodioFeedCheck(old.feedChecks[show.id]?.successMs ?: 0, failed = true)
                    else PodioFeedCheck(nowMs)
            }
            val result = if (inbox) Result(emptyList(), learn(old.knownEpisodes, feeds.map { (show, episodes) ->
                show to episodes.take(old.showSettings[show.id]?.inboxEpisodes ?: old.inboxEpisodesPerShow)
            })) else diff(old.knownEpisodes, feeds.filter { pair -> old.shows.any { it.id == pair.first.id } })
            found = result.found
            old.copy(knownEpisodes = result.known, feedChecks = checks,
                inboxCursor = if (inbox) next else old.inboxCursor,
                backgroundCursor = if (!inbox) next else old.backgroundCursor,
                lastRefreshMs = if (feeds.isEmpty()) old.lastRefreshMs else nowMs)
        }
        // The worker retries an outage. No ids were learned, so recovery produces exactly one alert.
        if (feeds.isEmpty()) throw java.io.IOException("Every followed show failed")
        found.sortedByDescending { publishedAt(it.episode.published) ?: Long.MIN_VALUE }
    }

    suspend fun run(library: PodioLibrary, catalogue: PodioCatalogue, nowMs: Long = System.currentTimeMillis(), force: Boolean = false): List<Found> {
        val saved = library.state.value
        if (saved.shows.isEmpty() || !force && !saved.refreshInBackground) return emptyList()
        return refreshBatch(library, catalogue, saved.shows, inbox = false, nowMs = nowMs)
    }

    /** "3 new episodes" and the lines under it ("Show · Episode"), for the notification. */
    fun notificationText(found: List<Found>): Pair<String, List<String>> {
        val title = if (found.size == 1) "1 new episode" else "${found.size} new episodes"
        val lines = found.take(5).map { "${it.show.title.ifBlank { "Podcast" }}: ${it.episode.title}" }
        return title to lines
    }

    internal fun publishedAt(published: String): Long? {
        val text = published.trim().takeIf(String::isNotEmpty) ?: return null
        val instant = runCatching { ZonedDateTime.parse(text, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull()
            ?: runCatching { ZonedDateTime.parse(text.replace(Regex("\\s+[A-Z]{3,4}$"), " +0000"), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()
            ?: runCatching { LocalDate.parse(text.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant() }.getOrNull()
        return instant?.toEpochMilli()
    }
}
