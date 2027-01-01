package com.cosmotune.ui.watch

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.cosmoFocusRing
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.OrbitMoon
import com.cosmotune.ui.orbit.WatchPicture
import com.cosmotune.ui.orbit.WatchProgressLine
import com.cosmotune.ui.orbit.WatchSkeleton
import com.cosmotune.watch.NextUp
import com.cosmotune.watch.isReleased
import com.cosmotune.watch.localAirDate
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.Title
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProgress

/** How a season's episodes stand, kept while the app runs: side by side, or as a list for a long one. */
internal object EpisodeView { var cards by mutableStateOf(false) }

/** The season a series' page is on: its [number], its [episodes] (null while they load), how far each was watched, and marking them. */
internal class SeasonState(
    val today: String,
    val number: Int?, val choose: (Int) -> Unit, val episodes: List<Episode>?, val progress: Map<WatchKey, WatchProgress>, val mark: (List<Episode>, Boolean) -> Unit,
) {
    val aired: List<Episode> by lazy { episodes.orEmpty().filter { it.isReleased(today) } }
    fun name(page: Title?): String = if (number == 0) "Specials" else page?.seasons?.firstOrNull { it.number == number }?.name ?: "Season ${number ?: 1}"
}

@Composable
internal fun rememberSeason(route: WatchKey, page: Title?, nextUp: NextUp?, revision: Long, actions: WatchActions): SeasonState {
    val repository = actions.repository
    val seasons = page?.seasons.orEmpty()
    var picked by rememberSaveable(route.value) { mutableStateOf<Int?>(null) }
    val chosen = picked?.takeIf { n -> seasons.any { it.number == n } } ?: nextUp?.episode?.season
        ?: seasons.firstOrNull { it.number > 0 }?.number ?: seasons.firstOrNull()?.number
    val episodes by key(page?.key, chosen) {
        produceState<List<Episode>?>(null, repository) {
            value = if (page != null && chosen != null) runCatching { repository.episodes(page.key, chosen) }.getOrDefault(emptyList())
                else emptyList()
        }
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

@Composable
private fun SeasonChip(page: Title, season: SeasonState, fonts: OrbitFonts, look: OrbitLook) {
    var open by remember { mutableStateOf(false) }
    val seasons = page.seasons
    if (seasons.size < 2) {
        Text(season.name(page), style = fonts.title, color = look.ink)
        return
    }
    Box {
        SourcePill(season.name(page), null, fonts, look, opens = true) { open = true }
        OrbitMenu(open, { open = false }, fonts = fonts, look = look, header = "Seasons", items = seasons.map { s ->
            OrbitMenuItem(if (s.number == 0) "Specials" else s.name, if (s.episodeCount == 1) "1 episode" else "${s.episodeCount} episodes",
                selected = s.number == season.number) { season.choose(s.number) }
        })
    }
}

/** Rows are part of the page's lazy list, so a long daily series composes only the episodes on screen. */
internal fun LazyListScope.episodeRows(
    page: Title, nextUp: NextUp?, season: SeasonState, actions: WatchActions,
    fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame, columns: Int, sources: (Episode) -> Unit,
) {
    val list = season.episodes
    item(key = "title:episodes") {
        Row(Modifier.fillMaxWidth().padding(horizontal = frame.side).padding(top = 18.dp, bottom = 6.dp).testTag("watch:episodes"),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            SeasonChip(page, season, fonts, look)
            if (list != null) Text(if (list.size == 1) "1 episode" else "${list.size} episodes", style = fonts.body, color = look.dim)
        }
    }
    if (list == null) {
        items(3) { WatchSkeleton(look, Modifier.padding(horizontal = frame.side, vertical = 5.dp).fillMaxWidth().height(81.dp), radius = 14.dp) }
        return
    }
    if (list.isEmpty()) {
        item { Text("No episodes listed for this season.", style = fonts.body, color = look.dim,
            modifier = Modifier.padding(horizontal = frame.side).padding(top = 18.dp)) }
        return
    }
    if (EpisodeView.cards) {
        item(key = "cards:${season.number}") {
            val width = if (frame.wide) 260.dp else 226.dp
            val row = rememberLazyListState(list.indexOfFirst { it.key == nextUp?.episode?.key }.coerceAtLeast(0))
            LazyRow(Modifier.padding(top = 12.dp), state = row, contentPadding = PaddingValues(horizontal = frame.side),
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                itemsIndexed(list, key = { _, e -> e.key.value }) { _, e ->
                    val released = e.isReleased(season.today)
                    val progress = season.progress[e.key]
                    val seen = progress?.completed == true
                    Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        EpisodeCard(e, progress, e.key == nextUp?.episode?.key, seen, released, width, fonts, look,
                            onMark = { season.mark(listOf(e), !seen) }) { actions.playEpisode(page, e) }
                        if (released) EpisodeSources(e, false, fonts, look) { sources(e) }
                    }
                }
            }
        }
        return
    }
    items((list.size + columns - 1) / columns, key = { "episode:${list[it * columns].key.value}" }) { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = frame.side).padding(top = if (frame.wide) 12.dp else 8.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            repeat(columns) { column ->
                val e = list.getOrNull(row * columns + column)
                if (e == null) Spacer(Modifier.weight(1f)) else {
                    val progress = season.progress[e.key] ?: nextUp?.takeIf { it.episode.key == e.key }?.progress
                    EpisodeRow(e, progress, e.key == nextUp?.episode?.key && nextUp.resume, e.isReleased(season.today),
                        fonts, look, Modifier.weight(1f), play = { actions.playEpisode(page, e) }, sources = { sources(e) },
                        mark = { season.mark(listOf(e), progress?.completed != true) })
                }
            }
        }
    }
}

