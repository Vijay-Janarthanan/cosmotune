/*
 * Source: FORK.md companion source record TV-0029
 * Adaptations recorded in tv/UPSTREAM_IMPORT.json; authors credited in NOTICE.md.
 */
package com.cosmotune.music.ui.tv.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.session.MediaController
import com.cosmotune.music.data.model.BrowseType
import com.cosmotune.music.data.model.MoodGenre
import com.cosmotune.music.data.model.MoodGenreSection
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.UiState
import com.cosmotune.music.data.listentogether.ListenTogether
import com.cosmotune.music.data.recommendations.DiscoveryPreferences
import com.cosmotune.music.data.recommendations.DiscoveryLead
import com.cosmotune.music.data.recommendations.DiscoveryRegion
import com.cosmotune.music.data.recommendations.MusicCandidateService
import com.cosmotune.music.data.spotify.LocalPlaylistStore
import com.cosmotune.music.playback.PlayerState
import com.cosmotune.music.playback.QueueCoordinator
import com.cosmotune.music.playback.playSongs
import com.cosmotune.music.ui.MainViewModel
import com.cosmotune.music.ui.tv.components.MOOD_CARD_ASPECT
import com.cosmotune.music.ui.tv.components.TvChromeScrollEffect
import com.cosmotune.music.ui.tv.components.TvErrorState
import com.cosmotune.music.ui.tv.components.TvMoodCard
import com.cosmotune.music.ui.tv.components.TvButton
import com.cosmotune.music.ui.tv.components.TvDialog
import com.cosmotune.music.ui.tv.components.TvListRow
import com.cosmotune.music.ui.tv.components.TvSongRow
import com.cosmotune.music.ui.tv.components.tvInitialFocus
import com.cosmotune.music.ui.tv.dialogs.TvSongMenu
import com.cosmotune.music.ui.tv.theme.TvDimensions
import com.cosmotune.music.ui.tv.theme.TvGlass
import com.cosmotune.music.ui.tv.theme.TvType
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.home.HomeMusicQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Explore, laid out as the phone's: every mood and genre in one grid (the
 * server's sections only decide the order), each a colour-striped duotone
 * sleeve. Choosing one opens its playlists as shelves; Back returns to the grid.
 */
@Composable
fun TvExploreScreen(
    viewModel: MainViewModel,
    mediaController: MediaController?,
    playerState: PlayerState,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    onNavigateToNowPlaying: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selected by viewModel.selectedMoodGenre.collectAsState()
    val mood = selected
    // The mood last opened, so Back from its page puts focus back on its card rather than on the chips at the top.
    var opened by rememberSaveable { mutableStateOf<String?>(null) }
    val gridState = rememberLazyGridState()
    if (mood == null) {
        val explore by viewModel.explore.collectAsState()
        val party by ListenTogether.state.collectAsState()
        TvMoodGrid(
            state = explore,
            gridState = gridState,
            queue = HomeMusicQueue.from(playerState.queue, playerState.queueIndex, party.inParty) { index ->
                if (!party.controlsLocked) mediaController?.let { QueueCoordinator.jumpToQueueItem(it, index, playerState.queue) }
                onNavigateToNowPlaying()
            },
            onDiscoveryChanged = { viewModel.loadHome() },
            onCategory = { opened = it.key(); viewModel.openMoodGenre(it) },
            onRetry = { viewModel.loadExplore() },
            returnTo = opened,
            modifier = modifier,
        )
    } else {
        BackHandler { viewModel.closeMoodGenre() }
        TvMoodPage(
            mood = mood,
            viewModel = viewModel,
            mediaController = mediaController,
            onNavigateToDetail = onNavigateToDetail,
            onNavigateToNowPlaying = onNavigateToNowPlaying,
            modifier = modifier,
        )
    }
}

