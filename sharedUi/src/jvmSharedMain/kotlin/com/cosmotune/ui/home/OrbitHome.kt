package com.cosmotune.ui.home

import androidx.compose.foundation.lazy.rememberLazyListState
import com.cosmotune.ui.orbit.clock
import com.cosmotune.ui.orbit.OrbitRoomLine
import com.cosmotune.ui.orbit.OrbitSpace
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.OrbitPageHeading
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.MoodGenre
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.data.recommendations.HomeLead
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.UiState
import com.cosmotune.music.data.model.playingShelfItemMatcher
import com.cosmotune.music.ui.components.PullToRefresh
import com.cosmotune.music.ui.components.SignInBanner
import androidx.compose.ui.platform.testTag
import com.cosmotune.music.ui.components.feedMoreSkeleton
import com.cosmotune.music.ui.components.feedSkeleton
import com.cosmotune.music.ui.components.recentlyPlayedSkeleton
import com.cosmotune.music.ui.components.MessageState
import androidx.compose.ui.graphics.vector.ImageVector
import com.cosmotune.music.ui.screens.localizeShelfSubtitle
import com.cosmotune.music.ui.screens.localizeShelfTitle
import com.cosmotune.music.ui.screens.localizeCardSubtitle
import com.cosmotune.browse.BrowseSplit
import com.cosmotune.ui.browse.CosmoBrowse
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.trackCardActivation
import com.cosmotune.ui.room.LocalRoomLauncher
import com.cosmotune.ui.theme.LocalCosmoShell
import com.cosmotune.ui.orbit.*
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A song another device of the same Cosmotune account was playing, which this one can carry on with: the host reads it from the
 * account (com.cosmotune.cloud.PlaybackHandoff). Home shows it in its top card while this device plays nothing.
 */
class ElsewhereOffer(
    val song: Song,
    /** Where it plays, as a listener says it: "your phone". */
    val where: String,
    val positionMs: Long,
    val durationMs: Long,
    val upNext: Int,
    /** Plays the song here from [positionMs], with the queue that came after it. */
    val onContinue: () -> Unit,
    /** Holding the card: no thanks, show the usual card again. */
    val onPutAside: () -> Unit,
)

val LocalElsewhere = androidx.compose.runtime.compositionLocalOf<ElsewhereOffer?> { null }

/** A link of Home that is not an item of the feed (Liked songs, Downloads): the host knows where it goes. Shown as a chip. */
class HomeQuickLink(val title: String, val icon: ImageVector, val onClick: () -> Unit)

/** Lives with the host's Home list state while an album, playlist or artist is open.
 * Only IDs cross the page boundary, never references to detached focus nodes. */
class MusicHomeFocus {
    internal class Target(val shelf: String, val browseId: String)
    internal var pending: Target? = null
}

