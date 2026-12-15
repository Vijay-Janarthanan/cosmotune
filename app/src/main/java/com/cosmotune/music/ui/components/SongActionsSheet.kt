package com.cosmotune.music.ui.components

import com.cosmotune.music.R

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Downloading
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.PlaylistRemove
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ThumbDown
import androidx.compose.material.icons.rounded.ThumbDownOffAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import com.cosmotune.ui.bridge.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.cosmotune.music.data.model.LikeStatus
import com.cosmotune.music.data.model.ROW_ART_PX
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.artworkAt
import com.cosmotune.music.data.webdav.WebDavUploads
import com.cosmotune.music.download.DownloadState
import com.cosmotune.music.download.Downloads
import com.cosmotune.music.playback.SleepTimer
import com.cosmotune.music.ui.components.thumbnailBorder
import com.cosmotune.music.ui.icons.CosmotuneIcons
import com.cosmotune.music.ui.theme.ArtworkPalette
import com.cosmotune.music.ui.theme.rememberArtworkPalette
import com.cosmotune.ui.theme.CosmoRadii
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Long-press menu for a track, in the shape music apps normally use.
 *
 * The account actions lead — rating, playlists, library — because they are
 * what the menu is opened for; the queue and navigation rows below it were
 * always the fallback for "I meant to do something with this song".
 *
 * Everything that writes to the account is hidden outright when [signedIn] is
 * false rather than shown and refused. The same goes for a track that is
 * playing from a local file or a finished download (`song.localUri != null`):
 * rating, playlists, downloading it again and sharing all assume a YouTube
 * identity the file doesn't carry, so those rows drop out regardless of
 * [signedIn].
 *
 * [showSleepTimer] and [onShare] are the player's extras: a sleep timer isn't a
 * property of some row in a list, so it only appears where it means something.
 *
 * [onDownload] is only the *start* of a download — cancelling one and deleting
 * a saved file are answered here, because neither needs anything the caller
 * has. Starting one might: below API 29 it needs a storage permission that only
 * an Activity can ask for.
 *
 * The sheet is painted in the track's own colours, the same way its album page
 * is — it is opened *from* that artwork, usually with it still on screen behind
 * the scrim, and a slab of flat grey in front of a coloured page reads as
 * something borrowed from another app. The host supplies no container colour
 * and no drag handle; both are drawn here, over the tint.
 */
