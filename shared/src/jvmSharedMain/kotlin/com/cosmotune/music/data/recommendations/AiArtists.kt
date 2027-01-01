package com.cosmotune.music.data.recommendations

import com.cosmotune.music.data.model.Song
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * YouTube channels a community list marks as making mostly AI-generated music (AiSList, by Override92), left out of AutoPlay,
 * radio and Home when the listener turns "Leave out AI-made artists" on ([MusicBlocks]).
 *
 * The list is CC BY-NC 4.0, so it is never bundled: it is fetched from its own address when the switch is on, kept for a day
 * in the app's temporary folder, and read again from there. It is matched by channel ID, never by name, so a real artist who
 * shares a name with a listed channel is not hidden; an artist the app knows only by name is never left out.
 */
object AiArtists {
    const val LIST_URL = "https://raw.githubusercontent.com/Override92/AiSList/main/AiSList/aislist_blocklist_channelids.txt"
    private const val FILE_NAME = "aislist-channel-ids.txt"
    private const val FRESH_MS = 24L * 60 * 60 * 1000
    private val CHANNEL = Regex("UC[A-Za-z0-9_-]{22}")

    @Volatile private var channels: Set<String> = emptySet()

    /** The latest [enable] call: an older one that finishes later (on, then quickly off) does not overwrite it. */
    private val turn = java.util.concurrent.atomic.AtomicLong()

    private val changes = kotlinx.coroutines.flow.MutableStateFlow(0L)

    /** Changes each time the list is loaded or cleared, so screens filtered against it filter again. */
    val loaded: kotlinx.coroutines.flow.StateFlow<Long> = changes

    private fun set(ids: Set<String>) { channels = ids; changes.value += 1 }

    /** Whether [song] is credited to a listed channel. False while the switch is off or the list is not loaded. */
    fun isAiMade(song: Song): Boolean {
        val listed = channels
        if (listed.isEmpty()) return false
        return song.artists.any { it.browseId != null && it.browseId in listed }
    }

    /** The channel IDs in the list's text; comments and anything else are skipped. */
    fun parse(text: String): Set<String> = text.lineSequence().map { it.trim() }.filter { CHANNEL.matches(it) }.toSet()

    /**
     * Turns the filter on or off. On: the copy in [folder] when it is less than a day old, else [fetch] (the list's address by
     * default), saved there. A failed fetch keeps the older copy if there is one, else leaves every song playable.
     */
    suspend fun enable(on: Boolean, folder: File, fetch: suspend () -> String = ::download) {
        val mine = turn.incrementAndGet()
        if (!on) { set(emptySet()); return }
        val saved = File(folder, FILE_NAME)
        val fresh = saved.isFile && System.currentTimeMillis() - saved.lastModified() < FRESH_MS
        val text = withContext(Dispatchers.IO) {
            if (fresh) saved.readText() else try {
                fetch().also { body -> runCatching { folder.mkdirs(); saved.writeText(body) } }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (saved.isFile) saved.readText() else "" }
        }
        if (turn.get() == mine) set(parse(text))
    }

    fun clear() { turn.incrementAndGet(); set(emptySet()) }

    private suspend fun download(): String = withContext(Dispatchers.IO) {
        val connection = URI(LIST_URL).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000; connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "Cosmotune")
            check(connection.responseCode == 200) { "The AI artist list answered HTTP ${connection.responseCode}" }
            connection.inputStream.use { it.readBytes() }.also { check(it.size <= 16 * 1024 * 1024) }.decodeToString()
        } finally { connection.disconnect() }
    }
}
