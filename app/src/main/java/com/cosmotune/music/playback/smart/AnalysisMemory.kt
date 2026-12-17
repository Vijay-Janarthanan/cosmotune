package com.cosmotune.music.playback.smart

/** Access-ordered cache shared by the analyzer thread and both players. No disk or model work under the lock. */
internal class AnalysisMemory<T : Any>(private val capacity: Int, private val onEvict: (String) -> Unit) {
    init {
        require(capacity > 0)
    }

    private val entries = LinkedHashMap<String, T>(capacity, 0.75f, true)

    @Synchronized operator fun get(id: String): T? = entries[id]

    @Synchronized fun containsKey(id: String): Boolean = entries.containsKey(id)

    @Synchronized operator fun set(id: String, value: T) {
        entries[id] = value
        if (entries.size > capacity) {
            val oldest = entries.keys.first()
            entries.remove(oldest)
            onEvict(oldest)
        }
    }

    @Synchronized fun putIfAbsent(id: String, value: T) {
        if (entries[id] == null) this[id] = value
    }

    @Synchronized fun clear() = entries.clear()
}
