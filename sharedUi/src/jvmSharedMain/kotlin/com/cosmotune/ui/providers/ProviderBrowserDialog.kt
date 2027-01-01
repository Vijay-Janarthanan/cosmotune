package com.cosmotune.ui.providers

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.cosmotune.music.data.model.Song
import com.cosmotune.providers.*
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitBusyRing
import com.cosmotune.ui.orbit.OrbitErrorText
import com.cosmotune.ui.orbit.OrbitFormField
import com.cosmotune.ui.orbit.OrbitPageSection
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.OrbitRowTime
import com.cosmotune.ui.orbit.OrbitSongRow
import com.cosmotune.ui.orbit.OrbitSongRowFor
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.sheets.CosmoActionRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

/** Persist a snapshot through the active platform's normal playlist store. */
val LocalSaveCataloguePlaylist = staticCompositionLocalOf<(suspend (String, List<Song>) -> Unit)?> { null }

/** Regional feeds and provider catalogue navigation share the app's existing song rows and playback queue. */
@Composable
internal fun ProviderBrowserDialog(manager: ProviderManager, installed: ProviderInstall, onDismiss: () -> Unit,
    onPlay: ((List<Song>, Int) -> Unit)?) {
    val state by manager.store.state.collectAsState()
    val current = state.installed.find { it.manifest.name == installed.manifest.name } ?: installed.copy(enabled = false)
    val enabled = state.installed.any { it.manifest.name == current.manifest.name && it.enabled }
    val access = remember(manager, current, state.settings[current.manifest.name], enabled) { object : CatalogueBrowserAccess {
        override val identity = current.manifest.name
        override val title = current.manifest.title
        override val revision = current.sha256 + "|" + current.allowArtwork + "|" + current.allowLocalNetwork + "|" + state.settings[identity].toString()
        override val enabled = state.installed.any { it.manifest.name == identity && it.enabled }
        override val settings = current.manifest.effectiveSettings(state.settings[identity].orEmpty())
        override val regionKey = (current.manifest.capabilities["homeFeedRegionSetting"] as? JsonPrimitive)?.contentOrNull
        override val languageKey = current.manifest.settings.firstOrNull { it.key in setOf("lang", "language", "locale") }?.key
        override val hasHome = current.manifest.homeFeed
        override suspend fun search(query: String, force: Boolean) = CatalogueSearchPage(manager.search(identity, query, 100, interactive = true))
        override suspend fun catalogue(key: ProviderBrowseKey, force: Boolean) = manager.catalogue(key)
        override suspend fun home(region: String, language: String, force: Boolean) =
            manager.home(identity, region, language, force, includeMoods = true)
        override suspend fun section(region: String, language: String, token: String, force: Boolean) =
            manager.home(identity, region, language, force, sectionToken = token)
        override fun song(track: ProviderTrack) = track.song()
    } }
    CatalogueBrowserDialog(access, onDismiss, onPlay)
}

/** The heading, action rows and playable rows must describe the same provider response. */
private data class CatalogueContent(
    val heading: String,
    val tracks: List<ProviderTrack> = emptyList(),
    val sections: List<ProviderHomeSection> = emptyList(),
    val collection: ProviderCollection? = null,
    val failed: Boolean = false,
)

