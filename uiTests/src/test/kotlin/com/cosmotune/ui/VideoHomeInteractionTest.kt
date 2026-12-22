package com.cosmotune.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.cosmotune.media.segments.FakeBrandingProvider
import com.cosmotune.media.segments.FakeSegmentProvider
import com.cosmotune.media.segments.FakeVotesProvider
import com.cosmotune.theme.OnePalette
import com.cosmotune.ui.theme.*
import com.cosmotune.video.downloads.DownloadContainer
import com.cosmotune.video.downloads.DownloadController
import com.cosmotune.video.downloads.DownloadPrefs
import com.cosmotune.video.downloads.DownloadSidecar
import com.cosmotune.video.downloads.DownloadState
import com.cosmotune.video.downloads.FakeDownloadController
import com.cosmotune.video.feed.FakeSubscriptionFeed
import com.cosmotune.video.feed.FeedChannelGroup
import com.cosmotune.video.graph.LocalVideoGraph
import com.cosmotune.video.graph.VideoGraph
import com.cosmotune.video.library.FakeVideoLibrary
import com.cosmotune.video.model.AudioCodec
import com.cosmotune.video.model.Chapter
import com.cosmotune.video.model.ListItem
import com.cosmotune.video.model.Page
import com.cosmotune.video.model.PageToken
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.music.VideoMusicBridge
import com.cosmotune.video.nav.VideoRoute
import com.cosmotune.video.player.FakeVideoPlayerEngine
import com.cosmotune.video.player.controller.VideoPlayerController
import com.cosmotune.video.segments.SegmentPolicy
import com.cosmotune.video.select.StreamSelector
import com.cosmotune.video.settings.FakeVideoSettingsRepository
import com.cosmotune.video.settings.VideoSettings
import com.cosmotune.video.shorts.FakeShortsFeed
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.source.VideoSource
import com.cosmotune.video.ui.home.VideoHome
import com.cosmotune.video.ui.shell.LocalVideoNavigator
import com.cosmotune.video.ui.shell.VideoNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real Home, action handler and resume controller, with offline inputs and a recording engine. */
@OptIn(ExperimentalTestApi::class)
class VideoHomeInteractionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temporary = TemporaryFolder()
    private val playerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val navigator = VideoNavigator()
    private val library = FakeVideoLibrary()
    private val engine = FakeVideoPlayerEngine()
    private val item = FakeVideoSource.videos[1].copy(channelId = null, channelAvatarUrl = null, thumbnailUrl = null)
    private val width = mutableStateOf(320.dp)
    private val watchRequests = AtomicInteger()
    private val relatedRequests = AtomicInteger()

    @After fun stopPlayer() = playerScope.cancel()

    private fun showHome(cached: Boolean = true, downloads: DownloadController = FakeDownloadController(),
        uploads: List<VideoItem> = emptyList(), groups: List<FeedChannelGroup> = emptyList(),
        coverFixture: Boolean = false) {
        val kioskVideo = if (coverFixture) item.copy(thumbnailUrl = "file:///nonexistent-cosmotune-test-cover.jpg") else item
        val backing = FakeVideoSource()
        val source = object : VideoSource by backing {
            override suspend fun kiosk(id: String, page: PageToken?) = Page(listOf(kioskVideo), null)
            override suspend fun related(videoId: String) = listOf(ListItem.Video(item.copy(id = "related", title = "Another video", durationSec = 90)))
                .also { relatedRequests.incrementAndGet() }
            override fun cachedChapters(videoId: String) =
                if (cached && videoId == item.id) listOf(Chapter("The main part", 90_000, null)) else null

            override suspend fun details(videoId: String) = backing.details(videoId).also { watchRequests.incrementAndGet() }
        }
        // The kiosk caches a region's first page between Home instances. Isolate the artwork fixture.
        val settings = FakeVideoSettingsRepository(VideoSettings(deArrowThumbnails = false, deArrowTitles = false,
            feedGroups = groups, region = if (coverFixture) "IN" else VideoSettings().region))
        val segments = FakeSegmentProvider(emptyList())
        val playback = VideoPlayerController(source, engine, library, settings, segments, StreamSelector(), SegmentPolicy,
            metered = { false }, scope = playerScope, clock = { FakeVideoSource.NOW_MS })
        val graph = VideoGraph(
            source, library, settings, segments, FakeBrandingProvider(), FakeVotesProvider(),
            FakeSubscriptionFeed(FakeSubscriptionFeed.SAMPLE.copy(items = uploads)), downloads,
            playback, surface = null, music = object : VideoMusicBridge {
                override fun playAsSong(item: VideoItem) = Unit
            }, metered = { false }, shorts = FakeShortsFeed(),
        )
        compose.setContent {
            val colors = remember { CosmoColors::class.java.getConstructor(CosmoPaletteState::class.java)
                .newInstance(CosmoPaletteState(OnePalette.of(true), true)) }
            MaterialTheme {
                CompositionLocalProvider(
                    LocalCosmoColors provides colors, LocalCosmoType provides rememberCosmoType(), LocalReducedMotion provides true,
                    LocalVideoGraph provides graph, LocalVideoNavigator provides navigator,
                ) {
                    Box(Modifier.size(width.value, 720.dp)) { VideoHome(PaddingValues(), wide = width.value >= 840.dp) }
                }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("video:lead-bookmark").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun featuredVideoKeepsItsOwnFullFrameAtPhoneAndDesktopWidths() {
        showHome(coverFixture = true)
        fun bounds(tag: String) = compose.onNodeWithTag("video:lead-$tag", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
        fun checkFrame(sideBySide: Boolean) {
            val art = bounds("art")
            val details = bounds("details")
            val w = art.right - art.left
            val h = art.bottom - art.top
            assertTrue(w > 200.dp && details.right - details.left > 200.dp, "$art, $details")
            assertTrue(kotlin.math.abs(h.value - w.value * 9f / 16f) < 1.1f)
            assertTrue(if (sideBySide) details.right <= art.left else art.bottom <= details.top, "$art, $details")
        }
        checkFrame(false)
        compose.runOnIdle { width.value = 960.dp }
        checkFrame(true)
    }

    @Test fun directionsAndTabCannotBookmarkBehindTheFirstRunNotice() {
        val dismissed = mutableStateOf(false)
        var hiddenPress = false
        compose.setContent {
            val colors = remember { CosmoColors::class.java.getConstructor(CosmoPaletteState::class.java)
                .newInstance(CosmoPaletteState(OnePalette.of(true), true)) }
            MaterialTheme {
                CompositionLocalProvider(LocalCosmoColors provides colors, LocalCosmoType provides rememberCosmoType(),
                    LocalReducedMotion provides true) {
                    Box(Modifier.size(540.dp, 400.dp)) {
                        androidx.compose.material3.Button(onClick = { hiddenPress = true }) {
                            androidx.compose.material3.Text("Save video")
                        }
                        if (!dismissed.value) com.cosmotune.video.ui.notice.FirstRunNotice({ dismissed.value = true })
                    }
                }
            }
        }
        val ok = compose.onNodeWithText("Got it")
        ok.assertIsDisplayed().assertIsFocused().performKeyInput {
            pressKey(Key.DirectionUp)
            pressKey(Key.DirectionLeft)
            pressKey(Key.Tab)
        }
        ok.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        ok.assertDoesNotExist()
        compose.runOnIdle { assertTrue(dismissed.value && !hiddenPress) }
    }

    @Test fun theResumeCardCanBeClearedOrCompletedWithoutOpeningPlayback() {
        library.recordWatch(item, 100_000, 600_000)
        showHome()
        fun openMenu() {
            compose.onNode(hasContentDescription("More options") and hasAnyAncestor(hasTestTag("video:lead")),
                useUnmergedTree = true).performClick()
        }
        openMenu()
        compose.onNodeWithText("Remove from Continue watching").performClick()
        compose.runOnIdle {
            assertEquals(0L, library.history.value.single().positionMs)
            library.recordWatch(item, 110_000, 600_000)
        }
        openMenu()
        compose.onNodeWithText("Mark as completed").performClick()
        compose.runOnIdle {
            assertTrue(library.history.value.single().isWatched)
            assertEquals(0, watchRequests.get())
        }
    }

    @Test fun aChapterCacheMissKeepsTheTimeAndProgressWithoutResolvingPlayback() {
        showHome(cached = false)
        compose.runOnIdle { library.recordWatch(item, 100_000, 600_000) }
        compose.onNodeWithText("8:20 left").assertIsDisplayed()
        compose.onNodeWithTag("video:lead-progress", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Resume at 1:40").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, watchRequests.get()) }
    }

    @Test fun pausedHistoryHidesResumeAndSkipsInterestLookupsWithoutLosingWatchLater() {
        library.recordWatch(item, 100_000, 600_000)
        library.addToWatchLater(item.copy(id = "saved", title = "Only saved"))
        library.setHistoryPaused(true)
        showHome()
        compose.onNodeWithTag("video:lead-progress", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Continue watching").assertDoesNotExist()
        compose.onNodeWithTag("video:home-later").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Only saved").assertIsDisplayed()
        assertEquals(0, relatedRequests.get())
        compose.onNodeWithTag("video:lead").performScrollTo().performClick()
        compose.waitUntil(10_000) { engine.lastRequest != null }
        assertEquals(0L, engine.lastRequest?.startMs)
        assertEquals(100_000L, library.positionOf(item.id))
    }

    @Test fun theSelectedSubscriptionGroupFiltersTheShelfAndKeyboardBackRestoresTheVideo() {
        width.value = 960.dp
        library.recordWatch(item.copy(id = "prior", title = "Unfinished elsewhere"), 100_000, 600_000)
        val upload = item.copy(channelId = "second", title = "Second channel")
        val first = item.copy(id = "first", channelId = "first", title = "First channel")
        showHome(uploads = listOf(first, upload), groups = listOf(FeedChannelGroup("one", "My group", setOf("second"))))
        compose.onNodeWithText("Unfinished elsewhere").assertIsDisplayed()
        compose.onNodeWithText("My group").performScrollTo().performClick()
        val savedCard = compose.onNode(hasText("Second channel") and hasAnyAncestor(hasTestTag("video:home-subscriptions")))
        savedCard.performScrollTo().assertIsDisplayed().requestFocus().performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(10_000) { engine.lastRequest != null }
        // This fixture keeps Home composed. Move focus off the shelf to simulate the watch page.
        compose.onNodeWithTag("video:lead").requestFocus().assertIsFocused()
        compose.runOnIdle {
            assertEquals(VideoRoute.Watch(item.id), navigator.top)
            assertTrue(navigator.pop())
        }
        savedCard.assertIsFocused()
        compose.onNode(hasText("First channel") and hasAnyAncestor(hasTestTag("video:home-subscriptions"))).assertDoesNotExist()
    }

    @Test fun downloadedChaptersCanLabelTheFeaturedVideoWithoutOpeningTheWatchPage() {
        val media = temporary.newFile("clip.mp4")
        val sidecar = DownloadSidecar(
            item, listOf(Chapter("Offline chapter", 80_000, null)), emptyList(), emptyList(), "720p",
            DownloadContainer.MP4, null, AudioCodec.AAC, null, listOf(media.name), 0,
        )
        temporary.newFile(DownloadSidecar.fileName("clip")).writeText(DownloadSidecar.encode(sidecar))
        val fake = FakeDownloadController().apply { enqueue(item, DownloadPrefs().remembered) }
        val entry = fake.downloads.value.single().copy(state = DownloadState.Done(media.absolutePath, 100))
        showHome(cached = false, downloads = object : DownloadController by fake {
            override val downloads = MutableStateFlow(listOf(entry))
        })
        compose.runOnIdle { library.recordWatch(item, 100_000, 600_000) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("8:20 left · Offline chapter").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, watchRequests.get())
    }

    @Test fun saveAndRemoveStayOnHomeAndClearingHistoryLeavesWatchLaterAlone() {
        showHome()
        val bookmark = compose.onNodeWithTag("video:lead-bookmark")
        val progress = compose.onNodeWithTag("video:lead-progress", useUnmergedTree = true)
        progress.assertDoesNotExist()
        bookmark.assertIsOff().assertHeightIsAtLeast(48.dp).performTouchInput { click() }
        bookmark.assertIsOn().assertContentDescriptionEquals("Remove from Watch later")
        compose.runOnIdle {
            assertEquals(listOf(item), library.watchLater.value)
            assertNull(engine.lastRequest)
            assertEquals(VideoRoute.Home, navigator.top)
            library.recordWatch(item, 100_000, 600_000)
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("8:20 left · The main part").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, watchRequests.get())
        progress.assertIsDisplayed()
        compose.onNodeWithText("Continue watching").assertDoesNotExist()
        compose.onNodeWithText("10:00").assertIsDisplayed()
        compose.runOnIdle { library.clearHistory() }
        progress.assertDoesNotExist()
        bookmark.assertIsOn().performTouchInput { click() }
        bookmark.assertIsOff()
        compose.runOnIdle {
            assertTrue(library.watchLater.value.isEmpty())
            assertNull(engine.lastRequest)
            assertEquals(VideoRoute.Home, navigator.top)
        }
    }

    @Test fun wideBookmarkKeepsFocusAndDownMovesToResumeAtTheSavedTime() {
        width.value = 960.dp
        showHome()
        compose.runOnIdle { library.recordWatch(item, 100_000, 600_000) }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Resume at 1:40").fetchSemanticsNodes().isNotEmpty() }
        val bookmark = compose.onNodeWithTag("video:lead-bookmark")
        val resume = compose.onNodeWithContentDescription("Resume at 1:40")
        compose.onNodeWithTag("video:lead").requestFocus().performKeyInput { pressKey(Key.DirectionDown) }
        bookmark.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        bookmark.assertIsOn().assertIsFocused()
        compose.runOnIdle {
            assertNull(engine.lastRequest)
            assertEquals(VideoRoute.Home, navigator.top)
        }
        bookmark.performKeyInput { pressKey(Key.DirectionDown) }
        resume.assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        bookmark.assertIsFocused().performKeyInput { pressKey(Key.DirectionDown) }
        resume.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(10_000) { engine.lastRequest != null }
        compose.runOnIdle {
            assertEquals(VideoRoute.Watch(item.id), navigator.top)
            assertEquals(100_000L, engine.lastRequest?.startMs)
            assertEquals(1, watchRequests.get())
        }
    }
}
