package com.cosmotune.music.data.watchnext

import android.content.Context
import android.net.Uri
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram

/**
 * Writes Watch's Continue watching into the Android TV home screen's "Play next" row (the system's Watch Next channel), so a
 * half-watched film or episode is one press from the launcher. Only rows this app wrote are touched, and every provider call is
 * guarded: a TV without the provider, or one that refuses, simply shows no row.
 */
internal object TvWatchNext {
    /** Makes the row match [entries]; returns whether anything was written. */
    fun sync(context: Context, entries: List<WatchNextPlan.Entry>): Boolean = runCatching {
        val resolver = context.contentResolver
        val change = WatchNextPlan.diff(entries, readPublished(context))
        if (change.isEmpty) return@runCatching false
        for (rowId in change.remove) resolver.delete(TvContractCompat.buildWatchNextProgramUri(rowId), null, null)
        for ((rowId, e) in change.update) resolver.update(TvContractCompat.buildWatchNextProgramUri(rowId), program(e).toContentValues(), null, null)
        for (e in change.add) resolver.insert(TvContractCompat.WatchNextPrograms.CONTENT_URI, program(e).toContentValues())
        true
    }.getOrDefault(false)

    private fun readPublished(context: Context): Map<String, WatchNextPlan.Published> {
        val out = LinkedHashMap<String, WatchNextPlan.Published>()
        context.contentResolver.query(TvContractCompat.WatchNextPrograms.CONTENT_URI, WatchNextProgram.PROJECTION, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val p = WatchNextProgram.fromCursor(c)
                val id = p.internalProviderId ?: continue
                out[id] = WatchNextPlan.Published(p.id, p.lastPlaybackPositionMillis.toLong(), p.durationMillis.toLong(), p.title.orEmpty(), p.intentUri?.toString().orEmpty())
            }
        }
        return out
    }

    private fun program(e: WatchNextPlan.Entry): WatchNextProgram {
        val b = WatchNextProgram.Builder()
        b.setType(if (e.episode) TvContractCompat.WatchNextPrograms.TYPE_TV_EPISODE else TvContractCompat.WatchNextPrograms.TYPE_MOVIE)
            .setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
            .setLastEngagementTimeUtcMillis(System.currentTimeMillis())
            .setTitle(e.title)
            .setDurationMillis(e.durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            .setLastPlaybackPositionMillis(e.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            .setInternalProviderId(e.id)
            .setIntentUri(Uri.parse(e.link))
        e.description?.let { b.setDescription(it) }
        e.imageUrl?.let { b.setPosterArtUri(Uri.parse(it)).setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_16_9) }
        if (e.episode) {
            e.season?.let { b.setSeasonNumber(it) }
            e.episodeNumber?.let { b.setEpisodeNumber(it) }
        }
        return b.build()
    }
}
