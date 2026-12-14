package com.cosmotune.video.ui.library

import com.cosmotune.video.ui.blocks.VideoPageHeading
import com.cosmotune.video.ui.blocks.ThumbnailFrame
import com.cosmotune.video.resources.video_library_play_later
import com.cosmotune.video.resources.video_library_none
import com.cosmotune.video.resources.video_library_label
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.OrbitPlaces
import com.cosmotune.ui.orbit.OrbitPlaceIcon
import com.cosmotune.ui.orbit.OrbitPlace
import com.cosmotune.ui.orbit.PlaceTint
import com.cosmotune.ui.orbit.OrbitPicturePlay
import com.cosmotune.ui.components.CoverImage
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import com.cosmotune.video.ui.blocks.VideoSectionHeading
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.video.graph.LocalVideoGraph
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.nav.VideoRoute
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_channels
import com.cosmotune.video.resources.video_count_videos
import com.cosmotune.video.resources.video_downloads
import com.cosmotune.video.resources.video_history
import com.cosmotune.video.resources.video_liked
import com.cosmotune.video.resources.video_local_title
import com.cosmotune.video.resources.video_new_playlist
import com.cosmotune.video.resources.video_saved_playlists
import com.cosmotune.video.resources.video_watch_later
import com.cosmotune.video.resources.video_your_playlists
import com.cosmotune.video.ui.VideoIcons
import com.cosmotune.video.ui.actions.NewPlaylistDialog
import com.cosmotune.video.ui.actions.rememberDownloadedIds
import com.cosmotune.video.ui.actions.rememberVideoActions
import com.cosmotune.video.ui.blocks.VideoActionsSheet
import com.cosmotune.video.ui.blocks.VideoSheetContext
import com.cosmotune.video.ui.local.rememberLocalRecentStore
import com.cosmotune.video.ui.account.VideoAccountSheet
import com.cosmotune.video.ui.shell.LocalVideoNavigator
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import com.cosmotune.music.sharedui.resources.library
import com.cosmotune.music.sharedui.resources.Res as SharedRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.padding
import com.cosmotune.music.sharedui.resources.show_all
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.theme.CosmoSpacing

/**
 * The Library tab (board frame 5), top to bottom: the title with the plus that makes a playlist; the account; one row of chips with
 * their counts (Liked, Downloads, Local videos, Channels, Saved playlists), each opening its page; then History, Watch later and the
 * playlists as rows, the first two with Show all. Settings and Import and export are in the profile drawer, not here. [contentPadding]
 * and [wide] are the nav host's.
 */
