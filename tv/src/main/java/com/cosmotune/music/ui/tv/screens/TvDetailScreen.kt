/*
 * Source: FORK.md companion source record TV-0028
 * Adaptations recorded in tv/UPSTREAM_IMPORT.json; authors credited in NOTICE.md.
 */
package com.cosmotune.music.ui.tv.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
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
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import com.cosmotune.music.data.canvas.AppleArtistArtRepository
import com.cosmotune.music.data.model.BrowseType
import com.cosmotune.music.data.model.DetailPage
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.UiState
import com.cosmotune.music.data.model.durationMillis
import com.cosmotune.music.playback.PlayerState
import com.cosmotune.music.playback.playSongs
import com.cosmotune.music.ui.MainViewModel
import com.cosmotune.music.ui.tv.components.ProvideTvComfortScrolling
import com.cosmotune.music.ui.tv.components.TvActivityIndicator
import com.cosmotune.music.ui.tv.components.TvButton
import com.cosmotune.music.ui.tv.components.TvChromeScrollEffect
import com.cosmotune.music.ui.tv.components.TvEmptyState
import com.cosmotune.music.ui.tv.components.TvErrorState
import com.cosmotune.music.ui.tv.components.TvLockup
import com.cosmotune.music.ui.tv.components.TvListRow
import com.cosmotune.music.ui.tv.components.TvShelf
import com.cosmotune.music.ui.tv.components.TvShelfTitle
import com.cosmotune.music.ui.tv.components.TvSongRow
import com.cosmotune.music.ui.tv.components.TvColourCard
import com.cosmotune.music.ui.tv.components.TvTabIcon
import com.cosmotune.music.ui.tv.components.tvInitialFocus
import androidx.compose.ui.focus.onFocusChanged
import com.cosmotune.music.ui.tv.dialogs.TvSongMenu
import com.cosmotune.music.ui.tv.theme.TvDimensions
import com.cosmotune.music.ui.tv.theme.TvGlass
import com.cosmotune.music.ui.tv.theme.TvType
import kotlinx.coroutines.launch

@Composable
fun TvDetailScreen(
    browseId: String,
    initialTitle: String,
    initialSubtitle: String,
    initialThumbnailUrl: String?,
    type: BrowseType,
    viewModel: MainViewModel,
    mediaController: MediaController?,
    playerState: PlayerState,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    onNavigateToNowPlaying: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val detailStack by viewModel.detailStack.collectAsState()
    val page = detailStack.lastOrNull { it.browseId == browseId }
    val scope = rememberCoroutineScope()
    var menuSong by remember { mutableStateOf<Song?>(null) }

    val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    val reopen = { viewModel.openDetail(browseId, initialTitle, initialSubtitle, initialThumbnailUrl, type) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        reopen()
    }

    LaunchedEffect(browseId) { if (page == null) reopen() }

    val play: (List<Song>, Int) -> Unit = { songs, index ->
        scope.launch { mediaController?.playSongs(songs, index) }
        onNavigateToNowPlaying()
    }
    val shuffle: (List<Song>) -> Unit = { songs -> if (songs.isNotEmpty()) play(songs.shuffled(), 0) }

    if ((page?.type ?: type) == BrowseType.ARTIST) {
        TvArtistContent(
            page = page,
            title = page?.title ?: initialTitle,
            artworkUrl = page?.thumbnailUrl ?: initialThumbnailUrl,
            playingId = playerState.song?.videoId,
            isPlaying = playerState.isPlaying,
            onPlay = play,
            onShuffle = shuffle,
            onSongMenu = { menuSong = it },
            onToggleSubscription = { viewModel.toggleSubscription(browseId) },
            onRetry = reopen,
            onNavigateToDetail = onNavigateToDetail,
            modifier = modifier,
        )
    } else {
        TvReleaseContent(
            page = page,
            title = page?.title ?: initialTitle,
            subtitle = page?.subtitle ?: initialSubtitle,
            artworkUrl = page?.thumbnailUrl ?: initialThumbnailUrl,
            type = page?.type ?: type,
            playingId = playerState.song?.videoId,
            isPlaying = playerState.isPlaying,
            onPlay = play,
            onShuffle = shuffle,
            onSongMenu = { menuSong = it },
            onRetry = reopen,
            onRequestPermission = { permissionLauncher.launch(permissions) },
            onToggleLibrary = { viewModel.toggleLibrary(browseId) },
            onNavigateToDetail = onNavigateToDetail,
            modifier = modifier,
        )
    }

    menuSong?.let { song ->
        TvSongMenu(
            song = song,
            viewModel = viewModel,
            mediaController = mediaController,
            onNavigateToDetail = onNavigateToDetail,
            onDismiss = { menuSong = null },
        )
    }
}

