package com.cosmotune.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.cosmotune.manga.data.*
import com.cosmotune.manga.ui.MangaApp
import com.cosmotune.ui.theme.*
import com.sun.net.httpserver.HttpServer
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** MG-06: downloading a series' unread chapters in one transfer, and checking the library for new chapters, on screen. */
@OptIn(ExperimentalTestApi::class)
class MangaLibraryInteractionTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val temporary = TemporaryFolder()
    private val requests = AtomicInteger()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        val image = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()
        createContext("/") { exchange ->
            requests.incrementAndGet()
            exchange.responseHeaders.add("Content-Type", "image/png")
            exchange.sendResponseHeaders(200, image.size.toLong())
            exchange.responseBody.use { it.write(image) }
        }
        start()
    }
    @After fun stop() = server.stop(0)

    @Test fun unreadChaptersDownloadTogetherAndAnUpdateCheckMarksTheNewChapter() {
        val store = MangaStore(temporary.newFolder())
        val details = AtomicInteger()
        val base = "http://127.0.0.1:${server.address.port}"
        val repository = MangaRepository(store) { config, _ -> object : MangaSource {
            override val config = config
            override suspend fun browse(query: String, offset: Int) = MangaBrowsePage(listOf(MangaBook("net:book", config.id, "Network series")), null)
            override suspend fun details(book: MangaBook): MangaBook {
                val count = if (details.incrementAndGet() == 1) 2 else 3
                return book.copy(chapters = (1..count).map { MangaChapter("net:c$it", book.id, config.id, "Chapter $it", "c$it", it.toFloat()) })
            }
            override suspend fun pages(chapter: MangaChapter) = (1..2).map { MangaPage("${chapter.id}:p$it", "$base/${chapter.url}/$it.png") }
        } }
        runBlocking { store.source(MangaSourceConfig("fixture:net", "mihon", "Net source")) }
        val colors = CosmoColors::class.java.getConstructor(CosmoPaletteState::class.java)
            .newInstance(CosmoPaletteState(CosmoBrandPalettes.of(true), true))
        compose.setContent {
            MaterialTheme(colorScheme = CosmoBrandPalettes.of(true).toColorScheme(darkColorScheme())) {
                CompositionLocalProvider(LocalCosmoColors provides colors, LocalCosmoType provides rememberCosmoType()) {
                    Box(Modifier.width(600.dp).fillMaxHeight()) { MangaApp(repository = repository) }
                }
            }
        }
        fun waitText(text: String, substring: Boolean = false) =
            compose.waitUntil(10_000) { compose.onAllNodesWithText(text, substring = substring).fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithText("Check for updates").assertDoesNotExist()
        compose.onNode(hasNavTab("Sources")).performClick()
        waitText("Net source", substring = true)
        compose.onNode(hasText("Net source", substring = true) and hasClickAction()).performClick()
        waitText("Network series")
        compose.onNodeWithText("Network series").performClick()
        waitText("Download, 2")
        compose.onNodeWithText("Download, 2").performScrollTo().performClick()
        compose.waitUntil(10_000) { store.state.value.downloads.keys == setOf("net:c1", "net:c2") }
        assertEquals(4, requests.get(), "two pages for each of the two chapters")
        assertTrue(store.state.value.books.any { it.id == "net:book" }, "downloading adds the series to the library")
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("Remove download").fetchSemanticsNodes().size == 2 }
        compose.onNodeWithText("Download, 2").assertDoesNotExist()

        // Back from the series to the source's catalogue, then back to the tabs.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNode(hasNavTab("Library")).performClick()
        // A library cover counts its unread chapters in the line under it.
        compose.waitUntil(10_000) { compose.onAllNodesWithText("2 unread", substring = true).fetchSemanticsNodes().isNotEmpty() }
        // Updates checks the library: its refresh action, or a pull.
        compose.onNode(hasNavTab("Updates")).performClick()
        compose.onNodeWithContentDescription("Check for updates").performClick()
        waitText("1 new chapter in 1 series")
        // The new chapter is counted on the Updates tab; the Library's heading and the series' cover count it as unread.
        compose.onNode(hasNavTab("Updates") and hasContentDescription("Updates, 1 new")).assertExists()
        compose.onNode(hasNavTab("Library")).performClick()
        compose.onNodeWithText("1 series, 3 unread", substring = true).assertExists()
        compose.onAllNodesWithText("3 unread", substring = true).assertCountEquals(2)   // the heading's, and the series' own
        assertEquals(setOf("net:c3"), MangaStore(store.root).state.value.newChapters, "the mark survives a restart")
        // The new chapter's row comes first on the page; the series' cover is the last of its name.
        compose.onAllNodesWithText("Network series").onLast().performClick()
        waitText("New", substring = true)
        compose.onNodeWithTag("manga:chapter:net:c3").performScrollTo().performTouchInput { longClick() }
        compose.onNodeWithText("Mark read").performClick()
        compose.waitUntil(5_000) { store.state.value.newChapters.isEmpty() }
    }
}
