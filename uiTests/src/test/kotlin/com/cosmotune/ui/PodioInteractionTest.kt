package com.cosmotune.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.cosmotune.podio.*
import com.cosmotune.podio.ui.*
import okhttp3.mockwebserver.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class PodioInteractionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temporary = TemporaryFolder()
    private val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
    private fun server(feedFailures: Int = 0, feedDelayMs: Long = 0,
        feedCalls: java.util.concurrent.atomic.AtomicInteger = java.util.concurrent.atomic.AtomicInteger(),
        feedAddress: String? = null) = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request.requestUrl.toString()
                val feed = request.path.orEmpty().startsWith("/feed")
                if (feed && feedCalls.incrementAndGet() <= feedFailures) return MockResponse().setResponseCode(503)
                val body = when {
                    request.path.orEmpty().startsWith("/json/stations") -> """[{"stationuuid":"station-one","name":"Test Radio","country":"India","language":"Tamil","url_resolved":"https://audio.example/live","geo_lat":13.08,"geo_long":80.27}]"""
                    request.path.orEmpty().startsWith("/search") -> """{"results":[{"collectionName":"Test podcast","artistName":"A host","feedUrl":"${feedAddress ?: url("/feed")}"}]}"""
                    request.path.orEmpty().startsWith("/0.2") -> """{"data":[]}"""
                    request.path.orEmpty().startsWith("/feed") -> """<rss><channel><title>Test podcast</title><item><guid>episode-one</guid><title>A real episode</title><enclosure url="https://audio.example/episode.mp3" type="audio/mpeg"/></item></channel></rss>"""
                    else -> "{}"
                }
                return MockResponse().setBody(body).apply { if (feed) setBodyDelay(feedDelayMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
            }
        }
    }

    /** Real directories/publishers use different origins; a cancelled radio call must not share their test socket. */
    private inner class Fixture(feedFailures: Int = 0, feedDelayMs: Long = 0,
        feedCalls: java.util.concurrent.atomic.AtomicInteger = java.util.concurrent.atomic.AtomicInteger()) : AutoCloseable {
        private val radio = server()
        private val publisher = server(feedFailures, feedDelayMs, feedCalls)
        private val apple = server(feedAddress = publisher.url("/feed").toString())
        private val fyyd = server()
        val catalogue = PodioCatalogue(radioMirrors = listOf(radio.url("/").toString()),
            appleBase = apple.url("/").toString().trimEnd('/'), fyydBase = fyyd.url("/").toString().trimEnd('/'))
        override fun close() { listOf(radio, publisher, apple, fyyd).forEach { it.close() } }
    }
    @Test fun aRadioDetourKeepsTheUnfollowedEpisodeAndItsQueueOnHome() {
        Fixture().use { fixture ->
            val file = temporary.newFile("radio-detour.json")
            val library = PodioLibrary(file)
            val queue = library.queue()
            val show = PodcastShow("show", "From search", "Publisher", "https://example.org/feed")
            val first = PodioQueueEntry(PodcastEpisode("abc", "Started episode", show.title, "https://example.org/a.mp3", durationSeconds = 600), show)
            val second = PodioQueueEntry(first.episode.copy(id = "def", title = "Second episode", url = "https://example.org/b.mp3"), show)
            queue.update { PodioQueueState(first, listOf(second)) }
            library.recordProgress(first.id, 120_000, 600_000)
            val station = RadioStation("test-id", "Current station", "https://example.org/radio", language = "Tamil")
            library.update { PodioHistory.played(it, station) }
            var resumed = -1L
            var upcoming = emptyList<PodioItem>()
            compose.setContent { PodioTestTheme { Box(Modifier.size(390.dp, 844.dp)) {
                PodioApp(file, PodioPlayback(id = station.item().id, title = station.name), { _, _ -> }, {}, {}, {}, {},
                    directory = fixture.catalogue, onPlayQueue = { _, position, rest -> resumed = position; upcoming = rest })
            } } }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("podio:home:queue").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("8 min left", substring = true).assertIsDisplayed()
            compose.onNode(podioTab("Radio")).performClick()
            compose.onNodeWithTag("podio:on-air").assertIsDisplayed()
            compose.onNodeWithTag("podio:on-air:tuner").performClick()
            compose.onNodeWithTag("podio:tuner").assertExists()
            podcastsTab().performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.onNodeWithText("Started episode").performClick()
            compose.runOnIdle {
                assertEquals(120_000L, resumed)
                assertEquals(listOf(second.id), upcoming.map { it.id })
            }
            compose.onNodeWithTag("podio:home:queue").performClick()
            compose.onNodeWithTag("podio:queue").assertExists()
        }
    }
    @Test fun radioFavouritesPodcastBrowsingAndEpisodePlayUseTheRealPage() {
        Fixture().use { fixture ->
            val file = temporary.newFile("library.json")
            val playing = mutableStateOf(PodioPlayback())
            val played = mutableListOf<PodioItem>()
            val directory = fixture.catalogue
            compose.setContent { PodioTestTheme { Box(Modifier.size(1200.dp, 820.dp)) {
                PodioApp(file, playing.value, onPlay = { item, _ -> played += item; playing.value = PodioPlayback(item.id, item.title, item.author, playing = true, rate = 1.5f) },
                    onToggle = {}, onSeek = {}, onSpeed = {}, onMusic = {},
                    directory = directory)
            } } }
            // Search is the round button at the head of the rail; from Radio its page lists every station of the directory's answer.
            compose.onNode(podioTab("Radio")).performClick()
            compose.onNodeWithContentDescription("Search").performClick()
            searchFor("test")
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Test Radio").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithContentDescription("Save favourite").performClick()
            // The UI publishes the saved state only after the rename commits. Reopening the
            // destination repeatedly while it is being replaced can itself deny the Windows move.
            try {
                compose.waitUntil(20_000) { compose.onAllNodesWithContentDescription("Remove favourite").fetchSemanticsNodes().isNotEmpty() }
            } catch (error: Throwable) {
                println("Podio fixture requests: $requests")
                println(runCatching { compose.onNodeWithTag("podio:root").printToString() }.getOrNull())
                throw error
            }
            assertEquals(1, PodioLibrary(file).state.value.stations.size)
            snapshot("podio-desktop.png")
            compose.onNodeWithText("Test Radio").performClick()
            compose.runOnIdle { assertTrue(played.single().live) }
            podcastsTab().performSemanticsAction(SemanticsActions.OnClick) { it() }
            podcastsTab().assertIsSelected()
            waitForDirectory()
            compose.onNodeWithText("Test podcast").assertHasClickAction().performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.waitUntil(10_000) { compose.onAllNodesWithText("A real episode").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("A real episode").performClick()
            compose.runOnIdle { assertEquals("https://audio.example/episode.mp3", played.last().url); assertFalse(played.last().live) }
            compose.onNodeWithText("1.5×").assertIsDisplayed()
            snapshot("podio-before-follow.png")
            // Follow is the show header's round + button; once followed it reads "Following".
            compose.onNodeWithContentDescription("Follow").assertHasClickAction().performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Follow").fetchSemanticsNodes().isEmpty() }
            assertEquals("Test podcast", PodioLibrary(file).state.value.shows.single().title)
            snapshot("podio-podcast.png")
        }
    }
    @Test fun thePhoneLayoutKeepsBothSectionsAndTheFeedEntryUsable() {
        Fixture().use { fixture ->
            val file = temporary.newFile("phone.json")
            val directory = fixture.catalogue
            compose.setContent { PodioTestTheme { Box(Modifier.size(412.dp, 892.dp)) {
                PodioApp(file, PodioPlayback(), { _, _ -> }, {}, {}, {}, {}, directory = directory)
            } } }
            // The phone opens on Podio's home; Radio has the stations as discs and the Globe chip, under the dock's four labelled tabs.
            compose.onNodeWithTag("podio:podcasts").assertExists()
            compose.onNode(podioTab("Radio")).performClick()
            compose.onNodeWithTag("podio:radio").assertExists()
            compose.onNodeWithText("Globe").assertExists()
            listOf("Home", "Radio", "Shows", "Saved").forEach { compose.onNode(podioTab(it)).assertExists() }
            snapshot("podio-phone-radio.png")
            compose.onNodeWithContentDescription("Search").performClick()
            searchFor("test")
            compose.waitUntil(10_000) { compose.onAllNodesWithText("Test Radio").fetchSemanticsNodes().isNotEmpty() }
            snapshot("podio-phone.png")
            // A tab leaves the search.
            podcastsTab().performClick()
            waitForDirectory()
            snapshot("podio-phone-podcasts.png")
            compose.onNodeWithContentDescription("Add by RSS address").performClick()
            compose.onNodeWithText("Podcast feed or show link").assertExists()
            compose.onNodeWithText("Cancel").performClick()
        }
    }

    @Test fun episodeTitleOpensThePlayingEpisodeWithoutRestartingItOnDesktopAndTablet() {
        Fixture().use { fixture ->
            val file = temporary.newFile("episode-open.json")
            val nav = com.cosmotune.ui.blocks.ModeNav
            nav.podioTab.value = "Home"
            nav.podioSaved.value = false
            nav.podioDetail.value = false
            val viewport = mutableStateOf(1060)
            var restarts = 0
            val episode = PodioPlayback("podio:episode:daily", "The daily episode", "Show", true, positionMs = 17_000, durationMs = 1_475_000)
            compose.setContent { PodioTestTheme { Box(Modifier.size(viewport.value.dp, 740.dp)) {
                // A resized desktop still takes Back from the shell, even where it draws the narrow dock.
                PodioApp(file, episode, { _, _ -> restarts++ }, {}, {}, {}, {},
                    showNavigation = viewport.value < 1060, followModeNav = true, directory = fixture.catalogue)
            } } }
            compose.onAllNodesWithTag("podio:player").assertCountEquals(1)
            compose.onNodeWithTag("podio:mini").assertDoesNotExist()
            snapshot("podio-desktop-playing.png")
            compose.onNodeWithTag("podio:open-player").assertIsDisplayed().performClick()
            compose.onNodeWithTag("podio:episode-player").assertIsDisplayed()
            compose.onNodeWithTag("podio:player").assertDoesNotExist()
            snapshot("podio-desktop-expanded.png")
            compose.runOnIdle { nav.podioSearch.back.tryEmit(Unit) }
            compose.onNodeWithTag("podio:episode-player").assertDoesNotExist()
            compose.runOnIdle { nav.podioOpenPlayer.value = true }
            compose.onNodeWithTag("podio:episode-player").assertIsDisplayed()
            compose.runOnIdle { nav.podioSearch.back.tryEmit(Unit) }
            compose.onNodeWithTag("podio:episode-player").assertDoesNotExist()
            compose.runOnIdle { viewport.value = 710 }
            compose.onNodeWithTag("podio:open-player").assertIsDisplayed().performClick()
            compose.onNodeWithTag("podio:episode-player").assertIsDisplayed()
            compose.runOnIdle { nav.podioSearch.back.tryEmit(Unit) }
            compose.onNodeWithTag("podio:episode-player").assertDoesNotExist()
            compose.runOnIdle { viewport.value = 390 }
            compose.onNodeWithTag("podio:player").assertDoesNotExist()
            compose.onAllNodesWithTag("podio:mini").assertCountEquals(1)
            compose.onNodeWithText(episode.title).assertIsDisplayed().performClick()
            compose.onNodeWithTag("podio:episode-player").assertIsDisplayed()
            compose.onNodeWithTag("podio:mini").assertDoesNotExist()
            assertEquals(0, restarts)
        }
    }

    @Test fun closingPodcastSearchRestoresTheCharts() {
        Fixture().use { fixture ->
            val file = temporary.newFile("search-close.json")
            compose.setContent { PodioTestTheme { Box(Modifier.size(412.dp, 892.dp)) {
                PodioApp(file, PodioPlayback(), { _, _ -> }, {}, {}, {}, {}, directory = fixture.catalogue)
            } } }
            podcastsTab().performClick()
            waitForDirectory()
            compose.onNodeWithContentDescription("Search").performClick()
            val field = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("podio:search")))
            field.performTextInput("different podcast")
            field.performImeAction()
            compose.waitUntil(10_000) {
                requests.any { it.contains("different%20podcast") || it.contains("different+podcast") }
            }
            podcastsTab().performClick()
            // Its tab leaves the search; the page head's line names the chart again ("Popular, Top charts"), not the search.
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Popular,", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("Results for", substring = true, ignoreCase = true).assertDoesNotExist()
        }
    }

    @Test fun episodesListTheFollowedShowsAndTheGlobeCanFillThePhone() {
        Fixture().use { fixture ->
            val file = temporary.newFile("episodes.json")
            val feed = runBlocking { fixture.catalogue.podcasts("Test") }.first { it.title == "Test podcast" }
            PodioLibrary(file).update { it.copy(shows = listOf(feed)) }
            val played = mutableListOf<PodioItem>()
            compose.setContent { PodioTestTheme { Box(Modifier.size(412.dp, 892.dp)) {
                PodioApp(file, PodioPlayback(), { item, _ -> played += item }, {}, {}, {}, {}, directory = fixture.catalogue)
            } } }
            compose.onNode(podioTab("Radio")).performClick()
            // The Globe chip opens the globe on the whole phone: the dock steps aside, the sheet of stations stays over its foot.
            compose.onNodeWithText("Globe").performClick()
            compose.onNodeWithTag("podio:radio-full").assertExists()
            compose.onNodeWithTag("podio:sheet").assertExists()
            compose.onNode(podioTab("Shows")).assertDoesNotExist()
            compose.onNodeWithContentDescription("Close full screen map").performClick()
            // Following: the newest episodes of the followed shows.
            compose.onNode(podioTab("Shows")).performClick()
            compose.waitUntil(20_000) { compose.onAllNodesWithText("A real episode").fetchSemanticsNodes().isNotEmpty() }
            snapshot("podio-phone-episodes.png")
            compose.onNodeWithText("A real episode").performClick()
            compose.runOnIdle { assertEquals("https://audio.example/episode.mp3", played.single().url) }
            // Following keeps the followed show as a record (its title over its publisher) in its Shows segment, beside New.
            compose.onNodeWithTag("podio:following:shows").performClick()
            compose.onNode(hasText("Test podcast") and hasText("A host")).assertExists()
            snapshot("podio-phone-library.png")
        }
    }

    @Test fun failedFeedsRetryTheSameAddressAndLeavingCancelsALateRefresh() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        Fixture(feedFailures = 1, feedDelayMs = 400, feedCalls = calls).use { fixture ->
            val directory = fixture.catalogue
            val file = temporary.newFile("retry.json")
            compose.setContent { PodioTestTheme { Box(Modifier.size(1200.dp, 820.dp)) {
                PodioApp(file, PodioPlayback(), { _, _ -> }, {}, {}, {}, {}, directory = directory)
            } } }
            podcastsTab().performSemanticsAction(SemanticsActions.OnClick) { it() }
            waitForDirectory()
            compose.onNodeWithText("Test podcast").performSemanticsAction(SemanticsActions.OnClick) { it() }
            try {
                compose.waitUntil(10_000) { compose.onAllNodesWithText("Couldn't load this podcast feed. Please retry.").fetchSemanticsNodes().isNotEmpty() }
            } catch (error: Throwable) {
                println("Podio feed calls: ${calls.get()}, fixture requests: $requests")
                println(runCatching { compose.onNodeWithTag("podio:root").printToString() }.getOrNull())
                throw error
            }
            compose.onNodeWithText("Retry").performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.waitUntil(10_000) { compose.onAllNodesWithText("A real episode").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(2, calls.get())
            // Refresh is in the show's More menu now.
            compose.onNodeWithContentDescription("More").performSemanticsAction(SemanticsActions.OnClick) { it() }
            compose.onNodeWithText("Refresh").performClick()
            compose.waitUntil(5_000) { calls.get() == 3 }
            compose.onNode(podioTab("Radio")).performSemanticsAction(SemanticsActions.OnClick) { it() }
            // Let the delayed response finish: it must not replace the newly selected Radio page.
            Thread.sleep(500)
            compose.waitForIdle()
            compose.onNodeWithTag("podio:show").assertDoesNotExist()
            compose.onNodeWithTag("podio:radio").assertIsDisplayed()
        }
    }
    @Test fun downloadsAreRemovedOnlyOnceTheirUndoRunsOut() {
        Fixture().use { fixture ->
            val file = temporary.newFile("downloads.json")
            val episode = PodioItem("podio:episode:one", "Saved episode", "Test show", "https://audio.example/episode.mp3")
            val downloads = mutableStateOf(listOf(episode))
            val removed = java.util.concurrent.CopyOnWriteArrayList<String>()
            compose.setContent { PodioTestTheme { Box(Modifier.size(412.dp, 892.dp)) {
                // The window's "Removed · Undo" snackbar, as the app's shell provides it.
                androidx.compose.runtime.CompositionLocalProvider(com.cosmotune.ui.orbit.LocalOrbitUndo provides com.cosmotune.ui.orbit.rememberOrbitUndo()) {
                    PodioApp(file, PodioPlayback(), { _, _ -> }, {}, {}, {}, {}, directory = fixture.catalogue,
                        downloadedEpisodes = downloads.value, onRemoveDownload = {
                            removed += it.id
                            downloads.value = downloads.value.filter { downloaded -> downloaded.id != it.id }
                            true
                        })
                }
            } } }
            compose.onNode(podioTab("Saved")).performClick()
            // Remove takes the episode off the list at once and offers Undo; Undo puts it back and deletes nothing.
            compose.onNodeWithContentDescription("Remove downloaded episode").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Saved episode").fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText("Removed", substring = true).assertExists()
            compose.onNodeWithText("Undo").performClick()
            compose.waitUntil(5_000) { compose.onAllNodesWithText("Saved episode").fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle { assertTrue(removed.isEmpty()) }
            // Removed again and left alone, the file goes once Undo has run out (10 s), and only this once.
            compose.onNodeWithContentDescription("Remove downloaded episode").performClick()
            compose.waitUntil(20_000) { removed.isNotEmpty() && compose.onAllNodesWithText("No downloads").fetchSemanticsNodes().isNotEmpty() }
            compose.runOnIdle { assertEquals(listOf(episode.id), removed.toList()) }
        }
    }

    /** The Podcasts tab of the dock or the rail (the page's own title says "Podcasts" too). */
    /** Types [text] in the search page's box and searches it. */
    private fun searchFor(text: String) {
        val field = compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("podio:search")))
        field.performTextInput(text)
        field.performImeAction()
    }
    private fun podcastsTab() = compose.onNode(podioTab("Home") and hasAnyAncestor(hasTestTag("podio:root")) and !hasAnyAncestor(hasTestTag("podio:search")))

    private fun snapshot(name: String) {
        val path = File("build/podio-previews/$name").apply { parentFile.mkdirs() }
        ImageIO.write(compose.onNodeWithTag("podio:root").captureToImage().toAwtImage(), "png", path)
    }

    private fun waitForDirectory() {
        try {
            // The catalogue's bounded HTTP call is 15 seconds; allow it to settle before the UI deadline.
            compose.waitUntil(20_000) { compose.onAllNodesWithText("Test podcast").fetchSemanticsNodes().isNotEmpty() }
        } catch (error: Throwable) {
            println("Podio fixture requests: $requests")
            println(runCatching { compose.onNodeWithTag("podio:root").printToString() }.getOrNull())
            throw error
        }
    }
}