/** A release and its own track list, followed by the provider's suggestions and related shelves. */
@Composable
private fun TvReleaseContent(
    page: DetailPage?,
    title: String,
    subtitle: String,
    artworkUrl: String?,
    type: BrowseType,
    playingId: String?,
    isPlaying: Boolean,
    onPlay: (List<Song>, Int) -> Unit,
    onShuffle: (List<Song>) -> Unit,
    onSongMenu: (Song) -> Unit,
    onRetry: () -> Unit,
    onRequestPermission: () -> Unit,
    onToggleLibrary: () -> Unit,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val songsState = page?.songs
    val songs = (songsState as? UiState.Success)?.data.orEmpty()
    val suggested = page?.suggestedSongs.orEmpty()
    val numbered = type == BrowseType.ALBUM
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    TvChromeScrollEffect(listState)

    val summary = remember(songs) { songs.tvTrackSummary() }
    val backdrop = remember(songs, numbered) {
        val artist = songs.firstOrNull()?.artist
        if (numbered && !artist.isNullOrBlank() && songs.all { it.artist == artist }) {
            AppleArtistArtRepository.cached(artist)?.heroUrl
        } else null
    }

    ProvideTvComfortScrolling(top = TvDimensions.ContentTop, bottom = 58.dp) {
        LazyColumn(
            state = listState,
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 45.dp),
        ) {
            item(key = "header") {
                TvReleaseHeader(
                    title = title,
                    subtitle = subtitle,
                    artworkUrl = artworkUrl,
                    backdrop = backdrop,
                    kind = if (numbered) "Album" else "Playlist",
                    playing = isPlaying && songs.any { it.videoId == playingId },
                    saved = page?.library?.saved,
                    onToggleLibrary = onToggleLibrary,
                    description = page?.description,
                    canPlay = songs.isNotEmpty(),
                    onPlay = { onPlay(songs, 0) },
                    onShuffle = { onShuffle(songs) },
                    onActionsFocused = { scope.launch { listState.animateScrollToItem(0) } },
                )
            }

            if (type == BrowseType.PLAYLIST && page != null && page.browseId.startsWith("VL")) {
                item(key = "keep-downloaded") {
                    val look = com.cosmotune.ui.settings.rememberCosmoLookSettings()
                    val kept by look.keepDownloaded.collectAsState()
                    val schedule by look.playlistDownloadSchedule.collectAsState()
                    val enabled = page.browseId in kept
                    TvListRow(
                        title = "Keep downloaded",
                        subtitle = if (schedule.enabled) "Save new songs on an unmetered network. Change the schedule in Settings."
                            else "Playlist downloads are paused in Settings.",
                        value = if (enabled) schedule.label else "Off",
                        modifier = Modifier.padding(horizontal = TvDimensions.SafeMarginHorizontal, vertical = 10.dp),
                        onClick = { look.setKeepDownloaded(page.browseId, !enabled) },
                    )
                }
            }
            when (songsState) {
                null, UiState.Loading -> item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) {
                        TvActivityIndicator()
                    }
                }
                is UiState.Error -> item(key = "error") {
                    if (songsState.message.contains("permission", ignoreCase = true)) {
                        TvEmptyState(
                            title = "Allow access to music",
                            message = "Cosmotune needs permission to read music on this TV and on connected USB drives.",
                            modifier = Modifier.height(224.dp),
                            action = { TvButton(text = "Allow access", onClick = onRequestPermission) },
                        )
                    } else if (page?.browseId?.startsWith("local:") == true) {
                        // A list on this TV with nothing in it (no downloads yet) is empty, not a failure: no Try Again.
                        TvEmptyState(title = "Nothing here yet", message = songsState.message, modifier = Modifier.height(224.dp))
                    } else {
                        TvErrorState(message = songsState.message, onRetry = onRetry, modifier = Modifier.height(224.dp))
                    }
                }
                is UiState.Success -> if (songs.isEmpty()) {
                    item(key = "empty") {
                        TvEmptyState(
                            title = "No songs",
                            message = "There's nothing to play here yet.",
                            modifier = Modifier.height(208.dp),
                        )
                    }
                } else {
                    item(key = "tracks") {
                        TvShelfTitle(title = "Tracks", modifier = Modifier.padding(bottom = 12.dp)) {
                            Text(summary, color = TvGlass.TextSecondary, style = TvType.Body)
                        }
                    }
                    itemsIndexed(songs, key = { index, song -> "${song.videoId}#$index" }) { index, song ->
                        TvTrackLine(
                            song = song,
                            number = if (numbered) index + 1 else null,
                            isCurrent = song.videoId == playingId,
                            isPlaying = isPlaying,
                            divider = index < songs.lastIndex,
                            onClick = { onPlay(songs, index) },
                            onLongClick = { onSongMenu(song) },
                        )
                    }
                }
            }

            // Tracks YouTube offers to round a playlist out, kept apart from
            // the playlist's own — as the phone does.
            if (suggested.isNotEmpty()) {
                item(key = "suggestedTitle") {
                    TvShelfTitle(title = "Suggestions", modifier = Modifier.padding(top = 24.dp, bottom = 6.dp))
                }
                itemsIndexed(suggested, key = { index, song -> "s:${song.videoId}#$index" }) { index, song ->
                    TvTrackLine(
                        song = song,
                        number = null,
                        isCurrent = song.videoId == playingId,
                        isPlaying = isPlaying,
                        divider = index < suggested.lastIndex,
                        onClick = { onPlay(suggested, index) },
                        onLongClick = { onSongMenu(song) },
                    )
                }
            }

            page?.sections?.forEachIndexed { index, shelf ->
                if (shelf.items.isEmpty()) return@forEachIndexed
                item(key = "section#$index") {
                    TvShelf(
                        title = shelf.title,
                        items = shelf.items,
                        key = { it.videoId ?: it.browseId ?: it.title },
                        modifier = Modifier.padding(top = 21.dp),
                    ) { item ->
                        TvLockup(
                            title = item.title,
                            subtitle = item.subtitle,
                            artworkUrl = item.thumbnailUrl,
                            circle = item.browseId?.startsWith("UC") == true,
                            width = 131.dp,
                            onClick = { openShelfItem(item, { song -> onPlay(listOf(song), 0) }, onNavigateToDetail) },
                        )
                    }
                }
            }
        }
    }
}

