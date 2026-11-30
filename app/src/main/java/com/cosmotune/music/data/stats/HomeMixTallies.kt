package com.cosmotune.music.data.stats

import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.recommendations.HomeMixes
import com.cosmotune.music.data.recommendations.PlayTally
import java.time.YearMonth
import java.time.ZoneId

/**
 * What Home's Deep Cuts, Year Mix and Quick Play are made from: each song's plays in each month the stats keep, as plays per
 * year. Songs that are not YouTube Music's (episodes, files on the device) are left out: Home plays them from here by their id.
 */
internal object HomeMixTallies {
    private val NOT_MUSIC = listOf("podio:", "local:", "content:", "file:", "read:audio:")

    /** Gives Home's mixes the stats to read; called once at start-up. */
    fun install() {
        HomeMixes.tallies = { of(ListeningStats.exportAll()) }
    }

    fun of(buckets: List<StoredBucket>, zone: ZoneId = ZoneId.systemDefault()): List<PlayTally> =
        buckets.flatMap { bucket ->
            val month = runCatching { YearMonth.parse(bucket.month) }.getOrNull() ?: return@flatMap emptyList()
            val monthEnd = month.atEndOfMonth().atStartOfDay(zone).toInstant().toEpochMilli() + 86_399_000L
            bucket.tracks.filter { t -> t.plays > 0 && NOT_MUSIC.none { t.id.startsWith(it) } }.map { t ->
                PlayTally(
                    Song(videoId = t.id, title = t.title, artist = t.artist, thumbnailUrl = t.art,
                        artistId = t.artistId, albumId = t.albumId, albumName = t.album),
                    month.year, t.plays, t.last.takeIf { it > 0L } ?: monthEnd,
                )
            }
        }
}
