package com.cosmotune.reading.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class BookSearchMatchTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun client(body: String) = OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody()).build()
    }.build()

    // These two real Archive records have one creator string containing several inverted names.
    private val textbooks = """
        {"response":{"numFound":2,"start":0,"docs":[
          {"creator":"Jeschke, Harry, Potter, Milton C., and Gillet, Harry","identifier":"betterenglishint00jesc","title":"Better English: Introductory Book","year":1929},
          {"creator":"Jeschke, Harry, Potter, Milton C., and Gillet, Harry","identifier":"betterenglishmid00jesc","title":"Better English: Middle Book","year":1929}
        ]}}
    """

    @Test fun archiveDoesNotAssembleOneNameAcrossTwoCredits() = runBlocking {
        val archive = ArchiveBookCatalogue(client(textbooks))
        val result = archive.browse("Harry Potter", 0)
        assertTrue(result.publications.isEmpty())
        assertEquals(0L, result.total)
        assertNull(result.nextOffset)
        assertEquals(2, archive.browse("Better English", 0).publications.size)
        assertEquals(2, archive.browse("Milton Potter", 0).publications.size)
        assertEquals(2, archive.browse("", 0).publications.size)
    }

    @Test fun archiveKeepsRealTitlesAndOneAuthorsNamesWithoutChangingServerOffsets() = runBlocking {
        val archive = ArchiveBookCatalogue(client("""
            {"response":{"numFound":25,"start":0,"docs":[
              {"identifier":"rabbit","title":"The Tale of Peter Rabbit","creator":"Potter, Beatrix, 1866-1943","year":"1902"},
              {"identifier":"other","title":"Other","creator":["Smith, Beatrix","Potter, William"],"year":1910},
              {"identifier":"life","title":"Beatrix Potter: a biography","year":1920}
            ]}}
        """))
        val results = archive.browse("Beatrix Potter", 0)
        assertEquals(listOf("internetarchive:rabbit", "internetarchive:life"), results.publications.map { it.id })
        assertEquals(24, results.nextOffset)
    }

    @Test fun librivoxChecksTheRecordingTitleOrOneCreatorBeforeJoiningTheNames() = runBlocking {
        val library = ReadingRepository(temporary.newFolder(), client = client("""
            {"response":{"docs":[
              {"identifier":"mix","title":"Collected stories","creator":["James Wilde","Sam Clear"]},
              {"identifier":"book","title":"James Clear and the Sea","creator":"A. Author"},
              {"identifier":"author","title":"A Story","creator":"Clear, James"},
              {"identifier":"partial","title":"James Clearwater"}
            ]}}
        """))
        assertEquals(listOf("book", "author"), library.audio.librivox("James Clear").map { it.remoteId })
    }

    @Test fun gutenbergRejectsMatchesAcrossCreditsAndPreservesARealAuthor() = runBlocking {
        val catalogue = FullBookCatalogue(client("""
            {"results":[{"id":42,"title":"Hidden Treasures","copyright":false,"media_type":"Text",
              "authors":[{"name":"Jeschke, Harry"},{"name":"Potter, Milton C."}],
              "formats":{"application/epub+zip":"https://www.gutenberg.org/ebooks/42.epub3.images"}}],"count":1}
        """))
        assertTrue(catalogue.gutenberg("Harry Potter", 0, null).publications.isEmpty())
        assertEquals("Hidden Treasures", catalogue.gutenberg("Milton Potter", 0, null).publications.single().title)
    }

    @Test fun officialFeedChecksItsCombinedCreatorTextAndPreservesPunctuationInTitles() = runBlocking {
        val catalogue = FullBookCatalogue(client("""
            <feed xmlns="http://www.w3.org/2005/Atom"><title>Search</title>
            <entry><id>https://www.gutenberg.org/ebooks/42.opds</id><title>A Child’s Story</title>
            <content>Jeschke, Harry, Potter, Milton C., and Gillet, Harry</content>
            <link type="application/atom+xml" href="/ebooks/42.opds"/></entry></feed>
        """))
        assertTrue(catalogue.officialPage("Harry Potter", 0).publications.isEmpty())
        assertEquals(1, catalogue.officialPage("A Child's Story", 0).publications.size)
    }
}
