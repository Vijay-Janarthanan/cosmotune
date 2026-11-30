package com.cosmotune.music.data.watchnext

import com.cosmotune.watch.ContinueItem
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * What the Android TV home screen's "Play next" row should show for Watch's Continue watching: which titles, in which order, and
 * what changed since the row was last written. Plain data, no Android classes, so the decisions are tested on the JVM; the
 * provider calls live in [TvWatchNext].
 */
internal object WatchNextPlan {
    /** The row is short on purpose: the launcher shows a handful, and old half-watched things are not worth a slot. */
    const val MAX_ENTRIES = 8

    /** Under this a film was only opened, not watched; the row is for things worth coming back to. */
    const val MIN_POSITION_MS = 60_000L

    /** One card on the home screen. [id] is the Watch key of what resumes (the episode's, for a series). */
    data class Entry(
        val id: String,
        val title: String,
        val description: String?,
        val imageUrl: String?,
        val durationMs: Long,
        val positionMs: Long,
        val episode: Boolean,
        val season: Int?,
        val episodeNumber: Int?,
        val link: String,
    )

    /** What is already published: the system's row id for each of our [Entry.id]s, with what it shows. */
    data class Published(val rowId: Long, val positionMs: Long, val durationMs: Long, val title: String, val link: String)

    data class Change(val add: List<Entry>, val update: List<Pair<Long, Entry>>, val remove: List<Long>) {
        val isEmpty: Boolean get() = add.isEmpty() && update.isEmpty() && remove.isEmpty()
    }

    /** Newest first, finished and barely started ones left out, at most [MAX_ENTRIES]. */
    fun entries(items: List<ContinueItem>): List<Entry> = items
        .asSequence()
        .filter { !it.progress.completed && it.progress.durationMs > 0 && it.progress.positionMs >= MIN_POSITION_MS }
        .sortedByDescending { it.progress.updatedAtMs }
        .distinctBy { it.key.value }
        .take(MAX_ENTRIES)
        .map { item ->
            val ep = item.episode
            Entry(
                id = item.key.value,
                title = item.summary.name,
                description = if (ep != null) "S${ep.season} E${ep.number} · ${ep.name}" else item.summary.year?.toString(),
                imageUrl = ep?.stillUrl ?: item.summary.backdropUrl ?: item.summary.posterUrl,
                durationMs = item.progress.durationMs,
                positionMs = item.progress.positionMs,
                episode = ep != null,
                season = ep?.season,
                episodeNumber = ep?.number,
                link = resumeLink(item.key.value),
            )
        }
        .toList()

    /**
     * Turns what is published into what should be: a card is rewritten when its position moved by half a minute or more (the
     * launcher redraws the bar on every write), or when its length, title or link changed; cards no longer wanted are removed.
     */
    fun diff(wanted: List<Entry>, published: Map<String, Published>): Change {
        val add = ArrayList<Entry>()
        val update = ArrayList<Pair<Long, Entry>>()
        for (e in wanted) {
            val have = published[e.id]
            when {
                have == null -> add += e
                kotlin.math.abs(have.positionMs - e.positionMs) >= 30_000 || have.durationMs != e.durationMs || have.title != e.title || have.link != e.link ->
                    update += have.rowId to e
            }
        }
        val keep = wanted.map { it.id }.toSet()
        val remove = published.filterKeys { it !in keep }.values.map { it.rowId }
        return Change(add, update, remove)
    }

    // ---- the link a card opens ------------------------------------------------------------------------------------------------

    private const val PREFIX = "cosmotune://watch/resume?key="

    /** The address a card carries; [resumeKey] reads it back. */
    fun resumeLink(key: String): String = PREFIX + URLEncoder.encode(key, "UTF-8")

    /** The Watch key a `cosmotune://watch/resume?key=...` link names, or null for any other link. */
    fun resumeKey(link: String?): String? {
        val l = link?.trim() ?: return null
        if (!l.startsWith(PREFIX)) return null
        val raw = l.removePrefix(PREFIX).substringBefore('&').substringBefore('#')
        return runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrNull()?.takeIf { it.isNotBlank() && it.length <= 512 }
    }
}
