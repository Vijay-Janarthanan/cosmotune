package com.cosmotune.reading.data

import kotlin.test.*
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class FullBookCatalogueTest {
    private fun feed(body: (HttpUrl) -> String) = FullBookCatalogue(OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .header("X-WP-Total", "24").header("X-WP-TotalPages", "2")
            .body(body(chain.request().url).toResponseBody()).build()
    }.build())

    @Test fun pagedIndexRequiresPublicTextAndAnEpubBoundToTheExactBook() = runBlocking {
        val calls = mutableListOf<HttpUrl>()
        val good = """{"id":42,"title":"Island","copyright":false,"media_type":"Text",
            "formats":{"application/epub+zip":"https://www.gutenberg.org/ebooks/42.epub3.images"}}"""
        val index = feed { url ->
            calls += url
            val rows = listOf(good, good, good.replace("false", "true"), good.replace("42.epub", "50.epub"),
                good.replace("Text", "Audio"), good.replace("www.gutenberg.org", "example.org"),
                good.replace("Island", "Island - Sample"), good.replace("application/epub+zip", "text/html"))
            """{"results":[${rows.joinToString()}],"count":50,"next":"https://invalid.example/"}"""
        }
        val page = index.gutenberg("Island", 0, "en")
        assertEquals(ReadingFormat.EPUB, page.publications.single().links.first().downloadFormat)
        index.gutenberg("Island", assertNotNull(page.nextOffset), "en")
        assertEquals("gutendex.com", calls.last().host)
        assertEquals("2", calls.last().queryParameter("page"))
        assertEquals("en", calls.last().queryParameter("languages"))
        assertEquals("Island", calls.last().queryParameter("search"))
    }

    @Test fun officialSearchDoesNotPresentUnrelatedContributorMatchesAsTheRequestedBook() = runBlocking {
        val index = feed { url ->
            if (url.host == "gutendex.com") "{}" else """
                <feed xmlns="http://www.w3.org/2005/Atom"><title>Books</title>
                <entry><id>https://www.gutenberg.org/ebooks/42.opds</id><title>Hidden Treasures</title>
                <content>Harry Lewis</content><link type="application/atom+xml" href="/ebooks/42.opds"/></entry>
                </feed>"""
        }
        val results = index.gutenberg("Harry Potter", 0, null)
        assertEquals("gutenberg", results.sourceId)
        assertTrue(results.publications.isEmpty())
        assertEquals("Hidden Treasures", index.gutenberg("Hidden Treasures", 0, null).publications.single().title)
    }

    @Test fun tamilBooksKeepOnlyPublisherFilesAndTheExactArchiveMirror() = runBlocking {
        val index = feed { url ->
            assertEquals("தமிழ்", url.queryParameter("search"))
            """[{"title":{"rendered":"தமிழ் &amp; English"},"link":"https://freetamilebooks.com/ebooks/book/",
            "content":{"rendered":"<p>ஆசிரியர் : தமிழன்</p><a href='https://freetamilebooks.com/download/தமிழ்-2/?tmstv=123'>Book.epub</a><a href='https://freetamilebooks.com/download/book-a4-pdf/'>PDF</a><a href='https://freetamilebooks.com/download/book-3/'>sample.pdf</a><a href='https://evil.invalid/download/book-epub/'>Other</a><a href='https://archive.org/details/book_id'>Archive</a>"}},
            {"title":{"rendered":"Listing only"},"link":"https://freetamilebooks.com/ebooks/missing/"}]"""
        }
        val page = index.tamil("தமிழ்", 0)
        assertEquals(12, page.nextOffset)
        val book = page.publications.single()
        assertEquals("தமிழ் & English", book.title)
        assertEquals(listOf("தமிழன்"), book.authors)
        assertEquals(listOf(ReadingFormat.EPUB, ReadingFormat.PDF), book.links.mapNotNull { it.downloadFormat })
        val source = book.links.first().url.toHttpUrl()
        assertNull(source.query)
        val archive = "https://archive.org/download/book_id/file.epub".toHttpUrl()
        val mirror = "https://dn710407.ca.archive.org/0/items/book_id/file.epub".toHttpUrl()
        fun follows(from: HttpUrl, to: HttpUrl) = FullBookCatalogue.isTamilRedirect(book.id, from, to, "epub")
        assertTrue(follows(source, archive))
        assertTrue(follows(archive, mirror))
        assertFalse(follows(source, archive.newBuilder().setPathSegment(1, "another_id").build()))
        assertFalse(follows(source, archive.newBuilder().setPathSegment(2, "sample.epub").build()))
        assertFalse(follows(archive, mirror.newBuilder().setPathSegment(3, "other.epub").build()))
        assertFalse(follows(archive, mirror.newBuilder().host("example.org").build()))
    }
}
