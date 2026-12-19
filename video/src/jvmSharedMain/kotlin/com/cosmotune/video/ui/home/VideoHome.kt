package com.cosmotune.video.ui.home

import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.ui.components.directionalFocus
import com.cosmotune.ui.states.CosmoEmptyState
import com.cosmotune.video.account.AccountState
import com.cosmotune.video.design.VideoMetrics
import com.cosmotune.video.feed.SubscriptionFeed
import com.cosmotune.video.graph.LocalVideoGraph
import com.cosmotune.video.home.HomePlanner
import com.cosmotune.video.model.ListItem
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.nav.VideoRoute
import com.cosmotune.video.player.VideoUiError
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_list_error
import com.cosmotune.video.resources.video_retry
import com.cosmotune.video.resources.*
import com.cosmotune.video.resources.video_shelf_continue
import com.cosmotune.video.resources.video_shorts
import com.cosmotune.video.select.ShortsFilter
import com.cosmotune.video.select.contentFilter
import com.cosmotune.video.shorts.ShortsOrigin
import com.cosmotune.video.ui.actions.rememberDownloadedIds
import com.cosmotune.video.ui.actions.rememberVideoActions
import com.cosmotune.video.ui.blocks.VideoAction
import com.cosmotune.video.ui.blocks.VideoActionsSheet
import com.cosmotune.video.ui.blocks.LEAD_ROWS
import com.cosmotune.video.ui.blocks.VideoLeadCard
import com.cosmotune.video.ui.blocks.VideoLeadWide
import com.cosmotune.video.ui.blocks.VideoRow
import com.cosmotune.video.ui.blocks.rememberNowMs
import com.cosmotune.video.ui.shell.rememberKept
import com.cosmotune.video.feed.StableFeed
import com.cosmotune.video.ui.blocks.VideoCardBody
import com.cosmotune.video.ui.blocks.VideoSheetContext
import com.cosmotune.video.ui.blocks.uniqueKeys
import com.cosmotune.video.ui.blocks.videoSolidGround
import com.cosmotune.video.ui.shell.LocalVideoNavigator
import com.cosmotune.video.ui.shorts.ShortsShelf
import com.cosmotune.video.ui.shorts.openShort
import com.cosmotune.video.ui.watch.rememberWatchedFractions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import com.cosmotune.music.ui.components.PullToRefresh
import com.cosmotune.ui.chrome.CosmoPullIndicator
import com.cosmotune.video.ui.blocks.VideoPageHeading
import com.cosmotune.video.ui.blocks.VideoSectionHeading
import com.cosmotune.video.nav.VideoTab
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.ui.Alignment
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material3.ExperimentalMaterial3Api

