package com.cosmotune.music.data.sources

/** Short, process-only handoff from search to the first play. A retry always gets fresh details. */
class RecentSaavnResults<T : Any>(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val entries = LinkedHashMap<String, Pair<Long, T>>()

    @Synchronized fun offer(id: String, result: T) {
        if (id.isBlank()) return
        entries.remove(id)
        entries[id] = now() to result
        if (entries.size > 200) entries.remove(entries.keys.first())
    }

    @Synchronized fun take(id: String): T? {
        val (time, data) = entries.remove(id) ?: return null
        return data.takeIf { now() - time in 0L..120_000L }
    }
}
