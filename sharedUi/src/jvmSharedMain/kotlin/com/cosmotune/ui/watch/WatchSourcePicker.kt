package com.cosmotune.ui.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
import com.cosmotune.ui.orbit.WatchPicture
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
import kotlinx.coroutines.launch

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
    val repository = actions?.repository ?: watchRepository()
    val revision by repository.sessionRevision.collectAsState()
    val preferences by repository.preferences.collectAsState()
    val scope = rememberCoroutineScope()
    var filter by remember(revision, preferences.sources) { mutableStateOf(preferences.sources.filter()) }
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
        BoxWithConstraints(Modifier.fillMaxSize().trackFocusModality().testTag("watch:play-from")) {
            val scale = LocalDensity.current.fontScale
            val split = maxWidth >= 820.dp || (tv && maxWidth >= 680.dp)
            val compact = !split && maxWidth < 540.dp
            val full = tv || maxHeight < 500.dp
            val sheetWidth = when {
                full || compact -> maxWidth
                split -> minOf(maxWidth - 48.dp, 948.dp)
                else -> minOf(maxWidth - 32.dp, 640.dp)
            }
            val sheetHeight = if (full) maxHeight else minOf(maxHeight * 0.93f, 778.dp)
            val radius = if (full) 0.dp else 24.dp
            val bottom = if (compact) 0.dp else radius
            val gutter = if (compact) 16.dp else 22.dp
            val sticky = sheetHeight >= (if (split) 390.dp else 520.dp) && scale <= 1.25f
            val top: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth().padding(horizontal = gutter).padding(bottom = 8.dp)) {
                    if (!split) SourceSummary(summary, target, episodeLine, progress, fonts, look, split = false)
                    WatchSourceFilters(copies, filter, matches.size, compact, fonts, look, preferences.sources,
                        save = { choice ->
                            val session = revision
                            scope.launch { repository.setSourcePreferences(choice, session) }
                        }) { filter = it; expanded = null }
                }
            }
            if (!full) Box(Modifier.matchParentSize().pointerInput(dismiss) { detectTapGestures { dismiss() } })
            Column(Modifier.align(if (compact) Alignment.BottomCenter else Alignment.Center)
                .size(sheetWidth, sheetHeight).clip(RoundedCornerShape(radius, radius, bottom, bottom))
                .background(look.ground).pointerInput(Unit) { detectTapGestures { } }) {
                Row(Modifier.fillMaxWidth().padding(horizontal = gutter, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Choose a source", style = fonts.section.copy(fontSize = 21.sp, lineHeight = 27.sp), color = look.ink,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).semantics { heading() })
                    SourcePill(null, CosmoIcons.Close, fonts, look, label = "Close sources", onClick = dismiss)
                }
                Row(Modifier.fillMaxSize()) {
                    if (split) Column(Modifier.fillMaxWidth(0.34f).fillMaxHeight().verticalScroll(rememberScrollState())
                        .padding(start = gutter, end = 4.dp, bottom = 24.dp)) {
                        SourceSummary(summary, target, episodeLine, progress, fonts, look, split = true)
                    }
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        if (sticky) top()
                        LazyColumn(
                            Modifier.weight(1f).fillMaxWidth().testTag("watch:source:list"), state = list,
                            contentPadding = PaddingValues(top = 7.dp, bottom = 34.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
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
                                        Text("No source matches these preferences. Show all for this title.", style = fonts.body, color = look.dim)
                                        WatchCardChip("Show all", look.ink, fonts, onClick = { filter = WatchStreamFilter(sort = filter.sort) },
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
private fun SourceSummary(
    summary: TitleSummary?, target: PlayTarget?, episode: String?, progress: WatchProgress?,
    fonts: OrbitFonts, look: OrbitLook, split: Boolean,
) {
    val title = summary?.name ?: target.sourceTitle()
    val poster = summary?.posterUrl?.takeIf { it.isNotBlank() }
    val picture = poster ?: summary?.backdropUrl?.takeIf { it.isNotBlank() }
    val resume = progress?.takeIf { !it.completed && it.positionMs > 0L }
    val metadata = episode ?: summary?.let { titleMetadata(it, null, wide = false, includeRating = false) }
    val words: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = fonts.section.copy(fontSize = if (split) 22.sp else 19.sp, lineHeight = 26.sp),
                color = look.ink, maxLines = if (split) 3 else 2, overflow = TextOverflow.Ellipsis)
            if (!metadata.isNullOrBlank()) Text(metadata, style = fonts.body, color = look.dim,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (resume != null) {
                Text(listOfNotNull("Resume at ${longClock(resume.positionMs)}",
                    leftText(resume.remainingMs).takeIf { split && resume.remainingMs > 0L }).joinToString(" · "),
                    style = fonts.body, color = look.ink)
            } else if (split && !summary?.overview.isNullOrBlank()) {
                Text(summary.overview.orEmpty(), style = fonts.body.copy(lineHeight = 21.sp), color = look.dim,
                    maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            if (split) progress?.lastHint?.label?.takeIf { it.isNotBlank() }?.let {
                Text("Last used · $it", style = fonts.body, color = look.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    val aspect = when {
        target is PlayTarget.Live -> 1f
        poster == null -> 16f / 9f
        else -> 2f / 3f
    }
    if (split) {
        if (picture != null) WatchPicture(picture, title, Modifier.fillMaxWidth().aspectRatio(aspect), radius = 13.dp)
        words(Modifier.padding(top = 12.dp))
    } else Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        if (picture != null) WatchPicture(picture, title, Modifier.width(if (aspect > 1f) 88.dp else 61.dp).aspectRatio(aspect), radius = 10.dp)
        words(Modifier.weight(1f))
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
