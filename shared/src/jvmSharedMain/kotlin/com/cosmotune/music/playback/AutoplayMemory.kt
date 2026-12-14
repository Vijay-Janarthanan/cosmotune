package com.cosmotune.music.playback

import com.cosmotune.music.data.model.Song
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * What AutoPlay queued and what was played lately, kept between runs, so the same song does not bring the same list every day.
 *
 * It only changes the order within one station: songs not offered lately come first, then the ones offered longest ago, and those
 * heard last come at the end. Nothing is dropped, so a short station still fills the queue. The idea is Metrolist's and LastWave
 * Native's (both GPL-3.0).
 */
class AutoplayMemory(private val file: File? = null) {
    private val offered = LinkedHashMap<String, String>()
    private val played = LinkedHashMap<String, String>()

    init {
        runCatching {
            file?.takeIf { it.isFile && it.length() < MAX_BYTES }?.forEachLine { line ->
                val parts = line.split('\t')
                if (parts.size == 3) (if (parts[0] == PLAYED) played else offered)[parts[1]] = parts[2]
            }
        }
    }

    /** [songs] with the least recently offered first; the station's own order holds among the new ones. */
    @Synchronized
    fun order(songs: List<Song>): List<Song> {
        if (offered.isEmpty() && played.isEmpty()) return songs
        val places = HashMap<String, Int>()
        (offered.entries + played.entries).forEachIndexed { place, (id, recording) ->
            places[id] = place
            places[recording] = place
        }
        return songs.sortedBy { maxOf(places[it.videoId] ?: -1, places[recordingOf(it)] ?: -1) }
    }

    fun offered(songs: List<Song>) = keep(offered, songs, OFFERED)
    fun played(song: Song) = keep(played, listOf(song), PLAYED_SONGS)

    @Synchronized
    fun clear() {
        offered.clear()
        played.clear()
        save()
    }

    @Synchronized
    private fun keep(into: LinkedHashMap<String, String>, songs: List<Song>, limit: Int) {
        if (songs.isEmpty() || songs.size == 1 && into.keys.lastOrNull() == songs[0].videoId) return
        for (song in songs) {
            into.remove(song.videoId)
            into[song.videoId] = recordingOf(song)
        }
        while (into.size > limit) into.remove(into.keys.first())
        save()
    }

    private fun save() {
        val target = file ?: return
        val text = offered.map { "$OFFERED_LINE\t${it.key}\t${it.value}" } + played.map { "$PLAYED\t${it.key}\t${it.value}" }
        writer.launch {
            runCatching {
                target.parentFile?.mkdirs()
                val next = File(target.path + ".tmp")
                next.writeText(text.joinToString("\n"))
                if (!next.renameTo(target)) {
                    target.delete()
                    next.renameTo(target)
                }
            }
        }
    }

    companion object {
        private const val OFFERED = 500
        private const val PLAYED_SONGS = 50
        private const val MAX_BYTES = 1_000_000L
        private const val OFFERED_LINE = "o"
        private const val PLAYED = "p"

        // One at a time, so an older list never lands on a newer one.
        private val writer = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        /** This device's; set once at start by [configure]. */
        @Volatile var shared: AutoplayMemory = AutoplayMemory()
            private set

        fun configure(directory: File) {
            writer.launch { shared = AutoplayMemory(File(directory, "autoplay-memory.tsv")) }
        }

        /** One key for the song and its video upload: the title without its trimmings, and the first artist. */
        private fun recordingOf(song: Song): String = "r:" + QueueBuilder.normalisedTitle(song.title).replace('\t', ' ') +
            "|" + QueueBuilder.artistSet(song.artist).minOrNull().orEmpty().replace('\t', ' ')
    }
}
