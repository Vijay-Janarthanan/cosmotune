/*
 * Source: FORK.md companion source record TV-0017
 * Adaptations recorded in tv/UPSTREAM_IMPORT.json; authors credited in NOTICE.md.
 */
package com.cosmotune.music.ui.tv.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import com.cosmotune.music.data.LikeState
import com.cosmotune.music.data.YtMusicRepository
import com.cosmotune.music.data.canvas.CanvasRepository
import com.cosmotune.music.data.canvas.CanvasVideoPicks
import com.cosmotune.music.data.canvas.OpenCanvasProvider
import com.cosmotune.music.data.canvas.VideoChoice
import com.cosmotune.music.data.model.BrowseType
import com.cosmotune.music.data.model.LikeStatus
import com.cosmotune.music.data.model.PlaylistPrivacy
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.durationMillis
import com.cosmotune.music.data.settings.AppSettings
import com.cosmotune.music.playback.SleepTimer
import com.cosmotune.music.playback.beginRadioQueue
import com.cosmotune.music.playback.commitRadioQueue
import com.cosmotune.music.playback.playSongs
import com.cosmotune.music.playback.toMediaItem
import com.cosmotune.music.ui.MainViewModel
import com.cosmotune.music.ui.tv.components.TvActivityIndicator
import com.cosmotune.music.ui.tv.components.TvArtwork
import com.cosmotune.music.ui.tv.components.TvDialog
import com.cosmotune.music.ui.tv.components.TvDialogButton
import com.cosmotune.music.ui.tv.components.TvListRow
import com.cosmotune.music.ui.tv.components.TvSongRow
import com.cosmotune.music.ui.tv.components.TvTextField
import com.cosmotune.music.ui.tv.components.tvInitialFocus
import com.cosmotune.music.ui.tv.theme.TvGlass
import com.cosmotune.music.ui.tv.theme.TvType
import kotlinx.coroutines.launch

/**
 * A song's actions from anywhere outside the player: works out whether it's
 * liked and where its album and artist pages are, then shows the menu.
 */
@Composable
fun TvSongMenu(
    song: Song,
    viewModel: MainViewModel,
    mediaController: MediaController?,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    onDismiss: () -> Unit,
) {
    val overrides by LikeState.overrides.collectAsState()
    val isLiked = overrides[song.videoId] == LikeStatus.LIKE
    TvSongActionMenuDialog(
        song = song,
        isLiked = isLiked,
        viewModel = viewModel,
        mediaController = mediaController,
        onToggleLike = { viewModel.toggleLike(song.videoId) },
        onOpenAlbum = song.albumId?.let { id ->
            { _: String -> onNavigateToDetail(id, song.albumName.orEmpty(), song.artist, song.thumbnailUrl, BrowseType.ALBUM) }
        },
        onOpenArtist = song.artistId?.let { id ->
            { _: String -> onNavigateToDetail(id, song.artist, "", null, BrowseType.ARTIST) }
        },
        onDismiss = onDismiss,
    )
}

/**
 * The tvOS action sheet for a track: the song itself at the top, then a short
 * list of plain actions — one line each, a glyph on the right, the white
 * platter on whichever has focus.
 */