/**
 * Home in Orbit, the design language taken from the Cosmotune mark (docs: Canvas repo, design/cosmotune/home-orbit): covers are
 * round discs, where a song is up to is the orbit drawn round its disc, and the one main action of a card sits in a round bite cut
 * out of its corner, the cut that makes the logo's crescent. Cards are filled flat with one deep colour taken from their own cover.
 *
 * Every state of the feed: while it loads the greeting, the hero (when something plays) and the chips stand over skeleton shelves; an
 * error shows its message with Retry. The hero needs from the player [onPlayPause] and [playbackTime] (position and length in
 * milliseconds, read in draw).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrbitHome(
    state: UiState<List<HomeShelf>>,
    listState: LazyListState,
    onItemClick: (ShelfItem, String) -> Unit,
    onRetry: () -> Unit,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    pullState: PullToRefreshState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues,
    signedIn: Boolean = true,
    onSignIn: (() -> Unit)? = null,
    onItemLongPress: ((ShelfItem) -> Unit)? = null,
    onLoadMore: (() -> Unit)? = null,
    loadingMore: Boolean = false,
    recentlyPlayedLoading: Boolean = false,
    currentSong: Song? = null,
    isPlaying: Boolean = false,
    discoveryControls: (@Composable () -> Unit)? = null,
    browse: CosmoBrowse? = null,
    quickLinks: List<HomeQuickLink> = emptyList(),
    libraryLinks: List<HomeQuickLink> = emptyList(),
    moodMixes: List<ShelfItem> = emptyList(),
    onPlayPause: (() -> Unit)? = null,
    playbackTime: (() -> Pair<Long, Long>)? = null,
    /** Another device's song to offer in the top card; the desktop provides it as [LocalElsewhere]. */
    elsewhereOffer: ElsewhereOffer? = LocalElsewhere.current,
    continueEntries: List<ContinueEntry> = emptyList(),
    /** Plays [songs] as the queue from the song at the index: Quick Play's one tap. Null plays a tapped song as a station. */
    onPlayShelf: ((List<Song>, Int) -> Unit)? = null,
    /** Opens a shelf whole, as a page of its own ("Show all" beside its title); null leaves the links out. */
    onShowAll: ((HomeShelf) -> Unit)? = null,
    musicQueue: HomeMusicQueue? = null,
    homeFocus: MusicHomeFocus? = null,
) {
    val input = LocalInputModeManager.current
    var returning by remember(homeFocus) { mutableStateOf(homeFocus?.pending) }
    val target = remember(returning, input.inputMode) {
        returning?.takeIf { input.inputMode == InputMode.Keyboard }?.let { OrbitShelfReturn(it.browseId) { returning = null } }
    }
    LaunchedEffect(returning) {
        if (returning != null) {
            if (homeFocus?.pending === returning) homeFocus?.pending = null
            kotlinx.coroutines.delay(2_000)
            returning = null
        }
    }
    fun openCard(item: ShelfItem, shelf: String) {
        homeFocus?.pending = item.browseId?.takeIf { item.videoId == null && input.inputMode == InputMode.Keyboard }
            ?.let { MusicHomeFocus.Target(shelf, it) }
        onItemClick(item, shelf)
    }
    fun returnFor(shelf: HomeShelf) = target?.takeIf { returning?.shelf == shelf.title }
    val fonts = orbitFonts()
    val look = orbitLook()
    // Home sections the listener turned off (Look and colours, Home sections), and the shelves offered there.
    val lookSettings = LocalCosmoShell.current?.settings
    val hiddenHome = lookSettings?.hiddenHome?.collectAsState()?.value.orEmpty()
    val allShelves = (state as? UiState.Success)?.data.orEmpty()
    LaunchedEffect(allShelves) { if (allShelves.isNotEmpty()) lookSettings?.rememberHomeShelves(allShelves.filter { it.items.isNotEmpty() }.map { it.title }) }
    // Songs by an artist the listener blocked, and explicit songs when hidden, are left off the shelves too.
    val blockedArtists = lookSettings?.blockedArtists?.collectAsState()?.value.orEmpty()
    val hideExplicit = lookSettings?.hideExplicit?.collectAsState()?.value ?: false
    val hideAi = lookSettings?.hideAiArtists?.collectAsState()?.value ?: false
    // The AI list arrives after the switch is turned on (or after start): the shelves are filtered again when it does.
    val aiList by com.cosmotune.music.data.recommendations.AiArtists.loaded.collectAsState()
    val shelves = remember(allShelves, hiddenHome, blockedArtists, hideExplicit, hideAi, aiList) {
        allShelves.filter { it.title !in hiddenHome }.map { shelf ->
            if (blockedArtists.isEmpty() && !hideExplicit && !hideAi) shelf
            else shelf.copy(items = shelf.items.filter { item -> item.song?.let(com.cosmotune.music.data.recommendations.MusicBlocks::allows) ?: true })
        }
    }
    val moods = remember(browse?.state) { (browse?.state as? UiState.Success)?.let { BrowseSplit.moods(it.data) }.orEmpty() }
    val room = LocalRoomLauncher.current
    // Another device's song, while this one plays nothing.
    val elsewhere = elsewhereOffer?.takeIf { !isPlaying }
    val resumableMusic = currentSong?.takeIf {
        !isPlaying && !it.videoId.startsWith("podio:") && !it.videoId.startsWith("read:audio:") &&
            elsewhere == null && onPlayPause != null && com.cosmotune.music.data.recommendations.MusicBlocks.allows(it)
    }
    val resume = listOfNotNull(
        resumableMusic?.let { ContinueEntry(it.title, "Music, ${it.artist}", it.thumbnailUrl, requireNotNull(onPlayPause)) },
    ) + continueEntries

    PullToRefresh(refreshing = refreshing, onRefresh = onRefresh, state = pullState, modifier = modifier) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 840.dp
            val side = if (wide) 28.dp else 16.dp
            // Reserve room for the greeting, controls, track details and two rows above the compact player.
            val disc = if (wide || musicQueue == null) 204.dp else
                (maxHeight - contentPadding.calculateTopPadding() - contentPadding.calculateBottomPadding() - 464.dp)
                    .coerceIn(136.dp, 204.dp)

            val offer = pickUp(shelves, elsewhere, currentSong?.videoId)
            val pick = when {
                com.cosmotune.settings.CosmoLookSettings.HOME_PICK_UP in hiddenHome -> null
                // A discovery refresh must not swap out the playing disc as the new shelves arrive.
                musicQueue != null && currentSong != null && elsewhere == null && onPlayPause != null &&
                    offer?.mix.orEmpty().none { it.videoId == currentSong.videoId } -> PickUp(
                        ShelfItem(currentSong.title, currentSong.artist, currentSong.thumbnailUrl, currentSong.videoId, null, currentSong),
                        currentSong.playbackSource.orEmpty(), "",
                    )
                else -> offer
            }
            val styles = remember(shelves) { planStyles(shelves) }
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize().trackCardActivation(), contentPadding = contentPadding) {
                item(key = "orbit:greeting") {
                    OrbitGreeting(fonts, look, Modifier.padding(start = side + 4.dp, end = side, top = 6.dp), onSurprise = rememberSurprise(shelves, onItemClick))
                }

                // Wide, the first shelf of covers stands beside the mix, so the page is not one disc in an empty row.
                val beside = if (wide && pick != null) styles.indexOfFirst { it == ShelfStyle.COVERS } else -1
                if (pick != null) item(key = "orbit:hero") {
                    val mix: @Composable (Modifier) -> Unit = { PickUpMix(pick, elsewhere, shelves, isPlaying, currentSong, onPlayPause, onItemClick, onItemLongPress, onPlayShelf, fonts, look, it, disc) }
                    if (beside < 0) mix(Modifier.fillMaxWidth())
                    else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        mix(Modifier.width(400.dp))
                        Column(Modifier.weight(1f)) {
                            val shelf = shelves[beside]
                            ShelfHead(shelf, onShowAll, Modifier.padding(horizontal = 4.dp).padding(bottom = OrbitSpace.md))
                            OrbitRecordRow(shelf.items, fonts, look, 0.dp, { openCard(it, shelf.title) }, onItemLongPress,
                                size = 176.dp, returning = returnFor(shelf))
                        }
                    }
                }

                fun LazyListScope.chips() {
                    if ((quickLinks.isNotEmpty() || moods.isNotEmpty()) && com.cosmotune.settings.CosmoLookSettings.HOME_CHIPS !in hiddenHome) {
                        item(key = "orbit:chips") { OrbitChips(quickLinks, moods, browse, fonts, look, side) }
                    }
                    if (libraryLinks.isNotEmpty() && com.cosmotune.settings.CosmoLookSettings.HOME_CHIPS !in hiddenHome) {
                        item(key = "orbit:library-links") { OrbitChips(libraryLinks, emptyList(), null, fonts, look, side) }
                    }
                    if (moodMixes.isNotEmpty() && com.cosmotune.settings.CosmoLookSettings.HOME_CHIPS !in hiddenHome) {
                        item(key = "orbit:mood-mixes") {
                            val shelf = HomeShelf("Mood mixes", moodMixes)
                            Column {
                                OrbitSectionHeader(shelf.title, "", fonts, look, Modifier.padding(horizontal = side + 4.dp)
                                    .padding(top = OrbitSpace.section, bottom = OrbitSpace.sectionToContent))
                                OrbitRecordRow(shelf.items, fonts, look, side, { openCard(it, shelf.title) }, onItemLongPress,
                                    returning = returnFor(shelf))
                            }
                        }
                    }
                }
                if (discoveryControls != null) item(key = "orbit:discovery") {
                    val gap = if (!wide && musicQueue != null) 4.dp else 12.dp
                    Column(Modifier.padding(horizontal = side - 16.dp, vertical = gap)) { discoveryControls() }
                }
                if (musicQueue != null) item(key = "orbit:up-next") {
                    HomeUpNext(musicQueue, wide, side, fonts, look)
                }

                if (state is UiState.Loading) {
                    if (recentlyPlayedLoading) recentlyPlayedSkeleton(listLayout = true)
                    feedSkeleton(firstIsHero = false)
                }
                if (state is UiState.Error) {
                    item(key = "orbit:error") { MessageState(state.message, actionLabel = "Retry", onAction = onRetry) }
                }

                fun LazyListScope.continueShelf() {
                    if (resume.isNotEmpty()) item(key = "orbit:continue") {
                        ContinueShelf(resume, fonts, look, side, Modifier.padding(top = OrbitSpace.section))
                    }
                }

                // The room, as one line, after the first shelf (Quick picks), where it no longer pushes the picks down.
                val roomAfter = shelves.indexOfFirst { it.items.isNotEmpty() }
                fun LazyListScope.signIn() {
                    if (!signedIn && onSignIn != null) item(key = "orbit:sign-in") {
                        SignInBanner(onSignIn = onSignIn, modifier = Modifier.padding(horizontal = side - 16.dp).padding(top = 18.dp))
                    }
                }
                if (roomAfter < 0) { continueShelf(); chips(); signIn() }
                if (room != null && roomAfter < 0) item(key = "orbit:room") { OrbitRoomLine(room, fonts, Modifier.padding(horizontal = side).padding(top = OrbitSpace.section).fillMaxWidth()) }
                shelves.forEachIndexed { index, shelf ->
                    if (shelf.items.isEmpty()) return@forEachIndexed
                    if (index != beside) item(key = "orbit:shelf:" + shelf.title + index) {
                        val open: (ShelfItem) -> Unit = { item ->
                            // Quick Play: one tap plays its nine and the songs queued behind them, from the one tapped.
                            val queue = com.cosmotune.music.data.recommendations.HomeMixes.quickPlayQueue()
                            val at = queue.indexOfFirst { it.videoId == item.videoId }
                            if (shelf.sourceId == com.cosmotune.music.data.recommendations.HomeMixes.QUICK_PLAY_ID && onPlayShelf != null && at >= 0) onPlayShelf(queue, at)
                            else openCard(item, shelf.title)
                        }
                        Column {
                            if (styles[index] == ShelfStyle.SONGS) {
                                OrbitQuickPicks(shelf, localizeShelfTitle(shelf.title), fonts, look, side, currentSong, isPlaying, open, onItemLongPress, onShowAll,
                                    subtitle = shelf.subtitle.takeIf { shelf.sourceId?.startsWith("discovery:mix:") == true && it.isNotBlank() },
                                    belowHeading = if (shelf.sourceId == com.cosmotune.music.data.recommendations.HomeMixes.YEAR_MIX_ID) ({ YearChips(side, fonts, look) }) else null)
                                return@Column
                            }
                            // A chart opens in place, so its own list carries its head.
                            if (styles[index] != ShelfStyle.RANKED) ShelfHead(shelf, onShowAll.takeIf { styles[index] == ShelfStyle.COVERS }, Modifier.padding(horizontal = side + 4.dp).padding(top = OrbitSpace.section, bottom = OrbitSpace.sectionToContent))
                            when (styles[index]) {
                                ShelfStyle.SONGS -> Unit
                                ShelfStyle.ARTISTS -> OrbitPortraitRow(shelf.items, fonts, look, side, open, returning = returnFor(shelf))
                                ShelfStyle.RANKED -> OrbitRanked(shelf, wide, side, fonts, look, open, onItemLongPress, returnFor(shelf))
                                ShelfStyle.COVERS -> OrbitRecordRow(shelf.items, fonts, look, side, open, onItemLongPress, returning = returnFor(shelf))
                            }
                        }
                    }
                    if (index == roomAfter) continueShelf()
                    if (room != null && index == roomAfter) item(key = "orbit:room") {
                        OrbitRoomLine(room, fonts, Modifier.padding(horizontal = side).padding(top = OrbitSpace.section).fillMaxWidth())
                    }
                    if (index == roomAfter) { chips(); signIn() }
                }
                if (loadingMore) feedMoreSkeleton()
                item(key = "orbit:end") { Spacer(Modifier.height(32.dp)) }
            }
        }
    }

    if (onLoadMore != null && state is UiState.Success) {
        // CosmoHome's load-more effect, unchanged: re-checked on every layout change, so a short page does not dead-end the feed.
        val loadMore by rememberUpdatedState(onLoadMore)
        LaunchedEffect(listState, loadingMore) {
            snapshotFlow {
                val layout = listState.layoutInfo
                (layout.visibleItemsInfo.lastOrNull()?.index ?: -1) to layout.totalItemsCount
            }.collect { (lastVisible, total) ->
                if (!loadingMore && total > 0 && lastVisible >= total - 3) loadMore()
            }
        }
    }
}