/**
 * Video's Home: the date over "Video.", the chip row ("For you", then the kiosks the source offers, and the region and language
 * button; it stays at the top once the heading has gone on the phone, and stands beside the heading on a wide page), then one large
 * card, the first video of the feed ([VideoLeadCard]), and everything else small: the next [LEAD_ROWS] videos as rows (beside the
 * card on a wide page), "Continue watching", "From your subscriptions" and the Shorts as rows of small cards, and "More for you",
 * the rest of the feed (rows on the phone, a grid on a wide page). A moon beside a video's line shows how much of it was watched. A
 * kiosk's chip shows that kiosk's videos alone.
 *
 * All blends available account recommendations, subscriptions, diverse recent watch interests and source-topic candidates
 * ([HomePlanner.stream]); a topic chip shows that topic alone. Account and topic continuations load independently, keep useful
 * cards on failure and offer explicit retries. Home feedback stays local and can be reset. A
 * first launch with no history and no subscriptions shows the kiosk alone. [HomeModel] holds the kiosk and the related lists.
 *
 * One lazy column on a phone (a pull refreshes it); a [wide] page (840 dp and up, always the desktop) is a lazy grid of the same
 * cards, as many columns as fit 320 dp (two to five), the card and the shelves across it. [contentPadding] is the shell's room for its bars.
 *
 * Every card tap goes through the action handler (`actions.play(item, list)`: a video opens its watch page, a Short the pager with
 * the list's Shorts); a hold and a right click open the video sheet. Titles and pictures are DeArrow's when on.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun VideoHome(contentPadding: PaddingValues, wide: Boolean) {
    val graph = LocalVideoGraph.current
    val navigator = LocalVideoNavigator.current
    val actions = rememberVideoActions()
    val scope = rememberCoroutineScope()

    val settings by graph.settings.settings.collectAsState()
    val hideShorts = settings.hideShorts
    val history by graph.library.history.collectAsState()
    val feedItems by remember(graph) { graph.feed.state.map { it.items }.distinctUntilChanged() }.collectAsState(graph.feed.state.value.items)
    val followsChannels by remember(graph) { graph.library.subscriptions.map { it.isNotEmpty() }.distinctUntilChanged() }
        .collectAsState(graph.library.subscriptions.value.isNotEmpty())
    val downloaded by rememberDownloadedIds()

    // A bounded window of diverse recent watch interests.
    val recent = remember(history, settings.homeHiddenVideos, settings.homeHiddenChannels) {
        HomePlanner.interestWatches(history).filter { it.item.id !in settings.homeHiddenVideos && it.item.channelId !in settings.homeHiddenChannels }
    }
    val recentIds = remember(recent) { recent.map { it.item.id } }

    // The kiosks, the selected kiosk's first page and the related lists: what the cache holds is there in the first frame (the list
    // is back as it was when Home returns from a video), the rest comes from the source.
    val regionKey = "${settings.region.orEmpty()}|${settings.contentLanguage.orEmpty()}"
    val model = remember(graph) { HomeModel(graph.source, scope).also { it.restore(regionKey, settings.homeKiosk, recentIds) } }
    LaunchedEffect(model, regionKey) {
        // Configure before starting any region-specific request; the process-wide
        // settings collector may otherwise still be applying the previous locale.
        val selected = graph.settings.settings.value
        val locale = Locale.getDefault()
        graph.source.setRegion(selected.region ?: locale.country, selected.contentLanguage ?: locale.language)
        model.start(regionKey, selected.homeKiosk)
    }

    // The account's own home, while a Google account is signed in.
    val accountState by graph.account.state.collectAsState()
    val signedIn = accountState is AccountState.SignedIn
    val accountFeed = remember(graph, accountState, regionKey, settings.homeAccountEnabled) { if (signedIn && settings.homeAccountEnabled) AccountHomeFeed(graph.account, scope) else null }
    LaunchedEffect(accountFeed) { accountFeed?.start() }
    DisposableEffect(accountFeed) { onDispose { accountFeed?.close() } }

    // The feed catches up when Home opens (a refresh within 10 minutes of the last is skipped by the feed itself).
    LaunchedEffect(graph, followsChannels) { if (followsChannels) refreshFeed(graph.feed) }

    LaunchedEffect(model, recentIds, regionKey) {
        model.loadRelated(recentIds) { graph.playback.state.value.error != VideoUiError.BOT }
    }

    val related = model.related
    val accountItems = HomePlanner.feedback(accountFeed?.items.orEmpty(), settings.homeHiddenVideos, settings.homeHiddenChannels)
    val subscriptionsShelf = remember(feedItems, settings.homeHiddenVideos, settings.homeHiddenChannels) {
        HomePlanner.feedback(HomePlanner.subscriptionsShelf(feedItems), settings.homeHiddenVideos, settings.homeHiddenChannels)
    }
    val forYou = remember(recent, related, history, settings.homeHiddenVideos, settings.homeHiddenChannels) {
        HomePlanner.feedback(HomePlanner.forYou(recent, related, history), settings.homeHiddenVideos, settings.homeHiddenChannels)
    }
    val kioskVideos = remember(model.items, settings.homeHiddenVideos, settings.homeHiddenChannels) {
        HomePlanner.feedback(model.items.filterNot(ShortsFilter::isShort), settings.homeHiddenVideos, settings.homeHiddenChannels)
    }
    val contentFilter = remember(settings.hiddenWords, settings.hiddenChannels, settings.hidePaid) { settings.contentFilter() }
    val shorts = remember(feedItems, related, recentIds, model.items, accountItems, hideShorts, settings.homeHiddenVideos, settings.homeHiddenChannels, contentFilter) {
        if (hideShorts) {
            emptyList()
        } else {
            val fromRelated = recentIds.flatMap { id -> related[id].orEmpty().mapNotNull { (it as? ListItem.Video)?.item } }
            contentFilter.filter(HomePlanner.feedback(HomePlanner.shorts(feedItems, fromRelated + accountItems.filter(ShortsFilter::isShort), model.items), settings.homeHiddenVideos, settings.homeHiddenChannels)) { it }
        }
    }

    // All is the mixed feed; a kiosk's chip is that kiosk alone.
    var all by rememberSaveable { mutableStateOf(true) }
    val rankingTime = remember(regionKey) { System.currentTimeMillis() }
    val ranked = remember(all, accountItems, subscriptionsShelf, forYou, kioskVideos, history, rankingTime) {
        if (all) HomePlanner.rankForHome(HomePlanner.stream(accountItems, subscriptionsShelf, forYou, kioskVideos), history, rankingTime) else kioskVideos
    }
    // The feed is arranged from several lists that each grow, so a fresh arrangement moves what is already on screen. What is shown is
    // kept instead (and kept with the page, for the way back from a video): a fresh arrangement only adds the cards that are new.
    val homeKeep = rememberKept("home-stream") { StableFeed() }
    val filter = contentFilter
    // The first subscription or related answer can overtake the generic feed. Subsequent pages keep their scroll order.
    val feedKey = if (all) "all:$regionKey:${subscriptionsShelf.isNotEmpty()}:${forYou.isNotEmpty()}" else "kiosk:$regionKey:${model.selectedId}"
    val stream = remember(ranked, feedKey, settings.homeHiddenVideos, settings.homeHiddenChannels, filter) {
        homeKeep.update(feedKey, ranked) {
            it.id in settings.homeHiddenVideos || (it.channelId != null && it.channelId in settings.homeHiddenChannels) || !filter.keep(it)
        }
    }
    // The page leads with the large card (the feed's first video), then the row of the channels you follow; the feed under them leaves both out.
    var previousHeroId by rememberSaveable(regionKey, all, model.selectedId) { mutableStateOf<String?>(null) }
    val hero = remember(stream, previousHeroId, history, settings.resume) {
        featuredVideo(stream, previousHeroId, history, settings.resume)
    }
    LaunchedEffect(hero?.id) { if (hero != null) previousHeroId = hero.id }
    val continueEntries = remember(history, hero?.id, settings.homeHiddenVideos, settings.homeHiddenChannels) {
        continueAfterFeatured(history, hero?.id, settings.homeHiddenVideos, settings.homeHiddenChannels)
    }
    val continueItems = remember(continueEntries) { continueEntries.map { it.item } }
    val continueWatched = remember(continueEntries) {
        buildMap { for (entry in continueEntries) entry.item.watchedFraction(entry.positionMs, entry.durationMs)?.let { put(entry.item.id, it) } }
    }
    val subscriptionRow = remember(all, subscriptionsShelf, hero) { if (all) subscriptionsShelf.filter { it.id != hero?.id }.take(SUBSCRIPTION_ROW) else emptyList() }
    val rest = remember(stream, hero, subscriptionRow) {
        val shown = subscriptionRow.mapTo(HashSet()) { it.id }.apply { hero?.let { add(it.id) } }
        stream.filter { it.id !in shown }
    }
    val phase = when {
        stream.isNotEmpty() -> KioskPhase.READY
        all && accountFeed != null && !accountFeed.loaded -> KioskPhase.LOADING
        else -> model.phase
    }
    val loadingMore = model.loadingMore || all && accountFeed?.loadingMore == true
    val loadMore: () -> Unit = { if (all) accountFeed?.loadMore(); model.loadMore() }

    var sheet by remember { mutableStateOf<HomeSheet?>(null) }
    var why by remember { mutableStateOf<String?>(null) }
    val titleContinue = stringResource(Res.string.video_shelf_continue)
    val titleShorts = stringResource(Res.string.video_shorts)
    val titleError = stringResource(Res.string.video_list_error)
    val titleRetry = stringResource(Res.string.video_retry)
    val openShorts = { navigator.push(VideoRoute.ShortsHome) }
    val commonSettings = com.cosmotune.ui.settings.LocalOpenCommonSettings.current

    val refreshAll: () -> Unit = {
        previousHeroId = null
        homeKeep.reset(); graph.account.invalidate(); accountFeed?.start(force = true); model.retry(fallback = all)
        scope.launch { refreshFeed(graph.feed, force = true) }
    }
    val chips: @Composable (Modifier) -> Unit = { modifier ->
        HomeChips(
            kiosks = model.kiosks,
            selectedId = if (all) null else model.selectedId,
            onAll = { all = true; model.showAll() },
            onSelect = { kiosk ->
                all = false
                graph.settings.update { it.copy(homeKiosk = kiosk.id) }
                model.select(kiosk.id)
            },
            modifier = modifier,
            end = {
                HomeDiscoveryControls(settings.region, settings.contentLanguage, settings.homeHiddenVideos.size + settings.homeHiddenChannels.size,
                    onPreferences = {
                        if (commonSettings != null) commonSettings(com.cosmotune.ui.settings.SettingsCategory.VIDEO)
                        else navigator.push(VideoRoute.Settings)
                    },
                    onRefresh = refreshAll,
                    onReset = { graph.settings.update { it.copy(homeHiddenVideos = emptySet(), homeHiddenChannels = emptySet()) } })
            },
        )
    }
    val status: @Composable () -> Unit = {
        if (all && accountFeed?.sessionExpired == true) HomeNotice(stringResource(Res.string.video_home_account_expired), stringResource(Res.string.video_home_renew_signin), { scope.launch { graph.account.signInRequest() } })
        else if (all && accountFeed?.firstError == true) HomeNotice(stringResource(Res.string.video_home_account_failed), titleRetry, { accountFeed?.retry() })
        else if (all && accountFeed?.moreError == true) HomeNotice(stringResource(Res.string.video_home_account_next_failed), titleRetry, { accountFeed?.retry() })
        if (model.initialError && stream.isNotEmpty()) HomeNotice(stringResource(Res.string.video_home_kiosk_failed), titleRetry, model::retry)
        if (model.moreError) HomeNotice(stringResource(Res.string.video_home_kiosk_next_failed), titleRetry, model::retryMore)
        if (model.repeatedPage || all && accountFeed?.repeatedPage == true) HomeNotice(stringResource(Res.string.video_home_repeated))
    }
    val continueShelf: @Composable (Modifier) -> Unit = { modifier ->
        HomeShelf(
            title = titleContinue, items = continueItems, modifier = modifier,
            onOpen = { actions.play(it, continueItems) }, onMore = { sheet = HomeSheet(it, continueItems) },
            watched = continueWatched, downloaded = { it in downloaded },
            onSeeAll = { navigator.push(VideoRoute.History) },
        )
    }
    val titleSubscriptions = stringResource(Res.string.video_home_from_subscriptions)
    // Every video on Home shows how far it was watched: the shelf of the channels you follow and the feed under it as well.
    val subscriptionWatched by rememberWatchedFractions(subscriptionRow)
    val subscriptionShelf: @Composable (Modifier) -> Unit = { modifier ->
        HomeShelf(
            title = titleSubscriptions, items = subscriptionRow, modifier = modifier,
            onOpen = { actions.play(it, subscriptionRow) }, onMore = { sheet = HomeSheet(it, subscriptionRow) },
            watched = subscriptionWatched, downloaded = { it in downloaded },
            onSeeAll = { navigator.selectTab(VideoTab.SUBSCRIPTIONS) },
        )
    }
    // Every video of the feed, the large card's too, shows how far it was watched.
    val feedWatched by rememberWatchedFractions(stream)
    val heroCard: @Composable (Modifier) -> Unit = { modifier ->
        hero?.let { item ->
            val shown = rememberBranded(item)
            val watchLater by graph.library.watchLater.collectAsState()
            val progress = rememberFeaturedProgress(
                item, history, settings.resume, relatedLoaded = item.id in related, downloaded = item.id in downloaded,
                regionKey = regionKey, account = accountState,
            )
            VideoLeadCard(
                item = shown,
                // The controller reads the latest saved position and keeps the playhead of a loaded video.
                onPlay = { actions.play(item, stream) },
                onMore = { sheet = HomeSheet(item, stream) },
                modifier = modifier,
                onChannel = item.channelId?.let { id -> { navigator.push(VideoRoute.Channel(id)) } },
                watchedFraction = if (progress == null) feedWatched[item.id] else null,
                progress = progress,
                inWatchLater = watchLater.any { it.id == item.id },
                onWatchLater = { actions.handle(item, VideoAction.WatchLater, VideoSheetContext.DEFAULT) },
            )
        }
    }
    val shortsShelf: @Composable (Modifier) -> Unit = { modifier ->
        ShortsShelf(
            title = titleShorts, items = shorts, modifier = modifier,
            onOpen = { navigator.openShort(it, ShortsOrigin.Home, shorts) }, onSeeAll = openShorts,
        )
    }
    val feed = HomeFeed(
        items = rest,
        watched = feedWatched,
        hasHero = hero != null,
        hasSubscriptions = subscriptionRow.isNotEmpty(),
        phase = phase,
        loadingMore = loadingMore,
        hasContinue = all && continueItems.isNotEmpty(),
        hasShorts = shorts.isNotEmpty(),
        // The end-of-list note follows cards; a page with nothing on it is the empty state with "Try again" instead.
        exhausted = phase == KioskPhase.READY && stream.isNotEmpty() && !model.hasMore && (!all || accountFeed == null || accountFeed.exhausted),
        empty = phase == KioskPhase.READY && stream.isEmpty() && shorts.isEmpty() && !(all && continueItems.isNotEmpty()) && !loadingMore && !model.hasMore,
        emptyText = stringResource(Res.string.video_home_empty),
    )
    val onOpen: (VideoItem) -> Unit = { actions.play(it, stream) }
    val onMore: (VideoItem) -> Unit = { if (!it.isPlaylistCard) sheet = HomeSheet(it, stream) }
    val onChannel: (VideoItem) -> Unit = { item -> item.channelId?.let { navigator.push(VideoRoute.Channel(it)) } }
    val refreshing = phase == KioskPhase.LOADING
    // All tries the next chart when the chosen one comes back empty; a topic's chip asks for that topic again.
    val retryHome: () -> Unit = { model.retry(fallback = all) }
    val isDownloaded: (VideoItem) -> Boolean = { it.id in downloaded }

    BoxWithConstraints(Modifier.fillMaxSize().directionalFocus()) {
        if (wide) {
            val columns = homeColumns(maxWidth)
            HomeFeedWide(feed, columns, contentPadding, chips, status, HomeBlocks(heroCard, continueShelf, subscriptionShelf, shortsShelf), onOpen, onMore, onChannel, isDownloaded, titleError, titleRetry, retryHome, loadMore)
        } else {
            val pullState = rememberPullToRefreshState()
            PullToRefresh(refreshing = refreshing, onRefresh = refreshAll, state = pullState) {
                Box(Modifier.fillMaxSize()) {
                    HomeFeedPhone(feed, contentPadding, chips, status, HomeBlocks(heroCard, continueShelf, subscriptionShelf, shortsShelf), onOpen, onMore, onChannel, isDownloaded, titleError, titleRetry, retryHome, loadMore)
                    CosmoPullIndicator(
                        fraction = { pullState.distanceFraction },
                        refreshing = refreshing,
                        modifier = Modifier.padding(top = contentPadding.calculateTopPadding()),
                    )
                }
            }
        }
    }

    sheet?.let { held ->
        VideoActionsSheet(
            item = held.item,
            context = VideoSheetContext.DEFAULT,
            onAction = { action -> actions.handle(held.item, action, VideoSheetContext.DEFAULT, list = held.list) },
            onDismiss = { sheet = null },
            downloaded = held.item.id in downloaded,
            extraActions = {
                com.cosmotune.ui.sheets.CosmoActionRow(icon = Icons.Outlined.Info, label = stringResource(Res.string.video_home_why), onClick = {
                    why = held.item.id; sheet = null
                })
                com.cosmotune.ui.sheets.CosmoActionRow(icon = Icons.Outlined.Close, label = stringResource(Res.string.video_home_not_interested), onClick = {
                    graph.settings.update { it.copy(homeHiddenVideos = (it.homeHiddenVideos + held.item.id).toList().takeLast(1000).toSet()) }; sheet = null
                })
                if (held.item.channelId != null) com.cosmotune.ui.sheets.CosmoActionRow(icon = Icons.Outlined.PersonOff, label = stringResource(Res.string.video_home_hide_channel), onClick = {
                    graph.settings.update { it.copy(homeHiddenChannels = (it.homeHiddenChannels + requireNotNull(held.item.channelId)).toList().takeLast(300).toSet()) }; sheet = null
                })
            },
        )
    }
    why?.let { id ->
        val message = when {
            accountItems.any { it.id == id } -> Res.string.video_home_reason_account
            subscriptionsShelf.any { it.id == id } -> Res.string.video_home_reason_subscription
            forYou.any { it.id == id } -> Res.string.video_home_reason_history
            else -> Res.string.video_home_reason_topic
        }
        AlertDialog(onDismissRequest = { why = null }, title = { Text(text = stringResource(Res.string.video_home_why)) },
            text = { Column { Text(text = stringResource(message)); Text(text = stringResource(Res.string.video_home_mixture)) } },
            confirmButton = { TextButton(onClick = { why = null }) { Text(text = stringResource(Res.string.video_home_done)) } })
    }
}

/** What the feed draws: the cards in order, the state of the load, and which of the blocks above it stand there. */
@Immutable
private class HomeFeed(
    val items: List<VideoItem>,
    /** How far each video of [items] was watched, for the line under its picture. */
    val watched: Map<String, Float>,
    val hasHero: Boolean,
    val hasSubscriptions: Boolean,
    val phase: KioskPhase,
    val loadingMore: Boolean,
    val hasContinue: Boolean,
    val hasShorts: Boolean,
    val exhausted: Boolean,
    /** Nothing at all to show (no cards, no shelves): [emptyText] with "Try again". */
    val empty: Boolean,
    val emptyText: String,
)

