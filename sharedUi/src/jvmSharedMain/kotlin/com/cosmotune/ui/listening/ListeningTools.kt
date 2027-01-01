package com.cosmotune.ui.listening

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.cosmotune.listening.*
import com.cosmotune.music.data.model.Song
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitBusyRing
import com.cosmotune.ui.orbit.OrbitNotice
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.sheets.CosmoDialog
import com.cosmotune.ui.sheets.CosmoDialogHeading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.withPermit

import java.time.Instant
import java.io.File
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** How many of a listening history's most played songs are looked up when it is imported. */
private const val HISTORY_SONGS = 200

enum class ListeningTab(val label: String) {
    SESSIONS("Sessions"), SMART("Smart playlists"), LINKED("Linked playlists"), REPLAY("Replay playlists"),
    RELEASES("New releases"), CONNECTION("Connection"), SETUP("Getting started"), BACKUP("Backup & transfer"), LIBRARY("Library review"), REMOTE("Phone remote"), DEVICE_SYNC("Device sync"), DOWNLOAD_UPDATES("Playlist downloads")
}

/** A single adaptive workspace. All buttons perform host operations; data is shared across platforms. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ListeningTools(open: Boolean, host: ListeningToolsHost, onDismiss: () -> Unit, maxWidth: Dp = 960.dp, openOn: ListeningTab? = null) {
    val latestHost by rememberUpdatedState(host)
    var loaded by remember(host.file) { mutableStateOf<Result<ListeningStore>?>(null) }
    var loadRevision by remember { mutableIntStateOf(0) }
    var setupDismissed by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(ListeningTab.SESSIONS) }
    // The Releases page's "Followed artists" opens the workspace on its New releases page.
    LaunchedEffect(open, openOn) { if (open && openOn != null) tab = openOn }
    LaunchedEffect(host.file, loadRevision) {
        loaded = withContext(Dispatchers.IO) { runCatching { ListeningStore(host.file) } }
    }
    val store = loaded?.getOrNull()
    var syncStore by remember(host.file) { mutableStateOf<com.cosmotune.remote.LibrarySyncStore?>(null) }
    var updates by remember(host.file) { mutableStateOf<PlaylistDownloadUpdates?>(null) }
    LaunchedEffect(host.file) {
        syncStore = withContext(Dispatchers.IO) { runCatching { com.cosmotune.remote.LibrarySyncStore(File(host.file.absoluteFile.parentFile, "device-sync")) }.getOrNull() }
        updates = withContext(Dispatchers.IO) { runCatching { PlaylistDownloadUpdates.open(File(host.file.absoluteFile.parentFile, "playlist-download-updates.json")) }.getOrNull() }
    }
    LaunchedEffect(syncStore, host.syncPlaylists, host.library, host.syncLibraryReady) {
        try { if (host.syncLibraryReady) withContext(Dispatchers.IO) { syncStore?.let { sync ->
            // Likes and recent plays, once shared, keep up as they change; nobody's lists are taken for removals.
            sync.reconcilePublished(LibraryExchange.published(host.syncPlaylists, host.library, sync.device, sync.records()))
        } } }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* Keep the original journal; an explicit publish/exchange surfaces storage failures. */ }
    }
    LaunchedEffect(updates, host.queuePlaylistAdditions != null, host.backgroundPlaylistUpdates) {
        if (host.backgroundPlaylistUpdates) return@LaunchedEffect
        val current = updates ?: return@LaunchedEffect
        while (true) {
            try { latestHost.queuePlaylistAdditions?.let { enqueue -> withContext(Dispatchers.IO) { current.check(latestHost.fetchPlaylist, enqueue) } } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Retain the journal and retry later; manual Check now surfaces storage errors. */ }
            kotlinx.coroutines.delay(60 * 60 * 1000L)
        }
    }
    val state = store?.state?.collectAsState()?.value
    val needsSetup = state != null && !state.preferences.setupComplete
    // A returning listener is recognised from data that arrives after the first frame; once seen, setup is done for good.
    LaunchedEffect(store, needsSetup, host.existingUser) {
        if (needsSetup && host.existingUser) withContext(Dispatchers.IO) {
            runCatching { store.update { it.copy(preferences = it.preferences.copy(setupComplete = true)) } }
        }
    }
    // Latched: once setup is on screen only the person closes it, so late-arriving data cannot make it vanish.
    var setupShown by remember { mutableStateOf(false) }
    val firstRun = needsSetup && !setupDismissed &&
        (setupShown || (host.existingUserKnown && !host.existingUser))
    LaunchedEffect(firstRun) { if (firstRun) { setupShown = true; tab = ListeningTab.SETUP } }
    val exceptions = state?.preferences?.artistExceptions
    LaunchedEffect(exceptions) { if (exceptions != null) com.cosmotune.music.data.model.ArtistIdentity.setUserExceptions(exceptions) }
    // While Cosmotune is open (this workspace stays composed when closed), check stale artists about daily.
    val autoReleases = state?.preferences?.autoCheckReleases == true
    LaunchedEffect(store, autoReleases) {
        if (store != null) latestHost.onDailyReleaseChecks(autoReleases)
        if (store == null || !autoReleases) return@LaunchedEffect
        while (true) {
            refreshDueReleases(store, latestHost.releases, onFound = latestHost.onNewReleases)
            kotlinx.coroutines.delay(60 * 60 * 1000L)
        }
    }
    if (!open && !firstRun) return
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    val run: (suspend () -> String?) -> Unit = { work ->
        if (!busy) scope.launch {
            busy = true; notice = null; error = false
            try { notice = work() }
            catch (_: kotlinx.coroutines.TimeoutCancellationException) { error = true; notice = "The request timed out. Please try again." }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = true; notice = e.message?.takeIf { !it.contains("://") } ?: "Could not finish. Please try again." }
            finally { busy = false }
        }
    }
    val close = {
        setupDismissed = true
        onDismiss()
    }
    val fonts = orbitFonts()
    val look = orbitLook()
    // Orbit's dialog card, as tall as the window allows: the heading and Close, the pages as chips, then the page.
    CosmoDialog(onDismiss = close, maxWidth = maxWidth) {
        CompositionLocalProvider(LocalContentColor provides look.ink, LocalTextStyle provides fonts.body) {
                Column(Modifier.fillMaxWidth().fillMaxHeight(0.94f).testTag("listening:panel").padding(start = 24.dp, end = 20.dp, top = 22.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        CosmoDialogHeading(null, "Your listening", "Keep the queue. Find your next favourite.", Modifier.weight(1f))
                        OrbitRoundButton(CosmoIcons.Close, "Close", look.ink, onClick = close, modifier = Modifier.testTag("listening:close"))
                    }
                    ToolChipRow(Modifier.padding(top = 10.dp, bottom = 8.dp)) {
                        ListeningTab.entries.filter { it != ListeningTab.REMOTE || host.remote != null }.forEach { destination ->
                            ToolChip(destination.label, selected = tab == destination, onClick = { tab = destination; notice = null },
                                modifier = Modifier.testTag("listening:tab:${destination.name}"))
                        }
                    }
                    if (busy) OrbitBusyRing(Modifier.padding(vertical = 4.dp).testTag("listening:busy"))
                    notice?.let {
                        val live = Modifier.padding(vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }
                        if (error) ToolError(it, live) else OrbitNotice(it, fonts, look, live.fillMaxWidth())
                    }
                    if (loaded == null) {
                        Text("Opening your listening library…", Modifier.padding(vertical = 24.dp))
                    } else if (store == null || state == null) {
                        Text("Your saved listening data could not be opened. The original file has been kept for recovery.", Modifier.padding(vertical = 24.dp))
                        ToolButton("Retry", { loadRevision++ })
                    } else when (tab) {
                        ListeningTab.SESSIONS -> SessionsPage(state, host, store, busy, run, close)
                        ListeningTab.SMART -> SmartPage(state, host, store, busy, run, close)
                        ListeningTab.LINKED -> LinkedPlaylistsPage(state, host, store, busy, run, close)
                        ListeningTab.REPLAY -> ReplayPage(host, busy, run)
                        ListeningTab.RELEASES -> ReleasesPage(state, host, store, busy, run, close)
                        ListeningTab.CONNECTION -> ConnectionPage(state, host, store, busy, run)
                        ListeningTab.SETUP -> SetupPage(state.preferences, host.languageChoices, busy, run,
                            onComplete = { preferences, lowData ->
                                withContext(Dispatchers.IO) { store.update { it.copy(preferences = preferences.copy(setupComplete = true)) } }
                                latestHost.applySetup(preferences, lowData)
                                setupDismissed = true
                            },
                            onSkip = {
                                withContext(Dispatchers.IO) { store.update { it.copy(preferences = it.preferences.copy(setupComplete = true)) } }
                                setupDismissed = true
                            },
                            onImport = { close(); latestHost.importMusic() })
                        ListeningTab.BACKUP -> BackupPage(host, store, busy, run)
                        ListeningTab.LIBRARY -> LibraryReviewPage(state, host, store, busy, run)
                        ListeningTab.REMOTE -> host.remote?.let { PhoneRemotePage(it, busy, run) }
                            ?: Text("Remote controls are unavailable in this window.")
                        ListeningTab.DEVICE_SYNC -> DeviceSyncPage(host, syncStore, busy, run)
                        ListeningTab.DOWNLOAD_UPDATES -> DownloadUpdatesPage(state, host, updates, busy, run)
                    }
                }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.SessionsPage(state: ListeningState, host: ListeningToolsHost, store: ListeningStore, busy: Boolean, run: (suspend () -> String?) -> Unit, close: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Heading("Pick up where you left off", "Save your queue, position, repeat and shuffle settings. Opening a session replaces the current queue and leaves playback paused.")
            ToolField(name, { name = it.take(80) }, "Session name", Modifier.fillMaxWidth(), tag = "listening:session:name", enabled = !busy)
            ToolButton(if (editing == null) "Save current queue" else "Save name", enabled = !busy && name.isNotBlank(), tag = "listening:session:save", onClick = {
                run {
                    val q = host.queue()
                    withContext(Dispatchers.IO) {
                        if (editing == null) store.saveSession(name, q.songs, q.index, q.positionMs, q.repeat, q.shuffle)
                        else store.renameSession(editing!!, name)
                    }
                    name = ""; editing = null; "Session saved"
                }
            })
        }
        if (state.sessions.isEmpty()) item { EmptyHint("No saved sessions", "Add a few songs to the queue, then give this session a name.", host.findMusic, close) }
        items(state.sessions, key = { it.id }) { session ->
            ToolCard {
                ToolTitle(session.name)
                ToolNote("${session.tracks.size} tracks, ${session.tracks[session.index].title}, ${stamp(session.savedAt)}")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolButton("Open session", kind = ToolKind.QUIET, enabled = !busy, onClick = {
                        run {
                            val available = withContext(Dispatchers.IO) { session.playable(host.available) }
                                ?: error("These local files are unavailable on this device. Your saved session is unchanged.")
                            host.restore(available)
                            val missing = session.tracks.size - available.tracks.size
                            if (missing > 0) "$missing unavailable tracks skipped. Session opened paused." else "Session opened paused"
                        }
                    })
                    ToolButton("Rename", { editing = session.id; name = session.name }, kind = ToolKind.QUIET, enabled = !busy)
                    ToolButton(if (confirmDelete == session.id) "Confirm delete" else "Delete", {
                        if (confirmDelete != session.id) confirmDelete = session.id else run {
                            withContext(Dispatchers.IO) { store.deleteSession(session.id) }; confirmDelete = null; "Session deleted"
                        }
                    }, kind = ToolKind.QUIET, enabled = !busy)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.SmartPage(state: ListeningState, host: ListeningToolsHost, store: ListeningStore, busy: Boolean, run: (suspend () -> String?) -> Unit, close: () -> Unit) {
    var draft by remember { mutableStateOf(SmartPlaylist(name = "")) }
    var preview by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }
    val songs = remember(draft, host.library) { draft.songs(host.library) }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Heading("A library that keeps up", "Rules update from the music already in your library and recent history. Export a snapshot to keep a fixed playlist.")
            ToolField(draft.name, { draft = draft.copy(name = it.take(80)) }, "Playlist name", Modifier.fillMaxWidth(), tag = "listening:smart:name")
            ToggleRow("Liked tracks", draft.likedOnly) { draft = draft.copy(likedOnly = it) }
            ToggleRow("Downloaded on this device", draft.downloadedOnly) { draft = draft.copy(downloadedOnly = it) }
            ToggleRow("Not in recent history", draft.excludeRecent) { draft = draft.copy(excludeRecent = it, recentOnly = if (it) false else draft.recentOnly) }
            ToggleRow("Only recent history", draft.recentOnly) { draft = draft.copy(recentOnly = it, excludeRecent = if (it) false else draft.excludeRecent) }
            ToolField(draft.artistContains, { draft = draft.copy(artistContains = it.take(200)) }, "Artist contains", Modifier.fillMaxWidth(), tag = "listening:smart:artist")
            ToolField(draft.albumContains, { draft = draft.copy(albumContains = it.take(200)) }, "Album contains", Modifier.fillMaxWidth(), tag = "listening:smart:album")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                SmartDuration.entries.forEach { length ->
                    ToolChip(when (length) { SmartDuration.ANY -> "Any length"; SmartDuration.SHORT -> "Under 3 min"; SmartDuration.MEDIUM -> "3–6 min"; SmartDuration.LONG -> "Over 6 min" },
                        draft.duration == length, { draft = draft.copy(duration = length) }, Modifier.testTag("listening:smart:duration:${length.name}"))
                }
            }
            ToggleRow("Added in the last 30 days", draft.addedWithinDays != null) { draft = draft.copy(addedWithinDays = if (it) 30 else null) }
            ToggleRow("Hide explicit tracks", draft.excludeExplicit) { draft = draft.copy(excludeExplicit = it) }
            ToggleRow("Lossless files only", draft.losslessOnly) { draft = draft.copy(losslessOnly = it) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                SmartOrder.entries.forEach { order ->
                    ToolChip(when (order) {
                        SmartOrder.TITLE -> "Title"; SmartOrder.ARTIST -> "Artist"; SmartOrder.RECENTLY_ADDED -> "Recently added"
                        SmartOrder.SHUFFLE -> "Shuffled"; SmartOrder.LONGEST -> "Longest first"; SmartOrder.SHORTEST -> "Shortest first" },
                        draft.order == order, { draft = draft.copy(order = order) })
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                listOf(null, 25, 50, 100).forEach { cap ->
                    ToolChip(cap?.let { "Up to $it" } ?: "No limit", draft.limit == cap, { draft = draft.copy(limit = cap) }, Modifier.testTag("listening:smart:limit:${cap ?: 0}"))
                }
            }
            ToolTitle("${songs.size} matching tracks", Modifier.padding(vertical = 8.dp).testTag("listening:smart:count"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToolButton("Preview", { preview = !preview }, kind = ToolKind.QUIET)
                ToolButton("Save rules", enabled = !busy && draft.name.isNotBlank(), tag = "listening:smart:save", onClick = { run {
                    withContext(Dispatchers.IO) { store.saveSmart(draft) }; draft = SmartPlaylist(name = ""); "Smart playlist saved"
                } })
            }
            if (preview) songs.take(10).forEach { ToolNote("${it.title}, ${it.artist}", Modifier.padding(vertical = 4.dp)) }
        }
        if (state.smartPlaylists.isEmpty()) item { EmptyHint("Your first smart playlist", "Choose a rule, preview its tracks, then save it. No account is needed.", host.findMusic, close) }
        items(state.smartPlaylists.sortedByDescending { it.pinned }, key = { it.id }) { rule ->
            val matching = remember(rule, host.library) { rule.songs(host.library) }
            ToolCard {
                ToolTitle((if (rule.pinned) "Pinned, " else "") + rule.name)
                ToolNote("${matching.size} matching tracks")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolButton("Play", { run { host.play(matching); close(); null } }, enabled = !busy && matching.isNotEmpty(), kind = ToolKind.QUIET)
                    ToolButton("Save as playlist", enabled = !busy && matching.isNotEmpty(), kind = ToolKind.QUIET, onClick = { run { host.createPlaylist(rule.name, matching); "Playlist saved to your library" } })
                    ToolButton("Edit", { draft = rule; preview = true }, kind = ToolKind.QUIET, enabled = !busy)
                    ToolButton(if (rule.pinned) "Unpin" else "Pin", kind = ToolKind.QUIET, enabled = !busy, onClick = { run { withContext(Dispatchers.IO) { store.saveSmart(rule.copy(pinned = !rule.pinned)) }; null } })
                    ToolButton(if (deleting == rule.id) "Confirm delete" else "Delete", kind = ToolKind.QUIET, enabled = !busy, onClick = {
                        if (deleting != rule.id) deleting = rule.id else run { withContext(Dispatchers.IO) { store.deleteSmart(rule.id) }; deleting = null; "Smart playlist deleted" }
                    })
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.ReplayPage(host: ListeningToolsHost, busy: Boolean, run: (suspend () -> String?) -> Unit) {
    var period by remember { mutableStateOf(ReplayWindow.MONTH) }
    var result by remember { mutableStateOf<ReplayTracks?>(null) }
    var created by remember { mutableStateOf<Set<String>>(emptySet()) }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Heading("Your favourites, on repeat", "Make a local playlist from the tracks you listened to most this month or this year.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                ReplayWindow.entries.forEach { window -> ToolChip(if (window == ReplayWindow.MONTH) "This month" else "This year", period == window, { period = window; result = null }) }
            }
            ToolButton("Load listening history", enabled = !busy, tag = "listening:replay:load", onClick = { run { result = withContext(Dispatchers.IO) { host.replay(period) }; if (result!!.songs.isEmpty()) "Play some music first. This period has no listening history yet." else null } })
        }
        result?.let { replay ->
            item {
                ToolSection("${replay.title}, ${replay.songs.size} tracks")
                ToolButton(if (replay.title in created) "Playlist saved" else "Create playlist", enabled = !busy && replay.songs.isNotEmpty() && replay.title !in created, tag = "listening:replay:create", onClick = { run {
                    host.createPlaylist(replay.title, replay.songs.distinctBy { it.videoId }); created = created + replay.title; "Playlist saved to your library"
                } })
            }
            items(replay.songs.take(50), key = { it.videoId }) { song -> Text("${song.title}, ${song.artist}") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.ReleasesPage(state: ListeningState, host: ListeningToolsHost, store: ListeningStore, busy: Boolean, run: (suspend () -> String?) -> Unit, close: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<WatchedArtist>>(emptyList()) }
    var searched by remember { mutableStateOf(false) }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Heading("Stay close to your artists", "Follow artists here to check for newly discovered albums and singles. The first successful check sets a baseline. Checks run only when you ask.")
            ToolField(query, { query = it; searched = false; found = emptyList() }, "Find an artist", Modifier.fillMaxWidth())
            ToolButton("Search artists", enabled = !busy && query.trim().length >= 2, onClick = { run { found = ListeningNetwork.artists(query); searched = true; if (found.isEmpty()) "No matching artists. Try a different spelling." else null } })
        }
        if (searched) items(found, key = { "search:${it.id}" }) { artist ->
            val watched = state.artists.any { it.id == artist.id }
            ToolLine(artist.name) {
                ToolButton(if (watched) "Following" else "Follow", enabled = !busy && !watched, kind = ToolKind.QUIET, onClick = { run {
                    withContext(Dispatchers.IO) { store.watchArtist(artist.id, artist.name) }
                    val releases = host.releases(artist)
                    withContext(Dispatchers.IO) { store.acceptReleases(artist.id, releases) }
                    "Following ${artist.name}. Future checks will show newly discovered releases."
                } })
            }
        }
        val suggestions = libraryArtists(host.library.songs, state.artists, limit = 12)
        if (suggestions.isNotEmpty() && state.artists.size < 50) {
            item { ToolSection("From your library") }
            items(suggestions, key = { "library:${it.first.id}" }) { (artist, count) ->
                ToolLine("${artist.name}, $count tracks") {
                    ToolButton("Follow", enabled = !busy, kind = ToolKind.QUIET, tag = "listening:releases:library:${artist.id}", onClick = { run {
                        withContext(Dispatchers.IO) { store.watchArtist(artist.id, artist.name) }
                        val releases = host.releases(artist)
                        withContext(Dispatchers.IO) { store.acceptReleases(artist.id, releases) }
                        "Following ${artist.name}. Future checks will show newly discovered releases."
                    } })
                }
            }
        }
        item {
            ToggleRow(host.dailyReleaseCheckLabel, state.preferences.autoCheckReleases) { enabled ->
                run { withContext(Dispatchers.IO) { store.update { it.copy(preferences = it.preferences.copy(autoCheckReleases = enabled)) } }; null }
            }
            ToolButton("Check for releases", enabled = !busy && state.artists.isNotEmpty(), tag = "listening:releases:check", onClick = { run {
                val failures = refreshDueReleases(store, host.releases, force = true, onFound = host.onNewReleases)
                if (failures > 0) "$failures artist checks failed. Saved releases were kept; retry when connected." else "Release checks complete"
            } })
        }
        items(state.artists, key = { "artist:${it.id}" }) { artist ->
            ToolCard {
                ToolTitle(artist.name)
                ToolNote(artist.checkedAt?.let { "Last checked ${stamp(it)}" } ?: "First check pending")
                ToolButton("Stop following", kind = ToolKind.QUIET, enabled = !busy, onClick = { run { withContext(Dispatchers.IO) { store.unwatchArtist(artist.id) }; "Artist removed from this inbox" } })
            }
        }
        if (state.inbox.isEmpty()) item { Text("No newly discovered releases yet. Your saved inbox will stay available offline.", color = orbitLook().dim) }
        items(state.inbox, key = { "release:${it.artistId}:${it.id}" }) { release ->
            ToolCard {
                ToolTitle((if (!release.read) "New, " else "") + release.title)
                ToolNote(release.artist)
                ToolButton("Open release", enabled = !busy, kind = ToolKind.QUIET, onClick = { run {
                    withContext(Dispatchers.IO) { store.markRead(release.id) }; host.openRelease(release.id, release.title); close(); null
                } })
            }
        }
    }
}

@Composable
private fun ColumnScope.ConnectionPage(state: ListeningState, host: ListeningToolsHost, store: ListeningStore, busy: Boolean, run: (suspend () -> String?) -> Unit) {
    val diagnostics = state.diagnostics
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Heading("Know what is getting through", "Test catalogue search and a short media read separately. This contacts the music provider and media host. It does not change playback.")
            if (host.sourceSummary.isNotBlank()) Text(host.sourceSummary, color = orbitLook().dim)
            ToolButton("Run connection checks", enabled = !busy, tag = "listening:diagnostics:run", onClick = { run {
                val queue = host.queue()
                val result = host.connectionCheck(queue.songs.getOrNull(queue.index))
                withContext(Dispatchers.IO) { store.recordDiagnostics(result) }
                null
            } })
        }
        diagnostics?.let { report ->
            item { ToolNote("Last checked ${stamp(report.checkedAt)}") }
            items(report.checks, key = { it.name }) { check ->
                ToolCard {
                    ToolTitle("${check.name}, ${if (check.ok) "Connected" else "Needs attention"}", color = if (check.ok) orbitLook().ink else MaterialTheme.colorScheme.error)
                    Text(check.detail, color = orbitLook().dim)
                }
            }
            item {
                ToolSection("Report preview")
                ToolCard(Modifier.padding(vertical = 8.dp), raised = true) {
                    SelectionContainer { Text(report.report(), style = orbitFonts().body.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp)) }
                }
                ToolButton("Save this report", enabled = !busy, onClick = { run {
                    if (host.exportFile("cosmotune-connection.txt", report.report())) "Report saved" else null
                } })
            }
        }
    }
}

@Composable
private fun ColumnScope.SetupPage(preferences: ListeningPreferences, languageChoices: List<Pair<String, String>>, busy: Boolean, run: (suspend () -> String?) -> Unit,
    onComplete: suspend (ListeningPreferences, Boolean) -> Unit, onSkip: suspend () -> Unit, onImport: () -> Unit) {
    var local by remember { mutableStateOf(preferences.preferLocal) }
    var lowData by remember { mutableStateOf(false) }
    var language by remember { mutableStateOf(preferences.contentLanguage) }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Heading("Make room for your music", "Start without an account. These choices stay on this device and can be changed in Settings.")
            ToggleRow("Open local music after setup", local) { local = it }
            ToolSection("App language")
            ToolChipRow {
                languageChoices.forEach { (tag, label) ->
                    ToolChip(label, language == tag, { language = tag })
                }
            }
            ToggleRow("Use less data", lowData) { lowData = it }
            if (lowData) ToolNote("Apply lower streaming quality and turn off animated canvas. Download quality stays unchanged.")
            ToolButton("Apply choices", enabled = !busy, onClick = { run { onComplete(ListeningPreferences(true, language, local), lowData); "Your choices are saved" } })
            ToolButton("Import an existing music library", onImport, enabled = !busy, kind = ToolKind.QUIET)
            ToolButton("Skip setup", { run { onSkip(); "You can return here anytime" } }, enabled = !busy, kind = ToolKind.QUIET)
        }
    }
}

