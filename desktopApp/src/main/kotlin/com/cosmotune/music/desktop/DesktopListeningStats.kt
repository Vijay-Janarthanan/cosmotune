package com.cosmotune.music.desktop

import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.ArtistRef
import com.cosmotune.listening.ListeningArtist
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Base64
import java.util.Locale
import java.util.prefs.Preferences

/** One track's listening inside a month. */
data class DesktopReplayEntry(
    val song: Song,
    val listenedMs: Long,
    val plays: Int,
)

/** A charted artist, album or genre — counted by name, with whatever the credit carried. */
data class DesktopRankedEntry(
    val title: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val browseId: String?,
    val ms: Long,
    val plays: Int,
)

/** The stretches a Replay can cover. Months and years, because that is how the listening is kept. */
enum class DesktopReplayPeriod(val chip: String) {
    THIS_MONTH("This month"),
    THIS_YEAR("This year"),
    ALL_TIME("All time"),

    /** Memories: what was played in this calendar month in the years before this one. */
    MEMORIES("Memories"),
    ;

    fun covers(month: String, today: LocalDate): Boolean = when (this) {
        // Anything migrated from the store that predates monthly buckets.
        THIS_MONTH -> month == YearMonth.from(today).toString()
        THIS_YEAR -> month.startsWith("${today.year}-")
        ALL_TIME -> true
        MEMORIES -> runCatching { YearMonth.parse(month) }.getOrNull()
            ?.let { it.monthValue == today.monthValue && it.year < today.year } == true
    }
}

data class DesktopReplaySummary(
    val period: DesktopReplayPeriod = DesktopReplayPeriod.ALL_TIME,
    val label: String = "",
    val totalMs: Long = 0L,
    val totalPlays: Int = 0,
    val songs: List<DesktopReplayEntry> = emptyList(),
    val artists: List<DesktopRankedEntry> = emptyList(),
    val albums: List<DesktopRankedEntry> = emptyList(),
    val hourOfDay: List<Long> = List(24) { 0L },
    /** `YYYY-MM-DD` of the day with the most listening. */
    val busiestDay: String? = null,
    val busiestDayMs: Long = 0L,
    val distinctSongs: Int = 0,
    val distinctArtists: Int = 0,
    val distinctAlbums: Int = 0,
    /** The earliest month with anything in it, `YYYY-MM`. */
    val since: String? = null,
    val dailyMs: Map<String, Long> = emptyMap(),
) {
    /** One track is enough: a small Replay is a small Replay, and it grows. */
    val isEmpty: Boolean get() = songs.isEmpty()

    val minutes: Long get() = totalMs / 60_000L
    val hours: Long get() = totalMs / 3_600_000L

    val peakHour: Int?
        get() = hourOfDay.withIndex().filter { it.value > 0 }.maxByOrNull { it.value }?.index
}

/**
 * What has been listened to, kept in monthly buckets so a Replay can be asked for a period.
 *
 * Mirrors Android's `ListeningStats`: per month, the tracks heard with their time and play count,
 * the hour-of-day spread, and the per-day totals that name the busiest day.
 */
object DesktopListeningStats {

    private val preferences by lazy { Preferences.userRoot().node("com.cosmotune.desktop.stats") }
    private val lock = Any()

    /** A month's listening. */
    internal data class Bucket(
        val month: String,
        val tracks: MutableMap<String, DesktopReplayEntry> = LinkedHashMap(),
        val hours: LongArray = LongArray(24),
        val days: MutableMap<String, Long> = LinkedHashMap(),
        val importedEvents: MutableSet<String> = mutableSetOf(),
    )

    fun record(song: Song, playedMs: Long, countsAsPlay: Boolean) {
        if (song.videoId.isBlank() || (playedMs <= 0L && !countsAsPlay)) return
        synchronized(lock) {
            val buckets = read().associateByTo(LinkedHashMap(), Bucket::month)
            add(buckets, song, playedMs, countsAsPlay, Instant.now().atZone(ZoneId.systemDefault()))
            runCatching { write(buckets.values.toList()) }
                .onFailure { DesktopTrackLog.log("Replay sample could not be saved") }
        }
    }

    fun importedEvents(): Set<String> = synchronized(lock) { read().flatMapTo(HashSet()) { it.importedEvents } }

