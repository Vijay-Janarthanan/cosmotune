package com.cosmotune.music.ui.tv.screens

import com.cosmotune.music.playback.rememberLivePlayhead
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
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
import com.cosmotune.music.ui.tv.components.TvShelfTitle
import com.cosmotune.music.ui.tv.components.TvSongRow
import com.cosmotune.music.ui.tv.components.TvTextField
import com.cosmotune.music.ui.tv.components.tvInitialFocus
import com.cosmotune.music.ui.tv.theme.TvDimensions
import com.cosmotune.music.ui.tv.theme.TvGlass
import com.cosmotune.music.ui.tv.theme.TvType
import com.cosmotune.podio.PodcastFeed
import com.cosmotune.podio.PodcastShow
import com.cosmotune.podio.PodioCatalogue
import com.cosmotune.podio.PodioItem
import com.cosmotune.podio.PodioLibrary
import com.cosmotune.podio.PodioHistory
import com.cosmotune.podio.PodioLiveTitle
import com.cosmotune.podio.PodioQueueEntry
import com.cosmotune.podio.PodioQueueOrder
import com.cosmotune.podio.replaceUpcomingEpisodes
import com.cosmotune.podio.resumable
import com.cosmotune.podio.ui.rememberPodioGuide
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

private val PodioTabs = listOf("Radio", "Podcasts", "Saved")

/** How many station discs sit in one row of the grid. */
private const val StationsPerRow = 6