@Composable
private fun EpisodeSources(e: Episode, compact: Boolean, fonts: OrbitFonts, look: OrbitLook, onClick: () -> Unit) {
    SourcePill(if (compact) null else "Sources", Icons.Outlined.Layers, fonts, look,
        Modifier.testTag("watch:choose-source:${e.key.value}"), label = "Choose source for ${e.name}", onClick = onClick)
}

@Composable
private fun EpisodeRow(
    e: Episode, progress: WatchProgress?, continuing: Boolean, released: Boolean, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier,
    play: () -> Unit, sources: () -> Unit, mark: () -> Unit,
) {
    val watched = progress?.completed == true
    val shape = RoundedCornerShape(17.dp)
    val press = remember { MutableInteractionSource() }
    var menu by remember(e.key) { mutableStateOf(false) }
    BoxWithConstraints(modifier.background(if (continuing) look.accent.copy(alpha = 0.13f) else look.row, shape)
        .then(if (continuing) Modifier.border(1.dp, look.accent.copy(alpha = 0.55f), shape) else Modifier)) {
        val compact = maxWidth < 455.dp
        val imageWidth = when { compact -> 94.dp; maxWidth < 540.dp -> 122.dp; else -> 152.dp }
        Row(Modifier.fillMaxWidth().padding(end = 9.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.weight(1f).cosmoFocusRing(press, 17.dp).clip(shape)
                .combinedClickable(interactionSource = press, indication = LocalIndication.current, enabled = released,
                    role = Role.Button, onClickLabel = "Play episode ${e.number}", onLongClickLabel = "More for episode ${e.number}",
                    onLongClick = { menu = true }, onClick = play)
                .padding(start = 10.dp, top = 10.dp, bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 11.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(imageWidth).aspectRatio(if (compact) 1.57f else 16f / 9f).clip(RoundedCornerShape(11.dp))) {
                    WatchPicture(e.stillUrl, e.key.value, Modifier.fillMaxSize(), radius = 11.dp)
                    if (released) Box(Modifier.align(Alignment.Center).size(22.dp).background(if (watched) Color.White else Color.Black.copy(alpha = 0.4f), CircleShape),
                        contentAlignment = Alignment.Center) {
                        Icon(if (watched) CosmoIcons.Check else CosmoIcons.Play, null, tint = if (watched) Color.Black else Color.White, modifier = Modifier.size(16.dp))
                    }
                    progress?.fraction?.takeIf { it > 0 && !watched }?.let {
                        WatchProgressLine(it, ON_ART, Modifier.align(Alignment.BottomCenter).padding(horizontal = 7.dp, vertical = 6.dp))
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (continuing) Text("Continue watching", style = fonts.label, color = look.accent)
                    Text("${e.number}. ${e.name}", style = fonts.title, color = if (released) look.ink else look.dim,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val line = episodeLine(e, progress, watched, released)
                    if (line.isNotBlank()) Text(line, style = fonts.body, color = look.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (released) EpisodeSources(e, compact, fonts, look, sources)
        }
        if (menu) OrbitMenu(true, { menu = false }, fonts = fonts, look = look, header = "Episode ${e.number}", items = listOf(
            OrbitMenuItem(if (watched) "Mark as not watched" else "Mark as watched", e.overview, if (watched) CosmoIcons.Close else CosmoIcons.Check, onClick = mark),
        ))
    }
}

private fun episodeLine(e: Episode, progress: WatchProgress?, watched: Boolean, released: Boolean): String {
    if (!released) return "Airs ${e.localAirDate}"
    val remaining = progress?.takeIf { !watched && it.fraction > 0f }?.let { leftText(it.remainingMs) }
    return listOfNotNull("Watched".takeIf { watched }, remaining ?: runtimeText(e.runtimeMin),
        e.rating?.let { "★ %.1f".format(it) }, e.kind?.label).joinToString(" · ")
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
