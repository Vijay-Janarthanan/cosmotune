package com.cosmotune.ui.watch

import com.cosmotune.ui.orbit.OrbitCollapsedHeader
import com.cosmotune.ui.orbit.OrbitCollapsingHeaderBar
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.graphics.Color
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.OrbitMoon
import com.cosmotune.ui.orbit.OrbitViewToggle
import com.cosmotune.ui.orbit.orbitLook
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitChipRow
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.OrbitPortrait
import com.cosmotune.ui.orbit.OrbitSelectChip
import com.cosmotune.ui.orbit.WatchCard
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.WatchLogoTile
import com.cosmotune.ui.orbit.WatchMessage
import com.cosmotune.ui.orbit.WatchPicture
import com.cosmotune.ui.orbit.WatchRoundButton
import com.cosmotune.ui.orbit.WatchRowFrame
import com.cosmotune.ui.orbit.WatchSkeleton
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.ui.orbit.logoFill
import com.cosmotune.watch.NextUp
import com.cosmotune.watch.isReleased
import com.cosmotune.watch.sameTitleAs
import com.cosmotune.watch.SourcesState
import com.cosmotune.watch.model.PlayTarget
import androidx.compose.ui.focus.onFocusChanged
import com.cosmotune.watch.WatchStreamFilter
import com.cosmotune.watch.watchMetadata
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.Title
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProgress

/** The tabs under a title's card. */
private enum class TitleTab(val label: String) { EPISODES("Episodes"), DETAILS("Details and cast"), MORE("More like this") }

/**
 * A film's or a series' page: its picture from edge to edge with the name, what it is and Play at its foot (Resume where you were, the
 * next episode, or the first one of a series not started), Download and More over the picture. A film then has its description folded
 * to three lines, the best three copies to play from, and Details and cast / More like this. A series has its season as a chip that
 * opens the others, More like this and Details, and the season's episodes side by side (or as a list) with how far each was watched.
 */