/** The blocks over the feed, each drawn into the modifier its layout gives it: the large card and the three shelves. */
@Immutable
private class HomeBlocks(
    val hero: @Composable (Modifier) -> Unit,
    val continueShelf: @Composable (Modifier) -> Unit,
    val subscriptions: @Composable (Modifier) -> Unit,
    val shorts: @Composable (Modifier) -> Unit,
)

/** A video whose menu is open, and the list its card stood in (a Short in it opens the pager with that list's Shorts). */
@Immutable
private class HomeSheet(val item: VideoItem, val list: List<VideoItem>)

/** The phone's feed: one lazy column under the shell's bar, the heading scrolling away, the chips then sticking under the bar. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeFeedPhone(
    feed: HomeFeed,
    contentPadding: PaddingValues,
    chips: @Composable (Modifier) -> Unit,
    status: @Composable () -> Unit,
    blocks: HomeBlocks,
    onOpen: (VideoItem) -> Unit,
    onMore: (VideoItem) -> Unit,
    onChannel: (VideoItem) -> Unit,
    downloaded: (VideoItem) -> Boolean,
    errorText: String,
    retryText: String,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
) {
    val listState = rememberLazyListState()
    val keys = remember(feed.items) { uniqueKeys(feed.items) }
    val margin = VideoMetrics.MARGIN_DP.dp
    // The chips take a ground of their own only while the page goes under them.
    val stuck by remember(listState) { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    // The list starts under the bar rather than scrolling beneath it: a sticky header pins to the top of the list, and it must pin below the bar.
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding()), contentPadding = PaddingValues(bottom = contentPadding.calculateBottomPadding())) {
        item(key = "title", contentType = "title") { VideoPageHeading(stringResource(Res.string.video_home_heading), homeDate()) }
        stickyHeader(key = "chips", contentType = "chips") { chips((if (stuck) Modifier.videoSolidGround() else Modifier).padding(vertical = 6.dp)) }
        item(key = "source-status", contentType = "status") { status() }
        when (feed.phase) {
            KioskPhase.LOADING -> {
                item(key = "skeleton-lead", contentType = "skeleton-lead") { CardSkeleton(Modifier.padding(horizontal = margin).padding(top = LEAD_TOP, bottom = LEAD_AFTER), radius = 26.dp) }
                items(count = SKELETON_ROWS, key = { "skeleton-$it" }, contentType = { "skeleton" }) { RowSkeleton() }
            }
            KioskPhase.FAILED -> item(key = "error", contentType = "error") {
                CosmoEmptyState(message = errorText, actionLabel = retryText, onAction = onRetry)
            }
            KioskPhase.READY -> {
                if (feed.empty) item(key = "empty", contentType = "error") {
                    CosmoEmptyState(message = feed.emptyText, actionLabel = retryText, onAction = onRetry)
                }
                if (feed.hasHero) item(key = "hero", contentType = "hero") { blocks.hero(Modifier.padding(start = margin, end = margin, top = LEAD_TOP, bottom = LEAD_AFTER)) }
                val next = minOf(LEAD_ROWS, feed.items.size)
                items(count = next, key = { "feed:${keys[it]}" }, contentType = { "row" }) { HomeRow(feed, feed.items[it], false, onOpen, onMore, downloaded) }
                if (feed.hasContinue) item(key = "continue", contentType = "shelf") { blocks.continueShelf(Modifier) }
                if (feed.hasSubscriptions) item(key = "subscriptions", contentType = "shelf") { blocks.subscriptions(Modifier) }
                if (feed.hasShorts) item(key = "shorts", contentType = "shelf") { blocks.shorts(Modifier.padding(bottom = SHORTS_FEED_BOTTOM)) }
                if (feed.items.size > next && (feed.hasContinue || feed.hasSubscriptions || feed.hasShorts)) {
                    item(key = "more-heading", contentType = "title") { VideoSectionHeading(stringResource(Res.string.video_home_more_for_you)) }
                }
                items(count = feed.items.size - next, key = { "feed:${keys[next + it]}" }, contentType = { "row" }) { HomeRow(feed, feed.items[next + it], false, onOpen, onMore, downloaded) }
                if (feed.loadingMore) {
                    item(key = "more", contentType = "skeleton") { RowSkeleton() }
                }
                if (feed.exhausted) item(key = "end", contentType = "status") { HomeNotice(stringResource(Res.string.video_home_exhausted)) }
            }
        }
    }
    val loadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(listState) {
        snapshotFlow {
            val layout = listState.layoutInfo
            (layout.visibleItemsInfo.lastOrNull()?.index ?: -1) to layout.totalItemsCount
        }.collect { (lastVisible, total) ->
            if (total > 0 && lastVisible >= total - LOAD_AHEAD_CARDS) loadMore()
        }
    }
}

/** The wide page's feed: the heading with the chips beside it, then a lazy grid of [columns] columns that fills the page's width. */
@Composable
private fun HomeFeedWide(
    feed: HomeFeed,
    columns: Int,
    contentPadding: PaddingValues,
    chips: @Composable (Modifier) -> Unit,
    status: @Composable () -> Unit,
    blocks: HomeBlocks,
    onOpen: (VideoItem) -> Unit,
    onMore: (VideoItem) -> Unit,
    onChannel: (VideoItem) -> Unit,
    downloaded: (VideoItem) -> Boolean,
    errorText: String,
    retryText: String,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
) {
    val gridState = rememberLazyGridState()
    val keys = remember(feed.items) { uniqueKeys(feed.items) }
    val margin = VideoMetrics.DESKTOP_MARGIN_DP.dp
    val inset = margin - VideoMetrics.MARGIN_DP.dp
    Column(Modifier.fillMaxSize().padding(top = contentPadding.calculateTopPadding())) {
        Row(Modifier.fillMaxWidth().padding(start = inset), verticalAlignment = Alignment.Bottom) {
            VideoPageHeading(stringResource(Res.string.video_home_heading), homeDate(), Modifier.width(IntrinsicSize.Max))
            chips(Modifier.weight(1f).padding(end = inset, bottom = 16.dp))
        }
        Column(Modifier.padding(horizontal = inset)) { status() }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = margin, end = margin, top = WIDE_FEED_TOP, bottom = contentPadding.calculateBottomPadding()),
            horizontalArrangement = Arrangement.spacedBy(VideoMetrics.GRID_COL_GAP_DP.dp),
            verticalArrangement = Arrangement.spacedBy(WIDE_ROW_GAP),
        ) {
            when (feed.phase) {
                KioskPhase.LOADING -> items(count = columns * 2, key = { "skeleton-$it" }, contentType = { "skeleton" }) { CardSkeleton() }
                KioskPhase.FAILED -> item(key = "error", span = { GridItemSpan(maxLineSpan) }, contentType = "error") {
                    CosmoEmptyState(message = errorText, actionLabel = retryText, onAction = onRetry)
                }
                KioskPhase.READY -> {
                    if (feed.empty) item(key = "empty", span = { GridItemSpan(maxLineSpan) }, contentType = "error") {
                        CosmoEmptyState(message = feed.emptyText, actionLabel = retryText, onAction = onRetry)
                    }
                    val next = if (feed.hasHero) minOf(LEAD_ROWS, feed.items.size) else 0
                    if (feed.hasHero) item(key = "hero", span = { GridItemSpan(maxLineSpan) }, contentType = "hero") {
                        VideoLeadWide(blocks.hero, if (next == 0) null else ({ for (i in 0 until next) HomeRow(feed, feed.items[i], true, onOpen, onMore, downloaded) }))
                    }
                    if (feed.hasContinue) item(key = "continue", span = { GridItemSpan(maxLineSpan) }, contentType = "shelf") {
                        blocks.continueShelf(Modifier.bleedBy(margin).padding(horizontal = inset))
                    }
                    if (feed.hasSubscriptions) item(key = "subscriptions", span = { GridItemSpan(maxLineSpan) }, contentType = "shelf") {
                        blocks.subscriptions(Modifier.bleedBy(margin).padding(horizontal = inset))
                    }
                    if (feed.hasShorts) item(key = "shorts", span = { GridItemSpan(maxLineSpan) }, contentType = "shelf") {
                        blocks.shorts(Modifier.bleedBy(margin).padding(horizontal = inset))
                    }
                    if (feed.items.size > next && (feed.hasContinue || feed.hasSubscriptions || feed.hasShorts)) item(key = "more-heading", span = { GridItemSpan(maxLineSpan) }, contentType = "title") {
                        VideoSectionHeading(stringResource(Res.string.video_home_more_for_you), Modifier.bleedBy(margin).padding(horizontal = inset))
                    }
                    items(count = feed.items.size - next, key = { "feed:${keys[next + it]}" }, contentType = { "card" }) { index -> WideCard(feed.items[next + index], feed.watched[feed.items[next + index].id], onOpen, onMore, onChannel, downloaded) }
                    if (feed.loadingMore) items(count = columns, key = { "more-$it" }, contentType = { "skeleton" }) { CardSkeleton() }
                    // The grid already keeps the page margin: the notice starts where the cards do.
                    if (feed.exhausted) item(key = "end", span = { GridItemSpan(maxLineSpan) }, contentType = "status") { HomeNotice(stringResource(Res.string.video_home_exhausted), side = 0.dp) }
                }
            }
        }
    }
    val loadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(gridState, columns) {
        snapshotFlow {
            val layout = gridState.layoutInfo
            (layout.visibleItemsInfo.lastOrNull()?.index ?: -1) to layout.totalItemsCount
        }.collect { (lastVisible, total) ->
            if (total > 0 && lastVisible >= total - columns * 2) loadMore()
        }
    }
}

