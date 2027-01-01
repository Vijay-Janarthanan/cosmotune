/*
 * Source: FORK.md companion source record TV-0030
 * Adaptations recorded in tv/UPSTREAM_IMPORT.json; authors credited in NOTICE.md.
 */
package com.cosmotune.music.ui.tv.screens

import com.cosmotune.music.playback.rememberLivePlayhead
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import com.cosmotune.music.data.model.BrowseType
import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.UiState
import com.cosmotune.music.data.model.PlaybackSourceType
import com.cosmotune.music.data.listentogether.ListenTogether
import com.cosmotune.music.data.canvas.AppleArtistArtRepository
import com.cosmotune.music.data.recommendations.DiscoveryFeed
import com.cosmotune.music.data.recommendations.MusicCandidateService
import com.cosmotune.music.data.recommendations.MusicDiscoveryContext
import com.cosmotune.music.data.recommendations.MusicBlocks
import com.cosmotune.music.data.spotify.LocalPlaylistStore
import com.cosmotune.music.playback.QueueCoordinator
import com.cosmotune.music.playback.QueueSource
import com.cosmotune.music.playback.HOME_MIX_ID
import com.cosmotune.ui.home.HomeMusicQueue
import com.cosmotune.music.playback.playSongs
import com.cosmotune.music.ui.MainViewModel
import com.cosmotune.music.ui.tv.components.TvActivityIndicator
import com.cosmotune.music.ui.tv.components.TvButton
import com.cosmotune.music.ui.tv.components.TvColourCard
import com.cosmotune.music.ui.tv.components.TvTabIcon
import com.cosmotune.music.playback.PlayerState
import com.cosmotune.music.ui.tv.player.formatClock
import com.cosmotune.music.ui.tv.components.TvChromeScrollEffect
import com.cosmotune.music.ui.tv.components.TvEmptyState
import com.cosmotune.music.ui.tv.components.TvErrorState
import com.cosmotune.music.ui.tv.components.ProvideTvFeedScrolling
import com.cosmotune.music.ui.tv.components.RowTop
import com.cosmotune.music.ui.tv.components.TvLockup
import com.cosmotune.music.ui.tv.components.TvShelf
import com.cosmotune.music.ui.tv.components.TvShelfPlaceholder
import com.cosmotune.music.ui.tv.dialogs.TvSongMenu
import com.cosmotune.music.ui.tv.theme.TvDimensions
import com.cosmotune.ui.components.CosmoIcons
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun TvHomeScreen(
    viewModel: MainViewModel,
    mediaController: MediaController?,
    playerState: PlayerState,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    onNavigateToNowPlaying: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val homeState by viewModel.home.collectAsState()
    val explore by viewModel.explore.collectAsState()
    val library by viewModel.library.collectAsState()
    val region by com.cosmotune.music.data.recommendations.DiscoveryPreferences.state.collectAsState()
    val moodMixes = com.cosmotune.ui.home.rememberMoodMixes(explore, region)
    val pins by com.cosmotune.music.data.settings.AppSettings.pinnedPlaylists.collectAsState()
    val libraryItems = (library as? UiState.Success)?.data?.shelves.orEmpty().flatMap { it.items }.associateBy { it.browseId }
    val pinned = pins.mapNotNull(libraryItems::get)
    val local = listOfNotNull(
        pinned.takeIf { it.isNotEmpty() }?.let { HomeShelf("Pinned playlists", it) },
        moodMixes.takeIf { it.isNotEmpty() }?.let { HomeShelf("Mood mixes", it) },
    )
    val loadingMore by viewModel.homeLoadingMore.collectAsState()
    val scope = rememberCoroutineScope()
    var menuSong by remember { mutableStateOf<Song?>(null) }

    val party by ListenTogether.state.collectAsState()
    val playlists by LocalPlaylistStore.playlists.collectAsState()
    val history by viewModel.history.collectAsState()
    val signedIn by viewModel.signedIn.collectAsState()
    LaunchedEffect(signedIn) { if (signedIn && history is UiState.Loading) viewModel.loadHistory() }
    val files = androidx.compose.ui.platform.LocalContext.current.filesDir
    val followed = com.cosmotune.ui.home.rememberFollowedMusicArtists(java.io.File(files, "cosmotune-listening.json"), Unit)
    val personal by produceState(emptyList<HomeShelf>(), region, library, history, playlists, followed, homeState) {
        value = withContext(Dispatchers.Default) {
            val page = (library as? UiState.Success)?.data
            val liked = page?.likedSongs.orEmpty()
            MusicCandidateService.updateContext(MusicDiscoveryContext(
                library = liked + page?.librarySongs.orEmpty() + playlists.flatMap { it.songs },
                history = (history as? UiState.Success)?.data.orEmpty(),
                likedIds = liked.mapTo(HashSet()) { it.videoId },
                followedArtists = followed,
            ))
            DiscoveryFeed.personalShelves(region)
        }
    }
    val allShelves = remember(homeState, personal, region, local) {
        DiscoveryFeed.homeShelves((homeState as? UiState.Success)?.data.orEmpty(), personal, region).mapNotNull { shelf ->
            val items = shelf.items.filter { it.song?.let(MusicBlocks::allows) != false }.distinctBy { it.itemKey() }
            if (items.isEmpty()) null else shelf.copy(items = items)
        } + local
    }
    val preferences = com.cosmotune.ui.settings.rememberCosmoLookSettings()
    val order by preferences.homeOrder.collectAsState()
    val hidden by preferences.hiddenHome.collectAsState()
    LaunchedEffect(allShelves) { preferences.rememberFeed(allShelves) }
    val shelves = remember(allShelves, order, hidden) {
        order.sorted(allShelves.filter { it.preferenceKey !in hidden && it.title !in hidden }) { it.preferenceKey }
    }
    val queue = HomeMusicQueue.from(playerState.queue, playerState.queueIndex, party.inParty) { index ->
        if (!party.controlsLocked) mediaController?.let { QueueCoordinator.jumpToQueueItem(it, index, playerState.queue) }
        onNavigateToNowPlaying()
    }
    val onPlaySong: (Song) -> Unit = { song ->
        if (!party.controlsLocked) {
            scope.launch { mediaController?.playSongs(listOf(song), 0) }
            onNavigateToNowPlaying()
        }
    }
    val pick = remember(shelves, party.inParty) { tvHomePick(shelves, allowMix = !party.inParty) }
    TvShelfFeed(
        shelves = shelves,
        loadingMore = loadingMore,
        onNearEnd = { if (homeState is UiState.Success) viewModel.loadMoreHome() },
        onPlaySong = onPlaySong,
        onSongMenu = { menuSong = it },
        onNavigateToDetail = onNavigateToDetail,
        picksFirst = true,
        playingId = playerState.song?.videoId,
        modifier = modifier,
        headerUnderTabs = playerState.song != null || pick != null,
        header = {
            Column {
                TvHomeCard(
                    playerState = playerState,
                    pick = pick,
                    canControl = mediaController != null && !party.controlsLocked,
                    onOpenNowPlaying = onNavigateToNowPlaying,
                    onMenu = { menuSong = it },
                    onTogglePlay = { if (!party.controlsLocked) mediaController?.let { if (it.isPlaying) it.pause() else it.play() } },
                    onOpenItem = { feature ->
                        if (feature.mix.isNotEmpty() && !party.inParty && !party.controlsLocked) {
                            val result = QueueCoordinator.buildContextQueue(playerState.queue, playerState.queueIndex, feature.mix, 0,
                                QueueSource("Your mix", PlaybackSourceType.HOME, HOME_MIX_ID))
                            scope.launch { mediaController?.playSongs(result.timeline, result.startIndex) }
                            onNavigateToNowPlaying()
                        } else openShelfItem(feature.item, onPlaySong, onNavigateToDetail)
                    },
                )
                Box(Modifier.padding(horizontal = TvDimensions.SafeMarginHorizontal)) {
                    TvMusicDiscovery(queue) { viewModel.loadHome() }
                }
                if (shelves.isEmpty()) when (val state = homeState) {
                    UiState.Loading -> TvShelfPlaceholder()
                    is UiState.Error -> TvErrorState(state.message, { viewModel.loadHome() })
                    is UiState.Success -> TvEmptyState("Nothing here yet", "Choose a region or try refreshing your recommendations.",
                        action = { com.cosmotune.music.ui.tv.components.TvButton("Refresh", { viewModel.loadHome() }) })
                }
            }
        },
    )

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

/** Pair the label with the exact item (or queue) that Select will open. */
internal data class TvHomePick(val item: ShelfItem, val label: String, val action: String, val mix: List<Song>)

internal fun tvHomePick(shelves: List<HomeShelf>, allowMix: Boolean): TvHomePick? {
    for (shelf in shelves) {
        val item = shelf.items.firstOrNull { it.song != null || !it.videoId.isNullOrBlank() || !it.browseId.isNullOrBlank() }
            ?: continue
        val mix = if (allowMix && shelf.sourceId?.startsWith("discovery:mix:") == true) {
            shelf.items.mapNotNull { it.song }.takeIf { it.size > 1 && it.first() == item.song }.orEmpty()
        } else emptyList()
        val action = when {
            mix.isNotEmpty() -> "Play mix"
            item.toSong() != null -> "Play song"
            else -> when (browseTypeOf(item.browseId.orEmpty())) {
                BrowseType.ALBUM -> "View album"
                BrowseType.PLAYLIST -> "View playlist"
                BrowseType.ARTIST -> "View artist"
                else -> "Open"
            }
        }
        return TvHomePick(item, shelf.title.ifBlank { "For you" }, action, mix)
    }
    return null
}

@Composable
private fun TvHomeCard(
    playerState: PlayerState,
    pick: TvHomePick?,
    canControl: Boolean,
    onOpenNowPlaying: () -> Unit,
    onTogglePlay: () -> Unit,
    onMenu: (Song) -> Unit,
    onOpenItem: (TvHomePick) -> Unit,
) {
    val song = playerState.song
    if (song != null) {
        val position = playerState.position
        val duration = playerState.durationMs
        val head = rememberLivePlayhead(position, playerState.isPlaying)
        val second by remember(position) { derivedStateOf { position.positionMs / 1000L } }
        val state = if (playerState.isPlaying) "Now playing" else "Continue listening"
        val radio = song.videoId.startsWith("podio:radio:")
        TvColourCard(
            cover = song.thumbnailUrl,
            backdrop = remember(song.artist) { AppleArtistArtRepository.cached(song.artist)?.heroUrl }
                .takeUnless { song.videoId.startsWith("podio:") },
            key = song.videoId,
            label = if (!radio && duration > 0) "$state  ·  ${formatClock(second * 1000L)} / ${formatClock(duration)}" else state,
            title = song.title,
            subtitle = song.artist,
            action = if (playerState.isPlaying) "Pause" else if (radio) "Listen live" else "Resume",
            actionIcon = if (playerState.isPlaying) CosmoIcons.Pause else CosmoIcons.Play,
            onAction = onTogglePlay,
            actionEnabled = canControl,
            progress = if (!radio && duration > 0) ({ head.fraction(duration) }) else null,
            underTabs = true,
        ) {
            TvButton("Now playing", onOpenNowPlaying, icon = CosmoIcons.Expand)
            if (!song.videoId.startsWith("podio:")) {
                TvTabIcon(CosmoIcons.More, "Song actions", selected = false, onClick = { onMenu(song) })
            }
        }
    } else if (pick != null) {
        val item = pick.item
        val track = item.toSong()
        TvColourCard(
            cover = item.thumbnailUrl ?: track?.thumbnailUrl,
            backdrop = remember(track?.artist) { track?.let { AppleArtistArtRepository.cached(it.artist)?.heroUrl } },
            key = item.itemKey(),
            label = pick.label,
            title = item.title,
            subtitle = item.subtitle,
            action = pick.action,
            actionIcon = if (track == null) CosmoIcons.ChevronRight else CosmoIcons.Play,
            actionEnabled = track == null || canControl,
            onAction = { onOpenItem(pick) },
            underTabs = true,
        ) {
            if (track != null) TvTabIcon(CosmoIcons.More, "Song actions", selected = false, onClick = { onMenu(track) })
        }
    }
}

/** Placeholder shelves while a feed loads. */
@Composable
internal fun TvShelvesLoading(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(top = TvDimensions.ContentTop + 6.dp),
        verticalArrangement = Arrangement.spacedBy(TvDimensions.ShelfSpacing),
    ) {
        TvShelfPlaceholder(width = 160.dp, count = 5)
        TvShelfPlaceholder()
    }
}

