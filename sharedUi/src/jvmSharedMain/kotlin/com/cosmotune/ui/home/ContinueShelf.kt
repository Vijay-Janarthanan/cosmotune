package com.cosmotune.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import com.cosmotune.ui.orbit.OrbitCover
import com.cosmotune.ui.orbit.OrbitPageSection
import com.cosmotune.ui.orbit.OrbitSpace
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cosmotune.podio.PodioCarBrowse
import com.cosmotune.podio.PodioItem
import com.cosmotune.podio.PodioLibrary
import com.cosmotune.ui.kit.ModeArt
import com.cosmotune.ui.kit.ModeGlance
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.watch.WatchNav
import com.cosmotune.ui.watch.WatchRoute
import com.cosmotune.ui.watch.WatchTab
import com.cosmotune.watch.WatchRepository
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.TitleType
import java.io.File

class ContinueEntry(
    val title: String,
    /** The mode it belongs to and one thing more, " · " between them. */
    val detail: String,
    val art: String? = null,
    val action: () -> Unit,
)

@Composable
fun watchContinueEntries(repository: WatchRepository, openWatch: () -> Unit): List<ContinueEntry> {
    val unlocked by repository.profileUnlocked.collectAsState()
    val entries by repository.continueWatching.collectAsState()
    if (!unlocked) return emptyList()
    return entries.asSequence().filter { it.episode != null || it.summary.type == TitleType.FILM }.take(2).map { entry ->
        val episode = entry.episode
        val series = entry.summary
        val target = if (episode != null) PlayTarget.EpisodeOf(episode.key, series.ids, series.name,
            episode.season, episode.number, episode.ids, episode.name, series.year) else repository.targetOf(series)
        ContinueEntry(series.name, listOfNotNull("Watch", entry.episodeLabel, "${entry.remainingMin} min left").joinToString(" · "), series.posterUrl) {
            WatchNav.go(WatchTab.HOME)
            WatchNav.open(WatchRoute.Play(target, series, episode = episode))
            openWatch()
        }
    }.toList()
}

@Composable
fun podioContinueEntries(storage: File, playingId: String?, resume: (PodioItem, Long) -> Unit): List<ContinueEntry> {
    val library = remember(storage) { PodioLibrary(storage) }
    val queue = remember(library) { library.queue() }
    val saved by library.state.collectAsState()
    val queued by queue.state.collectAsState()
    return PodioCarBrowse.forYou(saved, queued).asSequence().filter { it.id != playingId }.mapNotNull { item ->
        val position = PodioCarBrowse.resumeAt(saved, item.id, item.durationSeconds * 1000L)
        if (position <= 0) null else ContinueEntry(item.title, "Podio · ${item.author}", item.artwork.takeIf { it.isNotBlank() }) { resume(item, position) }
    }.take(2).toList()
}

/** Watch's card in the mode sheet: the film or episode left half watched last. */
@Composable
fun watchGlance(repository: WatchRepository): ModeGlance? {
    val unlocked by repository.profileUnlocked.collectAsState()
    val entries by repository.continueWatching.collectAsState()
    val entry = entries.firstOrNull().takeIf { unlocked } ?: return null
    val fraction = entry.progress.run { if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else null }
    return ModeGlance("${entry.remainingMin} min left", entry.summary.posterUrl, ModeArt.POSTER, fraction)
}

/** Podio's card in the mode sheet: the episode left half heard last. */
@Composable
fun podioGlance(storage: File): ModeGlance? {
    val library = remember(storage) { PodioLibrary(storage) }
    val queue = remember(library) { library.queue() }
    val saved by library.state.collectAsState()
    val queued by queue.state.collectAsState()
    for (item in PodioCarBrowse.forYou(saved, queued)) {
        val length = item.durationSeconds * 1000L
        val at = PodioCarBrowse.resumeAt(saved, item.id, length)
        if (at > 0) return ModeGlance(item.title, item.artwork.takeIf { it.isNotBlank() }, ModeArt.ROUND, if (length > 0) (at.toFloat() / length).coerceIn(0f, 1f) else null)
    }
    return null
}

/** What was left open in every mode, as small covers: the mode, the title and one line; a tap goes on with it. */
@Composable
internal fun ContinueShelf(entries: List<ContinueEntry>, fonts: OrbitFonts, look: OrbitLook, side: Dp, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        OrbitPageSection("Pick up here", Modifier.padding(horizontal = side + 4.dp).padding(bottom = OrbitSpace.sectionToContent))
        LazyRow(contentPadding = PaddingValues(horizontal = side), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(entries, key = { index, entry -> "$index:${entry.title}" }) { _, entry ->
                Column(Modifier.width(COVER).clip(RoundedCornerShape(18.dp)).clickable(onClickLabel = "Resume", role = Role.Button, onClick = entry.action)) {
                    OrbitCover(entry.art, COVER, look, onPlay = entry.action)
                    Text(entry.detail.substringBefore(" · "), style = fonts.body, color = look.dim, maxLines = 1, modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp))
                    Text(entry.title, style = fonts.title, color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                    val line = entry.detail.substringAfter(" · ", "")
                    if (line.isNotBlank()) Text(line, style = fonts.body, color = look.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 4.dp))
                }
            }
        }
    }
}

private val COVER = 140.dp