@Composable
fun TvSongActionMenuDialog(
    song: Song,
    isLiked: Boolean,
    viewModel: MainViewModel,
    mediaController: MediaController?,
    onToggleLike: () -> Unit,
    onOpenAlbum: ((String) -> Unit)? = null,
    onOpenArtist: ((String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var sheet by remember { mutableStateOf(SongSheet.Actions) }
    val sleepDeadline by SleepTimer.deadline.collectAsState()
    val sleepAfterTrack by SleepTimer.afterTrack.collectAsState()
    val nerdStats by AppSettings.showNerdStats.collectAsState()
    val openCanvas by AppSettings.openCanvasEnabled.collectAsState()

    when (sheet) {
        SongSheet.Sources -> {
            TvSourceReport(song, mediaController) { sheet = SongSheet.Actions }
            return
        }
        SongSheet.Video -> {
            TvChooseSongVideo(song, onDismiss)
            return
        }
        SongSheet.Playlist -> {
            TvAddToPlaylistDialog(song = song, viewModel = viewModel, onDismiss = onDismiss)
            return
        }
        SongSheet.Sleep -> {
            TvSleepTimerDialog(onDismiss = onDismiss)
            return
        }
        SongSheet.Equalizer -> {
            TvEqualizerDialog(onDismiss = onDismiss)
            return
        }
        SongSheet.Actions -> Unit
    }

    TvDialog(title = song.title, message = song.artist.ifBlank { null }, onDismissRequest = onDismiss) {
        TvArtwork(
            url = song.thumbnailUrl,
            px = 320,
            shape = androidx.compose.foundation.shape.CircleShape,
            modifier = Modifier
                .padding(bottom = 18.dp)
                .size(77.dp),
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 288.dp),
            // Room inside the scrolling list for the focused row's ring, and between the rows.
            contentPadding = PaddingValues(vertical = 10.dp, horizontal = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                TvListRow(
                    title = "Play next",
                    trailingIcon = Icons.AutoMirrored.Rounded.QueueMusic,
                    modifier = Modifier.tvInitialFocus(),
                    onClick = {
                        mediaController?.let { it.addMediaItem(it.currentMediaItemIndex + 1, song.toMediaItem()) }
                        onDismiss()
                    },
                )
            }
            item {
                TvListRow(
                    title = "Play last",
                    trailingIcon = Icons.Rounded.PlaylistPlay,
                    onClick = {
                        mediaController?.addMediaItem(song.toMediaItem())
                        onDismiss()
                    },
                )
            }
            item {
                TvListRow(
                    title = "Start station",
                    trailingIcon = Icons.Rounded.Radio,
                    onClick = {
                        val controller = mediaController
                        if (controller != null) scope.launch { controller.startStation(song) }
                        onDismiss()
                    },
                )
            }
            item {
                TvListRow(
                    title = if (isLiked) "Unlove" else "Love",
                    trailingIcon = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    onClick = {
                        onToggleLike()
                        onDismiss()
                    },
                )
            }
            item {
                TvListRow(
                    title = "Add to playlist…",
                    trailingIcon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                    onClick = { sheet = SongSheet.Playlist },
                )
            }
            if (openCanvas && song.videoId.isNotBlank() && !song.videoId.startsWith("podio:")) {
                item {
                    TvListRow(title = "Choose the video", onClick = { sheet = SongSheet.Video })
                }
            }
            if (onOpenAlbum != null) {
                item {
                    TvListRow(
                        title = "Go to album",
                        trailingIcon = Icons.Rounded.Album,
                        onClick = {
                            onDismiss()
                            onOpenAlbum(song.albumId.orEmpty())
                        },
                    )
                }
            }
            if (onOpenArtist != null) {
                item {
                    TvListRow(
                        title = "Go to artist",
                        trailingIcon = Icons.Rounded.Person,
                        onClick = {
                            onDismiss()
                            onOpenArtist(song.artistId.orEmpty())
                        },
                    )
                }
            }
            item {
                TvListRow(
                    title = "Equaliser",
                    trailingIcon = Icons.Rounded.Equalizer,
                    onClick = { sheet = SongSheet.Equalizer },
                )
            }
            item {
                TvListRow(
                    title = "Sleep timer",
                    // What is left while one runs, rather than a bare "On".
                    value = com.cosmotune.ui.sleep.rememberSleepTimer()?.line("After this song")
                        ?: if (sleepDeadline != null || sleepAfterTrack) "On" else "Off",
                    trailingIcon = Icons.Rounded.Timer,
                    onClick = { sheet = SongSheet.Sleep },
                )
            }
            if (mediaController?.currentMediaItem?.mediaId == song.videoId) item {
                TvListRow(title = "Audio sources", subtitle = "Playing source and alternatives",
                    trailingIcon = Icons.Rounded.Info, onClick = { sheet = SongSheet.Sources })
            }
            item {
                TvListRow(
                    title = "Stats for nerds",
                    value = if (nerdStats) "On" else "Off",
                    trailingIcon = Icons.Rounded.Info,
                    onClick = { AppSettings.setShowNerdStats(!nerdStats) },
                )
            }
        }
    }
}

private enum class SongSheet { Actions, Playlist, Sleep, Equalizer, Video, Sources }

@Composable
private fun TvSourceReport(song: Song, controller: MediaController?, back: () -> Unit) {
    val sources = com.cosmotune.music.data.sources.AudioSourceComparisons
    val reports by sources.state.collectAsState()
    val stats by com.cosmotune.music.data.NerdStats.current.collectAsState()
    val report = reports[sources.key(com.cosmotune.music.data.sources.TrackMatcher.targetOf(song))]
    val active = controller?.currentMediaItem?.mediaId == song.videoId
    val current = if (active) sources.playingOffer(report, stats?.sourceId, stats?.sourceName) else null
    val pinned = sources.originalPinned(song.videoId)
    val now by androidx.compose.runtime.produceState(System.currentTimeMillis(), report) {
        val retry = report?.offers?.mapNotNull { it.retryAtMs }?.maxOrNull() ?: 0L
        do {
            value = System.currentTimeMillis()
            if (value >= retry) break
            kotlinx.coroutines.delay(1000)
        } while (true)
    }
    val name = current?.name ?: stats?.sourceName ?: "Waiting for audio"
    val codec = com.cosmotune.music.data.NerdStats.codecLabel(stats?.mimeType)
    val details = listOfNotNull(name, codec, stats?.sampleRateHz?.let { "$it Hz" }, stats?.bitDepth?.let { "$it-bit" }).joinToString(" · ")
    TvDialog(title = "Audio sources", message = if (active) details else "Playback moved to another track.", onDismissRequest = back) {
        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp), contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { TvListRow(title = "Back", modifier = Modifier.tvInitialFocus(), onClick = back) }
            if (active) items(report?.offers.orEmpty(), key = { it.id }) { offer ->
                val formats = offer.formats.take(2).joinToString(" · ") { it.summary }
                val reason = sources.explanation(offer, current, pinned, now)
                TvListRow(title = offer.name + if (offer == current) " · Playing" else "",
                    subtitle = listOf(reason, formats).filter { it.isNotBlank() }.joinToString(" · "),
                    onClick = back)
            }
        }
    }
}