/** Keep library actions tied to the release's actual save capability. */
@Composable
private fun TvReleaseHeader(
    title: String,
    subtitle: String,
    artworkUrl: String?,
    backdrop: String?,
    kind: String,
    playing: Boolean,
    saved: Boolean?,
    onToggleLibrary: () -> Unit,
    description: String?,
    canPlay: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onActionsFocused: () -> Unit,
) {
    TvColourCard(
        cover = artworkUrl,
        backdrop = backdrop,
        key = title,
        label = if (playing) "$kind  ·  Now playing" else kind,
        title = title,
        subtitle = subtitle,
        description = description,
        action = "Play ${kind.lowercase()}",
        onAction = onPlay,
        actionEnabled = canPlay,
        actionModifier = Modifier.tvInitialFocus(canPlay),
        modifier = Modifier.onFocusChanged { if (it.hasFocus) onActionsFocused() },
        underTabs = true,
    ) {
        if (canPlay) TvShuffleButton(enabled = true, onClick = onShuffle)
        if (saved != null) TvTabIcon(
            icon = if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
            contentDescription = if (saved) "Remove from library" else "Save to library",
            selected = saved,
            onClick = onToggleLibrary,
        )
    }
}

/** A track line: a [TvSongRow] on the safe margin, a small gap under it when another follows. */
@Composable
private fun TvTrackLine(
    song: Song,
    number: Int?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    divider: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(modifier = Modifier.padding(horizontal = TvDimensions.SafeMarginHorizontal).padding(bottom = if (divider) 6.dp else 0.dp)) {
        TvSongRow(
            song = song,
            number = number,
            showArtwork = number == null,
            isCurrent = isCurrent,
            isPlaying = isPlaying,
            onClick = onClick,
            onLongClick = onLongClick,
        )
    }
}

/** A partial list of durations would understate the run time. Keep the real count in that case. */
internal fun List<Song>.tvTrackSummary(): String {
    val count = if (size == 1) "1 song" else "$size songs"
    val seconds = sumOf { song -> song.durationMillis().takeIf { it > 0 } ?: return count } / 1000L
    val minutes = seconds / 60
    return when {
        seconds == 0L -> count
        minutes >= 60 -> "$count  ·  ${minutes / 60} hr ${minutes % 60} min"
        minutes > 0 -> "$count  ·  $minutes min ${seconds % 60} sec"
        else -> "$count  ·  $seconds sec"
    }
}