@Composable
fun LibraryPage(contentPadding: PaddingValues, wide: Boolean) {
    val graph = LocalVideoGraph.current
    val library = graph.library
    val navigator = LocalVideoNavigator.current
    val actions = rememberVideoActions()
    val history by library.history.collectAsState()
    val watchLater by library.watchLater.collectAsState()
    val liked by library.liked.collectAsState()
    val subscriptions by library.subscriptions.collectAsState()
    val saved by library.savedPlaylists.collectAsState()
    val playlists by library.playlists.collectAsState()
    // A running download reports its progress all the time: the page reads only which videos there are.
    val downloads by remember(graph.downloads) { graph.downloads.downloads.distinctUntilChanged { a, b -> a.map { it.item.id } == b.map { it.item.id } } }
        .collectAsState(graph.downloads.downloads.value)
    val downloadCount = downloads.size
    val downloadedIds by rememberDownloadedIds()
    val localCount = rememberLocalRecentStore().entries.collectAsState().value.size


    var newPlaylist by rememberSaveable { mutableStateOf(false) }
    var sheetFor by remember { mutableStateOf<VideoItem?>(null) }

    val none = stringResource(Res.string.video_library_none)
    // The parts of the library, each a small door on its own colour with the first picture inside it and how many it holds.
    @Composable
    fun part(count: Int, noun: String? = null): String = if (count <= 0) none else noun ?: pluralStringResource(Res.plurals.video_count_videos, count, count)
    val places = listOf(
        LibraryLink(CosmoIcons.HeartFill, Res.string.video_liked, part(liked.size), liked.firstOrNull()?.thumbnailUrl, PlaceTint.Rose, VideoRoute.Liked),
        LibraryLink(CosmoIcons.Download, Res.string.video_downloads, part(downloadCount), downloads.firstOrNull()?.item?.thumbnailUrl, PlaceTint.Green, VideoRoute.Downloads),
        LibraryLink(VideoIcons.Subscriptions, Res.string.video_channels, part(subscriptions.size, subscriptions.size.toString()), subscriptions.firstOrNull()?.avatarUrl, PlaceTint.Brown, VideoRoute.Channels, round = true),
        LibraryLink(VideoIcons.Bookmark, Res.string.video_saved_playlists, part(saved.size, saved.size.toString()), saved.firstOrNull()?.thumbnailUrl, PlaceTint.Teal, VideoRoute.SavedPlaylists),
        LibraryLink(CosmoIcons.Video, Res.string.video_local_title, part(localCount), null, PlaceTint.Blue, VideoRoute.LocalFiles),
    )
    // "237 videos": everything kept, each video once.
    val total = remember(liked, watchLater, playlists, downloads) {
        val ids = HashSet<String>()
        liked.mapTo(ids) { it.id }; watchLater.mapTo(ids) { it.id }; downloads.mapTo(ids) { it.item.id }
        playlists.forEach { list -> list.items.mapTo(ids) { it.id } }
        ids.size
    }

    val account = graph.account
    val accountState by account.state.collectAsState()
    var accountSheet by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // The newest of History and Watch later as rows, each section opening its page.
    val recent = remember(history) { history.take(ROWS_MAX).map { it.item } }
    val recentFractions = remember(history) { LibraryPlan.fractions(history.take(ROWS_MAX)) }
    val fonts = orbitFonts()
    val look = orbitLook()

    LibraryList(contentPadding, wide) { cell ->
        item(key = "heading") {
            val label = if (total > 0) pluralStringResource(Res.plurals.video_count_videos, total, total) else stringResource(Res.string.video_library_label)
            VideoPageHeading(stringResource(SharedRes.string.library), label, cell) {
                OrbitAction(CosmoIcons.Plus, stringResource(Res.string.video_new_playlist), { newPlaylist = true })
            }
        }
        item(key = "you") {
            YouHeader(accountState, onSignIn = { scope.launch { account.signInRequest() } }, onAccount = { accountSheet = true }, modifier = cell)
        }
        if ((accountState as? com.cosmotune.video.account.AccountState.SignedIn)?.expired == true) {
            item(key = "account-expired") { com.cosmotune.video.ui.account.AccountExpiredNotice(cell) }
        }
        if (watchLater.isNotEmpty()) item(key = "later") {
            WatchLaterCard(watchLater, onOpen = { navigator.push(VideoRoute.WatchLater) }, onPlay = { actions.play(watchLater.first(), watchLater) },
                modifier = cell.padding(horizontal = CosmoSpacing.margin).padding(top = 8.dp))
        }
        item(key = "places") {
            OrbitPlaces(
                places.map { place ->
                    { m: Modifier ->
                        OrbitPlace(stringResource(place.title), place.line, place.tint, fonts, look, onClick = { navigator.push(place.route) }, modifier = m) {
                            if (place.picture != null) CoverImage(place.picture, 44.dp, if (place.round) 22.dp else 12.dp, shadow = false) else OrbitPlaceIcon(place.icon, look)
                        }
                    }
                },
                columns = if (wide) 3 else 2,
                modifier = cell.padding(horizontal = CosmoSpacing.margin).padding(top = 8.dp).testTag("video:library:places"),
            )
        }
        if (recent.isNotEmpty()) {
            item(key = "history:header") {
                VideoSectionHeading(stringResource(Res.string.video_history), cell, onSeeAll = { navigator.push(VideoRoute.History) }, seeAllLabel = stringResource(SharedRes.string.show_all))
            }
            items(recent.take(ROWS_SHOWN), key = { "history:" + it.id }) { item ->
                LibraryVideoRow(item, onClick = { actions.play(item, recent) }, onMore = { sheetFor = item }, wide = wide, modifier = cell,
                    watchedFraction = recentFractions[item.id], downloaded = item.id in downloadedIds)
            }
        }
        if (playlists.isNotEmpty()) {
            item(key = "playlists:header") {
                VideoSectionHeading(stringResource(Res.string.video_your_playlists), cell)
            }
            items(playlists, key = { "playlist:" + it.id }) { playlist ->
                val count = playlist.items.size
                OrbitInfoRow(
                    title = playlist.name,
                    onClick = { navigator.push(VideoRoute.LocalPlaylist(playlist.id)) },
                    modifier = cell,
                    subtitle = pluralStringResource(Res.plurals.video_count_videos, count, count),
                    cover = LibraryPlan.coverOf(playlist),
                    icon = CosmoIcons.List,
                )
            }
        }
    }

    if (accountSheet) {
        VideoAccountSheet(
            state = accountState,
            onSignIn = { scope.launch { account.signInRequest() } },
            onSwitch = { id -> scope.launch { account.switchAccount(id) } },
            onSignOut = { scope.launch { account.signOut() } },
            onDismiss = { accountSheet = false },
        )
    }
    if (newPlaylist) {
        NewPlaylistDialog(
            onCreate = { name ->
                library.createPlaylist(name)
                newPlaylist = false
            },
            onDismiss = { newPlaylist = false },
        )
    }
    sheetFor?.let { video ->
        VideoActionsSheet(
            item = video,
            context = VideoSheetContext.DEFAULT,
            onAction = { action -> actions.handle(video, action, VideoSheetContext.DEFAULT, list = recent) },
            onDismiss = { sheetFor = null },
            downloaded = video.id in downloadedIds,
        )
    }
}