    /** Plays from a Spotify or ListenBrainz history (Listening tools > Listening history), each in the month it happened, written once. */
    fun importPlays(entries: List<Pair<Song, List<com.cosmotune.listening.ListeningHistoryImport.Play>>>) = synchronized(lock) {
        val buckets = read().associateByTo(LinkedHashMap(), Bucket::month)
        if (applyImport(buckets, entries, ZoneId.systemDefault())) write(buckets.values.toList())
    }

    /** Called under the same lock as live playback. Revalidate after the preview, before modifying any totals. */
    internal fun applyImport(
        buckets: MutableMap<String, Bucket>,
        entries: List<Pair<Song, List<com.cosmotune.listening.ListeningHistoryImport.Play>>>,
        zone: ZoneId,
    ): Boolean {
        val seen = buckets.values.flatMapTo(HashSet()) { it.importedEvents }
        var changed = false
        for ((song, plays) in entries) for (play in plays) {
            if (song.videoId.isBlank() || (play.playedMs <= 0L && !play.counts)) continue
            val time = Instant.ofEpochMilli(play.atMs).atZone(zone)
            if (play.eventId.isNotEmpty() && !seen.add(play.eventId)) continue
            add(buckets, song, play.playedMs, play.counts, time)
            if (play.eventId.isNotEmpty()) buckets.getValue(YearMonth.from(time).toString()).importedEvents.add(play.eventId)
            changed = true
        }
        return changed
    }

    private fun add(buckets: MutableMap<String, Bucket>, song: Song, playedMs: Long, countsAsPlay: Boolean, at: java.time.ZonedDateTime) {
        run {
            val key = YearMonth.from(at).toString()
            val bucket = buckets.getOrPut(key) { Bucket(key) }
            val previous = bucket.tracks[song.videoId]
            bucket.tracks[song.videoId] = DesktopReplayEntry(
                song = mergeSong(previous?.song, song),
                listenedMs = (previous?.listenedMs ?: 0L) + playedMs.coerceAtLeast(0L),
                plays = (previous?.plays ?: 0) + if (countsAsPlay) 1 else 0,
            )
            val added = playedMs.coerceAtLeast(0L)
            bucket.hours[at.hour] += added
            val day = at.toLocalDate().toString()
            bucket.days[day] = (bucket.days[day] ?: 0L) + added
        }
    }

