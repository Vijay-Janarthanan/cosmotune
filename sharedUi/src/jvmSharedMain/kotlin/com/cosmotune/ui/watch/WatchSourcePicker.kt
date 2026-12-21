package com.cosmotune.ui.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.trackFocusModality
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.WatchSkeleton
import com.cosmotune.ui.sheets.CosmoAlertDialog
import com.cosmotune.watch.SourcesState
import com.cosmotune.watch.WatchPlayerState
import com.cosmotune.watch.WatchPlayerStatus
import com.cosmotune.watch.WatchStreamFilter
import com.cosmotune.watch.WatchStreamSort
import com.cosmotune.watch.watchSize
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchProgress
import com.cosmotune.watch.watchMetadata
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop

/** One live result per target, owned by the page rather than by a row that can scroll off screen. */
internal class SourceLookup {
    var progress by mutableStateOf<WatchProgress?>(null)
    var state by mutableStateOf<SourcesState?>(null)
    var retry by mutableStateOf<Set<String>?>(null)
    var attempt by mutableStateOf(0)
    fun request(ids: Set<String>) {
        retry = ids
        attempt++
    }
}

@Composable
internal fun rememberSourceLookup(actions: WatchActions, target: PlayTarget?): SourceLookup {
    val repository = actions.repository
    val revision by repository.sessionRevision.collectAsState()
    val lookup = remember(repository, revision, target) { SourceLookup() }
    // TV keeps this page under playback. A progress update must not restart provider lookups.
    LaunchedEffect(lookup) {
        if (target != null) repository.progressRevision.drop(1).collectLatest {
            lookup.progress = runCatching { repository.progress(target.key) }.getOrNull()
        }
    }
    LaunchedEffect(lookup, lookup.attempt) {
        if (target == null) return@LaunchedEffect
        val prior = lookup.state
        val retry = lookup.retry.orEmpty()
        try {
            if (prior == null) lookup.progress = runCatching { repository.progress(target.key) }.getOrNull()
            val flow = if (prior != null && retry.isNotEmpty()) repository.retrySources(prior, retry)
                else repository.sources(target, lookup.progress?.lastHint)
            flow.collect { if (revision == repository.sessionRevision.value) lookup.state = it }
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) {
            val current = lookup.state ?: SourcesState(target, emptyList(), emptySet())
            lookup.state = current.copy(pending = emptySet(), errors = current.errors + ("lookup" to "Unavailable"))
        }
    }
    return lookup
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

private fun Stream.sameCopyAs(other: Stream?): Boolean =
    other != null && url == other.url && torrentFileIndex == other.torrentFileIndex

/** Opens from a discovery card. A title page supplies its existing lookup instead. */
@Composable
internal fun WatchTitleSources(
    summary: TitleSummary, target: PlayTarget, episode: Episode?, actions: WatchActions,
    fonts: OrbitFonts, look: OrbitLook, dismiss: () -> Unit,
) {
    val lookup = rememberSourceLookup(actions, target)
    WatchResolvedSources(summary, target, episode, lookup, actions, fonts, look, dismiss)
}

@Composable
internal fun WatchResolvedSources(
    summary: TitleSummary, target: PlayTarget, episode: Episode?, lookup: SourceLookup, actions: WatchActions,
    fonts: OrbitFonts, look: OrbitLook, dismiss: () -> Unit,
) {
    val result = lookup.state
    val resolved = result?.target ?: target
    WatchSourcePicker(
        summary, resolved, episode, result, result?.streams.orEmpty(), null, lookup.progress, actions,
        fonts, look, dismiss, lookup::request,
    ) { stream ->
        dismiss()
        actions.playStream(summary, resolved, stream, episode)
    }
}

/** The player already owns a resolver. Its picker observes the latest answers, including late arrivals and failed providers. */
@Composable
fun WatchSourcesMenu(
    open: Boolean, dismiss: () -> Unit, state: WatchPlayerState,
    fonts: OrbitFonts, look: OrbitLook, switch: (Stream) -> Unit,
    retrySources: ((Set<String>) -> Unit)? = null,
) {
    if (!open) return
    val player = LocalWatchPlayback.current?.player
    val retry = retrySources ?: player?.let { it::retrySources }
    val current = state.stream
    // A player can discover tracks that the provider did not advertise. Never pass the enriched copy back to playback.
    val streams = remember(state.streams, current, state.audioTracks, state.subtitles) {
        state.streams.map { stream ->
            if (!stream.sameCopyAs(current)) stream else stream.copy(
                audioTracks = state.audioTracks.ifEmpty { stream.audioTracks },
                subtitles = (stream.subtitles + state.subtitles).distinctBy { it.id },
            )
        }
    }
    WatchSourcePicker(
        state.summary, state.target, null, state.sources, streams, state, null, LocalWatchActions.current,
        fonts, look, dismiss, retry,
    ) { copy ->
        dismiss()
        if (!copy.sameCopyAs(current) || state.status == WatchPlayerStatus.ERROR || copy.requestedAudioLanguage != null) {
            val original = state.streams.firstOrNull { it.sameCopyAs(copy) } ?: copy
            switch(original.copy(requestedAudioLanguage = copy.requestedAudioLanguage))
        }
    }
}

private data class ExternalService(val name: String, val detail: String, val link: String?)

/** Offer an explicit, user-initiated lookup when Plex Free cannot serve a title. This is not a playable match. */
internal fun plexSearchFallback(name: String?, failed: Set<String>, playable: Boolean): String? {
    if (playable || name.isNullOrBlank() || com.cosmotune.watch.plugin.BuiltInPlugins.PLEX !in failed) return null
    val query = java.net.URLEncoder.encode(name.trim(), "UTF-8").replace("+", "%20")
    return "https://watch.plex.tv/search?q=$query"
}

@Composable
private fun WatchSourcePicker(
    summary: TitleSummary?, target: PlayTarget?, episode: Episode?, sources: SourcesState?, streams: List<Stream>,
    player: WatchPlayerState?, progress: WatchProgress?, actions: WatchActions?,
    fonts: OrbitFonts, look: OrbitLook, dismiss: () -> Unit, retry: ((Set<String>) -> Unit)?, choose: (Stream) -> Unit,
) = key(target?.key) {
    val tv = LocalWatchTv.current
    val downloads = actions?.downloads ?: LocalWatchDownloads.current
    val episodeTarget = target as? PlayTarget.EpisodeOf
    val episodeLine = episodeTarget?.let {
        listOfNotNull("S${it.season} E${it.episode}", episode?.name ?: it.episodeName).joinToString(" · ")
    } ?: player?.subtitleLine
    val runtime = episode?.runtimeMin ?: summary?.takeIf { it.type == TitleType.FILM }?.runtimeMin
    val copies = remember(streams) { streams.filter { it.isPlayable } }
    val failed = sources?.let { it.timedOut + it.errors.keys }.orEmpty()
    val links = remember(streams, sources?.whereToWatch, failed, summary?.name) {
        val services = (streams.filterNot { it.isPlayable }.map { ExternalService(it.source.pluginName, it.label, it.url) } +
            sources?.whereToWatch.orEmpty().filterNot { other ->
                other.name == "Plex" && copies.any { it.protocol == com.cosmotune.watch.model.StreamProtocol.PLEX_WEB }
            }.map { ExternalService(it.name, "Check availability", it.link) })
            .distinctBy { it.name to it.link }
        val search = plexSearchFallback(summary?.name, failed, copies.isNotEmpty() || target is PlayTarget.Live)
        if (search != null && services.none { it.name.contains("Plex", ignoreCase = true) }) {
            services + ExternalService("Search Plex", "Check availability on the Plex website", search)
        } else services
    }
    var external by remember { mutableStateOf<ExternalService?>(null) }
    var filter by remember { mutableStateOf(WatchStreamFilter()) }
    val matches = remember(copies, filter) { filter.applyTo(copies) }
    // A provider may offer different editions with the same quality, audio and approximate size.
    val repeated = remember(matches) {
        matches.groupingBy { Triple(it.source.pluginId, it.height, it.watchSize) }.eachCount()
    }
    // Keep focus with the same copy when late answers reorder the list. Addresses never become saved Compose keys.
    val rowIds = remember { mutableMapOf<Triple<String, String, Int?>, Int>() }
    var expanded by remember { mutableStateOf<Stream?>(null) }
    val list = rememberLazyListState()
    val first = remember { FocusRequester() }
    var focused by remember(matches.isEmpty()) { mutableStateOf(false) }
    val loading = sources?.done == false || (sources == null && (player == null || player.status == WatchPlayerStatus.RESOLVING))
    val emptyControl: @Composable () -> Modifier = {
        if (tv && !loading && matches.isEmpty() && !focused) {
            LaunchedEffect(first) { first.requestFocus(); focused = true }
            Modifier.focusRequester(first)
        } else Modifier
    }
    LaunchedEffect(filter) { list.scrollToItem(0) }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(look.ground).trackFocusModality().testTag("watch:play-from")) {
            val split = maxWidth >= 850.dp || (tv && maxWidth >= 680.dp)
            val compact = !split && maxWidth < 540.dp
            val panel = when {
                !split -> maxWidth
                tv || maxWidth < 1140.dp -> maxWidth * 0.56f
                else -> (maxWidth * 0.49f).coerceIn(580.dp, 880.dp)
            }
            val gutter = when { compact -> 15.dp; tv || panel < 590.dp -> 22.dp; else -> 36.dp }
            val sticky = maxHeight >= 460.dp && LocalDensity.current.fontScale <= 1.25f && (split || maxWidth >= 350.dp)
            val top: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth().padding(horizontal = gutter).padding(top = if (tv || !split) 14.dp else 29.dp, bottom = 10.dp)) {
                    if (!split) Row(Modifier.padding(bottom = 11.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SourcePill(null, CosmoIcons.ArrowLeft, fonts, look, label = "Back", onClick = dismiss)
                        Column(Modifier.weight(1f)) {
                            Text(summary?.name ?: target.sourceTitle(), style = fonts.title.copy(fontSize = 16.sp), color = look.ink,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val line = episodeLine ?: summary?.let { titleMetadata(it, null, false, includeRating = false) }
                            if (!line.isNullOrBlank()) Text(line, style = fonts.body, color = look.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    WatchSourceFilters(copies, filter, matches.size, compact, fonts, look) { filter = it; expanded = null }
                }
            }
            Row(Modifier.fillMaxSize()) {
                if (split) SourceAside(summary, target, episodeLine, progress, player != null, fonts, dismiss, Modifier.weight(1f))
                Column(Modifier.width(panel).fillMaxHeight()) {
                    if (sticky) top()
                    LazyColumn(
                        Modifier.weight(1f).fillMaxWidth().testTag("watch:source:list"), state = list,
                        contentPadding = PaddingValues(top = 7.dp, bottom = 34.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (!sticky) item { top() }
                        if (loading) item {
                            Column(Modifier.padding(horizontal = gutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                val pending = sources?.let { s -> s.pending.joinToString(" · ", limit = 4) { s.providerName(it) } }
                                Text(if (pending.isNullOrEmpty()) "Checking sources…" else "Checking $pending…", style = fonts.body, color = look.dim)
                                if (copies.isEmpty()) repeat(3) { WatchSkeleton(look, Modifier.fillMaxWidth().height(100.dp), radius = 17.dp) }
                            }
                        }
                        if (matches.isEmpty() && !loading) item {
                            Column(Modifier.padding(horizontal = gutter, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(when {
                                    copies.isNotEmpty() -> "No matching sources"
                                    sources != null -> availabilityText(sources)
                                    else -> "No matching streams"
                                }, style = fonts.section, color = look.ink)
                                if (copies.isNotEmpty()) {
                                    Text("Try another language, quality or provider.", style = fonts.body, color = look.dim)
                                    WatchCardChip("Clear filters", look.ink, fonts, onClick = { filter = WatchStreamFilter(sort = filter.sort) },
                                        modifier = emptyControl())
                                } else if (retry != null && sources != null && failed.isEmpty()) {
                                    WatchCardChip("Check again", look.ink, fonts, onClick = { retry(emptySet()) }, modifier = emptyControl())
                                }
                            }
                        }
                        itemsIndexed(matches, key = { _, stream ->
                            rowIds.getOrPut(Triple(stream.source.pluginId, stream.url, stream.torrentFileIndex)) { rowIds.size }
                        }) { i, stream ->
                            val active = stream.sameCopyAs(player?.stream)
                            val current = active && player?.status != WatchPlayerStatus.ERROR
                            val topPick = player == null && filter.sort == WatchStreamSort.RECOMMENDED && stream.sameCopyAs(sources?.best)
                            val opened = stream.sameCopyAs(expanded)
                            val select = { choose(stream.copy(requestedAudioLanguage = filter.audioLanguage)) }
                            Box(Modifier.padding(horizontal = gutter)) {
                                SourceOffer(
                                    stream, topPick, current, i == 0, opened, compact, fonts, look, select,
                                    inspect = { expanded = if (opened) null else stream },
                                    showFilename = (repeated[Triple(stream.source.pluginId, stream.height, stream.watchSize)] ?: 0) > 1,
                                    playModifier = Modifier.testTag("watch:source:play:$i").then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                                ) {
                                    SourceDetails(stream, current, player?.durationMs?.takeIf { active }, runtime, target, summary,
                                        downloads, fonts, look, select)
                                }
                            }
                            if (tv && i == 0 && !focused) LaunchedEffect(first) { first.requestFocus(); focused = true }
                        }
                        if (links.isNotEmpty()) {
                            item { Text("Opens outside Cosmotune", style = fonts.title, color = look.ink,
                                modifier = Modifier.padding(horizontal = gutter).padding(top = 10.dp)) }
                            itemsIndexed(links) { _, service ->
                                Box(Modifier.padding(horizontal = gutter)) {
                                    ExternalOffer(service.name, service.detail, fonts, look,
                                        if (service.link?.startsWith("https://") == true) ({ external = service }) else null)
                                }
                            }
                        }
                        if (sources != null && retry != null) {
                            itemsIndexed(failed.toList()) { index, id ->
                                val focus = if (index == 0 && copies.isEmpty()) emptyControl() else Modifier
                                SourceFailure(sources, id, retry, fonts, look, Modifier.padding(horizontal = gutter).then(focus))
                            }
                        }
                        if (actions != null || tv) item {
                            WatchCardChip("Manage plugins", look.ink, fonts, icon = Icons.Rounded.Extension,
                                modifier = Modifier.padding(horizontal = gutter, vertical = 8.dp), onClick = { dismiss(); WatchNav.go(WatchTab.PLUGINS) })
                        }
                    }
                }
            }
        }
        external?.let { service -> ConfirmWatchLink(service.name, service.link) { external = null } }
    }
}

@Composable
internal fun ConfirmWatchLink(name: String, link: String?, close: () -> Unit) {
    val uri = LocalUriHandler.current
    var failedOpen by remember(link) { mutableStateOf(false) }
    CosmoAlertDialog(onDismissRequest = close, title = "Open $name?",
        message = when {
            failedOpen -> "Could not open this service. Check that a browser is installed."
            link?.startsWith("https://watch.plex.tv/") == true -> "Plex opens in your browser. Free titles play with ads where available."
            else -> "This service opens in a browser and may require a subscription."
        },
        dismissLabel = "Cancel", confirmLabel = "Open", onConfirm = {
            runCatching { uri.openUri(requireNotNull(link)) }.onSuccess { close() }.onFailure { failedOpen = true }
        })
}

private fun PlayTarget?.sourceTitle(): String = when (this) {
    is PlayTarget.Film -> name
    is PlayTarget.EpisodeOf -> seriesName
    is PlayTarget.Live -> channel.name
    is PlayTarget.Item -> name
    null -> "Watch"
}

@Composable
private fun SourceAside(
    summary: TitleSummary?, target: PlayTarget?, episode: String?, progress: WatchProgress?, player: Boolean,
    fonts: OrbitFonts, dismiss: () -> Unit, modifier: Modifier,
) {
    val tv = LocalWatchTv.current
    BoxWithConstraints(modifier.fillMaxHeight().background(ON_ART.ground)) {
        StageArt(summary?.backdropUrl ?: summary?.posterUrl, summary?.key?.value ?: target.sourceTitle(), false)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to ON_ART.ground)))
        val side = (maxWidth * 0.08f).coerceIn(22.dp, 58.dp)
        val showGenres = maxWidth >= 530.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight)
            .padding(horizontal = side).padding(top = if (tv) 18.dp else 30.dp, bottom = maxHeight * 0.07f),
            verticalArrangement = Arrangement.SpaceBetween) {
            val back = when { player -> "Player"; episode != null -> "Episodes"; else -> "Details" }
            SourcePill(back, CosmoIcons.ArrowLeft, fonts, ON_ART, onClick = dismiss)
            Column(Modifier.padding(top = 42.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (summary != null) {
                    StageTitle(summary, fonts, wide = true)
                    StageMetadata(titleMetadata(summary, null, showGenres), fonts)
                } else Text(target.sourceTitle(), style = fonts.heroTitle, color = ON_ART.ink)
                if (episode != null) Text(episode, style = fonts.section, color = ON_ART.ink)
                val resume = progress?.takeIf { !it.completed && it.positionMs > 0L }
                val caption = if (resume != null) listOfNotNull(
                    leftText(resume.remainingMs).takeIf { resume.durationMs > 0L }, "Resume at ${longClock(resume.positionMs)}",
                ).joinToString(" · ") else summary?.overview
                if (!caption.isNullOrBlank()) Text(caption, style = fonts.body.copy(fontSize = 16.sp, lineHeight = 23.sp),
                    color = ON_ART.dim, maxLines = 4, overflow = TextOverflow.Ellipsis)
                progress?.lastHint?.label?.takeIf { it.isNotBlank() }?.let {
                    Text("Last used · $it", style = fonts.title, color = ON_ART.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** The copies to play from as menu lines (the source and its label, what is known of it), the one playing chosen. */
internal fun watchSourceItems(
    state: WatchPlayerState, switch: (Stream) -> Unit, streams: List<Stream> = state.streams,
    runtime: Int? = state.summary?.takeIf { it.type == TitleType.FILM }?.runtimeMin,
): List<OrbitMenuItem> = streams.map { stream ->
    val selected = stream == state.stream
    val detail = stream.watchMetadata(state.durationMs.takeIf { selected }, runtime)
    OrbitMenuItem(
        "${stream.source.pluginName}, ${stream.label}",
        listOfNotNull(detail, stream.description?.lineSequence()?.firstOrNull { it.isNotBlank() }).joinToString("\n"),
        selected = selected, enabled = stream.isPlayable,
    ) { if (!selected || state.status == WatchPlayerStatus.ERROR) switch(stream) }
}