@Composable
fun CatalogueBrowserDialog(access: CatalogueBrowserAccess, onDismiss: () -> Unit, onPlay: ((List<Song>, Int) -> Unit)?) {
    val name = access.identity
    val effective = access.settings
    val languageKey = access.languageKey
    val regional = access.regionKey
    var region by remember(name) { mutableStateOf(regional?.let { effective[it]?.jsonPrimitive?.contentOrNull }
        ?: java.util.Locale.getDefault().country.ifBlank { "IN" }) }
    var language by remember(name) { mutableStateOf(languageKey?.let { effective[it]?.jsonPrimitive?.contentOrNull } ?: java.util.Locale.getDefault().language) }
    var query by remember(name) { mutableStateOf("") }
    var submitted by remember(name) { mutableStateOf("") }
    var expanded by remember(name, access.revision) { mutableStateOf<String?>(null) }
    var path by remember(name) { mutableStateOf(emptyList<ProviderBrowseKey>()) }
    var revision by remember(name) { mutableIntStateOf(0) }
    var lastRevision by remember(name) { mutableIntStateOf(0) }
    var selectedTrack by remember(name) { mutableStateOf<ProviderTrack?>(null) }
    val key = path.lastOrNull()
    val search = submitted
    val sectionToken = expanded
    val request = remember(name, key, search, sectionToken, revision, access.revision) {
        mutableStateOf<CatalogueContent?>(null)
    }
    val save = LocalSaveCataloguePlaylist.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var savedPlaylist by remember { mutableStateOf<ProviderBrowseKey?>(null) }
    var failedPlaylist by remember { mutableStateOf<ProviderBrowseKey?>(null) }
    LaunchedEffect(access.enabled) { if (!access.enabled) onDismiss() }
    LaunchedEffect(request) {
        val force = revision != lastRevision
        lastRevision = revision
        val next = try {
            when {
                key != null -> {
                    val page = access.catalogue(key, force)
                    CatalogueContent(page.title, tracks = page.tracks, collection = page)
                }
                search.isNotBlank() -> {
                    val result = access.search(search, force)
                    val page = ProviderCollection(ProviderBrowseKey(name, "playlist", "search"), "Search results", collections = result.collections)
                    CatalogueContent(page.title, tracks = result.tracks, collection = page)
                }
                access.hasHome -> {
                    val feed = if (sectionToken == null) access.home(region, language, force) else
                        access.section(region, language, sectionToken, force).ifEmpty { error("Section unavailable") }
                    CatalogueContent(access.title, sections = feed)
                }
                else -> CatalogueContent(access.title)
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { CatalogueContent(access.title, failed = true) }
        currentCoroutineContext().ensureActive()
        request.value = next
    }
    // Capture once in composition. Reading mutable lists from the lazy DSL can change its
    // item count between measure and key lookup, or send a row click to the next queue.
    val content = request.value
    val loading = content == null
    val failure = content?.failed == true
    val heading = content?.heading ?: access.title
    val tracks = content?.tracks.orEmpty()
    val sections = content?.sections.orEmpty()
    val collection = content?.collection
    fun back() {
        if (path.isNotEmpty()) path = path.dropLast(1)
        else if (expanded != null) expanded = null
        else onDismiss()
    }
    fun open(page: ProviderCollection) { path = path + page.key }
    fun play(rows: List<ProviderTrack>, index: Int) { onPlay?.invoke(rows.map(access::song), index) }
    fun links(track: ProviderTrack): List<Pair<String, ProviderBrowseKey>> = buildList {
        track.albumId?.let { add((track.album ?: "Album") to ProviderBrowseKey(track.provider, "album", it, track.namespace)) }
        track.artists.forEach { artist -> artist.browseId?.let(ProviderBrowseKey::parse)?.let { add(artist.name to it) } }
    }.filter { it.second.kind in access.supportedKinds }.distinctBy { it.second }

    val fonts = orbitFonts()
    val look = orbitLook()
    // A song of the page: Home's row, a tap plays it, its album and artists behind More (or a hold) when there are any.
    @Composable fun TrackRow(track: ProviderTrack, rows: List<ProviderTrack>, index: Int) {
        val song = access.song(track)
        val more = links(track).isNotEmpty()
        OrbitSongRowFor(song, fonts, look, onClick = { play(rows, index) }, modifier = Modifier.testTag("provider:track:${track.id}"),
            onLongClick = if (more) ({ selectedTrack = track }) else null,
            trailing = {
                OrbitRowTime(song.durationText, fonts, look)
                if (more) OrbitRoundButton(CosmoIcons.MoreVertical, "More", look.ink, onClick = { selectedTrack = track }, modifier = Modifier.padding(start = 6.dp), size = 36.dp)
            })
    }
    // An album, an artist or a playlist to open: the same row with its kind's mark for a disc (no remote picture is fetched for it).
    @Composable fun CollectionRow(page: ProviderCollection, modifier: Modifier = Modifier) {
        OrbitSongRow(page.title, page.subtitle, cover = null, fonts = fonts, look = look, onClick = { open(page) }, modifier = modifier.fillMaxWidth(),
            icon = when (page.key.kind) { "artist" -> CosmoIcons.User; "album" -> CosmoIcons.Library; else -> CosmoIcons.List },
            trailing = { androidx.compose.material3.Icon(CosmoIcons.ChevronRight, contentDescription = null, tint = look.dim, modifier = Modifier.size(18.dp)) })
    }
    ProviderPageWindow(::back, kind = if (path.isEmpty() && submitted.isBlank()) "Catalogue" else access.title, tag = "provider:browse",
        trailing = { OrbitRoundButton(CosmoIcons.Replay, "Refresh", look.ink, onClick = { revision++ }, enabled = !loading) }) {
                ProviderPageTitle(heading)
                if (path.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        OrbitFormField(query, { query = it }, "Search ${access.title}", Modifier.weight(1f), fieldModifier = Modifier.testTag("provider:query"))
                        ProviderButton("Search", { expanded = null; submitted = query.trim(); revision++ }, enabled = query.isNotBlank() && !loading, primary = true)
                    }
                    if (access.hasHome) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                            itemVerticalAlignment = Alignment.Bottom, modifier = Modifier.padding(vertical = 10.dp)) {
                            if (regional != null) OrbitFormField(region, { region = it.take(2) }, "Region", Modifier.width(110.dp), label = "Region")
                            if (languageKey != null) OrbitFormField(language, { language = it.take(100) }, "Language", Modifier.widthIn(min = 140.dp, max = 220.dp), label = "Language")
                            ProviderButton("Home", { expanded = null; path = emptyList(); submitted = ""; revision++ }, enabled = !loading, icon = CosmoIcons.Home,
                                modifier = Modifier.padding(bottom = 4.dp))
                        }
                    }
                }
                if (loading) OrbitBusyRing(Modifier.padding(vertical = 8.dp))
                if (failure) OrbitErrorText("This provider could not load the page. Check its connection settings and retry.", Modifier.padding(vertical = 12.dp))
                if (!loading && !failure) LazyColumn(Modifier.weight(1f).padding(top = 8.dp), contentPadding = PaddingValues(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (save != null && key?.kind == "playlist" && key == collection?.key && tracks.isNotEmpty()) {
                        item(key = "save:${key.encode()}") {
                            val saved = savedPlaylist == key
                            ProviderButton(when {
                                saved -> "Saved to Library"
                                saving -> "Saving…"
                                failedPlaylist == key -> "Retry saving playlist"
                                else -> "Save playlist · ${tracks.size} songs"
                            }, onClick = {
                                if (!saving && !saved) {
                                    saving = true
                                    val title = heading
                                    val rows = tracks
                                    scope.launch {
                                        try {
                                            val songs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { rows.map(access::song) }
                                            save(title, songs)
                                            savedPlaylist = key
                                        } catch (cancelled: CancellationException) {
                                            throw cancelled
                                        } catch (_: Exception) {
                                            failedPlaylist = key
                                        } finally { saving = false }
                                    }
                                }
                            }, enabled = !saving && !saved, icon = CosmoIcons.Library, modifier = Modifier.testTag("provider:savePlaylist"))
                        }
                    }
                    if (tracks.isEmpty() && sections.isEmpty() && collection?.collections.isNullOrEmpty()) item {
                        Text(if (search.isNotBlank()) "No songs found." else "Search this provider to find songs.", color = look.dim, modifier = Modifier.padding(vertical = 16.dp))
                    }
                    itemsIndexed(tracks, key = { index, track -> "track:$index:${track.id}" }) { index, track -> TrackRow(track, tracks, index) }
                    items(collection?.collections.orEmpty(), key = { "collection:${it.key.encode()}" }) { page ->
                        CollectionRow(page, Modifier.testTag("provider:collection:${page.key.id}"))
                    }
                    sections.forEachIndexed { sectionIndex, section ->
                        item("heading:$sectionIndex") {
                            OrbitPageSection(section.title, Modifier.padding(top = 20.dp, bottom = 4.dp),
                                action = "Show all".takeIf { section.more != null && sectionToken == null },
                                onAction = { expanded = section.more })
                            if (section.categories.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                section.categories.forEach { mood ->
                                    ProviderButton(mood.title, { expanded = mood.id })
                                }
                            }
                        }
                        itemsIndexed(section.tracks, key = { index, track -> "s$sectionIndex:track:$index:${track.id}" }) { index, track -> TrackRow(track, section.tracks, index) }
                        items(section.collections, key = { "s$sectionIndex:collection:${it.key.encode()}" }) { page -> CollectionRow(page) }
                    }
                }
    }
    selectedTrack?.let { track -> com.cosmotune.ui.sheets.CosmoAlertDialog(
        onDismissRequest = { selectedTrack = null },
        title = track.title,
        content = {
        Column { links(track).forEach { (title, key) ->
            CosmoActionRow(if (key.kind == "artist") CosmoIcons.User else CosmoIcons.Library, "${if (key.kind == "artist") "Artist" else "Album"}, $title",
                menu = true, onClick = { selectedTrack = null; path = path + key })
        } }
    },
        confirmLabel = "Close",
        onConfirm = { selectedTrack = null },
    ) }
}
