package com.cosmotune.music.data.ytsync

import com.cosmotune.music.data.YtMusicRepository
import com.cosmotune.music.data.model.Song

/** [MirrorRemote] over the signed-in YouTube Music account: the playlist [playlistId] there. */
class YtMusicMirrorRemote(private val playlistId: String) : MirrorRemote {
    /** The songs read by the last [rows], by video id, so the device can show the ones it did not have. */
    var songs: Map<String, Song> = emptyMap()
        private set

    override suspend fun rows(): List<RemoteRow> {
        val list = YtMusicRepository.playlistEntries("VL$playlistId").getOrThrow()
        songs = list.associateBy { it.videoId }
        return list.map { RemoteRow(it.videoId, requireNotNull(it.setVideoId)) }
    }

    override suspend fun title(): String? =
        YtMusicRepository.userPlaylists().getOrNull()?.firstOrNull { it.playlistId == playlistId }?.title

    override suspend fun add(videoIds: List<String>): Map<String, String> = YtMusicRepository.addToPlaylist(playlistId, videoIds).getOrThrow()

    override suspend fun remove(rows: List<RemoteRow>) {
        YtMusicRepository.removeFromPlaylist(playlistId, rows.map { it.setVideoId to it.videoId }).getOrThrow()
    }

    override suspend fun reorder(current: List<String>, target: List<String>) {
        YtMusicRepository.reorderPlaylist(playlistId, current, target).getOrThrow()
    }

    override suspend fun rename(title: String) { YtMusicRepository.renamePlaylist(playlistId, title).getOrThrow() }
}