// ---- greeting -------------------------------------------------------------------------------------------------------------------

@Composable
private fun OrbitGreeting(fonts: OrbitFonts, look: OrbitLook, modifier: Modifier, onSurprise: (() -> Unit)?) {
    // The clock in the line moves on with the minute (it stood at the time Home was first drawn), and the greeting with the hour.
    val now by produceState(LocalDateTime.now()) {
        while (true) {
            val current = LocalDateTime.now()
            value = current
            kotlinx.coroutines.delay(((60 - current.second) * 1000L).coerceAtLeast(1000L))
        }
    }
    val part = when (now.hour) {
        in 5..11 -> "Good morning"
        in 12..16 -> "Good afternoon"
        in 17..21 -> "Good evening"
        else -> "Late night"
    }
    val line = remember(now) { now.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)) }
    OrbitPageHeading(part, line, fonts, look, modifier) {
        if (onSurprise != null) OrbitRoundButton(CosmoIcons.Shuffle, "Surprise me", look.ink, onSurprise, Modifier.testTag("music:home:surprise"), onInk = look.ground, touch = 48.dp)
        com.cosmotune.ui.live.LiveNowChip()
    }
}

/** "Surprise me": plays a song picked at random from Home's song shelves; null while there are none. */
@Composable
private fun rememberSurprise(shelves: List<HomeShelf>, onItemClick: (ShelfItem, String) -> Unit): (() -> Unit)? {
    val songs = remember(shelves) { shelves.flatMap { shelf -> shelf.items.filter { it.videoId != null }.map { it to shelf.title } } }
    if (songs.isEmpty()) return null
    return { songs.random().let { (item, shelf) -> onItemClick(item, shelf) } }
}

