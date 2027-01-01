package com.cosmotune.podio.ui

import com.cosmotune.podio.RadioDirectories

import androidx.compose.material.icons.outlined.BarChart

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.podio.*
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.kit.KitSheet
import com.cosmotune.ui.orbit.*
import com.cosmotune.ui.room.RoomPlayButton
import com.cosmotune.ui.room.roomItem
import com.cosmotune.ui.search.CosmoRecent
import com.cosmotune.ui.search.CosmoRecentSearches
import com.cosmotune.ui.search.CosmoSearchChoice
import com.cosmotune.ui.search.CosmoSearchFilter
import com.cosmotune.ui.search.CosmoSearchFocus
import com.cosmotune.ui.search.CosmoSearchPage
import com.cosmotune.ui.search.CosmoSearchRecents
import com.cosmotune.ui.search.CosmoSearchStatus
import com.cosmotune.ui.search.searchCountLabel
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "1 episode", "12 episodes"; nothing for none. */
internal fun episodeCount(count: Int): String = when (count) { 0 -> ""; 1 -> "1 episode"; else -> "$count episodes" }

/** The episode's line under its title: (the show,) the date, the length, how much is left and the download state. */
internal fun episodeLine(episode: PodcastEpisode, item: PodioItem, env: PodioEnv, withShow: Boolean = false): String {
    val progress = env.saved.progress[item.id] ?: 0
    val downloaded = env.downloaded.any { it.id == item.id }
    return PodioFormat.episodeMeta(if (withShow) episode.show else "", PodioFormat.date(episode.published), PodioFormat.duration(episode.durationSeconds),
        PodioFormat.heard(item.id in env.saved.completedEpisodes, progress, episode.durationSeconds * 1000),
        if (downloaded) "Downloaded" else env.downloadStatus[item.id].orEmpty())
}

/** How much of an episode has been heard, 0..1, for the faint orbit round its disc. */
internal fun heardFraction(env: PodioEnv, id: String, durationMs: Long): Float =
    PodioFormat.progressFraction(id in env.saved.completedEpisodes, env.saved.progress[id] ?: 0, durationMs)

/** What a swipe to the right does on an episode row: line it up to play next (a show, the home), or put it away as seen (Following). */
internal enum class EpisodeSwipe { PLAY_NEXT, SEEN, NONE }

@Composable internal fun EpisodeItemRow(m: PodioModel, env: PodioEnv, entry: InboxEpisode, withShow: Boolean, fonts: OrbitFonts, look: OrbitLook,
    modifier: Modifier = Modifier, fresh: Boolean = false, swipe: EpisodeSwipe = EpisodeSwipe.PLAY_NEXT, playEnd: Boolean = false) {
    val item = entry.item()
    val now = env.playback.id == item.id
    PodioSwipe(modifier.testTag("podio:episode:${entry.episode.id}"),
        startLabel = if (swipe == EpisodeSwipe.SEEN) "Seen" else "Play next",
        onStart = when { now -> null; swipe == EpisodeSwipe.SEEN -> ({ m.markSeen(listOf(item.id)) }); swipe == EpisodeSwipe.PLAY_NEXT -> ({ m.playNext(entry) }); else -> null }) {
        EpisodeRow(entry.episode.title, episodeLine(entry.episode, item, env, withShow), item.artwork, heardFraction(env, item.id, entry.episode.durationSeconds * 1000),
            now = now, playing = now && env.playback.playing, progress = if (now) ({ env.playedFraction() }) else null,
            download = m.downloadMark(item, env.downloaded, env.downloadsRunning),
            onPlay = { if (now) env.onToggle() else m.playEpisode(entry) }, onDownload = { m.host.onDownloadEpisode?.invoke(item) }, onMore = { m.episodeSheet = entry },
            fonts = fonts, look = look, fresh = fresh, onToggle = env.onToggle, playEnd = playEnd)
    }
}

/** The started and not finished episodes of [entries] (what "Continue listening" lists), and the rest. */
private fun splitStarted(entries: List<InboxEpisode>, env: PodioEnv): Pair<List<InboxEpisode>, List<InboxEpisode>> =
    entries.partition { heardFraction(env, it.item().id, it.episode.durationSeconds * 1000) > 0f }

/** The new episodes of the followed shows: in Following's list and neither heard, started nor seen. */
internal fun newEpisodes(m: PodioModel, env: PodioEnv): List<InboxEpisode> = m.inbox.filter { env.isNew(it.item().id) }

/** A followed show as a record: its cover as a disc, the title and the publisher; a tap opens it. [count] new episodes in peach. */
@Composable private fun ShowRecord(show: PodcastShow, m: PodioModel, fonts: OrbitFonts, look: OrbitLook, size: Dp = 96.dp, count: Int = 0, subtitle: String = show.author,
    onClick: () -> Unit = { m.open(show) }) {
    Box {
        OrbitRecord(show.title.ifBlank { "Podcast" }, subtitle, show.artwork.takeIf(String::isNotBlank), fonts, look, onClick = onClick, onPlay = null, size = size)
        if (count > 0) PodioCount(count, look, fonts, Modifier.align(Alignment.TopEnd))
    }
}

/** A count in peach on a cover's corner (new episodes of a show). */
@Composable internal fun PodioCount(count: Int, look: OrbitLook, fonts: OrbitFonts, modifier: Modifier = Modifier) {
    Text(if (count > 99) "99+" else count.toString(), style = fonts.label.copy(fontSize = 11.sp), color = if (look.dark) androidx.compose.ui.graphics.Color(0xFF2A100A) else look.ground,
        maxLines = 1, modifier = modifier.clip(CircleShape).background(look.accent).padding(horizontal = 7.dp, vertical = 2.dp))
}

// ---- Podcasts ----------------------------------------------------------------------------------------------------------------

/**
 * Podio's home: the episodes you are in the middle of as colour cards side by side, your stations as round logos, the new episodes
 * as slim rows with Play, your shows, then Discover with its own chips (genres, region, language) over the chart as ranked rows
 * (two columns when wide, ten and Show all).
 */