/**
 * Podio on the TV (board batch-be section C, made for the sofa): public radio and podcasts, with playback in the TV's own player.
 * The page is "Radio." with Radio, Podcasts and Saved as chips; what Podio is playing is the colour card at the top ("● LIVE" for a
 * station) with play in the bite. Stations are discs with their logo inside, the one on air wearing the orbit; select plays one,
 * holding select saves or unsaves it. Podcasts and their episodes are Orbit rows; a show's page is the album page — the show's
 * colour card, then its episodes with length, date and how much is heard.
 */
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
    var tab by remember { mutableStateOf("Radio") }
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
        if (tab == "Radio") {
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
    fun play(item: PodioItem, station: RadioStation? = null, entry: PodioQueueEntry? = null) {
        val player = controller ?: return
        run {
            val position = withContext(Dispatchers.IO) { store.resumePosition(item.id, item.durationSeconds * 1000) }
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

    ProvideTvComfortScrolling(top = TvDimensions.ContentTop, bottom = 48.dp) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = TvDimensions.ContentTop, bottom = 64.dp),
        ) {
            val opened = feed
            if (opened != null) {
                item(key = "show") {
                    val first = opened.episodes.firstOrNull()?.item()?.copy(skipSilence = saved.skipSilenceByShow[opened.show.id])
                    val following = saved.shows.any { it.feed == opened.show.feed }
                    TvColourCard(
                        cover = opened.show.artwork.takeIf { it.isNotBlank() },
                        key = opened.show.feed,
                        label = "Podcast, " + (if (opened.episodes.size == 1) "1 episode" else "${opened.episodes.size} episodes"),
                        title = opened.show.title,
                        subtitle = opened.show.author,
                        playing = first != null && playing?.videoId == first.id && playerState.isPlaying,
                        onPlay = { opened.episodes.firstOrNull()?.let { playEpisode(PodioQueueEntry(it, opened.show)) } },
                        playEnabled = first != null && controller != null,
                        ring = false,
                        height = 232.dp,
                        modifier = Modifier.padding(horizontal = side).padding(bottom = 12.dp),
                        below = {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 14.dp)) {
                                TvButton("Back", ::back, Modifier.tvInitialFocus())
                                TvButton(if (following) "Unfollow" else "Follow", { follow(opened.show) })
                                if (following) TvButton(when (saved.skipSilenceByShow[opened.show.id]) {
                                    true -> "Skip silence"; false -> "Keep silence"; null -> "Silence, App default"
                                }, { changeSkipSilence(opened.show) })
                            }
                        },
                    )
                }
                if (loading) item(key = "loading") { PodioLoading() }
                error?.let { message -> item(key = "error") { PodioNote(message) } }
                if (opened.episodes.isNotEmpty()) item(key = "queueHint") {
                    PodioNote("Hold select to add or remove an episode from Up next.")
                }
                items(opened.episodes, key = { it.id }) { episode ->
                    val entry = PodioQueueEntry(episode, opened.show)
                    val item = episodeItem(entry)
                    val heard = saved.progress[item.id] ?: 0L
                    val length = episode.durationSeconds.takeIf { it > 0 }?.let { "${(it + 30) / 60} min" }
                    val state = when {
                        item.id in saved.completedEpisodes -> "heard"
                        heard > 0 && episode.durationSeconds > 0 -> "${(episode.durationSeconds * 1000 - heard).coerceAtLeast(0) / 60_000 + 1} min left"
                        heard > 0 -> "resume"
                        else -> "new"
                    }
                    TvSongRow(
                        song = Song(
                            videoId = item.id,
                            title = episode.title,
                            artist = listOfNotNull("Queued".takeIf { queue.entries.any { it.id == entry.id } },
                                episode.published.takeIf { it.isNotBlank() }, length, state).joinToString(", "),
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
                item(key = "head") {
                    Column(Modifier.padding(horizontal = side).padding(bottom = 8.dp)) {
                        Text(
                            text = when (tab) {
                                "Radio" -> if (stations.isEmpty()) "Public radio" else "${stations.size} stations"
                                "Podcasts" -> "PODCASTS"
                                else -> "${saved.stations.size} stations, ${saved.shows.size} shows"
                            },
                            style = TvType.Label,
                            color = TvGlass.TextSecondary,
                        )
                        Text(
                            buildAnnotatedString {
                                append(tab)
                                withStyle(SpanStyle(color = TvGlass.Peach)) { append(".") }
                            },
                            style = TvType.LargeTitle,
                            color = TvGlass.TextPrimary,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                item(key = "tabs") {
                    TvSegmented(
                        options = PodioTabs,
                        selectedIndex = PodioTabs.indexOf(tab),
                        onSelect = { i -> work?.cancel(); feed = null; query = ""; tab = PodioTabs[i] },
                        modifier = Modifier.padding(horizontal = side).padding(bottom = 10.dp),
                    )
                }
                item(key = "podio-tools") {
                    Row(Modifier.padding(horizontal = side, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvButton("Globe, downloads and subscriptions", onTools)
                        if (guide != null) TvButton("Station guide", { guideOpen = true })
                    }
                }
                val resume = queue.resumable(saved, playing?.videoId)
                if (playing != null && !(tab == "Podcasts" && liveId != null)) item(key = "playing") {
                    val live = playing.videoId.startsWith("podio:radio:")
                    val duration = playerState.durationMs
                    val head = rememberLivePlayhead(playerState.position, playerState.isPlaying)
                    TvColourCard(
                        cover = playing.thumbnailUrl,
                        key = playing.videoId,
                        label = if (live) listOf("● Live", playing.artist).filter(String::isNotBlank).joinToString(", ") else "Podcast, " + playing.artist,
                        title = playing.title,
                        subtitle = if (live) guide?.now?.let { "${it.title} · ${it.until()}" }
                            ?: liveTitle?.takeUnless { it.equals(playing.title, ignoreCase = true) } ?: "Live radio"
                            else remainingEpisode(saved.progress[playing.videoId], duration),
                        playing = playerState.isPlaying,
                        onPlay = togglePlay,
                        onClick = onNowPlaying,
                        spinning = playerState.isPlaying,
                        progress = if (live) null else ({ if (duration > 0) head.fraction(duration) else null }),
                        discContent = if (playing.thumbnailUrl == null) ({ StationMark(playing.title) }) else null,
                        modifier = Modifier.padding(horizontal = side).padding(top = 4.dp, bottom = 14.dp),
                    )
                }
                if (tab == "Podcasts" && query.isBlank()) {
                    if (resume != null && resume.id != playing?.videoId) item(key = "resume") {
                        val current = episodeItem(resume)
                        TvColourCard(current.artwork.takeIf { it.isNotBlank() }, current.id, "Continue · ${resume.show.title}", current.title,
                            remainingEpisode(saved.progress[current.id], current.durationSeconds * 1000L),
                            playing = false, onPlay = { playEpisode(resume) }, playEnabled = controller != null,
                            modifier = Modifier.padding(horizontal = side, vertical = 8.dp))
                    }
                    if (queue.entries.isNotEmpty()) {
                        item(key = "upNext") { TvShelfTitle(title = "Up next (${queue.entries.size})",
                            subtitle = if (queue.gesturesLocked) "Select to play" else "Select to play, hold select to remove",
                            modifier = Modifier.padding(top = 8.dp)) }
                        items(queue.entries, key = { "queue:" + it.id }) { entry ->
                            TvSongRow(episodeItem(entry).song(), { playEpisode(entry) }, Modifier.padding(horizontal = side),
                                onLongClick = if (queue.gesturesLocked) null else ({ toggleQueue(entry) }))
                        }
                    }
                }
                if (tab != "Saved") item(key = "search") {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(horizontal = side).padding(bottom = 6.dp)) {
                        TvTextField(query, { query = it }, if (tab == "Radio") "Station name" else "Podcast name or public feed/show link", Modifier.weight(1f), onImeAction = ::search)
                        TvButton("Search", ::search, enabled = !loading)
                    }
                }
                if (tab == "Radio") item(key = "radioFilters") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = side, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvRadioChoice("Region", radioRegions, radioFilter.country, Modifier.weight(1f)) { radioFilter = radioFilter.copy(country = it) }
                        TvRadioChoice("Language", radioLanguages, radioFilter.language, Modifier.weight(1f)) { radioFilter = radioFilter.copy(language = it) }
                        TvRadioChoice("Genre", RadioDirectories.tags, radioFilter.genre, Modifier.weight(1f)) { radioFilter = radioFilter.copy(genre = it) }
                        TvRadioChoice("Directory", RadioDirectories.choices, radioFilter.source, Modifier.weight(1f)) { radioFilter = radioFilter.copy(source = it) }
                    }
                }
                if (loading) item(key = "loading") { PodioLoading() }
                error?.let { message -> item(key = "error") { PodioNote(message) } }

                val radio = if (tab == "Saved") saved.stations else if (tab == "Radio") stations else emptyList()
                if (radio.isNotEmpty()) {
                    item(key = "stationsTitle") {
                        TvShelfTitle(title = "Stations", subtitle = "Select to play, hold select to save or unsave", modifier = Modifier.padding(top = 10.dp))
                    }
                    items((radio.size + StationsPerRow - 1) / StationsPerRow, key = { "stations:" + radio[it * StationsPerRow].id }) { index ->
                        val row = radio.subList(index * StationsPerRow, minOf((index + 1) * StationsPerRow, radio.size))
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
                                    width = 112.dp,
                                    now = playing?.videoId == item.id,
                                    onClick = { if (controller != null) play(item, station) },
                                    onLongClick = { favorite(station) },
                                    overlay = if (station.artwork.isBlank()) ({ StationMark(station.name) }) else null,
                                )
                            }
                        }
                    }
                }
                val podcasts = if (tab == "Saved") saved.shows else if (tab == "Podcasts") shows else emptyList()
                if (podcasts.isNotEmpty()) {
                    item(key = "showsTitle") { TvShelfTitle(title = if (tab == "Saved") "Following" else "Shows", modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)) }
                    items(podcasts, key = { "show:${it.id}" }) { show ->
                        TvSongRow(
                            song = Song(videoId = "show:" + show.id, title = show.title, artist = show.author, thumbnailUrl = show.artwork.takeIf { it.isNotBlank() }, durationText = "EPISODES"),
                            onClick = { run {
                                val loaded = catalogue.feed(show.feed)
                                openedShow = show.id
                                feed = loaded
                            } },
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

private fun remainingEpisode(position: Long?, durationMs: Long): String? =
    position?.takeIf { it > 0 && it < durationMs }?.let { "${(durationMs - it + 59_999) / 60_000} min left" }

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