@Composable
internal fun WatchTitlePage(summary: TitleSummary, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame) {
    var animeMapping by remember { mutableStateOf(false) }
    var playlistPicker by remember { mutableStateOf(false) }
    val repository = actions.repository
    var attempt by remember { mutableStateOf(0) }
    val title by produceState<Result<Title?>?>(null, repository, summary, attempt) { value = runCatching { repository.title(summary) } }
    val page = title?.getOrNull()
    val shown = summary.withTitleDetails(page)
    LaunchedEffect(page, shown.type) { if (page != null && shown.type != summary.type) WatchNav.retype(summary.key, shown.type) }
    val myList by repository.myList.collectAsState()
    val inList = myList.any { it.summary.sameTitleAs(shown) }
    val (fill, ink) = coverFill(shown.posterUrl ?: shown.backdropUrl, shown.key.value)
    val series = shown.type == TitleType.SERIES
    val progressRevision by repository.progressRevision.collectAsState()
    val nextUp by produceState<NextUp?>(null, shown, page, progressRevision) {
        if (series && page != null) value = runCatching { repository.nextUp(shown) }.getOrNull()
    }
    val playable = !series || nextUp?.upcoming == false
    val target = remember(shown) { repository.targetOf(shown) }
    val lookup = rememberSourceLookup(actions, target.takeUnless { series })
    val sources = lookup.state
    val resume by produceState<WatchProgress?>(null, shown.key, progressRevision) { if (!series) value = runCatching { repository.progress(shown.key) }.getOrNull() }
    val side = frame.side
    var tab by rememberSaveable(summary.key.value) { mutableStateOf(if (series) TitleTab.EPISODES else TitleTab.DETAILS) }
    val details: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.padding(top = 18.dp).testTag("watch:title:facts"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WatchTitleFacts(shown, page, fonts, look, showMissingPlot = title != null)
            TitleNote(shown.key, repository, actions, fonts, look)
        }
    }

    val play: () -> Unit = {
        val n = nextUp
        when {
            series && n != null && !n.upcoming && page != null -> actions.playEpisode(page, n.episode)
            series -> Unit
            else -> actions.play(shown)
        }
    }
    val downloads = actions.downloads
    val best = sources?.best
    val download: (() -> Unit)? = if (!series && downloads != null && best != null && downloads.canDownload(best)) ({
        downloads.start(target, shown, best, listOfNotNull(best.source.pluginName, best.label).joinToString(", "))
    }) else null

    val season = rememberSeason(summary.key, page, nextUp, progressRevision, actions)
    var batchOpen by remember { mutableStateOf(false) }
    if (batchOpen && page != null && season.number != null) WatchBatchSheet(page, season.number!!, season.aired, actions, fonts, look) { batchOpen = false }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    StageUnderBars(list)
    Box(Modifier.fillMaxSize()) {
        WatchWash(fill, look)
        LazyColumn(Modifier.fillMaxSize().testTag("watch:title:page"), state = list, contentPadding = frame.padding) {
            frame.mark?.let { mark -> item(key = "title:header") { mark() } }
            item(key = STAGE_KEY) {
                TitleStage(
                    shown, page, series, fonts, frame, inList, nextUp, resume?.takeIf { !it.completed && it.positionMs > 0 },
                    best, season, onPlay = play, onMyList = { actions.setInMyList(shown, it) }, watchTogether = actions.watchTogetherReady && playable,
                    onWatchTogether = { actions.watchTogether(shown, page, best) },
                    canDownload = downloads != null,
                    onDownload = if (series) ({ batchOpen = true }).takeIf { downloads != null && season.aired.isNotEmpty() } else download,
                    onTrailer = { actions.playTrailer(shown, it) },
                    onAnimeMapping = { animeMapping = true },
                    onPlaylist = { playlistPicker = true },
                    onRandom = { page?.let { p -> actions.launch { randomEpisode(p, actions.repository)?.let { e -> actions.playEpisode(p.summary, e) } } } },
                )
            }
            if (!series) {
                shown.overview?.takeIf { it.isNotBlank() }?.let { text ->
                    item(key = "title:overview") { FoldedText(text, fonts, look, Modifier.padding(horizontal = side + 4.dp).padding(top = 14.dp).widthIn(max = 780.dp)) }
                }
                item(key = "title:sources") { Column(Modifier.padding(horizontal = side).widthIn(max = 780.dp)) { PlayFrom(lookup, shown, actions, fonts, look) } }
            }
            item(key = "title:tabs") {
                OrbitChipRow(side, Modifier.padding(top = if (series) 6.dp else 22.dp)) {
                    if (series) SeasonChip(page, season, tab == TitleTab.EPISODES, fonts, look) { tab = TitleTab.EPISODES }
                    val tabs = if (series) listOf(TitleTab.MORE, TitleTab.DETAILS) else listOf(TitleTab.DETAILS, TitleTab.MORE)
                    tabs.forEach { t -> OrbitSelectChip(if (t == TitleTab.DETAILS && series) "Details" else t.label, tab == t, fonts, look, onClick = { tab = t }, haptic = false) }
                    if (series && tab == TitleTab.EPISODES && !season.episodes.isNullOrEmpty()) OrbitViewToggle(EpisodeView.cards, { EpisodeView.cards = it }, look)
                }
            }
            when {
                series && tab == TitleTab.EPISODES -> when {
                    title == null -> item(key = "title:loading") {
                        Column(Modifier.padding(horizontal = side).padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            repeat(3) { WatchSkeleton(look, Modifier.fillMaxWidth().height(81.dp), radius = 14.dp) }
                        }
                    }
                    page == null -> item(key = "title:error") {
                        WatchMessage("Episodes", "Could not load episodes", "Episode details are unavailable from this catalogue.", fonts, look,
                            Modifier.padding(horizontal = side).padding(top = 18.dp), action = "Try again", onAction = { attempt++ })
                    }
                    else -> item(key = "title:episodes") { SeriesBody(page, nextUp, season, actions, fonts, look, frame) }
                }
                tab == TitleTab.MORE -> item(key = "title:more") {
                    val more = if (page?.moreLikeThis.isNullOrEmpty()) rememberRelatedTitles(shown, actions) else page!!.moreLikeThis
                    if (more.isEmpty()) Text(if (title == null) "Loading…" else "Nothing like this yet.", style = fonts.body, color = look.dim,
                        modifier = Modifier.padding(horizontal = side + 6.dp).padding(top = 18.dp))
                    else MoreLikeThis(more, actions, fonts, look, side)
                }
                else -> item(key = "title:details") {
                    Column {
                        details(Modifier.padding(horizontal = side + 6.dp).widthIn(max = 780.dp))
                        page?.let { Cast(it, fonts, look, side) }
                    }
                }
            }
            item(key = "title:end") { Spacer(Modifier.height(40.dp)) }
        }
        // Once the card has scrolled away, the title and Play stand at the top of the page (the board's scrolled series).
        OrbitCollapsingHeaderBar(list, OrbitCollapsedHeader(shown.posterUrl ?: shown.backdropUrl, shown.name, pageLine(shown, page).ifBlank { null }, false,
            play.takeIf { playable }, null), after = if (frame.mark != null) 2 else 1, side = side)
    }
    if (animeMapping) {
        var season by remember { mutableStateOf("1") }
        var malId by remember { mutableStateOf("") }
        com.cosmotune.ui.sheets.CosmoAlertDialog(onDismissRequest = { animeMapping = false }, title = "Match anime season",
            message = "Enter the MyAnimeList ID for this exact season. Episode numbering must match that entry. Skips are offered only when the video's duration also matches. Leave the ID blank to clear a match.",
            confirmLabel = "Save match", dismissLabel = "Cancel", confirmEnabled = season.toIntOrNull()?.let { it in 1..100 } == true && (malId.isBlank() || malId.toIntOrNull()?.let { it in 1..1_000_000 } == true),
            onConfirm = { actions.launch { actions.repository.setAnimeMapping(summary.key, season.toInt(), malId.toIntOrNull()); animeMapping = false } }) {
            WatchField("Season", season, { season = it.filter(Char::isDigit).take(3) }, fonts, look)
            WatchField("MyAnimeList ID", malId, { malId = it.filter(Char::isDigit).take(7) }, fonts, look)
        }
    }
    if (playlistPicker) WatchPlaylistPicker(shown, actions, fonts, look) { playlistPicker = false }
}