internal data class HistoryReview(
    val source: String,
    val matches: List<Pair<Song, List<ListeningHistoryImport.Play>>>,
    val unmatched: List<ListeningHistoryImport.Track>,
    val batch: ListeningHistoryImport.Preview,
    val confirmed: Boolean = false,
) {
    val plays = matches.sumOf { (_, list) -> list.count { it.counts } }
    val shortListens = matches.sumOf { (_, list) -> list.count { !it.counts } }
}

internal suspend fun reviewHistory(
    history: ListeningHistoryImport.History,
    imported: Set<String>,
    match: suspend (ListeningHistoryImport.Track) -> Song?,
    limit: Int = HISTORY_SONGS,
): HistoryReview {
    val batch = ListeningHistoryImport.preview(history, imported, limit)
    val gate = kotlinx.coroutines.sync.Semaphore(4)
    val results = kotlinx.coroutines.coroutineScope {
        batch.tracks.map { track ->
            async { gate.withPermit { match(track)?.takeIf { it.videoId.isNotBlank() } } }
        }.awaitAll()
    }
    val matched = batch.tracks.mapIndexedNotNull { index, track -> results[index]?.let { it to track.plays } }
    return HistoryReview(history.from, matched, batch.tracks.filterIndexed { index, _ -> results[index] == null }, batch)
}