// ---- the pick-up card -------------------------------------------------------------------------------------------------------

/** What Home's top card offers: an item of the feed to pick up or start from, with its mono line. */
private class PickUp(
    val item: ShelfItem?, val label: String, val shelfTitle: String,
    /** A mix's songs, the card's first: Play plays them all. Empty for anything else. */
    val mix: List<Song> = emptyList(),
)

private val PICK_UP_WORDS = Regex("\\b(listen again|recent|recently|back|keep listening|pick up|jump back)\\b", RegexOption.IGNORE_CASE)

/**
 * Home's top card: [elsewhere] (another device's song) first; else the first album or playlist of a shelf that is the person's own
 * recent listening ("Listen again"), "PICK UP · PLAYLIST"; else an item of the first shelf, "START HERE · QUICK PICKS", another one at
 * every start of the app ([HomeLead]): the shelf is ranked, so its first is nearly always the same favourite.
 * It never starts on the loaded song (the mini player shows that already), and once it stands there it stays: playing it does not
 * put another song in its place.
 */
@Composable
private fun pickUp(shelves: List<HomeShelf>, elsewhere: ElsewhereOffer?, loaded: String?): PickUp? {
    val first = shelves.firstOrNull { it.items.isNotEmpty() }
    val from = localizeShelfTitle(first?.title.orEmpty())
    val turn = remember { HomeLead.turn() }
    // What was loaded when these shelves came: the song started from the card must not push the card on to the next one.
    val before = remember(first?.items, turn) { loaded }
    return remember(shelves, elsewhere, from, before, turn) {
        if (elsewhere != null) return@remember PickUp(null, "", "")
        val again = shelves.takeUnless { first?.sourceId?.startsWith("discovery:") == true }
            ?.firstOrNull { PICK_UP_WORDS.containsMatchIn(it.title) }?.let { shelf ->
            shelf.items.firstOrNull { it.browseId != null && it.browseId?.startsWith("UC") != true }?.let { it to shelf.title }
        }
        when {
            again != null -> PickUp(again.first, "Pick up, ${kindOf(again.first)}", again.second)
            first != null -> HomeLead.index(first.items, turn, before)?.let { at ->
                val isMix = first.sourceId?.startsWith("discovery:mix:") == true
                val mix = if (isMix) (first.items.drop(at) + first.items.take(at)).mapNotNull { it.song } else emptyList()
                PickUp(first.items[at], if (mix.size > 1) "$from, ${mix.size} songs" else "Start here, $from", first.title, mix)
            }
            else -> null
        }
    }
}

