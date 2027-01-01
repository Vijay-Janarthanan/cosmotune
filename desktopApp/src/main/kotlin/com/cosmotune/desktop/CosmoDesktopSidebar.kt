package com.cosmotune.desktop

import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CollectionsBookmark
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material.icons.outlined.Radio
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.blocks.CosmoSearchField
import com.cosmotune.ui.orbit.OrbitNavChip
import com.cosmotune.ui.orbit.OrbitSidebar
import cosmotune.desktopapp.generated.resources.logo_mark
import com.cosmotune.ui.orbit.OrbitNavPlaylist
import com.cosmotune.ui.orbit.OrbitNavRoomCard
import com.cosmotune.ui.orbit.OrbitNavSectionLabel
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.theme.LocalCosmoType
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.desktop.DesktopPlatform
import com.cosmotune.music.desktop.DesktopPlaylist
import com.cosmotune.music.desktop.DesktopStrings
import com.cosmotune.music.desktop.DesktopTitleBarDragArea
import com.cosmotune.music.desktop.DesktopTitleBarSetting
import com.cosmotune.music.desktop.DesktopWindowButtons
import kotlinx.coroutines.yield

/**
 * One row of the sidebar's navigation: its two icons (the second while it is [selected]), its [label], an [aside] at the end (the
 * queued downloads) and what a click does.
 */
@Immutable
internal data class CosmoDesktopNavItem(
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val label: String,
    val selected: Boolean,
    val aside: String? = null,
    val onClick: () -> Unit,
)

/** One playlist of the sidebar's library list: a cover (a queue glyph on a tonal tile without one), a name and a line under it. */
@Immutable
internal data class CosmoDesktopPlaylistItem(
    val title: String,
    val subtitle: String?,
    val imageUrl: String?,
    val selected: Boolean,
    val onClick: () -> Unit,
)

/**
 * The desktop's sidebar: a panel that floats over the page ([OrbitSidebar]), the same in every mode. From the top: Cosmotune's name
 * (and the window's caption when the application draws its own frame), the six modes in one pill, the search field ("Ctrl K" outside
 * macOS), the [nav] pages, "Playlists" with the [playlists], the room card while a room is joined, and Settings at the foot. The
 * player bar floats beside it, never under it.
 *
 * It does what the old sidebar did with the same inputs: the field takes the focus when [focusSearch] is set (then says so with
 * [onSearchFocused]) and gets it back when the window comes back to the front. While Settings is open ([settingsSelected]) no
 * other row shows as selected: the old sidebar lit both.
 *
 * While the mode is Video ([com.cosmotune.video.host.desktopVideoShown]) the whole sidebar is Video's (`VideoDesktopSidebar`), which
 * gets the same window caption this one would have drawn; the arguments for Music's rows are not used.
 */
