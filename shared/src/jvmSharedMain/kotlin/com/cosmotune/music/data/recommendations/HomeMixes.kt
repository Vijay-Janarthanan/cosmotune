package com.cosmotune.music.data.recommendations

import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.playback.isMusicTrack
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What one song was played in one year: its [plays], and when it was last played ([lastPlayedMs], epoch ms). */
data class PlayTally(val song: Song, val year: Int, val plays: Int, val lastPlayedMs: Long)

/**
 * Three mixes made from the listener's own history, kept on the device and written for Cosmotune (the idea is Mornye's; no code is
 * shared):
 *
 *  - Deep Cuts: songs played a lot once and not lately.
 *  - Year Mix: one year's most played songs; the listener picks the year.
 *  - Quick Play: nine songs, one tap plays them and queues more behind.
 *
 * Each is left out while there is too little history to make it from: [MIN_DEEP_CUTS], [MIN_YEAR_SONGS] and [QUICK_PLAY] songs.
 * The plays come from the host ([tallies]: the phone's and the desktop's listening stats keep them in months).
 */
object HomeMixes {
    const val DEEP_CUTS_ID = "discovery:mix:deep_cuts"
    const val YEAR_MIX_ID = "discovery:mix:year_mix"
    const val QUICK_PLAY_ID = "discovery:mix:quick_play"

    /** Plays that make a song a favourite. */
    const val FAVOURITE_PLAYS = 3

    /** Not played for this long counts as "not lately". */
    const val LATELY_DAYS = 60

    const val MIN_DEEP_CUTS = 8
    const val MAX_DEEP_CUTS = 24
    const val MIN_YEAR_SONGS = 12
    const val MAX_YEAR_SONGS = 30

    /** The songs Quick Play shows; the rest wait in the queue ([MAX_QUICK_QUEUE] in all). */
    const val QUICK_PLAY = 9
    const val MAX_QUICK_QUEUE = 40

    /** Where the plays come from; set by the app at start-up. */
    @Volatile var tallies: (suspend () -> List<PlayTally>)? = null
        set(value) { field = value; cachedAtMs = 0L }

    private val yearsFlow = MutableStateFlow<List<Int>>(emptyList())
    private val pickedFlow = MutableStateFlow<Int?>(null)
    @Volatile private var quickQueue: List<Song> = emptyList()

    /** The years Year Mix can be made for, newest first; empty while there is not enough history. */
    val years: StateFlow<List<Int>> = yearsFlow.asStateFlow()

    /** The year the listener picked, or null for the default ([defaultYear]). */
    val pickedYear: StateFlow<Int?> = pickedFlow.asStateFlow()

    fun pickYear(year: Int) { pickedFlow.value = year }

    /** The songs Quick Play queues, its nine first. */
    fun quickPlayQueue(): List<Song> = quickQueue

    /** The last uninterrupted run of plays, newest first. Older monthly counters sometimes
     * supply a month-end placeholder, which must not become a future listening session. */
    internal fun lastSession(plays: List<PlayTally>, nowMs: Long): List<Song> {
        val latest = plays.asSequence().filter { it.plays > 0 && it.lastPlayedMs in 1L..nowMs && !it.song.isVideo && it.song.isMusicTrack }
            .sortedByDescending { it.lastPlayedMs }.distinctBy { it.song.videoId }.take(8).toList()
        val rows = ArrayList<Song>(8)
        var prior = latest.firstOrNull()?.lastPlayedMs ?: return emptyList()
        for (play in latest) {
            if (prior - play.lastPlayedMs > 30 * 60_000L) break
            rows.add(play.song)
            prior = play.lastPlayedMs
        }
        return rows
    }

    internal suspend fun lastSession(): List<Song> = lastSession(readPlays(), System.currentTimeMillis())

    /** One song's plays over every year. */
    internal data class Total(val song: Song, val plays: Int, val lastPlayedMs: Long)

    internal fun totals(tallies: List<PlayTally>): List<Total> =
        tallies.filter { it.plays > 0 && it.song.videoId.isNotBlank() }.groupBy { it.song.videoId }.map { (_, rows) ->
            Total(rows.maxBy { it.lastPlayedMs }.song, rows.sumOf { it.plays }, rows.maxOf { it.lastPlayedMs })
        }

