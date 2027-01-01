package com.cosmotune.ui

import com.cosmotune.ui.theme.cosmoAmbientGround
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.settings.LibrarySort
import com.cosmotune.music.data.settings.LibraryViewType
import com.cosmotune.music.ui.AppUi
import com.cosmotune.music.ui.AppUiHost
import com.cosmotune.music.ui.player.PlayerHost
import com.cosmotune.music.ui.player.PlayerPlatform
import com.cosmotune.ui.theme.CosmoColors
import com.cosmotune.ui.theme.CosmoPaletteState
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.theme.LocalCosmoType
import com.cosmotune.ui.theme.LocalReducedMotion
import com.cosmotune.ui.theme.rememberCosmoType
import com.cosmotune.ui.theme.toColorScheme
import com.cosmotune.ui.theme.toMaterialTypography
import com.cosmotune.ui.watch.ProvideWatch
import com.cosmotune.ui.watch.WatchApp
import com.cosmotune.ui.watch.WatchNav
import com.cosmotune.ui.watch.WatchPlayback
import com.cosmotune.ui.watch.WatchRoute
import com.cosmotune.ui.watch.WatchTab
import com.cosmotune.video.player.EngineCapabilities
import com.cosmotune.video.player.PlaybackRequest
import com.cosmotune.video.player.PlayerSnapshot
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.SubtitleCue
import com.cosmotune.video.player.VideoPlayerEngine
import com.cosmotune.watch.FakeWatchRepository
import com.cosmotune.watch.WatchPlayer
import com.cosmotune.watch.WatchPlayerState
import com.cosmotune.watch.WatchPlayerStatus
import com.cosmotune.watch.WatchRepository
import com.cosmotune.watch.model.AudioTrack
import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamHint
import com.cosmotune.watch.model.Subtitle
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import java.io.File
import java.util.TimeZone
import javax.imageio.ImageIO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals

/**
 * Watch mode's screens (Canvas repo, design/cosmotune/watch-orbit/board.html) on the in-memory repository, drawn at phone width
 * and at the board's page width in the dark and the light palettes, written under build/watch-review for a look.
 */
class WatchVisualReviewTest {
    @get:Rule val compose = createComposeRule()

    private val evening = 1_762_461_600_000L

    private fun hosts(block: () -> Unit) {
        val playerField = PlayerPlatform::class.java.getDeclaredField("installed").apply { isAccessible = true }
        val uiField = AppUi::class.java.getDeclaredField("installed").apply { isAccessible = true }
        val previousPlayer = playerField.get(null); val previousUi = uiField.get(null)
        val zone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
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
        try { block() } finally { playerField.set(null, previousPlayer); uiField.set(null, previousUi); TimeZone.setDefault(zone); WatchNav.go(WatchTab.HOME) }
    }

    private class Size(val name: String, val width: Int, val height: Int)
    private val phone = Size("phone", 390, 844)
    private val wide = Size("wide", 1004, 780)

    private fun page(dark: Boolean, size: Size, repository: WatchRepository, playback: WatchPlayback? = null, fontScale: Float = 1f) {
        val palette = if (dark) CosmoPaletteState(com.cosmotune.theme.OnePalette.of(true, false), true) else CosmoPaletteState(com.cosmotune.theme.OnePalette.of(false, false), false)
        compose.setContent {
            val colors = remember { CosmoColors::class.java.getConstructor(CosmoPaletteState::class.java).newInstance(palette) }
            val type = rememberCosmoType()
            MaterialTheme(colorScheme = colors.palette.toColorScheme(if (dark) androidx.compose.material3.darkColorScheme() else androidx.compose.material3.lightColorScheme()), typography = type.toMaterialTypography(MaterialTheme.typography)) {
                CompositionLocalProvider(LocalCosmoColors provides colors, LocalCosmoType provides type, LocalReducedMotion provides true,
                    LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    Box(Modifier.size(size.width.dp, size.height.dp).testTag("watch:review").cosmoAmbientGround()) {
                        ProvideWatch(repository = repository, playback = playback, clock = { evening }) {
                            WatchApp(showNavigation = size.width < 600)
                        }
                    }
                }
            }
        }
    }

    @Test fun compactLiveTabIsNamedAndSelectedAtDoubleTextSize() = hosts {
        WatchNav.go(WatchTab.LIVE)
        page(true, Size("narrow", 360, 844), FakeWatchRepository(), fontScale = 2f)
        compose.onNode(hasNavTab("Live TV")).assertIsSelected().assertIsDisplayed()
    }

    @Test fun customGuideIsReachableFromTheBuiltInIptvPlugin() = hosts {
        var submitted: com.cosmotune.watch.LiveGuideSettings? = null
        val repository = object : WatchRepository by FakeWatchRepository() {
            override suspend fun saveLiveGuideSettings(value: com.cosmotune.watch.LiveGuideSettings): String? {
                submitted = value
                return null
            }
        }
        WatchNav.go(WatchTab.PLUGINS)
        page(true, phone, repository)
        compose.onNodeWithContentDescription("More for iptv-org free channels").performScrollTo().performClick()
        compose.onNodeWithText("Programme guide").performClick()
        val address = "https://guide.example.org/xmltv.xml.gz"
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput(address)
        compose.onNodeWithText("Save").performScrollTo().performClick()
        compose.waitUntil(5_000) { submitted != null }
        assertEquals(listOf(address), submitted?.xmltv)
    }

