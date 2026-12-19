package com.cosmotune.manga.data

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MangaListSignInTest {
    @Test fun firstVisitSeriesAreAvailableWithoutAnAccount() = runBlocking<Unit> {
        org.junit.Assume.assumeTrue(System.getenv("COSMOTUNE_READING_LIVE") == "1")
        val series = MangaListApi(OkHttpClient()).explore()
        assertTrue(series.isNotEmpty(), "AniList returned an empty catalogue")
        assertTrue(series.all { it.title.isNotBlank() && it.remoteId.isNotBlank() })
        assertTrue(series.any { it.cover != null })
        println("Live Manga shelf returned ${series.size} series")
    }

    @Test fun withoutAClientIdThereIsNoSignIn() {
        assertEquals("Sign-in needs a client id", MangaListService.ANILIST.unavailable(clientId = null))
        assertNull(MangaListService.ANILIST.unavailable(clientId = "12345"))
    }

    @Test fun theListsUseWatchsReturnAddresses() {
        assertEquals("cosmotune://watch/tracker/anilist", MangaListService.ANILIST.redirect)
        assertEquals("cosmotune://watch/tracker/myanimelist", MangaListService.MYANIMELIST.redirect)
        assertEquals(MangaListService.MYANIMELIST, MangaListService.of(com.cosmotune.watch.AnimeTracker.MYANIMELIST))
    }

    @Test fun searchAnswersBecomeMatches() {
        val anilist = Json.parseToJsonElement("""{"data":{"Page":{"media":[
            {"id":30013,"title":{"romaji":"One Piece","english":"One Piece"},"format":"MANGA","startDate":{"year":1997},"coverImage":{"medium":"https://s4.anilist.co/c.jpg"},"siteUrl":"https://anilist.co/manga/30013"},
            {"id":2,"title":{"romaji":"Wan Pīsu Party","english":null},"format":"ONE_SHOT","startDate":{"year":null},"coverImage":null,"siteUrl":"https://anilist.co/manga/2"}
        ]}}}""") as JsonObject
        val ani = MangaListApi.aniListMatches(anilist)
        assertEquals(listOf("30013", "2"), ani.map { it.remoteId })
        assertEquals(listOf("One Piece", "Wan Pīsu Party"), ani.map { it.title })
        assertEquals("Manga, 1997", ani[0].detail)
        assertEquals("One shot", ani[1].detail)
        val mal = Json.parseToJsonElement("""{"data":[{"node":{"id":13,"title":"One Piece","main_picture":{"medium":"https://cdn.myanimelist.net/13.jpg"},"media_type":"manga","start_date":"1997-07-22"}}]}""") as JsonObject
        val found = MangaListApi.malMatches(mal).single()
        assertEquals("13", found.remoteId)
        assertEquals("Manga, 1997", found.detail)
        assertEquals("https://myanimelist.net/manga/13", found.url)
    }

    @Test fun aListIsNeverMovedBackwards() {
        assertTrue(MangaListApi.shouldSend(read = 12, listed = 10))
        assertFalse(MangaListApi.shouldSend(read = 9, listed = 10))
        assertFalse(MangaListApi.shouldSend(read = 0, listed = 0))
    }

    @Test fun publicListingsNeedNoAccountAndExcludeUnratedOrAdultResults() = runBlocking<Unit> {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"data":{"Page":{"media":[
                {"id":1,"title":{"english":"Crossing"},"format":"MANGA","isAdult":false,"coverImage":{"medium":"https://s4.anilist.co/cover.jpg"}},
                {"id":1,"title":{"english":"Duplicate"},"format":"MANGA","isAdult":false},
                {"id":2,"title":{"english":"Unrated"},"format":"MANGA"},
                {"id":3,"title":{"english":"Restricted"},"format":"MANGA","isAdult":true},
                {"id":4,"title":{"english":"A novel"},"format":"NOVEL","isAdult":false}
            ]}}}"""))
            val api = MangaListApi(OkHttpClient(), server.url("/").toString())
            val matches = api.explore()
            assertEquals("Crossing", matches.single().title)
            assertEquals("https://s4.anilist.co/cover.jpg", matches.single().cover)
            val request = server.takeRequest()
            assertNull(request.getHeader("Authorization"))
            assertNull(request.getHeader("Cookie"))
            assertTrue("isAdult:false" in request.body.readUtf8())
            server.enqueue(MockResponse().setBody("""{"errors":[{"message":"Try later"}]}"""))
            assertFailsWith<IllegalStateException> { api.explore() }
        }
    }
}