    /** Old favourites: played [FAVOURITE_PLAYS] times or more, and not for [LATELY_DAYS] days; the most played first. */
    fun deepCuts(tallies: List<PlayTally>, nowMs: Long, allow: (Song) -> Boolean = MusicBlocks::allows): List<Song> {
        val before = nowMs - LATELY_DAYS * 86_400_000L
        val picked = totals(tallies).filter { it.plays >= FAVOURITE_PLAYS && it.lastPlayedMs < before && allow(it.song) }
            .sortedWith(compareByDescending<Total> { it.plays }.thenBy { it.lastPlayedMs })
            .map { it.song }
        return if (picked.size < MIN_DEEP_CUTS) emptyList() else picked.take(MAX_DEEP_CUTS)
    }

    /** The years with enough songs played for a Year Mix, newest first. */
    fun yearsWithHistory(tallies: List<PlayTally>): List<Int> =
        tallies.filter { it.plays > 0 }.groupBy { it.year }
            .filterValues { rows -> rows.map { it.song.videoId }.distinct().size >= MIN_YEAR_SONGS }
            .keys.sortedDescending()

    /** The newest year before [thisYear] that can have a mix (this year is still being played), else the newest there is. */
    fun defaultYear(years: List<Int>, thisYear: Int): Int? = years.firstOrNull { it < thisYear } ?: years.firstOrNull()

    /** [year]'s most played songs. */
    fun yearMix(tallies: List<PlayTally>, year: Int, allow: (Song) -> Boolean = MusicBlocks::allows): List<Song> =
        tallies.filter { it.year == year && it.plays > 0 && allow(it.song) }.groupBy { it.song.videoId }.map { (_, rows) ->
            Triple(rows.first().song, rows.sumOf { it.plays }, rows.maxOf { it.lastPlayedMs })
        }.sortedWith(compareByDescending<Triple<Song, Int, Long>> { it.second }.thenByDescending { it.third })
            .map { it.first }.take(MAX_YEAR_SONGS)

    /** Quick Play's songs from a ranked list: the first [QUICK_PLAY] to show, up to [MAX_QUICK_QUEUE] to queue; empty when there are too few. */
    fun quickPlay(ranked: List<Song>): List<Song> {
        val songs = ranked.distinctBy { it.videoId }
        return if (songs.size < QUICK_PLAY) emptyList() else songs.take(MAX_QUICK_QUEUE)
    }

    /**
     * The three shelves, those with enough history. [ranked] is the local ranker's order of the songs to start from (Quick Play's);
     * [today] says what year it is.
     */
    suspend fun shelves(ranked: List<Song>, today: LocalDate = LocalDate.now()): List<HomeShelf> {
        val nowMs = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 86_399_000L
        val plays = readPlays()
        val allYears = yearsWithHistory(plays)
        yearsFlow.value = allYears
        fun item(song: Song) = ShelfItem(song.title, song.artist, song.thumbnailUrl, song.videoId, null, song)
        val queue = quickPlay(ranked)
        quickQueue = queue
        return buildList {
            val quick = queue.take(QUICK_PLAY)
            if (quick.isNotEmpty()) {
                add(HomeShelf("Quick Play", quick.map(::item), subtitle = "Nine songs. Tap one to play them all", sourceId = QUICK_PLAY_ID))
            }
            val deep = deepCuts(plays, nowMs)
            if (deep.isNotEmpty()) {
                add(HomeShelf("Deep Cuts", deep.map(::item), subtitle = "Old favourites you have not played lately", sourceId = DEEP_CUTS_ID))
            }
            val year = pickedFlow.value?.takeIf { it in allYears } ?: defaultYear(allYears, today.year)
            val mix = year?.let { yearMix(plays, it) }.orEmpty()
            if (year != null && mix.size >= MIN_YEAR_SONGS) {
                add(HomeShelf("Year Mix", mix.map(::item), subtitle = "Your most played of $year", sourceId = YEAR_MIX_ID))
            }
        }
    }

    private var cachedPlays: List<PlayTally> = emptyList()
    @Volatile private var cachedAtMs = 0L

    /** The plays from the host, read again at most once a minute: Home asks every time its shelves are made. */
    private suspend fun readPlays(): List<PlayTally> {
        val now = System.currentTimeMillis()
        if (now - cachedAtMs < 60_000L && cachedAtMs > 0L) return cachedPlays
        val read = runCatching { tallies?.invoke() }.getOrNull().orEmpty()
        cachedPlays = read
        cachedAtMs = now
        return read
    }

    /** Forgets the picked year and the queue (tests). */
    internal fun reset() {
        pickedFlow.value = null
        yearsFlow.value = emptyList()
        quickQueue = emptyList()
        tallies = null
        cachedPlays = emptyList()
        cachedAtMs = 0L
    }
}