/** One small row of the feed, DeArrow's title and picture; a mix or a playlist has no menu, so it shows no dots. */
@Composable
private fun HomeRow(feed: HomeFeed, item: VideoItem, desktop: Boolean, onOpen: (VideoItem) -> Unit, onMore: (VideoItem) -> Unit, downloaded: (VideoItem) -> Boolean) {
    VideoRow(
        item = rememberBranded(item),
        onClick = { onOpen(item) },
        onMore = { onMore(item) },
        watchedFraction = feed.watched[item.id],
        desktop = desktop,
        trailing = if (item.isPlaylistCard) ({}) else null,
        downloaded = downloaded(item),
    )
}

/** "Monday, 14 December": the line over "Video.", as Music's Home has it. */
@Composable
private fun homeDate(): String {
    val now = rememberNowMs()
    return remember(now) { Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)) }
}

/** One card of the grid: the feed card in its cell, DeArrow's title and picture. */
@Composable
private fun WideCard(item: VideoItem, watched: Float?, onOpen: (VideoItem) -> Unit, onMore: (VideoItem) -> Unit, onChannel: (VideoItem) -> Unit, downloaded: (VideoItem) -> Boolean) {
    val shown = rememberBranded(item)
    VideoCardBody(
        item = shown,
        onClick = { onOpen(item) },
        onMore = { onMore(item) },
        modifier = Modifier,
        watchedFraction = watched,
        title = shown.title,
        downloaded = downloaded(item),
        onAvatarClick = if (item.channelId != null) ({ onChannel(item) }) else null,
    )
}

