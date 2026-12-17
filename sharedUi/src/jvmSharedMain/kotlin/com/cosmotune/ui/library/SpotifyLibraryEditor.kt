package com.cosmotune.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.cosmotune.music.data.spotify.SpotifyLibrary
import com.cosmotune.music.data.spotify.SpotifyPlaylist
import com.cosmotune.music.data.spotify.SpotifyTrack
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.*
import com.cosmotune.ui.sheets.CosmoDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The signed-in Spotify account is the source of truth. Never infer Spotify likes from a YouTube ID. */
@Composable
fun SpotifyLibraryEditor(playlists: List<SpotifyPlaylist>, onChanged: () -> Unit) {
    val fonts = orbitFonts()
    val look = orbitLook()
    var open by remember { mutableStateOf(false) }
    OrbitPillButton("Edit Spotify library", { open = true }, fonts, look)
    if (!open) return
    val scope = rememberCoroutineScope()
    var collections by remember { mutableStateOf(playlists) }
    var list by remember { mutableStateOf<SpotifyPlaylist?>(null) }
    var track by remember { mutableStateOf<SpotifyTrack?>(null) }
    var tracks by remember { mutableStateOf<List<SpotifyTrack>>(emptyList()) }
    var liked by remember(track) { mutableStateOf<Boolean?>(null) }
    var name by remember(list) { mutableStateOf(list?.name.orEmpty()) }
    var adding by remember(track) { mutableStateOf(false) }
    var removing by remember(track) { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var dirty by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var query by remember(track, list, adding) { mutableStateOf("") }

    fun close() {
        if (busy) return
        open = false
        if (dirty) onChanged()
    }
    fun back() {
        if (busy) return
        message = null
        when {
            removing -> removing = false
            adding -> adding = false
            track != null -> track = null
            list != null -> list = null
            else -> close()
        }
    }
    fun runEdit(done: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            try {
                block()
                dirty = true
                message = done
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = (e as? IllegalStateException)?.message ?: "Couldn’t update Spotify. Try again."
            } finally {
                busy = false
            }
        }
    }

    val selected = list
    val song = track
    var loading by remember(selected) { mutableStateOf(false) }
    LaunchedEffect(selected) {
        tracks = emptyList()
        if (selected == null) return@LaunchedEffect
        loading = true
        try {
            tracks = SpotifyLibrary.tracks(selected.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            message = "Couldn’t load this playlist. Check your Spotify sign-in."
        } finally {
            loading = false
        }
    }
    LaunchedEffect(song) {
        if (song != null) liked = if (selected?.id == SpotifyLibrary.LIKED_ID) true else
            runCatching { SpotifyLibrary.isLiked(song.id) }.getOrNull()
    }

    CosmoDialog(onDismiss = { back() }) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (selected != null) OrbitRoundButton(CosmoIcons.ChevronLeft, "Back", look.ink, { back() }, enabled = !busy)
                Text(if (adding) "Add to playlist" else song?.title ?: selected?.name ?: "Edit Spotify library",
                    color = look.ink, style = fonts.section, modifier = Modifier.weight(1f))
                OrbitRoundButton(CosmoIcons.Close, "Close", look.ink, { close() }, enabled = !busy)
            }
            val status = if (loading) "Loading songs…" else if (busy) "Updating Spotify…" else message
            if (status != null) Text(status, color = look.dim, style = fonts.body)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (selected == null || adding) {
                    item { Text("Changes apply to your Spotify account. Only playlists you can edit will accept changes.",
                        color = look.dim, style = fonts.body) }
                    items(collections.filter { !adding || it.id != SpotifyLibrary.LIKED_ID && it.id != selected?.id }) { target ->
                        EditorRow(target.name, target.owner, !busy) {
                            if (adding && song != null) runEdit("Added to ${target.name}.") {
                                SpotifyLibrary.updatePlaylist(target.id, song.id, add = true)
                                adding = false
                            } else {
                                list = target
                                message = null
                            }
                        }
                    }
                } else if (song == null) {
                    if (selected.id != SpotifyLibrary.LIKED_ID) item {
                        OutlinedTextField(name, { name = it.take(100) }, Modifier.fillMaxWidth(), enabled = !busy,
                            singleLine = true, label = { Text("Playlist name") })
                        if (name.isNotBlank() && name.trim() != selected.name) OrbitPillButton("Save name", {
                            runEdit("Renamed playlist.") {
                                SpotifyLibrary.rename(selected.id, name)
                                collections = collections.map { if (it.id == selected.id) it.copy(name = name.trim()) else it }
                                list = selected.copy(name = name.trim())
                            }
                        }, fonts, look, enabled = !busy)
                    }
                    if (!loading && tracks.isEmpty() && message == null) item {
                        Text("No songs in this playlist.", color = look.dim, style = fonts.body)
                    }
                    if (tracks.isNotEmpty()) item {
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Find a song") })
                    }
                    items(tracks.filter { it.title.contains(query, true) || it.artist.contains(query, true) }) { entry ->
                        EditorRow(entry.title, entry.artist, !busy) { track = entry; message = null }
                    }
                } else if (removing) item {
                    Text("Remove all occurrences of this track from ${selected.name}?", color = look.ink, style = fonts.body)
                    OrbitPillButton("Confirm removal", {
                        runEdit("Removed from ${selected.name}.") {
                            SpotifyLibrary.updatePlaylist(selected.id, song.id, add = false)
                            tracks = tracks.filterNot { it.id == song.id }
                            track = null
                        }
                    }, fonts, look, Modifier.fillMaxWidth(), enabled = !busy)
                } else {
                    item { Text(song.artist, color = look.dim, style = fonts.body) }
                    item {
                        OrbitPillButton(if (liked == true) "Remove from Liked Songs" else "Save to Liked Songs", {
                            val save = liked != true
                            runEdit(if (save) "Saved on Spotify." else "Removed from Liked Songs.") {
                                SpotifyLibrary.setLiked(song.id, save)
                                liked = save
                                if (!save && selected.id == SpotifyLibrary.LIKED_ID) {
                                    tracks = tracks.filterNot { it.id == song.id }
                                    track = null
                                }
                            }
                        }, fonts, look, Modifier.fillMaxWidth(), enabled = !busy, primary = true)
                    }
                    if (collections.any { it.id != selected.id && it.id != SpotifyLibrary.LIKED_ID }) item {
                        OrbitPillButton("Add to another playlist", { adding = true; message = null },
                            fonts, look, Modifier.fillMaxWidth(), enabled = !busy)
                    }
                    if (selected.id != SpotifyLibrary.LIKED_ID) item {
                        OrbitPillButton("Remove from playlist", { removing = true; message = null },
                            fonts, look, Modifier.fillMaxWidth(), enabled = !busy)
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorRow(title: String, subtitle: String?, enabled: Boolean, click: () -> Unit) {
    val look = orbitLook()
    val fonts = orbitFonts()
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = click).padding(10.dp)) {
        Text(title, color = look.ink, style = fonts.body)
        if (!subtitle.isNullOrBlank()) Text(subtitle, color = look.dim, style = fonts.label)
    }
}
