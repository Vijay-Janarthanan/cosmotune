package com.cosmotune.music.ui.tv.screens

import com.cosmotune.music.playback.rememberLivePlayhead
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.playback.PlayerState
import com.cosmotune.music.playback.playSongs
import com.cosmotune.music.ui.tv.components.ProvideTvComfortScrolling
import com.cosmotune.music.ui.tv.components.TvActivityIndicator
import com.cosmotune.music.ui.tv.components.TvButton
import com.cosmotune.music.ui.tv.components.TvDialog
import com.cosmotune.music.ui.tv.components.TvDialogButton
import com.cosmotune.music.ui.tv.components.TvChromeScrollEffect
import com.cosmotune.music.ui.tv.components.TvColourCard
import com.cosmotune.music.ui.tv.components.TvLockup
import com.cosmotune.music.ui.tv.components.TvSegmented
import com.cosmotune.music.ui.tv.components.TvShelf
import com.cosmotune.music.ui.tv.components.TvShelfTitle
import com.cosmotune.music.ui.tv.components.TvSongRow
import com.cosmotune.music.ui.tv.components.TvTabIcon
import com.cosmotune.music.ui.tv.components.TvTextField
import com.cosmotune.music.ui.tv.components.tvInitialFocus
import com.cosmotune.music.ui.tv.theme.TvDimensions
import com.cosmotune.music.ui.tv.theme.TvGlass
import com.cosmotune.music.ui.tv.theme.TvType
import com.cosmotune.music.ui.tv.player.formatClock
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.podio.PodcastFeed
import com.cosmotune.podio.PodcastShow
import com.cosmotune.podio.PodioCatalogue
import com.cosmotune.podio.PodioItem
import com.cosmotune.podio.PodioLibrary
import com.cosmotune.podio.PodioHistory
import com.cosmotune.podio.PodioSaved
import com.cosmotune.podio.PodioPlaybackPolicy
import com.cosmotune.podio.PodioLiveTitle
import com.cosmotune.podio.PodioQueueEntry
import com.cosmotune.podio.PodioQueueOrder
import com.cosmotune.podio.replaceUpcomingEpisodes
import com.cosmotune.podio.resumable
import com.cosmotune.podio.ui.rememberPodioGuide
import com.cosmotune.podio.ui.ProgrammeReminder
import com.cosmotune.podio.PodioReminder
import com.cosmotune.podio.PodioRefresh
import com.cosmotune.podio.PodioEpisodeTypes
import com.cosmotune.podio.RadioStation
import com.cosmotune.podio.RadioDirectories
import com.cosmotune.podio.PodioStationCheck
import com.cosmotune.podio.YouTubePodcasts
import com.cosmotune.podio.item
import com.cosmotune.podio.localInfo
import com.cosmotune.podio.ui.PodioLocal
import com.cosmotune.podio.ui.radioLanguages
import com.cosmotune.podio.ui.radioRegions
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PodioTabs = listOf("Live radio", "Podcasts", "Saved")

