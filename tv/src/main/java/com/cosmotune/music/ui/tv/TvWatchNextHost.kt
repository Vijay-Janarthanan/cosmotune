package com.cosmotune.music.ui.tv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import com.cosmotune.music.data.watchnext.TvWatchNext
import com.cosmotune.music.data.watchnext.TvWatchResume
import com.cosmotune.music.data.watchnext.WatchNextPlan
import com.cosmotune.music.watch.AndroidWatch
import com.cosmotune.ui.watch.WatchNav
import com.cosmotune.ui.watch.WatchRoute
import com.cosmotune.ui.watch.WatchTab
import com.cosmotune.watch.ContinueItem
import com.cosmotune.watch.model.PlayTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Watch's Continue watching on the TV's home screen. Keeps the launcher's "Play next" row in step with what was left part way (it
 * is rewritten as progress moves and emptied as things finish or are removed), and opens Watch's player on the title a card is
 * pressed on, at the saved place.
 */
@OptIn(FlowPreview::class)
@Composable
internal fun TvWatchNextHost(openWatch: () -> (() -> Boolean)) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(context) {
        // Not on the start-up path: the home screen can wait a few seconds for its row.
        delay(4_000)
        AndroidWatch.repository(context).continueWatching.debounce(5_000).collect { items ->
            withContext(Dispatchers.IO) { TvWatchNext.sync(context, WatchNextPlan.entries(items)) }
        }
    }
    val pending by TvWatchResume.pending.collectAsState()
    LaunchedEffect(pending) {
        val key = pending ?: return@LaunchedEffect
        val current = openWatch()
        val tab = WatchNav.tab.value
        val stack = WatchNav.stack.value
        val item = withTimeoutOrNull(10_000) {
            AndroidWatch.repository(context).continueWatching.first { list -> list.any { it.key.value == key } }.first { it.key.value == key }
        }
        if (!TvWatchResume.pending.compareAndSet(key, null)) return@LaunchedEffect
        // A slow library read must not replace a subsequent search, tab or movie.
        if (!current() || tab != WatchNav.tab.value || stack != WatchNav.stack.value) return@LaunchedEffect
        if (item != null) WatchNav.go(WatchTab.HOME).also { WatchNav.open(resumeRoute(item)) }
    }
}

/** The player page for [item]: a film as it was, an episode at its place, either one resumed from its saved position. */
private fun resumeRoute(item: ContinueItem): WatchRoute.Play {
    val s = item.summary
    val ep = item.episode ?: return WatchRoute.Play(PlayTarget.Film(s.key, s.ids, s.name, s.year, s.runtimeMin, s.providerRefs), s)
    val target = PlayTarget.EpisodeOf(ep.key, s.ids, s.name, ep.season, ep.number, ep.ids, ep.name, s.year,
        providerRefs = (ep.providerRefs + s.providerRefs).distinctBy { Triple(it.pluginId, it.id, it.type) })
    return WatchRoute.Play(target, s, episode = ep)
}
