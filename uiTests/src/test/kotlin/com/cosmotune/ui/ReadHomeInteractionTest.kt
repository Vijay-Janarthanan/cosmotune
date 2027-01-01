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
import com.cosmotune.reading.ui.LocalReadingAudio
import com.cosmotune.reading.ui.ReadApp
import com.cosmotune.reading.ui.ReadingAudioHost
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

    @Test fun failedRecordingCanOpenAndPlayAnotherReadingAtItsOwnPlace() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val body = if (req.url.queryParameter("q").orEmpty().contains("librivoxaudio"))
                """{"response":{"docs":[
                    {"identifier":"one","title":"Moon Stories (Version 1)","creator":"A. Writer"},
                    {"identifier":"two","title":"Moon Stories (Version 2)","creator":"A. Writer"},
                    {"identifier":"three","title":"Moon Stories Part 3","creator":"A. Writer"}]}}"""
            else """{"docs":[],"numFound":0}"""
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val repo = ReadingRepository(temporary.newFolder(), client = client)
        val one = ReadingAudiobook("librivox:one", "Moon Stories (Version 1)", author = "A. Writer", remoteId = "one",
            source = ReadingAudioSource.LIBRIVOX, tracks = listOf(ReadingAudioTrack("one", durationMs = 600_000)), positionMs = 90_000)
        val two = one.copy(id = "librivox:two", remoteId = "two", title = "Moon Stories (Version 2)", positionMs = 25_000,
            tracks = listOf(ReadingAudioTrack("two", durationMs = 600_000)))
        runBlocking { repo.store.update { it.copy(audiobooks = listOf(one, two)) } }
        val plays = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Long>>()
        val host = ReadingAudioHost({ queue, index, place ->
            plays += queue[index].id to place
            if (plays.size == 1) error("Playback failed")
        }, {}, {}, {})
        show { CompositionLocalProvider(LocalReadingAudio provides host) { ReadApp(repo) } }
        compose.onNodeWithTag("books:home").performScrollToNode(hasTestTag("books:home:Listen"))
        // A lazy list can compose the row under the floating dock. Activate the focused row with Enter.
        compose.onNodeWithTag("books:home:Listen").performScrollTo().requestFocus().performKeyInput { pressKey(Key.Enter) }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("books:listen").fetchSemanticsNodes().isNotEmpty() }
        val original = "books:listen:book:librivox:one"
        compose.onNodeWithTag("books:listen").performScrollToNode(hasTestTag(original))
        compose.onNodeWithTag(original).performScrollTo().requestFocus().performKeyInput { pressKey(Key.Enter) }
        compose.onNodeWithTag("books:audiobook:play").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("books:audiobook:stalled").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("books:audiobook:alternatives").performScrollTo().performClick()
        val choice = "books:audiobook:choice:librivox:two"
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(choice).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("books:audiobook:choice:librivox:three").assertDoesNotExist()
        compose.onNodeWithTag(choice).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("books:audiobook:choices").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("books:audiobook:stalled").assertDoesNotExist()
        compose.onNodeWithTag("books:audiobook:play").performScrollTo().performClick()
        compose.waitUntil(5_000) { plays.size == 2 }
        assertEquals(listOf(ReadingAudioHost.itemId(one.id, 0) to 90_000L, ReadingAudioHost.itemId(two.id, 0) to 25_000L), plays.toList())
        assertEquals(listOf(one, two), repo.state.value.audiobooks)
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

    @Test fun missingFileOffersAReviewBeforeCopyingAndCancelKeepsTheOriginalPlace() {
        val repository = ReadingRepository(temporary.newFolder())
        val original = runBlocking { repository.importFile("Coast.txt") { "The light on the cliff.".byteInputStream() } }
        val edition = runBlocking { repository.importFile("Another coast.txt") { "New preface. The light on the cliff.".byteInputStream() } }
        val here = ReadingLocator("OEBPS/c0001.xhtml", 0.67)
        runBlocking {
            repository.saveLocator(original.id, here)
            repository.saveHighlight(original.id, "OEBPS/c0001.xhtml", 0, 22, "The light on the cliff", ReadingMarkStyle.BLUE, 0.2, "See this.")
        }
        check(java.io.File(original.filePath).delete())
        show { ReadApp(repository) }
        compose.onNodeWithTag("books:hero-card").requestFocus().performKeyInput { pressKey(Key.Enter) }
        compose.onNodeWithTag("books:book").performScrollToNode(hasTestTag("books:missing"))
        compose.onNodeWithText("Find file").performClick()
        compose.onNodeWithTag("books:recover").performScrollToNode(hasTestTag("books:recover:edition:${edition.id}"))
        compose.onNodeWithTag("books:recover:edition:${edition.id}").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("books:recover:summary").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("books:recover:summary").assertTextContains("1 highlight", substring = true)
        compose.onNodeWithText("Close").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("books:hero-card").assertIsFocused()
        assertEquals(here, repository.state.value.progress.getValue(original.id).locator)
        assertEquals(listOf(original.id), repository.state.value.highlights.map { it.bookId })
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

    private fun completeBooksClient() = OkHttpClient.Builder().addInterceptor { chain ->
        val url = chain.request().url
        val second = url.queryParameter("page") == "2"
        val id = if (second) 42 else 41
        val title = if (second) "Island Two" else "Island One"
        val body = if (url.host == "gutendex.com")
            """{"count":33,"next":${if (second) "null" else "\"https://gutendex.com/books/?page=2\""},"results":[
               {"id":$id,"title":"$title","media_type":"Text","copyright":false,"authors":[{"name":"A Writer"}],
                "formats":{"application/epub+zip":"https://www.gutenberg.org/ebooks/$id.epub3.images"}},
               {"id":50,"title":"No full file","media_type":"Text","copyright":false,"formats":{}}]}"""
        else """{"docs":[]}"""
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
    }.build()

    @Test fun freeShelfOffersTheFullEpubAndKeepsTheAudiobookLookup() {
        val library = ReadingRepository(temporary.newFolder(), client = completeBooksClient())
        show { ReadApp(library) }
        val cover = "books:shelf-book:gutenberg:41"
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(cover).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("No full file").assertDoesNotExist()
        compose.onNodeWithTag(cover).requestFocus().performKeyInput { pressKey(Key.Enter) }
        compose.onNodeWithTag("books:details").performScrollToNode(hasText("Download EPUB"))
        compose.onNodeWithText("Download EPUB").assertExists()
        compose.onNodeWithTag("books:details").performScrollToNode(hasTestTag("books:find:librivox"))
        compose.onNodeWithTag("books:find:librivox").assertExists()
        compose.onNodeWithContentDescription("Back to books").performScrollTo().performClick()
        compose.onNodeWithText("Show all").performClick()
        compose.onNodeWithTag("books:discover").assertExists()
        compose.waitUntil(8_000) { compose.onAllNodesWithText("Island One").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Load more books").performScrollTo().performClick()
        compose.waitUntil(8_000) { compose.onAllNodesWithText("Island Two").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Island One").assertExists()
    }

    @Test fun defaultSearchReturnsDownloadableEditionsAndLoadsTheNextPage() {
        val library = ReadingRepository(temporary.newFolder(), client = completeBooksClient())
        show { ReadApp(library) }
        compose.runOnIdle { com.cosmotune.ui.blocks.ModeNav.mangaSearch.tap() }
        compose.onNode(hasSetTextAction()).performTextInput("Island")
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("books:more-results").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Island One").assertExists()
        compose.onNodeWithText("No full file").assertDoesNotExist()
        compose.onNodeWithTag("books:more-results").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Island Two").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Island One").assertExists()
        compose.onNodeWithTag("books:more-results").assertDoesNotExist()
    }

    @Test fun publisherCheckOffersTheOriginalBookLinkWithoutImportingTheVerificationPage() {
        val edition = "https://standardebooks.org/ebooks/author/coast/downloads/coast.epub"
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val result = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            when {
                request.url.toString() == edition -> result.code(302).message("Found")
                    .header("Location", "/human-verifications/new?redirect=fixture").body("".toResponseBody())
                request.url.host == "standardebooks.org" -> result.code(200).message("OK").body("""
                    <feed xmlns="http://www.w3.org/2005/Atom"><entry><id>coast</id><title>The coast</title>
                    <link rel="enclosure" type="application/epub+zip" href="$edition"/></entry></feed>
                """.trimIndent().toResponseBody("application/atom+xml".toMediaType()))
                else -> result.code(200).message("OK").body("""{"docs":[]}""".toResponseBody())
            }.build()
        }.build()
        val library = ReadingRepository(temporary.newFolder(), client = client)
        var opened: String? = null
        val handler = object : androidx.compose.ui.platform.UriHandler {
            override fun openUri(uri: String) { opened = uri }
        }
        show { CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides handler) { ReadApp(library) } }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("The coast").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("The coast").performScrollTo().performClick()
        val details = compose.onNodeWithTag("books:details")
        details.performScrollToNode(hasText("Download EPUB", substring = true))
        compose.onNodeWithText("Download EPUB", substring = true).performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Open Standard Ebooks").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Open Standard Ebooks").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(edition, opened)
            assertEquals(0, library.state.value.books.size)
        }
    }

    @Test fun choosingAnAlternateEditionAndUsingSidebarSearchLeavesNoDetailAboveResults() {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val response = when (chain.request().url.host) {
                "standardebooks.org" -> """<feed xmlns="http://www.w3.org/2005/Atom">
                    <entry><id>coast</id><title>The coast</title>
                    <link rel="enclosure" type="application/epub+zip" href="https://standardebooks.org/ebooks/author/coast/downloads/coast.epub"/></entry>
                    </feed>""".toResponseBody("application/atom+xml".toMediaType())
                else -> """{"numFound":1,"docs":[{"key":"/works/OL42W","title":"The coast illustrated","author_name":["An Author"]}]}"""
                    .toResponseBody("application/json".toMediaType())
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(response).build()
        }.build()
        val library = ReadingRepository(temporary.newFolder(), client = client)
        show { ReadApp(library) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("The coast").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("The coast").performScrollTo().performClick()
        compose.onNodeWithTag("books:details").performScrollToNode(hasTestTag("books:find:openlibrary"))
        compose.onNodeWithTag("books:find:openlibrary").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("The coast illustrated").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("The coast illustrated").performScrollTo().performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("books:details").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("books:details").performScrollToNode(hasTestTag("books:editions"))
        compose.onNodeWithTag("books:editions").assertExists()
        val nav = com.cosmotune.ui.blocks.ModeNav.mangaSearch
        compose.runOnIdle { nav.back.tryEmit(Unit) }
        compose.onNodeWithTag("books:details").performScrollToNode(hasTestTag("books:find:openlibrary"))
        compose.onNodeWithTag("books:find:openlibrary").performScrollTo().assertExists()
        compose.runOnIdle { nav.tap() }
        compose.onNodeWithTag("books:details").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).assertIsDisplayed()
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
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("manga:home:series").assertIsFocused()
    }

    @Test fun aWithdrawnChapterShowsTheSavedPageAndAnySourceFailureBeforeSwitching() {
        val store = MangaStore(temporary.newFolder())
        val original = MangaChapter("old:2", "old", "library", "Chapter 2", "2", number = 2f, language = "en")
        val other = original.copy(id = "new:2", bookId = "new", sourceId = "working")
        val book = MangaBook("old", "library", "Crossing", chapters = listOf(original))
        val replacement = MangaBook("new", "working", "Crossing")
        runBlocking {
            store.source(MangaSourceConfig("library", "mihon", "Library"))
            store.source(MangaSourceConfig("failed", "mihon", "Hill"))
            store.source(MangaSourceConfig("working", "mihon", "Valley"))
            store.save(book)
            store.progress(MangaProgress(book.id, original.id, 5, 22))
            store.refreshed(book.copy(chapters = emptyList()))
        }
        val repository = MangaRepository(store) { config, _ -> object : MangaSource {
            override val config = config
            override suspend fun browse(query: String, offset: Int): MangaBrowsePage {
                if (config.id == "failed") error("Unavailable")
                return MangaBrowsePage(if (config.id == "working") listOf(replacement) else emptyList(), null)
            }
            override suspend fun details(book: MangaBook) = if (book.id == replacement.id) book.copy(chapters = listOf(other)) else book
            override suspend fun pages(chapter: MangaChapter) = emptyList<MangaPage>()
        } }
        show { MangaApp(repository = repository) }
        compose.onNodeWithTag("manga:home:old").performClick()
        compose.onNodeWithTag("manga:chapters").performScrollToNode(hasTestTag("manga:recover"))
        compose.onNodeWithText("Find edition").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("manga:migrate:failures").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("manga:migrate:failures").assertTextContains("Hill", substring = true)
        compose.onNodeWithTag("manga:migrate").performScrollToNode(hasTestTag("manga:migrate:match:new"))
        compose.onNodeWithTag("manga:migrate:match:new").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("manga:migrate:summary").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("manga:migrate:summary").assertTextContains("Chapter 2 · Page 6 of 22", substring = true)
        compose.onNodeWithTag("manga:migrate:move").performScrollTo().performClick()
        compose.waitUntil(10_000) {
            compose.onAllNodesWithText("This chapter has no pages. Choose another edition.").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Close").performClick()
        assertEquals(listOf(book.id), store.state.value.books.map { it.id })
        assertEquals(5, store.state.value.progress.getValue(book.id).page)
    }
}
