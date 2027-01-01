package com.cosmotune.reading.data

import com.cosmotune.reading.ui.BookSearchSource
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class CommunityBooksTest {
    @get:Rule val temporary = TemporaryFolder()
    private val publication = ReadingPublication("archivecommunity:pack", "Stories", sourceId = "archivecommunity")
    private val files = """
        {"name":"Volume 10.epub","format":"EPUB","size":"900000"},
        {"name":"Volume 2.epub","format":"EPUB","size":"200000"},
        {"name":"Volume 2.pdf","format":"Text PDF","size":"400000"},
        {"name":"Volume 2 sample.pdf","format":"PDF","size":"5000"},
        {"name":"Volume 2_lcp.epub","format":"LCP Encrypted EPUB","size":"5000"},
        {"name":"Volume 3.epub","format":"EPUB","private":true,"size":"900000"},
        {"name":"../volume.pdf","format":"PDF","size":"900000"}
    """
    private fun item(collection: String = "opensource", extra: String = "") =
        """{"metadata":{"identifier":"pack","mediatype":"texts","collection":["$collection"]$extra},"files":[$files]}"""
    private fun repo(json: String) = catalogue { url -> check(url.host == "archive.org"); json }
    private fun catalogue(reply: (HttpUrl) -> String) = ReadingRepository(temporary.newFolder(), client = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        assertNull(request.header("Authorization"))
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(reply(request.url).toResponseBody()).build()
    }.build())

    @Test fun exposedInReadAsAnIndependentSearchSource() {
        assertEquals(publication.sourceId, BookSearchSource.of(publication.sourceId).id)
    }

    @Test fun fullBookSearchFallsBackToCommunityWithoutLosingItsPageOffset() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            val body = when (req.url.host) {
                "gutendex.com" -> """{"count":0,"results":[],"next":null}"""
                "archive.org" -> {
                    assertTrue(req.url.queryParameter("q").orEmpty().contains("title:\"Winter Stories\""))
                    """{"response":{"numFound":120,"docs":[
                      {"identifier":"guide","title":"Winter Stories Game Guide","collection":["opensource"]},
                      {"identifier":"one","title":"Winter Stories By A. Reader","collection":"opensource","format":["EPUB"]},
                      {"identifier":"two","title":"Winter Stories","collection":["opensource"],"format":["EPUB"]},
                      {"identifier":"three","title":"Winter Stories Summary","collection":["opensource"],"format":["EPUB"]},
                      {"identifier":"protected","title":"Winter Stories","collection":["opensource","inlibrary"]},
                      {"identifier":"unrelated","title":"Not relevant","collection":["opensource"]}
                    ]}}"""
                }
                else -> error("Unexpected source")
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val result = ReadingRepository(temporary.newFolder(), client = client).freeBooks("Winter Stories")
        assertEquals(listOf("archivecommunity:two", "archivecommunity:one"), result.publications.map { it.id })
        assertEquals(80, result.nextOffset)
        assertTrue(result.publications.none { book -> book.links.any { it.kind == ReadingLinkKind.ACQUIRE } })
    }

    @Test fun emptyIndexPageAdvancesOnTheSameSourceAndKeepsItsNextOffset() = runBlocking {
        val visits = mutableListOf<String>()
        val result = catalogue { url ->
            assertEquals("gutendex.com", url.host)
            assertEquals("Winter Tales", url.queryParameter("search"))
            val page = url.queryParameter("page") ?: "1"
            visits += page
            val books = if (page == "1") "" else """{"id":77,"title":"Winter Tales","media_type":"Text","copyright":false,
                "formats":{"application/epub+zip":"https://www.gutenberg.org/ebooks/77.epub3.images"}}"""
            """{"count":100,"results":[$books],"next":"https://untrusted.invalid/"}"""
        }.freeBooks("Winter Tales")
        assertEquals(listOf("1", "2"), visits)
        assertEquals("gutendex", result.sourceId)
        assertEquals("gutenberg:77", result.publications.single().id)
        assertEquals(64, result.nextOffset)
    }

    @Test fun emptyOfficialPagesFallBackToCommunityAndSkipRestrictedRowsWithoutMixingOffsets() = runBlocking {
        val visits = mutableListOf<String>()
        val library = catalogue { url ->
            when (url.host) {
                "gutendex.com" -> "{}"
                "www.gutenberg.org" -> {
                    visits += "official-" + url.queryParameter("start_index")
                    """<feed xmlns="http://www.w3.org/2005/Atom"><title>Search</title>
                        <entry><id>https://www.gutenberg.org/ebooks/123.opds</id><title>Unrelated title</title></entry>
                        <link rel="next" href="/ebooks/search.opds/?start_index=26" type="application/atom+xml"/></feed>"""
                }
                "archive.org" -> {
                    val page = url.queryParameter("page")
                    visits += "community-$page"
                    val flags = if (page == "1") """["false"," YES "]""" else "false"
                    """{"response":{"numFound":180,"docs":[{"identifier":"edition","title":"Winter Tales",
                        "collection":"opensource","format":["EPUB"],"nodownload":$flags}]}}"""
                }
                else -> error("Unexpected source")
            }
        }
        val result = library.freeBooks("Winter Tales")
        assertEquals(listOf("official-1", "official-26", "official-51", "community-1", "community-2"), visits)
        assertEquals("archivecommunity:edition", result.publications.single().id)
        assertEquals(160, result.nextOffset)
        visits.clear()
        val selected = library.freeBooks("Winter Tales", official = true)
        assertEquals(listOf("official-1", "official-26", "official-51"), visits)
        assertEquals("gutenberg", selected.sourceId)
        assertTrue(selected.publications.isEmpty())
        assertEquals(75, selected.nextOffset)
    }

    @Test fun aBylineMatchesASplitOrEmbeddedCreditAndKeepsLiteralTitles() = runBlocking {
        val library = catalogue { url ->
            val query = url.queryParameter("q").orEmpty()
            assertTrue("title:\"Winter Tales\"" in query && "title:\"Winter Tales by Alex Lane\"" in query)
            """{"response":{"numFound":4,"docs":[
                {"identifier":"other","title":"Winter Tales","creator":"Jess Lake","collection":"opensource","format":["EPUB"]},
                {"identifier":"split","title":"Winter Tales","creator":"Lane, Alex","collection":"opensource","format":["EPUB"]},
                {"identifier":"joined","title":"Winter Tales Alex Lane","collection":"opensource","format":["EPUB"]},
                {"identifier":"byline","title":"Winter Tales by Alex Lane","collection":"opensource","format":["EPUB"]}
            ]}}"""
        }
        val results = library.communityBooks("Winter Tales by Alex Lane").publications
        assertEquals(setOf("split", "joined", "byline"), results.map { it.id.substringAfter(':') }.toSet())
        val literal = repo("""{"response":{"numFound":1,"docs":[
            {"identifier":"mystery","title":"Death by Chocolate","creator":"C. Rivers","collection":"opensource","format":["EPUB"]}
        ]}}""")
        assertEquals("Death by Chocolate", literal.communityBooks("Death by Chocolate").publications.single().title)
    }

    @Test fun scansAndCorroboratedAuthorOutrankShortCopiesAndUnrelatedLargeFiles() = runBlocking {
        val result = catalogue { url ->
            assertEquals("/advancedsearch.php", url.encodedPath)
            assertTrue(url.queryParameterValues("fl[]").containsAll(listOf("imagecount", "item_size", "nodownload", "stream_only")))
            """{"response":{"numFound":6,"docs":[
                {"identifier":"other","title":"Winter Tales","creator":"Other Author","imagecount":900,"collection":"opensource","format":["EPUB"]},
                {"identifier":"short","title":"Winter Tales","creator":"Alex Lane","imagecount":"4","item_size":900000000,"collection":"opensource","format":["EPUB"]},
                {"identifier":"printables","title":"Winter Tales","subject":"Printables","creator":"Alex Lane","imagecount":910,"collection":"opensource","format":["EPUB"]},
                {"identifier":"chapter","title":"Winter Tales Chapter 5","creator":"Alex Lane","collection":"opensource","format":["EPUB"]},
                {"identifier":"edition","title":"Winter Tales","creator":"Lane, Alex","imagecount":"321","collection":"opensource","format":["Text PDF"]},
                {"identifier":"guide","title":"Winter Tales_Study_Guide","collection":"opensource","format":["EPUB"]}
            ]}}"""
        }.communityBooks("Winter Tales")
        val first = result.publications.first()
        assertEquals("archivecommunity:edition", first.id)
        assertEquals(321, first.scanImages)
        assertTrue(result.publications.any { it.id == "archivecommunity:short" })
        assertTrue(result.publications.none { it.id == "archivecommunity:guide" || it.links.any { link -> link.downloadFormat != null } })
    }

    @Test fun alternativeEditionsUseTheSelectedAuthorAndSizeOnlyBreaksComparableTies() = runBlocking {
        val library = repo("""{"response":{"numFound":3,"docs":[
            {"identifier":"other","title":"Winter Tales","creator":"Other Author","item_size":900000000,"imagecount":1000,"collection":"opensource","format":["EPUB"]},
            {"identifier":"small","title":"Winter Tales","creator":"Lane, Alex","item_size":"4000","collection":"opensource","format":["EPUB"]},
            {"identifier":"larger","title":"Winter Tales","creator":"Alex Lane","item_size":1000000,"collection":"opensource","format":["EPUB"]}
        ]}}""")
        val selected = ReadingPublication("work", "Winter Tales", listOf("Lane, Alex, 1900-1970"))
        assertEquals(listOf("larger", "small", "other"),
            library.communityEditions(selected).publications.map { it.id.substringAfter(':') })
        val alternative = selected.copy(authors = listOf("Other Author"))
        assertEquals("archivecommunity:other", library.communityEditions(alternative).publications.first().id)
    }

    @Test fun seriesSearchGetsPastFortyNoisyRowsAndPrioritisesCreditedEpubs() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val limit = request.url.queryParameter("rows")?.toInt() ?: 0
            val docs = (List(40) { i ->
                """{"identifier":"game$i","title":"Winter Tales Game Patch","collection":"opensource","format":["PDF"]}"""
            } + listOf(
                """{"identifier":"other","title":"Winter Tales Extended Guide","collection":"opensource","format":["PDF"]}""",
                """{"identifier":"good","title":"Winter Tales and the Snow Queen","creator":"Alex Lane","collection":"opensource","format":["EPUB"]}"""
            )).take(limit).joinToString(",")
            val body = if (request.url.host == "gutendex.com") """{"count":0,"results":[],"next":null}"""
                else """{"response":{"numFound":42,"docs":[$docs]}}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val result = ReadingRepository(temporary.newFolder(), client = client).freeBooks("Winter Tales")
        assertEquals("archivecommunity:good", result.publications.firstOrNull()?.id)
        assertNull(result.nextOffset)
    }

    @Test fun identifiableEditionsRankAheadOfAnonymousCopiesAndPunctuationMatches() = runBlocking {
        val books = repo("""{"response":{"numFound":3,"docs":[
            {"identifier":"bare","title":"Sky's Edge","collection":"opensource","format":["Text PDF"]},
            {"identifier":"credited","title":"Sky’s Edge","creator":"A Writer","collection":"opensource","format":["EPUB"]},
            {"identifier":"byline","title":"Sky's Edge By A Writer.pdf","language":"eng","collection":"opensource","format":["EPUB"]}
        ]}}""").communityBooks("Sky's Edge")
        assertEquals(listOf("archivecommunity:credited", "archivecommunity:byline", "archivecommunity:bare"), books.publications.map { it.id })
    }

    @Test fun aCollectionKeepsSeparateNamedVolumesSortedByNumber() = runBlocking {
        val links = repo(item()).details(publication).links.filter { it.kind == ReadingLinkKind.ACQUIRE }
        assertEquals(listOf("Volume 2", "Volume 2", "Volume 10"), links.map { it.title })
        assertEquals(listOf(ReadingFormat.EPUB, ReadingFormat.PDF, ReadingFormat.EPUB), links.map { it.downloadFormat })
        assertEquals("https://archive.org/download/pack/Volume%202.epub", links.first().url)
    }

    @Test fun staleLinksDisappearWhenAnItemIsRestrictedOrWasNeverPublic() = runBlocking {
        val stale = ReadingLink("stale", "https://archive.org/download/pack/old.epub", "application/epub+zip",
            kind = ReadingLinkKind.ACQUIRE)
        val cached = publication.copy(links = listOf(stale))
        for (record in listOf(item("inlibrary"), item("printdisabled"), item(extra = ""","access-restricted-item":"true""""),
            item(extra = ""","noindex":true"""), item(extra = ""","private":["0"," 1 "]"""),
            item(extra = ""","stream_only":" YES """"), item().replace("pack", "another"),
            item().replace("{\"metadata\"", "{\"is_dark\":true,\"metadata\""))) {
            assertTrue(repo(record).details(cached).links.none { it.kind == ReadingLinkKind.ACQUIRE })
        }
    }

    @Test fun aSavedLinkIsRecheckedForFileRestrictionsBeforeOpeningTheTransfer() = runBlocking<Unit> {
        val current = repo(item()).details(publication)
        val requests = mutableListOf<String>()
        val library = catalogue { url ->
            requests += url.encodedPath
            item().replace("\"name\":\"Volume 2.epub\"", "\"name\":\"Volume 2.epub\",\"private\":[\"true\"]")
        }
        assertFailsWith<IllegalArgumentException> { library.download(current, current.links.first()) }
        assertEquals(listOf("/metadata/pack"), requests)
        assertTrue(library.state.value.books.isEmpty())
    }
}
