package com.cosmotune.ui.watch

import com.cosmotune.cache.CacheCodec
import com.cosmotune.cache.LIVE_FRESH_MS
import com.cosmotune.watch.WatchRepository
import com.cosmotune.watch.plugin.BuiltInPlugins
import com.cosmotune.watch.model.WatchKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import com.cosmotune.ui.states.RefreshFailedNote
import com.cosmotune.watch.GuideRow
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitPageHeading
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.WatchLogoTile
import com.cosmotune.ui.orbit.WatchMessage
import com.cosmotune.ui.orbit.WatchSkeleton
import com.cosmotune.ui.orbit.WatchRowFrame
import com.cosmotune.ui.orbit.channelMark
import com.cosmotune.watch.ChannelFacets
import com.cosmotune.watch.ChannelFilter
import com.cosmotune.watch.GuideWindow
import com.cosmotune.watch.LiveNowItem
import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.EpgProgramme
import kotlinx.coroutines.delay
import com.cosmotune.watch.plugin.Capability
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The Live TV wash (board section 4): a deep red. */
private val LIVE_WASH = Color(0xFF962832)

/** How long the guide runs from now. */
private const val GUIDE_HOURS = 3

/** How far back the guide starts, so what is on now shows how much of it has gone. */
private const val GUIDE_PAST_MS = 15 * 60_000L

/** Keep the viewer's search, filters and scroll position while a player occupies the page. */
private class LiveDirectory(val profile: String) {
    var filter by mutableStateOf(ChannelFilter())
    var compact by mutableStateOf(true)
    val list = androidx.compose.foundation.lazy.LazyListState()
    var played: String? by mutableStateOf(null)

    companion object {
        private val directories = java.util.WeakHashMap<WatchRepository, LiveDirectory>()
        fun of(repository: WatchRepository, profile: String) = synchronized(directories) {
            directories[repository]?.takeIf { it.profile == profile }
                ?: LiveDirectory(profile).also { directories[repository] = it }
        }
    }
}

private const val GUIDE_BATCH = 40
private fun rowKey(channel: Channel) = "live:channel:${channel.key.value}"

