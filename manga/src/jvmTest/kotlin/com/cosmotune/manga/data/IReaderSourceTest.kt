package com.cosmotune.manga.data

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.*

class IReaderSourceTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun optInCheckThePublicCatalogueAndFirstChapter() = runBlocking {
        val names = System.getenv("COSMOTUNE_IREADER_LIVE").orEmpty().split(',')
        org.junit.Assume.assumeTrue(names.first().isNotBlank())
        val entries = IReaderDirectory.supported.filter { it.name in names || "all" in names }
        assertTrue(entries.isNotEmpty())
        val limit = Semaphore(4)
        val results = entries.map { entry ->
            async {
                limit.withPermit {
                    runCatching {
                        val root = temp.newFolder(entry.name)
                        val repository = MangaRepository(MangaStore(root))
                        repository.setIReaderProvider(entry, true)
                        val restored = MangaRepository(MangaStore(root))
                        val books = restored.browse(entry.id, "", 0).books
                        val book = restored.chapters(books.first())
                        restored.store.save(book)
                        val chapter = book.chapters.first()
                        val text = restored.chapterText(chapter)
                        assertTrue(text.blocks.sumOf { it.text.length } > 80)
                        restored.setIReaderProvider(entry, false)
                        assertTrue(restored.store.state.value.sources.none { it.id == entry.id })
                        assertTrue(restored.store.state.value.books.any { it.id == book.id })
                        println("${entry.name} lists ${books.size} titles, ${book.chapters.size} chapters, ${text.blocks.size} blocks")
                    }.onFailure { println("${entry.name} unavailable: ${it.message?.take(120)}") }
                }
            }
        }.awaitAll()
        results.forEach { it.getOrThrow() }
    }

    private val royal = IReaderDirectory.all.single { it.name == "RoyalRoad" }
    private fun site(pages: Map<String, String>) = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        assertEquals("www.royalroad.com", request.url.host)
        val path = request.url.encodedPath
        val html = pages[path] ?: error("Unexpected path $path")
        Response.Builder().protocol(Protocol.HTTP_1_1).message("OK").code(200).request(request)
            .body(html.toResponseBody("text/html".toMediaType())).build()
    }.build()

    @Test fun directoryExcludesAdultPackagesAndRequiresABuiltInReader() {
        val all = IReaderDirectory.all
        assertTrue(all.size >= 90)
        assertEquals(all.size, all.distinctBy { it.id }.size)
        assertTrue(all.none { it.name.contains("sexinsex", true) || MangaSourcePolicy.blocked(it.id, it.name) })
        assertTrue(all.filter { it.compatible }.all { it.config().baseUrl.startsWith("https://") })
        assertFails { all.first { !it.compatible }.config() }
        val config = royal.config()
        assertFails { IReaderSource(config.copy(baseUrl = "https://example.com"), site(emptyMap())) }
        assertFails { IReaderSource(config.copy(id = "ireader:unknown"), site(emptyMap())) }
    }

    @Test fun largerResponseAllowanceOnlyAppliesToBoundedChapterLists() {
        val html = "x".repeat(2 * 1024 * 1024 + 1)
        val client = OkHttpClient.Builder().addInterceptor(MangaResponseLimit()).addInterceptor { chain ->
            val bytes = if (chain.request().url.encodedPath == "/large") html.repeat(3) else html
            Response.Builder().protocol(Protocol.HTTP_1_1).code(200).message("OK").request(chain.request())
                .body(bytes.toResponseBody("text/html".toMediaType())).build()
        }.build()
        fun read(path: String, contents: Boolean): Int {
            val request = okhttp3.Request.Builder().url("https://www.royalroad.com/$path")
            if (contents) request.tag(IReaderContents::class.java, IReaderContents)
            return client.newCall(request.build()).execute().use { it.body.bytes().size }
        }
        assertFailsWith<java.io.IOException> { read("chapter", false) }
        assertEquals(html.length, read("list", true))
        assertFailsWith<java.io.IOException> { read("large", true) }
    }

    @Test fun indexListsChapterNumbersInReadingOrderAndRestrictsTheStory() = runBlocking {
        val provider = IReaderDirectory.all.single { it.name == "Chireads" }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val html = if (chain.request().url.encodedPath.contains("/category/"))
                """<ol class="refresh-detail-chapter-list">
                    <li><a href="/translatedtales/sky/chapitre-1/">One</a></li>
                    <li><a href="/translatedtales/sky/chapitre-1/#notes">Duplicate</a></li>
                    <li><a href="/translatedtales/other/chapitre-2/">Another book</a></li>
                    <li><a href="/translatedtales/sky/chapitre-2/">Two</a></li></ol>"""
            else """<div class="read-page-txt">Previous</div><div class="read-txt" id="content"><p>One.</p></div>"""
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(html.toResponseBody("text/html".toMediaType())).build()
        }.build()
        val source = IReaderSource(provider.config(), client)
        val chapters = source.details(MangaBook("sky", provider.id, "Sky", "https://chireads.com/category/translatedtales/sky/")).chapters
        assertEquals(listOf("One", "Two"), chapters.map { it.title })
        assertEquals("One.", source.chapterText(chapters.first()).blocks.single().text)
    }

    @Test fun storyCanBeBrowsedReadAndSavedWithStableIds() = runBlocking {
        val pages = mapOf(
            "/fictions/best-rated" to """
                <a href="/fiction/42/sky">Sky</a><a href="/fiction/42/sky#toc">Sky</a>
                <a href="https://unrelated.invalid/fiction/9/foo">Other</a><a href="/login">Log in</a>""",
            "/fiction/42/sky" to """<meta name="description" content="Up high">
                <table id="chapters"><tr class="chapter-row"><td>
                <a href="/fiction/42/sky/chapter/10/hello">Chapter 1</a>
                <a href="//127.0.0.1/chapter/10">Invalid</a></td></tr></table>""",
            "/fiction/42/sky/chapter/10/hello" to """<aside>Menu</aside><div class="chapter-content">
                <p>First sentence of a chapter.</p><script>no()</script><nav>Elsewhere</nav></div>""",
        )
        val source = IReaderSource(royal.config(), site(pages))
        val book = source.browse().books.single()
        assertEquals("Sky", book.title)
        assertEquals(book.id, source.browse().books.single().id)
        val chapter = source.details(book).chapters.single()
        assertTrue(chapter.text)
        assertEquals("First sentence of a chapter.", source.chapterText(chapter).blocks.single().text)
        for (url in listOf("http://www.royalroad.com/x", "https://localhost/", "https://www.royalroad.com:81/",
            "https://user@www.royalroad.com/", "https://www.royalroad.com.evil.invalid/")) {
            assertFailsWith<IllegalArgumentException> { source.chapterText(chapter.copy(url = url)) }
        }
    }

    @Test fun verificationPagesDoNotBecomeChapters() = runBlocking {
        val source = IReaderSource(royal.config(), site(mapOf("/challenge" to "<p>Please verify your account.</p>")))
        assertFailsWith<IllegalStateException> {
            source.chapterText(MangaChapter("c", "b", royal.id, "Chapter", royal.config().baseUrl + "/challenge", text = true))
        }
        Unit
    }
}
