package com.cosmotune.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.ui.components.contextClick
import com.cosmotune.music.ui.components.longPressMenuClickable
import com.cosmotune.ui.orbit.Disc
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitPageSection
import com.cosmotune.ui.orbit.OrbitPlayButton
import com.cosmotune.ui.orbit.OrbitPortraitRow
import com.cosmotune.ui.orbit.OrbitRankedRow
import com.cosmotune.ui.orbit.OrbitRecordRow
import com.cosmotune.ui.orbit.OrbitSpace
import com.cosmotune.ui.orbit.coverFill

/**
 * What the charts and the languages of Explore are drawn from: the [shelves] the app's own discovery has found for the region and the
 * language (Home's, read again here), the song that is loaded, and what a tap does. A song row plays its shelf from that song
 * ([onPlay]); anything else opens ([onOpen]).
 */
@Immutable
class ExploreShelves(
    val shelves: List<HomeShelf>,
    val currentSong: Song?,
    val isPlaying: Boolean,
    val onPlay: (songs: List<Song>, index: Int, from: String) -> Unit,
    val onOpen: (ShelfItem, from: String) -> Unit,
    val onLongPress: ((ShelfItem) -> Unit)? = null,
) {
    val charts: List<HomeShelf> = shelves.filter { it.sourceId?.startsWith("discovery:charts:") == true && it.items.isNotEmpty() }
    val languages: List<HomeShelf> = shelves.filter { it.sourceId?.startsWith("discovery:language:") == true && it.items.isNotEmpty() }

    /** The place the charts are for, as its shelves name it ("India charts · Top songs"). */
    val place: String? = charts.firstOrNull()?.title?.substringBefore(" charts", "")?.takeIf { it.isNotBlank() }
}

/** Provided by each app round its Explore page; none means Explore is its mixes, moods and genres alone. */
val LocalExploreShelves = staticCompositionLocalOf<ExploreShelves?> { null }

/** Explore's own pages, as chips under its heading. */
internal enum class ExploreTab(val label: String) { FOR_YOU("For you"), CHARTS("Charts"), MOODS("Moods"), LANGUAGES("Languages") }

/** The chips that lead somewhere: Charts and Languages only once there are any. */
internal fun exploreTabs(shelves: ExploreShelves?): List<ExploreTab> = listOfNotNull(
    ExploreTab.FOR_YOU, ExploreTab.CHARTS.takeIf { shelves != null && shelves.charts.isNotEmpty() }, ExploreTab.MOODS,
    ExploreTab.LANGUAGES.takeIf { shelves != null && shelves.languages.isNotEmpty() },
)

/** A shelf's songs, in its order, when it is a list of songs. */
internal fun HomeShelf.chartSongs(): List<Song> = items.mapNotNull { it.song }

/** How many rows of a chart the first page shows before its "Show all", and at most in full. */
private const val CHART_PREVIEW = 6
private const val CHART_FULL = 50

/** A chart's title without the place, which the heading has already said: "Top songs". */
private fun chartTitle(shelf: HomeShelf): String = shelf.title.substringAfter(" charts · ", shelf.title)

/**
 * [shelf] as Explore draws it: songs as a chart (the first one on its own card, the rest as numbered rows in [columns]), people as
 * portraits, anything else as covers. [onAll] puts "Show all" beside the title and keeps a chart short.
 */