/** A directory can have thousands of channels. Only ask for programmes around the visible rows. */
@Composable
private fun liveListings(
    repository: WatchRepository, list: androidx.compose.foundation.lazy.LazyListState,
    channels: List<Channel>, from: Long, to: Long, cache: String?,
): Map<Int, Map<WatchKey, GuideRow>> {
    val batches = remember(repository, channels, from, cache) { mutableStateMapOf<Int, Map<WatchKey, GuideRow>>() }
    LaunchedEffect(batches, repository, list, channels, from, cache) {
        if (channels.isEmpty()) return@LaunchedEffect
        val visible = withContext(Dispatchers.Default) {
            channels.indices.associate { rowKey(channels[it]) to it / GUIDE_BATCH }
        }
        snapshotFlow {
            list.layoutInfo.visibleItemsInfo.mapNotNull { visible[it.key as? String ?: return@mapNotNull null] }.toSet() + 0
        }.collect { needed ->
            for (batch in needed) {
                if (batch in batches) continue
                val start = batch * GUIDE_BATCH
                val slice = channels.subList(start, minOf(channels.size, start + GUIDE_BATCH)).toList()
                val rows = try {
                    withContext(Dispatchers.Default) {
                        if (batch == 0 && cache != null) {
                            val entry = watchPages(repository).entry("watch:live:guide:v2:$cache:$from", LIVE_FRESH_MS,
                                CacheCodec.json(GuideWindow.serializer())) { repository.guide(slice, from, to) }
                            entry.restore()
                            val held = entry.state.value.data?.rows?.takeIf { old -> old.map { it.channel.key } == slice.map { it.key } }
                            if (held != null) batches[batch] = held.associateBy { it.channel.key }
                            if (held == null) entry.refresh().join() else entry.load()?.join()
                            entry.state.value.data?.rows.orEmpty()
                        } else repository.guide(slice, from, to).rows
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { emptyList() }
                batches[batch] = rows.associateBy { it.channel.key }
            }
        }
    }
    return batches
}

@Composable
internal fun WatchLivePage(actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame) {
    val repository = actions.repository
    val clock = LocalWatchClock.current
    val plugins by repository.plugins.collectAsState()
    val profile by repository.activeProfile.collectAsState()
    val favourites by repository.favouriteChannels.collectAsState()
    val revision by repository.sessionRevision.collectAsState()
    val directory = remember(repository, profile, revision) { LiveDirectory.of(repository, "$profile:$revision") }
    val filter = directory.filter
    val webcams = filter.webcams
    val base = filter.cleared()
    val sources = plugins.filter { it.enabled && Capability.LIVE in it.capabilities }
    val sourceKey = "${repository.homeCacheScope ?: profile}:$revision:$webcams:${sources.map { it.id }.sorted().hashCode()}"
    val guideKey = "$sourceKey:${repository.liveGuideSettings().hashCode()}"
    val listState = directory.list
    val side = frame.side
    val scroll = rememberScrollState()
    val playing = WatchNav.stack.collectAsState().value.lastOrNull() is WatchRoute.Play
    var wasPlaying by remember { mutableStateOf(false) }
    val playedFocus = remember { FocusRequester() }
    LaunchedEffect(playing) {
        if (playing) wasPlaying = true
        else if (wasPlaying) {
            wasPlaying = false
            delay(200)
            runCatching { playedFocus.requestFocus() }
        }
    }
    val playChannel: (Channel) -> Unit = { channel ->
        directory.played = channel.key.value
        actions.playChannel(channel)
    }

    // The repository caches the directory and persists individual feeds. A second cache of the merged
    // list pinned partial results for 15 minutes, including empty webcams after a successful TV retry.
    var retry by remember(repository, sourceKey) { mutableIntStateOf(0) }
    var failed by remember(repository, sourceKey) { mutableStateOf(false) }
    var missing by remember(repository, sourceKey) { mutableStateOf(emptySet<String>()) }
    var refreshing by remember(repository, sourceKey) { mutableStateOf(false) }
    var lastRetry by remember(repository, sourceKey) { mutableIntStateOf(0) }
    val all = key(repository, sourceKey) {
        produceState<List<Channel>?>(null, retry, playing) {
            if (playing) return@produceState
            val requested = retry
            val forced = requested > lastRetry
            try {
                refreshing = true
                val next = withContext(Dispatchers.Default) {
                    if (forced) repository.refreshChannels(base) else repository.channels(base)
                }
                missing = repository.missingLiveSources()
                lastRetry = requested
                failed = false
                value = next
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
            finally { refreshing = false }
        }
    }.value
    val failing = sources.filter { it.id in missing && (it.id == BuiltInPlugins.WEBCAMS) == webcams }
    LaunchedEffect(sourceKey, missing, playing, retry) {
        // One background recovery after a slow cold start. Persistent outages stay manually retryable.
        if (!playing && retry == 0 && failing.isNotEmpty()) {
            delay(4_000)
            retry++
        }
    }
    val relevantStars = favourites.takeIf { filter.favouritesOnly }
    val channels = if (filter.atHome()) all else key(sourceKey, filter, relevantStars, retry) {
        produceState<List<Channel>?>(null, all, playing) {
            if (playing || all == null) return@produceState
            if (!filter.query.isNullOrBlank()) delay(160)
            value = try { withContext(Dispatchers.Default) { repository.channels(filter) } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { emptyList() }
        }.value
    }
    val facets by key(sourceKey) {
        produceState<ChannelFacets?>(null, all, filter, relevantStars, playing) {
            if (playing || all == null) return@produceState
            if (!filter.query.isNullOrBlank()) delay(160)
            try { value = withContext(Dispatchers.Default) { repository.channelFacets(filter) } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { value = null }
        }
    }
    val recent by key(sourceKey) {
        produceState<List<Channel>>(emptyList(), all, playing) {
            if (playing || all == null) return@produceState
            try { value = withContext(Dispatchers.Default) { repository.recentChannels(webcams) } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { value = emptyList() }
        }
    }
    val saved = remember(all, favourites) {
        if (favourites.isEmpty()) emptyList() else all.orEmpty().filter { it.key in favourites }
    }
    val now by produceState(clock(), clock) { while (true) { value = clock(); delay(30_000) } }
    val from = now / GUIDE_REFRESH_MS * GUIDE_REFRESH_MS - GUIDE_PAST_MS
    val to = from + GUIDE_HOURS * 3_600_000L
    val guide = liveListings(repository, listState, if (webcams) emptyList() else channels.orEmpty(), from, to,
        guideKey.takeIf { filter.atHome() })
    val first = guide[0].orEmpty()
    // The first programme must not push the directory and search below the fold.
    // Split once for known schedules. Scrolling in fresh data must not shuffle rows under a remote's focus.
    val (scheduled, other) = remember(channels, first) {
        channels.orEmpty().withIndex().partition { it.value.hasGuide || !first[it.value.key]?.programmes.isNullOrEmpty() }
    }
    val title = if (webcams) "Webcams" else "Live TV"
    val noun = if (webcams) "webcams" else "channels"
    val compact = directory.compact
    Box(Modifier.fillMaxSize()) {
        WatchWash(LIVE_WASH, look)
        LazyColumn(Modifier.fillMaxSize().testTag("live:directory"), state = listState, contentPadding = frame.padding) {
            frame.header?.let { header -> item(key = "live:header") { header() } }
            item(key = "live:heading") {
                Row(Modifier.fillMaxWidth().padding(horizontal = side).padding(top = if (frame.wide) 18.dp else 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = fonts.greeting, color = look.ink, modifier = Modifier.weight(1f).semantics { heading() })
                    if (!webcams) com.cosmotune.ui.live.LiveNowChip()
                }
            }
            item(key = "live:filters") {
                Box(Modifier.padding(top = 14.dp)) {
                    LiveControls(filter, facets, frame, fonts, look) { directory.filter = it }
                }
            }
            if (failed && all != null) item(key = "live:refresh-failed") {
                RefreshFailedNote(onRetry = { if (!refreshing) retry++ }, modifier = Modifier.padding(start = side + 6.dp, top = 14.dp))
            }
            if (failing.isNotEmpty() && !refreshing) item(key = "live:source-failed") {
                MissingSourcesNote(failing.map { it.name }, fonts, look, Modifier.padding(start = side + 6.dp, end = side, top = 14.dp)) {
                    retry++
                }
            }
            if (filter.atHome()) {
                if (recent.isNotEmpty()) item(key = "live:recent") {
                    ChannelShelf("Watch again", recent, side, fonts, look, playChannel)
                }
                if (saved.isNotEmpty()) item(key = "live:saved") {
                    ChannelShelf("Favourites", saved, side, fonts, look, playChannel)
                }
            }
            when {
                failed && all == null -> item(key = "live:error") {
                    Box(Modifier.padding(horizontal = side, vertical = 18.dp)) {
                        WatchMessage(title, "Couldn’t load $noun", "Check your connection and try again.", fonts, look,
                            action = "Retry", onAction = { if (!refreshing) retry++ })
                    }
                }
                channels == null || (channels.isEmpty() && refreshing) -> item(key = "live:loading") {
                    Column(Modifier.padding(horizontal = side, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        repeat(6) { WatchSkeleton(look, Modifier.fillMaxWidth().height(64.dp), radius = 18.dp) }
                    }
                }
                channels.isEmpty() -> item(key = "live:empty") {
                    Box(Modifier.padding(horizontal = side, vertical = 18.dp)) {
                        val noStars = filter.favouritesOnly && saved.isEmpty()
                        WatchMessage(title, if (noStars) "No favourites yet" else "No matching $noun",
                            when {
                                noStars -> "Use the star to keep a favourite here."
                                filter.atHome() -> "Check your enabled sources and try again."
                                else -> "Try a different search or clear some filters."
                            }, fonts, look, action = if (filter.atHome()) "Manage sources" else "Clear filters",
                            onAction = { if (filter.atHome()) WatchNav.go(WatchTab.PLUGINS) else directory.filter = base })
                    }
                }
                else -> {
                    item(key = "live:guide") {
                        Row(Modifier.fillMaxWidth().padding(horizontal = side).padding(top = 16.dp, bottom = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            val unit = if (channels.size == 1) noun.dropLast(1) else noun
                            Text("%,d $unit".format(channels.size), style = fonts.title, color = look.ink,
                                modifier = Modifier.weight(1f).testTag("live:count").semantics { heading() })
                            if (channels.size > 1) OrbitRoundButton(CosmoIcons.Shuffle, "Play a random ${noun.dropLast(1)}", look.ink,
                                { playChannel(channels.random()) }, size = 46.dp)
                            if (!webcams) GuideOrList(compact, { directory.compact = it }, look)
                        }
                    }
                    fun group(rows: List<IndexedValue<Channel>>) {
                        items(rows, key = { rowKey(it.value) }) { (index, channel) ->
                            val batch = guide[index / GUIDE_BATCH]
                            val row = batch?.get(channel.key)
                            val focus = if (directory.played == channel.key.value) Modifier.focusRequester(playedFocus) else Modifier
                            if (row == null || row.programmes.none { it.stopMs > it.startMs && it.stopMs > now && it.startMs < to }) {
                                ChannelCell(channel, channel.key in favourites, Dp.Unspecified, true, fonts, look,
                                    onPlay = { playChannel(channel) }, onStar = { actions.favourite(channel, it) },
                                    schedule = when {
                                        webcams -> null
                                        batch == null -> "Checking guide…"
                                        else -> "No listings"
                                    },
                                    modifier = Modifier.padding(horizontal = side).fillMaxWidth().height(channelRowHeight()).then(focus))
                            } else if (compact) {
                                Box(Modifier.padding(horizontal = side, vertical = 3.dp)) {
                                    GuideList(row, now, fonts, look, frame.wide, actions, channel.key in favourites, focus, playChannel)
                                }
                            } else Box(Modifier.padding(start = side)) {
                                GuideGrid(GuideWindow(from, to, listOf(row)), now, favourites, frame.wide, scroll, fonts, look,
                                    actions, directory.played, playedFocus, playChannel, showHeader = index == rows.first().index)
                            }
                        }
                    }
                    group(scheduled)
                    if (scheduled.isNotEmpty() && other.isNotEmpty()) item(key = "live:channels-heading") {
                        OrbitLabel("More live channels", fonts, look.dim, Modifier.padding(horizontal = side).padding(top = 18.dp, bottom = 6.dp))
                    }
                    group(other)
                }
            }
            item(key = "live:end") { Spacer(Modifier.height(40.dp)) }
        }
    }
}

@Composable
private fun ChannelShelf(label: String, channels: List<Channel>, side: Dp, fonts: OrbitFonts, look: OrbitLook, onPlay: (Channel) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OrbitLabel(label, fonts, look.dim, Modifier.padding(horizontal = side).semantics { heading() })
        LazyRow(contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(channels, key = { it.key.value }) { c ->
                WatchRowFrame(look, Modifier.width(190.dp + 48.dp * (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)),
                    height = channelRowHeight(), card = true, onClick = { onPlay(c) }) {
                    WatchLogoTile(channelMark(c.name), channelFill(c), fonts, logoUrl = c.logoUrl)
                    Text(c.name, style = fonts.title, color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** "free" under a DD channel (Prasar Bharati's own streams), "YouTube" under a broadcaster's YouTube live; null for the rest. */
private fun liveTag(channel: Channel): String? = when (channel.pluginId) {
    com.cosmotune.watch.plugin.BuiltInPlugins.PRASAR_BHARATI -> "free"
    com.cosmotune.watch.plugin.BuiltInPlugins.YOUTUBE_LIVE -> "YouTube"
    else -> null
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
internal fun hm(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(TIME)

private const val GUIDE_REFRESH_MS = 15 * 60_000L

/**
 * The guide grid (board `.guide`): one card, a head row with "Now · 20:40" and the half hours, then a row per channel with its
 * logo and name and its programmes laid out to scale. Every row scrolls sideways together.
 */
@Composable
private fun GuideGrid(
    window: GuideWindow, now: Long, favourites: Set<com.cosmotune.watch.model.WatchKey>, wide: Boolean, scroll: ScrollState, fonts: OrbitFonts, look: OrbitLook,
    actions: WatchActions, played: String?, playedFocus: FocusRequester, playChannel: (Channel) -> Unit, showHeader: Boolean,
) {
    // A channel that keeps a catch-up archive: its programme on now opens the choice of live, from the start, or earlier today.
    var remind by remember { mutableStateOf<com.cosmotune.watch.model.LiveEvent?>(null) }
    remind?.let { ProgrammeReminderDialog(it) { remind = null } }
    var archive by remember { mutableStateOf<Channel?>(null) }
    archive?.let { channel -> WatchCatchupDialog(channel, now, actions, fonts, look, onLive = { archive = null; playChannel(channel) }) { archive = null } }
    val perMinute = if (wide) 8.dp else 4.6.dp
    // Keep the phone’s logo and favourite button fixed while the timeline scrolls.
    val channelWidth = if (wide) 228.dp else 104.dp
    val span = ((window.toMs - window.fromMs) / 60_000).toInt()
    val gridWidth = perMinute * span
    val rowHeight = guideRowHeight(wide)
    val nowX = perMinute * ((now - window.fromMs) / 60_000f).coerceAtLeast(0f)
    Column(Modifier.fillMaxWidth()) {
        if (showHeader) Row(Modifier.fillMaxWidth().height(30.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(channelWidth))
            Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(scroll)) {
                Box(Modifier.width(gridWidth).fillMaxHeight()) {
                    val half = 30 * 60_000L
                    var t = (window.fromMs + half - 1) / half * half
                    while (t < window.toMs) {
                        val x = perMinute * ((t - window.fromMs) / 60_000).toInt()
                        OrbitLabel(hm(t), fonts, look.dim, Modifier.align(Alignment.CenterStart).offset(x = x))
                        t += half
                    }
                    Box(Modifier.align(Alignment.BottomStart).offset(x = nowX - 4.dp).size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(look.accent)
                        .semantics { contentDescription = "Now, ${hm(now)}" })
                }
            }
        }
        window.rows.forEach { row ->
            val fill = channelFill(row.channel)
            Row(Modifier.fillMaxWidth().height(rowHeight + GUIDE_GAP), verticalAlignment = Alignment.CenterVertically) {
                ChannelCell(row.channel, row.channel.key in favourites, channelWidth, wide, fonts, look, onPlay = { playChannel(row.channel) },
                    onStar = { actions.favourite(row.channel, it) },
                    modifier = if (row.channel.key.value == played) Modifier.focusRequester(playedFocus) else Modifier)
                Box(Modifier.weight(1f).fillMaxHeight().horizontalScroll(scroll)) {
                    Box(Modifier.width(gridWidth).fillMaxHeight()) {
                        // Behind the blocks, so the line shows between them and through the empty hours, never over a name.
                        Box(Modifier.offset(x = nowX - 0.75.dp).width(1.5.dp).fillMaxHeight().background(look.accent))
                        val chosen = row.channel.key.value == played
                        row.programmes.forEach { p ->
                            val start = maxOf(p.startMs, window.fromMs)
                            val stop = minOf(p.stopMs, window.toMs)
                            if (stop > start) {
                                val x = perMinute * ((start - window.fromMs) / 60_000f)
                                val w = perMinute * ((stop - start) / 60_000f)
                                val on = p.isOnAt(now)
                                val gone = if (on) (nowX - x).coerceAtLeast(0.dp) / w else null
                                ProgrammeCell(p, p.title.substringAfter(": "), "${hm(p.startMs)}–${hm(p.stopMs)}", gone, w, x, fill, chosen && on, fonts, look) {
                                    if (on && row.channel.keepsArchive) archive = row.channel
                                    else if (on || p.startMs <= now) playChannel(row.channel)
                                    else remind = programmeReminder(row.channel, p)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The space between two rows of the guide. */
private val GUIDE_GAP = 6.dp

/** A guide row: 52 dp on a phone and 56 dp on a wide page, taller with larger text. */
@Composable
private fun guideRowHeight(wide: Boolean): Dp = ((if (wide) 56 else 52) + (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f) * 34).dp



/** A channel's row in the lists under the guide and in Home and search. */
@Composable
internal fun channelRowHeight() = (64 + (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f) * 36).dp

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChannelCell(channel: Channel, favourite: Boolean, width: Dp, wide: Boolean, fonts: OrbitFonts, look: OrbitLook, onPlay: () -> Unit, onStar: (Boolean) -> Unit,
    modifier: Modifier = Modifier, schedule: String? = null) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier.then(if (width == Dp.Unspecified) Modifier else Modifier.width(width)).fillMaxHeight(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).fillMaxHeight().cosmoFocusRing(interaction, 16.dp).clip(RoundedCornerShape(16.dp))
            .combinedClickable(interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClickLabel = "Play ${channel.name}",
                onLongClickLabel = if (favourite) "Remove from Favourites" else "Add to Favourites", onLongClick = { onStar(!favourite) }, onClick = onPlay)
            .semantics { contentDescription = channel.name }.padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            WatchLogoTile(channelMark(channel.name), channelFill(channel), fonts, logoUrl = channel.logoUrl, size = if (wide) 46.dp else 50.dp)
            val live = remember(channel, width, schedule) {
                if (width == Dp.Unspecified) listOfNotNull(schedule, channel.detail()).joinToString(" · ").ifBlank { null } else liveTag(channel)
            }
            if (wide) Column(Modifier.weight(1f)) {
                Text(channel.name, style = fonts.title.copy(fontSize = 13.5.sp, lineHeight = 17.sp), color = look.ink, maxLines = if (live != null) 1 else 2, overflow = TextOverflow.Ellipsis)
                if (live != null) Text(live, style = fonts.label, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
        }
        ChannelStar(channel, favourite, fonts, look, onStar)
    }
}

private fun Channel.detail(): String? = listOfNotNull(
    when (working) { true -> "Played"; false -> "Last try failed"; null -> null },
    labels.firstOrNull { it.contains("geo", ignoreCase = true) },
    maxHeight.takeIf { it > 0 }?.let { "${it}p" },
    countries.firstOrNull()?.let {
        val region = if (it == "uk") "GB" else it.uppercase()
        java.util.Locale.forLanguageTag("und-$region").getDisplayCountry(java.util.Locale.ENGLISH)
    },
    languages.firstOrNull()?.let { languageName(it) },
    categories.firstOrNull(),
    liveTag(this),
    also.size.takeIf { it > 0 }?.let { "${it + 1} sources" },
).joinToString(" · ").takeIf { it.isNotBlank() }

@Composable
private fun ChannelStar(channel: Channel, favourite: Boolean, fonts: OrbitFonts, look: OrbitLook, onStar: (Boolean) -> Unit) {
    val star = remember { MutableInteractionSource() }
    Box(
        Modifier.size(48.dp).cosmoFocusRing(star, 14.dp).clip(RoundedCornerShape(14.dp))
            .clickable(interactionSource = star, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Checkbox,
                onClickLabel = if (favourite) "Remove from Favourites" else "Add to Favourites") { onStar(!favourite) }
            .semantics {
                contentDescription = "Favourite ${channel.name}"
                toggleableState = ToggleableState(favourite)
            },
        contentAlignment = Alignment.Center,
    ) { Text(if (favourite) "★" else "☆", style = fonts.title.copy(fontSize = 20.sp), color = if (favourite) look.accent else look.dim) }
}

/**
 * A programme in its channel's [fill]: quiet for what comes later, stronger for what is on now, with the part that has [gone]
 * (0 to 1, null when it is not on) stronger still.
 */
@Composable
private fun ProgrammeCell(p: EpgProgramme?, title: String, time: String?, gone: Float?, width: Dp, x: Dp, fill: Color, chosen: Boolean, fonts: OrbitFonts, look: OrbitLook, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val genre = p?.let { com.cosmotune.watch.model.EpgGenre.of(it.categories) }
    val shape = RoundedCornerShape(15.dp)
    val on = gone != null
    Box(
        Modifier.offset(x = x).padding(vertical = GUIDE_GAP / 2).width((width - 5.dp).coerceAtLeast(12.dp)).fillMaxHeight()
            .cosmoFocusRing(interaction, 16.dp).clip(shape).background(look.ground)
            .background(fill.copy(alpha = if (on) (if (look.dark) 0.62f else 0.34f) else if (look.dark) 0.30f else 0.15f))
            .drawBehind { if (gone != null && gone > 0f) drawRect(fill.copy(alpha = if (look.dark) 0.75f else 0.30f), size = size.copy(width = size.width * gone.coerceAtMost(1f))) }
            .then(if (chosen) Modifier.border(2.dp, look.accent, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = listOfNotNull(title, time).joinToString(", ") }
            .padding(horizontal = 11.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Column {
            Text(title, style = fonts.title.copy(fontSize = 13.5.sp, lineHeight = 17.sp), color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = listOfNotNull(time, genre?.label).joinToString(", ").ifBlank { null }
            if (line != null) Text(line, style = fonts.body.copy(fontSize = 12.sp, lineHeight = 15.sp), color = look.ink.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The full guide and the compact now and next view. */
@Composable
private fun GuideOrList(asList: Boolean, onChange: (Boolean) -> Unit, look: OrbitLook) {
    Row(Modifier.clip(RoundedCornerShape(20.dp)).background(look.row).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        OrbitRoundButton(Icons.Rounded.GridView, "Guide", look.ink, onClick = { onChange(false) }, size = 44.dp, on = !asList, toggled = !asList, onInk = look.ground)
        OrbitRoundButton(Icons.AutoMirrored.Rounded.ViewList, "List", look.ink, onClick = { onChange(true) }, size = 44.dp, on = asList, toggled = asList, onInk = look.ground)
    }
}

/** Compact mode keeps the same favourite, catch-up and programme reminder actions as the grid. */
@Composable
private fun GuideList(row: GuideRow, now: Long, fonts: OrbitFonts, look: OrbitLook, wide: Boolean, actions: WatchActions,
    favourite: Boolean, focus: Modifier, playChannel: (Channel) -> Unit) {
    val host = com.cosmotune.ui.live.LocalLiveNow.current
    val reminders = host?.settings?.reminders?.collectAsState()?.value.orEmpty()
    var remind by remember { mutableStateOf<com.cosmotune.watch.model.LiveEvent?>(null) }
    remind?.let { ProgrammeReminderDialog(it) { remind = null } }
    var archive by remember { mutableStateOf(false) }
    val channel = row.channel
    if (archive) WatchCatchupDialog(channel, now, actions, fonts, look, onLive = { archive = false; playChannel(channel) }) { archive = false }
    val (_, on, next) = remember(row, now) { row.nowAndNext(now) }
    val separate = wide && LocalDensity.current.fontScale < 1.35f
    val press = remember(channel.key) { MutableInteractionSource() }
    val event = if (next != null && host != null) programmeReminder(channel, next) else null
    val reminder = event != null && reminders.any { it.id == event.id }
    Row(Modifier.fillMaxWidth().drawBehind {
        drawLine(look.chip, androidx.compose.ui.geometry.Offset(0f, size.height), androidx.compose.ui.geometry.Offset(size.width, size.height))
    }.padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).then(focus).cosmoFocusRing(press, 14.dp).clip(RoundedCornerShape(14.dp))
            .clickable(press, androidx.compose.foundation.LocalIndication.current, role = Role.Button, onClickLabel = "Play ${channel.name}") {
                if (channel.keepsArchive && on != null) archive = true else playChannel(channel)
            }.semantics { contentDescription = channel.name }.heightIn(min = 54.dp).padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (separate) WatchLogoTile(channelMark(channel.name), channelFill(channel), fonts, logoUrl = channel.logoUrl, size = 42.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(channel.name, style = fonts.title, color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val info = listOfNotNull(channel.languages.firstOrNull()?.let { languageName(it) }, channel.categories.firstOrNull())
                if (info.isNotEmpty()) Text(info.joinToString(" · "), style = fonts.body, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!separate && LocalDensity.current.fontScale <= 1.2f) {
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ProgrammeSummary("On now", on, fonts, look, Modifier.weight(1f), current = true)
                        ProgrammeSummary("Up next", next, fonts, look, Modifier.weight(1f))
                    }
                } else if (!separate) {
                    ProgrammeSummary("On now", on, fonts, look, Modifier.padding(top = 5.dp), current = true)
                    ProgrammeSummary("Up next", next, fonts, look, Modifier.padding(top = 5.dp))
                }
            }
            if (separate) {
                ProgrammeSummary("On now", on, fonts, look, Modifier.weight(1.25f), current = true)
                ProgrammeSummary("Up next", next, fonts, look, Modifier.weight(1.25f))
            }
        }
        if (event != null && next != null) {
            OrbitRoundButton(CosmoIcons.Clock, if (reminder) "Reminder set" else "Remind me at ${hm(next.startMs)}",
                look.ink, onClick = { remind = event }, size = 44.dp, on = reminder, toggled = reminder, onInk = look.ground)
        } else if (separate) Spacer(Modifier.width(44.dp))
        ChannelStar(channel, favourite, fonts, look) { actions.favourite(channel, it) }
    }
}

@Composable
private fun ProgrammeSummary(
    label: String, programme: EpgProgramme?, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier, current: Boolean = false,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = fonts.label.copy(fontSize = 12.sp, lineHeight = 16.sp),
            color = if (current && programme != null) look.accent else look.dim)
        if (programme == null) Text("No listing", style = fonts.body, color = look.dim)
        else {
            Text(programme.title.ifBlank { "Title unavailable" }, style = fonts.title.copy(fontSize = 14.sp, lineHeight = 19.sp),
                color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${hm(programme.startMs)}–${hm(programme.stopMs)}", style = fonts.body.copy(fontSize = 13.sp, lineHeight = 18.sp), color = look.dim)
        }
    }
}

/** Feeds may be out of order or missing the current slot. Never report a future listing as live. */
internal fun GuideRow.nowAndNext(timeMs: Long): LiveNowItem {
    val on = programmes.filter { it.isOnAt(timeMs) }.maxByOrNull { it.startMs }
    val next = programmes.filter { it.stopMs > it.startMs && it.startMs >= (on?.stopMs ?: timeMs) }.minByOrNull { it.startMs }
    return LiveNowItem(channel, on, next)
}

private fun programmeReminder(channel: Channel, programme: EpgProgramme) = com.cosmotune.watch.model.LiveEvent(
    id = "programme:${channel.key.value}:${programme.startMs}",
    kind = com.cosmotune.watch.model.LiveEventKind.SHOW,
    title = programme.title,
    status = com.cosmotune.watch.model.LiveEventStatus.UPCOMING,
    startMs = programme.startMs,
    source = channel.name,
)

@Composable
private fun ProgrammeReminderDialog(event: com.cosmotune.watch.model.LiveEvent, close: () -> Unit) {
    val host = com.cosmotune.ui.live.LocalLiveNow.current
    if (host == null) {
        com.cosmotune.ui.sheets.CosmoAlertDialog(
            onDismissRequest = close, title = event.title,
            message = event.startMs?.let { "Starts at ${hm(it)} on ${event.source}." }, dismissLabel = "Close",
        )
        return
    }
    val saved = host.settings.isReminded(event.id)
    val delivery = if (host.scheduleProgramme != null) "Delivery depends on your notification settings."
        else "Reminders appear while Cosmotune is running."
    com.cosmotune.ui.sheets.CosmoAlertDialog(
        onDismissRequest = close, title = event.title,
        message = event.startMs?.let { "Starts at ${hm(it)} on ${event.source}. $delivery" },
        confirmLabel = if (saved) "Remove reminder" else "Remind me",
        onConfirm = {
            host.settings.toggleReminder(event)
            host.scheduleProgramme?.invoke(event, !saved)
            close()
        }, dismissLabel = "Close",
    )
}

/** Whether this channel (or another source's copy of it) keeps a catch-up archive. */
internal val Channel.keepsArchive: Boolean get() = catchup != null || also.any { it.catchup != null }

/**
 * Catch-up for a channel that keeps an archive (Kodi IPTV Simple's idea): Watch live, Watch from the start of what is on now, and
 * the programmes of the last day as rows, newest first; each plays from the archive and seeks like a film.
 */
@Composable
private fun WatchCatchupDialog(channel: Channel, now: Long, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, onLive: () -> Unit, onDismiss: () -> Unit) {
    val repository = actions.repository
    val days = (listOf(channel) + channel.also).firstNotNullOfOrNull { it.catchup }?.days?.coerceIn(1, 30) ?: 1
    val past by androidx.compose.runtime.produceState<List<EpgProgramme>?>(null, channel) {
        val from = now - minOf(days, 1) * 86_400_000L
        value = runCatching { repository.guide(listOf(channel), from, now + 60_000).rows.firstOrNull()?.programmes.orEmpty() }.getOrDefault(emptyList())
            .filter { it.startMs < now }.sortedByDescending { it.startMs }
    }
    var message by remember { mutableStateOf<String?>(null) }
    fun play(p: EpgProgramme) = actions.launch {
        val found = runCatching { repository.catchup(channel, p) }.getOrNull()
        if (found == null) message = "This programme is not in the channel's archive." else {
            onDismiss()
            WatchNav.open(WatchRoute.Play(found.first, com.cosmotune.watch.model.TitleSummary(found.first.key, com.cosmotune.watch.model.TitleType.FILM,
                (found.first as? com.cosmotune.watch.model.PlayTarget.Item)?.name ?: channel.name, overview = channel.name, backdropUrl = channel.logoUrl, origin = "catchup"), found.second))
        }
    }
    WatchDialog(channel.name, "Catch-up", onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            WatchCardChip("Watch live", look.ink, fonts, onClick = onLive, solid = true, onSolid = look.ground, icon = CosmoIcons.Play)
            val list = past
            list?.firstOrNull { it.isOnAt(now) }?.let { on ->
                WatchCardChip("From the start, ${on.title.substringAfter(": ")}", look.ink, fonts, onClick = { play(on) }, icon = CosmoIcons.Replay)
            }
            Text(message ?: "Earlier on ${channel.name}", style = fonts.body, color = look.dim, modifier = Modifier.padding(start = 6.dp, top = 8.dp))
            when {
                list == null -> repeat(3) { WatchSkeleton(look, Modifier.fillMaxWidth().height(56.dp), radius = 14.dp) }
                list.none { !it.isOnAt(now) } -> Text("The guide has nothing earlier for this channel.", style = fonts.body, color = look.dim, modifier = Modifier.padding(start = 6.dp))
                else -> list.filter { !it.isOnAt(now) }.take(40).forEach { p ->
                    WatchRowFrame(look, height = 56.dp, onClick = { play(p) }) {
                        Text(hm(p.startMs), style = fonts.label, color = look.dim, modifier = Modifier.padding(start = 10.dp).width(52.dp))
                        Text(p.title.substringAfter(": "), style = fonts.title.copy(fontSize = 14.sp), color = look.ink, maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

/**
 * The live sources that did not answer (a connection reset, a timeout), so their channels are missing from the list and from
 * search, with Try again: the list itself stays usable underneath.
 */
@Composable
internal fun MissingSourcesNote(names: List<String>, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier = Modifier, onRetry: () -> Unit) {
    val who = if (names.size == 1) names.single() else names.dropLast(1).joinToString(", ") + " and " + names.last()
    Row(
        modifier.testTag("live:source-failed").clip(RoundedCornerShape(18.dp)).background(look.chip)
            .clickable(role = Role.Button, onClickLabel = "Try again", onClick = onRetry).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("$who didn't answer, so ${if (names.size == 1) "its" else "their"} channels are missing.", style = fonts.body.copy(fontSize = 12.5.sp),
            color = look.dim, modifier = Modifier.weight(1f, fill = false))
        Text("Try again", style = fonts.body.copy(fontSize = 12.5.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = look.ink)
    }
}