/** A description folded to three lines, with More to open it (and Less to fold it again) when it runs longer. */
@Composable
private fun FoldedText(text: String, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier) {
    var open by rememberSaveable(text) { mutableStateOf(false) }
    var long by remember(text) { mutableStateOf(false) }
    Column(modifier) {
        Text(text, style = fonts.body.copy(fontSize = 14.sp, lineHeight = 20.sp), color = look.dim, maxLines = if (open) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis, onTextLayout = { if (!open) long = it.hasVisualOverflow })
        if (long || open) Text(if (open) "Less" else "More", style = fonts.title.copy(fontSize = 14.sp), color = look.ink,
            modifier = Modifier.padding(top = 4.dp).clickable(role = androidx.compose.ui.semantics.Role.Button) { open = !open })
    }
}

/** "Drama, 2021, 1h 52m, ★ 7.4 TMDB" for a film, "Thriller, 2019–2025, 3 seasons, ★ 8.1" for a series. */
internal fun pageLine(s: TitleSummary, page: Title?): String {
    val rating = s.rating?.let { "★ %.1f".format(it) + if (s.origin == "tmdb") " TMDB" else "" }
    return if (s.type == TitleType.SERIES) {
        val seasons = page?.seasons?.count { it.number > 0 }?.takeIf { it > 0 }?.let { if (it == 1) "1 season" else "$it seasons" }
        val years = page?.firstYear?.let { first -> page.lastYear?.takeIf { it != first }?.let { "$first–$it" } ?: "$first" } ?: s.year?.toString()
        listOfNotNull(s.genres.firstOrNull() ?: "Series", years, seasons, rating).joinToString(", ")
    } else {
        listOfNotNull(s.genres.firstOrNull() ?: "Film", s.year?.toString(), runtimeText(s.runtimeMin), rating).joinToString(", ")
    }
}

/** What the best copy is: its quality, its range, its sound. */
private fun streamBadges(best: Stream?): List<String> = if (best == null) emptyList() else listOfNotNull(best.qualityBadge, best.hdr, best.audioChannels)

/**
 * What Play will do, said under the title: "Resume at 40:12, 1h 12m left" for a film part-watched, "Resume S1 E3,
 * 24 min left" or "Play S2 E4, …" for a series under way, "Play Season 1, Episode 1, 24 episodes" for one not started.
 */
internal fun playLine(series: Boolean, nextUp: NextUp?, first: Episode?, resume: WatchProgress?, episodes: Int?): String? = when {
    series && nextUp != null -> nextUp.label + (nextUp.progress?.takeIf { nextUp.resume }?.let { ", " + leftText(it.remainingMs) } ?: ", ${nextUp.episode.name}")
    series && first != null -> "Play Season ${first.season}, Episode ${first.number}" + (episodes?.let { ", $it episodes" } ?: "")
    series -> null
    resume != null -> "Resume at ${longClock(resume.positionMs)}, " + leftText(resume.remainingMs)
    else -> null
}

/** What the stage's Play says: "Resume", "Resume episode 4", "Play S2 E1"; just "Play" for a film not started. */
internal fun playLabel(series: Boolean, nextUp: NextUp?, first: Episode?, resume: WatchProgress?, seasons: Int): String {
    if (series && nextUp != null && (nextUp.upcoming || nextUp.watchAgain)) return nextUp.label
    val verb = if (nextUp?.resume == true || resume != null) "Resume" else "Play"
    val e = (nextUp?.episode ?: first).takeIf { series } ?: return verb
    return if (seasons > 1) "$verb S${e.season} E${e.number}" else "$verb episode ${e.number}"
}