@Composable
private fun ColumnScope.BackupPage(host: ListeningToolsHost, store: ListeningStore, busy: Boolean, run: (suspend () -> String?) -> Unit) {
    var preview by remember(host.file) { mutableStateOf<HistoryReview?>(null) }
    var unmatchedOffset by remember(preview) { mutableIntStateOf(0) }
    suspend fun review(history: ListeningHistoryImport.History) {
        preview = withContext(Dispatchers.IO) {
            reviewHistory(history, host.importedHistoryIds?.invoke().orEmpty(), host.matchHistoryTrack)
        }
    }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Heading("Take your listening with you", "Transfer saved sessions, smart-playlist rules and your release inbox between Android, Windows, Linux and macOS. This file includes track metadata and local file paths, so choose where you save it. Account credentials and audio files are excluded.")
            ToolButton("Export listening backup", enabled = !busy, onClick = { run {
                val data = withContext(Dispatchers.IO) { store.export() }
                if (host.exportFile("cosmotune-listening.json", data)) "Backup saved" else null
            } })
            ToolButton("Import listening backup", enabled = !busy, kind = ToolKind.QUIET, onClick = { run {
                val data = host.importFile() ?: return@run null
                withContext(Dispatchers.IO) { store.import(data) }
                "Backup merged. Existing local entries were kept. Missing local files are skipped when you open a session."
            } })
            ToolNote("Listening backups add missing entries by identity; importing the same backup again does not duplicate them. Local edits take precedence.")
            val pick = host.pickBackupFile
            val opener = host.openSqlite
            val like = host.likeSongs
            if (pick != null && opener != null && like != null) {
                Spacer(Modifier.height(12.dp))
                Heading("From another music app", "Bring your liked songs and playlists from InnerTune, Metrolist, OuterTune, ViMusic, RiMusic, Kreate or SimpMusic. Choose the backup that app made.")
                ToolButton("Import from another app", enabled = !busy, kind = ToolKind.QUIET, tag = "listening:other-app", onClick = { run {
                    val bytes = pick() ?: return@run null
                    val backup = withContext(Dispatchers.IO) { com.cosmotune.listening.OtherAppBackup.read(bytes, opener) }
                    if (backup.isEmpty) return@run "That backup has no liked songs or playlists."
                    like(backup.liked)
                    backup.playlists.forEach { host.createPlaylist(it.name, it.songs) }
                    "From ${backup.app}: ${backup.liked.size} liked songs and ${backup.playlists.size} playlists"
                } })
            }
            val record = host.recordHistory
            if (pick != null && record != null) {
                Spacer(Modifier.height(12.dp))
                Heading("Listening history", "Choose a Spotify or ListenBrainz export. Up to $HISTORY_SONGS songs at a time are checked against the online catalogue. Replay remembers imports on this device. Earlier imports without event IDs cannot be detected.")
                ToolButton("Import listening history", enabled = !busy, kind = ToolKind.QUIET, tag = "listening:history", onClick = { run {
                    val bytes = pick() ?: return@run null
                    val history = withContext(Dispatchers.IO) { ListeningHistoryImport.read(bytes) }
                    preview = null
                    if (history.tracks.isEmpty()) return@run "That file has no songs in it."
                    review(history)
                    null
                } })
                preview?.let { result ->
                    if (result.confirmed) ToolNote("${result.source} · ${result.batch.overLimit} songs left to review")
                    else ToolNote("${result.source} · ${result.plays} new plays across ${result.matches.size} songs · " +
                        "${result.batch.repeated} repeated events skipped · ${result.unmatched.size} unmatched songs · " +
                        "${result.batch.overLimit} songs over the limit")
                    if (result.shortListens > 0) ToolNote("${result.shortListens} short listens add time only.")
                    if (result.unmatched.isNotEmpty()) {
                        ToolSection("Unmatched recordings")
                        ToolNote("These songs will be skipped. You can retry them from this file later.")
                        result.unmatched.drop(unmatchedOffset).take(5).forEach { track ->
                            ToolNote("${track.title} · ${track.artist}")
                        }
                        if (result.unmatched.size > 5) {
                            val next = unmatchedOffset + 5
                            ToolButton(if (next < result.unmatched.size) "Next unmatched songs" else "First unmatched songs",
                                enabled = !busy, kind = ToolKind.QUIET, onClick = { unmatchedOffset = if (next < result.unmatched.size) next else 0 })
                        }
                    }
                    if (result.matches.isNotEmpty()) ToolButton("Add to Replay", enabled = !busy, tag = "listening:history:confirm", onClick = { run {
                        record(result.matches)
                        preview = if (result.batch.remaining.isEmpty()) null else result.copy(
                            matches = emptyList(), unmatched = emptyList(), batch = result.batch.copy(tracks = emptyList()), confirmed = true
                        )
                        "Listening history added to Replay"
                    } })
                    if (result.batch.remaining.isNotEmpty() && result.matches.isEmpty()) {
                        ToolButton("Review next ${minOf(HISTORY_SONGS, result.batch.overLimit)} songs", enabled = !busy,
                            tag = "listening:history:next", onClick = { run {
                                review(ListeningHistoryImport.History(result.source, result.batch.remaining))
                                null
                            } })
                    }
                    ToolButton("Dismiss preview", enabled = !busy, kind = ToolKind.QUIET, onClick = { preview = null })
                }
            }
            Spacer(Modifier.height(12.dp))
            MusicPlaylistImportPanel(host, busy, run)
            Spacer(Modifier.height(12.dp))
            Heading("Local playlists", "Export local audio files as a UTF-8 M3U8 playlist. File order and repeated tracks are preserved. Online-only songs, missing files and device-only content links are skipped; no stream addresses or account credentials are exported.")
            ToolButton("Export local queue to M3U8", enabled = !busy, kind = ToolKind.QUIET, tag = "listening:m3u8:queue", onClick = { run {
                val songs = host.queue().songs
                val export = withContext(Dispatchers.IO) { exportLocalM3u8("Queue", songs, localLibrary = host.library.songs) }
                if (host.exportFile("cosmotune-queue.m3u8", export.text)) "Playlist saved: ${export.included} local tracks, ${export.skipped} skipped" else null
            } })
            ToolButton("Export local library to M3U8", enabled = !busy, kind = ToolKind.QUIET, tag = "listening:m3u8:library", onClick = { run {
                val export = withContext(Dispatchers.IO) { exportLocalM3u8("Library", host.library.songs) }
                if (host.exportFile("cosmotune-library.m3u8", export.text)) "Playlist saved: ${export.included} local tracks, ${export.skipped} skipped" else null
            } })
            ToolNote("The playlist refers to the current file locations. Copy the music and adjust paths when moving it to another device. Keep a listening backup for source metadata and sessions.")
            Spacer(Modifier.height(12.dp))
            PlaylistCsvTools(host, busy, run)
        }
    }
}

/** A line with its words at the start and [action] at the end, on the quiet card. */
@Composable
internal fun ToolLine(text: String, modifier: Modifier = Modifier, action: @Composable RowScope.() -> Unit) {
    ToolCard(modifier) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text, Modifier.weight(1f), style = orbitFonts().title, color = orbitLook().ink)
            action()
        }
    }
}

@Composable
private fun EmptyHint(title: String, detail: String, action: () -> Unit, close: () -> Unit) {
    Heading(title, detail)
    ToolButton("Find music", { close(); action() }, kind = ToolKind.QUIET)
}

private fun stamp(millis: Long): String = DateTimeFormatter.ofPattern("d MMM, HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(millis))

/** Checks due (or, with [force], all) followed artists; returns how many checks failed. Saved releases are never dropped. */
internal suspend fun refreshDueReleases(
    store: ListeningStore,
    lookup: suspend (WatchedArtist) -> List<ReleaseNotice>,
    force: Boolean = false,
    onFound: (List<ReleaseNotice>) -> Unit = {},
): Int {
    val outcome = com.cosmotune.listening.ReleaseChecks.run(store, lookup, force)
    if (outcome.found.isNotEmpty()) onFound(outcome.found)
    return outcome.failures
}