@Composable
fun SongActionsSheet(
    song: Song,
    signedIn: Boolean,
    likeStatus: LikeStatus,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onStartRadio: () -> Unit,
    onDownload: () -> Unit,
    /**
     * Copies this track to the WebDAV server. Null hides the row — the caller
     * passes one only for a readable device file while a server is
     * configured. Uploading while another upload of the same track runs just
     * re-runs it; the conflict dialog keeps that idempotent.
     */
    onUploadToWebDav: (() -> Unit)? = null,
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    modifier: Modifier = Modifier,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    showSleepTimer: Boolean = false,
    /**
     * Sends the playing track back to YouTube's own upload, and keeps it there.
     * Offered for any player item that has one behind it — a substituted copy
     * can be the wrong recording from the first second, not only after a
     * visible upgrade. See
     * [com.cosmotune.music.playback.hasYouTubeOriginal].
     */
    onRollbackToOriginal: (() -> Unit)? = null,
    /**
     * The way back from a revert: available only for a player item the listener
     * has pinned to YouTube's own upload, where nothing will go looking for a
     * better copy again until they ask.
     * See [com.cosmotune.music.playback.OriginalVersion].
     */
    onUpgradeQuality: (() -> Unit)? = null,
    /** Keeps the upgrade row visible but untappable while its lookup is running. */
    upgradeQualityInProgress: Boolean = false,
    /**
     * Switches the playing track between its video and audio-only cuts. Null
     * hides the row — offered only from the player, and only once an
     * alternate cut is known to exist. See
     * [com.cosmotune.music.playback.PlaybackService.smoothSwapCurrentTrackVersion].
     */
    onToggleAudioVersion: (() -> Unit)? = null,
    /** Which cut is playing now, so the row can offer the other one. */
    isAudioVersion: Boolean = false,
    onShare: (() -> Unit)? = null,
    /** Opens Song info: the album, the length and the song's credits (upstream 1.10). */
    onSongInfo: (() -> Unit)? = null,
    /**
     * Copies what the app logged while starting this track. Null everywhere
     * except the player, where "this track" means something.
     */
    onCopyLog: (() -> Unit)? = null,
    /** Opens the timing control offered only by the main player's menu. */
    onLyricsOffset: (() -> Unit)? = null,
    /**
     * True while a lookup for this track's album/artist ids is still in
     * flight, so it isn't yet known whether "Open album" and "Open artist"
     * belong on this sheet at all. Only the player ever opens a sheet before
     * it knows; everywhere else this is simply false, and the two rows behave
     * as before — present when the id is there, absent when it never was.
     */
    resolvingLinks: Boolean = false,
    /**
     * Where the rows are drawn. [SongActionsPresentation.Sheet] is the tinted
     * bottom sheet with its own track header; [SongActionsPresentation.Menu]
     * is only the rows, compact and in the theme's own colours, for the
     * popup a held row lifts into — see [HeldContextMenu], which draws the
     * held row itself above them.
     */
    presentation: SongActionsPresentation = SongActionsPresentation.Sheet,
) {
    var pickingSleepTimer by remember { mutableStateOf(false) }
    var aboutAlbum by remember { mutableStateOf(false) }
    var castingToRenderer by remember { mutableStateOf(false) }
    val menu = presentation == SongActionsPresentation.Menu
    // Read from the thumbnail the row that opened this sheet was already
    // showing, not a larger copy of it: the tint is a blur and a handful of
    // swatches, neither of which a bigger image improves, and going back for
    // one is what had the sheet opening grey and colouring in afterwards.
    //
    // The popup stays neutral instead: it floats over a blurred page rather
    // than sitting on the sleeve's own ground, and an accent pitched against
    // that tint is not guaranteed to read against the theme's surface.
    val palette = if (menu) {
        neutralMenuPalette()
    } else {
        // The cover of the song that is playing, not this track's own colours.
        com.cosmotune.ui.sheets.cosmoSheetPalette()
    }
    val liked = likeStatus == LikeStatus.LIKE
    val disliked = likeStatus == LikeStatus.DISLIKE
    // A local file or a finished download has no YouTube identity behind it to
    // rate, save, queue into a playlist, fetch again, or share a link for.
    val isOffline = song.localUri != null
    // Orbit: the sheet leads with its main actions as chips (Play next, Queue, the heart), and the rows below leave them out.
    val orbitChips = !menu
    val likeable = signedIn && !isOffline || com.cosmotune.providers.SourceLibraryStore.ownsTrack(song.videoId) || com.cosmotune.music.data.LocalFileRatings.owns(song.videoId)

    val rows: @Composable ColumnScope.() -> Unit = {
        // Leads the list whenever it's available: which recording is playing
        // is the one question that has to be answered before any of the rows
        // below mean anything — there is no point rating, queueing or
        // downloading the wrong version of a song.
        //
        // The two are never both present — one is offered for a track playing
        // a substituted copy, the other for a track held on YouTube's own —
        // and between them they are the whole of the choice, which is why they
        // sit in the same place under the same divider.
        if (onRollbackToOriginal != null || onUpgradeQuality != null || onToggleAudioVersion != null) {
            (onRollbackToOriginal ?: onUpgradeQuality)?.let {
                ActionRow(
                    icon = if (onRollbackToOriginal != null) {
                        Icons.AutoMirrored.Rounded.Undo
                    } else {
                        Icons.Rounded.HighQuality
                    },
                    label = stringResource(
                        if (onRollbackToOriginal != null) {
                            R.string.revert_to_original
                        } else {
                            R.string.upgrade_quality
                        },
                    ),
                    accent = palette.accent,
                    enabled = onRollbackToOriginal != null || !upgradeQualityInProgress,
                    onClick = it,
                )
            }
            // Which recording, not which quality — a different question from
            // the row above, so it sits right under it rather than merged
            // into it, but still ahead of the divider both share.
            onToggleAudioVersion?.let {
                ActionRow(
                    icon = if (isAudioVersion) Icons.Rounded.Videocam else CosmotuneIcons.MusicNote,
                    label = stringResource(
                        if (isAudioVersion) R.string.convert_to_video else R.string.convert_to_audio,
                    ),
                    accent = palette.accent,
                    onClick = it,
                )
            }
            GroupSeparator(palette)
        }

        com.cosmotune.ui.home.MusicFeedbackActions(song)
        if (likeable) {
            if (!orbitChips) ActionRow(
                icon = if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                label = if (liked) stringResource(R.string.remove_from_liked) else stringResource(R.string.like),
                tint = if (liked) palette.accent else null,
                accent = palette.accent,
                onClick = onToggleLike,
            )
            ActionRow(
                icon = if (disliked) Icons.Rounded.ThumbDown else Icons.Rounded.ThumbDownOffAlt,
                label = if (disliked) stringResource(R.string.undo_dislike) else stringResource(R.string.dislike),
                tint = if (disliked) palette.accent else null,
                accent = palette.accent,
                onClick = onToggleDislike,
            )
            GroupSeparator(palette)
        }
        val canAdd = signedIn && !isOffline && !com.cosmotune.providers.SourceLibraryStore.ownsTrack(song.videoId)
        if (canAdd) {
            ActionRow(
                icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                label = stringResource(R.string.add_to_playlist),
                accent = palette.accent,
                onClick = onAddToPlaylist,
            )
        }
        // Shown whenever there is a removal to make, signed in or not: a playlist imported onto the device has one too.
        onRemoveFromPlaylist?.let {
            ActionRow(
                icon = Icons.Rounded.PlaylistRemove,
                label = stringResource(R.string.remove_from_playlist),
                accent = palette.accent,
                onClick = it,
            )
        }
        if (canAdd || onRemoveFromPlaylist != null) GroupSeparator(palette)

        DownloadRow(song, palette, isOffline, onDownload)
        WebDavUploadRow(song, palette, isOffline, onUploadToWebDav)
        ActionRow(
            icon = Icons.Rounded.Radio,
            label = stringResource(R.string.start_radio),
            accent = palette.accent,
            onClick = onStartRadio,
        )
        // Keeps this artist out of AutoPlay, radio and Home (Settings, Look and colours, Blocked artists lets them back).
        val blockContext = androidx.compose.ui.platform.LocalContext.current
        com.cosmotune.music.data.recommendations.MusicBlocks.artistsOf(song).firstOrNull()?.takeIf { song.localUri == null }?.let { artist ->
            ActionRow(
                icon = Icons.Rounded.Block,
                label = "Don't play $artist",
                accent = palette.accent,
                onClick = {
                    com.cosmotune.ui.settings.cosmoLookSettings(blockContext).setArtistBlocked(artist, true)
                    android.widget.Toast.makeText(blockContext, "$artist won't play in AutoPlay, radio or Home", android.widget.Toast.LENGTH_SHORT).show()
                },
            )
        }
        if (!orbitChips) {
            ActionRow(
                icon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                label = stringResource(R.string.play_next),
                accent = palette.accent,
                onClick = onPlayNext,
            )
            ActionRow(
                icon = Icons.AutoMirrored.Rounded.QueueMusic,
                label = stringResource(R.string.add_to_queue),
                accent = palette.accent,
                onClick = onAddToQueue,
            )
        }
        when (val id = song.albumId) {
            null -> if (resolvingLinks) {
                LoadingActionRow(Icons.Rounded.Album, stringResource(R.string.open_album), palette)
            }
            else -> ActionRow(
                Icons.Rounded.Album,
                stringResource(R.string.open_album),
                accent = palette.accent,
            ) { onOpenAlbum(id) }
        }
        // A song by several artists offers each of them by name.
        val credited = com.cosmotune.music.data.model.CreditedArtists.openable(song)
        if (credited.size > 1) credited.take(4).forEach { artist ->
            ActionRow(Icons.Rounded.Person, "Open ${artist.name}", accent = palette.accent) { onOpenArtist(artist.browseId!!) }
        } else when (val id = song.artistId) {
            null -> if (resolvingLinks) {
                LoadingActionRow(Icons.Rounded.Person, stringResource(R.string.open_artist), palette)
            }
            else -> ActionRow(
                Icons.Rounded.Person,
                stringResource(R.string.open_artist),
                accent = palette.accent,
            ) { onOpenArtist(id) }
        }
        if (showSleepTimer) {
            ActionRow(
                icon = Icons.Rounded.Bedtime,
                label = stringResource(R.string.sleep_timer),
                value = sleepTimerStatus(),
                accent = palette.accent,
            ) { pickingSleepTimer = true }
        }
        // Deliberately outside the online-only block below. Local files and
        // completed downloads use the same player lyric clock (including
        // embedded synced lyrics), so they need this control just as much as
        // streamed songs do.
        onLyricsOffset?.let {
            ActionRow(
                icon = Icons.Rounded.Tune,
                label = stringResource(R.string.lyrics_offset),
                accent = palette.accent,
                onClick = it,
            )
        }
        // A DLNA / UPnP renderer on the network; see DlnaCastDialog.
        ActionRow(Icons.Rounded.Cast, "Play on a TV or speaker", accent = palette.accent) { castingToRenderer = true }
        if (castingToRenderer) {
            com.cosmotune.ui.extras.DlnaCastDialog(song, onDismiss = { castingToRenderer = false })
        }
        // Wikipedia's summary of the album; see AlbumAboutDialog.
        song.albumName?.takeIf { it.isNotBlank() }?.let { album ->
            ActionRow(Icons.Rounded.Info, "About this album", accent = palette.accent) { aboutAlbum = true }
            if (aboutAlbum) {
                com.cosmotune.ui.extras.AlbumAboutDialog(album, song.artist, onDismiss = { aboutAlbum = false })
            }
        }
        if (!isOffline) {
            onShare?.let {
                ActionRow(Icons.Rounded.Share, stringResource(R.string.share), accent = palette.accent, onClick = it)
            }
        } else {
            // A song kept on the phone has no link to share: its file goes instead.
            val shareContext = androidx.compose.ui.platform.LocalContext.current
            val shareScope = rememberCoroutineScope()
            ActionRow(Icons.Rounded.Share, "Share the file", accent = palette.accent, onClick = {
                shareScope.launch {
                    if (!com.cosmotune.music.share.LocalFileShare.share(shareContext, song)) {
                        android.widget.Toast.makeText(shareContext, "This file can't be read right now", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            })
        }
        onSongInfo?.let { ActionRow(Icons.Rounded.Info, "Song info", accent = palette.accent, onClick = it) }
        if (song.videoId.isNotBlank()) {
            ActionRow(Icons.Rounded.StarBorder, "Rate and tag", accent = palette.accent, onClick = { com.cosmotune.ui.sheets.SongTagging.open(song) })
        }
        // Last, and only from the player: it is about the track playing right
        // now rather than about the song as a thing in a library, and it is
        // the one row here nobody reaches for by accident.
        onCopyLog?.let {
            ActionRow(Icons.Rounded.BugReport, stringResource(R.string.copy_log), accent = palette.accent, onClick = it)
        }
    }

    if (menu) {
        CompositionLocalProvider(LocalActionRowStyle provides ActionRowStyle.Menu) {
            Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()), content = rows)
        }
        return
    }

    TintedSheet(palette = palette, imageUrl = song.thumbnailUrl, modifier = modifier) {
        if (pickingSleepTimer) {
            SleepTimerPicker(palette = palette, onBack = { pickingSleepTimer = false })
            return@TintedSheet
        }

        SheetTrackHeader(song, subtitleColor = palette.onBackgroundVariant)
        if (orbitChips) {
            com.cosmotune.ui.sheets.CosmoSheetChips(
                listOfNotNull(
                    com.cosmotune.ui.orbit.OrbitSheetChip(stringResource(R.string.play_next), Icons.AutoMirrored.Rounded.PlaylistPlay, stringResource(R.string.play_next), primary = true, onClick = onPlayNext),
                    com.cosmotune.ui.orbit.OrbitSheetChip("Queue", Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.add_to_queue), onClick = onAddToQueue),
                    if (likeable) com.cosmotune.ui.orbit.OrbitSheetChip(
                        null,
                        if (liked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        if (liked) stringResource(R.string.remove_from_liked) else stringResource(R.string.like),
                        on = liked,
                        onClick = onToggleLike,
                    ) else null,
                ),
            )
        } else {
            HorizontalDivider(thickness = 0.5.dp, color = palette.divider)
        }
        rows()
        Spacer(Modifier.height(24.dp))
    }
}

/** How [SongActionsSheet] is being presented. */
enum class SongActionsPresentation { Sheet, Menu }

/** Row density and layout, set by whichever surface the rows are drawn on. */
internal enum class ActionRowStyle { Sheet, Menu }

internal val LocalActionRowStyle = staticCompositionLocalOf { ActionRowStyle.Sheet }

/**
 * The popup's colours: the theme's own, so the menu reads the same in light and
 * dark whatever the artwork is. Shaped as an [ArtworkPalette] so every row below
 * takes it exactly as it takes a sleeve's.
 */
@Composable
private fun neutralMenuPalette(): ArtworkPalette {
    val scheme = MaterialTheme.colorScheme
    return remember(scheme) {
        ArtworkPalette(
            background = scheme.surfaceContainerHigh,
            wash = scheme.surfaceContainerHigh,
            elevated = scheme.surfaceContainerHighest,
            accent = scheme.primary,
            onBackground = scheme.onSurface,
            onBackgroundVariant = scheme.onSurfaceVariant,
            divider = scheme.onSurface.copy(alpha = 0.08f),
        )
    }
}

/**
 * The break between groups of rows: a hairline on the sheet, and on the popup
 * the thicker band iOS-style context menus use — a hairline between rows that
 * are only 44dp apart reads as a row border rather than as a new group.
 */
@Composable
private fun GroupSeparator(palette: ArtworkPalette) {
    com.cosmotune.ui.sheets.CosmoSheetGap(menu = LocalActionRowStyle.current == ActionRowStyle.Menu)
}

/**
 * A bottom sheet wearing the artwork's colours: the tint and its blurred wash
 * behind, the rounded top corners and the drag handle drawn over it.
 *
 * The corners and the handle are this composable's job rather than
 * `ModalBottomSheet`'s because the host has to pass a transparent container for
 * the wash to be visible at all — and a transparent container has nothing left
 * to clip or to hang a handle on.
 *
 * The row list is capped to a fraction of the screen and scrolls internally.
 * Left unbounded, a track with every optional row present — playlist removal,
 * revert, share, the log — runs past the bottom of the screen with no way to
 * reach what's cut off: a plain Column neither scrolls nor shrinks, so the
 * sheet just grows past the window and sits there stuck at full height.
 */
@Composable
private fun TintedSheet(
    palette: ArtworkPalette,
    imageUrl: String?,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    com.cosmotune.ui.sheets.CosmoSheetSurface(modifier = modifier, content = content)
}

private val SHEET_SHAPE = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

/**
 * One row carrying the whole life of a download: start it, watch it, cancel it,
 * and delete what it produced.
 *
 * A row rather than a screen because that is the size of the decision. The
 * files land in the device's own Music folder, which already has a manager
 * — the Files app — and building a second one inside this app would be
 * duplicating it in a worse place. What this app uniquely knows is which *song*
 * a file belongs to, and that is exactly what this row says.
 *
 * The state comes straight from [Downloads] rather than through the caller: it
 * changes while the sheet is open, and threading a flow through the sheet's
 * signature would buy nothing over reading it where it's drawn — the same
 * arrangement the sleep timer row already uses.
 */
@Composable
private fun DownloadRow(song: Song, palette: ArtworkPalette, isOffline: Boolean, onDownload: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val active by Downloads.active.collectAsStateWithLifecycle()
    val saved by Downloads.saved.collectAsStateWithLifecycle()

    // The record is a claim about a folder the user manages themselves, so it
    // is checked against the disk rather than trusted — re-checked whenever the
    // record for this track changes, which is what makes the row settle onto
    // "Saved" the moment a download finishes.
    //
    // Seeded with the record rather than with null so that moment isn't a
    // flicker: a finished download clears the running state and writes the
    // record in the same breath, and starting pessimistic would show "Download"
    // again for as long as the check off the main thread takes.
    val recorded = saved[song.videoId]
    val file by produceState(recorded?.let(Uri::parse), song.videoId, recorded) {
        value = Downloads.savedUri(context, song.videoId)
    }

    // A failure is worth stating once. Leaving it set would have the row still
    // reporting last week's dead connection the next time the sheet is opened.
    DisposableEffect(song.videoId) {
        onDispose { Downloads.dismissFailure(song.videoId) }
    }

    when (val state = Downloads.stateForTrack(song.videoId, active)) {
        is DownloadState.Queued -> ActionRow(
            icon = Icons.Rounded.Downloading,
            label = stringResource(R.string.queued),
            value = stringResource(R.string.cancel),
            accent = palette.accent,
        ) { Downloads.cancelTrack(song.videoId) }

        is DownloadState.Running -> ActionRow(
            icon = Icons.Rounded.Downloading,
            label = stringResource(R.string.download_notification_title),
            // Indeterminate until the first response names a length; a
            // stuck "0%" reads as broken where a bare label reads as starting.
            value = if (state.fraction > 0f) "${(state.fraction * 100).toInt()}%" else null,
            tint = palette.accent,
            accent = palette.accent,
        ) { Downloads.cancelTrack(song.videoId) }

        is DownloadState.Failed -> ActionRow(
            icon = Icons.Rounded.ErrorOutline,
            label = state.reason,
            value = stringResource(R.string.retry),
            // Not the artwork's colour: a failure has to stay legible as a
            // failure whatever the sleeve happens to be tinted.
            tint = MaterialTheme.colorScheme.error,
            accent = MaterialTheme.colorScheme.error,
            onClick = onDownload,
        )

        null -> if (file != null) {
            ActionRow(
                icon = Icons.Rounded.DownloadDone,
                label = stringResource(R.string.saved_to_downloads),
                value = stringResource(R.string.delete),
                tint = palette.accent,
                accent = palette.accent,
            ) { scope.launch { Downloads.delete(context, song.videoId) } }
        } else if (!isOffline) {
            ActionRow(
                icon = Icons.Rounded.Download,
                label = stringResource(R.string.download),
                accent = palette.accent,
                onClick = onDownload,
            )
        }
    }
    if ((file != null || Downloads.stateForTrack(song.videoId, active) != null) &&
        com.cosmotune.music.data.sources.SourceTrackKeys.parse(song.videoId)?.first?.startsWith("sflx-") == true) {
        ActionRow(icon = Icons.Rounded.Download, label = "Choose download quality", accent = palette.accent, onClick = onDownload)
    }
}

/**
 * Sends a device file to the WebDAV server. Sits beside the download row
 * because it is the same idea in the other direction — and like that row it
 * reads its state where it is drawn rather than threading it through the
 * sheet's signature.
 *
 * Shown only for readable local files. A track already on the server, or a
 * stream with no bytes on this device, has nothing to send up.
 */
@Composable
private fun WebDavUploadRow(
    song: Song,
    palette: ArtworkPalette,
    isOffline: Boolean,
    onUpload: (() -> Unit)?,
) {
    onUpload ?: return
    if (!isOffline || !WebDavUploads.isUploadable(song)) return
    val active by WebDavUploads.active.collectAsStateWithLifecycle()
    when (val state = active[song.videoId]) {
        is WebDavUploads.TrackState.Running -> ActionRow(
            icon = Icons.Rounded.FileUpload,
            label = stringResource(R.string.upload_to_webdav),
            value = "${(state.fraction * 100).toInt()}%",
            tint = palette.accent,
            accent = palette.accent,
            // In flight already; there is no cancel, so the row only reports.
            onClick = {},
        )
        is WebDavUploads.TrackState.Failed -> ActionRow(
            icon = Icons.Rounded.FileUpload,
            label = state.reason,
            value = stringResource(R.string.try_again),
            tint = MaterialTheme.colorScheme.error,
            accent = MaterialTheme.colorScheme.error,
            onClick = onUpload,
        )
        else -> ActionRow(
            icon = Icons.Rounded.FileUpload,
            label = stringResource(R.string.upload_to_webdav),
            accent = palette.accent,
            onClick = onUpload,
        )
    }
}

/** End of track or a duration, plus a way out once one is running. */
@Composable
private fun SleepTimerPicker(palette: ArtworkPalette, onBack: () -> Unit) {
    val chosen by SleepTimer.minutes.collectAsStateWithLifecycle()
    val afterTrack by SleepTimer.afterTrack.collectAsStateWithLifecycle()
    val songsLeft by SleepTimer.songCount.left.collectAsStateWithLifecycle()
    val countdown = sleepTimerCountdown()

    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 22.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.sleep_timer),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = when {
                        countdown != null -> stringResource(R.string.pause_countdown, countdown)
                        songsLeft != null -> "Pauses after $songsLeft more songs"
                        afterTrack -> stringResource(R.string.pause_after_song)
                        else -> stringResource(R.string.pause_after_a_while)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = palette.divider)

        // Finishing the song is the one people reach for at the end of a
        // listen, so it leads rather than sitting under the durations.
        SleepOption(
            label = stringResource(R.string.after_this_song),
            selected = afterTrack,
            accent = palette.accent,
        ) {
            SleepTimer.startAfterTrack()
            onBack()
        }
        com.cosmotune.ui.sleep.SleepSongCount.CHOICES.forEach { songs ->
            SleepOption(label = "After $songs songs", selected = false, accent = palette.accent) {
                SleepTimer.startAfterSongs(songs)
                onBack()
            }
        }
        SleepTimer.PRESETS.forEach { minutes ->
            SleepOption(
                label = if (minutes == 60) {
                    stringResource(R.string.one_hour)
                } else {
                    pluralStringResource(R.plurals.minute_count, minutes, minutes)
                },
                selected = minutes == chosen,
                accent = palette.accent,
            ) {
                SleepTimer.start(minutes)
                onBack()
            }
        }
        if (countdown != null || afterTrack || songsLeft != null) {
            ActionRow(Icons.Rounded.Add, stringResource(R.string.extend_sleep_timer, SleepTimer.EXTEND_MINUTES), accent = palette.accent) {
                SleepTimer.extend()
            }
        }
        if (chosen != null || afterTrack) {
            ActionRow(Icons.Rounded.Close, stringResource(R.string.turn_off_timer), accent = palette.accent) {
                SleepTimer.cancel()
                onBack()
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SleepOption(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                Icons.Rounded.Check,
                contentDescription = stringResource(R.string.running),
                tint = accent,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/** What the sleep timer row shows on the right, or null when none is armed. */
@Composable
private fun sleepTimerStatus(): String? {
    val afterTrack by SleepTimer.afterTrack.collectAsStateWithLifecycle()
    // "23:41 left" while one counts, so the row keeps saying the timer is on.
    return sleepTimerCountdown()?.let { stringResource(R.string.sleep_time_left, it) }
        ?: stringResource(R.string.after_this_song).takeIf { afterTrack }
}

/** Live "m:ss" until the sleep timer fires, or null when none is running. */
@Composable
private fun sleepTimerCountdown(): String? {
    val deadline by SleepTimer.deadline.collectAsStateWithLifecycle()
    val remaining by produceState<Long?>(initialValue = SleepTimer.remainingMs(), deadline) {
        while (deadline != null) {
            value = SleepTimer.remainingMs()
            delay(1_000)
        }
        value = null
    }
    return remaining?.let {
        val seconds = it / 1000
        "%d:%02d".format(Locale.ROOT, seconds / 60, seconds % 60)
    }
}

/**
 * One line of a bottom sheet's menu. Shared with the playlist picker so the
 * two sheets read as the same control rather than as two lists that happen to
 * look alike.
 *
 * [tint] is for rows whose icon carries state — a filled heart on a liked
 * track — and is otherwise the ordinary foreground. [accent] colours the
 * trailing [value], and defaults to the app's own red: a sheet tinted from
 * artwork passes the artwork's accent instead, so the row belongs to the sheet
 * it is drawn on.
 */
@Composable
internal fun ActionRow(
    icon: ImageVector,
    label: String,
    value: String? = null,
    tint: Color? = null,
    accent: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    com.cosmotune.ui.sheets.CosmoActionRow(icon = icon, label = label, value = value, tint = tint, enabled = enabled, menu = LocalActionRowStyle.current == ActionRowStyle.Menu, onClick = onClick)
}

/**
 * Stands in for [ActionRow] while whether it belongs on the sheet at all is
 * still unknown — "Open album" or "Open artist" before the lookup for their
 * ids has come back. A spinner rather than the row simply being missing, so
 * it doesn't read as decided against until it actually is.
 */
@Composable
private fun LoadingActionRow(icon: ImageVector, label: String, palette: ArtworkPalette) {
    val menu = LocalActionRowStyle.current == ActionRowStyle.Menu
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (menu) {
                    Modifier.heightIn(min = 46.dp).padding(horizontal = 18.dp, vertical = 11.dp)
                } else {
                    Modifier.padding(horizontal = 22.dp, vertical = 15.dp)
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = palette.onBackground.copy(alpha = 0.4f),
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(18.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = palette.onBackground.copy(alpha = 0.4f),
            modifier = Modifier.weight(1f),
        )
        CircularProgressIndicator(
            color = palette.onBackgroundVariant,
            strokeWidth = 2.dp,
            modifier = Modifier.size(16.dp),
        )
    }
}

/**
 * The track a sheet is about, drawn at its head. Shared by the actions menu
 * and the playlist picker, which is the same track two taps later.
 *
 * [subtitleColor] exists because the two sheets stand on different ground: the
 * picker's is the flat theme background, where the usual dim grey is right,
 * while the actions sheet is tinted from this very artwork and needs the
 * credit brighter to stay off the wash.
 */
@Composable
internal fun SheetTrackHeader(
    song: Song,
    modifier: Modifier = Modifier,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    com.cosmotune.ui.sheets.CosmoSheetHeader(title = song.title, subtitle = song.artist, imageUrl = song.thumbnailUrl, modifier = modifier, explicit = song.isExplicit == true)
}

/** The heading over a sheet's second half — "Add to playlist". */
@Composable
internal fun SheetHeading(text: String) {
    com.cosmotune.ui.sheets.CosmoSheetHeading(text = text)
}