/** The top of the page: the picture under the bars, Back, Download and More over it, and the name with Play and My list at its foot. */
@Composable
private fun TitleStage(
    s: TitleSummary,
    page: Title?,
    series: Boolean,
    fonts: OrbitFonts,
    frame: WatchFrame,
    inList: Boolean,
    nextUp: NextUp?,
    resume: WatchProgress?,
    best: Stream?,
    season: SeasonState,
    onPlay: () -> Unit,
    onMyList: (Boolean) -> Unit,
    watchTogether: Boolean,
    onWatchTogether: () -> Unit,
    canDownload: Boolean,
    onDownload: (() -> Unit)?,
    onTrailer: (com.cosmotune.watch.model.Trailer) -> Unit,
    onAnimeMapping: () -> Unit,
    onPlaylist: () -> Unit,
    onRandom: () -> Unit,
) {
    var more by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current
    val look = orbitLook()
    val trailer = page?.trailers?.firstOrNull()
    val numbered = page?.seasons?.filter { it.number > 0 }.orEmpty()
    val episodes = numbered.sumOf { it.episodeCount }.takeIf { it > 0 }
    val height = stageHeight(frame)
    val tools: @Composable RowScope.(Dp) -> Unit = { size ->
        if (canDownload) StageButton(CosmoIcons.Download, if (series) "Download episodes" else "Download the best copy", { onDownload?.invoke() }, enabled = onDownload != null, size = size)
        Box {
            StageButton(CosmoIcons.More, "More", { more = true }, size = size)
            OrbitMenu(
                more, onDismiss = { more = false }, fonts = fonts, look = look, header = s.name,
                items = buildList {
                    add(OrbitMenuItem("Watch together", "Everyone plays their own copy, in step", CosmoIcons.Together, enabled = watchTogether) { onWatchTogether() })
                    trailer?.let { t -> add(OrbitMenuItem("Trailer", t.name, CosmoIcons.Video) { onTrailer(t) }) }
                    add(OrbitMenuItem("Add to Watch playlist", null, CosmoIcons.Plus) { onPlaylist() })
                    if (series) {
                        val name = season.name(page)
                        if (!season.episodes.isNullOrEmpty()) {
                            add(OrbitMenuItem("Mark $name as watched", "${season.aired.size} episodes", CosmoIcons.Check, enabled = season.aired.isNotEmpty()) { season.mark(season.aired, true) })
                            add(OrbitMenuItem("Mark $name as not watched", null, CosmoIcons.Close) { season.mark(season.episodes.orEmpty(), false) })
                        }
                        if (episodes != null) add(OrbitMenuItem("Play a random episode", "From any season that has aired", CosmoIcons.Shuffle) { onRandom() })
                        add(OrbitMenuItem("Anime opening and ending skips", "Match this season to MyAnimeList", CosmoIcons.Settings) { onAnimeMapping() })
                    }
                    page?.whereToWatch?.forEach { w -> add(OrbitMenuItem("On ${w.name}", "Opens outside the app", CosmoIcons.Share, enabled = w.link != null) { w.link?.let(uri::openUri) }) }
                },
            )
        }
    }
    val told = playLine(series, nextUp, null, resume, episodes)
    WatchStage(
        height, frame, art = { StageArt(s.backdropUrl ?: s.posterUrl, s.key.value, frame.wide) },
        // The phone's page has its tools over the picture, beside Back; a wide page keeps them with Play.
        top = if (frame.chrome) ({ StageBar(frame, { WatchNav.back() }) { if (!frame.wide) tools(44.dp) } }) else null,
    ) {
        StageWords(
            s.name, (listOf(pageLine(s, page)) + listOfNotNull(page?.certification?.let { if (it.all(Char::isDigit)) "$it+" else it }) + streamBadges(best).take(2)).joinToString(", "), height, fonts, frame,
            blurb = if (nextUp?.upcoming == true) told else if (series) s.overview?.ifBlank { null } ?: told else told ?: page?.tagline,
        ) {
            // The page's one main action: there for a film always, and for a series once it knows which episode.
            val playable = !series || nextUp?.upcoming == false
            if (playable) StagePlay(playLabel(series, nextUp, null, resume, numbered.size), fonts, onPlay)
            StageButton(if (inList) CosmoIcons.Check else CosmoIcons.Plus, if (inList) "Remove from My list" else "Add to My list", { onMyList(!inList) }, on = inList, size = 50.dp)
            if (frame.wide || !frame.chrome) tools(50.dp)
        }
    }
}

/** "Play from" (board frame 7): the best three copies the plugins found, best first, the first highlighted; Show all for the rest. */
private class SourceLookup {
    var state by mutableStateOf<SourcesState?>(null)
    var retry by mutableStateOf<Set<String>?>(null)
    var attempt by mutableStateOf(0)
    fun request(ids: Set<String>) {
        retry = ids
        attempt++
    }
}

@Composable
private fun rememberSourceLookup(actions: WatchActions, target: PlayTarget?): SourceLookup {
    val repository = actions.repository
    val revision by repository.sessionRevision.collectAsState()
    val lookup = remember(repository, revision, target) { SourceLookup() }
    LaunchedEffect(lookup, lookup.attempt) {
        if (target == null) return@LaunchedEffect
        val prior = lookup.state
        val retry = lookup.retry.orEmpty()
        try {
            val flow = if (prior != null && retry.isNotEmpty()) repository.retrySources(prior, retry)
                else repository.sources(target)
            flow.collect { if (revision == repository.sessionRevision.value) lookup.state = it }
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) {
            val current = lookup.state ?: SourcesState(target, emptyList(), emptySet())
            lookup.state = current.copy(pending = emptySet(), errors = current.errors + ("lookup" to "Unavailable"))
        }
    }
    return lookup
}

@Composable
private fun EpisodeSourceButton(page: Title, episode: Episode, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook) {
    var open by remember(episode.key) { mutableStateOf(false) }
    WatchCardChip("Choose source", look.ink, fonts, onClick = { open = true },
        modifier = Modifier.padding(vertical = 5.dp).testTag("watch:choose-source:${episode.key.value}"))
    if (open) WatchDialog("Season ${episode.season} · Episode ${episode.number}", episode.name, { open = false }) {
        val lookup = rememberSourceLookup(actions, actions.repository.targetOf(page, episode))
        PlayFrom(lookup, page.summary, actions, fonts, look, episode.runtimeMin) { open = false }
        WatchCardChip("Close", look.ink, fonts, onClick = { open = false }, modifier = Modifier.padding(top = 14.dp))
    }
}