private fun kindOf(item: ShelfItem): String = when {
    item.videoId != null && item.browseId == null -> "song"
    item.browseId?.startsWith("MPRE") == true -> "album"
    else -> "playlist"
}

/**
 * What to play, as Home's mix ([OrbitMix]): the item's cover in the middle of its orbits with the page's other music circling it. For
 * another device's song the line says where it plays and how far it got; Play (or a tap) carries on with it, a hold puts it aside.
 * For a mix a tap plays the whole of it from the card's song; for another item a tap opens (or plays) it and a hold opens its menu.
 * While one of its own songs is the player's ([current]) the card shows that song, and its button pauses and goes on ([onPlayPause]).
 */
@Composable
private fun PickUpMix(pick: PickUp, elsewhere: ElsewhereOffer?, shelves: List<HomeShelf>, turning: Boolean, current: Song?, onPlayPause: (() -> Unit)?, onItemClick: (ShelfItem, String) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)?, onPlayMix: ((List<Song>, Int) -> Unit)?, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier, disc: Dp) {
    val own = current?.takeIf { song -> onPlayPause != null && elsewhere == null && (pick.item?.videoId == song.videoId || pick.mix.any { it.videoId == song.videoId }) }
    val centre = elsewhere?.song?.thumbnailUrl ?: own?.thumbnailUrl ?: pick.item?.thumbnailUrl
    val satellites = remember(shelves, centre, onItemClick) {
        shelves.flatMap { shelf -> shelf.items.map { it to shelf.title } }.filter { (item, _) -> item.thumbnailUrl != null && item.thumbnailUrl != centre }
            .distinctBy { it.first.thumbnailUrl }.take(5).map { (item, from) -> Satellite(item.title, requireNotNull(item.thumbnailUrl)) { onItemClick(item, from) } }
    }
    if (elsewhere != null) {
        val song = elsewhere.song
        val next = if (elsewhere.upNext > 0) ", ${elsewhere.upNext} up next" else ""
        val time = if (elsewhere.durationMs > 0) ", ${clock(elsewhere.positionMs)} / ${clock(elsewhere.durationMs)}" else ""
        OrbitMix(song.thumbnailUrl, song.videoId, song.title, "${song.artist}\nOn ${elsewhere.where}$time$next", satellites, turning, elsewhere.onContinue, elsewhere.onContinue,
            fonts, look, modifier.testTag("music:home:hero"), onLongPress = elsewhere.onPutAside,
            progress = { if (elsewhere.durationMs > 0) elsewhere.positionMs.toFloat() / elsewhere.durationMs else null })
        return
    }
    val item = pick.item ?: return
    if (own != null && onPlayPause != null) {
        val details = listOf(own.artist, pick.label).filter { it.isNotBlank() }
        OrbitMix(own.thumbnailUrl, own.title, own.title, details.joinToString(if (disc < 204.dp) " · " else "\n"), satellites, turning, onPlayPause, onPlayPause,
            fonts, look, modifier.testTag("music:home:hero"), onLongPress = onItemLongPress?.let { held -> { held(ShelfItem(own.title, own.artist, own.thumbnailUrl, own.videoId, null, own)) } }, size = disc, playing = turning)
        return
    }
    val open = { if (pick.mix.size > 1 && onPlayMix != null) onPlayMix(pick.mix, 0) else onItemClick(item, pick.shelfTitle) }
    val line = listOf(localizeCardSubtitle(item.subtitle), pick.label).filter { it.isNotBlank() }.joinToString("\n")
    OrbitMix(item.thumbnailUrl, item.title, item.title, line, satellites, turning, open, open, fonts, look, modifier.testTag("music:home:hero"),
        onLongPress = onItemLongPress?.let { held -> { held(item) } })
}