@Composable internal fun PodcastsPage(m: PodioModel, env: PodioEnv) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val list = rememberLazyListState()
    var allChart by remember { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("podio:podcasts")) {
        val wide = maxWidth >= 840.dp
        val pageWidth = maxWidth
        val side = orbitPageSide(maxWidth)
        val started = splitStarted(m.inbox, env).first
        // An episode played from search need not belong to a followed show. The persisted queue
        // still carries its metadata after a restart or a detour to Radio.
        val pickup = env.queue.resumable(env.saved, env.playback.id)?.let { InboxEpisode(it.episode, it.show) }
            ?: started.firstOrNull { it.item().id == env.playback.id } ?: started.firstOrNull()
            ?: env.queue.entries.firstOrNull()?.let { InboxEpisode(it.episode, it.show) }
        val others = started.filterNot { it.episode.id == pickup?.episode?.id }
        val hasShelves = env.saved.shows.isNotEmpty() || env.saved.stations.isNotEmpty() || env.saved.recentStations.isNotEmpty()
        val fresh = newEpisodes(m, env)
        val ranked = m.language.isBlank() && m.query.isBlank()
        val label = PodioFormat.episodeMeta(env.saved.shows.size.takeIf { it > 0 }?.let { if (it == 1) "1 show" else "$it shows" }.orEmpty(),
            fresh.size.takeIf { it > 0 }?.let { if (it == 1) "1 new episode" else "$it new episodes" }.orEmpty()).ifBlank { m.showsTitle.ifBlank { "Top charts" } }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = env.bottom + 16.dp)) {
            item(key = "head") {
                PodioHead("Podio", label, fonts, look, side, env.onMusic) {
                    OrbitPageButton(CosmoIcons.Plus, "Add by RSS address", { m.addFeed = true })
                }
            }
            if (pickup != null) item(key = "pickup") {
                EpisodePickup(m, env, pickup, Modifier.padding(horizontal = side).padding(top = 16.dp))
            }
            if (others.isNotEmpty()) item(key = "continue") {
                val going = others.take(8)
                // One card fills the page; more of them stand side by side with the next one showing.
                if (going.size == 1) ContinueCard(m, env, going.single(), Modifier.padding(horizontal = side).padding(top = 16.dp).widthIn(max = 520.dp).fillMaxWidth())
                else Box(Modifier.padding(top = 16.dp)) { OrbitShelfRow(side, 12.dp) {
                    items(going, key = { "go-" + it.episode.id }) { ContinueCard(m, env, it, Modifier.width(if (wide) 380.dp else pageWidth - side * 2 - 34.dp)) }
                } }
            }
            // The yearly recap, through December and the first week of January: time listened to shows each day, and the shows
            // listened to longest.
            fun androidx.compose.foundation.lazy.LazyListScope.recap() {
                com.cosmotune.recap.YearRecaps.season()?.let { year ->
                    val daily = env.saved.listened.mapValues { (_, shows) -> shows.values.sum() }
                    val byShow = env.saved.listened.filterKeys { it.startsWith("$year-") }.values.flatMap { it.entries }
                        .groupBy({ it.key }, { it.value }).mapValues { it.value.sum() }
                    val top = byShow.entries.sortedByDescending { it.value }.take(3).mapNotNull { (id, ms) ->
                        env.saved.shows.firstOrNull { it.id == id }?.title?.let { it to (ms / 60_000L).toInt() }
                    }
                    com.cosmotune.recap.YearRecaps.of(year, daily, top).takeIf { it.total >= 60_000L }
                }?.let { recap ->
                    item(key = "recap") {
                        com.cosmotune.ui.recap.OrbitYearRecapCard("Your year in Podio", recap, { ms -> com.cosmotune.ui.replay.recapListening(ms) },
                            Modifier.padding(horizontal = side).padding(top = 24.dp), topLabel = "Listened most", topAmount = { "$it min" })
                    }
                }
            }
            // The first podcast may be the only saved item. Keep it beside the discovery controls even during recap season.
            if (hasShelves) recap()
            val stations = (env.saved.stations + env.saved.recentStations).distinctBy { it.id }.take(14)
            if (stations.isNotEmpty()) item(key = "stations") {
                Column {
                    OrbitPageSection("Stations for you", Modifier.padding(horizontal = side + 4.dp).padding(top = 24.dp, bottom = 10.dp), action = "Show all", onAction = { env.chooseSection(PodioSection.RADIO) })
                    OrbitShelfRow(side, 6.dp) { items(stations, key = { "st-" + it.id }) { StationTile(it, env, m, fonts, look, if (wide) 100.dp else 92.dp) } }
                }
            }
            if (fresh.isNotEmpty()) {
                item(key = "new-title") {
                    OrbitPageSection("New episodes", Modifier.padding(horizontal = side + 4.dp).padding(top = 24.dp, bottom = 10.dp),
                        action = "Show all", onAction = { env.chooseSection(PodioSection.FOLLOWING) })
                }
                items(fresh.take(if (wide) 4 else 3), key = { "n-" + it.episode.id }) {
                    EpisodeItemRow(m, env, it, withShow = true, fonts, look, Modifier.padding(horizontal = side), fresh = true, playEnd = true)
                }
            }
            if (env.saved.shows.isNotEmpty()) item(key = "yours") {
                Column {
                    OrbitPageSection("Your shows", Modifier.padding(horizontal = side + 4.dp).padding(top = 24.dp, bottom = 12.dp),
                        action = "Show all", onAction = { env.chooseSection(PodioSection.FOLLOWING) })
                    OrbitShelfRow(side + 4.dp, 16.dp) { items(env.saved.shows, key = { "show-" + it.id }) { show ->
                        ShowRecord(show, m, fonts, look, if (wide) 112.dp else 88.dp, count = fresh.count { it.show.id == show.id }, subtitle = "")
                    } }
                }
            }
            item(key = "discover") {
                Column {
                    OrbitPageSection("Discover", Modifier.padding(horizontal = side + 4.dp).padding(top = 24.dp, bottom = 10.dp))
                    OrbitChipRow(side) {
                        OrbitSelectChip("Top shows", m.genre.isBlank(), fonts, look, { m.browse(); m.genre = "" }, haptic = false)
                        PODCAST_GENRES.forEach { (id, name) -> OrbitSelectChip(name, m.genre == id, fonts, look, { m.browse(); m.genre = id }, haptic = false) }
                    }
                    OrbitChipRow(side, Modifier.padding(top = 8.dp, bottom = 6.dp)) { FilterChips(m, fonts, look) }
                }
            }
            when {
                m.directoryLoading && m.shows.isEmpty() -> item(key = "loading") { PodioSkeletonRows(6, look, side, Modifier.testTag("podio:loading")) }
                m.error != null && m.shows.isEmpty() -> item(key = "error") {
                    PodioMessage("Podcasts", "Couldn't reach the directory", m.error.orEmpty(), fonts, look, side, "Retry") { m.request++ }
                }
                m.shows.isEmpty() -> item(key = "empty") {
                    PodioMessage("Podcasts", "Nothing found", "Try another search, language or topic, or add a show by its RSS address.", fonts, look, side,
                        "Add by RSS address") { m.addFeed = true }
                }
                else -> {
                    val columns = if (wide) 2 else 1
                    val shown = if (allChart) m.shows else m.shows.take(10)
                    val feature = pickup == null && m.query.isBlank()
                    if (feature) item(key = "chart-feature") {
                        val show = shown.first()
                        val open = { m.open(show) }
                        val following = env.saved.shows.any { it.id == show.id }
                        OrbitCoverTitleCard(
                            show.artwork, show.artwork.takeIf(String::isNotBlank), show.id,
                            m.showsTitle.ifBlank { if (ranked) "Top shows" else "Discover" },
                            show.title.ifBlank { "Podcast" }, show.author, onContinue = null, onClick = open,
                            modifier = Modifier.padding(horizontal = side, vertical = 8.dp),
                            cardModifier = Modifier.testTag("podio:featured-show"), square = true,
                            chips = { colors ->
                                OrbitCardChip("Episodes", colors, open, solid = true)
                                OrbitCardChip(if (following) "Following" else "Follow", colors, { m.toggleFollow(show) })
                            },
                        )
                    }
                    val rows = shown.withIndex().drop(if (feature) 1 else 0).chunked(columns)
                    items(rows.size, key = { "chart-" + rows[it].first().value.id }) { index ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = side).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            rows[index].forEach { (rank, show) ->
                                val open = { m.open(show) }
                                if (ranked) OrbitRankedRow(rank + 1, show.title.ifBlank { "Podcast" }, show.author, show.artwork.takeIf(String::isNotBlank), fonts, look, open, Modifier.weight(1f))
                                else OrbitSongRow(show.title.ifBlank { "Podcast" }, show.author, show.artwork.takeIf(String::isNotBlank), fonts, look, open, Modifier.weight(1f))
                            }
                            if (rows[index].size < columns) Spacer(Modifier.weight(1f))
                        }
                    }
                    if (m.shows.size > 10) item(key = "chart-all") { OrbitShowAll(allChart, m.shows.size, fonts, look, { allChart = !allChart }, Modifier.padding(horizontal = side)) }
                }
            }
            if (!hasShelves) recap()
            item(key = "credit") { PodioCredit("Discovery: Apple Podcasts, fyyd and YouTube Music. Audio: publisher feeds or public YouTube episodes.", fonts, look, side) }
        }
    }
}

/**
 * An episode you were in the middle of, as the home's colour card: the shared pick-up header ([OrbitPageHeader] at
 * [OrbitHeaderSize.PICK_UP]) with the show over the title, how much is left beside its moon, and play (pause while it plays) in the bite.
 */