    /**
     * What Home's Deep Cuts, Year Mix and Quick Play are made from: each song's plays per year. This store keeps months, so a song's
     * last play is taken as the end of the last month it was played in; files on the device and episodes are left out.
     */
    fun playTallies(zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<com.cosmotune.music.data.recommendations.PlayTally> =
        playTallies(synchronized(lock) { read() }, zone)

    internal fun playTallies(buckets: List<Bucket>, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<com.cosmotune.music.data.recommendations.PlayTally> =
        buckets.filter { it.month != LEGACY_MONTH }.flatMap { bucket ->
            val month = runCatching { YearMonth.parse(bucket.month) }.getOrNull() ?: return@flatMap emptyList()
            val end = month.atEndOfMonth().atStartOfDay(zone).toInstant().toEpochMilli() + 86_399_000L
            bucket.tracks.values.filter { e -> e.plays > 0 && listOf("podio:", "local:", "content:", "file:", "read:audio:").none { e.song.videoId.startsWith(it) } && e.song.localUri == null && e.song.localPath == null }
                .map { e -> com.cosmotune.music.data.recommendations.PlayTally(e.song, month.year, e.plays, end) }
        }

    fun summary(period: DesktopReplayPeriod = DesktopReplayPeriod.ALL_TIME): DesktopReplaySummary =
        synchronized(lock) { summarise(read(), period, LocalDate.now()) }

    /** Everything recorded, thrown away. */
    fun clear() = synchronized(lock) {
        DesktopPreferenceChunks.write(preferences, KEY_BUCKETS, "")
        DesktopPreferenceChunks.remove(preferences, KEY_ALTERNATE)
        preferences.remove(KEY_ACTIVE)
        DesktopPreferenceChunks.write(preferences, KEY_ENTRIES, "")
    }

    /**
     * The aggregation, apart from where the buckets came from.
     *
     * Split out so it can be checked without a store: the real one is the listener's own play
     * history, and a test that wrote to it would be rewriting what it is meant to be reporting.
     */
    internal fun summarise(
        buckets: List<Bucket>,
        period: DesktopReplayPeriod,
        today: LocalDate,
    ): DesktopReplaySummary {
        val inPeriod = buckets.filter { period.covers(it.month, today) }
        val entries = inPeriod.flatMap { it.tracks.values }
            .groupBy { it.song.videoId }
            .map { (_, plays) ->
                DesktopReplayEntry(
                    song = plays.map(DesktopReplayEntry::song).reduce { a, b -> mergeSong(a, b) },
                    listenedMs = plays.sumOf(DesktopReplayEntry::listenedMs),
                    plays = plays.sumOf(DesktopReplayEntry::plays),
                )
            }
            .filter { it.listenedMs > 0L || it.plays > 0 }

        val hours = LongArray(24)
        inPeriod.forEach { bucket -> bucket.hours.forEachIndexed { hour, ms -> hours[hour] += ms } }
        val days = LinkedHashMap<String, Long>()
        inPeriod.forEach { bucket ->
            bucket.days.forEach { (day, ms) -> days[day] = (days[day] ?: 0L) + ms }
        }
        val busiest = days.maxByOrNull { it.value }

        return DesktopReplaySummary(
            period = period,
            label = labelFor(period, today),
            totalMs = entries.sumOf(DesktopReplayEntry::listenedMs),
            totalPlays = entries.sumOf(DesktopReplayEntry::plays),
            songs = entries.sortedByDescending(DesktopReplayEntry::listenedMs),
            artists = rank(entries, { leadArtist(it.song) }, { it.artists.firstOrNull()?.browseId ?: it.artistId }),
            albums = rank(entries, { it.song.albumName?.takeIf(String::isNotBlank) ?: "Unknown Album" }, { it.albumId }),
            hourOfDay = hours.toList(),
            busiestDay = busiest?.key,
            busiestDayMs = busiest?.value ?: 0L,
            distinctSongs = entries.size,
            distinctArtists = entries.map { entry -> entry.song.artists.firstOrNull()?.browseId ?: entry.song.artistId
                ?: leadArtist(entry.song).lowercase(Locale.ROOT) }.distinct().size,
            distinctAlbums = entries.mapNotNull { it.song.albumName?.takeIf(String::isNotBlank) }.distinct().size,
            since = buckets.map(Bucket::month).filter { it != LEGACY_MONTH }.minOrNull(),
            dailyMs = days.toMap(),
        )
    }

    /** The credit as the lead artist, not the whole billing — a guest verse is not a chart entry. */
    internal fun primaryArtist(credit: String): String =
        com.cosmotune.music.data.model.ArtistIdentity.primaryName(credit) ?: credit.trim()

    private fun leadArtist(song: Song): String =
        com.cosmotune.music.data.model.ArtistIdentity.primaryName(song.artist, song.artists) ?: "Unknown Artist"

    private fun rank(
        entries: List<DesktopReplayEntry>,
        by: (DesktopReplayEntry) -> String,
        identity: (Song) -> String?,
    ): List<DesktopRankedEntry> = entries
        .groupBy { identity(it.song)?.let { id -> "id:$id" } ?: "name:${by(it).lowercase(Locale.ROOT)}" }
        .map { (_, plays) ->
            val lead = plays.maxByOrNull(DesktopReplayEntry::listenedMs)?.song
            DesktopRankedEntry(
                title = by(plays.maxByOrNull(DesktopReplayEntry::listenedMs)!!),
                subtitle = null,
                artworkUrl = lead?.thumbnailUrl,
                browseId = lead?.let(identity),
                ms = plays.sumOf(DesktopReplayEntry::listenedMs),
                plays = plays.sumOf(DesktopReplayEntry::plays),
            )
        }
        .sortedByDescending(DesktopRankedEntry::ms)

    private fun labelFor(period: DesktopReplayPeriod, today: LocalDate): String = when (period) {
        DesktopReplayPeriod.THIS_MONTH ->
            today.month.name.lowercase(Locale.ROOT).replaceFirstChar(Char::uppercase)
        DesktopReplayPeriod.THIS_YEAR -> today.year.toString()
        DesktopReplayPeriod.ALL_TIME -> "All time"
        DesktopReplayPeriod.MEMORIES ->
            today.month.name.lowercase(Locale.ROOT).replaceFirstChar(Char::uppercase) + " in earlier years"
    }

    internal fun mergeSong(old: Song?, current: Song): Song = old?.copy(
        title = current.title.ifBlank { old.title },
        artist = current.artist.ifBlank { old.artist },
        thumbnailUrl = current.thumbnailUrl ?: old.thumbnailUrl,
        albumId = current.albumId ?: old.albumId,
        albumName = current.albumName ?: old.albumName,
        artistId = current.artistId ?: old.artistId,
        artists = current.artists.ifEmpty { old.artists },
        durationText = current.durationText ?: old.durationText,
        recordingIsrc = com.cosmotune.music.data.sources.TrackMatcher.normalizeIsrc(current.recordingIsrc) ?: old.recordingIsrc,
        isExplicit = current.isExplicit ?: old.isExplicit,
        sourceHiRes = old.sourceHiRes || current.sourceHiRes,
    ) ?: current

    // ── Storage ──────────────────────────────────────────────────────────

    private fun activeKey(): String = if (preferences.getBoolean(KEY_ACTIVE, false)) KEY_ALTERNATE else KEY_BUCKETS

    private fun read(): List<Bucket> {
        val stored = DesktopPreferenceChunks.read(preferences, activeKey()).orEmpty()
        return decodeBuckets(stored).ifEmpty { migrateLegacy() }
    }

    internal fun decodeBuckets(stored: String): List<Bucket> {
        val buckets = stored.lineSequence()
            .filter(String::isNotBlank)
            .mapNotNull(::decodeBucketLine)
            .fold(LinkedHashMap<String, Bucket>()) { acc, (month, line) ->
                acc.getOrPut(month) { Bucket(month) }.also { applyLine(it, line) }
                acc
            }
        return buckets.values.toList()
    }

    /**
     * The flat, undated store this replaced.
     *
     * There is no month to file those plays under, so they go to a bucket no dated period matches:
     * counting them as this month's listening would be a straight invention.
     */
    private fun migrateLegacy(): List<Bucket> {
        val legacy = DesktopPreferenceChunks.read(preferences, KEY_ENTRIES).orEmpty()
            .lineSequence()
            .filter(String::isNotBlank)
            .mapNotNull(::decodeLegacy)
            .toList()
        if (legacy.isEmpty()) return emptyList()
        val bucket = Bucket(LEGACY_MONTH)
        legacy.forEach { bucket.tracks[it.song.videoId] = it }
        return listOf(bucket)
    }

    private fun write(buckets: List<Bucket>) {
        if (buckets.none { it.importedEvents.isNotEmpty() }) {
            DesktopPreferenceChunks.write(preferences, activeKey(), encodeBuckets(buckets))
            return
        }
        // The ledger and the matching totals span many preference chunks. Publish
        // the new slot only once it is durable, leaving the previous slot intact
        // if the process exits halfway through an import or a playback update.
        val next = if (activeKey() == KEY_BUCKETS) KEY_ALTERNATE else KEY_BUCKETS
        val text = encodeBuckets(buckets)
        DesktopPreferenceChunks.write(preferences, next, text)
        preferences.flush()
        check(DesktopPreferenceChunks.read(preferences, next) == text) {
            "Replay could not be saved. The previous history is still available."
        }
        preferences.putBoolean(KEY_ACTIVE, next == KEY_ALTERNATE)
        preferences.flush()
    }

    internal fun encodeBuckets(buckets: List<Bucket>): String =
        buildString {
            buckets.forEach { bucket ->
                bucket.importedEvents.chunked(128).forEach { ids ->
                    append(listOf(bucket.month, "imports", ids.joinToString(",")).joinToString("|", transform = ::encodeField)).append('\n')
                }
                bucket.tracks.values.forEach { entry ->
                    append(encodeTrack(bucket.month, entry)).append('\n')
                }
                bucket.hours.forEachIndexed { hour, ms ->
                    if (ms > 0L) append(encodeHour(bucket.month, hour, ms)).append('\n')
                }
                bucket.days.forEach { (day, ms) ->
                    if (ms > 0L) append(encodeDay(bucket.month, day, ms)).append('\n')
                }
            }
        }

    private fun decodeBucketLine(value: String): Pair<String, List<String>>? {
        val fields = value.split('|').map(::decodeField)
        val month = fields.getOrNull(0)?.takeIf(String::isNotBlank) ?: return null
        return month to fields
    }

    private fun applyLine(bucket: Bucket, fields: List<String>) {
        when (fields.getOrNull(1)) {
            "imports" -> fields.getOrNull(2)?.split(",")?.filter { it.isNotBlank() }?.let { bucket.importedEvents.addAll(it) }
            ROW_TRACK -> {
                val id = fields.getOrNull(2)?.takeIf(String::isNotBlank) ?: return
                bucket.tracks[id] = DesktopReplayEntry(
                    song = Song(
                        videoId = id,
                        title = fields.getOrElse(3) { "" },
                        artist = fields.getOrElse(4) { "" },
                        thumbnailUrl = fields.getOrElse(5) { "" }.ifBlank { null },
                        albumName = fields.getOrElse(6) { "" }.ifBlank { null },
                        albumId = fields.getOrElse(7) { "" }.ifBlank { null },
                        durationText = fields.getOrElse(8) { "" }.ifBlank { null },
                        artistId = fields.getOrNull(11)?.ifBlank { null },
                        artists = fields.getOrNull(12)?.let { encoded -> runCatching {
                            Json.decodeFromString<List<ListeningArtist>>(encoded).map { ArtistRef(it.name, it.id) }
                        }.getOrNull() }.orEmpty(),
                        recordingIsrc = com.cosmotune.music.data.sources.TrackMatcher.normalizeIsrc(fields.getOrNull(13)),
                        isExplicit = fields.getOrNull(14)?.toBooleanStrictOrNull(),
                        sourceHiRes = fields.getOrNull(15)?.toBooleanStrictOrNull() ?: false,
                        isVideo = fields.getOrNull(16)?.toBooleanStrictOrNull() ?: false,
                        isVideoOrigin = fields.getOrNull(17)?.toBooleanStrictOrNull() ?: false,
                    ),
                    listenedMs = fields.getOrElse(9) { "" }.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
                    plays = fields.getOrElse(10) { "" }.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                )
            }
            ROW_HOUR -> {
                val hour = fields.getOrNull(2)?.toIntOrNull()?.takeIf { it in 0..23 } ?: return
                bucket.hours[hour] = fields.getOrNull(3)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            }
            ROW_DAY -> {
                val day = fields.getOrNull(2)?.takeIf(String::isNotBlank) ?: return
                bucket.days[day] = fields.getOrNull(3)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            }
        }
    }

    private fun encodeTrack(month: String, entry: DesktopReplayEntry) = listOf(
        month,
        ROW_TRACK,
        entry.song.videoId,
        entry.song.title,
        entry.song.artist,
        entry.song.thumbnailUrl.orEmpty(),
        entry.song.albumName.orEmpty(),
        entry.song.albumId.orEmpty(),
        entry.song.durationText.orEmpty(),
        entry.listenedMs.toString(),
        entry.plays.toString(),
        entry.song.artistId.orEmpty(),
        Json.encodeToString(entry.song.artists.map { ListeningArtist(it.name, it.browseId) }),
        entry.song.recordingIsrc.orEmpty(),
        entry.song.isExplicit?.toString().orEmpty(),
        entry.song.sourceHiRes.toString(),
        entry.song.isVideo.toString(),
        entry.song.isVideoOrigin.toString(),
    ).joinToString("|", transform = ::encodeField)

    private fun encodeHour(month: String, hour: Int, ms: Long) =
        listOf(month, ROW_HOUR, hour.toString(), ms.toString()).joinToString("|", transform = ::encodeField)

    private fun encodeDay(month: String, day: String, ms: Long) =
        listOf(month, ROW_DAY, day, ms.toString()).joinToString("|", transform = ::encodeField)

    private fun decodeLegacy(value: String): DesktopReplayEntry? {
        val fields = value.split('|').map(::decodeField)
        if (fields.size < 9 || fields[0].isBlank()) return null
        return DesktopReplayEntry(
            song = Song(
                videoId = fields[0],
                title = fields[1],
                artist = fields[2],
                thumbnailUrl = fields[3].ifBlank { null },
                albumName = fields[4].ifBlank { null },
                albumId = fields[5].ifBlank { null },
                durationText = fields[6].ifBlank { null },
            ),
            listenedMs = fields[7].toLongOrNull()?.coerceAtLeast(0L) ?: return null,
            plays = fields[8].toIntOrNull()?.coerceAtLeast(0) ?: return null,
        )
    }

    private fun encodeField(value: String): String = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun decodeField(value: String): String = runCatching {
        String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8)
    }.getOrDefault("")

    /** Plays carried over from the undated store; no dated period matches it. */
    internal const val LEGACY_MONTH = "0000-00"

    private const val ROW_TRACK = "t"
    private const val ROW_HOUR = "h"
    private const val ROW_DAY = "d"
    private const val KEY_BUCKETS = "buckets"
    private const val KEY_ALTERNATE = "bucketsAlternate"
    private const val KEY_ACTIVE = "alternateActive"
    private const val KEY_ENTRIES = "entries"
}