// ---- chips: the quick links, then the moods -------------------------------------------------------------------------------------

@Composable
private fun OrbitChips(links: List<HomeQuickLink>, moods: List<MoodGenre>, browse: CosmoBrowse?, fonts: OrbitFonts, look: OrbitLook, side: Dp) {
    LazyRow(Modifier.padding(top = 16.dp), contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        itemsIndexed(links, key = { index, l -> "link:$index:${l.title}" }) { _, link ->
            OrbitChip(link.title, fonts, look, onClick = link.onClick) { Icon(link.icon, null, tint = look.accent, modifier = Modifier.size(18.dp)) }
        }
        if (browse != null) itemsIndexed(moods, key = { _, m -> "mood:" + m.browseId + m.params }) { _, mood ->
            OrbitChip(mood.title, fonts, look, onClick = { browse.onOpen(mood) }) {
                if (mood.thumbnailUrl != null) Disc(mood.thumbnailUrl, 24.dp)
                else Box(Modifier.size(24.dp).clip(CircleShape).background(mood.stripeColor?.let { Color(it.toInt()) } ?: look.accent))
            }
        }
    }
}


/**
 * A song shelf as Quick picks (the Music board's 1): pages of four flat rows that swipe sideways, the next page peeking at the edge,
 * under the shelf's heading with a dot for each page (the one in view long). Every song of the shelf is a swipe away, none behind
 * "Show all".
 */