/** Live radio and podcasts share the TV player. Each tab puts its own listening action first. */
@Composable
fun TvPodioScreen(controller: MediaController?, playerState: PlayerState, onNowPlaying: () -> Unit, onTools: () -> Unit) {
    val context = LocalContext.current
    // One catalogue for the process, so the lists it found stay between visits ([cached]).
    val catalogue = remember { TvPodioCatalogue.instance }
    val library by produceState<PodioLibrary?>(null) { value = withContext(Dispatchers.IO) { PodioLibrary(File(context.filesDir, "podio/library.json")) } }
    val store = library ?: return
    val saved by store.state.collectAsState()
    val episodeQueue = remember(store) { store.queue() }
    val queue by episodeQueue.state.collectAsState()
    val scope = rememberCoroutineScope()
    var tab by remember {
        mutableStateOf(if (playerState.song?.videoId?.startsWith("podio:episode:") == true ||
            (queue.resumable(saved, null) != null && playerState.song?.videoId?.startsWith("podio:radio:") != true)
        ) "Podcasts" else "Live radio")
    }
    var query by remember { mutableStateOf("") }
    var radioFilter by remember { mutableStateOf(TvRadioFilter()) }
    var lastRadioKey by remember { mutableStateOf<String?>(null) }
    var stations by remember { mutableStateOf<List<RadioStation>>(emptyList()) }
    var shows by remember { mutableStateOf<List<PodcastShow>>(emptyList()) }
    var feed by remember { mutableStateOf<PodcastFeed?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var work by remember { mutableStateOf<Job?>(null) }
    var serial by remember { mutableIntStateOf(0) }
    fun run(block: suspend () -> Unit) {
        work?.cancel(); val token = ++serial; work = scope.launch {
            loading = true; error = null
            try { block() } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (token == serial) error = "Podio could not load this selection. Please retry." }
            finally { if (token == serial) loading = false }
        }
    }
    /**
     * The list [entry] showed last comes back at once (from memory, or the disk after a restart) and stays while it refreshes; inside
     * the freshness window it is not asked for again. A failed refresh keeps it and notes that it could not refresh.
     */
    suspend fun <T> cached(entry: com.cosmotune.cache.CachedLoad<T>, show: (T) -> Unit) {
        entry.restore()
        entry.state.value.data?.let(show)
        if (entry.isFresh) return
        entry.fetchNow()
        val state = entry.state.value
        state.data?.let(show)
        if (state.error != null) {
            if (state.data == null) throw IllegalStateException(state.error)
            error = "Couldn't refresh. Showing the list from before."
        }
    }
    fun search() = run {
        feed = null
        val typed = query.trim()
        // Stations near the listener first (their country in their language, then their country, then their language).
        if (tab == "Live radio") {
            val filter = radioFilter
            val key = "podio:tv:stations:v2:$typed|$filter"
            if (lastRadioKey != key) { lastRadioKey = key; stations = emptyList() }
            val worldwide = typed.isBlank() && filter.country.isBlank() && filter.language.isBlank() && filter.genre.isBlank() && filter.source != RadioDirectories.BROWSER
            val codec = com.cosmotune.cache.CacheCodec.json(kotlinx.serialization.builtins.ListSerializer(RadioStation.serializer()))
            cached(com.cosmotune.cache.PageCache.shared.entry(key, com.cosmotune.cache.SLOW_FRESH_MS,
                codec.takeUnless { worldwide }) {
                withContext(Dispatchers.Default) {
                    val list = catalogue.stations(typed, filter.country, filter.language, tag = filter.genre, source = filter.source)
                    PodioLocal.rank(list, PodioLocal.current())
                }
            }) { stations = it }
        }
        else if (tab == "Podcasts" && PodioCatalogue.httpUrl(typed) != null) feed = catalogue.feed(typed)
        else if (tab == "Podcasts") cached(com.cosmotune.cache.PageCache.shared.entry("podio:tv:shows:$query", com.cosmotune.cache.SLOW_FRESH_MS,
            com.cosmotune.cache.CacheCodec.json(kotlinx.serialization.builtins.ListSerializer(PodcastShow.serializer()))) {
            catalogue.podcasts(query)
        }) { shows = it }
    }
    fun episodeItem(entry: PodioQueueEntry) = entry.episode.item().let { item ->
        item.copy(artwork = item.artwork.ifBlank { entry.show.artwork }, skipSilence = saved.skipSilenceByShow[entry.show.id])
    }
    fun play(item: PodioItem, station: RadioStation? = null, entry: PodioQueueEntry? = null, startMs: Long? = null) {
        val player = controller ?: return
        // Selecting the currently playing row should open controls without
        // replacing the queue or seeking to an older stored bookmark.
        if (tvExpandPodio(item.id, player.currentMediaItem?.mediaId, startMs,
                player.playerError != null || player.playbackState == androidx.media3.common.Player.STATE_ENDED)) {
            onNowPlaying()
            return
        }
        run {
            val position = startMs ?: withContext(Dispatchers.IO) { store.resumePosition(item.id, item.durationSeconds * 1000) }
            val tuned = station?.let { catalogue.playableStation(it) }
            val resolved = tuned?.item() ?: item
            withContext(Dispatchers.IO) {
                if (tuned != null) store.update { PodioHistory.played(it, tuned) }
                if (entry != null) episodeQueue.update { PodioQueueOrder.play(it, entry) }
            }
            player.playSongs(listOf(resolved.song()), 0, startPositionMs = position)
            if (entry != null) replaceUpcomingEpisodes(player, episodeQueue.state.value.entries.map(::episodeItem))
            if (item.live) scope.launch { catalogue.stationPlayed(item.id.removePrefix("podio:radio:")) }
            onNowPlaying()
        }
    }
    fun playEpisode(entry: PodioQueueEntry) = play(episodeItem(entry), entry = entry)
    fun toggleQueue(entry: PodioQueueEntry) = run {
        withContext(Dispatchers.IO) {
            episodeQueue.update { state ->
                if (state.entries.any { it.id == entry.id }) PodioQueueOrder.remove(state, entry.id)
                else PodioQueueOrder.add(state, entry)
            }
        }
        controller?.let { replaceUpcomingEpisodes(it, episodeQueue.state.value.entries.map(::episodeItem)) }
    }
    fun favorite(station: RadioStation) = run { withContext(Dispatchers.IO) { store.update { old -> old.copy(stations = if (old.stations.any { it.id == station.id }) old.stations.filterNot { it.id == station.id } else old.stations + station) } } }
    fun follow(show: PodcastShow) = run { withContext(Dispatchers.IO) { store.update { old -> old.copy(shows = if (old.shows.any { it.feed == show.feed }) old.shows.filterNot { it.feed == show.feed } else old.shows + show) } } }
    fun changeSkipSilence(show: PodcastShow) = run { withContext(Dispatchers.IO) {
        store.update { old -> old.copy(skipSilenceByShow = when (old.skipSilenceByShow[show.id]) {
            null -> old.skipSilenceByShow + (show.id to true)
            true -> old.skipSilenceByShow + (show.id to false)
            false -> old.skipSilenceByShow - show.id
        }) }
    } }
    LaunchedEffect(tab, radioFilter) { if (tab != "Saved") search() }
    var openedShow by remember { mutableStateOf<String?>(null) }
    var returningShow by remember { mutableStateOf<String?>(null) }
    fun openShow(show: PodcastShow, featured: Boolean = false) = run {
        val loaded = catalogue.feed(show.feed)
        openedShow = if (featured) "featured:${show.id}" else show.id
        feed = loaded
    }
    @Composable
    fun featuredFocus(show: PodcastShow) = Modifier.tvInitialFocus(returningShow == "featured:${show.id}")
        .onFocusChanged { if (it.hasFocus) returningShow = null }
    fun back() {
        work?.cancel()
        ++serial
        loading = false
        returningShow = openedShow
        openedShow = null
        feed = null
    }
    BackHandler(feed != null, ::back)

    val playing = playerState.song?.takeIf { it.videoId.startsWith("podio:") }
    val liveId = playing?.videoId?.takeIf { it.startsWith("podio:radio:") }?.removePrefix("podio:radio:")
    val stream = if (liveId == null) null else playing?.localUri ?: saved.recentStations.firstOrNull { it.id == liveId }?.url
    val guide = rememberPodioGuide(catalogue, stream)
    ProgrammeReminder(store, catalogue, playing?.videoId, playerState.position.positionMs,
        tune = { play(it.item(), it) }, resume = { entry, at -> play(episodeItem(entry), entry = entry, startMs = at) })
    var types by remember(feed?.show?.id) { mutableStateOf(emptySet<String>()) }
    var latest by remember { mutableStateOf(emptyList<PodioQueueEntry>()) }
    LaunchedEffect(tab, saved.shows, saved.feedChecks) {
        if (tab == "Saved") latest = withContext(Dispatchers.IO) {
            saved.shows.mapNotNull { show -> store.cachedEpisodes(show).firstOrNull()?.let { PodioQueueEntry(it, show) } }
        }
    }
    var guideOpen by remember(liveId) { mutableStateOf(false) }
    var liveTitle by remember(stream) { mutableStateOf<String?>(null) }
    LaunchedEffect(stream, playerState.isPlaying, guide?.now) {
        liveTitle = null
        if (stream == null || !playerState.isPlaying || guide?.now != null) return@LaunchedEffect
        while (isActive) {
            liveTitle = PodioLiveTitle.recent(stream) ?: catalogue.nowPlaying(stream)
            delay(30_000)
        }
    }
    if (guideOpen && guide != null) TvDialog({ guideOpen = false }, playing?.title.orEmpty()) {
        Column(Modifier.padding(12.dp)) {
            guide.now?.let { PodioNote("On now · ${it.timeRange()}\n${it.title}") }
            guide.next?.let { PodioNote("Up next · ${it.timeRange()}\n${it.title}") }
            val station = saved.recentStations.firstOrNull { it.id == liveId } ?: saved.stations.firstOrNull { it.id == liveId }
            guide.next?.let { next -> if (station != null) {
                val reminder = PodioReminder(station, next)
                TvDialogButton(if (saved.reminder == reminder) "Cancel reminder" else "Remind me in Podio", {
                    guideOpen = false
                    run { withContext(Dispatchers.IO) { store.update { it.copy(reminder = if (it.reminder == reminder) null else reminder) } } }
                })
            } }
            TvDialogButton("Close", { guideOpen = false }, initialFocus = true)
        }
    }
    val togglePlay: () -> Unit = { controller?.let { if (it.isPlaying) it.pause() else it.play() } }
    // Keep the station/show viewport separate from the episode page. The row that launched
    // a show is still in view when Back is pressed, even after scrolling through its episodes.
    val catalogueState = rememberLazyListState()
    val listState = if (feed == null) catalogueState else rememberLazyListState()
    TvChromeScrollEffect(listState)
    val side = TvDimensions.SafeMarginHorizontal

    BoxWithConstraints(Modifier.fillMaxSize()) {
    val available = (maxWidth - side * 2).coerceAtLeast(1.dp)
    val perRow = ((available + TvDimensions.CardSpacing) / (112.dp + TvDimensions.CardSpacing)).toInt().coerceIn(1, 8)
    val stationWidth = ((available - TvDimensions.CardSpacing * (perRow - 1)) / perRow).coerceAtMost(156.dp)
    ProvideTvComfortScrolling(top = TvDimensions.ContentTop, bottom = 48.dp) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = if (feed == null) TvDimensions.ContentTop else 0.dp, bottom = 64.dp),
        ) {
            val opened = feed
            if (opened != null) {
                item(key = "show") {
                    val entry = remember(opened, saved, playing?.videoId, queue.current?.id) {
                        tvPodcastPick(opened, saved, playing?.videoId, queue.current?.id)
                    }
                    val status = entry?.let { tvEpisodeStatus(saved, it) }
                    val active = entry != null && entry.id == playing?.videoId
                    val following = saved.shows.any { it.feed == opened.show.feed }
                    val count = opened.episodes.size
                    TvColourCard(
                        cover = opened.show.artwork.ifBlank { entry?.episode?.artwork.orEmpty() },
                        key = opened.show.feed,
                        label = if (count == 1) "Podcast  ·  1 episode" else "Podcast  ·  $count episodes",
                        title = opened.show.title,
                        subtitle = opened.show.author,
                        description = listOfNotNull(entry?.episode?.title, status?.label).joinToString("  ·  "),
                        action = when {
                            active && playerState.isPlaying -> "Pause"
                            active || status?.resumable == true -> "Resume"
                            else -> "Play episode"
                        },
                        glyph = CosmoIcons.Mic,
                        actionIcon = if (active && playerState.isPlaying) CosmoIcons.Pause else CosmoIcons.Play,
                        onAction = { if (active) togglePlay() else entry?.let(::playEpisode) },
                        actionEnabled = entry != null && controller != null,
                        actionModifier = Modifier.tvInitialFocus(entry != null && controller != null),
                        progress = status?.fraction?.let { value -> { value } },
                        underTabs = true,
                    ) {
                        if (active) {
                            TvButton("Now playing", onNowPlaying, icon = CosmoIcons.Expand)
                        } else if (entry != null && entry.id != queue.current?.id && !queue.gesturesLocked) {
                            val queued = queue.entries.any { it.id == entry.id }
                            TvTabIcon(CosmoIcons.Queue, if (queued) "Remove from Up next" else "Add to Up next",
                                selected = queued, onClick = { toggleQueue(entry) })
                        }
                        TvButton(if (following) "Unfollow" else "Follow", { follow(opened.show) })
                        if (following) TvButton(when (saved.skipSilenceByShow[opened.show.id]) {
                            true -> "Skip silence"; false -> "Keep silence"; null -> "Silence, App default"
                        }, { changeSkipSilence(opened.show) })
                        TvButton("Back", ::back, Modifier.tvInitialFocus(entry == null || controller == null))
                    }
                }
                if (loading) item(key = "loading") { PodioLoading() }
                error?.let { message -> item(key = "error") { PodioNote(message) } }
                if (opened.episodes.isNotEmpty()) item(key = "queueHint") {
                    PodioNote("Hold select to add or remove an episode from Up next.")
                }
                if (opened.episodes.any { it.episodeType != null }) item(key = "types") {
                    Row(Modifier.padding(horizontal = side), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvButton("All", { types = emptySet() })
                        PodioEpisodeTypes.labels.forEach { (key, label) ->
                            TvButton((if (key in types) "✓ " else "") + label, { types = if (key in types) types - key else types + key })
                        }
                    }
                }
                items(opened.episodes.filter { PodioEpisodeTypes.accepts(it, types) }, key = { it.id }) { episode ->
                    val entry = PodioQueueEntry(episode, opened.show)
                    val item = episodeItem(entry)
                    val status = tvEpisodeStatus(saved, entry)
                    val length = episode.durationSeconds.takeIf { it > 0 }?.let { formatClock(it * 1000) }
                    TvSongRow(
                        song = Song(
                            videoId = item.id,
                            title = episode.title,
                            artist = listOfNotNull("Queued".takeIf { queue.entries.any { it.id == entry.id } },
                                episode.published.takeIf { it.isNotBlank() }, length, status.label).joinToString("  ·  "),
                            thumbnailUrl = item.artwork.takeIf { it.isNotBlank() },
                        ),
                        onClick = { playEpisode(entry) },
                        onLongClick = if (queue.current?.id == entry.id || queue.gesturesLocked) null else ({ toggleQueue(entry) }),
                        isCurrent = playing?.videoId == item.id,
                        isPlaying = playerState.isPlaying,
                        modifier = Modifier.padding(horizontal = side),
                    )
                }
                if (opened.nextPage != null) item(key = "older") {
                    Box(Modifier.padding(horizontal = side, vertical = 8.dp)) {
                        TvButton("Load older episodes", { run { feed = catalogue.moreEpisodes(opened) } }, enabled = !loading)
                    }
                }
            } else {
                item(key = "tabs") {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = side, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TvSegmented(
                            options = PodioTabs,
                            selectedIndex = PodioTabs.indexOf(tab),
                            onSelect = { i ->
                                if (PodioTabs[i] != tab) {
                                    work?.cancel()
                                    feed = null
                                    query = ""
                                    tab = PodioTabs[i]
                                }
                            },
                        )
                        TvButton("Globe, downloads and subscriptions", onTools)
                        if (guide != null) TvButton("Station guide", { guideOpen = true })
                    }
                }
                val radio = when (tab) {
                    "Saved" -> saved.stations
                    "Live radio" -> stations
                    else -> emptyList()
                }
                val podcasts = when (tab) {
                    "Saved" -> saved.shows
                    "Podcasts" -> shows
                    else -> emptyList()
                }
                val resume = queue.resumable(saved, playing?.videoId)
                val here = playing?.takeIf {
                    tab == "Saved" || (tab == "Live radio") == (liveId != null)
                }
                val discover = query.isBlank() && here == null
                if (here != null) item(key = "playing") {
                    val live = liveId != null
                    val duration = playerState.durationMs
                    val position = playerState.position
                    val head = rememberLivePlayhead(position, playerState.isPlaying)
                    val second by remember(position) { derivedStateOf { position.positionMs / 1000L } }
                    val line = if (live) guide?.now?.let { "${it.title}  ·  ${it.until()}" }
                        ?: liveTitle?.takeUnless { it.equals(here.title, ignoreCase = true) }
                    else if (duration > 0L) "${formatClock((duration - second * 1000L).coerceAtLeast(0L))} left" else null
                    TvColourCard(
                        cover = here.thumbnailUrl,
                        key = here.videoId,
                        label = if (live) "Live radio" else if (playerState.isPlaying) "Now playing" else "Continue listening",
                        title = here.title,
                        subtitle = listOfNotNull(here.artist.takeIf(String::isNotBlank), line).joinToString("  ·  "),
                        glyph = if (live) CosmoIcons.Radio else CosmoIcons.Mic,
                        action = if (playerState.isPlaying) "Pause" else if (live) "Listen live" else "Resume",
                        actionIcon = if (playerState.isPlaying) CosmoIcons.Pause else CosmoIcons.Play,
                        actionEnabled = controller != null,
                        onAction = togglePlay,
                        progress = if (!live && duration > 0L) ({ head.fraction(duration) }) else null,
                        fallback = if (live) ({ StationMark(here.title) }) else null,
                    ) {
                        TvButton("Now playing", onNowPlaying, icon = CosmoIcons.Expand)
                    }
                }
                if (discover && tab == "Live radio" && radioFilter == TvRadioFilter()) {
                    val recent = saved.recentStations.firstOrNull { PodioStationCheck.status(it) == null }
                    val station = recent ?: radio.firstOrNull { PodioStationCheck.status(it) == null }
                    if (station != null) item(key = "station") {
                        val isSaved = saved.stations.any { it.id == station.id }
                        TvColourCard(
                            cover = station.artwork,
                            key = station.id,
                            label = if (recent != null) "Listen again" else "Live radio",
                            title = station.name,
                            subtitle = station.localInfo(),
                            description = listOfNotNull(station.codec.takeIf(String::isNotBlank),
                                station.bitrate.takeIf { it > 0 }?.let { "$it kbps" }).joinToString("  ·  "),
                            glyph = CosmoIcons.Radio,
                            action = "Listen live",
                            actionEnabled = controller != null,
                            onAction = { play(station.item(), station) },
                            fallback = { StationMark(station.name) },
                        ) {
                            TvTabIcon(if (isSaved) CosmoIcons.HeartFill else CosmoIcons.Heart,
                                if (isSaved) "Remove station from Saved" else "Save station", selected = isSaved,
                                onClick = { favorite(station) })
                        }
                    }
                }
                if (tab == "Podcasts" && query.isBlank()) {
                    if (discover && resume != null) item(key = "resume") {
                        val current = episodeItem(resume)
                        val status = tvEpisodeStatus(saved, resume)
                        TvColourCard(
                            cover = current.artwork,
                            key = current.id,
                            label = "Continue listening",
                            title = current.title,
                            subtitle = listOf(resume.show.title, status.label).joinToString("  ·  "),
                            glyph = CosmoIcons.Mic,
                            action = "Resume",
                            onAction = { playEpisode(resume) },
                            actionEnabled = controller != null,
                            progress = status.fraction?.let { value -> { value } },
                        ) {
                            TvButton("View episodes", { openShow(resume.show, featured = true) }, featuredFocus(resume.show), icon = CosmoIcons.List)
                        }
                    } else if (discover && podcasts.isNotEmpty()) item(key = "podcast") {
                        val show = podcasts.first()
                        TvColourCard(
                            cover = show.artwork, key = show.id, label = "Podcast",
                            title = show.title, subtitle = show.author, glyph = CosmoIcons.Mic,
                            action = "View episodes", actionIcon = CosmoIcons.List, onAction = { openShow(show, featured = true) },
                            actionModifier = featuredFocus(show),
                        )
                    }
                    if (queue.entries.isNotEmpty()) item(key = "upNext") {
                        TvShelf(
                            title = "Up next (${queue.entries.size})",
                            subtitle = if (queue.gesturesLocked) "Select to play" else "Select to play, hold select to remove",
                            items = queue.entries,
                            key = { it.id },
                        ) { entry ->
                            val item = episodeItem(entry)
                            val status = tvEpisodeStatus(saved, entry)
                            TvLockup(
                                title = item.title,
                                subtitle = listOfNotNull(
                                    if (status.resumable) status.label else item.durationSeconds.takeIf { it > 0 }?.let { formatClock(it * 1000) },
                                    item.author.takeIf(String::isNotBlank),
                                ).joinToString("  ·  "),
                                artworkUrl = item.artwork,
                                width = 146.dp,
                                progress = status.fraction,
                                onClick = { playEpisode(entry) },
                                onLongClick = if (queue.gesturesLocked) null else ({ toggleQueue(entry) }),
                            )
                        }
                    }
                }
                if (tab != "Saved") item(key = "search") {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(horizontal = side).padding(bottom = 6.dp)) {
                        TvTextField(query, { query = it }, if (tab == "Live radio") "Station name" else "Podcast name or public feed/show link", Modifier.weight(1f), onImeAction = ::search)
                        TvButton("Search", ::search, enabled = !loading)
                    }
                }
                if (tab == "Live radio") item(key = "radioFilters") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = side, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvRadioChoice("Region", radioRegions, radioFilter.country, Modifier.weight(1f)) { radioFilter = radioFilter.copy(country = it) }
                        TvRadioChoice("Language", radioLanguages, radioFilter.language, Modifier.weight(1f)) { radioFilter = radioFilter.copy(language = it) }
                        TvRadioChoice("Genre", RadioDirectories.tags, radioFilter.genre, Modifier.weight(1f)) { radioFilter = radioFilter.copy(genre = it) }
                        TvRadioChoice("Directory", RadioDirectories.choices, radioFilter.source, Modifier.weight(1f)) { radioFilter = radioFilter.copy(source = it) }
                    }
                }
                if (loading) item(key = "loading") { PodioLoading() }
                error?.let { message -> item(key = "error") { PodioNote(message) } }

                if (radio.isNotEmpty()) {
                    item(key = "stationsTitle") {
                        TvShelfTitle(title = "Stations (${radio.size})", subtitle = "Select to play, hold select to save or unsave", modifier = Modifier.padding(top = 10.dp))
                    }
                    items((radio.size + perRow - 1) / perRow, key = { "stations:" + radio[it * perRow].id }) { index ->
                        val row = radio.subList(index * perRow, minOf((index + 1) * perRow, radio.size))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(TvDimensions.CardSpacing),
                            modifier = Modifier.padding(horizontal = side).padding(top = 10.dp, bottom = 6.dp),
                        ) {
                            row.forEach { station ->
                                val item = station.item()
                                val isSaved = saved.stations.any { it.id == station.id }
                                TvLockup(
                                    title = station.name,
                                    subtitle = PodioStationCheck.status(station) ?: listOfNotNull("Saved".takeIf { isSaved },
                                        station.localInfo().takeIf { it.isNotBlank() }, "Famelack".takeIf { station.fromFamelack }).joinToString(" · ").ifBlank { "Live" },
                                    artworkUrl = station.artwork.takeIf { it.isNotBlank() },
                                    width = stationWidth,
                                    now = playing?.videoId == item.id,
                                    onClick = { if (controller != null) play(item, station) },
                                    onLongClick = { favorite(station) },
                                    overlay = if (station.artwork.isBlank()) ({ StationMark(station.name) }) else null,
                                )
                            }
                        }
                    }
                }
                if (tab == "Saved" && saved.shows.isNotEmpty()) {
                    item(key = "check-shows") {
                        TvButton(if (saved.shows.size > 40) "Check next 40 shows" else "Check followed shows", {
                            run { PodioRefresh.refreshBatch(store, catalogue, saved.shows, inbox = true) }
                        }, Modifier.padding(horizontal = side), enabled = !loading)
                    }
                    items(latest, key = { "latest:" + it.show.id }) { entry ->
                        TvSongRow(song = episodeItem(entry).song(), onClick = { playEpisode(entry) }, modifier = Modifier.padding(horizontal = side))
                    }
                }
                if (podcasts.isNotEmpty()) {
                    item(key = "showsTitle") { TvShelfTitle(title = if (tab == "Saved") "Following (${podcasts.size})" else "Shows (${podcasts.size})", modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)) }
                    items(podcasts, key = { "show:${it.id}" }) { show ->
                        TvSongRow(
                            song = Song(videoId = "show:" + show.id, title = show.title, artist = if (saved.feedChecks[show.id]?.failed == true) "Feed unavailable · ${show.author}" else show.author, thumbnailUrl = show.artwork.takeIf { it.isNotBlank() }, durationText = "EPISODES"),
                            onClick = { openShow(show) },
                            modifier = Modifier.padding(horizontal = side)
                                .tvInitialFocus(returningShow == show.id)
                                .onFocusChanged { if (it.hasFocus) returningShow = null },
                        )
                    }
                }
                if (!loading && radio.isEmpty() && podcasts.isEmpty()) item(key = "empty") {
                    PodioNote(if (tab == "Saved") "Save a station or follow a podcast to find it here." else "No results. Try another search.")
                }
            }
        }
    }
    }
}

