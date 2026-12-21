package com.cosmotune.watch

import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.WatchKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** A short source label only. Never retain URLs, tokens or a provider response on the shelf. */
internal fun offerLine(prefix: String, names: List<String>): String? {
    val unique = names.map { it.lineSequence().first().trim().take(60) }.filter { it.isNotBlank() }.distinctBy { it.lowercase() }
    val first = unique.firstOrNull() ?: return null
    return "$prefix $first" + if (unique.size > 1) " +${unique.size - 1}" else ""
}

internal class SavedOffers(private val now: () -> Long) {
    private data class Hint(val line: String?, val at: Long)
    private val cache = object : LinkedHashMap<Pair<Long, WatchKey>, Hint>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<Long, WatchKey>, Hint>?) = size > 192
    }
    private val slots = Semaphore(2)

    private fun peek(card: TitleSummary, revision: Long): Hint? = synchronized(cache) {
        card.aliasKeys().mapNotNull { key -> cache[revision to key] }
            .filter { now() - it.at in 0L until (if (it.line == null) 60_000L else 600_000L) }
            .maxByOrNull { it.at }
    }

    suspend fun lookup(card: TitleSummary, revision: Long, list: suspend () -> String?): String? {
        peek(card, revision)?.let { return it.line }
        return slots.withPermit {
            peek(card, revision)?.let { return@withPermit it.line }
            val line = try {
                withTimeoutOrNull(5_000L) { list() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            synchronized(cache) {
                // A real source resolution takes precedence over a slower catalogue response.
                peek(card, revision)?.let { return@synchronized it.line }
                cache[revision to card.key] = Hint(line, now())
                line
            }
        }
    }

    fun record(result: SourcesState, revision: Long) {
        if (result.target is PlayTarget.Live) return
        val key = result.target.key
        val prefix = (result.target as? PlayTarget.EpisodeOf)?.let { "S${it.season} E${it.episode} via" } ?: "Source"
        val line = offerLine(prefix, result.streams.filter { it.isPlayable }.map { it.source.pluginName })
            ?: offerLine("Listed on", result.whereToWatch.map { it.name })
            ?: if (!result.done) return else if (result.errors.isNotEmpty() || result.timedOut.isNotEmpty()) "Check again" else "No sources found"
        synchronized(cache) { cache[revision to (key.seriesKey ?: key)] = Hint(line, now()) }
    }
}
