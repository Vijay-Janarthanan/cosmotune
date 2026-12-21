package com.cosmotune.ui.watch

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Layers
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.OrbitCollapsedHeader
import com.cosmotune.ui.orbit.OrbitCollapsingHeaderBar
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.OrbitPortrait
import com.cosmotune.ui.orbit.WatchCard
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.WatchLogoTile
import com.cosmotune.ui.orbit.WatchMessage
import com.cosmotune.ui.orbit.WatchProgressLine
import com.cosmotune.ui.orbit.WatchRowFrame
import com.cosmotune.ui.orbit.WatchSkeleton
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.ui.orbit.logoFill
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.watch.NextUp
import com.cosmotune.watch.SourcesState
import com.cosmotune.watch.isReleased
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.Title
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProgress
import com.cosmotune.watch.sameTitleAs
import com.cosmotune.watch.watchAudio
import com.cosmotune.watch.watchMetadata
import com.cosmotune.watch.watchQuality
import com.cosmotune.watch.watchSize

private enum class TitleTab(val label: String) { EPISODES("Episodes"), OVERVIEW("Overview"), MORE("More like this") }

@Composable
internal fun WatchTitlePage(summary: TitleSummary, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame) {
    var animeMapping by remember { mutableStateOf(false) }
    var playlistPicker by remember { mutableStateOf(false) }
    val repository = actions.repository
    var attempt by remember { mutableStateOf(0) }
    val title by produceState<Result<Title?>?>(null, repository, summary, attempt) { value = runCatching { repository.title(summary) } }
    val page = title?.getOrNull()
    val shown = remember(summary, page) {
        val detail = summary.withTitleDetails(page)
        detail.copy(originalLanguage = detail.originalLanguage ?: page?.originalLanguage ?: summary.originalLanguage)
    }
    LaunchedEffect(page, shown.type) { if (page != null && shown.type != summary.type) WatchNav.retype(summary.key, shown.type) }
    val myList by repository.myList.collectAsState()
    val inList = myList.any { it.summary.sameTitleAs(shown) }
    val (fill, _) = coverFill(shown.posterUrl ?: shown.backdropUrl, shown.key.value)
    val series = shown.type == TitleType.SERIES
    val progressRevision by repository.progressRevision.collectAsState()
    val nextUp by produceState<NextUp?>(null, shown, page, progressRevision) {
        if (series && page != null) value = runCatching { repository.nextUp(shown) }.getOrNull()
    }
    val playable = !series || nextUp?.upcoming == false
    val current = nextUp?.episode?.takeIf { series && playable }
    val target = remember(shown, page, current) {
        when {
            !series -> repository.targetOf(shown)
            current != null && page != null -> repository.targetOf(page, current)
            else -> null
        }
    }
    val lookup = rememberSourceLookup(actions, target)
    val sources = lookup.state
    val resume = (if (series) nextUp?.progress?.takeIf { nextUp?.resume == true } else lookup.progress)
        ?.takeIf { !it.completed && it.positionMs > 0L }
    val side = frame.side
    var tab by rememberSaveable(summary.key.value, series) { mutableStateOf(if (series) TitleTab.EPISODES else TitleTab.OVERVIEW) }
    var sourceKey by rememberSaveable(summary.key.value) { mutableStateOf<String?>(null) }
    val season = rememberSeason(summary.key, page, nextUp, progressRevision, actions)
    sourceKey?.let { selected ->
        val close = { sourceKey = null }
        when {
            target != null && selected == target.key.value -> WatchResolvedSources(shown, target, current, lookup, actions, fonts, look, close)
            page != null -> season.episodes?.firstOrNull { it.key.value == selected }?.let { episode ->
                WatchTitleSources(shown, repository.targetOf(page, episode), episode, actions, fonts, look, close)
            }
            else -> Unit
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
    val download: (() -> Unit)? = if (!series && target != null && downloads != null && best != null && downloads.canDownload(best)) ({
        downloads.start(target, shown, best, "${best.source.pluginName}, ${best.label}")
    }) else null
    var batchOpen by remember { mutableStateOf(false) }
    if (batchOpen && page != null && season.number != null) WatchBatchSheet(page, season.number, season.aired, actions, fonts, look) { batchOpen = false }
    val more = if (page?.moreLikeThis.isNullOrEmpty()) rememberRelatedTitles(shown, actions) else page!!.moreLikeThis
    val list = rememberLazyListState()
    val tv = LocalWatchTv.current
    StageUnderBars(list)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val available = maxWidth - side * 2
        val columns = if (available >= 1000.dp || tv && available >= 800.dp) 2 else 1
        val posters = (available.value / (if (frame.wide) 168 else 124)).toInt().coerceIn(2, 8)
        WatchWash(fill, look)
        LazyColumn(Modifier.fillMaxSize().testTag("watch:title:page"), state = list, contentPadding = frame.padding) {
            frame.mark?.let { mark -> item(key = "title:header") { mark() } }
            item(key = STAGE_KEY) {
                TitleStage(
                    shown, page, series, fonts, frame, inList, nextUp, resume, sources, season,
                    onSources = { sourceKey = target?.key?.value },
                    onPlex = { offer ->
                        val selected = target ?: com.cosmotune.watch.model.PlayTarget.Item(
                            shown.key, offer.source.pluginId, shown.key.id, shown.name,
                        )
                        actions.playStream(shown, selected, offer, current)
                    },
                    onPlay = play, onMyList = { actions.setInMyList(shown, it) },
                    watchTogether = actions.watchTogetherReady && playable,
                    onWatchTogether = { actions.watchTogether(shown, page, best) },
                    onDownload = if (series) ({ batchOpen = true }).takeIf { downloads != null && season.aired.isNotEmpty() } else download,
                    onTrailer = { actions.playTrailer(shown, it) },
                    onAnimeMapping = { animeMapping = true },
                    onPlaylist = { playlistPicker = true },
                    onRandom = { page?.let { p -> actions.launch { randomEpisode(p, repository)?.let { e -> actions.playEpisode(p, e) } } } },
                )
            }
            item(key = "title:tabs") { TitleTabs(series, tab, fonts, look, frame) { tab = it } }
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
                    else -> episodeRows(page, nextUp, season, actions, fonts, look, frame, columns) { sourceKey = it.key.value }
                }
                tab == TitleTab.MORE -> {
                    if (more.isEmpty()) item {
                        Text(if (title == null) "Loading…" else "Nothing like this yet.", style = fonts.body, color = look.dim,
                            modifier = Modifier.padding(horizontal = side).padding(top = 18.dp))
                    }
                    items((more.size + posters - 1) / posters) { row ->
                        Row(Modifier.padding(horizontal = side).padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            repeat(posters) { i ->
                                val card = more.getOrNull(row * posters + i)
                                if (card != null) WatchPoster(card, fonts, look, Modifier.weight(1f)) { actions.open(card) }
                                else Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                else -> {
                    item(key = "title:overview") {
                        TitleOverview(shown, page, sources, series, playable, frame, fonts, look, { sourceKey = target?.key?.value })
                    }
                    if (sources != null && sourceKey == null) {
                        val failures = (sources.timedOut + sources.errors.keys).toList()
                        itemsIndexed(failures, key = { _, id -> "failed:$id" }) { _, id ->
                            SourceFailure(sources, id, lookup::request, fonts, look, Modifier.padding(horizontal = side, vertical = 6.dp))
                        }
                    }
                    if (more.isNotEmpty()) item(key = "title:related") { TitleRelated(more, actions, frame, fonts, look) }
                    item(key = "title:notes") { TitleNote(shown.key, repository, actions, fonts, look, Modifier.padding(horizontal = side)) }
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
        Text(text, style = fonts.body.copy(fontSize = 15.5.sp, lineHeight = 23.sp), color = look.ink, maxLines = if (open) Int.MAX_VALUE else 3,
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

internal fun titleMetadata(s: TitleSummary, page: Title?, wide: Boolean, includeRating: Boolean = true, episode: String? = null): String {
    val seasons = page?.seasons?.count { it.number > 0 } ?: 0
    val length = when {
        s.type == TitleType.FILM -> runtimeText(s.runtimeMin)
        episode != null -> episode
        seasons > 0 -> if (seasons == 1) "1 season" else "$seasons seasons"
        else -> "Series"
    }
    return listOfNotNull(
        s.rating?.takeIf { includeRating && it.isFinite() && it > 0 && it <= 10 }?.let { "★ %.1f".format(it) },
        (s.year ?: page?.firstYear)?.toString(), length,
        (s.originalLanguage ?: page?.originalLanguage)?.takeIf { it.isNotBlank() }?.let { languageName(it) },
        s.genres.take(2).joinToString(" · ").takeIf { wide && it.isNotBlank() },
    ).joinToString("   ·   ")
}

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
    sources: SourcesState?,
    season: SeasonState,
    onPlay: () -> Unit,
    onMyList: (Boolean) -> Unit,
    watchTogether: Boolean,
    onWatchTogether: () -> Unit,
    onSources: () -> Unit,
    onPlex: (com.cosmotune.watch.model.Stream) -> Unit,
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
    val tv = LocalWatchTv.current
    val height = when {
        tv -> (frame.height * 0.56f).coerceIn(260.dp, 405.dp)
        frame.wide -> (frame.height * 0.56f).coerceIn(340.dp, 515.dp)
        else -> (frame.height * 0.54f - frame.padding.calculateTopPadding()).coerceIn(380.dp, 510.dp)
    }
    val downloadLabel = if (series) "Download episodes" else "Download the best copy"
    val tools: @Composable () -> Unit = {
        Box {
            StageButton(CosmoIcons.More, "More", { more = true }, size = 46.dp)
            OrbitMenu(
                more, onDismiss = { more = false }, fonts = fonts, look = look, header = s.name,
                items = buildList {
                    if (onDownload != null) add(OrbitMenuItem(downloadLabel, null, CosmoIcons.Download) { onDownload() })
                    add(OrbitMenuItem("Watch together", "Everyone plays their own copy, in step", CosmoIcons.Together, enabled = watchTogether) { onWatchTogether() })
                    trailer?.let { t -> add(OrbitMenuItem("Trailer", t.name, CosmoIcons.Video) { onTrailer(t) }) }
                    add(OrbitMenuItem("Add to Watch playlist", null, CosmoIcons.Plus) { onPlaylist() })
                    if (series) {
                        add(OrbitMenuItem(if (EpisodeView.cards) "Show episode list" else "Show episode cards", icon = if (EpisodeView.cards) CosmoIcons.List else CosmoIcons.Grid) {
                            EpisodeView.cards = !EpisodeView.cards
                        })
                        val name = season.name(page)
                        if (!season.episodes.isNullOrEmpty()) {
                            add(OrbitMenuItem("Mark $name as watched", "${season.aired.size} episodes", CosmoIcons.Check, enabled = season.aired.isNotEmpty()) { season.mark(season.aired, true) })
                            add(OrbitMenuItem("Mark $name as not watched", null, CosmoIcons.Close) { season.mark(season.episodes.orEmpty(), false) })
                        }
                        if (episodes != null) add(OrbitMenuItem("Play a random episode", "From any season that has aired", CosmoIcons.Shuffle) { onRandom() })
                        add(OrbitMenuItem("Anime opening and ending skips", "Match this season to MyAnimeList", CosmoIcons.Settings) { onAnimeMapping() })
                    }
                    page?.whereToWatch?.forEach { w -> add(OrbitMenuItem("On ${w.name}", "Opens outside the app", CosmoIcons.Share, enabled = w.link?.startsWith("https://") == true) { runCatching { w.link?.let(uri::openUri) } }) }
                },
            )
        }
    }
    val playable = !series || nextUp?.upcoming == false
    val count = remember(sources?.streams) { sources?.streams?.count { it.isPlayable } ?: 0 }
    val plex = page?.whereToWatch?.firstOrNull { it.type == "ads" && it.name == "Plex" }?.link?.let {
        com.cosmotune.watch.model.PlexWeb.offer(it)
    }?.takeIf { !series || nextUp == null }
    val sourceLabel = when (count) { 0 -> "Sources"; 1 -> "1 source"; else -> "$count sources" }
    WatchStage(
        height, frame,
        art = {
            // Keep light-theme text legible as the image fades into the page.
            Box(Modifier.fillMaxSize().background(ON_ART.ground)) {
                StageArt(s.backdropUrl ?: s.posterUrl, s.key.value, frame.wide,
                    modifier = if (frame.wide) Modifier else Modifier.heightIn(max = 392.dp))
            }
        },
        top = {
            Row(Modifier.fillMaxWidth().padding(horizontal = frame.side).padding(top = if (frame.wide) 16.dp else 10.dp)
                .testTag("watch:back-head"), verticalAlignment = Alignment.CenterVertically) {
                SourcePill("Back", CosmoIcons.ArrowLeft, fonts, ON_ART, fill = if (frame.wide) Color.Transparent else Color.Black.copy(alpha = 0.48f)) {
                    WatchNav.back()
                }
                Spacer(Modifier.weight(1f))
                tools()
            }
        },
    ) {
        val top = if (frame.wide) 78.dp else (frame.height * 0.23f - frame.padding.calculateTopPadding()).coerceIn(130.dp, 204.dp)
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = frame.side)
            .padding(top = top, bottom = if (frame.wide) 29.dp else 18.dp).widthIn(max = if (tv) 450.dp else 535.dp),
            verticalArrangement = Arrangement.spacedBy(if (tv) 8.dp else 12.dp)) {
            StageTitle(s, fonts, frame.wide)
            StageMetadata(titleMetadata(s, page, frame.wide), fonts)
            val plot = s.overview?.takeIf { it.isNotBlank() } ?: page?.tagline
            if (!plot.isNullOrBlank()) FoldedText(plot, fonts, ON_ART, Modifier.widthIn(max = 484.dp))
            if (nextUp?.upcoming == true) Text(nextUp.label, style = fonts.title, color = ON_ART.ink)
            if (resume != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (series && nextUp != null) Text("S${nextUp.episode.season} E${nextUp.episode.number} · ${nextUp.episode.name}",
                        style = fonts.title, color = ON_ART.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (resume.durationMs > 0) WatchProgressLine(resume.fraction, ON_ART, Modifier.width(106.dp))
                        Text(if (resume.durationMs > 0) leftText(resume.remainingMs) else longClock(resume.positionMs),
                            style = fonts.body.copy(fontSize = 15.sp), color = ON_ART.dim)
                    }
                }
            }
            FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(if (frame.wide) 12.dp else 8.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (playable) {
                    val focus = remember { FocusRequester() }
                    StagePlay(if (plex != null) "Play on Plex" else playLabel(series, nextUp, null, resume, numbered.size), fonts,
                        if (plex != null) ({ onPlex(plex) }) else onPlay,
                        Modifier.focusRequester(focus).testTag("watch:title:play"))
                    var initialFocus by rememberSaveable(s.key.value) { mutableStateOf(true) }
                    if (tv && initialFocus) LaunchedEffect(focus) { focus.requestFocus(); initialFocus = false }
                    SourcePill(sourceLabel, Icons.Outlined.Layers, fonts, ON_ART, Modifier.testTag("watch:title:sources"),
                        label = "Choose source for ${s.name}", height = 48.dp, onClick = onSources)
                }
                if (!playable && plex != null) {
                    val focus = remember { FocusRequester() }
                    StagePlay("Play on Plex", fonts, { onPlex(plex) }, Modifier.focusRequester(focus).testTag("watch:title:plex"))
                    if (tv) LaunchedEffect(focus) { focus.requestFocus() }
                }
                StageButton(if (inList) CosmoIcons.Check else CosmoIcons.Plus, if (inList) "Remove from My list" else "Add to My list",
                    { onMyList(!inList) }, on = inList, size = 48.dp)
                if (frame.wide && onDownload != null) StageButton(CosmoIcons.Download, downloadLabel, onDownload, size = 48.dp)
            }
        }
    }
}

@Composable
private fun TitleTabs(series: Boolean, tab: TitleTab, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame, select: (TitleTab) -> Unit) {
    val tabs = if (series) TitleTab.entries else listOf(TitleTab.OVERVIEW, TitleTab.MORE)
    Row(Modifier.fillMaxWidth().padding(horizontal = frame.side).drawBehind {
        drawRect(look.chip, Offset(0f, size.height - 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
    }.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(if (frame.wide) 29.dp else 19.dp)) {
        tabs.forEach { choice ->
            val active = tab == choice
            val press = remember { MutableInteractionSource() }
            Text(choice.label, style = fonts.title.copy(fontSize = if (frame.wide) 17.sp else 15.sp, lineHeight = 22.sp),
                color = if (active) look.ink else look.dim, modifier = Modifier.cosmoFocusRing(press, 5.dp)
                    .selectable(active, press, LocalIndication.current, role = Role.Tab) { select(choice) }
                    .drawBehind {
                        if (active) drawRoundRect(look.accent, Offset(0f, size.height - 3.dp.toPx()),
                            Size(size.width, 3.dp.toPx()), CornerRadius(2.dp.toPx()))
                    }.padding(top = 11.dp, bottom = 14.dp))
        }
    }
}

@Composable
private fun TitleOverview(
    shown: TitleSummary, page: Title?, sources: SourcesState?, series: Boolean, playable: Boolean,
    frame: WatchFrame, fonts: OrbitFonts, look: OrbitLook, choose: () -> Unit,
) {
    val best = sources?.best
    val playback: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (playable) {
                val press = remember { MutableInteractionSource() }
                Column(Modifier.fillMaxWidth().cosmoFocusRing(press, 10.dp)
                    .clickable(press, LocalIndication.current, role = Role.Button, onClickLabel = "Choose source", onClick = choose),
                    verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text(if (best != null) "Plays from" else "Playback", style = fonts.section, color = look.ink)
                    if (best != null) {
                        Text(listOfNotNull(best.source.pluginName, best.watchQuality, best.hdr).joinToString(" · "),
                            style = fonts.title.copy(fontSize = 17.sp, lineHeight = 22.sp), color = look.ink)
                        Text("${best.watchAudio} · ${best.watchSize}", style = fonts.body.copy(fontSize = 15.sp), color = look.dim)
                    }
                    if (best == null || sources?.done != true) Text(availabilityText(sources), style = fonts.body, color = look.dim)
                }
            }
            if (series || frame.wide) shown.overview?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = fonts.body.copy(fontSize = 15.sp, lineHeight = 22.sp), color = look.ink, modifier = Modifier.padding(top = 6.dp))
            }
            if (page != null && shown.overview.isNullOrBlank()) Text("A synopsis is unavailable for this title.", style = fonts.body, color = look.dim)
        }
    }
    val credits: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            page?.crew.orEmpty().take(4).groupBy { it.role?.takeIf(String::isNotBlank) ?: "Crew" }.forEach { (role, people) ->
                SourceFact(role, people.joinToString(", ") { it.name }, fonts, look)
            }
            if (page != null && page.cast.isNotEmpty()) {
                var expanded by rememberSaveable(shown.key.value) { mutableStateOf(false) }
                val press = remember { MutableInteractionSource() }
                Box(Modifier.fillMaxWidth().cosmoFocusRing(press, 8.dp).clickable(press, LocalIndication.current, role = Role.Button,
                    onClickLabel = if (expanded) "Hide cast" else "Show cast", onClick = { expanded = !expanded })) {
                    SourceFact("Cast", page.cast.take(4).joinToString(if (frame.wide) "   " else "\n") { it.name }, fonts, look, look.accent)
                }
                if (expanded) Cast(page, fonts, look, 0.dp)
            }
            shown.originalLanguage?.takeIf { it.isNotBlank() }?.let { SourceFact("Original language", languageName(it), fonts, look) }
            if (shown.genres.isNotEmpty()) SourceFact("Genres", shown.genres.joinToString(" · "), fonts, look)
            val extra = listOfNotNull(page?.certification, page?.status?.takeUnless { it == "Released" }).joinToString(" · ")
            if (extra.isNotEmpty()) SourceFact("Details", extra, fonts, look)
            val hidden = watchRepository().preferences.collectAsState().value.hiddenRatings
            val ratings = page?.ratings.orEmpty().filterNot { it.source in hidden }
            if (ratings.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ratings.forEach { com.cosmotune.ui.orbit.WatchBadge("${it.source} ${it.value}", fonts, look.ink) }
            }
        }
    }
    val body = Modifier.fillMaxWidth().padding(horizontal = frame.side).padding(top = 19.dp).testTag("watch:title:facts")
    if (frame.wide) Row(body, horizontalArrangement = Arrangement.spacedBy(36.dp)) {
        playback(Modifier.weight(1f))
        credits(Modifier.weight(1f))
    } else Column(body, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        playback(Modifier.fillMaxWidth())
        credits(Modifier.fillMaxWidth())
    }
}

@Composable
private fun TitleRelated(items: List<TitleSummary>, actions: WatchActions, frame: WatchFrame, fonts: OrbitFonts, look: OrbitLook) {
    val row = rememberLazyListState()
    Row(Modifier.fillMaxWidth().padding(horizontal = frame.side).padding(top = 24.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text("More like this", style = fonts.section, color = look.ink, modifier = Modifier.weight(1f))
        if (frame.wide) WatchRailArrows(row, "More like this", look)
    }
    WatchRail(frame, landscape = false, state = row) { width ->
        itemsIndexed(items, key = { i, card -> "${card.key.value}:$i" }) { _, card ->
            WatchPoster(card, fonts, look, Modifier.width(width)) { actions.open(card) }
        }
    }
    Spacer(Modifier.height(20.dp))
}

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

/** The profile's own note on a title (where an anime left off, who recommended it): shown under the facts, Add or Edit opens it. */
@Composable
private fun TitleNote(key: WatchKey, repository: com.cosmotune.watch.WatchRepository, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier) {
    var edits by remember(key) { mutableStateOf(0) }
    val note by produceState<String?>(null, key, edits) { value = runCatching { repository.note(key) }.getOrNull() }
    var open by remember(key) { mutableStateOf(false) }
    var text by remember(key) { mutableStateOf("") }
    Column(modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