internal data class TvEpisodeStatus(val elapsedMs: Long, val durationMs: Long, val finished: Boolean) {
    val resumable: Boolean get() = !finished && elapsedMs > 0L
    val fraction: Float? get() = if (resumable && durationMs > 0L) elapsedMs.toFloat() / durationMs else null
    val label: String get() = when {
        finished -> "Heard"
        !resumable -> "New"
        durationMs <= 0L -> "In progress"
        else -> "${formatClock(durationMs - elapsedMs)} left"
    }
}

internal fun tvExpandPodio(selected: String, current: String?, startMs: Long?, restart: Boolean): Boolean =
    selected == current && startMs == null && !restart

/** The same completion threshold as the player. A publisher may omit the episode length. */
internal fun tvEpisodeStatus(saved: PodioSaved, entry: PodioQueueEntry): TvEpisodeStatus {
    val id = entry.id
    val elapsed = saved.progress[id] ?: 0L
    val duration = entry.episode.durationSeconds * 1000L
    return TvEpisodeStatus(elapsed, duration, id in saved.completedEpisodes || PodioPlaybackPolicy.isFinished(elapsed, duration))
}

/** Continue the playing episode, then an unfinished episode of this show, then the next unheard one. */
internal fun tvPodcastPick(feed: PodcastFeed, saved: PodioSaved, playingId: String?, currentId: String?): PodioQueueEntry? {
    var started: PodioQueueEntry? = null
    var unheard: PodioQueueEntry? = null
    for (episode in feed.episodes) {
        val entry = PodioQueueEntry(episode, feed.show)
        if (entry.id == playingId) return entry
        val status = tvEpisodeStatus(saved, entry)
        if (status.resumable && (started == null || entry.id == currentId)) started = entry
        if (unheard == null && !status.finished && !status.resumable) unheard = entry
    }
    return started ?: unheard ?: feed.episodes.firstOrNull()?.let { PodioQueueEntry(it, feed.show) }
}

