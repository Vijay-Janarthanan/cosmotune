package com.cosmotune.ui.search

import com.cosmotune.ui.orbit.OrbitSelectChip
import com.cosmotune.ui.orbit.OrbitChipRow
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cosmotune.music.data.model.MoodGenre
import com.cosmotune.music.data.model.MoodGenreSection
import com.cosmotune.music.data.model.UiState
import com.cosmotune.music.sharedui.resources.Res
import com.cosmotune.music.sharedui.resources.search_empty
import com.cosmotune.music.ui.components.MessageState
import com.cosmotune.music.ui.components.PullToRefresh
import com.cosmotune.ui.orbit.OrbitPageHeading
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import org.jetbrains.compose.resources.stringResource

/**
 * The Explore page: the heading and its chips (For you, Charts, Moods, Languages: [ExploreTab]), then what the chosen one holds. For you
 * has the listener's mixes, the place's chart and the moods and genres as colour tiles with a disc peeking out of the corner (the
 * same tiles as Search's idle page); Charts and Languages come from the app's own discovery ([LocalExploreShelves]). It is Music's second tab on the phone and the Explore destination on the desktop; a mood
 * page returns to it.
 *
 * It takes [ExploreSwitch]'s parameters. A tap on a mood or genre calls [onCategoryClick]; pulling down calls [onRefresh] through
 * the same [PullToRefresh] the old page used. [showTitle] is not read: an Orbit page carries its heading on the phone and the
 * desktop alike, as Home and the Library do.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CosmoBrowsePage(
    state: UiState<List<MoodGenreSection>>,
    listState: LazyListState,
    onCategoryClick: (MoodGenre) -> Unit,
    onRetry: () -> Unit,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    pullState: PullToRefreshState,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
) {
    // Rows under the heading, before the moods and genres: Music's Radio, which each app provides around its Explore page.
    val radio = com.cosmotune.ui.browse.LocalExploreRadio.current
    val found = LocalExploreShelves.current
    val tabs = exploreTabs(found)
    var chosen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(ExploreTab.FOR_YOU) }
    val tab = chosen.takeIf { it in tabs } ?: ExploreTab.FOR_YOU
    val lists = rememberBrowseLists(state)
    val fonts = orbitFonts()
    val look = orbitLook()
    PullToRefresh(
        refreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        modifier = modifier,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val side = if (maxWidth.value >= WIDE_SEARCH_DP) 28.dp else 16.dp
            val columns = tileColumns(maxWidth.value, side.value)
            val chartColumns = when { maxWidth >= 1000.dp -> 3; maxWidth >= 660.dp -> 2; else -> 1 }
            LazyColumn(
                state = listState,
                contentPadding = contentPadding,
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "browse:title") {
                    OrbitPageHeading(
                        title = "Explore",
                        label = found?.place?.let { "Popular in ${placeInASentence(it)}" } ?: "Moods and genres",
                        fonts = fonts,
                        look = look,
                        modifier = Modifier.padding(start = side + 6.dp, end = side, top = 18.dp),
                    )
                }
                if (tabs.size > 2) item(key = "browse:tabs") {
                    OrbitChipRow(side, Modifier.padding(top = 14.dp).selectableGroup()) {
                        for (one in tabs) OrbitSelectChip(one.label, one == tab, fonts, look, { chosen = one }, Modifier.testTag("explore:tab:${one.name.lowercase()}"))
                    }
                }
                if (found != null && tab == ExploreTab.CHARTS) found.charts.forEachIndexed { i, shelf -> exploreShelf("charts:$i", shelf, found, chartColumns, side, fonts, look) }
                if (found != null && tab == ExploreTab.LANGUAGES) found.languages.forEachIndexed { i, shelf -> exploreShelf("languages:$i", shelf, found, chartColumns, side, fonts, look, ranked = false) }
                if (tab == ExploreTab.FOR_YOU) {
                    radio?.invoke(this, side)
                    // The chart of songs leads; a place with none shows its first chart as it is.
                    val chart = found?.charts?.let { charts -> charts.firstOrNull { it.chartSongs().size > 1 } ?: charts.firstOrNull() }
                    if (found != null && chart != null) exploreShelf("chart", chart, found, chartColumns, side, fonts, look, onAll = { chosen = ExploreTab.CHARTS })
                }
                if (tab == ExploreTab.FOR_YOU || tab == ExploreTab.MOODS) {
                    val shown = browseTiles(state = state, lists = lists, onOpen = onCategoryClick, onRetry = onRetry, columns = columns, side = side, fonts = fonts, look = look, together = false)
                    // A page that loaded and has no moods and no genres still says something, as the idle page does.
                    if (!shown) item(key = "browse:empty") { MessageState(stringResource(Res.string.search_empty)) }
                }
                item(key = "browse:end") { Spacer(Modifier.height(32.dp)) }
            }
        }
    }
}

/** A country as a sentence says it: "the United States", "the Netherlands", but "India". */
internal fun placeInASentence(name: String): String =
    if (name.startsWith("United ") || name in setOf("Netherlands", "Philippines", "Czech Republic", "Dominican Republic")) "the $name" else name