@Composable
private fun OrbitQuickPicks(
    shelf: HomeShelf, title: String, fonts: OrbitFonts, look: OrbitLook, side: Dp, current: Song?, playing: Boolean,
    onClick: (ShelfItem) -> Unit, onLongPress: ((ShelfItem) -> Unit)?, onShowAll: ((HomeShelf) -> Unit)?,
    /** A line under the heading (what a mix is made of); left out when null. */
    subtitle: String? = null,
    /** Content between the heading and the rows (Year Mix's year chips); left out when null. */
    belowHeading: (@Composable () -> Unit)? = null,
) {
    val pages = remember(shelf.items) { shelf.items.chunked(QUICK_PICKS_PER_PAGE) }
    val isPlaying = remember(shelf.items, current) { playingShelfItemMatcher(shelf.items, current) }
    val state = rememberLazyListState()
    Column {
        OrbitPageSection(
            title, Modifier.padding(horizontal = side + 4.dp).padding(top = OrbitSpace.section, bottom = OrbitSpace.sectionToContent), subtitle.orEmpty(),
            action = "Show all".takeIf { onShowAll != null && pages.size > 1 }, onAction = { onShowAll?.invoke(shelf) },
        )
        if (belowHeading != null) {
            belowHeading()
            Spacer(Modifier.height(12.dp))
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // A page is the width less the gutter and a 40 dp peek of the next; never wider than a row needs to be.
            val pageWidth = (maxWidth - side * 2 - if (pages.size > 1) 40.dp else 0.dp).coerceAtMost(420.dp)
            LazyRow(
                state = state,
                contentPadding = PaddingValues(horizontal = side),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                flingBehavior = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(state),
                modifier = Modifier.testTag("music:home:quick-picks"),
            ) {
                itemsIndexed(pages, key = { index, _ -> "qp:${shelf.title}:$index" }) { _, items ->
                    Column(Modifier.width(pageWidth)) {
                        items.forEach { item ->
                            OrbitSongRow(
                                item.title, com.cosmotune.music.ui.screens.localizeCardSubtitle(item.subtitle), item.thumbnailUrl, fonts, look, onClick = { onClick(item) }, modifier = Modifier.fillMaxWidth(),
                                now = isPlaying(item), playing = playing, onLongClick = onLongPress?.let { { it(item) } },
                                trailing = { if (onLongPress != null) OrbitRoundButton(CosmoIcons.More, "More", look.dim, { onLongPress(item) }, bare = true, size = 40.dp, onInk = look.ground) },
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val QUICK_PICKS_PER_PAGE = 4

/** Year Mix's years, newest first: the one made is solid, a tap makes another. */
@Composable
private fun YearChips(side: Dp, fonts: OrbitFonts, look: OrbitLook) {
    val mixes = com.cosmotune.music.data.recommendations.HomeMixes
    val years by mixes.years.collectAsState()
    val picked by mixes.pickedYear.collectAsState()
    val shown = picked?.takeIf { it in years } ?: mixes.defaultYear(years, java.time.LocalDate.now().year)
    if (years.size < 2) return
    OrbitChipRow(side) {
        years.forEach { year -> OrbitChip(year.toString(), fonts, look, onClick = { mixes.pickYear(year) }, selected = year == shown, leading = null) }
    }
}

/** A shelf's title and its line, with "Show all" at the end while the shelf has more than a screen of covers. */
@Composable
private fun ShelfHead(shelf: HomeShelf, onShowAll: ((HomeShelf) -> Unit)?, modifier: Modifier) = OrbitPageSection(
    localizeShelfTitle(shelf.title), modifier, localizeShelfSubtitle(shelf.subtitle),
    action = "Show all".takeIf { onShowAll != null && shelf.items.size > COVERS_IN_VIEW }, onAction = { onShowAll?.invoke(shelf) },
)

private const val COVERS_IN_VIEW = 4

// ---- which layout a shelf gets --------------------------------------------------------------------------------------------------

private enum class ShelfStyle { SONGS, ARTISTS, RANKED, COVERS }

private val RANKED_WORDS = Regex("\\b(top|charts?|trending|hot|viral)\\b", RegexOption.IGNORE_CASE)

/**
 * One layout per kind of shelf: songs as short rows, artists as portraits, a chart as a ranked list, and every album and playlist as
 * a small square cover. The mix on top is the page's one big thing, so no shelf has a big card of its own.
 */
private fun planStyles(shelves: List<HomeShelf>): List<ShelfStyle> = shelves.map { s ->
    when {
        s.items.isNotEmpty() && s.items.all { it.browseId?.startsWith("UC") == true } -> ShelfStyle.ARTISTS
        s.items.isNotEmpty() && s.items.all { it.videoId != null } -> ShelfStyle.SONGS
        RANKED_WORDS.containsMatchIn(s.title) -> ShelfStyle.RANKED
        else -> ShelfStyle.COVERS
    }
}

/** A chart: big narrow numbers, the first in peach, five at first (ten in two columns when wide), the rest behind "Show all". */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OrbitRanked(shelf: HomeShelf, wide: Boolean, side: Dp, fonts: OrbitFonts, look: OrbitLook, onClick: (ShelfItem) -> Unit,
    onLongPress: ((ShelfItem) -> Unit)?, returning: OrbitShelfReturn?) {
    val first = if (wide) 10 else 5
    var all by rememberSaveable(shelf.title) {
        mutableStateOf(returning != null && shelf.items.indexOfFirst { it.browseId == returning.browseId } >= first)
    }
    val shown = if (all) shelf.items else shelf.items.take(first)
    val rows: @Composable (List<IndexedValue<ShelfItem>>, Modifier) -> Unit = { part, m ->
        Column(m) {
            part.forEach { (i, item) ->
                OrbitRankedRow(i + 1, item.title, com.cosmotune.music.ui.screens.localizeCardSubtitle(item.subtitle), item.thumbnailUrl, fonts, look, onClick = { onClick(item) }, onLongClick = onLongPress?.let { { it(item) } },
                    modifier = returning?.takeIf { it.browseId == item.browseId }?.modifier() ?: Modifier)
            }
        }
    }
    Column(Modifier.padding(horizontal = side)) {
        OrbitPageSection(
            localizeShelfTitle(shelf.title), Modifier.padding(horizontal = 4.dp).padding(top = OrbitSpace.section, bottom = OrbitSpace.sectionToContent),
            localizeShelfSubtitle(shelf.subtitle), action = (if (all) "Show less" else "Show all").takeIf { shelf.items.size > first }, onAction = { all = !all },
        )
        val indexed = shown.withIndex().toList()
        if (wide) {
            val half = (indexed.size + 1) / 2
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                rows(indexed.take(half), Modifier.weight(1f))
                rows(indexed.drop(half), Modifier.weight(1f))
            }
        } else rows(indexed, Modifier.fillMaxWidth())
    }
}