private data class TvRadioFilter(val country: String = "", val language: String = "", val genre: String = "", val source: String = "")

/** The same choices as Orbit with the TV's own remote-focusable buttons and dialog. */
@Composable
private fun TvRadioChoice(title: String, choices: List<Pair<String, String>>, value: String, modifier: Modifier, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val index = choices.indexOfFirst { it.first == value }.coerceAtLeast(0)
    TvButton(if (index == 0) title else choices[index].second, { open = true }, modifier, isPrimary = index > 0)
    if (open) TvDialog({ open = false }, title) {
        val list = rememberLazyListState(initialFirstVisibleItemIndex = index)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp), state = list, contentPadding = PaddingValues(8.dp)) {
            items(choices.size, key = { choices[it].first }) { position ->
                val (id, name) = choices[position]
                TvDialogButton(name, { open = false; select(id) }, initialFocus = position == index)
            }
        }
    }
}

/** A station with no logo: the first letters of its name inside the disc, as the board draws "FM 98". */
@Composable
private fun StationMark(name: String) {
    Box(Modifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
        Text(
            text = name.split(' ').filter { it.isNotBlank() }.take(2).joinToString(" ") { it.take(5) }.uppercase(),
            style = TvType.Label,
            color = TvGlass.TextPrimary,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PodioLoading() {
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.Center) { TvActivityIndicator() }
}

@Composable
private fun PodioNote(text: String) {
    Text(
        text,
        style = TvType.Callout,
        color = TvGlass.TextSecondary,
        modifier = Modifier.padding(horizontal = TvDimensions.SafeMarginHorizontal, vertical = 12.dp),
    )
}

/** The TV's Podio catalogue, for the process. */
private object TvPodioCatalogue {
    val instance: PodioCatalogue by lazy { PodioCatalogue(youtubePodcasts = YouTubePodcasts()) }
}