/**
 * A vertical run of shelves under the chips — Home, an Explore category, an
 * artist's releases: rows of discs, one row in focus at a time. With
 * [picksFirst] the first shelf is the quick picks, a little smaller and closer
 * together, as the board draws them. [playingId]'s disc wears the orbit.
 */
@Composable
internal fun TvShelfFeed(
    shelves: List<HomeShelf>,
    onPlaySong: (Song) -> Unit,
    onSongMenu: (Song) -> Unit,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    modifier: Modifier = Modifier,
    picksFirst: Boolean = false,
    loadingMore: Boolean = false,
    onNearEnd: (() -> Unit)? = null,
    playingId: String? = null,
    header: (@Composable () -> Unit)? = null,
    headerUnderTabs: Boolean = false,
) {
    val listState = rememberLazyListState()
    TvChromeScrollEffect(listState)

    if (onNearEnd != null) {
        val nearEnd by remember(listState) {
            derivedStateOf {
                val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                last >= listState.layoutInfo.totalItemsCount - 3
            }
        }
        LaunchedEffect(nearEnd, shelves.size) { if (nearEnd) onNearEnd() }
    }

    // Where every focused shelf's discs stop: where the first shelf's rest when the
    // page is at its top (ContentTop, a header such as Home's colour card, the
    // shelf title's line, the row's own top padding), so focusing the first shelf
    // keeps the card above it in view. Never so low that a shelf and its captions
    // would not fit under it.
    val density = LocalDensity.current
    var headerHeight by remember { mutableStateOf(0.dp) }
    val gap = TvDimensions.ShelfSpacing - 11.dp
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
    val top = if (headerUnderTabs) 0.dp else TvDimensions.ContentTop
    val natural = top + (if (headerHeight > 0.dp) headerHeight + gap else 0.dp) + 27.dp + RowTop
    val anchor = natural.coerceAtMost(maxHeight - 230.dp).coerceAtLeast(TvDimensions.ContentTop + 38.dp)
    ProvideTvFeedScrolling(anchor = anchor) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = top, bottom = 45.dp),
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        if (header != null) {
            item(key = "header", contentType = "header") {
                Box(Modifier.onSizeChanged { headerHeight = with(density) { it.height.toDp() } }) { header() }
            }
        }
        itemsIndexed(
            items = shelves,
            key = { index, shelf -> "${shelf.title}#$index" },
            contentType = { index, shelf ->
                when {
                    picksFirst && index == 0 -> "picks"
                    shelf.isArtistShelf() -> "artists"
                    else -> "lockups"
                }
            },
        ) { index, shelf ->
            val expandScope = rememberCoroutineScope()
            var page by remember(shelf) { mutableStateOf(shelf) }
            var pending by remember(shelf) { mutableStateOf(false) }
            var retry by remember(shelf) { mutableStateOf(false) }
            val more = if (page.providerPage != null) ShelfItem(
                if (pending) "Loading…" else if (retry) "Retry" else "Show all", shelf.title, null, null, null) else null
            val displayed = if (more == null) page.items else page.items + more
            val onItem: (ShelfItem) -> Unit = { item ->
                if (item !== more) openShelfItem(item, onPlaySong, onNavigateToDetail)
                else if (!pending) {
                    pending = true
                    expandScope.launch {
                        try {
                            page = com.cosmotune.providers.ProviderHome.expand(shelf)
                            retry = page.providerPage != null
                        } finally { pending = false }
                    }
                }
            }
            val onItemMenu: (ShelfItem) -> (() -> Unit)? = { item ->
                item.toSong()?.let { song -> { onSongMenu(song) } }
            }
            when {
                picksFirst && index == 0 -> TvShelf(
                    title = shelf.title,
                    subtitle = shelf.subtitle.takeIf { it.isNotBlank() },
                    items = displayed,
                    key = { it.itemKey() },
                    spacing = 22.dp,
                ) { item ->
                    TvLockup(
                        title = item.title,
                        subtitle = item.subtitle,
                        artworkUrl = item.thumbnailUrl,
                        width = 112.dp,
                        now = item.videoId != null && item.videoId == playingId,
                        onClick = { onItem(item) },
                        onLongClick = onItemMenu(item),
                    )
                }
                shelf.isArtistShelf() -> TvShelf(
                    title = shelf.title,
                    subtitle = shelf.subtitle.takeIf { it.isNotBlank() },
                    items = displayed,
                    key = { it.itemKey() },
                ) { item ->
                    TvLockup(
                        title = item.title,
                        subtitle = null,
                        artworkUrl = item.thumbnailUrl,
                        circle = true,
                        width = 120.dp,
                        onClick = { onItem(item) },
                    )
                }
                else -> TvShelf(
                    title = shelf.title,
                    subtitle = shelf.subtitle.takeIf { it.isNotBlank() },
                    items = displayed,
                    key = { it.itemKey() },
                ) { item ->
                    TvLockup(
                        title = item.title,
                        subtitle = item.subtitle,
                        artworkUrl = item.thumbnailUrl,
                        width = 131.dp,
                        now = item.videoId != null && item.videoId == playingId,
                        onClick = { onItem(item) },
                        onLongClick = onItemMenu(item),
                    )
                }
            }
        }
        if (loadingMore) {
            item(key = "more", contentType = "more") {
                Box(modifier = Modifier.fillMaxWidth().padding(19.dp), contentAlignment = Alignment.Center) {
                    TvActivityIndicator()
                }
            }
        }
    }
    }
    }
}