@Composable private fun ContinueCard(m: PodioModel, env: PodioEnv, entry: InboxEpisode, modifier: Modifier) {
    val item = entry.item()
    val now = env.playback.id == item.id
    val length = entry.episode.durationSeconds * 1000
    val left = PodioFormat.remaining(env.saved.progress[item.id] ?: 0, length)
    val fonts = orbitFonts()
    val look = orbitLook()
    val size = OrbitHeaderSize.PICK_UP
    OrbitPageHeader(
        cover = item.artwork.takeIf(String::isNotBlank), label = entry.show.title.ifBlank { entry.episode.show }, title = entry.episode.title,
        subtitle = null, playing = now && env.playback.playing,
        onPlay = { if (now) env.onToggle() else m.playEpisode(entry) },
        modifier = modifier.testTag("podio:continue"), size = size, onClick = { m.episodeSheet = entry },
        titleContent = { colors ->
            Text(entry.episode.title, style = fonts.heroTitle.copy(fontSize = 19.sp, lineHeight = 23.sp), color = colors.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                com.cosmotune.ui.orbit.OrbitMoon(heardFraction(env, item.id, length), look, size = 16.dp, color = colors.ink)
                Text(left.ifBlank { "Started" }, style = fonts.body, color = colors.ink.copy(alpha = 0.85f), maxLines = 1)
            }
        },
    )
}

// ---- A show ----------------------------------------------------------------------------------------------------------------

/**
 * A show (board frame 2): the shared compact header ([OrbitPageHeader]: the cover's disc beside the title, "PODCAST · 48 EPISODES",
 * the publisher, Follow, Download and More, play in the bite showing pause while one of its episodes plays), which collapses into a
 * bar at the top once scrolled away ([OrbitCollapsingHeaderBar]), then "Episodes · 48 · 6 new" with All, Unplayed and Downloaded and the order, and the
 * episodes as rows with one button each, so several show on opening. Older episodes load on demand at the end.
 */
/** A show with this many episodes gets the Find an episode field. */
private const val FIND_EPISODE_FROM = 8

@Composable internal fun ShowPage(m: PodioModel, env: PodioEnv) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val list = rememberLazyListState()
    val feed = m.opened
    val requested = m.requestedFeed
    val show = feed?.show ?: requested
    // A followed show opens on the order and filter it was left with (its settings keep them).
    val remembered = PodioShowRules.settings(env.saved, requested?.id)
    var filter by remember(requested?.id) { mutableIntStateOf(remembered.filter) }
    var oldestFirst by remember(requested?.id) { mutableStateOf(remembered.oldestFirst) }
    fun keepView(nextFilter: Int, nextOldest: Boolean) {
        filter = nextFilter; oldestFirst = nextOldest
        val id = requested?.id ?: return
        if (env.saved.shows.any { it.id == id }) m.save { PodioShowRules.change(it, id) { s -> s.copy(filter = nextFilter, oldestFirst = nextOldest) } }
    }
    // Find an episode (Metrolist's podcast-page search, own code): narrows the show's episodes by title and show notes.
    var episodeQuery by remember(requested?.id) { mutableStateOf("") }
    var more by remember { mutableStateOf(false) }
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val openLink: (String) -> Unit = { url -> PodioCatalogue.httpUrl(url)?.let { runCatching { uri.openUri(it) } } }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("podio:show")) {
        val side = orbitPageSide(maxWidth)
        // Reserve room for the show name before letting a large cover split words on a phone.
        val textScale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
        val disc = ((maxWidth - side * 2) * 0.34f / textScale).coerceIn(68.dp, OrbitHeaderSize.PAGE.disc)
        val episodes = feed?.episodes.orEmpty()
        val unplayed = episodes.filter { !env.isPlayed(it.item().id, it.durationSeconds * 1000) }
        val inboxIds = remember(m.inbox) { m.inbox.map { it.episode.id }.toSet() }
        val following = show != null && env.saved.shows.any { it.id == show.id }
        val fresh = unplayed.filter { following && it.id in inboxIds && env.isNew(it.item().id) }
        // The show's square art as the header's disc; Play is the player's pause while one of its episodes plays.
        val art = show?.artwork?.takeIf(String::isNotBlank)
        val title = show?.title?.ifBlank { "Podcast" } ?: "Podcast"
        val loaded = episodes.firstOrNull { it.item().id == env.playback.id }
        val latest = unplayed.firstOrNull() ?: episodes.firstOrNull()
        val showsPause = loaded != null && env.playback.playing
        val play: (() -> Unit)? = when {
            loaded != null -> env.onToggle
            latest != null && show != null -> ({ m.playEpisode(InboxEpisode(latest, show)) })
            else -> null
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = env.bottom + 16.dp)) {
            item(key = "back") { PodioBackHead("Podcast", m::browse, fonts, look, side) }
            if (show != null) item(key = "card") {
                OrbitPageHeader(
                    cover = art, label = PodioFormat.episodeMeta("Podcast", episodeCount(episodes.size)), title = title,
                    lead = { Disc(art, disc) },
                    subtitle = loaded?.let { "Playing: ${it.title}" } ?: show.author.ifBlank { null },
                    playing = showsPause, onPlay = play,
                    modifier = Modifier.padding(horizontal = side).padding(top = 6.dp).fillMaxWidth().testTag("podio:show-card"),
                ) { colors ->
                    if (feed != null) OrbitHeaderButton(if (following) CosmoIcons.Check else CosmoIcons.Plus, if (following) "Following" else "Follow", colors,
                        { m.toggleFollow(feed.show) }, on = following)
                    val toDownload = fresh.firstOrNull { m.downloadMark(it.item(), env.downloaded, env.downloadsRunning) == DownloadMark.AVAILABLE }
                    if (toDownload != null) OrbitHeaderButton(CosmoIcons.Download, "Download the newest episode", colors, { m.host.onDownloadEpisode?.invoke(toDownload.item()) })
                    Box {
                        OrbitHeaderButton(CosmoIcons.MoreVertical, "More", colors, { more = true })
                        ShowMenu(m, env, show, feed, more, { more = false })
                    }
                }
            }
            // Podcasting 2.0: the people behind the show, and where to support it (its own page; nothing is paid here).
            val people = feed?.show?.people.orEmpty()
            val funding = feed?.show?.funding.orEmpty()
            if (people.isNotEmpty() || funding.isNotEmpty()) item(key = "people") {
                OrbitChipRow(side, Modifier.padding(top = 12.dp)) {
                    funding.firstOrNull()?.let { link -> OrbitSelectChip("Support the show", false, fonts, look, { openLink(link.url) }, icon = CosmoIcons.HeartFill, haptic = false,
                        modifier = Modifier.testTag("podio:show:support")) }
                    people.forEach { person -> PersonChip(person, fonts, look, openLink) }
                }
            }
            if (feed == null) {
                if (m.error != null) item(key = "error") {
                    PodioMessage("Podcast", "Couldn't open this show", m.error.orEmpty(), fonts, look, side, "Retry") { requested?.let(m::open) }
                } else item(key = "loading") { PodioSkeletonRows(6, look, side, Modifier.testTag("podio:loading")) }
                return@LazyColumn
            }
            if (m.error != null) item(key = "refresh-error") { PodioBanner(m.error.orEmpty(), "Retry", { m.open(feed.show) }, danger = true, look, fonts) }
            if (feed.episodes.isEmpty()) {
                item(key = "none") { PodioMessage("Episodes", "No episodes", "This feed contains no playable audio episodes.", fonts, look, side) }
                return@LazyColumn
            }
            item(key = "episodes-title") {
                OrbitPageSection("Episodes", Modifier.padding(horizontal = side + 4.dp).padding(top = 24.dp, bottom = 10.dp),
                    subtitle = PodioFormat.episodeMeta(episodeCount(feed.episodes.size), if (fresh.isEmpty()) "" else "${fresh.size} new"))
            }
            if (feed.episodes.size >= FIND_EPISODE_FROM) item(key = "episode-find") {
                OrbitTextField(
                    value = episodeQuery, onValueChange = { episodeQuery = it }, placeholder = "Find an episode", fonts = fonts, look = look,
                    imeAction = androidx.compose.ui.text.input.ImeAction.Search,
                    trailing = if (episodeQuery.isNotEmpty()) {
                        { OrbitRoundButton(CosmoIcons.Close, "Clear", look.ink, { episodeQuery = "" }, size = 32.dp) }
                    } else null,
                    modifier = Modifier.padding(horizontal = side).padding(bottom = 8.dp).fillMaxWidth().testTag("podio:show:find"),
                )
            }
            item(key = "episode-filters") {
                OrbitChipRow(side, Modifier.padding(bottom = 10.dp)) {
                    OrbitSelectChip("All", filter == 0, fonts, look, { keepView(0, oldestFirst) }, haptic = false)
                    OrbitSelectChip("Unplayed" + if (unplayed.isEmpty()) "" else " ${unplayed.size}", filter == 1, fonts, look, { keepView(1, oldestFirst) }, haptic = false)
                    OrbitSelectChip("Downloaded", filter == 2, fonts, look, { keepView(2, oldestFirst) }, haptic = false)
                    OrbitSelectChip("Queued", filter == 3, fonts, look, { keepView(3, oldestFirst) }, haptic = false, modifier = Modifier.testTag("podio:show:filter:queued"))
                    OrbitSelectChip("Favourites", filter == 4, fonts, look, { keepView(4, oldestFirst) }, haptic = false)
                    Spacer(Modifier.width(4.dp))
                    OrbitSelectChip(if (oldestFirst) "Oldest first" else "Newest first", false, fonts, look, { keepView(filter, !oldestFirst) }, icon = CosmoIcons.Sort, haptic = false,
                        modifier = Modifier.testTag("podio:show:order"))
                }
            }
            val shown = feed.episodes.filter { episode ->
                val id = episode.item().id
                when (filter) {
                    1 -> !env.isPlayed(id, episode.durationSeconds * 1000)
                    2 -> env.downloaded.any { it.id == id }
                    3 -> env.queue.entries.any { it.id == id } || env.queue.current?.id == id
                    4 -> PodioFavourites.isFavourite(env.saved, id)
                    else -> true
                }
            }.let { if (oldestFirst) it.reversed() else it }
                .let { list -> com.cosmotune.ui.sheets.findPlaylists(list, episodeQuery) { it.title + " " + it.description } }
            if (shown.isEmpty()) item(key = "filtered-none") {
                Text(when {
                    episodeQuery.isNotBlank() -> "No episodes match “${episodeQuery.trim()}”" + if (feed.nextPage != null) ". Older ones may: load them below." else "."
                    filter == 2 -> "No downloaded episodes of this show."
                    filter == 3 -> "No episode of this show is queued."
                    filter == 4 -> "No favourite episodes of this show."
                    else -> "Every episode here has been played."
                }, style = fonts.body, color = look.dim,
                    modifier = Modifier.padding(horizontal = side + 4.dp, vertical = 16.dp))
            }
            val freshIds = fresh.map { it.id }.toSet()
            items(shown, key = { it.id }) { episode ->
                EpisodeItemRow(m, env, InboxEpisode(episode, feed.show), withShow = false, fonts, look, Modifier.padding(horizontal = side),
                    fresh = episode.id in freshIds)
            }
            if (feed.nextPage != null) item(key = "older") {
                Column(Modifier.fillMaxWidth().padding(horizontal = side).padding(top = 8.dp)) {
                    m.archiveError?.let { Text(it, color = look.accent, style = fonts.body, modifier = Modifier.padding(horizontal = 4.dp)) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (m.archiveLoading) CircularProgressIndicator(Modifier.size(18.dp), color = look.dim, strokeWidth = 2.dp)
                        PodioTextAction(if (m.archiveLoading) "Loading older episodes…" else if (m.archiveError != null) "Retry older episodes" else "Load older episodes", look, fonts,
                            m::moreEpisodes, Modifier.testTag("podio:older-episodes"))
                    }
                }
            }
        }
        // Once the card has scrolled away, the show's disc, title and Play stand at the top of the page.
        if (show != null) OrbitCollapsingHeaderBar(list, OrbitCollapsedHeader(art, title, show.author.ifBlank { null }, showsPause, play, null), after = 2, side = side)
    }
}

