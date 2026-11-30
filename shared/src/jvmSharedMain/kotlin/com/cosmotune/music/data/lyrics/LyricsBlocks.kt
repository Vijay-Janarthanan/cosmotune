package com.cosmotune.music.data.lyrics

import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * The lyrics a listener said are wrong: which source's copy not to use for which song, kept for good on the device.
 *
 * "Remove these lyrics" deletes what [LyricsStore] kept for the song and blocks the source that gave it, so the next lookup asks
 * everyone else ([LyricsStore.Request.asked] leaves a blocked source out) and never hands the same wrong copy back. Undo lifts the
 * block. The listener's own lyrics ([OwnLyrics]) are not a source that is asked, so removing them just deletes them (and Undo
 * saves them again).
 */
object LyricsBlocks {
    /** The most songs remembered; the oldest block goes first. */
    private const val MAX_SONGS = 2_000

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), ListSerializer(String.serializer()))
    @Volatile private var file: File? = null
    private val blocks = LinkedHashMap<String, Set<LyricsSource>>()
    private var loaded = false
    private val changed = MutableStateFlow(0)

    /** Counts every change, so a screen showing a song's lyrics knows to look them up again. */
    val version: StateFlow<Int> get() = changed.asStateFlow()

    /** Gives the list its file (in the app's own files); called once at start-up. */
    fun configure(file: File) {
        synchronized(blocks) { this.file = file; loaded = false; blocks.clear() }
    }

    /** Forgets everything in memory (tests). */
    internal fun reset(file: File? = null) {
        synchronized(blocks) { this.file = file; loaded = false; blocks.clear() }
    }

    /** The sources not to use for [videoId]. */
    fun blocked(videoId: String): Set<LyricsSource> = synchronized(blocks) {
        load()
        blocks[videoId].orEmpty()
    }

    /** Stops [source]'s copy being used for [videoId], and drops the copy kept for the song. */
    fun block(videoId: String, source: LyricsSource) {
        if (videoId.isBlank() || source.hidden) return
        synchronized(blocks) {
            load()
            val now = blocks.remove(videoId).orEmpty() + source
            blocks[videoId] = now
            while (blocks.size > MAX_SONGS) blocks.remove(blocks.keys.first())
            save()
        }
        LyricsStore.forget(videoId)
        changed.update { it + 1 }
    }

    /** Lets [source]'s copy be used for [videoId] again. */
    fun unblock(videoId: String, source: LyricsSource) {
        synchronized(blocks) {
            load()
            val now = blocks[videoId].orEmpty() - source
            if (now.isEmpty()) blocks.remove(videoId) else blocks[videoId] = now
            save()
        }
        LyricsStore.forget(videoId)
        changed.update { it + 1 }
    }

    /**
     * Removes the lyrics being shown for [videoId]: the listener's own when [source] is [LyricsSource.OWN], otherwise the copy
     * [source] gave. Returns what puts them back (Undo), or null when there was nothing to remove.
     */
    fun removeShown(videoId: String, source: LyricsSource?): (() -> Unit)? {
        if (videoId.isBlank()) return null
        if (source == LyricsSource.OWN) {
            val own = OwnLyrics.saved.value[videoId] ?: return null
            OwnLyrics.remove(videoId)
            return { OwnLyrics.save(own.videoId, own.lines, own.from, own.savedAtMs) }
        }
        val gone = source ?: return null
        if (gone in blocked(videoId)) return null
        block(videoId, gone)
        return { unblock(videoId, gone) }
    }

    private fun load() {
        if (loaded) return
        loaded = true
        val read = runCatching {
            file?.takeIf(File::isFile)?.readText()?.let { json.decodeFromString(serializer, it) }
        }.getOrNull().orEmpty()
        read.forEach { (id, names) ->
            val sources = names.mapNotNull { n -> LyricsSource.entries.firstOrNull { it.name == n } }.filterNot { it.hidden }.toSet()
            if (sources.isNotEmpty()) blocks[id] = sources
        }
    }

    private fun save() {
        val target = file ?: return
        runCatching {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, target.name + ".tmp")
            temp.writeText(json.encodeToString(serializer, blocks.mapValues { (_, v) -> v.map { it.name } }))
            if (!temp.renameTo(target)) { target.delete(); temp.renameTo(target) }
        }
    }
}