internal fun availabilityText(sources: SourcesState?): String {
    if (sources == null) return "Checking sources…"
    val count = sources.streams.count { it.isPlayable }
    val issues = sources.errors.keys + sources.timedOut
    return when {
        !sources.done -> "$count playable · Checking ${sources.pending.size} more"
        count > 0 -> if (count == 1) "1 playable copy" else "$count playable copies, best first"
        sources.whereToWatch.isNotEmpty() || sources.streams.any { it.url.startsWith("https://") } -> "Available outside Cosmotune"
        sources.timedOut.isNotEmpty() && sources.errors.isEmpty() -> "Source check timed out"
        issues.isNotEmpty() -> "Some sources couldn’t be checked"
        sources.sourceNames.isEmpty() && sources.incompatible.isNotEmpty() || sources.streams.isNotEmpty() -> "No compatible source"
        else -> "No matching streams"
    }
}

@Composable
private fun PlayFrom(
    lookup: SourceLookup, summary: TitleSummary, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook,
    runtime: Int? = summary.runtimeMin, onSelected: () -> Unit = {},
) {
    val sources = lookup.state
    val uri = LocalUriHandler.current
    var filter by remember(lookup) { mutableStateOf(WatchStreamFilter()) }
    var all by rememberSaveable(summary.key.value) { mutableStateOf(false) }
    val streams = sources?.streams.orEmpty()
    val matching = filter.applyTo(streams)
    var focused by remember(lookup) { mutableStateOf<Stream?>(null) }
    val selectedIndex = focused?.let { matching.indexOf(it) } ?: -1
    val expanded = all || selectedIndex >= PLAY_FROM_SHOWN
    Column(Modifier.padding(top = 16.dp).testTag("watch:play-from"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Play from", style = fonts.section, color = look.ink)
        Text(availabilityText(sources), style = fonts.body, color = look.dim)
        if (sources == null) repeat(3) { com.cosmotune.ui.orbit.OrbitRowSkeleton(it) }
        if (sources != null) {
            fun name(id: String) = sources.sourceNames[id] ?: if (id == "lookup") "Source lookup" else id
            if (sources.pending.isNotEmpty()) {
                Text(sources.pending.joinToString(" · ", limit = 4) { name(it) }, style = fonts.body.copy(fontSize = 12.sp), color = look.dim)
            }
            val failed = sources.timedOut + sources.errors.keys
            failed.forEach { id ->
                androidx.compose.runtime.key("retry", id) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val cause = if (id in sources.timedOut) "Timed out" else "Unavailable"
                        Text("${name(id)} · $cause", style = fonts.body, color = look.dim, modifier = Modifier.weight(1f))
                        WatchCardChip("Retry", look.ink, fonts, onClick = {
                            lookup.request(if (id == "lookup") emptySet() else setOf(id))
                        }, enabled = sources.done, modifier = Modifier.testTag("watch:source:retry:$id"))
                    }
                }
            }
            if (sources.notFound && failed.isEmpty()) {
                WatchCardChip("Check again", look.ink, fonts, onClick = { lookup.request(emptySet()) })
            }
            if (streams.isNotEmpty()) {
                WatchSourceFilters(streams, filter, { filter = it }, fonts, look)
                if (matching.isEmpty()) WatchCardChip("Reset filters", look.ink, fonts, onClick = { filter = WatchStreamFilter() })
                if (matching.size > PLAY_FROM_SHOWN) WatchCardChip(if (expanded) "Show fewer" else "Show all ${matching.size}",
                    look.ink, fonts, onClick = { all = !expanded; focused = null })
            }
            (if (expanded) matching else matching.take(PLAY_FROM_SHOWN)).forEach { stream ->
                androidx.compose.runtime.key(stream.url, stream.torrentFileIndex) {
                    val onClick: (() -> Unit)? = when {
                        stream.isPlayable -> ({ onSelected(); actions.playStream(summary, sources.target, stream) })
                        stream.url.startsWith("https://") -> ({ runCatching { uri.openUri(stream.url) }; Unit })
                        else -> null
                    }
                    Box(Modifier.onFocusChanged { if (it.hasFocus) focused = stream else if (focused == stream) focused = null }) {
                        SourceRow(stream, best = stream == sources.best, fonts = fonts, look = look, titleRuntimeMin = runtime, onClick = onClick)
                    }
                }
            }
            sources.whereToWatch.takeIf { sources.notFound }.orEmpty().forEach { w ->
                val destination = w.link?.takeIf { it.startsWith("https://") }
                WatchRowFrame(look, onClick = destination?.let { link -> { runCatching { uri.openUri(link) }; Unit } }) {
                    WatchLogoTile(w.name.take(4).uppercase(), logoFill(w.name), fonts, logoUrl = w.logoUrl)
                    Column(Modifier.weight(1f)) {
                        Text(w.name, style = fonts.title.copy(fontSize = 14.sp), color = look.ink, maxLines = 1)
                        Text(if (destination != null) "Opens outside Cosmotune" else "Available on this service",
                            style = fonts.body.copy(fontSize = 12.sp), color = look.dim)
                    }
                }
            }
        }
    }
}

