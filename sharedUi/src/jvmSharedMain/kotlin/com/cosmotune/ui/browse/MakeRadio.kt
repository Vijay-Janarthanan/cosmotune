package com.cosmotune.ui.browse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.cosmotune.music.data.YtMusicRepository
import com.cosmotune.music.data.model.BrowseType
import com.cosmotune.music.data.model.SearchFilter
import com.cosmotune.music.data.model.SearchResult
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.radio.RadioBuilder
import com.cosmotune.music.data.radio.RadioPick
import com.cosmotune.music.data.radio.SavedRadios
import com.cosmotune.music.ui.player.PlayerBackHandler
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.components.CosmoSlider
import com.cosmotune.ui.orbit.OrbitBusyRing
import com.cosmotune.ui.orbit.OrbitChip
import com.cosmotune.ui.orbit.OrbitChipRow
import com.cosmotune.ui.orbit.OrbitErrorText
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitPageHeading
import com.cosmotune.ui.orbit.OrbitPillButton
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.OrbitSearchPill
import com.cosmotune.ui.orbit.OrbitSongRow
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The genres the page offers; a radio from one asks YouTube Music for its songs. */
internal val RADIO_GENRES = listOf(
    "Pop", "Rock", "Hip hop", "R&B", "Dance", "Electronic", "Indie", "Jazz", "Classical", "Folk", "Country", "Soul",
    "Lo-fi", "Metal", "Reggae", "Latin", "K-pop", "Bollywood", "Tamil", "Punjabi",
)

/** What a search for a pick found: songs and artists, in the order YouTube Music gives them. */
private data class PickResult(val pick: RadioPick)