/** How many videos of History and Watch later the page reads, and how many rows of each it shows. */
private const val ROWS_MAX = 12
private const val ROWS_SHOWN = 3

/** One of the Library's places: its icon, its name, how much it holds, the first picture in it, its colour and the page it opens. */
@Immutable
private data class LibraryLink(val icon: ImageVector, val title: StringResource, val line: String, val picture: String?, val tint: Color, val route: VideoRoute, val round: Boolean = false)

/**
 * The page's one large card: Watch later in the colour of its first video, its next pictures fanned out at the end, and play, which
 * plays the list from the top. A tap anywhere else opens the list.
 */
@Composable
private fun WatchLaterCard(items: List<VideoItem>, onOpen: () -> Unit, onPlay: () -> Unit, modifier: Modifier = Modifier) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val (fill, ink) = coverFill(items.first().thumbnailUrl, "later")
    val (second, _) = coverFill(items.getOrNull(1)?.thumbnailUrl, "later:second")
    val shape = RoundedCornerShape(26.dp)
    Box(
        modifier.fillMaxWidth().height(132.dp).clip(shape).background(Brush.linearGradient(listOf(fill, if (items.size > 1) second else fill)))
            .clickable(role = Role.Button, onClick = onOpen).testTag("video:library:later"),
    ) {
        Row(Modifier.align(Alignment.TopEnd).padding(12.dp), horizontalArrangement = Arrangement.spacedBy((-34).dp)) {
            items.take(3).asReversed().forEach { item ->
                ThumbnailFrame(item.thumbnailUrl, Modifier.size(96.dp, 54.dp).border(2.dp, look.ground.copy(alpha = 0.35f), RoundedCornerShape(14.dp)), RoundedCornerShape(14.dp))
            }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 16.dp, bottom = 14.dp, end = 76.dp)) {
            Text(stringResource(Res.string.video_watch_later), style = fonts.section, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(pluralStringResource(Res.plurals.video_count_videos, items.size, items.size), style = fonts.body, color = ink.copy(alpha = 0.82f), maxLines = 1)
        }
        OrbitPicturePlay(stringResource(Res.string.video_library_play_later), onPlay, Modifier.align(Alignment.BottomEnd).padding(12.dp))
    }
}
