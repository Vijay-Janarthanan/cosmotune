package com.cosmotune.music.data.ytsync

/*
 * Keeping a playlist on this device and the same playlist on YouTube Music the same, in both directions, by video id. The idea
 * (a Sync switch per playlist that diffs both ways) is AETHER 3.1's, GPL-3.0; the code here is written for Cosmotune.
 */

/** What both sides last agreed on: the title and the video ids in order. Stored with the playlist. */
data class MirrorBase(val title: String, val ids: List<String>)

/**
 * A device playlist's tie to a playlist on the signed-in YouTube Music account: its id there, whether the switch is on, the last
 * agreed copy, and when this device last edited the playlist (0 when it has not since the last sync).
 */
data class YtMirrorLink(
    val playlistId: String,
    val enabled: Boolean,
    val base: MirrorBase,
    val localChangedMs: Long = 0,
    val syncedAtMs: Long = 0,
)

/** One side as it is now. [changedAtMs] is when its owner last edited it (0 when it was not changed since [MirrorBase]). */
data class MirrorSide(val title: String, val ids: List<String>, val changedAtMs: Long = 0)

/** The playlist both sides become. */
data class MirrorMerge(val title: String, val ids: List<String>)

/** Plain three-way merge of two edited copies of a playlist (no network, no storage), by video id. */
object PlaylistMirrorMerge {
    /**
     * [base] is the last agreed copy. A removal on either side removes the song on both; a song one side added is added on the
     * other (after the song it followed, else at the end). Order and title: the side changed last wins (the side that changed at
     * all, when only one did). Repeats of a video id are folded into its first place.
     */
    fun merge(base: MirrorBase, local: MirrorSide, remote: MirrorSide): MirrorMerge {
        val b = base.ids.distinct()
        val l = local.ids.distinct()
        val r = remote.ids.distinct()
        val removed = (b - l.toSet()).toSet() + (b - r.toSet()).toSet()
        val localChanged = l != b || local.title != base.title
        val remoteChanged = r != b || remote.title != base.title
        val localWins = when {
            localChanged && !remoteChanged -> true
            remoteChanged && !localChanged -> false
            else -> local.changedAtMs > remote.changedAtMs
        }
        val (win, lose) = if (localWins) l to r else r to l
        val out = ArrayList<String>(win.filterNot { it in removed })
        val have = out.toHashSet()
        lose.forEachIndexed { index, id ->
            if (id in removed || id in have) return@forEachIndexed
            // Added on the losing side: after what it followed there, when that is in the result.
            val before = lose.subList(0, index).lastOrNull { it in have }
            val at = if (before != null) out.indexOf(before) + 1 else if (index == 0) 0 else out.size
            out.add(at, id)
            have += id
        }
        val titleLocalChanged = local.title != base.title
        val titleRemoteChanged = remote.title != base.title
        val title = when {
            titleLocalChanged && !titleRemoteChanged -> local.title
            titleRemoteChanged && !titleLocalChanged -> remote.title
            titleLocalChanged && titleRemoteChanged -> if (local.changedAtMs > remote.changedAtMs) local.title else remote.title
            else -> base.title
        }
        return MirrorMerge(title, out)
    }
}

/** One song of the playlist on YouTube Music: its video and the id of its row there (what a removal or a move names). */
data class RemoteRow(val videoId: String, val setVideoId: String)

/** The playlist on YouTube Music, as the sync needs it. The real one is [YtMusicMirrorRemote]; tests use a fake. */
interface MirrorRemote {
    /** Every row, in order; fails (never returns part of a long playlist) when it cannot be read whole. */
    suspend fun rows(): List<RemoteRow>

    /** The playlist's name there, or null when it could not be read (then it counts as unchanged). */
    suspend fun title(): String?

    /** Adds [videoIds] at the end; returns the new row's id for each video id. */
    suspend fun add(videoIds: List<String>): Map<String, String>

    suspend fun remove(rows: List<RemoteRow>)

    /** Moves rows from [current] to [target], both lists of row ids ([RemoteRow.setVideoId]) naming the same rows. */
    suspend fun reorder(current: List<String>, target: List<String>)

    suspend fun rename(title: String)
}

/** What a sync did. [skipped] says why nothing was touched (null when it ran). */
data class MirrorResult(
    val title: String,
    val ids: List<String>,
    val base: MirrorBase,
    val localChanged: Boolean,
    val remoteChanged: Boolean,
    val skipped: String? = null,
)

object PlaylistMirror {
    /** A playlist that had this many songs and comes back with none is taken as a read gone wrong, not as everything removed. */
    const val EMPTY_REMOTE_GUARD = 5

    /**
     * Runs one sync of [local] against [remote]: merges with [base], writes the difference to YouTube Music (removals, additions,
     * order, name) and returns what the device's copy becomes and the new agreed copy. Nothing is written to YouTube Music when
     * reading it failed, and a failed write leaves the device's copy and the agreed copy as they were (the exception reaches the
     * caller), so the next run starts from the same place.
     */
    suspend fun sync(base: MirrorBase, local: MirrorSide, remote: MirrorRemote, remoteObservedAtMs: Long): MirrorResult {
        val rows = remote.rows()
        val rowByVideo = LinkedHashMap<String, RemoteRow>()
        rows.forEach { rowByVideo.putIfAbsent(it.videoId, it) }
        val remoteIds = rowByVideo.keys.toList()
        if (remoteIds.isEmpty() && base.ids.size >= EMPTY_REMOTE_GUARD) {
            return MirrorResult(local.title, local.ids, base, localChanged = false, remoteChanged = false, skipped = "The playlist on YouTube Music came back empty, so nothing was changed.")
        }
        val remoteTitle = remote.title() ?: base.title
        val remoteSide = MirrorSide(remoteTitle, remoteIds, if (remoteIds != base.ids.distinct() || remoteTitle != base.title) remoteObservedAtMs else 0)
        val merged = PlaylistMirrorMerge.merge(base, local, remoteSide)

        // YouTube Music: removals first, then additions, then the order, then the name.
        val gone = rows.filter { it.videoId !in merged.ids.toHashSet() }
        if (gone.isNotEmpty()) remote.remove(gone)
        val kept = rowByVideo.values.filter { it.videoId in merged.ids.toHashSet() }
        val toAdd = merged.ids.filter { it !in rowByVideo }
        val minted = if (toAdd.isEmpty()) emptyMap() else remote.add(toAdd)
        val afterIds = kept.map { it.videoId } + toAdd
        val rowOf = kept.associate { it.videoId to it.setVideoId } + minted
        if (afterIds != merged.ids && afterIds.all { it in rowOf }) {
            remote.reorder(afterIds.map { rowOf.getValue(it) }, merged.ids.mapNotNull { rowOf[it] })
        }
        if (merged.title != remoteTitle && merged.title.isNotBlank()) remote.rename(merged.title)

        val localChanged = merged.ids != local.ids.distinct() || merged.title != local.title
        val remoteChanged = gone.isNotEmpty() || toAdd.isNotEmpty() || afterIds != merged.ids || merged.title != remoteTitle
        return MirrorResult(merged.title, merged.ids, MirrorBase(merged.title, merged.ids), localChanged, remoteChanged)
    }
}