/**
 * "Make a radio" (SimpMusic 2.7.0's idea): pick artists, songs and genres, say how varied the radio should be, and Start fills the
 * queue; the same picks can be kept as a station that Radio lists. The page stands in Explore's place and Back returns to it.
 *
 * [onStart] gets the queue and the radio's name. [initial] opens the page on a kept radio's picks.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MakeRadioPage(
    onBack: () -> Unit,
    onStart: (songs: List<Song>, name: String) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    initial: List<RadioPick> = emptyList(),
    initialVariety: Float = 0.4f,
) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val scope = rememberCoroutineScope()
    val picks: SnapshotStateList<RadioPick> = remember { mutableStateListOf<RadioPick>().also { it.addAll(initial) } }
    var variety by remember { mutableStateOf(initialVariety) }
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<PickResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var building by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val kept by SavedRadios.radios.collectAsState()
    val keys = picks.map { it.key }.toSet()
    val isKept = keys.isNotEmpty() && kept.any { radio -> radio.picks.map { it.key }.toSet() == keys }
    val focus = remember { FocusRequester() }

    PlayerBackHandler(enabled = true, onBack = onBack)

    // The search runs as the words are typed, after a short pause.
    LaunchedEffect(query) {
        val text = query.trim()
        if (text.length < 2) { found = emptyList(); searching = false; return@LaunchedEffect }
        searching = true
        delay(350)
        found = try {
            YtMusicRepository.search(text, SearchFilter.ALL).getOrNull().orEmpty().mapNotNull { result ->
                when (result) {
                    is SearchResult.TopTrack -> songPick(result.song)
                    is SearchResult.Track -> songPick(result.song)
                    is SearchResult.Browse ->
                        if (result.item.type == BrowseType.ARTIST) PickResult(RadioPick(RadioPick.Kind.ARTIST, result.item.title, result.item.subtitle, result.item.browseId, result.item.thumbnailUrl)) else null
                }
            }.take(8)
        } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { emptyList() }
        searching = false
    }

    fun add(pick: RadioPick) {
        problem = null
        if (picks.none { it.key == pick.key } && picks.size < RadioBuilder.MAX_PICKS) picks += pick
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val side = if (maxWidth >= 840.dp) 28.dp else 16.dp
        LazyColumn(Modifier.fillMaxSize().testTag("music:radio:make"), contentPadding = contentPadding) {
            item(key = "make:heading") {
                OrbitPageHeading(
                    "Make a radio", "RADIO", fonts, look, Modifier.padding(horizontal = side + 4.dp).padding(top = 8.dp),
                    trailing = { OrbitRoundButton(CosmoIcons.ArrowLeft, "Back", look.ink, onBack, Modifier.testTag("music:radio:make:back")) },
                )
            }
            item(key = "make:picks") {
                Column(Modifier.padding(horizontal = side + 4.dp).padding(top = 16.dp)) {
                    OrbitLabel("YOUR PICKS", fonts, look.dim)
                    Spacer(Modifier.height(8.dp))
                    if (picks.isEmpty()) {
                        Text("Pick an artist, a song or a genre to start.", style = fonts.body, color = look.dim)
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            picks.toList().forEach { pick ->
                                OrbitChip(pick.title, fonts, look, onClick = { picks.removeAll { it.key == pick.key }; problem = null }, selected = true, leading = null,
                                    trailing = { Icon(CosmoIcons.Close, "Remove ${pick.title}", Modifier.padding(start = 6.dp).size(16.dp), tint = look.ground) })
                            }
                        }
                    }
                }
            }
            item(key = "make:search") {
                OrbitSearchPill(
                    query, { query = it }, onSubmit = {}, placeholder = "Search artists and songs", fonts = fonts, look = look,
                    focusRequester = focus, modifier = Modifier.padding(horizontal = side).padding(top = 16.dp),
                )
            }
            if (searching && found.isEmpty()) item(key = "make:searching") {
                Text("Searching…", style = fonts.body, color = look.dim, modifier = Modifier.padding(horizontal = side + 4.dp).padding(top = 12.dp))
            } else if (query.trim().length >= 2 && found.isEmpty()) item(key = "make:none") {
                Text("Nothing found for that.", style = fonts.body, color = look.dim, modifier = Modifier.padding(horizontal = side + 4.dp).padding(top = 12.dp))
            }
            items(found, key = { "make:found:" + it.pick.key }) { result ->
                val pick = result.pick
                val chosen = picks.any { it.key == pick.key }
                OrbitSongRow(
                    pick.title, (if (pick.kind == RadioPick.Kind.ARTIST) "Artist" else pick.subtitle), pick.thumbnailUrl, fonts, look,
                    onClick = { if (!chosen) add(pick) }, modifier = Modifier.padding(horizontal = side),
                    trailing = {
                        OrbitRoundButton(
                            if (chosen) CosmoIcons.Check else CosmoIcons.Plus, if (chosen) "Added" else "Add ${pick.title} to the radio", look.dim,
                            onClick = { if (!chosen) add(pick) }, size = 40.dp, enabled = !chosen,
                        )
                    },
                )
            }
            item(key = "make:genres") {
                Column(Modifier.padding(top = 20.dp)) {
                    OrbitLabel("GENRES", fonts, look.dim, Modifier.padding(horizontal = side + 4.dp))
                    Spacer(Modifier.height(8.dp))
                    OrbitChipRow(side) {
                        RADIO_GENRES.forEach { genre ->
                            val pick = RadioPick(RadioPick.Kind.GENRE, genre)
                            val on = picks.any { it.key == pick.key }
                            OrbitChip(genre, fonts, look, onClick = { if (on) picks.removeAll { it.key == pick.key } else add(pick) }, selected = on, leading = null)
                        }
                    }
                }
            }
            item(key = "make:variety") {
                Column(Modifier.padding(horizontal = side + 4.dp).padding(top = 20.dp)) {
                    OrbitLabel("VARIETY", fonts, look.dim)
                    Spacer(Modifier.height(8.dp))
                    CosmoSlider(value = variety, onValueChange = { variety = it }, compact = true, contentDescription = "Variety")
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Close to your picks", style = fonts.body, color = look.dim)
                        Text("Roam further", style = fonts.body, color = look.dim)
                    }
                }
            }
            item(key = "make:actions") {
                Column(Modifier.padding(horizontal = side + 4.dp).padding(top = 24.dp, bottom = 32.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                        OrbitPillButton(
                            if (building) "Starting…" else "Start radio",
                            onClick = {
                                problem = null
                                building = true
                                scope.launch {
                                    val songs = try { RadioBuilder.build(picks.toList(), variety) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { emptyList() }
                                    building = false
                                    if (songs.isEmpty()) problem = "Could not find songs for these picks. Try other picks, or check your connection."
                                    else onStart(songs, RadioBuilder.name(picks.toList()))
                                }
                            },
                            fonts, look, Modifier.testTag("music:radio:make:start"), primary = true, enabled = picks.isNotEmpty() && !building, icon = CosmoIcons.Radio,
                        )
                        if (building) OrbitBusyRing()
                        OrbitPillButton(
                            if (isKept) "Saved" else "Save as a station",
                            onClick = { if (!isKept) SavedRadios.save(picks.toList(), variety) },
                            fonts, look, Modifier.testTag("music:radio:make:save"), enabled = picks.isNotEmpty() && !isKept,
                            icon = if (isKept) CosmoIcons.HeartFill else CosmoIcons.Heart,
                        )
                    }
                    problem?.let { OrbitErrorText(it, Modifier.padding(top = 12.dp)) }
                }
            }
        }
    }
}

private fun songPick(song: Song) = PickResult(RadioPick(RadioPick.Kind.SONG, song.title, song.artist, song.videoId, song.thumbnailUrl, song))