/** The show's More menu: refresh, and (for a followed show) its own playback choices, which used to sit at the foot of Following. */
@Composable private fun ShowMenu(m: PodioModel, env: PodioEnv, show: PodcastShow, feed: PodcastFeed?, open: Boolean, onDismiss: () -> Unit) {
    val following = env.saved.shows.any { it.id == show.id }
    val unplayedNew = feed?.episodes.orEmpty().map { it.item().id }.filter { env.isNew(it) }
    OrbitMenu(open, onDismiss, listOfNotNull(
        OrbitMenuItem("Refresh", icon = CosmoIcons.Replay) { m.open(show) },
        feed?.takeIf { m.host.onDownloadEpisode != null && it.episodes.isNotEmpty() }?.let { loaded ->
            OrbitMenuItem("Download the newest 5", icon = CosmoIcons.Download, testTag = "podio:show:download-5") { m.downloadNewest(loaded, 5, env.downloaded, env.downloadsRunning) }
        },
        feed?.takeIf { m.host.onDownloadEpisode != null && it.episodes.size > 1 }?.let { loaded ->
            OrbitMenuItem("Choose episodes to download", icon = CosmoIcons.Download, testTag = "podio:show:choose-downloads") { m.chooseDownloadsFor = loaded }
        },
        feed?.takeIf { m.host.onDownloadEpisode != null && it.episodes.size > 5 }?.let { loaded ->
            OrbitMenuItem("Download all ${loaded.episodes.size} episodes", detail = if (loaded.nextPage != null) "Load older ones first to include them" else null) {
                m.downloadNewest(loaded, null, env.downloaded, env.downloadsRunning)
            }
        },
        OrbitMenuItem("Mark every episode seen", enabled = unplayedNew.isNotEmpty()) { m.markSeen(unplayedNew) }.takeIf { following },
        OrbitMenuItem("Show settings", detail = "New episodes, skips, speed, downloads", icon = CosmoIcons.Settings, testTag = "podio:show:settings") { m.showSettingsFor = show }.takeIf { following },
        OrbitMenuItem("Share show", icon = CosmoIcons.Share) { m.shareShow(feed?.show ?: show) },
        OrbitMenuItem("Copy feed address") { m.host.copyText(show.feed); m.notice = "Copied the feed address." },
    ), orbitFonts(), orbitLook(), header = show.title.ifBlank { "Podcast" })
}

// ---- Following ---------------------------------------------------------------------------------------------------------------

/**
 * Following (board frame 5): "14 SHOWS · CHECKED 8 MIN AGO" and Refresh; New and Shows as two segments with their counts. New is
 * the inbox: the shows with new episodes as discs with peach counts (a tap shows only that show's), then the new episodes by day
 * with "Mark all seen", a swipe to the right putting one away. Shows is every followed show as a grid of covers with its count.
 */
