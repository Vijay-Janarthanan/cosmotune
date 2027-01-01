package com.cosmotune.ui

import com.cosmotune.theme.layered
import com.cosmotune.ui.theme.cosmoAmbientGround
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.cosmotune.listening.ListeningStore
import com.cosmotune.listening.ReleaseNotice
import com.cosmotune.music.data.model.*
import com.cosmotune.music.data.settings.LibrarySort
import com.cosmotune.music.data.settings.LibraryViewType
import com.cosmotune.music.ui.AppUi
import com.cosmotune.music.ui.AppUiHost
import com.cosmotune.music.ui.player.PlayerHost
import com.cosmotune.music.ui.player.PlayerPlatform
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.home.OrbitHome
import com.cosmotune.ui.home.HomeQuickLink
import com.cosmotune.ui.library.CosmoLibrary
import com.cosmotune.ui.orbit.OrbitArtistPage
import com.cosmotune.ui.search.CosmoBrowsePage
import com.cosmotune.ui.search.CosmoSearch
import com.cosmotune.ui.listening.CosmoReleasesPage
import com.cosmotune.ui.pages.CosmoArtistPage
import com.cosmotune.ui.pages.CosmoReleasePage
import com.cosmotune.ui.theme.*
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Music screens with original fixtures, drawn at phone width in the dark, AMOLED and light palettes, written under build/music-review. */
@OptIn(ExperimentalMaterial3Api::class)
class MusicVisualReviewTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temporary = TemporaryFolder()

    private fun cover(name: String, r: Int, g: Int, b: Int): String {
        val image = BufferedImage(320, 320, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().let {
            it.color = java.awt.Color(r, g, b); it.fillRect(0, 0, 320, 320)
            it.color = java.awt.Color(minOf(r + 60, 255), minOf(g + 60, 255), minOf(b + 60, 255)); it.fillOval(60, 60, 200, 200)
            it.dispose()
        }
        return temporary.newFile("$name.png").also { ImageIO.write(image, "png", it) }.path
    }

    private fun hosts(block: () -> Unit) {
        val playerField = PlayerPlatform::class.java.getDeclaredField("installed").apply { isAccessible = true }
        val uiField = AppUi::class.java.getDeclaredField("installed").apply { isAccessible = true }
        val previousPlayer = playerField.get(null); val previousUi = uiField.get(null)
        AppUi.install(object : AppUiHost {
            override val swipeToPlayNext = MutableStateFlow(false)
            override val homeRecentsViewType = MutableStateFlow(LibraryViewType.entries.first())
            override fun setHomeRecentsViewType(value: LibraryViewType) { homeRecentsViewType.value = value }
            override val pinnedPlaylists = MutableStateFlow(emptyList<String>())
            override val librarySort = MutableStateFlow(LibrarySort.entries.first())
            @Composable override fun downloadedIds() = emptySet<String>()
        })
        PlayerPlatform.install(java.lang.reflect.Proxy.newProxyInstance(PlayerHost::class.java.classLoader, arrayOf(PlayerHost::class.java)) { _, method, args ->
            when (method.name) {
                "rememberRemoteArtworkUrl" -> (args?.getOrNull(0) as? Song)?.thumbnailUrl
                "getSettings" -> java.lang.reflect.Proxy.newProxyInstance(com.cosmotune.music.ui.player.PlayerSettingsSource::class.java.classLoader, arrayOf(com.cosmotune.music.ui.player.PlayerSettingsSource::class.java)) { _, _, _ -> MutableStateFlow(false) }
                else -> error("Unexpected ${method.name}")
            }
        } as PlayerHost)
        try { block() } finally { playerField.set(null, previousPlayer); uiField.set(null, previousUi) }
    }

    private fun page(palette: CosmoPaletteState, dark: Boolean, width: androidx.compose.ui.unit.Dp = 390.dp, height: androidx.compose.ui.unit.Dp = 844.dp, content: @Composable () -> Unit) {
        compose.setContent {
            val colors = remember { CosmoColors::class.java.getConstructor(CosmoPaletteState::class.java).newInstance(palette) }
            val type = rememberCosmoType()
            MaterialTheme(colorScheme = colors.palette.toColorScheme(if (dark) androidx.compose.material3.darkColorScheme() else androidx.compose.material3.lightColorScheme()), typography = type.toMaterialTypography(MaterialTheme.typography)) {
                CompositionLocalProvider(LocalCosmoColors provides colors, LocalCosmoType provides type, LocalReducedMotion provides true) {
                    Box(Modifier.size(width, height).testTag("music:review").cosmoAmbientGround()) { content() }
                }
            }
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        val file = File("../build/music-review/$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(compose.onNodeWithTag("music:review").captureToImage().toAwtImage(), "png", file)
    }

    private fun items(prefix: String, count: Int, art: List<String>, songs: Boolean = false) = List(count) { i ->
        ShelfItem("$prefix ${i + 1} with a title long enough to wrap", "Fixture artist", art[i % art.size], if (songs) "v$prefix$i" else null, if (songs) null else "MPRE$prefix$i")
    }

    private fun tracks(art: String) = List(8) { i -> Song("v$i", "Track number ${i + 1}", "Fixture artist", art, durationText = "3:0$i") }

    @Test fun musicScreensAtPhoneWidth() = hosts {
        val art = listOf(cover("a", 142, 68, 58), cover("b", 44, 96, 120), cover("c", 90, 120, 60), cover("d", 110, 70, 130))
        for ((name, palette, dark) in listOf(
            Triple("dark", OneTestPalette.dark(), true), Triple("light", OneTestPalette.light(), false), Triple("cover", OneTestPalette.cover(), true),
            Triple("wide", OneTestPalette.cover(), true),
        )) {
            if (name == "wide") page(palette, dark, 1100.dp, 760.dp) { HomeFixture(art) } else page(palette, dark) { HomeFixture(art) }
            capture("home-$name")
        }
    }

    @Composable private fun HomeFixture(art: List<String>) {
                OrbitHome(
                    state = UiState.Success(listOf(
                        HomeShelf("Recents", items("Recent", 6, art)),
                        HomeShelf("Your mixes", items("Mix", 6, art), subtitle = "Made for you"),
                        HomeShelf("Quick picks", items("Pick", 12, art, songs = true)),
                    )),
                    listState = rememberLazyListState(),
                    onItemClick = { _, _ -> }, onRetry = {}, refreshing = false, onRefresh = {}, pullState = rememberPullToRefreshState(),
                    contentPadding = PaddingValues(top = 56.dp),
                    quickLinks = listOf(HomeQuickLink("Liked songs", CosmoIcons.Heart) {}, HomeQuickLink("Downloads", CosmoIcons.Download) {}),
                    currentSong = Song("vPick1", "Pick 2 with a title long enough to wrap", "Fixture artist", art[1]), isPlaying = true,
                )
    }

    /** The top card offering another device's song (the phone's, on the desktop), dark and light, at phone and desktop width. */
    @Test fun homeOffersAnotherDevicesSong() = hosts {
        val art = listOf(cover("a", 142, 68, 58), cover("b", 44, 96, 120), cover("c", 90, 120, 60), cover("d", 110, 70, 130))
        val phoneSong = Song("vPhone", "Fixture phone song", "Fixture Singer, Second Singer", art[0], albumName = "Fixture album")
        val offer = com.cosmotune.ui.home.ElsewhereOffer(phoneSong, "your phone", positionMs = 133_000, durationMs = 285_000, upNext = 24, onContinue = {}, onPutAside = {})
        for ((name, palette, dark) in listOf(Triple("dark", OneTestPalette.dark(), true), Triple("light", OneTestPalette.light(), false))) {
            for ((width, w, h) in listOf(Triple("phone", 390.dp, 700.dp), Triple("desktop", 1100.dp, 560.dp))) {
                page(palette, dark, w, h) {
                    CompositionLocalProvider(com.cosmotune.ui.home.LocalElsewhere provides offer) {
                        OrbitHome(
                            state = UiState.Success(listOf(HomeShelf("Quick picks", items("Pick", 12, art, songs = true)), HomeShelf("Your mixes", items("Mix", 6, art)))),
                            listState = rememberLazyListState(),
                            onItemClick = { _, _ -> }, onRetry = {}, refreshing = false, onRefresh = {}, pullState = rememberPullToRefreshState(),
                            contentPadding = PaddingValues(top = 16.dp),
                            quickLinks = listOf(HomeQuickLink("Liked songs", CosmoIcons.Heart) {}, HomeQuickLink("Downloads", CosmoIcons.Download) {}),
                        )
                    }
                }
                // The pick-up card's one mono line: where it plays, how far it got and what comes after it.
                compose.onNode(hasTestTag("music:home:hero") and hasAnyDescendant(hasText("On your phone, 2:13 / 4:45, 24 up next", substring = true)), useUnmergedTree = true).assertExists()
                compose.onNodeWithText("Fixture phone song", useUnmergedTree = true).assertExists()
                capture("home-elsewhere-$width-$name")
            }
        }
    }

    @Test fun libraryAtPhoneWidth() = hosts {
        val art = listOf(cover("a", 142, 68, 58), cover("b", 44, 96, 120))
        page(OneTestPalette.dark(), true) {
            CosmoLibrary(
                signedIn = true,
                state = UiState.Success(LibraryPage(emptyList(), emptyList(), listOf(HomeShelf("Playlists", items("Playlist", 8, art))))),
                listState = rememberLazyListState(), onShelfItemClick = {}, onShelfItemLongPress = {}, onNewPlaylist = {}, onShowAll = {},
                replay = {}, onSignIn = {}, onRetry = {}, refreshing = false, onRefresh = {}, pullState = rememberPullToRefreshState(),
                contentPadding = PaddingValues(top = 56.dp), links = emptyList(), deviceItems = emptyList(), sourceShelves = emptyList(),
            )
        }
        capture("library-dark")
    }

    /** Orbit's Search results, the Explore tiles and the Library with its Liked card, in the dark and the light palettes. */
    @Test fun searchExploreAndLibraryInOrbit() = hosts {
        val art = listOf(cover("a", 142, 68, 58), cover("b", 44, 96, 120), cover("c", 90, 120, 60), cover("d", 110, 70, 130))
        val songs = tracks(art[0])
        val rows = listOf<SearchResult>(SearchResult.TopTrack(Song("top", "Hukum Reloaded", "Fixture artist", art[2], durationText = "3:24"))) +
            songs.take(3).map { SearchResult.Track(it) } +
            List(4) { SearchResult.Browse(BrowseItem("MPREa$it", "Album ${it + 1}", "Album · 2026", art[it % 4], BrowseType.ALBUM)) } +
            List(4) { SearchResult.Browse(BrowseItem("UCar$it", "Artist ${it + 1}", "Artist", art[(it + 1) % 4], BrowseType.ARTIST)) }
        val moods = listOf(
            MoodGenreSection("Moods", listOf("Chill" to 0xFFF39A63, "Focus" to 0xFF1B8A86, "Romance" to 0xFFC23E64, "Party" to 0xFF8B6CC9).mapIndexed { i, (t, c) -> MoodGenre(t, "FEmood$i", "p$i", art[i % 4], c) }),
            MoodGenreSection("Genres", listOf("Indie" to 0xFF3A7BD5, "Devotional" to 0xFF60A060, "Throwback" to 0xFFE07A9A).mapIndexed { i, (t, c) -> MoodGenre(t, "FEgenre$i", "g$i", art[(i + 2) % 4], c) }),
        )
        val playlists = HomeShelf("Playlists", listOf(ShelfItem("Liked Music", "Auto playlist", art[3], null, "VLLM")) + items("Playlist", 6, art))
        for ((name, palette, dark) in listOf(
            Triple("dark", OneTestPalette.dark(), true),
            Triple("light", OneTestPalette.light(), false),
        )) {
            page(palette, dark) {
                CosmoSearch(
                    query = "hukum", onQueryChange = {}, filter = SearchFilter.ALL, currentSong = songs[1], isPlaying = true, onFilterChange = {},
                    results = UiState.Success(rows), loadingMore = false, onLoadMore = {}, listState = rememberLazyListState(), scrollResetTrigger = 0,
                    focusRequested = false, onFocusHandled = {}, onSongClick = { _, _ -> }, onSongLongPress = {}, onSongSwipe = {}, onTopResultPlay = {},
                    onTopResultPlaylist = {}, onBrowseClick = {}, history = emptyList(), suggestions = emptyList(), typeaheadResults = emptyList(),
                    onSubmit = {}, onSuggestionClick = {}, onHistoryClick = {}, onHistoryRemove = {}, onHistoryClear = {},
                    contentPadding = PaddingValues(0.dp), topPadding = 24.dp,
                )
            }
            capture("search-$name")
            page(palette, dark) {
                CompositionLocalProvider(com.cosmotune.ui.search.LocalExploreShelves provides com.cosmotune.ui.search.ExploreShelves(
                    listOf(HomeShelf("India charts, Top songs", List(9) { i -> Song("vChart$i", "Chart song ${i + 1}", "Fixture artist", art[i % 4]).let { ShelfItem(it.title, it.artist, it.thumbnailUrl, it.videoId, null, it) } }, sourceId = "discovery:charts:IN")),
                    null, false, { _, _, _ -> }, { _, _ -> },
                )) {
                CosmoBrowsePage(
                    state = UiState.Success(moods), listState = rememberLazyListState(), onCategoryClick = {}, onRetry = {}, refreshing = false,
                    onRefresh = {}, pullState = rememberPullToRefreshState(), contentPadding = PaddingValues(top = 24.dp),
                )
                }
            }
            capture("explore-$name")
            page(palette, dark) {
                CosmoLibrary(
                    signedIn = true,
                    state = UiState.Success(LibraryPage(songs, songs, listOf(playlists))),
                    listState = rememberLazyListState(), onShelfItemClick = {}, onShelfItemLongPress = {}, onNewPlaylist = {}, onShowAll = {},
                    replay = {}, onSignIn = {}, onRetry = {}, refreshing = false, onRefresh = {}, pullState = rememberPullToRefreshState(),
                    contentPadding = PaddingValues(top = 24.dp), links = emptyList(), deviceItems = emptyList(), sourceShelves = emptyList(),
                    onSongClick = { _, _ -> },
                )
            }
            capture("library-$name")
        }
    }

    @Test fun albumAndArtistAtPhoneWidth() = hosts {
        val art = cover("a", 142, 68, 58)
        val rows = tracks(art)
        val visible = mutableStateOf(true)
        page(OneTestPalette.dark(), true) {
            if (visible.value) CosmoReleasePage(
                page = DetailPage("MPREx", "A fixture album", "Album • Fixture artist • 2026", art, songs = UiState.Success(rows), type = BrowseType.ALBUM),
                songs = rows, currentSong = null, isPlaying = false, listState = rememberLazyListState(),
                contentPadding = PaddingValues(top = 56.dp), onSongClick = { _, _ -> }, onSongLongPress = {}, onSongSwipe = {}, onShuffle = {},
                onMore = {}, onArtistClick = { _, _ -> }, onAddSuggested = {}, onToggleLibrary = null,
            )
        }
        capture("album-dark")
        visible.value = false
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun artistPortraitAndTitleSurviveWindowResizes() = hosts {
        // A square portrait with detectable bands at forehead, eye and mouth level.
        val bands = listOf(0xffd5324c.toInt(), 0xff38b463.toInt(), 0xff244fd7.toInt())
        val image = BufferedImage(360, 360, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 360) for (x in 0 until 360) {
            image.setRGB(x, y, bands[when { y < 110 -> 0; y < 205 -> 1; else -> 2 }])
        }
        val photo = temporary.newFile("portrait.png").also { ImageIO.write(image, "png", it) }
            .toURI().toString().replace("file:/", "file:///")
        // With no provider ID a punctuation-only artist name has an empty catalogue
        // key, so the real artist page never initiates an Apple lookup.
        val name = "!!!"
        val dimensions = mutableStateOf(360 to 640)
        var taps = 0
        page(OneTestPalette.dark(), true, 960.dp, 640.dp) {
            val (width, height) = dimensions.value
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.3f)) {
                OrbitArtistPage(
                    name = name, photo = photo, listeners = "256M monthly listeners, 21 albums", description = null,
                    stats = emptyList(), songs = emptyList(), sections = emptyList(), currentSong = null,
                    isPlaying = false, listState = rememberLazyListState(), contentPadding = PaddingValues(top = 56.dp),
                    following = false, onToggleFollow = { taps++ }, playing = false, onPlay = {},
                    onShuffle = null, onRadio = null, onSongClick = {}, onSongLongPress = {}, onItemClick = { _, _ -> },
                    modifier = Modifier.size(width.dp, height.dp),
                )
            }
        }
        for ((width, height, minimumPhotoHeight) in listOf(Triple(360, 640, 280), Triple(960, 620, 330), Triple(720, 360, 190))) {
            compose.runOnIdle { dimensions.value = width to height }
            val card = compose.onNodeWithTag("music:artist:card").assertIsDisplayed()
            val bounds = card.fetchSemanticsNode().boundsInRoot
            assertEquals(width.toFloat(), bounds.width, "actual artist viewport")
            val title = compose.onNodeWithText(name, useUnmergedTree = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val photoHeight = title.top - bounds.top
            assertTrue(photoHeight >= minimumPhotoHeight, "artist title needs clear space below the image at ${width}x$height")
            val audience = compose.onNodeWithText("256M monthly listeners, 21 albums", useUnmergedTree = true)
            val textLayouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            audience.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(textLayouts) }
            val layout = textLayouts.single()
            val lastLine = layout.lineCount - 1
            assertEquals(layout.layoutInput.text.length, layout.getLineEnd(lastLine, visibleEnd = true),
                "the complete audience and album count must be visible at ${width}x$height")
            assertTrue(!layout.isLineEllipsized(lastLine) && layout.getLineBottom(lastLine) <= layout.size.height + 1f,
                "audience line clipped at ${width}x$height")
            val follow = compose.onNodeWithTag("music:artist:follow").assertIsDisplayed()
            assertTrue(follow.fetchSemanticsNode().boundsInRoot.top >= title.bottom)
            follow.performClick()
            fun sample(): List<Int> {
                val pixels = card.captureToImage().toPixelMap()
                return listOf(0.18f, 0.45f, 0.65f).map { pixels[pixels.width / 2, (photoHeight * it).toInt()].toArgb() }
            }
            compose.waitUntil(10_000) { sample().first() == bands.first() }
            assertEquals(bands, sample(), "the crop and fade must preserve the portrait at ${width}x$height")
        }
        compose.runOnIdle { assertEquals(3, taps) }
    }

    @Test fun artistAtPhoneWidth() = hosts {
        val art = cover("a", 44, 96, 120)
        val rows = tracks(art)
        page(OneTestPalette.dark(), true) {
            CosmoArtistPage(
                page = DetailPage(
                    "UCfixture", "A fixture artist", "Artist", art, songs = UiState.Success(rows), type = BrowseType.ARTIST,
                    sections = listOf(HomeShelf("Albums", items("Album", 6, listOf(art)))), description = "An original fixture, written for this review, long enough to be cut after three lines of text on a phone so that the read more button shows under it. ".repeat(3),
                ),
                heroUrl = art, currentSong = null, isPlaying = false, listState = rememberLazyListState(), contentPadding = PaddingValues(top = 56.dp),
                activeShelf = null, onActiveShelfChange = {}, onSongClick = { _, _ -> }, onSongLongPress = {}, onSongSwipe = {}, onShuffle = {},
                onSectionItemClick = {}, onSectionItemLongPress = null, onToggleSubscription = null, releaseLibrary = emptyMap(), onLoadReleaseLibrary = null, onToggleReleaseLibrary = null,
            )
        }
        capture("artist-dark")
    }

    @Test fun releasesAtPhoneWidth() = hosts {
        val art = cover("a", 44, 96, 120)
        val file = temporary.newFolder().resolve("listening.json")
        val store = ListeningStore(file)
        store.watchArtist("UCfixture000000", "Fixture artist")
        val now = System.currentTimeMillis()
        store.update {
            it.copy(inbox = listOf(
                ReleaseNotice("MPREa", "UCfixture000000", "Fixture artist", "A new album", art, now, single = false),
                ReleaseNotice("MPREb", "UCfixture000000", "Fixture artist", "A new single", art, now - 8 * 24 * 3_600_000L, read = true, single = true),
                ReleaseNotice("MPREc", "UCfixture000000", "Fixture artist", "An older album", art, now - 40 * 24 * 3_600_000L, read = true, single = false),
            ))
        }
        page(OneTestPalette.dark(), true) {
            CosmoReleasesPage(file = file, listState = rememberLazyListState(), contentPadding = PaddingValues(top = 56.dp), onOpenRelease = { _, _ -> }, onManage = {}, lookup = { emptyList() })
        }
        compose.waitUntil(5_000) { compose.onAllNodesWithText("A new album").fetchSemanticsNodes().isNotEmpty() }
        capture("releases-dark")
    }
}

/** The chrome's One palette, as the theme installs it. */
private object OneTestPalette {
    fun dark() = CosmoPaletteState(com.cosmotune.theme.OnePalette.of(true, false), true)
    /** A warm cover's palette, as the app wears it while that song plays. */
    fun cover() = CosmoPaletteState(com.cosmotune.theme.CoverPalette.fromPixels(IntArray(64 * 64) { if (it % 64 < 40) 0xFFB5552F.toInt() else 0xFF2C4468.toInt() }, 64, 64, dark = true,
        spec = com.cosmotune.theme.CoverPaletteSpec().layered()), true)
    fun light() = CosmoPaletteState(com.cosmotune.theme.OnePalette.of(false, false), false)
}