    @Test fun liveDirectoryAndListingsReachBeyondTheFirstSixty() = hosts {
        val channels = (1..91).map { n -> Channel(WatchKey.channel("test", "$n"), "test", "Channel $n") }
        val repository = object : WatchRepository by FakeWatchRepository() {
            override suspend fun channels(filter: com.cosmotune.watch.ChannelFilter) = channels
            override suspend fun guide(channels: List<Channel>, fromMs: Long, toMs: Long) =
                com.cosmotune.watch.GuideWindow(fromMs, toMs, channels.map { c ->
                    val listings = if (c.name == "Channel 91") listOf(
                        com.cosmotune.watch.model.EpgProgramme(c.key.id, evening - 60_000, evening + 900_000, "Evening report"),
                        com.cosmotune.watch.model.EpgProgramme(c.key.id, evening + 900_000, evening + 1_800_000, "Local weather"),
                    ) else emptyList()
                    com.cosmotune.watch.GuideRow(c, listings)
                })
        }
        WatchNav.go(WatchTab.LIVE)
        page(true, wide, repository)
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("live:count")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("List").performClick()
        compose.onNodeWithTag("live:directory").performScrollToNode(hasContentDescription("Channel 91"))
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Local weather", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("Evening report", substring = true)).performScrollTo().assertIsDisplayed().performClick()
        assertEquals(channels.last().key, (WatchNav.stack.value.lastOrNull() as? WatchRoute.Play)?.target?.key)
    }