@Composable
private fun TvChooseSongVideo(song: Song, onDismiss: () -> Unit) {
    val seconds = song.durationMillis() / 1_000L
    var choices by remember(song.videoId) {
        mutableStateOf(OpenCanvasProvider.cachedChoices(song.title, song.artist, song.albumName, seconds))
    }
    LaunchedEffect(song.videoId) {
        if (choices == null) choices = OpenCanvasProvider.videoChoices(song.title, song.artist, song.albumName, seconds)
    }
    val picked = CanvasVideoPicks.pick(song.title, song.artist)
    val rows = CanvasVideoPicks.rows(picked, null, choices)
    val status by OpenCanvasProvider.status.collectAsState()
    val lookup = status[OpenCanvasProvider.lookupKey(song.title, song.artist)]
    val enabled by AppSettings.animatedCanvas.collectAsState()
    val metered by AppSettings.meteredConnection.collectAsState()
    val overCellular by AppSettings.canvasOverCellular.collectAsState()
    val message = when {
        !enabled -> "Enable animated canvas in Playback settings to show music videos."
        metered == true && !overCellular -> "Music videos are disabled on this metered connection."
        picked != null && picked != CanvasVideoPicks.NO_VIDEO && lookup != null -> lookup.message
        choices == null -> "Looking for videos…"
        rows.isEmpty() -> "No videos available right now."
        else -> "Your pick can use your signed-in YouTube session."
    }
    fun select(id: String?, choice: VideoChoice? = null) {
        CanvasRepository.forgetSong(song.videoId)
        CanvasVideoPicks.set(song.title, song.artist, id, choice)
        onDismiss()
    }
    TvDialog(title = "Choose the video", message = message, onDismissRequest = onDismiss) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
            contentPadding = PaddingValues(10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                TvListRow(title = "Use automatic matching", modifier = Modifier.tvInitialFocus(),
                    trailingIcon = Icons.Rounded.Check.takeIf { picked == null }, onClick = { select(null) })
            }
            items(rows, key = { it.videoId }) { choice ->
                TvListRow(title = choice.title, subtitle = choice.channel.ifBlank { null },
                    trailingIcon = Icons.Rounded.Check.takeIf { choice.videoId == picked },
                    onClick = { select(choice.videoId, choice) })
            }
            item {
                TvListRow(title = "No video", trailingIcon = Icons.Rounded.Check.takeIf { picked == CanvasVideoPicks.NO_VIDEO },
                    onClick = { select(CanvasVideoPicks.NO_VIDEO) })
            }
        }
    }
}

/**
 * A station seeded from [song], as the phone builds one: YouTube's radio for
 * it, with the song itself first. If it's already the one playing, it keeps
 * playing and only the rest of the queue is replaced.
 */