/**
 * The columns of the wide feed: as many as fit [CARD_MIN_DP] (320) dp cards with the page's margins and gaps, from two to five, so
 * the grid always fills the width.
 */
internal fun homeColumns(width: Dp): Int {
    val usable = width.value - 2 * VideoMetrics.DESKTOP_MARGIN_DP + VideoMetrics.GRID_COL_GAP_DP
    return (usable / (CARD_MIN_DP + VideoMetrics.GRID_COL_GAP_DP)).toInt().coerceIn(MIN_COLUMNS, MAX_COLUMNS)
}

/** Asks the feed to catch up (not forced); the feed records the channels it could not load, so a failure here is nothing to show. */
private suspend fun refreshFeed(feed: SubscriptionFeed, force: Boolean = false) {
    try {
        feed.refresh(force = force)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // the feed's own state says which channels failed
    }
}

/** The cards of "From your subscriptions" (a row of the newest; the Subscriptions page has them all). */
private const val SUBSCRIPTION_ROW = 12

/** Room under the Shorts shelf on a phone, before the next card. */
private val SHORTS_FEED_BOTTOM = 16.dp

/** The large card's room: under the chips, and before the first row. */
private val LEAD_TOP = 6.dp
private val LEAD_AFTER = 10.dp

/** The wide grid's room under the chips and between its rows (the video apps leave about 36). */
private val WIDE_FEED_TOP = 4.dp
private val WIDE_ROW_GAP = 28.dp

/** The rows that stand in under the large card while the feed loads. */
private const val SKELETON_ROWS = 5

/** The next page is asked for when one of the last eight rows is on screen. */
private const val LOAD_AHEAD_CARDS = 8

/** The narrowest a card of the wide grid is let be, in dp, and the fewest and most columns. */
private const val CARD_MIN_DP = 320f
private const val MIN_COLUMNS = 2
private const val MAX_COLUMNS = 5