@Composable
internal fun CosmoDesktopSidebar(
    nav: List<CosmoDesktopNavItem>,
    playlists: List<CosmoDesktopPlaylistItem>,
    settingsSelected: Boolean,
    onOpenSettings: () -> Unit,
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    focusSearch: Boolean,
    onSearchFocused: () -> Unit,
    onModeNavigate: () -> Unit = {},
) {
    if (com.cosmotune.video.host.desktopVideoShown()) return VideoSidebar(focusSearch, onSearchFocused, onModeNavigate)
    if (com.cosmotune.video.host.desktopWatchShown()) return WatchSidebar(onModeNavigate)
    if (com.cosmotune.video.host.desktopMangaShown() || com.cosmotune.video.host.desktopPodioShown()) {
        // Podio, Read and Manga keep the shape of Music's and Video's sidebar: the window caption, the mode chip, then rows.
        val podio = com.cosmotune.video.host.desktopPodioShown()
        val podioTab by com.cosmotune.ui.blocks.ModeNav.podioTab.collectAsState()
        val podioSaved by com.cosmotune.ui.blocks.ModeNav.podioSaved.collectAsState()
        val mangaTab by com.cosmotune.ui.blocks.ModeNav.mangaTab.collectAsState()
        // Search is the first row under the mode chip, in every mode; while it is open no other row is lit.
        val searchNav = if (podio) com.cosmotune.ui.blocks.ModeNav.podioSearch else com.cosmotune.ui.blocks.ModeNav.mangaSearch
        val searchOpen by searchNav.open.collectAsState()
        OrbitSidebar(head = { SidebarHead() }) {
            Column(verticalArrangement = Arrangement.spacedBy(NAV_LIST_GAP)) {
                OrbitNavRow(CosmoIcons.Search, DesktopStrings["search", "Search"], null, searchOpen) {
                    onModeNavigate()
                    searchNav.tap()
                }
                if (podio) {
                    fun go(tab: String, saved: Boolean) {
                        onModeNavigate()
                        searchNav.open.value = false
                        com.cosmotune.ui.blocks.ModeNav.podioDetail.value = false
                        if (podioTab == tab && podioSaved == saved) searchNav.reselects.tryEmit(tab)
                        com.cosmotune.ui.blocks.ModeNav.podioTab.value = tab
                        com.cosmotune.ui.blocks.ModeNav.podioSaved.value = saved
                    }
                    // Podio's five sections: Home, Radio, the Globe, Shows and Saved. The older names still light their rows.
                    val lit = when {
                        searchOpen -> ""
                        podioSaved || podioTab == "Following" || podioTab == "Episodes" || podioTab == "Library" -> "Shows"
                        podioTab == "Podcasts" -> "Home"
                        podioTab == "Downloads" -> "Saved"
                        else -> podioTab
                    }
                    OrbitNavRow(com.cosmotune.ui.components.CosmoIcons.Home, "Home", null, lit == "Home") { go("Home", false) }
                    OrbitNavRow(androidx.compose.material.icons.Icons.Outlined.Radio, "Radio", null, lit == "Radio") { go("Radio", false) }
                    OrbitNavRow(androidx.compose.material.icons.Icons.Outlined.Public, "Globe", null, lit == "Globe") { go("Globe", false) }
                    OrbitNavRow(androidx.compose.material.icons.Icons.Outlined.Podcasts, "Shows", null, lit == "Shows") { go("Shows", false) }
                    OrbitNavRow(com.cosmotune.ui.components.CosmoIcons.Download, "Saved", null, lit == "Saved") { go("Saved", false) }
                } else {
                    // Manga's pages and Read's as the sidebar's rows; the page listens to the same channel.
                    val read = com.cosmotune.ui.theme.LocalCosmoShell.current?.settings?.mode?.collectAsState()?.value == com.cosmotune.design.AppMode.READ
                    fun go(tab: String) {
                        onModeNavigate()
                        searchNav.open.value = false
                        if (mangaTab == tab) searchNav.reselects.tryEmit(tab)
                        com.cosmotune.ui.blocks.ModeNav.mangaTab.value = tab
                    }
                    val lit = if (searchOpen) "" else mangaTab
                    OrbitNavRow(com.cosmotune.ui.components.CosmoIcons.Home, "Home", null, lit == "Home") { go("Home") }
                    if (read) {
                        OrbitNavRow(androidx.compose.material.icons.Icons.Outlined.Explore, "Browse", null, lit == "Browse") { go("Browse") }
                        OrbitNavRow(androidx.compose.material.icons.Icons.Outlined.CollectionsBookmark, "Shelves", null, lit == "Shelves") { go("Shelves") }
                        OrbitNavRow(androidx.compose.material.icons.Icons.Outlined.BookmarkBorder, "Notes", null, lit == "Notes") { go("Notes") }
                        OrbitNavRow(androidx.compose.material.icons.Icons.Outlined.Headphones, "Listen", null, lit == "Listen") { go("Listen") }
                    } else {
                        OrbitNavRow(com.cosmotune.ui.components.CosmoIcons.Bell, "Updates", null, lit == "Updates") { go("Updates") }
                        OrbitNavRow(androidx.compose.material.icons.Icons.Outlined.Explore, "Sources", null, lit == "Sources") { go("Sources") }
                        OrbitNavRow(androidx.compose.material.icons.Icons.Outlined.CollectionsBookmark, "Library", null, lit == "Library") { go("Library") }
                        OrbitNavRow(com.cosmotune.ui.components.CosmoIcons.Replay, "History", null, lit == "History") { go("History") }
                        OrbitNavRow(com.cosmotune.ui.components.CosmoIcons.Settings, "All sources", null, lit == "All sources") { go("All sources") }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            OrbitNavRoomCard(Modifier.padding(top = 8.dp))
            SettingsRow()
        }
        return
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focusSearch) { if (focusSearch) { runCatching { focusRequester.requestFocus() }; onSearchFocused() } }
    val windowInfo = LocalWindowInfo.current
    var searchFocused by remember { mutableStateOf(false) }
    var restoreSearchFocus by remember { mutableStateOf(false) }
    LaunchedEffect(windowInfo.isWindowFocused) {
        if (!windowInfo.isWindowFocused) {
            restoreSearchFocus = searchFocused
        } else if (restoreSearchFocus) {
            // Let the desktop window finish its activation before asking Compose to put the native text input target back in focus.
            yield()
            runCatching { focusRequester.requestFocus() }
            restoreSearchFocus = false
        }
    }

    OrbitSidebar(head = { SidebarHead() }) {
        CosmoSearchField(
            query = query,
            onQueryChange = onQueryChange,
            onSubmit = onSearch,
            placeholder = DesktopStrings["search", "Search"],
            focusRequester = focusRequester,
            height = SEARCH_HEIGHT,
            keyHint = if (DesktopPlatform.isMac) null else "Ctrl K",
            onFocusChanged = { searchFocused = it },
        )
        Spacer(Modifier.height(SECTION_GAP))
        Column(verticalArrangement = Arrangement.spacedBy(NAV_LIST_GAP)) {
            nav.forEach { item ->
                val selected = item.selected && !settingsSelected
                OrbitNavRow(if (selected) item.selectedIcon else item.icon, item.label, item.aside, selected, item.onClick)
            }
        }
        Spacer(Modifier.height(SECTION_GAP))
        OrbitNavSectionLabel("Playlists", Modifier.padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 6.dp))
        val keys = remember(playlists) { stableKeys(playlists.map { it.title }) }
        // A focused row's ring lies outside it: the list is wider than its column by the room the ring needs, and its content is inset by the same.
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f).bleed(RING_ROOM),
            contentPadding = PaddingValues(horizontal = RING_ROOM, vertical = RING_ROOM),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (playlists.isEmpty()) {
                item(key = "empty") {
                    // The line and its button share the rows' 12 dp start, with a full step of air between them.
                    androidx.compose.foundation.layout.Column(
                        Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp),
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(EMPTY_GAP),
                    ) {
                        Text(
                            text = DesktopStrings["d_sidebar_no_playlists", "Your playlists will appear here"],
                            style = LocalCosmoType.current.body().copy(fontSize = EMPTY_SP.sp, lineHeight = EMPTY_SP.sp * 1.4f),
                            color = Color(LocalCosmoColors.current.palette.textTertiary),
                        )
                        nav.firstOrNull { it.icon == com.cosmotune.ui.components.CosmoIcons.Library }?.let { library ->
                            com.cosmotune.ui.components.CosmoButton(
                                text = DesktopStrings["d_sidebar_open_library", "Open Library"],
                                onClick = library.onClick,
                                kind = com.cosmotune.ui.components.CosmoButtonKind.QUIET,
                                size = com.cosmotune.ui.components.CosmoButtonSize.SMALL,
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(playlists, key = { index, _ -> keys[index] }) { _, playlist ->
                    OrbitNavPlaylist(playlist.title, playlist.subtitle, playlist.imageUrl, playlist.selected, playlist.onClick)
                }
            }
        }
        // While a room is joined, Home's indigo room card, small, at the foot (it draws nothing outside a room).
        OrbitNavRoomCard(Modifier.padding(top = 8.dp))
        Spacer(Modifier.height(6.dp))
        OrbitNavRow(CosmoIcons.Settings, DesktopStrings["settings", "Settings"], null, settingsSelected, onOpenSettings)
    }
}

/**
 * Watch's sidebar (board, every section): the mode chip, then Home, Films, Series, Live TV, Search, My list and Downloads as chips,
 * and under "Sources" the Plugins chip with how many are on. The page listens to [com.cosmotune.ui.watch.WatchNav].
 */
@Composable
private fun WatchSidebar(onModeNavigate: () -> Unit) {
    val tab by com.cosmotune.ui.watch.WatchNav.tab.collectAsState()
    val stack by com.cosmotune.ui.watch.WatchNav.stack.collectAsState()
    val repository = com.cosmotune.ui.watch.LocalWatchRepository.current ?: androidx.compose.runtime.remember { DesktopWatch.repository.also(com.cosmotune.ui.watch.WatchBackend::install) }
    val plugins by repository.plugins.collectAsState()
    // A page opened over a tab lights the tab it was opened from, as the board's film page lights Films.
    val lit = if (stack.isEmpty()) tab else stack.firstNotNullOfOrNull { (it as? com.cosmotune.ui.watch.WatchRoute.Page)?.summary?.type }
        ?.let { if (it == com.cosmotune.watch.model.TitleType.SERIES) com.cosmotune.ui.watch.WatchTab.SERIES else com.cosmotune.ui.watch.WatchTab.FILMS } ?: tab
    OrbitSidebar(head = { SidebarHead() }) {
        Column(verticalArrangement = Arrangement.spacedBy(NAV_LIST_GAP)) {
            fun go(t: com.cosmotune.ui.watch.WatchTab) {
                onModeNavigate()
                com.cosmotune.ui.watch.WatchNav.go(t)
            }
            val icons = androidx.compose.material.icons.Icons.Outlined
            OrbitNavRow(CosmoIcons.Search, "Search", null, lit == com.cosmotune.ui.watch.WatchTab.SEARCH) {
                onModeNavigate()
                com.cosmotune.ui.watch.WatchNav.tapSearch()
            }
            OrbitNavRow(CosmoIcons.Home, "Home", null, lit == com.cosmotune.ui.watch.WatchTab.HOME) { go(com.cosmotune.ui.watch.WatchTab.HOME) }
            OrbitNavRow(CosmoIcons.Grid, "Browse", null,
                lit == com.cosmotune.ui.watch.WatchTab.FILMS || lit == com.cosmotune.ui.watch.WatchTab.SERIES) {
                go(com.cosmotune.ui.watch.WatchTab.FILMS)
            }
            OrbitNavRow(icons.LiveTv, "Live TV", null, lit == com.cosmotune.ui.watch.WatchTab.LIVE) { go(com.cosmotune.ui.watch.WatchTab.LIVE) }
            OrbitNavRow(icons.BookmarkBorder, "My list", null, lit == com.cosmotune.ui.watch.WatchTab.MY_LIST) { go(com.cosmotune.ui.watch.WatchTab.MY_LIST) }
            OrbitNavRow(CosmoIcons.Download, "Downloads", null, lit == com.cosmotune.ui.watch.WatchTab.DOWNLOADS) { go(com.cosmotune.ui.watch.WatchTab.DOWNLOADS) }
            // Where the films and channels come from, and how many of them are on.
            OrbitNavRow(icons.Extension, "Sources", "${plugins.count { it.enabled }} on", lit == com.cosmotune.ui.watch.WatchTab.PLUGINS) { go(com.cosmotune.ui.watch.WatchTab.PLUGINS) }
        }
        Spacer(Modifier.weight(1f))
        OrbitNavRoomCard(Modifier.padding(top = 8.dp))
        SettingsRow()
    }
}

/** Settings at the foot of every mode's sidebar, opened at the mode's own page. */
@Composable
private fun SettingsRow() {
    val open = com.cosmotune.ui.settings.LocalOpenCommonSettings.current ?: return
    val mode = com.cosmotune.ui.theme.LocalCosmoShell.current?.settings?.mode?.collectAsState()?.value
    Spacer(Modifier.height(6.dp))
    OrbitNavRow(CosmoIcons.Settings, DesktopStrings["settings", "Settings"], null, false) { open(com.cosmotune.ui.settings.settingsCategoryOf(mode) ?: com.cosmotune.ui.settings.SettingsCategory.ALL) }
}

/**
 * The head of the sidebar: Cosmotune's mark and name. When the application draws its own window frame it is also where the window is
 * taken hold of, with macOS's three buttons over it.
 */
@Composable
private fun SidebarHead() {
    val titleBarEnabled by DesktopTitleBarSetting.enabled.collectAsState()
    val name: @Composable () -> Unit = {
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth().height(NAME_HEIGHT).padding(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CosmotuneMark()
            Text("Cosmotune", style = com.cosmotune.ui.orbit.orbitFonts().section.copy(fontSize = 17.sp), color = com.cosmotune.ui.orbit.orbitLook().ink, maxLines = 1)
        }
    }
    if (DesktopPlatform.drawsOwnWindowFrame && !titleBarEnabled) {
        DesktopTitleBarDragArea(Modifier.fillMaxWidth()) {
            Column {
                if (DesktopPlatform.isMac) Box(Modifier.height(CAPTION_HEIGHT).padding(start = 6.dp), contentAlignment = Alignment.CenterStart) { DesktopWindowButtons() }
                name()
            }
        }
    } else {
        name()
    }
}

/** Cosmotune's mark, 28 by 18 dp: apricot as drawn on the dark theme; on the light one the brand's ink, where apricot hardly shows. */
@Composable
internal fun CosmotuneMark() {
    androidx.compose.foundation.Image(
        painter = org.jetbrains.compose.resources.painterResource(cosmotune.desktopapp.generated.resources.Res.drawable.logo_mark),
        contentDescription = null,
        modifier = Modifier.size(width = 28.dp, height = 18.dp),
        colorFilter = if (LocalCosmoColors.current.dark) null else androidx.compose.ui.graphics.ColorFilter.tint(Color(com.cosmotune.CosmoBrand.INK)),
    )
}

/**
 * Video's sidebar in this one's place, under the same head. It may fold to a rail only when the window's caption is not in it: the
 * buttons and the drag area need the width.
 */
@Composable
private fun VideoSidebar(focusSearch: Boolean, onSearchFocused: () -> Unit, onModeNavigate: () -> Unit) {
    val titleBarEnabled by DesktopTitleBarSetting.enabled.collectAsState()
    com.cosmotune.video.ui.desktop.VideoDesktopSidebar(
        onNavigate = onModeNavigate,
        focusSearch = focusSearch,
        onSearchFocused = onSearchFocused,
        head = HEAD,
        canFold = !(DesktopPlatform.drawsOwnWindowFrame && !titleBarEnabled),
    )
}

/** [SidebarHead] as the lambda that Video's sidebar takes, made once. */
private val HEAD: @Composable () -> Unit = { SidebarHead() }

/**
 * The sidebar's list of playlists: the account's first (selected while that page is open), then the ones kept on this computer.
 * An account playlist is selected and opened as the old sidebar did it, by the id of the open collection.
 */
internal fun cosmoSidebarPlaylists(
    accountPlaylists: List<ShelfItem>,
    localPlaylists: List<DesktopPlaylist>,
    openedCollectionId: String?,
    onOpenAccountPlaylist: (ShelfItem) -> Unit,
    onOpenLocalPlaylist: (DesktopPlaylist) -> Unit,
): List<CosmoDesktopPlaylistItem> =
    accountPlaylists.map { playlist ->
        CosmoDesktopPlaylistItem(
            title = playlist.title,
            subtitle = playlist.subtitle.takeIf { it.isNotBlank() },
            imageUrl = playlist.thumbnailUrl,
            selected = openedCollectionId == playlist.browseId,
            onClick = { onOpenAccountPlaylist(playlist) },
        )
    } + localPlaylists.map { playlist ->
        CosmoDesktopPlaylistItem(
            title = playlist.title,
            subtitle = songCount(playlist.songs.size),
            imageUrl = playlist.songs.firstOrNull()?.thumbnailUrl,
            selected = openedCollectionId == playlist.id,
            onClick = { onOpenLocalPlaylist(playlist) },
        )
    }

private fun songCount(count: Int): String? = when (count) {
    0 -> null
    1 -> DesktopStrings.format("d_sidebar_one_song", count, fallback = "%1\$d song")
    else -> DesktopStrings.format("d_sidebar_n_songs", count, fallback = "%1\$d songs")
}

/** One key per row that stays with its playlist: its name, with a number after the second row of the same name. */
internal fun stableKeys(titles: List<String>): List<String> {
    val seen = HashMap<String, Int>()
    return titles.map { title ->
        val times = (seen[title] ?: 0) + 1
        seen[title] = times
        if (times == 1) title else "$title#$times"
    }
}

// ---- Rows --------------------------------------------------------------------------------------------------------------------

/** A page of the navigation: the kit's row ([OrbitNavChip]), the selected one on the chip fill. */
@Composable
private fun OrbitNavRow(icon: ImageVector, label: String, aside: String?, selected: Boolean, onClick: () -> Unit) {
    OrbitNavChip(icon, label, selected, onClick, aside = aside)
}

/** Lays [content] out [by] wider on each side than its parent allows, and places it back: room for a focus ring inside a scrolling list's clip. */
private fun Modifier.bleed(by: Dp): Modifier = layout { measurable, constraints ->
    val extra = by.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-by.roundToPx(), 0) }
}

private val SEARCH_HEIGHT = 38.dp
private val SECTION_GAP = 12.dp
private val CAPTION_HEIGHT = 34.dp
private val NAME_HEIGHT = 48.dp
private val NAV_LIST_GAP = 2.dp
private const val EMPTY_SP = 13f
/** Air between the empty playlists line and its button. */
private val EMPTY_GAP = 14.dp
private val RING_ROOM = 6.dp