    @Test fun phoneLanguageChoicesCombineAndClearAtLargeText() = hosts {
        WatchNav.go(WatchTab.LIVE)
        page(true, phone, FakeWatchRepository(), fontScale = 1.5f)
        compose.onNodeWithTag("live:Filters").performScrollTo().performClick()
        compose.onNodeWithTag("live:open:Language").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("live:option:Language:tam")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("live:option:Language:tam").performScrollTo().performClick().assertIsOn()
        compose.onNodeWithTag("live:option:Language:eng").performScrollTo().performClick().assertIsOn()
        compose.onNodeWithTag("live:option:Language:tam").assertIsOn()
        compose.onNodeWithTag("live:done").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("live:count") and hasText("7 channels")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("live:clear").performScrollTo().performClick()
        compose.onNodeWithTag("live:chosen:Language").assertDoesNotExist()
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun webcamsAreSeparateAndReachableWithTheRemote() = hosts {
        val camera = Channel(WatchKey.channel("webcams", "beach"), "webcams", "Beach camera")
        val channel = Channel(WatchKey.channel("test", "one"), "test", "One channel")
        val repository = object : WatchRepository by FakeWatchRepository() {
            override suspend fun channels(filter: com.cosmotune.watch.ChannelFilter) =
                listOf(if (filter.webcams) camera else channel)
        }
        WatchNav.go(WatchTab.LIVE)
        page(true, wide, repository)
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription(channel.name)).fetchSemanticsNodes().isNotEmpty() }
        val chip = compose.onNodeWithTag("live:webcams")
        chip.performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
        chip.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription(camera.name)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription(channel.name).assertDoesNotExist()
        compose.onNodeWithContentDescription(camera.name).performScrollTo().performClick()
        assertEquals(camera.key, (WatchNav.stack.value.lastOrNull() as? WatchRoute.Play)?.target?.key)
    }

    @Test fun returningToWebcamsReadsTheRecoveredDirectory() = hosts {
        var recovered = false
        val tv = Channel(WatchKey.channel("iptv", "TV"), "iptv", "First channel")
        val camera = Channel(WatchKey.channel("webcams", "sea"), "webcams", "Seaside camera")
        val repository = object : WatchRepository by FakeWatchRepository() {
            override suspend fun channels(filter: com.cosmotune.watch.ChannelFilter): List<Channel> = when {
                !filter.webcams -> listOf(tv)
                recovered -> listOf(camera)
                else -> emptyList()
            }
        }
        WatchNav.go(WatchTab.LIVE)
        page(true, wide, repository)
        fun choose(tag: String) = compose.onNodeWithTag("live:$tag").performScrollTo().performClick()
        choose("webcams")
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("No matching webcams")).fetchSemanticsNodes().isNotEmpty() }
        choose("channels")
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription(tv.name)).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { recovered = true }
        choose("webcams")
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription(camera.name)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun liveSearchCanScrollToEveryCountedChannel() = hosts {
        val fake = FakeWatchRepository()
        val channels = (1..28).map { number ->
            Channel(WatchKey.channel("test", number.toString()), "test", "Test channel $number")
        }
        val repository = object : WatchRepository by fake {
            override suspend fun find(query: com.cosmotune.watch.WatchQuery, currentYear: Int) =
                com.cosmotune.watch.WatchFound(query, emptyList(), channels, answered = 1)
            // The page reads the search as it fills in; `by fake` would hand that to the fake's own find.
            override fun findAsAnswered(query: com.cosmotune.watch.WatchQuery, currentYear: Int) =
                kotlinx.coroutines.flow.flow { emit(find(query, currentYear)) }
            override suspend fun nowNext(channel: Channel) = if (channel != channels.last()) com.cosmotune.watch.LiveNowItem(channel)
                else com.cosmotune.watch.LiveNowItem(channel,
                    com.cosmotune.watch.model.EpgProgramme(channel.key.id, evening - 900_000, evening + 900_000, "Live news"),
                    com.cosmotune.watch.model.EpgProgramme(channel.key.id, evening + 900_000, evening + 2_700_000, "Weather"))
        }
        WatchNav.go(WatchTab.SEARCH)
        page(true, wide, repository)
        compose.onNode(hasSetTextAction()).performTextInput("Test")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("28 channels", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("watch:search:results").performScrollToNode(hasText("Test channel 28"))
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("Weather", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText("Now, ", substring = true) and hasText("Live news", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("Next, ", substring = true) and hasText("Weather", substring = true)).assertIsDisplayed()
        compose.onNodeWithText("Test channel 28").assertIsDisplayed().performClick()
        assertEquals(channels.last().key, (WatchNav.stack.value.lastOrNull() as? WatchRoute.Play)?.target?.key)
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun aChannelWithoutListingsCanBeOpenedWithTheKeyboard() = hosts {
        val fake = FakeWatchRepository()
        val channel = Channel(WatchKey.channel("test", "no-epg"), "test", "First channel without listings")
        val another = Channel(WatchKey.channel("test", "no-epg-2"), "test", "Second channel without listings")
        val repository = object : WatchRepository by fake {
            override suspend fun channels(filter: com.cosmotune.watch.ChannelFilter) = listOf(channel, another)
            override suspend fun guide(channels: List<Channel>, fromMs: Long, toMs: Long) =
                com.cosmotune.watch.GuideWindow(fromMs, toMs, channels.map { com.cosmotune.watch.GuideRow(it, emptyList()) })
        }
        WatchNav.go(WatchTab.LIVE)
        page(true, wide, repository)
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasContentDescription(channel.name)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("No guide").assertDoesNotExist()
        val row = compose.onNodeWithContentDescription(another.name)
        row.performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
        row.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.waitForIdle()
        assertEquals(another.key, (WatchNav.stack.value.lastOrNull() as? WatchRoute.Play)?.target?.key)
    }

    private fun capture(name: String, dir: String = "../build/watch-review") {
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        val file = File("$dir/$name.png").apply { parentFile.mkdirs() }
        ImageIO.write(compose.onNodeWithTag("watch:review").captureToImage().toAwtImage(), "png", file)
    }

    private val film = TitleSummary(WatchKey.tmdbFilm(2), TitleType.FILM, "Ember Road", 2021, rating = 7.4, genres = listOf("Drama"), runtimeMin = 112,
        overview = "Two sisters drive across a burning valley to reach their father before the roads close.")
    private val series = TitleSummary(WatchKey.tmdbSeries(101), TitleType.SERIES, "Harbour Town", 2019, rating = 8.1, runtimeMin = 3)

    private fun each(block: (dark: Boolean, size: Size, tag: String) -> Unit) {
        for (dark in listOf(true, false)) for (size in listOf(phone, wide)) block(dark, size, "${size.name}-${if (dark) "dark" else "light"}")
    }

    @Test fun stageHeaderNeverCoversTheTitleEvenAtDoubleTextSize() = hosts {
        for (size in listOf(Size("small", 360, 700), Size("window", 910, 590), Size("large", 1344, 840))) {
            val repository = FakeWatchRepository()
            WatchNav.go(WatchTab.FILMS)
            WatchNav.openTitle(film)
            page(false, size, repository, fontScale = 2f)
            val header = compose.onNodeWithTag("watch:stage:header").fetchSemanticsNode().boundsInRoot
            val body = compose.onNodeWithTag("watch:stage:body").fetchSemanticsNode().boundsInRoot
            check(header.height > 0 && body.height > 0 && header.bottom <= body.top)
            compose.onNodeWithTag("watch:title:play").performScrollTo().assertIsDisplayed()
        }
    }

    @Test fun watchPagesInDarkAndLight() = hosts {
        each { dark, size, tag ->
            val repository = FakeWatchRepository()
            WatchNav.go(WatchTab.HOME); page(dark, size, repository); capture("home-$tag")
            WatchNav.go(WatchTab.FILMS); WatchNav.openTitle(film); page(dark, size, repository); capture("film-$tag")
            WatchNav.go(WatchTab.SERIES); WatchNav.openTitle(series); page(dark, size, repository); capture("series-$tag")
            WatchNav.go(WatchTab.LIVE); page(dark, size, repository); capture("live-$tag")
            WatchNav.go(WatchTab.PLUGINS); page(dark, size, repository); capture("plugins-$tag")
            WatchNav.go(WatchTab.MY_LIST); page(dark, size, repository); capture("mylist-$tag")
            WatchNav.go(WatchTab.SEARCH); page(dark, size, repository)
            compose.onNode(hasSetTextAction()).performTextInput("the")
            capture("search-$tag")
        }
    }

    @Test fun homesStageTurnsThroughItsTitlesAndPlaysTheOneShown() = hosts {
        val fixture = FakeWatchRepository()
        val repository = object : WatchRepository by fixture {
            override suspend fun home(filter: com.cosmotune.watch.HomeFilter) = fixture.home(filter).let { h ->
                h.copy(rows = h.rows.map { r -> r.copy(items = r.items.map { it.copy(backdropUrl = it.backdropUrl ?: "https://example.test/${it.key.value}.jpg") }) })
            }
        }
        WatchNav.go(WatchTab.HOME); page(true, phone, repository)
        val dots = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("a dot of the stage") {
            it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Role) { null } == androidx.compose.ui.semantics.Role.Tab &&
                it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsActions.OnClick) { null }?.label?.startsWith("Show ") == true
        })
        assertEquals(5, dots.fetchSemanticsNodes().size)
        val second = dots.fetchSemanticsNodes()[1].config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].single()
        dots[1].performClick()
        compose.waitForIdle()
        capture("home-turned-phone-dark")
        compose.onNode(hasText(second) and androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Heading)).assertIsDisplayed().performClick()
        assertEquals(second, (WatchNav.stack.value.lastOrNull() as? WatchRoute.Page)?.summary?.name)
    }

    /** A repository that has not had its first-use guide put away, as on a first open. */
    private class FirstOpen(private val fake: FakeWatchRepository = FakeWatchRepository()) : WatchRepository by fake {
        val dismissed = MutableStateFlow(false)
        override val setupGuideDismissed get() = dismissed
        override suspend fun dismissSetupGuide() { dismissed.value = true }
    }

    @Test fun firstOpenKeepsTheGuideInsideProfileSettingsUntilHidden() = hosts {
        each { dark, size, tag ->
            val repository = FirstOpen()
            WatchNav.go(WatchTab.HOME); page(dark, size, repository)
            compose.onNodeWithText("Set up Watch your way").assertDoesNotExist()
            compose.runOnIdle { WatchNav.go(WatchTab.SETTINGS) }
            compose.onNodeWithText("Set up Watch your way").assertIsDisplayed()
            compose.onNodeWithText("Choose where films come from").assertIsDisplayed()
            capture("guide-$tag")
            compose.onNodeWithText("Hide guide").assertIsDisplayed().performClick()
            compose.waitForIdle()
            assertEquals(true, repository.dismissed.value)
            compose.onNodeWithText("Set up Watch your way").assertDoesNotExist()
        }
        // Other tabs never carry it.
        val repository = FirstOpen()
        WatchNav.go(WatchTab.FILMS); page(true, phone, repository)
        compose.onNodeWithText("Set up Watch your way").assertDoesNotExist()
    }

    /** The colour cards' chips at the narrow and the common phone widths: they wrap short of Play's bite, never under it. */
    @Test fun cardChipsStayClearOfTheBiteOnPhones() = hosts {
        for (dark in listOf(true, false)) for (width in listOf(360, 412)) {
            val size = Size("phone-$width", width, 844)
            val tag = "$width-${if (dark) "dark" else "light"}"
            val repository = FakeWatchRepository()
            WatchNav.go(WatchTab.HOME); page(dark, size, repository); capture("watch-home-$tag", "../build/spacing/current")
            WatchNav.go(WatchTab.FILMS); WatchNav.openTitle(film); page(dark, size, repository); capture("watch-film-$tag", "../build/spacing/current")
            WatchNav.go(WatchTab.SERIES); WatchNav.openTitle(series); page(dark, size, repository); capture("watch-series-$tag", "../build/spacing/current")
        }
    }

    @Test fun watchPlayerInDarkAndLight() = hosts {
        each { dark, size, tag ->
            val repository = FakeWatchRepository()
            val player = StillPlayer(repository)
            val playback = WatchPlayback(player) { _, modifier ->
                Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF2A3A5C), Color(0xFF0E1424), Color(0xFFC9A24A)))))
            }
            val episode = runBlocking { repository.episodes(series.key, 2)[3] }
            WatchNav.go(WatchTab.SERIES)
            WatchNav.open(WatchRoute.Play(PlayTarget.EpisodeOf(episode.key, series.ids, series.name, 2, 4, episodeName = episode.name), series, episode = episode))
            page(dark, size, repository, playback)
            capture("player-$tag")
        }
    }

    @Test fun liveTvShowsFullscreenAndTransportControlsAtPhoneWidth() = hosts {
        val repository = FakeWatchRepository()
        val channel = Channel(WatchKey.channel("test", "live"), "test", "Live channel")
        WatchNav.go(WatchTab.LIVE)
        WatchNav.playChannel(channel)
        page(true, phone, repository, WatchPlayback(StillPlayer(repository)) { _, modifier ->
            Box(modifier.background(Color.Black))
        })
        compose.onNodeWithContentDescription("Mute").assertIsDisplayed()
        compose.onNodeWithContentDescription("Jump to live").assertIsDisplayed()
        compose.onNodeWithContentDescription("Full screen").assertIsDisplayed().performClick()
        // The one player in full screen: a live channel has play, its 10 s skips stand off, and Live stands where the time does.
        compose.onNodeWithTag("watch:fullscreen").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back 10 seconds").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Ahead 10 seconds").assertIsNotEnabled()
        compose.onNodeWithTag("player:live").assertIsDisplayed()
        compose.onNodeWithTag("player:time").assertDoesNotExist()
        leaveFullScreen()
        compose.onNodeWithContentDescription("Full screen").assertIsDisplayed()
    }

    /** Leaves full screen the way the board puts it: the button at the bottom right. */
    private fun leaveFullScreen() {
        compose.onNodeWithContentDescription("Leave full screen").assertIsDisplayed().performClick()
        compose.onNodeWithTag("watch:fullscreen").assertDoesNotExist()
    }

    @Test fun adaptivePlayerKeepsFullscreenReachableOnShortLandscapeAndTablet() = hosts {
        for (dark in listOf(true, false)) for (size in listOf(Size("short-landscape", 740, 320), Size("tablet", 1024, 600))) {
            val repository = FakeWatchRepository()
            val episode = runBlocking { repository.episodes(series.key, 2)[3] }
            WatchNav.go(WatchTab.SERIES)
            WatchNav.open(WatchRoute.Play(PlayTarget.EpisodeOf(episode.key, series.ids, series.name, 2, 4, episodeName = episode.name), series, episode = episode))
            page(dark, size, repository, WatchPlayback(StillPlayer(repository)) { _, modifier -> Box(modifier.background(Color.Black)) })
            compose.onNodeWithContentDescription("Full screen").assertIsDisplayed().performClick()
            compose.onNodeWithTag("watch:fullscreen").assertIsDisplayed()
            leaveFullScreen()
            compose.onNodeWithContentDescription("Full screen").assertIsDisplayed()
            capture("player-${size.name}-${if (dark) "dark" else "light"}")
        }
    }

    @Test fun fullscreenPictureDismissesControlsAndSkipButtonsClampToTheVideo() = hosts {
        val repository = FakeWatchRepository()
        val player = StillPlayer(repository)
        WatchNav.go(WatchTab.FILMS)
        WatchNav.open(WatchRoute.Play(PlayTarget.Film(film.key, film.ids, film.name), film))
        page(true, phone, repository, WatchPlayback(player) { _, modifier -> Box(modifier.background(Color.Black)) })
        compose.onNodeWithContentDescription("Full screen").performClick()
        // The one player skips 10 s either way round play (the board's Watch frame), clamped to the video.
        val rewind = compose.onNodeWithContentDescription("Back 10 seconds")
        val forward = compose.onNodeWithContentDescription("Ahead 10 seconds")
        rewind.performClick()
        assertEquals(1_490_000L, player.engine.positionMs())
        forward.performClick()
        assertEquals(1_500_000L, player.engine.positionMs())
        compose.runOnIdle { player.engine.seekTo(4_000L) }
        rewind.performClick()
        assertEquals(0L, player.engine.positionMs())
        compose.runOnIdle { player.engine.seekTo(49 * 60_000L - 4_000L) }
        forward.performClick()
        assertEquals(49 * 60_000L, player.engine.positionMs())
        // A tap on the picture (clear of play in the middle) puts the controls away, another brings them back. A single tap waits
        // out the double tap's window, and the controls fade.
        val picture = compose.onNodeWithTag("watch:fullscreen")
        picture.performTouchInput { click(percentOffset(0.5f, 0.3f)) }
        compose.mainClock.advanceTimeBy(1_000)
        rewind.assertDoesNotExist()
        picture.performTouchInput { click(percentOffset(0.5f, 0.3f)) }
        compose.mainClock.advanceTimeBy(1_000)
        rewind.assertIsDisplayed()
        // The copies to play from are in Settings › Sources, each with what is known of it: the 4K copy's size.
        compose.onNodeWithTag("player:settings").performClick()
        compose.onNodeWithText("Sources").performClick()
        compose.onNode(hasTestTag("watch:source:play:0") and hasText("My Jellyfin (home)") and
            hasText("58.0 GB", substring = true)).assertIsDisplayed()
        compose.onNodeWithTag("watch:source:quality").assertIsDisplayed()
    }

    @Test fun fastMovieScrubUsesTheReleasePositionAndTheNextSkipStartsThere() = hosts {
        val repository = FakeWatchRepository()
        val player = StillPlayer(repository)
        WatchNav.go(WatchTab.FILMS)
        WatchNav.open(WatchRoute.Play(PlayTarget.Film(film.key, film.ids, film.name), film))
        page(true, phone, repository, WatchPlayback(player) { _, modifier -> Box(modifier.background(Color.Black)) })
        compose.onNodeWithTag("player:seek").performTouchInput {
            down(percentOffset(0.25f, 0.5f))
            updatePointerTo(0, percentOffset(0.75f, 0.5f))
            up()
        }
        val jumped = player.engine.positionMs()
        check(kotlin.math.abs(jumped - 2_205_000L) < 10_000L) { "Expected 75% of the film, got $jumped" }
        compose.onNodeWithContentDescription("Ahead 30 seconds").performClick()
        assertEquals(jumped + 30_000L, player.engine.positionMs())
    }

    @Test fun portraitTransportSitsBelowThePictureAndPreservesPositionAcrossMenus() = hosts {
        val repository = FakeWatchRepository()
        val player = StillPlayer(repository)
        WatchNav.go(WatchTab.FILMS)
        WatchNav.open(WatchRoute.Play(PlayTarget.Film(film.key, film.ids, film.name), film))
        page(true, phone, repository, WatchPlayback(player) { _, modifier -> Box(modifier.background(Color.Black)) })
        val transport = compose.onNodeWithContentDescription("Ahead 30 seconds")
        val picture = compose.onNodeWithTag("watch:picture").fetchSemanticsNode().boundsInRoot
        check(transport.fetchSemanticsNode().boundsInRoot.top >= picture.bottom)
        transport.performClick()
        assertEquals(1_530_000L, player.engine.positionMs())
        compose.onNodeWithContentDescription("Back 10 seconds").performClick()
        compose.onNodeWithText("Audio & subtitles").performClick()
        compose.onNodeWithText("Find more subtitles").performScrollTo().assertIsDisplayed()
        assertEquals(1_520_000L, player.engine.positionMs())
    }

    @Test fun filmPlaybackShowsPlotRatingCastAndRelatedTitlesBelowTheControls() = hosts {
        val repository = FakeWatchRepository()
        val player = StillPlayer(repository)
        WatchNav.go(WatchTab.FILMS)
        WatchNav.open(WatchRoute.Play(PlayTarget.Film(film.key, film.ids, film.name), film))
        page(true, phone, repository, WatchPlayback(player) { _, modifier -> Box(modifier.background(Color.Black)) })
        compose.onNodeWithText("About this film", ignoreCase = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("7.4", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Two sisters drive across", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cast").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("More like this").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Asha Varma").assertIsDisplayed()
        assertEquals(1_500_000L, player.engine.positionMs())
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun shelfGridOpensFromTheKeyboardAndBackReturnsToItsShelf() = hosts {
        WatchNav.go(WatchTab.HOME)
        page(true, wide, FakeWatchRepository())
        val shelf = "watch:all:pluto:films"
        val list = compose.onNodeWithTag("watch:home:page")
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("watch:home:page")).fetchSemanticsNodes().isNotEmpty() }
        list.performScrollToNode(hasTestTag(shelf))
        compose.onNode(hasTestTag(shelf) and hasText("Show all")).assertIsDisplayed()
        compose.onNodeWithTag(shelf).performSemanticsAction(SemanticsActions.RequestFocus)
            .assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("watch:grid:pluto:films")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("watch:grid:pluto:films").assertIsDisplayed()
        val secondPoster = compose.onNode(hasText("Ember Road") and hasClickAction())
        secondPoster.performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
            .assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("watch:title:page")).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { WatchNav.back() }
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("watch:grid:pluto:films")).fetchSemanticsNodes().isNotEmpty() }
        secondPoster.assertIsFocused()
        compose.runOnIdle { WatchNav.back() }
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag(shelf)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(shelf).assertIsDisplayed()
    }

    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    @Test fun anEpisodeSourceCanBeRetriedWithTheRemoteWithoutStartingPlayback() = hosts {
        var requested: PlayTarget? = null
        var retried: Set<String> = emptySet()
        val repository = object : WatchRepository by FakeWatchRepository() {
            override fun sources(target: PlayTarget, hint: StreamHint?) = kotlinx.coroutines.flow.flow {
                requested = target
                emit(com.cosmotune.watch.SourcesState(target, emptyList(), emptySet(), timedOut = setOf("local"),
                    sourceNames = mapOf("local" to "Local library")))
            }
            override fun retrySources(previous: com.cosmotune.watch.SourcesState, ids: Set<String>) = kotlinx.coroutines.flow.flow {
                retried = ids
                emit(previous.copy(timedOut = emptySet()))
            }
        }
        WatchNav.go(WatchTab.SERIES)
        WatchNav.openTitle(series)
        page(true, wide, repository)
        val list = compose.onNodeWithTag("watch:title:page")
        val episode = WatchKey.tmdbEpisode(101, 2, 2)
        val choose = hasTestTag("watch:choose-source:${episode.value}")
        list.performScrollToNode(choose)
        val button = compose.onNode(choose)
        button.performScrollTo().performSemanticsAction(SemanticsActions.RequestFocus)
            .assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(8_000) { compose.onAllNodes(hasTestTag("watch:source:retry:local")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals(episode, (requested as PlayTarget.EpisodeOf).key)
        compose.onNodeWithTag("watch:source:retry:local").performScrollTo()
            .performSemanticsAction(SemanticsActions.RequestFocus).performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(5_000) { retried == setOf("local") }
        compose.onNodeWithText("No matching streams").assertExists()
        assertEquals(false, WatchNav.stack.value.lastOrNull() is WatchRoute.Play)
    }

    @Test fun sourcePickerComparesAndFiltersTheResolvedCopiesBeforePlayback() = hosts {
        val fixture = FakeWatchRepository()
        var checks = 0
        val repository = object : WatchRepository by fixture {
            override fun sources(target: PlayTarget, hint: StreamHint?) = kotlinx.coroutines.flow.flow {
                checks++
                emit(fixture.sourcesNow(target, hint))
            }
        }
        WatchNav.go(WatchTab.FILMS)
        WatchNav.openTitle(film)
        page(true, phone, repository)
        compose.waitUntil(8_000) { compose.onAllNodes(hasText("3 sources")).fetchSemanticsNodes().isNotEmpty() }
        val initial = checks
        compose.onNodeWithTag("watch:title:sources").performClick()
        compose.onNodeWithTag("watch:source:play:0").assertIsDisplayed()
        compose.onNodeWithContentDescription("Details for My Jellyfin (home) 4K UHD").performClick()
        compose.onNodeWithText("Ember.Road.2021.2160p.mkv").performScrollTo().assertIsDisplayed()
        // The filter bar stays above the scrolling copies, even after opening the release details.
        compose.onNodeWithTag("watch:source:audio").assertIsDisplayed().performClick()
        compose.onNodeWithText("Hindi").performClick()
        compose.onNodeWithText("1 of 3").assertIsDisplayed()
        compose.onNode(hasTestTag("watch:source:play:0") and hasText("Plex")).assertIsDisplayed()
        compose.onNodeWithTag("watch:source:more").performClick()
        compose.onNodeWithText("Show 1 result").assertIsDisplayed()
        // The size chip comes after provider order and can sit below the scrollable viewport.
        compose.onNodeWithText("Under 4 GB").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Show 0 results").assertIsDisplayed().performClick()
        compose.onNodeWithText("No matching sources").assertIsDisplayed()
        compose.onNodeWithText("Show all").assertIsDisplayed().performClick()
        compose.onNodeWithText("No matching sources").assertDoesNotExist()
        compose.onNodeWithTag("watch:source:quality").performClick()
        compose.onNodeWithTag("watch:source:option:720p").performClick()
        assertEquals(initial, checks)
        compose.onNodeWithTag("watch:source:play:0").performClick()
        assertEquals(720, (WatchNav.stack.value.last() as WatchRoute.Play).stream?.height)
    }

    @Test fun aLargeTextPhoneShowsFailedSourcesEvenWithZeroResults() = hosts {
        val repository = object : WatchRepository by FakeWatchRepository() {
            override fun sources(target: PlayTarget, hint: StreamHint?) = kotlinx.coroutines.flow.flowOf(
                com.cosmotune.watch.SourcesState(target, emptyList(), emptySet(), timedOut = setOf("slow"),
                    sourceNames = mapOf("slow" to "Home library")))
        }
        WatchNav.go(WatchTab.FILMS)
        WatchNav.openTitle(film)
        page(true, Size("compact", 360, 800), repository, fontScale = 1.5f)
        compose.onNodeWithTag("watch:title:page").performScrollToNode(hasTestTag("watch:source:retry:slow"))
        compose.onNodeWithTag("watch:source:retry:slow").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Home library · Timed out").assertExists()
    }

    @Test fun browseFiltersProviderTitlesAndKeepsItsSelectionUnderDetails() = hosts {
        WatchNav.go(WatchTab.FILMS)
        page(true, phone, FakeWatchRepository())
        compose.waitUntil(8_000) { compose.onAllNodes(hasText("11 titles")).fetchSemanticsNodes().isNotEmpty() }
        capture("browse-phone-dark")
        compose.onNodeWithText("Films").performClick()
        compose.onNodeWithTag("search:filter:language").performClick()
        compose.onNodeWithText("Tamil").performScrollTo().performClick()
        compose.waitUntil(8_000) { compose.onAllNodes(hasText("1 title")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Monsoon Express").assertIsDisplayed().performClick()
        assertEquals(WatchKey.tmdbFilm(7), (WatchNav.stack.value.last() as WatchRoute.Page).summary.key)
        compose.runOnIdle { WatchNav.back() }
        compose.onNodeWithText("Films").assertIsSelected()
        compose.onNodeWithText("Tamil").assertIsSelected()
        compose.onNodeWithText("Series").performClick()
        compose.waitUntil(8_000) { compose.onAllNodes(hasText("Clear filters")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Clear filters").performClick()
        compose.waitUntil(8_000) { compose.onAllNodes(hasText("11 titles")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun myListSeparatesSavedTitlesDownloadsAndActualEpisodeProgress() = hosts {
        val repository = FakeWatchRepository()
        WatchNav.go(WatchTab.MY_LIST)
        page(true, phone, repository)
        compose.onNodeWithText("Saved").assertIsSelected()
        compose.onNodeWithText("The Cartographer").assertIsDisplayed()
        compose.onNodeWithTag("watch:list:DOWNLOADS").performClick()
        compose.onNodeWithText("Nothing downloaded").assertIsDisplayed()
        compose.onNodeWithTag("watch:list:PROGRESS").performClick()
        compose.onNodeWithText("S2 E4 · Low Water").assertIsDisplayed()
        capture("in-progress-phone-dark")
        compose.onNodeWithText("Harbour Town").performClick()
        assertEquals(WatchKey.tmdbSeries(101), (WatchNav.stack.value.last() as WatchRoute.Page).summary.key)
        compose.runOnIdle { WatchNav.back() }
        compose.onNodeWithTag("watch:list:PROGRESS").assertIsSelected()
        val episode = WatchKey.tmdbEpisode(101, 2, 4)
        compose.onNodeWithTag("watch:resume:${episode.value}").performClick()
        assertEquals(episode, (WatchNav.stack.value.last() as WatchRoute.Play).target.key)
    }

    @Test fun shortLandscapeSearchLetsTheResultsScrollPastTheFilterRows() = hosts {
        val repository = object : WatchRepository by FakeWatchRepository() {
            override fun findAsAnswered(query: com.cosmotune.watch.WatchQuery, currentYear: Int) = kotlinx.coroutines.flow.flowOf(
                com.cosmotune.watch.WatchFound(query, listOf(film), answered = 1))
        }
        WatchNav.go(WatchTab.SEARCH)
        page(true, Size("short-landscape", 740, 300), repository, fontScale = 1.25f)
        compose.onNode(hasSetTextAction()).performTextInput("ember")
        compose.waitUntil(8_000) { compose.onAllNodes(hasTestTag("watch:search:results")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("watch:search").performTouchInput { swipeUp() }
        compose.onNode(hasText(film.name, substring = true)).assertIsDisplayed()
        compose.onNodeWithTag("search:field").performScrollTo().assertIsDisplayed()
    }

    @Test fun searchKeepsResultsDuringAPartialFailureAndLoadsTheNextPage() = hosts {
        val search = com.cosmotune.watch.SearchCatalogue("one", "films", "Film catalogue", listOf(film), next = 4, answered = true)
        val broken = com.cosmotune.watch.SearchCatalogue("two", "movies", "Other source", next = 0, problem = "Timed out")
        val repository = object : WatchRepository by FakeWatchRepository() {
            override fun findAsAnswered(query: com.cosmotune.watch.WatchQuery, currentYear: Int) = kotlinx.coroutines.flow.flowOf(
                com.cosmotune.watch.WatchFound(query, listOf(film), answered = 1, failed = 1, catalogues = listOf(search, broken)))
            override suspend fun moreSearch(previous: com.cosmotune.watch.WatchFound, catalogue: com.cosmotune.watch.SearchCatalogue, currentYear: Int) =
                if (catalogue == broken) previous.copy(failed = 0, catalogues = listOf(search))
                else previous.copy(titles = previous.titles + series, catalogues = emptyList())
        }
        WatchNav.go(WatchTab.SEARCH)
        page(true, wide, repository)
        compose.onNode(hasSetTextAction()).performTextInput("item")
        compose.waitUntil(8_000) { compose.onAllNodes(hasText("Other source · Timed out")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("watch:search:page:two:movies").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Other source · Timed out")).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("watch:search:page:one:films").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText(series.name, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText(film.name, substring = true)).assertExists()
    }

    @Test fun filmAndSeriesPagesShowDetailsBeforePlaybackEvenWithSparseProviderMetadata() = hosts {
        val fixture = FakeWatchRepository()
        val repository = object : WatchRepository by fixture {
            override suspend fun title(summary: TitleSummary) = title(summary.key)
            override suspend fun title(key: WatchKey) = fixture.title(key)?.let {
                if (key == film.key) it.copy(summary = it.summary.copy(overview = null, rating = null)) else it
            }
        }
        WatchNav.go(WatchTab.FILMS)
        WatchNav.openTitle(film)
        page(true, phone, repository)
        val list = compose.onNodeWithTag("watch:title:page")
        compose.onNodeWithText("7.4", substring = true).assertIsDisplayed()
        list.performScrollToNode(hasText("Two sisters drive across", substring = true))
        // A film opens on Overview with the best available copy and the cast.
        list.performScrollToNode(hasText("Overview") and hasClickAction())
        compose.onNode(hasText("Overview") and hasClickAction()).assertIsSelected()
        list.performScrollToNode(hasText("Cast"))
        compose.onNodeWithText("Cast").assertIsDisplayed()
        list.performScrollToNode(hasText("Plays from"))
        compose.onNodeWithText("Plays from").assertIsDisplayed()

        compose.runOnIdle {
            WatchNav.go(WatchTab.SERIES)
            WatchNav.openTitle(series)
        }
        // A series opens on Episodes, with the full plot on Overview.
        list.performScrollToNode(hasText("Episodes") and hasClickAction())
        compose.onNode(hasText("Episodes") and hasClickAction()).assertIsSelected()
        compose.onNode(hasText("Overview") and hasClickAction()).performClick()
        list.performScrollToNode(androidx.compose.ui.test.hasTestTag("watch:title:facts"))
        compose.onNode(hasText("A fishing town", substring = true) and androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("watch:title:facts"))).assertExists()
        // Returning to Episodes preserves the active season and offers the other seasons.
        list.performScrollToNode(hasText("Episodes") and hasClickAction())
        compose.onNode(hasText("Episodes") and hasClickAction()).performClick()
        val season = hasText("Season 2") and hasClickAction()
        list.performScrollToNode(season)
        compose.onNodeWithTag("watch:episodes").assertExists()
        compose.onNode(season).performClick()
        compose.onNodeWithText("Season 1").performClick()
        compose.onNode(hasText("Season 1") and hasClickAction()).assertIsDisplayed()
    }
}

/** A player that is paused 25 minutes into S2 E4 with the next episode counting down: the screen's state without an engine. */
private class StillPlayer(private val repository: FakeWatchRepository) : WatchPlayer {
    override val engine: VideoPlayerEngine = StillEngine()
    private val flow = MutableStateFlow(WatchPlayerState())
    override val state: StateFlow<WatchPlayerState> = flow

    override fun open(target: PlayTarget, summary: TitleSummary?, stream: Stream?, startMs: Long?, hint: StreamHint?, fallback: Stream?) {
        val streams = runBlocking { repository.sourcesNow(target).streams }
        val next = runBlocking { repository.nextEpisode(target.key) }
        flow.value = WatchPlayerState(
            status = WatchPlayerStatus.PAUSED, target = target, summary = summary, subtitleLine = "S2 · E4 · Low Water", stream = streams.firstOrNull(),
            streams = streams, durationMs = 49 * 60_000L,
            audioTracks = listOf(AudioTrack("a1", "eng", "English 5.1", selected = true), AudioTrack("a2", "hin", "Hindi stereo")),
            subtitles = listOf(Subtitle("s1", language = "eng", label = "English")), selectedSubtitleId = "s1",
            nextEpisode = next as Episode?, nextEpisodeInMs = 8_000, isLive = target is PlayTarget.Live,
        )
    }
    override fun switchStream(stream: Stream) {}
    override fun selectAudio(trackId: String) {}
    override fun selectSubtitle(id: String?) {}
    override fun searchSubtitles(languages: List<String>) {}
    override fun setSubtitleDelay(ms: Long) {}
    override fun playNextEpisode() {}
    override fun cancelNextEpisode() {}
    override fun stop() {}
}

private class StillEngine : VideoPlayerEngine {
    override val capabilities = EngineCapabilities(emptyList(), opus = true, hdrDisplay = false, displayHeightPx = 1080, sideloadedDash = false, autoCeilingHeight = null)
    override val snapshot: StateFlow<PlayerSnapshot> = MutableStateFlow(PlayerSnapshot.Idle.copy(status = PlayerStatus.READY, durationMs = 49 * 60_000L, videoWidth = 1920, videoHeight = 1080))
    override val cues: StateFlow<List<SubtitleCue>> = MutableStateFlow(emptyList())
    private var position = 25 * 60_000L
    override fun positionMs(): Long = position
    override fun load(request: PlaybackRequest) {}
    override fun play() {}
    override fun pause() {}
    override fun seekTo(ms: Long) { position = ms }
    override fun setSpeed(speed: Float) {}
    override fun setVolume(volume: Float) {}
    override fun setMuted(muted: Boolean) {}
    override fun setAudioOnly(audioOnly: Boolean) {}
    override fun selectSubtitle(language: String?) {}
    override fun release() {}
}