@Composable internal fun FollowingPage(m: PodioModel, env: PodioEnv, onRefresh: () -> Unit) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val list = rememberLazyListState()
    var segment by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var only by remember { mutableStateOf<String?>(null) }
    // The Shows grid's order: 0 latest episode, 1 name, 2 when followed (the newest follow first).
    var order by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    var hidePlayed by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var tag by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var chosenList by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    // The list being made (an empty id) or changed.
    var editingList by remember { mutableStateOf<PodioSmartList?>(null) }
    editingList?.let { editing ->
        val fresh = editing.id.isEmpty()
        SmartListDialog(editing.takeUnless { fresh }, env.saved.shows, { editingList = null },
            onSave = { list -> m.save { PodioSmartLists.put(it, list) }; chosenList = list.id; editingList = null },
            onDelete = if (fresh) null else ({ m.save { PodioSmartLists.remove(it, editing.id) }; chosenList = null; editingList = null }))
    }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("podio:following")) {
        val side = orbitPageSide(maxWidth)
        val (columns, cell) = stationCells(maxWidth, side, maxWidth >= 840.dp)
        val shows = env.saved.shows
        val fresh = newEpisodes(m, env)
        val counts = fresh.groupingBy { it.show.id }.eachCount()
        val checked = env.saved.lastRefreshMs.takeIf { it > 0 }?.let { "Checked " + PodioFormat.ago(it) }.orEmpty()
        val label = PodioFormat.episodeMeta(if (shows.isEmpty()) "" else "${shows.size} ${if (shows.size == 1) "show" else "shows"}", checked).ifBlank { "Shows you follow" }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = env.bottom + 16.dp)) {
            item(key = "head") {
                PodioHead("Shows", label, fonts, look, side, env.onMusic) {
                    OrbitPageButton(androidx.compose.material.icons.Icons.Outlined.BarChart, "Your listening", { m.listeningOpen = true })
                    if (shows.isNotEmpty()) OrbitPageButton(CosmoIcons.Replay, "Refresh episodes", { if (!m.inboxLoading) onRefresh() })
                }
            }
            if (shows.isEmpty()) {
                item(key = "empty") {
                    PodioMessage("Shows", "Nothing followed yet", "Follow a podcast to see its new episodes here, or bring your shows from another podcast app.",
                        fonts, look, side, "Browse podcasts") { env.chooseSection(PodioSection.PODCASTS) }
                }
                item(key = "import") {
                    OrbitChipRow(side, Modifier.padding(top = 12.dp)) {
                        OrbitSelectChip("Import from another app", false, fonts, look, { if (!m.pickingFile) m.importOpml { } }, icon = Icons.Outlined.FileDownload, haptic = false,
                            modifier = Modifier.testTag("podio:import-opml"))
                    }
                }
                return@LazyColumn
            }
            val failed = shows.filter { env.saved.feedChecks[it.id]?.failed == true }
            if (failed.isNotEmpty()) item(key = "failed-feeds") {
                val first = failed.first()
                val last = env.saved.feedChecks[first.id]?.successMs?.takeIf { it > 0 }?.let { "Last success " + PodioFormat.ago(it) } ?: "No successful check yet"
                Text("${failed.size} unavailable · ${first.title} · $last", style = fonts.body, color = look.dim, modifier = Modifier.padding(horizontal = side))
            }
            if (shows.size > 40) item(key = "rotation") {
                PodioTextAction("Check next 40 shows", look, fonts, { if (!m.inboxLoading) onRefresh() }, Modifier.padding(horizontal = side))
            }
            item(key = "segments") {
                OrbitChipRow(side, Modifier.padding(top = 16.dp)) {
                    OrbitSelectChip("New" + if (fresh.isEmpty()) "" else " ${fresh.size}", segment == 0, fonts, look, { segment = 0 }, haptic = false, modifier = Modifier.testTag("podio:following:new"))
                    OrbitSelectChip("Shows ${shows.size}", segment == 1, fonts, look, { segment = 1 }, haptic = false, modifier = Modifier.testTag("podio:following:shows"))
                    OrbitSelectChip("Lists" + if (env.saved.smartLists.isEmpty()) "" else " ${env.saved.smartLists.size}", segment == 3, fonts, look, { segment = 3 }, haptic = false,
                        modifier = Modifier.testTag("podio:following:lists"))
                    OrbitSelectChip("Favourites" + if (env.saved.favouriteEpisodes.isEmpty()) "" else " ${env.saved.favouriteEpisodes.size}", segment == 4, fonts, look, { segment = 4 },
                        haptic = false, modifier = Modifier.testTag("podio:following:favourites"))
                    OrbitSelectChip("Bookmarks" + if (env.saved.bookmarks.isEmpty()) "" else " ${env.saved.bookmarks.size}", segment == 2, fonts, look, { segment = 2 }, haptic = false,
                        modifier = Modifier.testTag("podio:following:bookmarks"))
                }
            }
            if (segment == 4) {
                val favourites = env.saved.favouriteEpisodes
                if (favourites.isEmpty()) item(key = "no-favourites") {
                    Text("Add an episode to your favourites from its page to keep it here.", style = fonts.body, color = look.dim,
                        modifier = Modifier.padding(horizontal = side + 4.dp, vertical = 16.dp))
                }
                items(favourites, key = { "f-" + it.id }) {
                    EpisodeItemRow(m, env, InboxEpisode(it.episode, it.show), withShow = true, fonts, look, Modifier.padding(horizontal = side).padding(top = 4.dp))
                }
                return@LazyColumn
            }
            if (segment == 3) {
                smartListItems(m, env, side, fonts, look, chosenList, { chosenList = it }, { editingList = it ?: PodioSmartList("", "") })
                return@LazyColumn
            }
            if (segment == 2) {
                val marks = PodioBookmarks.newestFirst(env.saved)
                if (marks.isEmpty()) item(key = "no-bookmarks") {
                    Text("Bookmark a moment from the player to come back to it here.", style = fonts.body, color = look.dim,
                        modifier = Modifier.padding(horizontal = side + 4.dp, vertical = 16.dp))
                } else item(key = "bookmarks") { BookmarkList(m, marks, withEpisode = true, Modifier.padding(horizontal = side).padding(top = 14.dp)) }
                return@LazyColumn
            }
            if (segment == 1) {
                item(key = "order") {
                    OrbitChipRow(side, Modifier.padding(top = 10.dp)) {
                        OrbitSelectChip("Latest", order == 0, fonts, look, { order = 0 }, haptic = false)
                        OrbitSelectChip("Name", order == 1, fonts, look, { order = 1 }, haptic = false)
                        OrbitSelectChip("Followed", order == 2, fonts, look, { order = 2 }, haptic = false, modifier = Modifier.testTag("podio:following:order:added"))
                        Spacer(Modifier.width(4.dp))
                        OrbitSelectChip("Hide played", hidePlayed, fonts, look, { hidePlayed = !hidePlayed }, haptic = false, modifier = Modifier.testTag("podio:following:hide-played"))
                    }
                }
                // A show is played when every one of its latest episodes Following knows is heard.
                val unheard = m.inbox.filter { !env.isPlayed(it.item().id, it.episode.durationSeconds * 1000) }.map { it.show.id }.toSet()
                val tags = PodioTags.all(env.saved)
                if (tags.isNotEmpty()) item(key = "tags") {
                    OrbitChipRow(side, Modifier.padding(top = 8.dp)) {
                        OrbitSelectChip("Every tag", tag == null, fonts, look, { tag = null }, haptic = false)
                        tags.forEach { each -> OrbitSelectChip(each, tag.equals(each, ignoreCase = true), fonts, look, { tag = each }, haptic = false,
                            count = PodioTags.shows(env.saved, each).size, modifier = Modifier.testTag("podio:following:tag:$each")) }
                    }
                }
                val tagged = tag?.takeIf { it in tags }?.let { chosen -> PodioTags.shows(env.saved, chosen) } ?: shows
                val kept = if (hidePlayed) tagged.filter { show -> show.id in unheard || m.inbox.none { it.show.id == show.id } } else tagged
                val ordered = when (order) {
                    1 -> kept.sortedBy { it.title.lowercase() }
                    2 -> kept.reversed()
                    else -> kept.sortedByDescending { show -> m.inbox.firstOrNull { it.show.id == show.id }?.let { PodioFormat.publishedAt(it.episode.published) } ?: Long.MIN_VALUE }
                }
                if (ordered.isEmpty()) item(key = "shows-none") {
                    Text("Every show here is played. Turn off Hide played to see them.", style = fonts.body, color = look.dim,
                        modifier = Modifier.padding(horizontal = side + 4.dp, vertical = 16.dp))
                }
                val rows = ordered.chunked(columns)
                items(rows.size, key = { "shows-" + rows[it].first().id }) { index ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = side).padding(top = 14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        rows[index].forEach { show -> ShowRecord(show, m, fonts, look, cell, count = counts[show.id] ?: 0) }
                        repeat(columns - rows[index].size) { Spacer(Modifier.width(cell)) }
                    }
                }
                return@LazyColumn
            }
            when {
                m.inboxLoading && m.inbox.isEmpty() -> item(key = "loading") { PodioSkeletonRows(4, look, side, Modifier.testTag("podio:loading")) }
                m.inboxError != null && m.inbox.isEmpty() -> item(key = "error") {
                    PodioMessage("New episodes", "Couldn't refresh your shows", m.inboxError.orEmpty(), fonts, look, side, "Retry", onRefresh)
                }
                else -> {
                    if (m.inboxError != null) item(key = "banner") { PodioBanner(m.inboxError.orEmpty(), "Retry", onRefresh, danger = true, look, fonts) }
                    if (counts.isNotEmpty()) item(key = "with-new") {
                        OrbitShelfRow(side + 4.dp, 14.dp) {
                            items(shows.filter { it.id in counts }, key = { "nshow-" + it.id }) { show ->
                                val chosen = only == show.id
                                Box(Modifier.padding(top = 14.dp)) {
                                    ShowRecord(show, m, fonts, look, 64.dp, count = counts[show.id] ?: 0, subtitle = "", onClick = { only = if (chosen) null else show.id })
                                    if (chosen) OrbitRing(72.dp, look.accent, progress = null, spinning = false, modifier = Modifier.offset((-4).dp, (-4).dp), stroke = 2.dp, moon = 0.dp)
                                }
                            }
                        }
                    }
                    val shown = fresh.filter { only == null || it.show.id == only }
                    if (shown.isEmpty() && !m.inboxLoading) item(key = "none") {
                        Text("Nothing new from your shows. New episodes appear here as the refresh finds them.", style = fonts.body, color = look.dim,
                            modifier = Modifier.padding(horizontal = side + 4.dp, vertical = 16.dp))
                    }
                    PodioFormat.byDay(shown) { PodioFormat.publishedAt(it.episode.published) }.forEach { (day, entries) ->
                        item(key = "day-$day") {
                            Row(Modifier.fillMaxWidth().padding(start = side + 4.dp, end = side, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OrbitLabel("$day, ${entries.size} new", fonts, look.dim, Modifier.weight(1f))
                                PodioTextAction("Mark all seen", look, fonts, { m.markSeen(entries.map { it.item().id }) })
                            }
                        }
                        items(entries, key = { "n-" + it.episode.id }) {
                            EpisodeItemRow(m, env, it, withShow = true, fonts, look, Modifier.padding(horizontal = side), fresh = true, swipe = EpisodeSwipe.SEEN)
                        }
                    }
                }
            }
        }
    }
}

