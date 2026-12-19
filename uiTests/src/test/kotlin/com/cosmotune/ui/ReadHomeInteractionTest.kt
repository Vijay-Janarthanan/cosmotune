package com.cosmotune.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.cosmotune.cache.PageCache
import com.cosmotune.cache.SLOW_FRESH_MS
import com.cosmotune.manga.data.*
import com.cosmotune.manga.ui.MangaApp
import com.cosmotune.reading.data.*
import com.cosmotune.reading.ui.ReadApp
import com.cosmotune.ui.theme.*
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ReadHomeInteractionTest {
    private val compose = createComposeRule()
    private val temporary = TemporaryFolder()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(RetryOnComposeHarnessRace()).around(temporary).around(compose)

    private fun show(content: @Composable () -> Unit) {
        val colors = CosmoColors::class.java.getConstructor(CosmoPaletteState::class.java)
            .newInstance(CosmoPaletteState(CosmoBrandPalettes.of(true), true))
        compose.setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(LocalCosmoColors provides colors, LocalCosmoType provides rememberCosmoType(), LocalDensity provides Density(1f, 1f)) {
                    Box(Modifier.width(400.dp).fillMaxHeight()) { content() }
                }
            }
        }
    }

    @Test fun downFromTheReadingCardOpensOnlyThisChaptersNotes() {
        val repository = ReadingRepository(temporary.newFolder())
        val book = ReadingBook("first", "Atlas", format = ReadingFormat.EPUB, filePath = "atlas.epub")
        val here = ReadingLocator("part2.xhtml#start", 0.1)
        runBlocking {
            repository.store.update { it.copy(books = listOf(book, book.copy(id = "other"))) }
            repository.saveLocator(book.id, here, "The coast", 0.39)
            repository.saveBookmark(book.id, "The lighthouse", here.copy(resourceHref = "part2.xhtml#end"))
            repository.saveBookmark(book.id, "A different chapter", ReadingLocator("part1.xhtml"))
            repository.saveBookmark("other", "Another book", here)
        }
        show { ReadApp(repository) }
        compose.onNodeWithTag("books:hero-card").requestFocus().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithTag("books:chapter-notes").assertIsFocused().assertTextContains("The coast").performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("The lighthouse").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("A different chapter").assertDoesNotExist()
        compose.onNodeWithText("Another book").assertDoesNotExist()
        compose.onNodeWithText("Close").performClick()
        assertEquals(here, repository.state.value.progress.getValue(book.id).locator)
    }

    @Test fun aFirstVisitOffersOnlyClassicsWithAnEpubAndBothEntryPoints() {
        val feed = """<feed xmlns="http://www.w3.org/2005/Atom">
            <entry><id>coast</id><title>The coast</title>
            <link rel="enclosure" type="application/epub+zip" href="https://standardebooks.org/ebooks/author/coast/downloads/coast.epub"/></entry>
            <entry><id>incomplete</id><title>Listing only</title></entry></feed>"""
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val response = if (chain.request().url.host == "standardebooks.org") feed.toResponseBody("application/atom+xml".toMediaType())
                else """{"numFound":0,"docs":[]}""".toResponseBody("application/json".toMediaType())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(response).build()
        }.build()
        val repository = ReadingRepository(temporary.newFolder(), client = client)
        show { ReadApp(repository) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Full text").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Listing only").assertDoesNotExist()
        compose.onNodeWithText("Full text").performScrollTo().performClick()
        compose.onNodeWithTag("books:details").assertExists()
        compose.onNodeWithContentDescription("Back to books").performClick()
        compose.onNodeWithText("Import books").performScrollTo().requestFocus().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("Browse books").assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.onNodeWithTag("books:discover").assertExists()
    }

    private fun mangaLibrary(): MangaRepository {
        val store = MangaStore(temporary.newFolder())
        runBlocking { store.source(MangaSourceConfig("fixture", "mihon", "Reading catalogue")) }
        return MangaRepository(store) { config, _ -> object : MangaSource {
            override val config = config
            override suspend fun browse(query: String, offset: Int) = MangaBrowsePage(listOf(MangaBook("listing", config.id, "The islands")), null)
            override suspend fun details(book: MangaBook) = book
            override suspend fun pages(chapter: MangaChapter) = emptyList<MangaPage>()
        } }
    }

    @Test fun firstVisitKeepsImportBesideBrowseAndCatalogueResultsHaveNoProgress() {
        val repository = mangaLibrary()
        show { MangaApp(repository = repository) }
        compose.onNodeWithText("Browse sources").requestFocus().performKeyInput { pressKey(Key.DirectionRight) }
        compose.onNodeWithText("Import comic").assertIsFocused().assertHasClickAction()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("The islands").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("The islands").performScrollTo().performClick()
        compose.onNodeWithText("Catalogue listing", ignoreCase = true).assertExists()
        compose.onNodeWithTag("manga:series-position").assertDoesNotExist()
        assertEquals(0, repository.store.state.value.books.size)
    }

    @Test fun untouchedLibraryCanPreviewATitleWithoutSubscribingToASource() {
        val repository = MangaRepository(MangaStore(temporary.newFolder()))
        val fixture = MangaTrackerMatch("42", "Crossing", "Manga, 2020", null, "")
        PageCache.of(repository, persistent = false).entry("manga:explore:anilist", SLOW_FRESH_MS) { listOf(fixture) }.set(listOf(fixture))
        show { MangaApp(repository = repository) }
        compose.onNodeWithTag("manga:listing:42").performScrollTo().requestFocus().performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Choose a source").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Catalogue listing").assertExists()
        compose.onNodeWithText("Choose a source").performClick()
        compose.onNodeWithTag("manga:sources:list").assertExists()
        assertEquals(emptyList(), repository.store.state.value.sources)
        assertEquals(emptyList(), repository.store.state.value.books)
        assertEquals(false, repository.store.state.value.sourceSetupConsidered)
    }

    @Test fun aRemoteCanReachBothContinueAndTheSavedEditionDetails() {
        val repository = mangaLibrary()
        val chapter = MangaChapter("c2", "series", "fixture", "Chapter 2", "2", number = 2f, language = "en")
        val next = chapter.copy(id = "c3", number = 3f, title = "Chapter 3")
        val book = MangaBook("series", "fixture", "Crossing", chapters = listOf(chapter, next))
        runBlocking {
            repository.store.save(book)
            repository.store.progress(MangaProgress("series", "c2", page = 5, pageCount = 22))
            repository.store.update { it.copy(newChapters = setOf("c3")) }
        }
        show { MangaApp(repository = repository) }
        val poster = compose.onNodeWithTag("manga:home:series")
        poster.assertTextContains("Chapter 2 · p. 6").assertTextContains("English · 1 new")
        poster.requestFocus().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithContentDescription("Continue Crossing").assertIsFocused().performKeyInput { pressKey(Key.DirectionUp) }
        poster.assertIsFocused().performKeyInput { pressKey(Key.Enter) }
        compose.onNodeWithTag("manga:series-position").assertTextContains("Page 6 of 22 · 16 pages left")
        compose.onNodeWithTag("manga:series-edition").assertTextContains("English")
    }
}