/** How many copies "Play from" lists before Show all. */
private const val PLAY_FROM_SHOWN = 3

@Composable
internal fun SourceRow(
    stream: Stream, best: Boolean, fonts: OrbitFonts, look: OrbitLook,
    titleRuntimeMin: Int? = null, onClick: (() -> Unit)? = null,
) {
    // A flat row: the best copy is said by its peach name and "Best", not a wash.
    WatchRowFrame(look, height = 76.dp, highlighted = best, onClick = onClick) {
        WatchLogoTile(stream.source.badge, logoFill(stream.source.badge), fonts)
        Column(Modifier.weight(1f)) {
            Text("${stream.source.pluginName}, ${stream.label}",
                style = fonts.title.copy(fontSize = 14.sp), color = if (best) look.accent else look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val detailStyle = fonts.body.copy(fontSize = 12.sp, lineHeight = 15.sp)
            Text(stream.watchMetadata(titleRuntimeMin = titleRuntimeMin), style = detailStyle, color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            stream.description?.lineSequence()?.firstOrNull { it.isNotBlank() }?.let {
                Text(it, style = detailStyle, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (best) OrbitLabel("Best", fonts, look.accent)
    }
}

/** The cast as portraits and more like this as wide stills; in a column beside the player on a wide page. */
@Composable
internal fun PeopleAndMore(page: Title, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame, inColumn: Boolean = false) {
    val side = if (inColumn) 0.dp else frame.side
    Column {
        Cast(page, fonts, look, side)
        if (page.moreLikeThis.isNotEmpty()) {
            Text("More like this", style = fonts.section, color = look.ink, modifier = Modifier.padding(start = side + 6.dp, top = 30.dp, bottom = 14.dp))
            MoreLikeThis(page.moreLikeThis, actions, fonts, look, side)
        }
    }
}

/** The cast as portraits in a sideways row (they have no page of their own, so a portrait is not a button). */
@Composable
private fun Cast(page: Title, fonts: OrbitFonts, look: OrbitLook, side: Dp) {
    if (page.cast.isEmpty()) return
    Text("Cast", style = fonts.section, color = look.ink, modifier = Modifier.padding(start = side + 6.dp, top = 26.dp, bottom = 16.dp))
    LazyRow(contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(page.cast.take(16), key = { i, p -> p.name + i }) { _, person ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // The cast have no page of their own: the portrait is not a button that does nothing.
                OrbitPortrait(person.name, person.photoUrl, 96.dp, fonts, look, onClick = null)
                person.role?.let { Text(it, style = fonts.body.copy(fontSize = 11.sp), color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(96.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
            }
        }
    }
}

/** More like this as wide stills in a sideways row. */
@Composable
private fun MoreLikeThis(items: List<TitleSummary>, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, side: Dp) {
    LazyRow(Modifier.padding(top = 16.dp), contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(items, key = { i, it -> it.key.value + i }) { _, s ->
            WatchCard(s.name, posterLine(s), s.backdropUrl ?: s.posterUrl, s.key.value, fonts, look, onClick = { actions.open(s) }, width = 170.dp, wide = true)
        }
    }
}

/** How a season's episodes stand, kept while the app runs: side by side, or as a list for a long one. */
private object EpisodeView { var cards by mutableStateOf(true) }

/** The season a series' page is on: its [number], its [episodes] (null while they load), how far each was watched, and marking them. */
private class SeasonState(
    val today: String,
    val number: Int?, val choose: (Int) -> Unit, val episodes: List<Episode>?, val progress: Map<WatchKey, WatchProgress>, val mark: (List<Episode>, Boolean) -> Unit,
) {
    val aired: List<Episode> get() = episodes.orEmpty().filter { it.isReleased(today) }
    fun name(page: Title?): String = if (number == 0) "Specials" else page?.seasons?.firstOrNull { it.number == number }?.name ?: "Season ${number ?: 1}"
}

@Composable
private fun rememberSeason(route: WatchKey, page: Title?, nextUp: NextUp?, revision: Long, actions: WatchActions): SeasonState {
    val repository = actions.repository
    val seasons = page?.seasons.orEmpty()
    var picked by rememberSaveable(route.value) { mutableStateOf<Int?>(null) }
    val chosen = picked?.takeIf { n -> seasons.any { it.number == n } } ?: nextUp?.episode?.season
        ?: seasons.firstOrNull { it.number > 0 }?.number ?: seasons.firstOrNull()?.number
    val episodes by produceState<List<Episode>?>(null, page?.key, chosen) {
        value = null
        if (page != null && chosen != null) value = runCatching { repository.episodes(page.key, chosen) }.getOrDefault(emptyList())
    }
    val progress by produceState<Map<WatchKey, WatchProgress>>(emptyMap(), episodes, revision) {
        value = episodes.orEmpty().mapNotNull { e -> runCatching { repository.progress(e.key) }.getOrNull()?.let { e.key to it } }.toMap()
    }
    return SeasonState(repository.today(), chosen, { picked = it }, episodes, progress) { list, watched ->
        if (page != null) actions.launch {
            list.forEach { e -> repository.setWatched(e.key, page.summary, watched, System.currentTimeMillis(), e.name) }
        }
    }
}

/** "Season 1" with an arrow when there are others: the first press shows its episodes, the next opens the list of seasons. */
@Composable
private fun SeasonChip(page: Title?, season: SeasonState, shown: Boolean, fonts: OrbitFonts, look: OrbitLook, onShow: () -> Unit) {
    val seasons = page?.seasons.orEmpty()
    var open by remember { mutableStateOf(false) }
    Box {
        OrbitSelectChip(season.name(page), shown, fonts, look, onClick = { if (!shown) onShow() else if (seasons.size > 1) open = true }, haptic = false,
            opens = seasons.size > 1)
        OrbitMenu(open, { open = false }, fonts = fonts, look = look, header = "Seasons", items = seasons.map { s ->
            OrbitMenuItem(if (s.number == 0) "Specials" else s.name, if (s.episodeCount == 1) "1 episode" else "${s.episodeCount} episodes", selected = s.number == season.number) { season.choose(s.number) }
        })
    }
}

/**
 * The season's episodes side by side, starting at the one to watch next: the still with its number, a moon for how far it was
 * watched, the name, the time left or the length, and what happens. As a list they are rows, for a season too long to swipe through.
 */
@Composable
private fun SeriesBody(page: Title, nextUp: NextUp?, season: SeasonState, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame) {
    val side = frame.side
    val list = season.episodes
    val width = if (frame.wide) 260.dp else 226.dp
    if (list != null && list.isEmpty()) {
        Text("No episodes listed for this season.", style = fonts.body, color = look.dim, modifier = Modifier.padding(horizontal = side + 6.dp).padding(top = 18.dp))
        return
    }
    val next = { e: Episode -> nextUp?.episode?.key == e.key }
    val seen = { e: Episode -> season.progress[e.key]?.completed == true }
    if (EpisodeView.cards) {
        if (list == null) Row(Modifier.padding(start = side, top = 16.dp).horizontalScroll(rememberScrollState(), enabled = false), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            repeat(3) { WatchSkeleton(look, Modifier.size(width, width * 9 / 16), radius = 17.dp) }
        } else {
            val row = androidx.compose.runtime.key(season.number) {
                androidx.compose.foundation.lazy.rememberLazyListState(list.indexOfFirst(next).coerceAtLeast(0))
            }
            LazyRow(Modifier.padding(top = 16.dp).testTag("watch:episodes"), state = row, contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(list, key = { _, e -> e.key.value }) { _, e ->
                    val released = e.isReleased(season.today)
                    Column(Modifier.width(width)) {
                        EpisodeCard(e, season.progress[e.key], next(e), seen(e), released, width, fonts, look,
                            onMark = { season.mark(listOf(e), !seen(e)) }) { actions.playEpisode(page, e) }
                        if (released) EpisodeSourceButton(page, e, actions, fonts, look)
                    }
                }
            }
        }
    } else Column(Modifier.padding(horizontal = side).padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (list == null) repeat(4) { WatchSkeleton(look, Modifier.fillMaxWidth().height(81.dp), radius = 14.dp) }
        else list.forEach { e ->
            val released = e.isReleased(season.today)
            Column(Modifier.fillMaxWidth()) {
                EpisodeRow(e, season.progress[e.key], next(e), seen(e), released, fonts, look,
                    onMark = { season.mark(listOf(e), !seen(e)) }) { actions.playEpisode(page, e) }
                if (released) EpisodeSourceButton(page, e, actions, fonts, look)
            }
        }
    }
}

/** An episode's line: "22 min left" while it is under way, "Watched", or its length; then its score and whether it is filler. */
private fun episodeLine(e: Episode, progress: WatchProgress?, watched: Boolean, released: Boolean): String {
    if (!released) return "Airs ${e.airDate?.take(10)}"
    val going = progress != null && !progress.completed && progress.fraction > 0f
    return listOfNotNull(if (watched) "Watched" else if (going) leftText(progress!!.remainingMs) else runtimeText(e.runtimeMin), e.rating?.let { "★ %.1f".format(it) }, e.kind?.label).joinToString(", ")
}

@Composable
private fun EpisodeCard(e: Episode, progress: WatchProgress?, next: Boolean, watched: Boolean, released: Boolean, width: Dp, fonts: OrbitFonts, look: OrbitLook, onMark: () -> Unit, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Column(Modifier.width(width).cosmoFocusRing(press, 19.dp).clickable(press, null, enabled = released, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            WatchPicture(e.stillUrl, e.key.value, Modifier.fillMaxSize(), radius = 17.dp)
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(17.dp)).background(androidx.compose.ui.graphics.Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f))))
            Text("${e.number}", style = fonts.number.copy(fontSize = 42.sp, lineHeight = 42.sp), color = Color.White, maxLines = 1, modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 5.dp))
        }
        Row(Modifier.padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            val fraction = when { watched -> 1f; progress != null && progress.fraction > 0f -> progress.fraction; else -> null }
            fraction?.let { OrbitMoon(it, look, Modifier.padding(end = 9.dp), size = 22.dp) }
            Column(Modifier.weight(1f)) {
                Text(e.name, style = fonts.title.copy(fontSize = 14.sp, lineHeight = 18.sp), color = if (next) look.accent else look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(episodeLine(e, progress, watched, released), style = fonts.body.copy(fontSize = 12.sp, lineHeight = 16.sp), color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (released) Box {
                var open by remember { mutableStateOf(false) }
                com.cosmotune.ui.orbit.OrbitRoundButton(CosmoIcons.More, "More for episode ${e.number}", look.dim, { open = true }, size = 32.dp, bare = true)
                OrbitMenu(open, { open = false }, fonts = fonts, look = look, header = "Episode ${e.number}", items = listOf(
                    OrbitMenuItem(if (watched) "Mark as not watched" else "Mark as watched", null, if (watched) CosmoIcons.Close else CosmoIcons.Check) { onMark() },
                ))
            }
        }
        e.overview?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = fonts.body.copy(fontSize = 12.5.sp, lineHeight = 17.sp), color = look.dim, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp, end = 6.dp))
        }
    }
}

/** The profile's own note on a title (where an anime left off, who recommended it): shown under the facts, Add or Edit opens it. */
@Composable
private fun TitleNote(key: WatchKey, repository: com.cosmotune.watch.WatchRepository, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook) {
    var edits by remember(key) { mutableStateOf(0) }
    val note by produceState<String?>(null, key, edits) { value = runCatching { repository.note(key) }.getOrNull() }
    var open by remember(key) { mutableStateOf(false) }
    var text by remember(key) { mutableStateOf("") }
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        note?.let {
            OrbitLabel("Your note", fonts, look.dim)
            Text(it, style = fonts.body, color = look.ink)
        }
        WatchCardChip(if (note == null) "Add a note" else "Edit note", look.ink, fonts, onClick = { text = note.orEmpty(); open = true })
    }
    if (open) com.cosmotune.ui.sheets.CosmoAlertDialog(onDismissRequest = { open = false }, title = "Your note",
        message = "Only this profile sees it.", confirmLabel = "Save", dismissLabel = "Cancel", onConfirm = {
            actions.launch { repository.setNote(key, text); edits++; open = false }
        }) { WatchField("Note", text, { text = it.take(2_000) }, fonts, look, placeholder = "Up to episode 12, recommended by Mia") }
}

@Composable
private fun EpisodeRow(e: Episode, progress: WatchProgress?, next: Boolean, watched: Boolean, released: Boolean, fonts: OrbitFonts, look: OrbitLook, onMark: () -> Unit, onClick: () -> Unit) {
    WatchRowFrame(look, height = 97.dp, highlighted = next, onClick = onClick.takeIf { released }) {
        Box(Modifier.size(144.dp, 81.dp)) {
            WatchPicture(e.stillUrl, e.key.value, Modifier.fillMaxSize(), radius = 14.dp)
            val fraction = when { watched -> 1f; progress != null && progress.fraction > 0f -> progress.fraction; else -> null }
            fraction?.takeIf { !watched }?.let { WatchPictureProgress(it, look.accent) }
            if (watched) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(22.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(look.accent), contentAlignment = Alignment.Center) {
                androidx.compose.material3.Icon(CosmoIcons.Check, "Watched", tint = look.ground, modifier = Modifier.size(14.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text("${e.number}. ${e.name}", style = fonts.title.copy(fontSize = 14.sp, lineHeight = 18.sp), color = if (next) look.accent else look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(episodeLine(e, progress, watched, released).ifBlank { null }, e.overview?.lineSequence()?.firstOrNull { it.isNotBlank() }).joinToString(", "), style = fonts.body.copy(fontSize = 12.sp, lineHeight = 16.sp),
                color = if (next) look.accent else look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
        if (released) WatchRoundButton(CosmoIcons.Check, if (watched) "Mark episode ${e.number} as not watched" else "Mark episode ${e.number} as watched", look,
            onClick = onMark, on = watched, size = 34.dp)
    }
}

/** A random episode of [page] that has aired, from a random numbered season (specials left out); null when none is listed. */
internal suspend fun randomEpisode(page: Title, repository: com.cosmotune.watch.WatchRepository, random: kotlin.random.Random = kotlin.random.Random.Default): Episode? {
    val today = repository.today()
    val seasons = page.seasons.filter { it.number > 0 && it.episodeCount > 0 }.shuffled(random)
    for (season in seasons) {
        val aired = runCatching { repository.episodes(page.key, season.number) }.getOrDefault(emptyList())
            .filter { it.isReleased(today) }
        if (aired.isNotEmpty()) return aired.random(random)
    }
    return null
}
