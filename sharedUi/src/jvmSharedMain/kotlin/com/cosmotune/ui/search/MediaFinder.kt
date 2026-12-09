package com.cosmotune.ui.search

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.cosmotune.listening.SavedTranscriptIndex
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.durationMillis
import com.cosmotune.music.data.sources.RecordingFingerprint
import com.cosmotune.podio.PodioItem
import com.cosmotune.podio.PodioLibrary
import com.cosmotune.podio.item
import com.cosmotune.ui.blocks.CosmoSearchField
import com.cosmotune.ui.home.ContinueEntry
import com.cosmotune.ui.modes.LocalModeLinks
import com.cosmotune.ui.orbit.OrbitSelectChip
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.settings.LocalOpenCommonSettings
import com.cosmotune.ui.settings.SettingsCategory
import com.cosmotune.ui.sheets.CosmoAlertDialog
import com.cosmotune.ui.watch.WatchNav
import com.cosmotune.ui.watch.WatchRoute
import com.cosmotune.ui.watch.WatchTab
import com.cosmotune.watch.WatchDownloads
import com.cosmotune.watch.WatchRepository
import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.TitleType
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async

data class TripDownload(val id: String, val title: String, val category: String, val minutes: Int?, val bytes: Long?,
    val enqueue: suspend () -> Boolean)

private enum class FinderPage { LIBRARY, TRIP, RECORDINGS }

