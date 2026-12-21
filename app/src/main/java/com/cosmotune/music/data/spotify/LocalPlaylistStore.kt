package com.cosmotune.music.data.spotify

import android.content.Context
import android.content.SharedPreferences
import com.cosmotune.music.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class LocalPlaylist(
    val id: String,
    val title: String,
    val songs: List<Song>,
    /** Its tie to a YouTube Music playlist (Keep in sync with YouTube Music), or null. Stays on this device. */
    val link: com.cosmotune.music.data.ytsync.YtMirrorLink? = null,
) {
    val browseId: String get() = "local:playlist:$id"
}

object LocalPlaylistStore {
    private const val PREF_NAME = "cosmotune_local_playlists"
    private const val KEY_PLAYLISTS = "playlists_json"

    private lateinit var prefs: SharedPreferences

    private val _playlists = MutableStateFlow<List<LocalPlaylist>>(emptyList())
    val playlists = _playlists.asStateFlow()

    @Synchronized fun init(context: Context) {
        prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        load()
    }

    private fun load() {
        if (!this::prefs.isInitialized) return
        val raw = prefs.getString(KEY_PLAYLISTS, null) ?: return
        runCatching {
            val list = mutableListOf<LocalPlaylist>()
            val jsonArray = JSONArray(raw)
            for (i in 0 until jsonArray.length()) {
                val obj = jsonArray.getJSONObject(i)
                val id = obj.getString("id")
                val title = obj.getString("title")
                val songsArray = obj.getJSONArray("songs")
                val songs = mutableListOf<Song>()
                for (j in 0 until songsArray.length()) {
                    val sObj = songsArray.getJSONObject(j)
                    val song = Song(
                        videoId = sObj.optString("videoId", ""),
                        title = sObj.optString("title", ""),
                        artist = sObj.optString("artist", ""),
                        thumbnailUrl = sObj.optString("thumbnailUrl", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        durationText = sObj.optString("durationText", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        artistId = sObj.optString("artistId", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        artists = sObj.optJSONArray("artists")?.let { credits -> (0 until minOf(credits.length(), 100)).mapNotNull { at ->
                            credits.optJSONObject(at)?.let { credit ->
                                credit.optString("name").takeIf { it.isNotBlank() }?.let { name -> com.cosmotune.music.data.model.ArtistRef(name,
                                    credit.optString("browseId").takeIf { it.isNotBlank() && it != "null" }) }
                            }
                        } }.orEmpty(),
                        albumId = sObj.optString("albumId", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        albumName = sObj.optString("albumName", null).takeIf { !it.isNullOrBlank() && it != "null" },
                        isVideo = sObj.optBoolean("isVideo", false),
                        isVideoOrigin = sObj.optBoolean("isVideoOrigin", sObj.optBoolean("isVideo", false)),
                        localUri = sObj.optString("localUri", "").takeIf { it.isNotBlank() && it != "null" },
                        localPath = sObj.optString("localPath", "").takeIf { it.isNotBlank() && it != "null" },
                        localDateAddedSeconds = sObj.optLong("localDateAddedSeconds", 0L).takeIf { it > 0L },
                    )
                    songs.add(song)
                }
                val link = obj.optJSONObject("link")?.let { l ->
                    val ids = l.optJSONArray("baseIds")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
                    l.optString("playlistId").takeIf { it.isNotBlank() }?.let { remoteId ->
                        com.cosmotune.music.data.ytsync.YtMirrorLink(remoteId, l.optBoolean("enabled", false),
                            com.cosmotune.music.data.ytsync.MirrorBase(l.optString("baseTitle", title), ids), l.optLong("changedMs", 0L), l.optLong("syncedMs", 0L))
                    }
                }
                list.add(LocalPlaylist(id, title, songs, link))
            }
            _playlists.value = list
        }
    }

    @Synchronized fun savePlaylist(title: String, songs: List<Song>): LocalPlaylist {
        val id = "sp_local_" + java.util.UUID.randomUUID()
        val playlist = LocalPlaylist(id = id, title = title, songs = songs)
        val updated = listOf(playlist) + _playlists.value.filterNot { it.id == id }
        _playlists.value = updated
        persist(updated)
        return playlist
    }

    /** Add explicit TV saves to a stable local playlist. Cloud sync sees a normal local edit. */
    @Synchronized fun mergeTvSaves(songs: List<Song>) {
        if (songs.isEmpty()) return
        val id = "sp_local_lg_tv_saves"
        val current = _playlists.value.firstOrNull { it.id == id }
        if (current != null) {
            val known = current.songs.mapTo(hashSetOf(), Song::videoId)
            if (songs.all { it.videoId in known }) return
            update(id) { it.copy(songs = (it.songs + songs).distinctBy(Song::videoId), link = it.link?.edited()) }
        } else {
            val updated = listOf(LocalPlaylist(id, "LG TV", songs.distinctBy(Song::videoId))) + _playlists.value
            _playlists.value = updated
            persist(updated)
        }
    }

    @Synchronized fun deletePlaylist(id: String) {
        val updated = _playlists.value.filterNot { it.id == id || it.browseId == id || it.id == id.removePrefix("local:playlist:") }
        _playlists.value = updated
        persist(updated)
    }

    @Synchronized fun renamePlaylist(id: String, newTitle: String) {
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        val updated = _playlists.value.map {
            if (it.id == cleanId || it.id == id || it.browseId == id) {
                it.copy(title = newTitle, link = it.link?.edited())
            } else it
        }
        _playlists.value = updated
        persist(updated)
    }

    /** Takes [videoId] out of the imported playlist [id] (its song menu's "Remove from playlist", from upstream 1.10). */
    @Synchronized fun removeSong(id: String, videoId: String) {
        val updated = removing(_playlists.value, id, videoId)
        if (updated == _playlists.value) return
        _playlists.value = updated
        persist(updated)
    }

    /** [list] with every [videoId] row gone from the playlist [id] names (its own id or its page id); the rest untouched. */
    internal fun removing(list: List<LocalPlaylist>, id: String, videoId: String): List<LocalPlaylist> {
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        return list.map { playlist ->
            if ((playlist.id == cleanId || playlist.id == id || playlist.browseId == id) && playlist.songs.any { it.videoId == videoId }) {
                playlist.copy(songs = playlist.songs.filterNot { it.videoId == videoId }, link = playlist.link?.edited())
            } else playlist
        }
    }

    /** Notes that this device just edited a tied playlist: the sync knows which side changed last. */
    private fun com.cosmotune.music.data.ytsync.YtMirrorLink.edited() = copy(localChangedMs = System.currentTimeMillis())

    /** Ties the playlist [id] to a YouTube Music playlist (or unties it with null). */
    @Synchronized fun setLink(id: String, link: com.cosmotune.music.data.ytsync.YtMirrorLink?) = update(id) { it.copy(link = link) }

    /** Writes what a sync decided: the new songs and name, and the new agreed copy. Nothing happens when the playlist is gone. */
    @Synchronized fun applyMirrored(id: String, title: String, songs: List<Song>, link: com.cosmotune.music.data.ytsync.YtMirrorLink) =
        update(id) { it.copy(title = title, songs = songs, link = link) }

    private fun update(id: String, change: (LocalPlaylist) -> LocalPlaylist) {
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        var found = false
        val updated = _playlists.value.map { if (it.id == cleanId || it.id == id || it.browseId == id) { found = true; change(it) } else it }
        if (!found || updated == _playlists.value) return
        _playlists.value = updated
        persist(updated)
    }

    fun getPlaylist(id: String): LocalPlaylist? {
        val cleanId = id.removePrefix("local:playlist:").removePrefix("VL")
        return _playlists.value.firstOrNull { it.id == cleanId || it.id == id || it.browseId == id }
    }

    /** Reviewed peer records update stable local identities; paths and credentials never come from the peer. */
    @Synchronized fun applySyncedPlaylists(records: List<com.cosmotune.remote.SyncRecord>, file: (String) -> java.io.File?) {
        check(this::prefs.isInitialized)
        var updated = _playlists.value
        for (record in records) {
            if (!record.id.startsWith("playlist:")) continue
            val id = record.id.removePrefix("playlist:")
            val existing = updated.firstOrNull { it.id == id || it.id == "synced:$id" }
            if (record.deleted) updated = updated.filterNot { it.id == id || it.id == "synced:$id" }
            else record.playlist?.let { playlist ->
                val known = existing?.songs.orEmpty().associateBy { it.videoId }
                val songs = playlist.tracks.map { track ->
                    val old = known[track.id]
                    val local = track.fileHash?.let(file)
                    (old ?: Song(track.id, track.title, track.artist, null)).copy(title = track.title, artist = track.artist,
                        durationText = track.duration, albumName = track.album, localPath = local?.absolutePath ?: old?.localPath,
                        localUri = local?.toURI()?.toString() ?: old?.localUri)
                }
                val native = LocalPlaylist(existing?.id ?: "synced:$id", playlist.title, songs)
                updated = updated.filterNot { it.id == native.id } + native
            }
        }
        persist(updated)
        _playlists.value = updated
    }

    /**
     * The last list a cloud sync wrote. The sync watches [playlists] for edits to send, and its own write must not read as one.
     * Compared by identity: it is exactly the list the sync put there.
     */
    @Volatile
    var lastCloudWrite: List<LocalPlaylist>? = null
        private set

    /**
     * Serialize cloud pulls with local saves so an incoming edit cannot overwrite a playlist being imported.
     */
    @Synchronized fun applyFromCloud(merge: (List<LocalPlaylist>) -> List<LocalPlaylist>) {
        if (!this::prefs.isInitialized) return
        val updated = merge(_playlists.value)
        lastCloudWrite = updated
        _playlists.value = updated
        persist(updated)
    }

    private fun persist(list: List<LocalPlaylist>) {
        if (!this::prefs.isInitialized) return
        runCatching {
            val jsonArray = JSONArray()
            for (playlist in list) {
                val pObj = JSONObject()
                pObj.put("id", playlist.id)
                pObj.put("title", playlist.title)
                val songsArray = JSONArray()
                for (song in playlist.songs) {
                    val sObj = JSONObject()
                    sObj.put("videoId", song.videoId)
                    sObj.put("title", song.title)
                    sObj.put("artist", song.artist)
                    sObj.put("thumbnailUrl", song.thumbnailUrl)
                    sObj.put("durationText", song.durationText)
                    sObj.put("artistId", song.artistId)
                    sObj.put("artists", org.json.JSONArray().also { credits -> song.artists.take(100).forEach { credit ->
                        credits.put(JSONObject().put("name", credit.name).put("browseId", credit.browseId))
                    } })
                    sObj.put("albumId", song.albumId)
                    sObj.put("albumName", song.albumName)
                    sObj.put("isVideo", song.isVideo)
                    sObj.put("isVideoOrigin", song.isVideoOrigin)
                    sObj.put("localUri", song.localUri)
                    sObj.put("localPath", song.localPath)
                    sObj.put("localDateAddedSeconds", song.localDateAddedSeconds)
                    songsArray.put(sObj)
                }
                pObj.put("songs", songsArray)
                playlist.link?.let { l -> pObj.put("link", JSONObject().put("playlistId", l.playlistId).put("enabled", l.enabled).put("baseTitle", l.base.title)
                    .put("baseIds", JSONArray(l.base.ids)).put("changedMs", l.localChangedMs).put("syncedMs", l.syncedAtMs)) }
                jsonArray.put(pObj)
            }
            prefs.edit().putString(KEY_PLAYLISTS, jsonArray.toString()).apply()
        }
    }
}