private suspend fun MediaController.startStation(song: Song) {
    val related = YtMusicRepository.radio(song.videoId).getOrNull()
        ?.filterNot { it.videoId == song.videoId }
        ?: return
    beginRadioQueue()
    val index = currentMediaItemIndex
    if (index >= 0 && currentMediaItem?.mediaId == song.videoId) {
        if (index + 1 < mediaItemCount) removeMediaItems(index + 1, mediaItemCount)
        if (index > 0) removeMediaItems(0, index)
        addMediaItems(1, related.map { it.toMediaItem() })
    } else {
        playSongs(listOf(song) + related, 0)
    }
    commitRadioQueue()
}

/** Picks one of the account's playlists for the song, or names a new one for it. */
@Composable
fun TvAddToPlaylistDialog(
    song: Song,
    viewModel: MainViewModel,
    onDismiss: () -> Unit,
) {
    val playlists by viewModel.playlists.collectAsState()
    val loading by viewModel.playlistsLoading.collectAsState()
    var creating by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (playlists.isEmpty()) viewModel.loadPlaylists() }

    val done = result
    when {
        done != null -> TvDialog(title = done, onDismissRequest = onDismiss) {
            TvDialogButton(text = "OK", onClick = onDismiss, initialFocus = true)
        }
        creating -> TvDialog(
            title = "New playlist",
            message = "It will be private, with this song in it.",
            onDismissRequest = { creating = false },
        ) {
            val create = {
                if (name.isNotBlank()) {
                    viewModel.createPlaylist(name.trim(), PlaylistPrivacy.PRIVATE, song)
                    result = "Added to “${name.trim()}”"
                }
            }
            TvTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = "Playlist name",
                capitalization = KeyboardCapitalization.Words,
                imeAction = ImeAction.Done,
                onImeAction = create,
                modifier = Modifier.tvInitialFocus(),
            )
            Spacer(modifier = Modifier.size(16.dp))
            TvDialogButton(text = "Create", enabled = name.isNotBlank(), onClick = create)
            Spacer(modifier = Modifier.size(6.dp))
            TvDialogButton(text = "Cancel", onClick = { creating = false })
        }
        else -> TvDialog(title = "Add to playlist", message = song.title, onDismissRequest = onDismiss) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 272.dp),
                // Room inside the scrolling list for the focused row's ring, and between the rows.
                contentPadding = PaddingValues(vertical = 10.dp, horizontal = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    TvListRow(
                        title = "New playlist…",
                        trailingIcon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        modifier = Modifier.tvInitialFocus(),
                        onClick = { creating = true },
                    )
                }
                if (loading && playlists.isEmpty()) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                            TvActivityIndicator(size = 21.dp)
                        }
                    }
                }
                items(playlists, key = { it.playlistId }) { playlist ->
                    TvListRow(
                        title = playlist.title,
                        value = playlist.subtitle.takeIf { it.isNotBlank() },
                        onClick = {
                            viewModel.addToPlaylists(listOf(playlist), song) { added, already, _ ->
                                result = when {
                                    added > 0 -> "Added to “${playlist.title}”"
                                    already > 0 -> "Already in “${playlist.title}”"
                                    else -> "Couldn't add to “${playlist.title}”"
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Stop playback after a while, or at the end of this song. */
@Composable
fun TvSleepTimerDialog(onDismiss: () -> Unit) {
    val deadline by SleepTimer.deadline.collectAsState()
    val afterTrack by SleepTimer.afterTrack.collectAsState()
    val active = deadline != null || afterTrack
    val running = com.cosmotune.ui.sleep.rememberSleepTimer()
    val message = running?.let { if (it.afterTrack) "Pausing when this song ends" else "${it.line()} before playback pauses" }
        ?: "Stop playing music after"

    TvDialog(title = "Sleep timer", message = message, onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (active) {
                TvListRow(
                    title = "Extend by ${SleepTimer.EXTEND_MINUTES} Minutes",
                    modifier = Modifier.tvInitialFocus(),
                    onClick = { SleepTimer.extend() },
                )
            }
            listOf(15, 30, 45, 60).forEachIndexed { index, minutes ->
                TvListRow(
                    title = "$minutes minutes",
                    modifier = if (index == 0 && !active) Modifier.tvInitialFocus() else Modifier,
                    onClick = {
                        SleepTimer.start(minutes)
                        onDismiss()
                    },
                )
            }
            TvListRow(
                title = "End of current song",
                trailingIcon = if (afterTrack) Icons.Rounded.Check else null,
                onClick = {
                    SleepTimer.startAfterTrack()
                    onDismiss()
                },
            )
            if (active) {
                TvListRow(
                    title = "Turn off timer",
                    destructive = true,
                    onClick = {
                        SleepTimer.cancel()
                        onDismiss()
                    },
                )
            }
        }
    }
}