@Composable
private fun TvMoodGrid(
    state: UiState<List<MoodGenreSection>>,
    gridState: LazyGridState,
    queue: HomeMusicQueue?,
    onDiscoveryChanged: () -> Unit,
    onCategory: (MoodGenre) -> Unit,
    onRetry: () -> Unit,
    returnTo: String?,
    modifier: Modifier = Modifier,
) {
    TvChromeScrollEffect(gridState)
    val returnFocus = remember { FocusRequester() }
    LaunchedEffect(returnTo, state is UiState.Success) {
        if (returnTo != null && state is UiState.Success) {
            delay(120)
            runCatching { returnFocus.requestFocus() }
        }
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(MOOD_MIN_WIDTH),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = TvDimensions.SafeMarginHorizontal,
            end = TvDimensions.SafeMarginHorizontal,
            top = TvDimensions.ContentTop + 3.dp,
            bottom = 38.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(MOOD_SPACING),
        verticalArrangement = Arrangement.spacedBy(MOOD_SPACING),
    ) {
        item(key = "music:discovery", span = { GridItemSpan(maxLineSpan) }) {
            TvMusicDiscovery(queue, onDiscoveryChanged)
        }
        when (state) {
            UiState.Loading -> items(16) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(MOOD_CARD_ASPECT)
                        .clip(RoundedCornerShape(13.dp))
                        .background(TvGlass.Row),
                )
            }
            is UiState.Error -> item(span = { GridItemSpan(maxLineSpan) }) {
                TvErrorState(message = state.message, onRetry = onRetry, modifier = Modifier.padding(top = 48.dp))
            }
            is UiState.Success -> {
                val moods = state.data.flatMap(MoodGenreSection::items).distinctBy { it.browseId to it.params }
                items(moods, key = { it.key() }) { item ->
                    TvMoodCard(
                        item = item,
                        onClick = { onCategory(item) },
                        modifier = if (item.key() == returnTo) Modifier.focusRequester(returnFocus) else Modifier,
                    )
                }
            }
        }
    }
}

@Composable
internal fun TvMusicDiscovery(queue: HomeMusicQueue?, onDiscoveryChanged: () -> Unit) {
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var playlist by remember { mutableStateOf(false) }
    val region by DiscoveryPreferences.state.collectAsState()
    val undo by DiscoveryPreferences.undoable.collectAsState()
    val scope = rememberCoroutineScope()
    fun save(next: DiscoveryRegion, restore: com.cosmotune.music.data.recommendations.DiscoveryChange? = null) {
        if (saving || next == region) return
        val refresh = next.country != region.country || next.musicLanguage != region.musicLanguage
        saving = true
        failed = false
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (restore == null) DiscoveryPreferences.save(next) else DiscoveryPreferences.undo(restore)
                }
                if (refresh) onDiscoveryChanged()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true }
            finally { saving = false }
        }
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MOOD_SPACING)) {
            TvMusicChoice("Show first", region.lead.name, region.lead.label, DiscoveryLead.entries.map { it.name to it.label },
                Modifier.weight(1f).testTag("home:lead")) { save(region.copy(lead = DiscoveryLead.valueOf(it))) }
            TvMusicChoice("Region", region.country, region.countryLabel, DiscoveryPreferences.countries,
                Modifier.weight(1f).testTag("home:country")) { save(region.copy(country = it)) }
            TvMusicChoice("Language", region.musicLanguage, region.languageLabel, DiscoveryPreferences.languages,
                Modifier.weight(1f).testTag("home:language")) { save(region.copy(musicLanguage = it)) }
            TvButton("Make playlist", { playlist = true }, Modifier.weight(1f).testTag("home:make-playlist"), icon = CosmoIcons.Plus)
        }
        if (failed) Text("Could not save discovery preferences. Try again.", style = TvType.Body, color = TvGlass.Destructive)
        if (queue != null || undo != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (queue != null) "Up next" else undo?.label.orEmpty(), style = TvType.Section,
                color = TvGlass.TextPrimary, modifier = Modifier.weight(1f))
            undo?.let { change ->
                TvButton("Undo", { save(change.previous.copy(lead = region.lead), change) },
                    Modifier.semantics { contentDescription = "${change.label}, Undo" }.testTag("home:undo"), enabled = !saving)
            }
        }
        if (queue != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(MOOD_SPACING)) {
            queue.upcoming.take(2).forEachIndexed { index, song ->
                TvSongRow(song, onClick = { queue.jump(index) }, modifier = Modifier.weight(1f), queueOrigin = queue.origin(song))
            }
        }
    }
    if (playlist) com.cosmotune.ui.theme.CosmoLookTheme(dark = true, legacy = { it() }) {
        val context = MusicCandidateService.context()
        com.cosmotune.ui.home.PersonalPlaylistDialog(context.library + context.history, context.history.firstOrNull(), { playlist = false }) { name, songs ->
            withContext(Dispatchers.IO) { LocalPlaylistStore.savePlaylist(name, songs) }
            Unit
        }
    }
}