@Composable
fun MediaFinder(initialQuery: String, close: () -> Unit, songs: List<Song>, downloads: List<Song>, busyIds: Set<String>,
    playSong: (Song) -> Unit, enqueueAudio: (Song) -> Boolean,
    podcastStorage: File?, openPodcast: (PodioItem, Long) -> Unit,
    watch: WatchRepository?, watchDownloads: WatchDownloads?, openWatch: () -> Unit,
    books: List<ContinueEntry>, mangaDownloads: List<TripDownload> = emptyList(),
    sample: (suspend (Song) -> RecordingFingerprint.Sample?)? = null,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initialQuery) }
    var page by remember { mutableStateOf(FinderPage.LIBRARY) }
    val planning = page == FinderPage.TRIP
    val comparing = page == FinderPage.RECORDINGS
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var markedOnly by remember { mutableStateOf(false) }
    val selected = remember { mutableStateListOf<String>() }
    val comparison = remember { mutableStateListOf<Song>() }
    val transcripts by SavedTranscriptIndex.state.collectAsState()
    val video = LocalModeLinks.current
    val settings = LocalOpenCommonSettings.current
    val library = remember(podcastStorage) { podcastStorage?.let(::PodioLibrary) }
    val podcasts = library?.state?.collectAsState()?.value
    val queue = remember(library) { library?.queue() }?.state?.collectAsState()?.value
    val episodes = remember(podcasts, queue) {
        (listOfNotNull(queue?.current) + queue?.entries.orEmpty() + podcasts?.favouriteEpisodes.orEmpty())
            .map { it.episode.item() }.distinctBy { it.id }
    }
    val unlocked = watch?.profileUnlocked?.collectAsState()?.value == true
    val savedTitles = watch?.myList?.collectAsState()?.value.orEmpty()
    val resumeTitles = watch?.continueWatching?.collectAsState()?.value.orEmpty()
    val favourites = watch?.favouriteChannels?.collectAsState()?.value.orEmpty()
    val savedChannels by produceState(emptyList<Channel>(), watch, unlocked, favourites) {
        value = emptyList()
        if (watch != null && unlocked) {
            value = favourites.take(100).mapNotNull { key ->
                try { watch.channel(key) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
            }
        }
    }
    val watchFiles = watchDownloads?.items?.collectAsState()?.value.orEmpty()
    val have = remember(downloads, busyIds) { downloads.mapTo(busyIds.toMutableSet(), Song::videoId) }
    val terms = remember(query) { query.trim().split(Regex("\\s+")).filter(String::isNotEmpty) }
    fun matches(vararg text: String) = terms.all { term -> text.any { it.contains(term, ignoreCase = true) } }
    fun audioTrip(song: Song, category: String, seconds: Long) = TripDownload(song.videoId, song.title, category,
        seconds.takeIf { it > 0 }?.let { ((it + 59) / 60).toInt() },
        seconds.takeIf { it > 0 }?.times(if (category == "Music") 125_000 else 16_000)) {
        val accepted = enqueueAudio(song)
        if (accepted && song.videoId.startsWith("podio:episode:")) withContext(Dispatchers.IO) {
            library?.update { it.copy(keptOfflineEpisodes = it.keptOfflineEpisodes + song.videoId) }
        }
        accepted
    }
    val trips = if (!planning) emptyList() else buildList {
        songs.asSequence().filter { it.videoId !in have && it.localUri == null && it.localPath == null }
            .distinctBy { it.videoId }.take(300)
            .forEach { add(audioTrip(it, "Music", it.durationMillis() / 1000)) }
        episodes.filter { it.id !in have }.forEach {
            add(audioTrip(it.song(), "Podio", it.durationSeconds))
        }
        if (watch != null && unlocked && watchDownloads != null) {
            resumeTitles.filter { it.episode != null || it.summary.type == TitleType.FILM }.forEach { entry ->
                val title = entry.summary
                val episode = entry.episode
                val target = if (episode != null) PlayTarget.EpisodeOf(episode.key, title.ids, title.name,
                    episode.season, episode.number, episode.ids, episode.name, title.year) else watch.targetOf(title)
                val label = listOfNotNull(title.name, entry.episodeLabel).joinToString(" · ")
                if (watchFiles.none { it.key == target.key && it.status != com.cosmotune.watch.WatchDownload.Status.FAILED }) {
                    val duration = entry.progress.durationMs.takeIf { it > 0 }
                    add(TripDownload("watch:${target.key.value}", label, "Watch", duration?.let { ((it + 59_999L) / 60_000L).toInt() },
                        duration?.times(500)) {
                        val stream = watch.sourcesNow(target).streams.firstOrNull(watchDownloads::canDownload) ?: return@TripDownload false
                        watchDownloads.start(target, title, stream, entry.episodeLabel) != null
                    })
                }
            }
        }
        addAll(mangaDownloads)
    }
    val entries = if (page != FinderPage.LIBRARY) emptyList() else buildList {
        if (!markedOnly) {
            (downloads + songs).asSequence().distinctBy(Song::videoId).filter {
                matches(it.title, it.artist, it.albumName.orEmpty(), if (it.videoId in have) "Download" else "Music")
            }.take(if (terms.isEmpty()) 10 else 100).forEach { song ->
                val category = if (song.videoId in have) "Download" else "Music"
                add(ContinueEntry(song.title, "$category · ${song.artist}") { playSong(song) })
            }
            episodes.filter { matches(it.title, it.author, "Podio") }.take(40).forEach { episode ->
                add(ContinueEntry(episode.title, "Podio · ${episode.author}") { openPodcast(episode, 0) })
            }
            if (unlocked) {
                (savedTitles.map { it.summary } + resumeTitles.map { it.summary }).distinctBy { it.key }
                    .filter { matches(it.name, "Watch") }.take(50).forEach { title ->
                        add(ContinueEntry(title.name, "Watch") { WatchNav.go(WatchTab.HOME); WatchNav.openTitle(title); openWatch() })
                    }
                savedChannels.filter { matches(it.name, "Live TV") }.take(50).forEach { channel ->
                    add(ContinueEntry(channel.name, "Live TV") { WatchNav.go(WatchTab.LIVE); WatchNav.playChannel(channel); openWatch() })
                }
                watchFiles.filter { matches(it.title, "Downloads", "Watch") }.take(50).forEach { file ->
                    add(ContinueEntry(file.title, "Watch · Downloads") {
                        WatchNav.go(WatchTab.DOWNLOADS)
                        val target = file.target
                        if (watchDownloads != null && target != null && file.status == com.cosmotune.watch.WatchDownload.Status.DONE &&
                            watchDownloads.fileOf(file).isFile) WatchNav.open(WatchRoute.Play(target, file.summary, watchDownloads.streamOf(file)))
                        openWatch()
                    })
                }
            }
            addAll(books.filter { matches(it.title, it.detail) })
            if (settings != null) SettingsCategory.pages.forEach { category ->
                val label = category.name.lowercase().replaceFirstChar(Char::uppercase)
                if (matches(label, "Settings")) add(ContinueEntry(label, "Settings") { settings(category) })
            }
        }
        if (terms.isNotEmpty() || markedOnly) transcripts.forEach { doc ->
            val episode = episodes.firstOrNull { it.id == doc.key }
            val videoId = doc.key.removePrefix("video:").takeIf { doc.key != it && video != null }
            if (episode == null && videoId == null) return@forEach
            doc.excerpts.asSequence().filter { matches(it.text, doc.title) && (!markedOnly || it.marked) }.take(30).forEach { line ->
                val seconds = line.positionMs / 1000
                val clock = if (line.positionMs >= 0) " · ${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}" else ""
                add(ContinueEntry(line.text, doc.title + clock) {
                    if (episode != null) openPodcast(episode, line.positionMs.coerceAtLeast(0))
                    else video?.watchMusicVideo(requireNotNull(videoId), doc.title, "", line.positionMs.takeIf { it >= 0 })
                })
            }
        }
    }
    val fonts = orbitFonts()
    val look = orbitLook()
    val pack = trips.filter { it.id in selected }
    val filteredTrips = trips.filter { matches(it.title, it.category) }
    val local = if (comparing) (downloads + songs).asSequence().filter {
        !it.videoId.startsWith("podio:") && (it.localPath != null || it.localUri != null) && matches(it.title, it.artist)
    }.distinctBy(Song::videoId).take(100).toList() else emptyList()
    CosmoAlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = if (planning) "Trip downloads" else if (comparing) "Compare recordings" else "Search everywhere",
        dismissLabel = "Close", dismissEnabled = !busy,
        confirmLabel = if (planning) "Queue downloads" else if (comparing) "Compare audio" else null,
        confirmEnabled = !busy && (if (comparing) comparison.size == 2 else pack.isNotEmpty()),
        onConfirm = {
            busy = true
            scope.launch {
                try {
                    if (comparing && sample != null) {
                        val parts = comparison.toList().map { song ->
                            async {
                                try { sample(song) }
                                catch (cancelled: CancellationException) { throw cancelled }
                                catch (_: Exception) { null }
                            }
                        }
                        val first = parts[0].await()
                        val second = parts[1].await()
                        result = withContext(Dispatchers.Default) { RecordingFingerprint.compare(first, second).label }
                        return@launch
                    }
                    var accepted = 0
                    pack.forEach { item ->
                        val queued = try { item.enqueue() }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { false }
                        if (queued) { accepted++; selected.remove(item.id) }
                    }
                    result = "$accepted of ${pack.size} sent to Downloads."
                } finally { busy = false }
            }
        },
        scroll = false, maxWidth = 590.dp,
    ) {
        com.cosmotune.ui.orbit.OrbitChipRow(0.dp) {
            OrbitSelectChip("Library", page == FinderPage.LIBRARY, fonts, look, { if (!busy) { page = FinderPage.LIBRARY; result = null } })
            OrbitSelectChip("Trip downloads", planning, fonts, look, { if (!busy) { page = FinderPage.TRIP; result = null } })
            if (sample != null) OrbitSelectChip("Compare audio", comparing, fonts, look, { if (!busy) { page = FinderPage.RECORDINGS; result = null } })
            if (page == FinderPage.LIBRARY && transcripts.any { doc -> doc.excerpts.any { it.marked } }) {
                OrbitSelectChip("Saved lines", markedOnly, fonts, look, { markedOnly = !markedOnly; query = "" })
            }
        }
        CosmoSearchField(query, { query = it }, {}, if (planning) "Find items for your trip" else "Search your saved media and settings")
        if (planning) {
            val estimated = pack.sumOf { it.minutes ?: 0 }
            val unknown = pack.count { it.minutes == null }
            val sizeMissing = pack.count { it.bytes == null }
            val megabytes = pack.sumOf { it.bytes ?: 0 } / 1_000_000
            Text(if (pack.isEmpty()) "Choose items to keep offline." else
                "${pack.size} selected · about $estimated min · about $megabytes MB" + (if (unknown > 0) " · $unknown untimed" else "") +
                    (if (sizeMissing > 0) " · $sizeMissing unknown sizes" else ""))
            result?.let { Text(it) }
            if (filteredTrips.isEmpty()) Text("No downloadable items match.")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(filteredTrips) { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(item.id in selected, enabled = !busy, onCheckedChange = { checked ->
                            if (checked) selected.add(item.id) else selected.remove(item.id)
                        })
                        FinderText(item.title, listOfNotNull(item.category, item.minutes?.let { "$it min" }).joinToString(" · "))
                    }
                }
            }
        } else if (comparing) {
            Text("Choose two local audio files. Cosmotune compares a short sample on this device.")
            Text(comparison.joinToString(" · ") { it.title }.ifBlank { "No files selected" })
            result?.let { Text(it) }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(local) { song ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(song in comparison, enabled = !busy && (song in comparison || comparison.size < 2), onCheckedChange = { checked ->
                            if (checked) comparison.add(song) else comparison.remove(song)
                            result = null
                        })
                        FinderText(song.title, song.artist)
                    }
                }
            }
        } else {
            if (entries.isEmpty()) Text("No matches in your saved media or settings.")
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                items(entries) { entry ->
                    androidx.compose.material3.TextButton(onClick = { close(); entry.action() }, modifier = Modifier.fillMaxWidth()) {
                        FinderText(entry.title, entry.detail)
                    }
                }
            }
        }
    }
}

@Composable
private fun FinderText(title: String, detail: String) {
    androidx.compose.foundation.layout.Column(Modifier.fillMaxWidth()) {
        Text(title, style = androidx.compose.material3.MaterialTheme.typography.bodyLarge)
        Text(detail, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
    }
}