// ---- Downloads ---------------------------------------------------------------------------------------------------------------

/** Downloads (board section C): the downloaded episodes as rows; each plays from the saved file with the same identity and place. */
@Composable internal fun DownloadsPage(m: PodioModel, env: PodioEnv) {
    val fonts = orbitFonts()
    val look = orbitLook()
    BoxWithConstraints(Modifier.fillMaxSize().testTag("podio:downloads")) {
        val side = orbitPageSide(maxWidth)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = env.bottom + 16.dp)) {
            item(key = "head") { PodioHead("Saved", listOf(episodeCount(env.downloaded.size), PodioFormat.size(env.downloaded.sumOf { item -> item.downloadedPath?.let { java.io.File(it).length() } ?: 0L })).filter(String::isNotBlank).joinToString(", ").ifBlank { "On this device" }, fonts, look, side, env.onMusic) }
            if (env.downloaded.isEmpty() && m.recordings.isEmpty()) item(key = "empty") {
                PodioMessage("Saved", "No downloads", "Download an episode to listen here without a connection.", fonts, look, side, "Browse podcasts") { env.chooseSection(PodioSection.PODCASTS) }
            } else if (env.downloaded.isNotEmpty()) item(key = "title") {
                val played = PodioRetention.played(env.downloaded, env.saved, env.playback.id)
                OrbitPageSection("Downloaded episodes", Modifier.padding(horizontal = side + 4.dp).padding(top = 24.dp, bottom = 10.dp), subtitle = "Play without a connection",
                    action = if (played.isNotEmpty() && m.host.onRemoveDownload != null) "Remove played ${played.size}" else null,
                    onAction = { m.removePlayedDownloads(env.downloaded, env.playback.id) })
            }
            items(env.downloaded, key = { it.id }) { episode -> DownloadedRow(m, env, episode, fonts, look, Modifier.padding(horizontal = side)) }
            val recordings = m.recordings.filter { it.file.absolutePath !in m.removingRecordings }
            if (recordings.isNotEmpty()) {
                item(key = "recordings-title") {
                    OrbitPageSection("Recordings", Modifier.padding(horizontal = side + 4.dp).padding(top = 24.dp, bottom = 10.dp),
                        subtitle = if (recordings.size == 1) "1 from the radio" else "${recordings.size} from the radio")
                }
                items(recordings, key = { "rec-" + it.file.absolutePath }) { recording ->
                    val item = recording.item()
                    val now = env.playback.id == item.id
                    EpisodeRow(recording.title, PodioFormat.episodeMeta(recording.station, PodioFormat.date(java.time.Instant.ofEpochMilli(recording.savedMs).toString()),
                        PodioFormat.size(recording.bytes)), null, 0f, now = now, playing = now && env.playback.playing,
                        progress = if (now) ({ env.playedFraction() }) else null, download = DownloadMark.NONE,
                        onPlay = { if (now) env.onToggle() else m.play(item) }, onDownload = {}, onMore = null, fonts = fonts, look = look,
                        modifier = Modifier.padding(horizontal = side).testTag("podio:recording"), onToggle = env.onToggle,
                        end = if (!now) ({ OrbitRoundButton(CosmoIcons.Close, "Remove recording", look.ink, { m.removeRecording(recording) }, size = 36.dp) }) else null)
                }
            }
        }
    }
}

/** A downloaded episode: it plays from the saved file with the same identity and resume position; the cross at its end removes it, with Undo. */
@Composable private fun DownloadedRow(m: PodioModel, env: PodioEnv, episode: PodioItem, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier) {
    val resume = env.saved.progress[episode.id] ?: 0
    val completed = episode.id in env.saved.completedEpisodes
    val state = PodioFormat.heard(completed, resume, episode.durationSeconds * 1000).ifBlank { "Downloaded" }
    val now = env.playback.id == episode.id
    val remove = m.host.onRemoveDownload?.let { { m.removeDownload(episode) } }
    EpisodeRow(episode.title, PodioFormat.episodeMeta(episode.author, PodioFormat.duration(episode.durationSeconds), state), episode.artwork,
        heardFraction(env, episode.id, episode.durationSeconds * 1000), now = now, playing = now && env.playback.playing,
        progress = if (now) ({ env.playedFraction() }) else null, download = DownloadMark.NONE,
        onPlay = { if (now) env.onToggle() else m.play(episode) }, onDownload = {}, onMore = remove,
        fonts = fonts, look = look, modifier = modifier, onToggle = env.onToggle,
        end = if (remove != null && !now) ({ OrbitRoundButton(CosmoIcons.Close, "Remove downloaded episode", look.ink, remove, size = 36.dp) }) else null)
}

/// ---- Search ----------------------------------------------------------------------------------------------------------------

/** What Podio's search asks for: stations (Radio Browser), podcasts (Apple and fyyd) or episodes (Apple's episode index). */
internal enum class PodioSearchKind(val id: String, val label: String) {
    STATIONS("stations", "Stations"), PODCASTS("podcasts", "Podcasts"), EPISODES("episodes", "Episodes");
    companion object { fun of(id: String) = entries.firstOrNull { it.id == id } ?: STATIONS }
}

internal val PodioModel.searchKind: PodioSearchKind
    get() = when { searchEpisodes -> PodioSearchKind.EPISODES; searchShows -> PodioSearchKind.PODCASTS; else -> PodioSearchKind.STATIONS }

/** The key of Podio's recent searches, kept on this device. */
private const val PODIO_RECENT = "podio"