@Composable
private fun TvMusicChoice(title: String, value: String, fallback: String, choices: List<Pair<String, String>>, modifier: Modifier, select: (String) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    val current = choices.indexOfFirst { it.first == value }
    val label = choices.getOrNull(current)?.second ?: fallback
    TvButton(label, { choosing = true }, modifier.semantics { contentDescription = "$title: $label" }, icon = CosmoIcons.ChevronDown)
    if (choosing) TvDialog(title = title, onDismissRequest = { choosing = false }) {
        Column(
            Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            choices.forEachIndexed { index, (id, name) ->
                TvListRow(
                    title = name, trailingIcon = if (id == value) Icons.Rounded.Check else null,
                    modifier = Modifier.tvInitialFocus(index == current.coerceAtLeast(0)).semantics { selected = id == value },
                    onClick = { choosing = false; select(id) },
                )
            }
        }
    }
}

@Composable
private fun TvMoodPage(
    mood: MoodGenre,
    viewModel: MainViewModel,
    mediaController: MediaController?,
    onNavigateToDetail: (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit,
    onNavigateToNowPlaying: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shelves by viewModel.moodGenreShelves.collectAsState()
    val scope = rememberCoroutineScope()
    var menuSong by remember { mutableStateOf<Song?>(null) }
    // The card that opened the page is gone with the grid: focus goes into the page's shelves once they arrive.
    val pageFocus = remember { FocusRequester() }
    LaunchedEffect(shelves is UiState.Success) {
        if (shelves is UiState.Success) {
            delay(120)
            runCatching { pageFocus.requestFocus() }
        }
    }

    when (val state = shelves) {
        UiState.Loading -> TvShelvesLoading(modifier)
        is UiState.Error -> TvErrorState(
            message = state.message,
            onRetry = { viewModel.openMoodGenre(mood) },
            modifier = modifier,
        )
        is UiState.Success -> TvShelfFeed(
            shelves = state.data,
            onPlaySong = { song ->
                scope.launch { mediaController?.playSongs(listOf(song), 0) }
                onNavigateToNowPlaying()
            },
            onSongMenu = { menuSong = it },
            onNavigateToDetail = onNavigateToDetail,
            header = {
                Text(
                    text = mood.title,
                    style = TvType.LargeTitle,
                    color = TvGlass.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        start = TvDimensions.SafeMarginHorizontal,
                        end = TvDimensions.SafeMarginHorizontal,
                        bottom = 3.dp,
                    ),
                )
            },
            modifier = modifier.focusRequester(pageFocus).focusGroup(),
        )
    }

    menuSong?.let { song ->
        TvSongMenu(
            song = song,
            viewModel = viewModel,
            mediaController = mediaController,
            onNavigateToDetail = onNavigateToDetail,
            onDismiss = { menuSong = null },
        )
    }
}

private fun MoodGenre.key(): String = "$browseId|$params"

/** The phone's own floor for a mood card's width; the grid fits as many columns as that allows. */
private val MOOD_MIN_WIDTH = 176.dp
private val MOOD_SPACING = 14.dp
