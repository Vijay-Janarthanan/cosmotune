package com.cosmotune.music.playback

import kotlin.math.pow
import kotlin.random.Random

/**
 * Fresh shuffle (Lokal's history-aware shuffle): songs heard lately are still in the shuffle, but they tend to come later, so the
 * same few do not keep turning up first. A weighted random order (each song's key is random^(1 / weight)); a song played within the
 * hour weighs a twentieth, one not played for a week or more weighs as much as one never played.
 */
object FreshShuffle {
    const val REMEMBERED = 500
    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000
    private const val LIGHTEST = 0.05

    fun weight(lastPlayedMs: Long?, nowMs: Long): Double {
        val since = (nowMs - (lastPlayedMs ?: return 1.0)).coerceAtLeast(0)
        return if (since >= WEEK_MS) 1.0 else (since.toDouble() / WEEK_MS).coerceIn(LIGHTEST, 1.0)
    }

    /** Keep every occurrence. A deliberate early skip rests the track for the next few shuffles. */
    fun <T> order(
        items: List<T>,
        random: Random = Random.Default,
        nowMs: Long = System.currentTimeMillis(),
        artist: (T) -> String? = { null },
        previousArtist: String? = null,
        skippedAt: (T) -> Long? = { null },
        lastPlayed: (T) -> Long?,
    ): List<T> {
        val ordered = items.map { it to random.nextDouble().pow(1.0 / weight(lastPlayed(it), nowMs)) }
            .sortedByDescending { it.second }.map { it.first }
        val (resting, available) = ordered.partition { item ->
            skippedAt(item)?.let { nowMs - it in 0 until 30 * 60_000L } == true
        }
        fun arrange(first: List<T>, later: List<T>): List<T> {
            val spaced = spreadArtists(first, previousArtist, artist)
            return spaced + spreadArtists(later, spaced.lastOrNull()?.let(artist) ?: previousArtist, artist)
        }
        val result = arrange(available, resting)
        if (items.size < 2 || result != items) return result
        // A second attempt must preserve both the skip cooldown and artist spacing.
        fun rotate(group: List<T>) = if (group.size < 2) group else group.drop(1) + group.first()
        return arrange(rotate(available), rotate(resting))
    }

    internal fun <T> spreadArtists(items: List<T>, previous: String?, artist: (T) -> String?): List<T> {
        if (items.size < 2) return items
        fun key(name: String?) = name?.substringBefore(',')?.trim()?.lowercase().orEmpty()
        val names = items.map { key(artist(it)) }.toMutableList()
        val distance = (names.asSequence().filter(String::isNotEmpty).distinct().take(4).count() - 1).coerceIn(0, 3)
        if (distance == 0) return items
        val recent = ArrayDeque<String>()
        recent.add(key(previous))
        val result = items.toMutableList()
        for (i in result.indices) {
            // A bounded search keeps a large single-artist playlist linear after sorting.
            val end = minOf(i + 16, result.size)
            val next = (i until end).firstOrNull { names[it].isEmpty() || names[it] !in recent }
                ?: (i until end).firstOrNull { names[it] != recent.last() } ?: i
            if (next != i) {
                java.util.Collections.swap(result, i, next)
                java.util.Collections.swap(names, i, next)
            }
            recent.addLast(names[i])
            if (recent.size > distance) recent.removeFirst()
        }
        return result
    }

    /** [map] with [id] played at [atMs], keeping the newest [REMEMBERED]. */
    fun played(map: Map<String, Long>, id: String, atMs: Long): Map<String, Long> {
        val out = LinkedHashMap(map); out.remove(id); out[id] = atMs
        while (out.size > REMEMBERED) out.remove(out.keys.first())
        return out
    }

    fun encode(map: Map<String, Long>) = map.entries.joinToString("\n") { "${it.key}\t${it.value}" }
    fun decode(raw: String): Map<String, Long> = raw.take(80_000).lineSequence().mapNotNull { line ->
        val (id, at) = line.split('\t').takeIf { it.size == 2 } ?: return@mapNotNull null
        at.toLongOrNull()?.let { id to it }
    }.toList().takeLast(REMEMBERED).toMap(LinkedHashMap())
}