/**
 * Podio's search, on the shared page ([CosmoSearchPage]): Stations, Podcasts or Episodes, then the region (for all three: the
 * station directory's country, the podcast storefront) and, for stations only, the language (the directory's own language field;
 * the podcast directories have none to filter by). Before anything is searched: the recent searches, then regions and podcast
 * topics to browse. A station plays; a podcast opens its show page and an episode its own sheet.
 */
@Composable internal fun SearchContent(m: PodioModel, env: PodioEnv, focus: CosmoSearchFocus, modifier: Modifier = Modifier) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val kind = m.searchKind
    val recent by CosmoRecentSearches.of(PODIO_RECENT).collectAsState()
    // What was searched (blank: a browse, a region's stations or a topic's chart); null while nothing has been asked.
    var searched by rememberSaveable { mutableStateOf<String?>(null) }
    if (m.query.isBlank() && searched?.isNotBlank() == true) searched = null
    fun run(text: String = m.query) {
        m.query = text
        // A typed search is the words alone; a topic chosen while browsing is left behind.
        if (text.isNotBlank()) { CosmoRecentSearches.add(PODIO_RECENT, text); m.genre = "" }
        searched = text.trim()
        m.browse(); m.request++
    }
    fun choose(next: PodioSearchKind) {
        if (next == m.searchKind) return
        m.browse(); m.searchShows = next == PodioSearchKind.PODCASTS; m.searchEpisodes = next == PodioSearchKind.EPISODES
        if (searched != null) m.request++
    }
    LaunchedEffect(kind, m.request, m.country) {
        if (kind == PodioSearchKind.EPISODES && searched != null) withContext(Dispatchers.Main.immediate) { m.loadEpisodes() }
    }
    val filters = buildList {
        val regions = if (kind == PodioSearchKind.STATIONS) radioRegions else REGIONS
        add(CosmoSearchFilter("country", "Region", regions.map { (id, name) -> CosmoSearchChoice(id, name) }, m.country) { m.browse(); m.country = it })
        if (kind == PodioSearchKind.STATIONS) {
            add(CosmoSearchFilter("language", "Language", radioLanguages.map { (id, name) -> CosmoSearchChoice(id, name) }, m.language) { m.browse(); m.language = it })
            add(CosmoSearchFilter("tag", "Genre", RadioDirectories.tags.map { (id, name) -> CosmoSearchChoice(id, name) }, m.tag) { m.browse(); m.tag = it })
            add(CosmoSearchFilter("directory", "Directory", RadioDirectories.choices.map { (id, name) -> CosmoSearchChoice(id, name) }, m.radioDirectory) { m.browse(); m.radioDirectory = it })
        }
    }
    val filtered = m.country.isNotBlank() || (kind == PodioSearchKind.STATIONS && (m.language.isNotBlank() || m.tag.isNotBlank() || m.radioDirectory.isNotBlank()))
    val status = when {
        searched == null -> CosmoSearchStatus.Idle
        kind == PodioSearchKind.STATIONS -> when {
            m.directoryLoading && m.radio.isEmpty() -> CosmoSearchStatus.Searching
            m.error != null && m.radio.isEmpty() -> CosmoSearchStatus.Failed("Couldn't reach the stations.") { m.request++ }
            m.radio.isEmpty() -> CosmoSearchStatus.Empty()
            else -> CosmoSearchStatus.Results(m.radio.size, m.stationCount())
        }
        kind == PodioSearchKind.PODCASTS -> when {
            m.directoryLoading && m.shows.isEmpty() -> CosmoSearchStatus.Searching
            m.error != null && m.shows.isEmpty() -> CosmoSearchStatus.Failed("Couldn't reach the podcast directory.") { m.request++ }
            m.shows.isEmpty() -> CosmoSearchStatus.Empty()
            else -> CosmoSearchStatus.Results(m.shows.size, searchCountLabel(m.shows.size, "podcast", "podcasts"))
        }
        else -> when {
            m.episodesLoading -> CosmoSearchStatus.Searching
            m.episodesError != null -> CosmoSearchStatus.Failed(m.episodesError.orEmpty()) { m.request++ }
            searched.isNullOrBlank() -> CosmoSearchStatus.Empty("Type what the episode is about")
            m.episodes.isEmpty() -> CosmoSearchStatus.Empty()
            else -> CosmoSearchStatus.Results(m.episodes.size, searchCountLabel(m.episodes.size, "episode", "episodes"))
        }
    }
    CosmoSearchPage(
        eyebrow = "Podio",
        query = m.query,
        onQueryChange = { m.query = it },
        onSubmit = { run() },
        placeholder = when (kind) { PodioSearchKind.STATIONS -> "Find a station"; PodioSearchKind.PODCASTS -> "Find a podcast"; else -> "Find an episode" },
        status = status,
        modifier = modifier.testTag("podio:search"),
        mode = com.cosmotune.design.AppMode.PODIO,
        focus = focus,
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 6.dp, bottom = env.bottom + 16.dp),
        kinds = PodioSearchKind.entries.map { CosmoSearchChoice(it.id, it.label) },
        kind = kind.id,
        onKind = { choose(PodioSearchKind.of(it)) },
        filters = filters,
        onClearFilters = if (filtered) ({ m.browse(); m.country = ""; m.language = ""; m.tag = ""; m.radioDirectory = ""; m.request++ }) else null,
        recents = CosmoSearchRecents(
            recent.map { CosmoRecent(it, it) },
            onPick = { run(it.title) },
            onRemove = { CosmoRecentSearches.remove(PODIO_RECENT, it.title) },
            onClear = { CosmoRecentSearches.clear(PODIO_RECENT) },
        ),
        browse = { side ->
            item(key = "browse:regions") {
                Column {
                    Text("Stations by region", style = fonts.body, color = look.dim, modifier = Modifier.padding(start = side + 4.dp, bottom = 8.dp))
                    OrbitChipRow(side) {
                        REGIONS.drop(1).forEach { (id, name) ->
                            OrbitSelectChip(name, false, fonts, look, { choose(PodioSearchKind.STATIONS); m.country = id; run("") }, icon = CosmoIcons.Radio, haptic = false)
                        }
                    }
                }
            }
            item(key = "browse:topics") {
                Column(Modifier.padding(top = 20.dp)) {
                    Text("Podcasts by topic", style = fonts.body, color = look.dim, modifier = Modifier.padding(start = side + 4.dp, bottom = 8.dp))
                    OrbitChipRow(side) {
                        PODCAST_GENRES.forEach { (id, name) ->
                            OrbitSelectChip(name, false, fonts, look, { choose(PodioSearchKind.PODCASTS); m.genre = id; run("") }, icon = Icons.Outlined.Podcasts, haptic = false)
                        }
                    }
                }
            }
        },
    ) { listModifier, side ->
        LazyColumn(listModifier, contentPadding = PaddingValues(top = 4.dp, bottom = env.bottom + 16.dp)) {
            when (kind) {
                PodioSearchKind.STATIONS -> {
                    items(m.radio, key = { it.id }) { station ->
                        val current = env.playback.id == station.item().id
                        StationRow(station, env.saved.stations.any { it.id == station.id }, current, current && env.playback.playing, { m.playStation(station) },
                            { m.toggleFavourite(station) }, fonts, look, Modifier.padding(horizontal = side))
                    }
                    item(key = "credit") { PodioCredit("Stations from Radio Browser and Famelack. Imagery by NASA GIBS.", fonts, look, side) }
                }
                PodioSearchKind.PODCASTS -> items(m.shows, key = { it.id }) { show ->
                    OrbitSongRow(show.title.ifBlank { "Podcast" }, show.author, show.artwork.takeIf(String::isNotBlank), fonts, look, { m.open(show) },
                        Modifier.fillMaxWidth().padding(horizontal = side))
                }
                PodioSearchKind.EPISODES -> items(m.episodes, key = { "episode:${it.episode.id}" }) { entry ->
                    val episode = entry.episode
                    OrbitSongRow(episode.title, PodioFormat.episodeMeta(entry.show.title, PodioFormat.duration(episode.durationSeconds)),
                        entry.item().artwork.takeIf(String::isNotBlank), fonts, look, { m.episodeSheet = entry }, Modifier.fillMaxWidth().padding(horizontal = side))
                }
            }
        }
    }
}

