package com.cosmotune.video.ui

import androidx.compose.runtime.CompositionLocalProvider
import com.cosmotune.video.ui.blocks.LocalVideoBarHead
import com.cosmotune.video.ui.blocks.VideoBarHead
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.cosmotune.video.model.Description
import com.cosmotune.video.nav.VideoRoute
import com.cosmotune.video.ui.channel.ChannelCard
import com.cosmotune.video.ui.channel.ChannelSection
import com.cosmotune.video.ui.channel.ChannelTabChips
import com.cosmotune.video.ui.comments.CommentsPreviewTile
import com.cosmotune.video.ui.desktop.DesktopVideoState
import com.cosmotune.video.ui.desktop.VideoDesktopHeader
import com.cosmotune.video.ui.desktop.VideoDesktopSidebarContent
import com.cosmotune.video.ui.search.VideoSearch
import com.cosmotune.video.ui.watch.DescriptionInline
import com.cosmotune.video.ui.watch.UpNextHeader
import com.cosmotune.video.ui.watch.UpNextRow
import com.cosmotune.video.ui.watch.WatchInfo
import com.cosmotune.video.ui.watch.WatchMeta
import com.cosmotune.video.account.FakeVideoAccount
import com.cosmotune.video.downloads.FakeDownloadController
import com.cosmotune.video.feed.FakeSubscriptionFeed
import com.cosmotune.video.graph.LocalVideoGraph
import com.cosmotune.video.graph.VideoGraph
import com.cosmotune.video.library.FakeVideoLibrary
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.music.VideoMusicBridge
import com.cosmotune.video.player.FakeVideoPlayback
import com.cosmotune.media.segments.FakeBrandingProvider
import com.cosmotune.media.segments.FakeSegmentProvider
import com.cosmotune.media.segments.FakeVotesProvider
import com.cosmotune.video.settings.FakeVideoSettingsRepository
import com.cosmotune.video.shorts.FakeShortsFeed
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.ui.blocks.LocalVideoNowMs
import com.cosmotune.video.ui.home.VideoHome
import com.cosmotune.video.ui.library.LibraryPage
import com.cosmotune.video.ui.shell.LocalVideoNavigator
import com.cosmotune.video.ui.shell.VideoNavigator
import com.cosmotune.video.ui.subscriptions.SubscriptionsPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import com.cosmotune.design.AppMode
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.settings.KeyValueStore
import com.cosmotune.ui.theme.CosmoShellState
import com.cosmotune.ui.theme.LocalCosmoShell
import com.cosmotune.video.nav.VideoTab
import com.cosmotune.video.player.PlaybackUiState
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.shorts.ShortsOrigin
import com.cosmotune.video.ui.shell.TopBarScroll
import com.cosmotune.video.ui.shell.VideoBottomChrome
import com.cosmotune.video.ui.shell.VideoNavHost
import androidx.compose.ui.Alignment
import androidx.compose.runtime.remember
import com.cosmotune.video.ui.comments.CommentsPanel
import com.cosmotune.video.ui.watch.DescriptionSheet
import com.cosmotune.video.ui.watch.WatchPage

/**
 * The real pages (Home, You, Subscriptions) drawn to PNGs over the fakes of the graph: no network, no player. The pictures of the
 * videos are gradients with the video's title ([PreviewKit.standIn]), so a feed reads as a feed. At 390 dp (phone) and 1280 dp
 * (desktop; the page beside a 220 dp sidebar is 1060 dp), light and dark, into `build/ui-preview/`. The test asserts each picture is
 * not blank; the looking is done by opening them.
 */
class VideoPagePreviewTest {
    // The pages' UI thread is the render thread: their loads come back there and write their state between frames.
    @BeforeTest fun mainDispatcher() = Dispatchers.setMain(RenderThread)

    @AfterTest fun resetMainDispatcher() = Dispatchers.resetMain()

    private fun graph(signedIn: Boolean, playback: FakeVideoPlayback = FakeVideoPlayback()) = VideoGraph(
        source = FakeVideoSource(), library = FakeVideoLibrary.withSamples(), settings = FakeVideoSettingsRepository(), segments = FakeSegmentProvider(),
        branding = FakeBrandingProvider(), votes = FakeVotesProvider(), feed = FakeSubscriptionFeed(), downloads = FakeDownloadController(),
        playback = playback, surface = null, music = object : VideoMusicBridge {
            override fun playAsSong(item: VideoItem) = Unit
        },
        metered = { false }, shorts = FakeShortsFeed(), account = FakeVideoAccount(signedIn = signedIn),
    )