internal fun LazyListScope.exploreShelf(
    key: String, shelf: HomeShelf, from: ExploreShelves, columns: Int, side: Dp, fonts: OrbitFonts, look: OrbitLook, ranked: Boolean = true, onAll: (() -> Unit)? = null,
) {
    val songs = shelf.chartSongs()
    item(key = "$key:title") {
        OrbitPageSection(
            chartTitle(shelf), Modifier.padding(start = side + 4.dp, end = side).padding(top = OrbitSpace.section, bottom = OrbitSpace.sectionToContent),
            subtitle = shelf.subtitle.orEmpty(), action = "Show all".takeIf { onAll != null }, onAction = onAll,
        )
    }
    if (songs.isEmpty()) {
        item(key = "$key:row") {
            if (shelf.items.all { it.browseId?.startsWith("UC") == true }) OrbitPortraitRow(shelf.items, fonts, look, side, { from.onOpen(it, shelf.title) }, from.onLongPress)
            else OrbitRecordRow(shelf.items, fonts, look, side, { from.onOpen(it, shelf.title) }, from.onLongPress)
        }
        return
    }
    if (ranked) item(key = "$key:first") {
        val item = shelf.items.first { it.song != null }
        NumberOne(songs.first(), from.currentSong?.videoId == songs.first().videoId && from.isPlaying, fonts, look, { from.onPlay(songs, 0, shelf.title) }, from.onLongPress?.let { { it(item) } },
            Modifier.padding(horizontal = side).padding(bottom = 8.dp))
    }
    val start = if (ranked) 1 else 0
    val rest = songs.drop(start).take(if (onAll != null) (CHART_PREVIEW - start) * columns else CHART_FULL)
    rest.chunked(columns).forEachIndexed { line, row ->
        item(key = "$key:line:$line", contentType = "chart-line") {
            Row(Modifier.padding(horizontal = side), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                for (slot in 0 until columns) {
                    val song = row.getOrNull(slot)
                    if (song == null) { Spacer(Modifier.weight(1f)); continue }
                    val index = start + line * columns + slot
                    val now = from.currentSong?.videoId == song.videoId
                    val held = shelf.items.firstOrNull { it.song?.videoId == song.videoId }?.let { item -> from.onLongPress?.let { { it(item) } } }
                    if (ranked) OrbitRankedRow(
                        index + 1, song.title, song.artist, song.thumbnailUrl, fonts, look, { from.onPlay(songs, index, shelf.title) }, Modifier.weight(1f),
                        now = now, playing = now && from.isPlaying, onLongClick = held,
                    ) else com.cosmotune.ui.orbit.OrbitSongRow(
                        song.title, song.artist, song.thumbnailUrl, fonts, look, { from.onPlay(songs, index, shelf.title) }, Modifier.weight(1f),
                        now = now, playing = now && from.isPlaying, onLongClick = held,
                    )
                }
            }
        }
    }
}

/** The song at the top of a chart: a card in its cover's colour, its place as a big narrow number, and play cut into its disc. */
@Composable
private fun NumberOne(song: Song, playing: Boolean, fonts: OrbitFonts, look: OrbitLook, onPlay: () -> Unit, onLongClick: (() -> Unit)?, modifier: Modifier) {
    val (fill, ink) = coverFill(song.thumbnailUrl, song.title)
    Box(
        modifier.fillMaxWidth().height(124.dp).clip(RoundedCornerShape(26.dp))
            .background(Brush.horizontalGradient(listOf(fill, Color.Black.copy(alpha = 0.22f).compositeOver(fill))))
            .drawBehind {
                val at = Offset(size.width - 76.dp.toPx(), size.height / 2)
                for (r in listOf(76.dp, 112.dp, 156.dp)) drawCircle(ink.copy(alpha = 0.14f), r.toPx(), at, style = Stroke(1.dp.toPx()))
            }
            .longPressMenuClickable(onClick = onPlay, onLongClick = onLongClick).contextClick(onLongClick)
            .semantics(mergeDescendants = true) { contentDescription = "Number 1, ${song.title}, ${song.artist}" }.testTag("explore:number-one"),
    ) {
        Column(Modifier.align(Alignment.CenterStart).fillMaxHeight().padding(start = 18.dp, end = 150.dp, top = 12.dp, bottom = 14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text("1", style = fonts.number.copy(fontSize = 46.sp, lineHeight = 46.sp), color = ink)
            Column {
                Text(song.title, style = fonts.title, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist, style = fonts.body, color = ink.copy(alpha = 0.86f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(Modifier.align(Alignment.CenterEnd).padding(end = 18.dp).size(100.dp)) {
            Disc(song.thumbnailUrl, 96.dp)
            Box(Modifier.align(Alignment.BottomEnd).size(50.dp).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
                OrbitPlayButton(playing, onPlay, look, size = 42.dp, touch = 48.dp)
            }
        }
    }
}