// ---- An episode's sheet ----------------------------------------------------------------------------------------------------

/**
 * An episode's page as a sheet: the colour card in its cover's colour with the cover as a disc, "EPISODE · 12 OCT · 48 MIN", the
 * title and the show, play (or resume) in the bite; then one row of actions (download, play next, add to the queue, mark played,
 * the room) and Notes, Chapters and Transcript as tabs in the sheet itself.
 */
@Composable internal fun EpisodeSheet(m: PodioModel, env: PodioEnv, entry: InboxEpisode, onDismiss: () -> Unit) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val item = entry.item()
    val episode = entry.episode
    val progress = env.saved.progress[item.id] ?: 0
    val completed = item.id in env.saved.completedEpisodes
    val played = env.isPlayed(item.id, episode.durationSeconds * 1000)
    val resumable = PodioFormat.progressFraction(completed, progress, episode.durationSeconds * 1000) > 0f
    val now = env.playback.id == item.id
    val queued = env.queue.entries.any { it.id == item.id }
    val art = item.artwork.takeIf(String::isNotBlank)
    val (fill, ink) = coverFill(art, episode.title)
    KitSheet(onDismiss, expanded = true) {
        Column(Modifier.fillMaxWidth().heightIn(max = 720.dp).navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)
            .testTag("podio:episode-sheet"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            OrbitBiteCard(fill, Modifier.fillMaxWidth(), bite = {
                OrbitPlayButton(now && env.playback.playing, { if (now) env.onToggle() else { m.playEpisode(entry); onDismiss() } }, look)
            }) {
                Column(Modifier.fillMaxWidth().padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 22.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        val heard = heardFraction(env, item.id, episode.durationSeconds * 1000)
                        Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) {
                            Disc(art, 84.dp)
                            if (heard > 0f) OrbitRing(96.dp, ink.copy(alpha = 0.8f), progress = { heard }, spinning = false, stroke = 1.5.dp, moon = 3.dp)
                        }
                        Column(Modifier.weight(1f)) {
                            OrbitLabel(PodioFormat.episodeMeta(episodeNumber(episode).ifBlank { "Episode" }, PodioFormat.date(episode.published), PodioFormat.duration(episode.durationSeconds)),
                                fonts, ink.copy(alpha = 0.75f))
                            if (episode.show.isNotBlank()) Text(episode.show, style = fonts.body.copy(fontSize = 14.sp), color = ink.copy(alpha = 0.85f), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                        }
                    }
                    Text(episode.title, style = fonts.heroTitle.copy(fontSize = 22.sp, lineHeight = 26.sp), color = ink,
                        modifier = Modifier.padding(top = 16.dp))
                    // Reserve the Play corner in the footer so long titles can use the entire width above it.
                    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(end = 60.dp)) {
                        PodioFormat.releasedAt(episode.published)?.let { out ->
                            Text("Out $out", style = fonts.body.copy(fontSize = 13.sp), color = ink.copy(alpha = 0.75f), modifier = Modifier.padding(top = 6.dp).testTag("podio:episode:released"))
                        }
                        val state = when { now -> "Playing now"; resumable -> PodioFormat.episodeMeta("Resume", PodioFormat.remaining(progress, episode.durationSeconds * 1000)); played -> "Played"; else -> "" }
                        if (state.isNotBlank()) Text(state, style = fonts.body, color = ink.copy(alpha = 0.8f), modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            OrbitChipRow(0.dp) {
                when (m.downloadMark(item, env.downloaded, env.downloadsRunning)) {
                    DownloadMark.AVAILABLE -> OrbitSelectChip("Download", false, fonts, look, { m.host.onDownloadEpisode?.invoke(item) }, icon = CosmoIcons.Download, haptic = false)
                    DownloadMark.RUNNING -> OrbitSelectChip("Cancel download", false, fonts, look, { m.host.onDownloadEpisode?.invoke(item) }, icon = CosmoIcons.Close, haptic = false)
                    DownloadMark.DONE -> if (m.host.onRemoveDownload != null) {
                        OrbitSelectChip("Remove download", false, fonts, look, {
                            env.downloaded.firstOrNull { it.id == item.id }?.let(m::removeDownload)
                        }, icon = CosmoIcons.Close, haptic = false)
                    } else Text("Downloaded", style = fonts.body, color = look.dim)
                    DownloadMark.NONE -> {}
                }
                if (!now) OrbitSelectChip("Play next", false, fonts, look, { m.playNext(entry); onDismiss() }, icon = CosmoIcons.Queue, haptic = false,
                    modifier = Modifier.testTag("podio:episode:play-next"))
                if (!now && !queued) OrbitSelectChip("Add to queue", false, fonts, look, { m.addToQueue(entry); onDismiss() }, icon = CosmoIcons.Plus, haptic = false,
                    modifier = Modifier.testTag("podio:episode:queue"))
                OrbitSelectChip(if (played) "Mark unplayed" else "Mark played", false, fonts, look, { m.markPlayed(item, episode.durationSeconds * 1000, !played) },
                    icon = CosmoIcons.Check, haptic = false)
                val favourite = PodioFavourites.isFavourite(env.saved, item.id)
                OrbitSelectChip(if (favourite) "Favourite" else "Add to favourites", favourite, fonts, look, { m.toggleFavouriteEpisode(entry) },
                    icon = if (favourite) CosmoIcons.HeartFill else CosmoIcons.Heart, haptic = false, modifier = Modifier.testTag("podio:episode:favourite"))
                OrbitSelectChip("Share", false, fonts, look, { m.shareEpisode(episode, entry.show.title) }, icon = CosmoIcons.Share, haptic = false)
                // The episode for everyone in the room, each device fetching it itself; hidden where rooms are not offered.
                RoomPlayButton(remember(item.id) { item.roomItem() })
            }
            if (episode.people.isNotEmpty()) {
                val uri = androidx.compose.ui.platform.LocalUriHandler.current
                OrbitChipRow(0.dp) { episode.people.forEach { person -> PersonChip(person, fonts, look) { url -> PodioCatalogue.httpUrl(url)?.let { runCatching { uri.openUri(it) } } } } }
            }
            episode.comments?.let { thread -> EpisodeComments(thread, fonts, look) }
            val marks = PodioBookmarks.of(env.saved, item.id)
            if (marks.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OrbitLabel("Bookmarks, ${marks.size}", fonts, look.dim)
                BookmarkList(m, marks, withEpisode = false, onPlayed = onDismiss)
            }
            EpisodeExtras(episode, m.catalogue, positionMs = if (now) env.playback.positionMs else null,
                onSeek = { position -> if (now) env.onSeek(position) else m.playEpisodeAt(entry, position) },
                start = ExtrasTab.NOTES, listHeight = 360.dp, localPath = env.downloaded.firstOrNull { it.id == item.id }?.downloadedPath)
        }
    }
}

/** "S2 E14", "E14", or nothing when the feed numbers no episodes. */
internal fun episodeNumber(episode: PodcastEpisode): String = listOfNotNull(episode.season?.let { "S$it" }, episode.number?.let { "E$it" }).joinToString(" ")

/** A host or a guest the feed names: their name, and their role when it is not "host"; a tap opens their page where there is one. */
@Composable internal fun PersonChip(person: PodcastPerson, fonts: OrbitFonts, look: OrbitLook, openLink: (String) -> Unit) {
    val label = if (person.role == "host") person.name else "${person.name}, ${person.role.replaceFirstChar { it.uppercase() }}"
    OrbitSelectChip(label, false, fonts, look, { if (person.href.isNotBlank()) openLink(person.href) }, icon = CosmoIcons.User, haptic = false)
}