    private fun render(
        name: String,
        widthDp: Int,
        heightDp: Int,
        dark: Boolean,
        signedIn: Boolean = false,
        navigator: VideoNavigator = VideoNavigator(),
        content: @Composable () -> Unit,
    ) {
        val graph = graph(signedIn)
        PreviewKit.render(
            name, widthDp, heightDp, dark,
            providers = arrayOf(
                LocalVideoGraph provides graph,
                LocalVideoNavigator provides navigator,
                LocalVideoNowMs provides FakeVideoSource.NOW_MS,
            ),
            content = content,
        )
    }

    private fun both(name: String, signedIn: Boolean = false, phoneHeight: Int = 1500, wideHeight: Int = 1000, wideWidth: Int = 1060, content: (wide: Boolean) -> @Composable () -> Unit) {
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            render("page-$name-phone-$theme", 390, phoneHeight, dark, signedIn, content = content(false))
            render("page-$name-desktop-$theme", wideWidth, wideHeight, dark, signedIn, content = content(true))
        }
    }

    // The phone's top bar and the desktop page's header stand over the first row: the shell's padding.
    private val phonePadding = PaddingValues(top = 56.dp)

    @Test fun homeDraws() = both("home", phoneHeight = 1700) { wide -> { VideoHome(if (wide) PaddingValues(top = 8.dp) else phonePadding, wide) } }

    @Test fun homeSignedInDraws() = both("home-account", signedIn = true, phoneHeight = 1700) { wide -> { VideoHome(if (wide) PaddingValues(top = 8.dp) else phonePadding, wide) } }

    @Test fun homeOnABigDesktopFillsTheWidth() = render("page-home-desktop-1900-dark", 1700, 900, dark = true) { VideoHome(PaddingValues(top = 8.dp), true) }

    @Test fun youTabDraws() = both("you", signedIn = true, phoneHeight = 1700) { wide -> { LibraryPage(PaddingValues(top = 8.dp), wide) } }

    @Test fun youTabSignedOutDraws() = render("page-you-signed-out-phone-dark", 390, 900, dark = true, signedIn = false) { LibraryPage(PaddingValues(top = 8.dp), false) }

    @Test fun shortsWallDraws() = both("shorts-wall") { wide -> { com.cosmotune.video.ui.shorts.ShortsWall(PaddingValues(top = 8.dp), wide) } }

    @Test fun subscriptionsDraws() = both("subscriptions") { wide -> { SubscriptionsPage(PaddingValues(top = 8.dp), wide) } }
    @Test fun searchResultsDraw() = both("search", phoneHeight = 1500) { wide ->
        { VideoSearch(VideoRoute.Search("synth"), if (wide) PaddingValues(top = 8.dp) else phonePadding, wide) }
    }

    private val watched = FakeVideoSource.videos[0]
    private val info = WatchInfo(watched, watched.title, likes = 18_400, dislikes = null, subscriberCount = 1_400_000, subscribed = false, inWatchLater = false, downloadedLabel = null)
    private val description = Description("Today we build a tiny synthesizer from a handful of parts.\n\n0:00 Intro\n1:30 The oscillator\n6:10 The filter\n\nSupport the channel: https://example.com/support", emptyList())

    @Test fun watchBlocksUnderThePlayerDraw() {
        val related = FakeVideoSource.videos.drop(1).take(4)
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            render("page-watch-phone-$theme", 390, 1700, dark, signedIn = true) {
                Column {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black))
                    WatchMeta(info, wide = false, theatre = false, sidePadding = 16.dp, onOpenDescription = {}, onChip = {}, onOpenChannel = {}, onSubscribe = {})
                    CommentsPreviewTile(videoId = watched.id, onOpen = {})
                    UpNextHeader(autoplay = true, onAutoplay = {})
                    for (item in related) UpNextRow(item, null, false, desktop = false, onPlay = {}, onMore = {})
                }
            }
            render("page-watch-desktop-$theme", 1060, 760, dark, signedIn = true) {
                Row(Modifier.fillMaxSize().padding(horizontal = 28.dp, vertical = 16.dp)) {
                    Column(Modifier.weight(1f)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color.Black))
                        WatchMeta(info, wide = true, theatre = false, sidePadding = 0.dp, onOpenDescription = null, onChip = {}, onOpenChannel = {}, onSubscribe = {})
                        DescriptionInline(description, {}, 0.dp)
                    }
                    Column(Modifier.width(424.dp).padding(start = 24.dp)) {
                        UpNextHeader(autoplay = true, onAutoplay = {})
                        for (item in related) UpNextRow(item, null, false, desktop = true, onPlay = {}, onMore = {})
                    }
                }
            }
        }
    }

    @Test fun channelHeaderDraws() {
        val channel = FakeVideoSource.channels[0]
        val sections = listOf(ChannelSection.VIDEOS, ChannelSection.SHORTS, ChannelSection.LIVE, ChannelSection.PLAYLISTS, ChannelSection.ABOUT)
        for (dark in listOf(false, true)) {
            val theme = if (dark) "dark" else "light"
            render("page-channel-phone-$theme", 390, 620, dark) {
                Column {
                    ChannelCard(channel, "https://media.cosmotune.invalid/banner/${channel.id}.jpg", subscribed = false, wide = false, margin = 16.dp, preparing = false, onSubscribe = {}, onShare = {}, onDownload = {}, onAbout = {})
                    ChannelTabChips(sections, ChannelSection.VIDEOS, {})
                }
            }
            render("page-channel-desktop-$theme", 1060, 520, dark) {
                Column {
                    ChannelCard(channel, "https://media.cosmotune.invalid/banner/${channel.id}.jpg", subscribed = true, wide = true, margin = 28.dp, preparing = false, onSubscribe = {}, onShare = {}, onDownload = {}, onAbout = {})
                    ChannelTabChips(sections, ChannelSection.VIDEOS, {}, Modifier.padding(horizontal = 12.dp))
                }
            }
        }
    }

    private fun shellState(dark: Boolean): CosmoShellState {
        val settings = CosmoLookSettings(object : KeyValueStore {
            override fun getBoolean(key: String, default: Boolean) = default
            override fun putBoolean(key: String, value: Boolean) = Unit
        }).apply { setMode(AppMode.VIDEO) }
        val constructor = CosmoShellState::class.java.declaredConstructors.single { it.parameterCount == 2 }
        constructor.isAccessible = true
        return constructor.newInstance(settings, dark) as CosmoShellState
    }

    /** A screen as the phone's shell draws it: the page, the shared top bar and the shared dock, at 360 dp. */
    private fun phoneScreen(name: String, height: Int, route: VideoRoute, dark: Boolean, loaded: Boolean = false, topBar: Boolean = true, dock: Boolean = true) {
        val theme = if (dark) "dark" else "light"
        val navigator = VideoNavigator()
        if (route == VideoRoute.Subscriptions) navigator.selectTab(VideoTab.SUBSCRIPTIONS)
        else if (route == VideoRoute.Library) navigator.selectTab(VideoTab.LIBRARY)
        else if (route == VideoRoute.ShortsHome) navigator.selectTab(VideoTab.SHORTS)
        else if (route != VideoRoute.Home) navigator.push(route)
        val playback = if (loaded) {
            FakeVideoPlayback(initial = PlaybackUiState.Idle.copy(item = FakeVideoSource.videos[0], status = PlayerStatus.READY, playing = true, durationMs = 600_000)).apply { position = 150_000 }
        } else {
            FakeVideoPlayback()
        }
        val graph = graph(signedIn = true, playback)
        PreviewKit.render(
            "one-$name-360-$theme", 360, height, dark, frames = 80,
            providers = arrayOf(
                LocalVideoGraph provides graph,
                LocalVideoNavigator provides navigator,
                LocalVideoNowMs provides FakeVideoSource.NOW_MS,
                LocalCosmoShell provides shellState(dark),
            ),
        ) {
            Box(Modifier.fillMaxSize()) {
                val head = remember { VideoBarHead() }
                CompositionLocalProvider(LocalVideoBarHead provides head.takeIf { topBar && !navigator.canPop }) {
                    VideoNavHost(navigator, PaddingValues(top = if (topBar) 52.dp else 0.dp, bottom = if (dock) 150.dp else 12.dp), wide = false)
                }
                if (topBar) {
                    val tracker = remember { TopBarScroll() }
                    VideoBar(route, tracker, scrolled = { false }, height = 52.dp, onBack = if (navigator.canPop) ({ navigator.pop() }) else null, onOpenFile = {}, label = head.label)
                }
                if (dock) VideoBottomChrome(navigator, playback, null, capsuleShown = loaded, Modifier.align(Alignment.BottomCenter))
            }
        }
    }

    /** The dock beside the Shorts pager on a window with no sidebar: dark in the light theme too, Shorts chosen. */
    @Test fun theDockNextToShortsIsDarkInBothThemes() {
        phoneScreen("shorts-dock", 720, VideoRoute.Shorts(ShortsOrigin.Home), dark = false, topBar = false, dock = true)
    }

    /** The real wide watch page: player and meta in the left two thirds, the side column in the right third. */
    @Test fun theWideWatchPageDraws() {
        render("one-watch-wide-dark", 1280, 800, dark = true, signedIn = true) { WatchPage(VideoRoute.Watch(FakeVideoSource.videos[0].id), PaddingValues(top = 8.dp), wide = true) }
    }

    /** The wide watch page in both themes: the poster while the video loads, the hover controls on a paused video, a long title and the description. */
    @Test fun theWideWatchPageShowsPosterHoverAndDescription() {
        val long = FakeVideoSource.videos[0].copy(title = "A very long title that goes on for two or three lines on the watch page so that nothing of it is cut with an ellipsis, as the owner asked")
        for (dark in listOf(true, false)) {
            val theme = if (dark) "dark" else "light"
            for ((state, status) in listOf("loading" to PlayerStatus.LOADING, "hover" to PlayerStatus.READY)) {
                val playback = FakeVideoPlayback(initial = PlaybackUiState.Idle.copy(item = long, status = status, playing = false, durationMs = 600_000)).apply { position = 11_000 }
                val graph = graph(signedIn = true, playback)
                PreviewKit.render(
                    "one-watch-wide-$state-$theme", 1280, 900, dark,
                    providers = arrayOf(LocalVideoGraph provides graph, LocalVideoNavigator provides VideoNavigator(), LocalVideoNowMs provides FakeVideoSource.NOW_MS),
                    hover = if (state == "hover") androidx.compose.ui.geometry.Offset(380f, 250f) else null,
                ) { WatchPage(VideoRoute.Watch(long.id), PaddingValues(top = 8.dp), wide = true) }
            }
        }
    }

    @Test fun theSheetsUnderThePlayerDraw() {
        for (dark in listOf(true, false)) {
            val theme = if (dark) "dark" else "light"
            render("one-description-sheet-$theme", 360, 560, dark, signedIn = true) {
                DescriptionSheet(watched.title, null, "1.2M views", description, emptyList(), {}, {})
            }
            render("one-comments-sheet-$theme", 360, 560, dark, signedIn = true) {
                CommentsPanel(videoId = watched.id, sheet = true, onDismiss = {})
            }
        }
    }

    @Test fun oneScreensAtPhoneWidth() {
        for (dark in listOf(true, false)) {
            phoneScreen("home", 1500, VideoRoute.Home, dark, loaded = true)
            phoneScreen("subscriptions", 1300, VideoRoute.Subscriptions, dark)
            phoneScreen("library", 1500, VideoRoute.Library, dark)
            phoneScreen("shorts-wall", 900, VideoRoute.ShortsHome, dark)
            phoneScreen("channel", 1200, VideoRoute.Channel(FakeVideoSource.CHANNEL_1), dark)
            phoneScreen("watch", 1300, VideoRoute.Watch(FakeVideoSource.videos[0].id), dark, topBar = false, dock = false)
            phoneScreen("shorts", 720, VideoRoute.Shorts(ShortsOrigin.Home), dark, topBar = false, dock = false)
            phoneScreen("history", 900, VideoRoute.History, dark)
            phoneScreen("downloads", 800, VideoRoute.Downloads, dark)
            phoneScreen("playlist", 1000, VideoRoute.Playlist(FakeVideoSource.PLAYLIST_ID), dark)
        }
    }

    /** The desktop window's Video part: the guide, the header with the search field, and Home; the guide open and folded. */
    @Test fun desktopShellDraws() {
        for (collapsed in listOf(false, true)) {
            DesktopVideoState.sidebarCollapsed = collapsed
            val name = "shell-desktop-${if (collapsed) "rail" else "guide"}-dark"
            render(name, 1280, 800, dark = true, signedIn = true, navigator = DesktopVideoState.navigator) {
                val graph = LocalVideoGraph.current
                SideEffect { DesktopVideoState.graph = graph }
                Row(Modifier.fillMaxSize()) {
                    VideoDesktopSidebarContent(focusSearch = false, onSearchFocused = {}, head = {}, canFold = true)
                    Column(Modifier.weight(1f)) {
                        VideoDesktopHeader()
                        VideoHome(PaddingValues(top = 4.dp), wide = true)
                    }
                }
            }
        }
        DesktopVideoState.sidebarCollapsed = false
        DesktopVideoState.graph = null
    }
}
