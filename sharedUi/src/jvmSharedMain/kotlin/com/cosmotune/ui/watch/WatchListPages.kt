package com.cosmotune.ui.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitChipRow
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.OrbitPageHeading
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.WatchMessage
import com.cosmotune.watch.aliasKeys

/** How My list is sorted. */
private enum class MyListSort(val label: String) { ADDED("Recently added"), NAME("A to Z"), YEAR("Year") }

private enum class LibraryTab(val label: String) { SAVED("Saved"), PROGRESS("In progress"), DOWNLOADS("Downloads") }

/** Each viewer's saved titles, resume queue and on-device downloads share one library header. */
@Composable
internal fun WatchMyListPage(actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame) {
    val profile by actions.repository.activeProfile.collectAsState()
    val list by actions.repository.myList.collectAsState()
    val live by actions.repository.continueWatching.collectAsState()
    val going = remember(live) { live.filterNot { it.progress.completed } }
    val playlists by actions.repository.playlists.collectAsState()
    val kept = actions.downloads?.items?.collectAsState()?.value.orEmpty()
    val revision by actions.repository.sessionRevision.collectAsState()
    var returnTitle by rememberSaveable(profile, revision) { mutableStateOf<String?>(null) }
    val device = remember(kept) { kept.filter { it.status == com.cosmotune.watch.WatchDownload.Status.DONE }.map { it.key.seriesKey ?: it.key }.toSet() }
    var tab by rememberSaveable(profile) { mutableStateOf(LibraryTab.SAVED) }
    var sort by rememberSaveable(profile) { mutableStateOf(MyListSort.ADDED) }
    var grid by rememberSaveable(profile) { mutableStateOf(true) }
    var selecting by remember(profile, tab) { mutableStateOf(false) }
    val selected = remember(profile, tab) { mutableStateListOf<String>() }
    val savedGrid = rememberLazyGridState()
    val progressGrid = rememberLazyGridState()
    val undo = com.cosmotune.ui.orbit.LocalOrbitUndo.current
    val watched = remember(going) { going.flatMap { item -> item.summary.aliasKeys().map { it to item.progress } }.toMap() }
    val shown = remember(list, sort) {
        when (sort) {
            MyListSort.ADDED -> list.sortedByDescending { it.addedAtMs }
            MyListSort.NAME -> list.sortedBy { it.summary.name.lowercase() }
            MyListSort.YEAR -> list.sortedByDescending { it.summary.year ?: 0 }
        }
    }
    val saved = tab == LibraryTab.SAVED
    val count = when (tab) {
        LibraryTab.SAVED -> list.size
        LibraryTab.PROGRESS -> going.size
        LibraryTab.DOWNLOADS -> kept.size
    }
    val heading: @Composable () -> Unit = {
        Column {
            frame.header?.invoke()
            Row(Modifier.fillMaxWidth().padding(top = if (LocalWatchTv.current) 4.dp else 18.dp), verticalAlignment = Alignment.CenterVertically) {
                OrbitPageHeading("My list", "", fonts, look, Modifier.weight(1f))
                Box {
                    var options by remember { mutableStateOf(false) }
                    OrbitRoundButton(CosmoIcons.More, "My list options", look.ink, { options = true }, bare = true, glyph = 22.dp)
                    OrbitMenu(options, { options = false }, fonts = fonts, look = look, header = "My list", items = buildList {
                        if (saved && count > 0 && !selecting) add(OrbitMenuItem("Select", "Remove several titles", CosmoIcons.Check) { selecting = true })
                        add(OrbitMenuItem("Playlists", playlists.size.takeIf { it > 0 }?.toString(), CosmoIcons.List) { WatchNav.open(WatchRoute.Playlists()) })
                        add(OrbitMenuItem("Calendar", icon = CosmoIcons.Bell) { WatchNav.open(WatchRoute.Calendar) })
                        add(OrbitMenuItem("History", icon = CosmoIcons.Clock) { WatchNav.open(WatchRoute.History) })
                    })
                }
            }
            OrbitChipRow(0.dp, Modifier.padding(top = 14.dp)) {
                LibraryTab.entries.forEach { choice ->
                    WatchChoice(choice.label, choice == tab, fonts, look, Modifier.testTag("watch:list:${choice.name}")) { tab = choice }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (selecting) {
                    WatchCardChip(if (selected.isEmpty()) "Remove" else "Remove ${selected.size}", look.ink, fonts,
                        enabled = selected.isNotEmpty(), icon = CosmoIcons.Close, onClick = {
                            val gone = list.filter { it.key.value in selected }.map { it.summary }
                            gone.forEach { actions.setInMyList(it, false) }
                            selected.clear()
                            selecting = false
                            val putBack = { gone.forEach { actions.setInMyList(it, true) } }
                            if (gone.size == 1) undo?.removed(gone.single().name, putBack) else undo?.show("Removed ${gone.size} from My list", putBack)
                        })
                    Spacer(Modifier.weight(1f))
                    WatchCardChip("Done", look.ink, fonts, onClick = { selected.clear(); selecting = false })
                } else {
                    val line = if (tab == LibraryTab.DOWNLOADS) {
                        val done = kept.count { it.status == com.cosmotune.watch.WatchDownload.Status.DONE }
                        if (count == 0) "On this device" else "$done of $count ready on this device"
                    } else watchTitleCount(count)
                    Text(line, style = fonts.body, color = look.dim, modifier = Modifier.weight(1f).padding(vertical = 5.dp))
                    if (saved && list.isNotEmpty()) {
                        Box {
                            var sorting by remember { mutableStateOf(false) }
                            OrbitRoundButton(CosmoIcons.Sort, "Sort by ${sort.label}", look.dim, { sorting = true }, bare = true, size = 34.dp, glyph = 19.dp)
                            OrbitMenu(sorting, { sorting = false }, fonts = fonts, look = look, header = "Sort", items =
                                MyListSort.entries.map { value -> OrbitMenuItem(value.label, selected = value == sort) { sort = value } })
                        }
                        OrbitRoundButton(if (grid) CosmoIcons.List else CosmoIcons.Grid, if (grid) "List view" else "Grid view",
                            look.dim, { grid = !grid }, bare = true, size = 34.dp, glyph = 19.dp)
                    }
                }
            }
        }
    }
    if (tab == LibraryTab.DOWNLOADS) {
        WatchDownloadsPage(actions, fonts, look, frame, libraryHeading = heading)
        return
    }
    LazyVerticalGrid(
        watchGridCells(frame, landscape = !saved), Modifier.fillMaxSize().testTag("watch:list:results"),
        state = if (saved) savedGrid else progressGrid,
        contentPadding = frame.gridPadding(),
        horizontalArrangement = Arrangement.spacedBy(if (frame.wide) 20.dp else 13.dp),
        verticalArrangement = Arrangement.spacedBy(if (frame.wide) 23.dp else 16.dp),
    ) {
        item(key = "list:heading", span = { GridItemSpan(maxLineSpan) }) { heading() }
        if (count == 0) item(key = "list:empty", span = { GridItemSpan(maxLineSpan) }) {
            WatchMessage("My list", if (saved) "Nothing saved yet" else "Nothing in progress",
                if (saved) "Add a film or series to My list to keep it here." else "Start a film or episode to pick it up here later.",
                fonts, look, action = "Browse titles", onAction = { WatchNav.go(WatchTab.FILMS) })
        }
        if (!saved) {
            itemsIndexed(going, key = { _, item -> "resume:" + item.key.value }) { _, item ->
                ContinueCard(item, fonts, look, actions)
            }
        } else {
            itemsIndexed(shown, key = { _, entry -> entry.key.value }, span = if (grid) null else ({ _, _ -> GridItemSpan(maxLineSpan) })) { _, entry ->
                val s = entry.summary
                val returning = watchReturnFocus(returnTitle == entry.key.value) { returnTitle = null }
                val local = s.aliasKeys().any { it in device }
                val availability = androidx.compose.runtime.key(profile, revision, s, local) {
                    androidx.compose.runtime.produceState<String?>(null) {
                        if (local) value = if (s.type == com.cosmotune.watch.model.TitleType.SERIES) "Episodes downloaded" else "Downloaded"
                        else {
                            // Skip cards the viewer scrolls past, and let the repository limit simultaneous lookups.
                            kotlinx.coroutines.delay(220)
                            value = actions.repository.savedAvailability(s)
                        }
                    }.value
                }
                val progress = s.aliasKeys().firstNotNullOfOrNull { watched[it] }
                val picked = entry.key.value in selected
                val open = {
                    if (selecting) {
                        if (picked) selected.remove(entry.key.value) else selected.add(entry.key.value)
                        Unit
                    } else {
                        returnTitle = entry.key.value
                        actions.open(s)
                    }
                }
                val how = progress?.fraction?.takeIf { it > 0f }
                if (grid) Box {
                    WatchPoster(s, fonts, look, modifier = returning, progress = how, showSaved = !selecting, availability = availability, onClick = open)
                    if (selecting) PickMark(picked, look, Modifier.align(Alignment.TopEnd).padding(6.dp))
                } else com.cosmotune.ui.orbit.WatchRowFrame(look, modifier = returning, height = maxOf(72.dp,
                    with(androidx.compose.ui.platform.LocalDensity.current) { (if (availability == null) 40.sp else 58.sp).toDp() + 14.dp }), onClick = open) {
                    val line = progress?.remainingMs?.takeIf { it > 0 }?.let(::leftText) ?: posterLine(s)
                    com.cosmotune.ui.orbit.WatchPicture(s.backdropUrl ?: s.posterUrl, s.key.value, Modifier.size(104.dp, 58.dp), radius = 12.dp)
                    Column(Modifier.weight(1f)) {
                        Text(s.name, style = fonts.title.copy(fontSize = 14.5.sp, lineHeight = 18.sp), color = look.ink, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(line, style = fonts.body.copy(fontSize = 12.5.sp, lineHeight = 16.sp), color = look.dim, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                        if (availability != null) Text(availability, style = fonts.body.copy(fontSize = 12.5.sp, lineHeight = 16.sp),
                            color = look.accent, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    if (selecting) PickMark(picked, look, Modifier.padding(end = 6.dp)) else how?.let { com.cosmotune.ui.orbit.OrbitMoon(it, look, Modifier.padding(end = 8.dp), size = 22.dp) }
                }
            }
        }
    }
}

/** Re-focus a returned keyboard/remote item once it is placed. Never steal touch or IME focus. */
@Composable
internal fun watchReturnFocus(returning: Boolean, consumed: () -> Unit): Modifier {
    if (!returning) return Modifier
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    val input = androidx.compose.ui.platform.LocalInputModeManager.current
    val tv = LocalWatchTv.current
    androidx.compose.runtime.LaunchedEffect(focus) {
        if (tv || input.inputMode == androidx.compose.ui.input.InputMode.Keyboard) {
            androidx.compose.runtime.withFrameNanos { }
            runCatching { focus.requestFocus() }
        }
        consumed()
    }
    return Modifier.focusRequester(focus)
}

/** The mark on a title while choosing several: an empty disc, or a tick once it is chosen. */
@Composable
private fun PickMark(picked: Boolean, look: OrbitLook, modifier: Modifier) {
    Box(modifier.size(26.dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (picked) look.accent else Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
        if (picked) androidx.compose.material3.Icon(CosmoIcons.Check, "Selected", tint = look.ground, modifier = Modifier.size(16.dp))
    }
}

/** What can be downloaded, said on the Downloads page and wherever a copy cannot be. */
internal const val WATCH_DOWNLOAD_RULE = "Direct files only: MP4, MKV and WebM from your servers, your add-ons and the free libraries. Live channels and HLS or DASH streams can't be downloaded."

/**
 * Downloads: the films and episodes kept on this device, newest first, with how far each has come; a finished one plays from
 * the file (no network), a stopped one starts again, and any can be removed with its file. Where new downloads are saved is set
 * in Watch settings.
 */
@Composable
internal fun WatchDownloadsPage(
    actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame, libraryHeading: (@Composable () -> Unit)? = null,
) {
    val side = frame.side
    val downloads = actions.downloads
    val list = downloads?.items?.collectAsState()?.value.orEmpty()
    val profile by actions.repository.activeProfile.collectAsState()
    val batches = downloads?.batches?.items?.collectAsState()?.value.orEmpty().filter { it.profileId == profile }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = frame.padding) {
            if (libraryHeading != null) {
                item(key = "dl:heading") { Box(Modifier.padding(horizontal = side)) { libraryHeading() } }
            } else {
                frame.header?.let { header -> item(key = "dl:header") { header() } }
                item(key = "dl:heading") {
                    val done = list.count { it.status == com.cosmotune.watch.WatchDownload.Status.DONE }
                    OrbitPageHeading("Downloads", if (list.isEmpty()) "On this device" else "On this device, $done kept", fonts, look,
                        Modifier.padding(start = side, end = side, top = if (frame.wide) 24.dp else 18.dp))
                }
            }
            if (downloads != null) itemsIndexed(batches, key = { _, batch -> "batch:" + batch.id }) { _, batch ->
                Column(Modifier.padding(horizontal = side + 6.dp)) { WatchBatchRow(batch, downloads, fonts, look) }
            }
            if (downloads == null || (list.isEmpty() && batches.isEmpty())) item(key = "dl:empty") {
                WatchMessage("Downloads", "Nothing downloaded",
                    if (downloads == null) "Downloading is not available on this device." else "Use Download on a film's player or its page to keep it here and watch it offline. $WATCH_DOWNLOAD_RULE",
                    fonts, look, Modifier.padding(horizontal = side).padding(top = 22.dp))
            } else {
                item(key = "dl:rule") {
                    androidx.compose.material3.Text(WATCH_DOWNLOAD_RULE, style = fonts.body.copy(fontSize = 12.5.sp), color = look.dim,
                        modifier = Modifier.padding(horizontal = side + 6.dp).padding(top = 14.dp))
                }
                itemsIndexed(list, key = { _, d -> "dl:" + d.id }) { _, d ->
                    DownloadRow(d, downloads, actions, fonts, look, Modifier.padding(horizontal = side).padding(top = 10.dp))
                }
            }
            if (downloads != null && downloads.canTorrent) item(key = "dl:shares") { WatchShares(downloads, actions, fonts, look, Modifier.padding(horizontal = side).padding(top = 24.dp)) }
            item(key = "dl:end") { Spacer(Modifier.height(40.dp)) }
        }
    }
}

/**
 * Sharing your own files: each file or folder being shared with its magnet link (Copy link), how much was sent and to how many
 * peers, and Stop; then "Share a file or folder" where the device has a picker. Only share what you have the right to.
 */
@Composable
private fun WatchShares(downloads: com.cosmotune.watch.WatchDownloads, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier) {
    val shares by downloads.shares.collectAsState()
    if (shares.isEmpty() && !downloads.canChooseShare) return
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        com.cosmotune.ui.orbit.OrbitLabel("Sharing your files", fonts, look.dim, Modifier.padding(start = 6.dp))
        shares.forEach { share ->
            com.cosmotune.ui.orbit.WatchRowFrame(look, height = 72.dp) {
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    androidx.compose.material3.Text(share.name, style = fonts.title, color = look.ink, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    val line = share.error ?: when {
                        share.magnet == null -> "Reading the files"
                        !share.running -> "Stopped"
                        else -> listOfNotNull("Sharing", sizeText(share.uploaded)?.let { "$it sent" }, "${share.peers} peers").joinToString(", ")
                    }
                    androidx.compose.material3.Text(line, style = fonts.body, color = look.dim, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                androidx.compose.foundation.layout.Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    share.magnet?.let { magnet ->
                        com.cosmotune.ui.orbit.WatchCardChip("Copy link", look.ink, fonts, onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(magnet)) })
                    }
                    com.cosmotune.ui.orbit.WatchRoundButton(com.cosmotune.ui.components.CosmoIcons.Close, "Stop sharing ${share.name}", look, onClick = { downloads.stopShare(share.id) }, size = 36.dp)
                }
            }
        }
        if (downloads.canChooseShare) com.cosmotune.ui.orbit.WatchCardChip("Share a file or folder", look.ink, fonts, icon = com.cosmotune.ui.components.CosmoIcons.Share,
            onClick = { actions.launch { downloads.chooseAndShare() } })
        androidx.compose.material3.Text("Makes a magnet link to send. It works while Cosmotune is open and sharing. Only share what you have the right to.",
            style = fonts.body.copy(fontSize = 12.5.sp), color = look.dim, modifier = Modifier.padding(start = 6.dp))
    }
}

/** "43% · 2.1 MB/s · 4 min left · 12 peers" while a torrent downloads; "Sharing · 1.2 GB sent · 5 peers" while it is shared. */
internal fun torrentLine(d: com.cosmotune.watch.WatchDownload): String? {
    val t = d.torrent ?: return null
    return when {
        t.seeding -> listOfNotNull("Sharing", sizeText(t.uploaded)?.let { "$it sent" }, "${t.peers} peers").joinToString(", ")
        d.status == com.cosmotune.watch.WatchDownload.Status.DOWNLOADING -> listOfNotNull(
            d.fraction?.let { "${(it * 100).toInt()}%" } ?: "Finding peers",
            t.rate.takeIf { it > 0 }?.let { "${sizeText(it) ?: "${it / 1000} kB"}/s" },
            d.secondsLeft?.let { if (it >= 3600) "${it / 3600} h ${(it % 3600) / 60} min left" else "${(it + 59) / 60} min left" },
            "${t.peers} peers",
        ).joinToString(", ")
        else -> null
    }
}

@Composable
private fun DownloadRow(d: com.cosmotune.watch.WatchDownload, downloads: com.cosmotune.watch.WatchDownloads, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, modifier: Modifier) {
    val done = d.status == com.cosmotune.watch.WatchDownload.Status.DONE
    // A torrent's folder plays its first video; the others are in its ⋯ menu.
    val videos = if (done && d.torrent != null) downloads.torrentVideos(d) else emptyList()
    val playFile: (java.io.File) -> Unit = { f -> d.target?.let { t -> WatchNav.open(WatchRoute.Play(t, d.summary, downloads.streamOf(d, f))) } }
    val play = { if (d.torrent != null) videos.firstOrNull()?.let(playFile) else d.target?.let { t -> WatchNav.open(WatchRoute.Play(t, d.summary, downloads.streamOf(d))) }; Unit }
    com.cosmotune.ui.orbit.WatchRowFrame(look, modifier, height = 84.dp, onClick = if (done) play else null) {
        // The poster kept with the download shows with no connection.
        com.cosmotune.ui.orbit.WatchPicture(downloads.posterOf(d) ?: d.summary?.backdropUrl ?: d.summary?.posterUrl, d.key.value, Modifier.padding(start = 4.dp).size(96.dp, 56.dp), radius = 14.dp)
        Column(Modifier.weight(1f)) {
            androidx.compose.material3.Text(d.title, style = fonts.title, color = look.ink, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            val status = when (d.status) {
                com.cosmotune.watch.WatchDownload.Status.DONE -> torrentLine(d) ?: listOfNotNull(d.line, sizeText(d.totalBytes ?: d.bytes)).joinToString(", ")
                com.cosmotune.watch.WatchDownload.Status.DOWNLOADING -> torrentLine(d)?.let { "Downloading, $it" } ?: ("Downloading, " + (d.fraction?.let { "${(it * 100).toInt()}%" } ?: sizeText(d.bytes)))
                com.cosmotune.watch.WatchDownload.Status.FAILED -> d.error ?: "Stopped"
                com.cosmotune.watch.WatchDownload.Status.PAUSED -> "Paused, " + (sizeText(d.bytes) ?: "Ready to resume")
            }
            androidx.compose.material3.Text(status, style = fonts.body, color = look.dim, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (d.status == com.cosmotune.watch.WatchDownload.Status.DOWNLOADING) {
                com.cosmotune.ui.orbit.OrbitProgressLine({ d.fraction ?: 0f }, look.accent, Modifier.padding(top = 6.dp, end = 12.dp))
            }
        }
        when (d.status) {
            com.cosmotune.watch.WatchDownload.Status.DONE -> com.cosmotune.ui.orbit.WatchCardChip("Play", look.ink, fonts, onClick = play, icon = com.cosmotune.ui.components.CosmoIcons.Play,
                enabled = d.torrent == null || videos.isNotEmpty())
            com.cosmotune.watch.WatchDownload.Status.FAILED, com.cosmotune.watch.WatchDownload.Status.PAUSED -> com.cosmotune.ui.orbit.WatchCardChip("Resume", look.ink, fonts, onClick = {
                if (!downloads.retry(d.id)) d.summary?.let { actions.open(it) }
            })
            com.cosmotune.watch.WatchDownload.Status.DOWNLOADING -> com.cosmotune.ui.orbit.WatchCardChip("Pause", look.ink, fonts, onClick = { actions.launch { downloads.pause(d.id) } })
        }
        if (done) Box {
            // A finished download's menu: its other videos, sharing it, and removing it.
            var menu by remember { mutableStateOf(false) }
            com.cosmotune.ui.orbit.WatchRoundButton(com.cosmotune.ui.components.CosmoIcons.More, "More for ${d.title}", look, onClick = { menu = true }, size = 36.dp)
            com.cosmotune.ui.orbit.OrbitMenu(menu, { menu = false }, fonts = fonts, look = look, header = d.title, width = 300.dp, items = buildList {
                if (videos.size > 1) videos.forEach { f -> add(com.cosmotune.ui.orbit.OrbitMenuItem(f.name, sizeText(f.length()), com.cosmotune.ui.components.CosmoIcons.Play) { playFile(f) }) }
                val t = d.torrent
                when {
                    t?.seeding == true -> add(com.cosmotune.ui.orbit.OrbitMenuItem("Stop sharing", "The files stay", com.cosmotune.ui.components.CosmoIcons.Close) { actions.launch { downloads.stopSharing(d.id) } })
                    t != null && downloads.canTorrent -> add(com.cosmotune.ui.orbit.OrbitMenuItem("Share again", "For the time set in Watch settings", com.cosmotune.ui.components.CosmoIcons.Share) { downloads.shareAgain(d.id) })
                    downloads.canTorrent -> add(com.cosmotune.ui.orbit.OrbitMenuItem("Share as a torrent", "Makes a magnet link to send", com.cosmotune.ui.components.CosmoIcons.Share) {
                        runCatching { downloads.share(downloads.fileOf(d)) }
                    })
                }
                add(com.cosmotune.ui.orbit.OrbitMenuItem("Remove", "Deletes the file from this device", com.cosmotune.ui.components.CosmoIcons.Close) { downloads.remove(d.id) })
            })
        } else com.cosmotune.ui.orbit.WatchRoundButton(com.cosmotune.ui.components.CosmoIcons.Close, "Stop ${d.title}", look, onClick = { downloads.remove(d.id) }, size = 36.dp)
    }
}

/** "1.4 GB", "820 MB". */
internal fun sizeText(bytes: Long?): String? = when {
    bytes == null || bytes <= 0 -> null
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    else -> "${(bytes / 1_000_000).coerceAtLeast(1)} MB"
}