private fun ShelfItem.itemKey(): String = videoId ?: browseId ?: title

private fun HomeShelf.isArtistShelf(): Boolean =
    items.isNotEmpty() && items.count { it.browseId?.startsWith("UC") == true } * 2 > items.size

internal fun ShelfItem.toSong(): Song? = song ?: videoId?.takeIf { it.isNotBlank() }?.let {
    Song(videoId = it, title = title, artist = subtitle, thumbnailUrl = thumbnailUrl)
}

internal fun browseTypeOf(browseId: String): BrowseType = when {
    browseId.startsWith("UC") || browseId.startsWith("FEmusic_artist") -> BrowseType.ARTIST
    browseId.startsWith("MPRE") || browseId.startsWith("FEmusic_album") -> BrowseType.ALBUM
    browseId.startsWith("VL") || browseId.startsWith("PL") || browseId.startsWith("RD") || browseId == "LM" -> BrowseType.PLAYLIST
    else -> BrowseType.OTHER
}

internal fun openShelfItem(
    item: ShelfItem,
    onPlaySong: (Song) -> Unit,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
) {
    val song = item.toSong()
    val browseId = item.browseId
    when {
        song != null -> onPlaySong(song)
        browseId != null -> onNavigateToDetail(browseId, item.title, item.subtitle, item.thumbnailUrl, browseTypeOf(browseId))
    }
}
