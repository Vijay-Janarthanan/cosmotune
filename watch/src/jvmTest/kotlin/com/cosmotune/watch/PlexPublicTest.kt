package com.cosmotune.watch

import com.cosmotune.watch.model.*
import com.cosmotune.watch.plugins.free.FreeLiveLists
import com.cosmotune.watch.plugins.free.FreeServices
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.mockwebserver.MockResponse
import kotlin.test.*

class PlexPublicTest {
    @Test fun officialPlayerAddressesAreExactAndEpisodeSpecific() {
        val show = "https://watch.plex.tv/show/z-nation"
        val episode = PlayTarget.EpisodeOf(WatchKey.tmdbEpisode(10, 2, 3), ExternalIds(), "Z Nation", 2, 3)
        val stream = assertNotNull(PlexWeb.offer(show, episode))
        assertEquals("https://watch.plex.tv/watch/show/z-nation/season/2/episode/3", stream.url)
        assertTrue(stream.isPlayable)
        assertFalse(stream.copy(source = StreamSource("addon", "Plex", "PLEX")).isPlayable)
        assertFalse(stream.copy(headers = mapOf("Referer" to show)).isPlayable)
        for (path in listOf("http://watch.plex.tv/show/z", "https://watch.plex.tv.evil.invalid/movie/z",
            "$show?next=external", "$show/../sign-in", "$show%2F..", "https://watch.plex.tv/account")) {
            assertNull(PlexWeb.offer(path))
            assertFalse(stream.copy(url = path).isPlayable)
        }
    }

    // Plex sends page data as one or more JSON strings. A boundary can split a tile.
    private fun page(data: String) = data.chunked(127).joinToString("") {
        "<script>self.__next_f.push([1," + JsonPrimitive(it) + "])</script>"
    }

    private val movie = """{"accessibilityLabel":"A Film (2007)","id":"tv.plex.provider.vod-5d9f35036fc551001ef802fc","link":{"url":"/movie/a-film","external":false},"label":"A Film","image":{"url":"https://image.tmdb.org/t/p/original/poster.jpg"},"_component":"ArtworkTile"}"""
    private val lineup = """{"categories":[{"slug":"sports","title":"Sports","channels":[{"id":"a-1","slug":"cricket-gold","title":"Cricket Gold","airings":[{"title":"Test","data":{"beginsAt":1797808190,"endsAt":1797812334}}]}]}],"now":1797808190}"""

    @Test fun rejectedGuestStillListsOnlyFreeRegionalTitlesAndLinksToTheRightFilm() = runBlocking<Unit> {
        TestServer().use { s ->
            s.on("/api/v2/users/anonymous") { MockResponse().setResponseCode(404) }
            val discover = movie.replace("provider.vod-", "provider.discover-").replace("A Film", "Rental")
            val unsafe = movie.replace("/movie/a-film", "//bad.example/movie/x").replace("A Film", "Unsafe")
            s.text("/on-demand", page("7:[[$discover,$unsafe,$movie,$movie]]"))
            s.text("/live-tv", page(lineup))
            val p = FreeServices.plex(s.http(), FreeLiveLists(s.base) { listOf("in") }, "client", s.base, s.base, s.base)
            val row = p.catalogs().first { it.type == TitleType.FILM }
            val batch = p.catalogBatch(row, HomePosition())
            val film = batch.items.single()
            assertTrue(batch.exhausted)
            assertEquals(2007, film.year)
            assertEquals("A Film", film.name)
            assertEquals("https://image.tmdb.org/t/p/original/poster.jpg", film.posterUrl)
            assertEquals(film.key, p.search("film", null).single().key)
            val offer = p.streams(PlayTarget.Film(film.key, film.ids, film.name, film.year)).single()
            assertEquals("https://watch.plex.tv/watch/movie/a-film", offer.url)
            assertTrue(offer.isPlayable && offer.hasAds)
            assertEquals("PLEX_WEB", offer.protocol.name)
            assertTrue(offer.headers.isEmpty())
            assertEquals("https://watch.plex.tv/movie/a-film", p.title(film.key)?.whereToWatch?.single()?.link)
            assertTrue(p.streams(PlayTarget.Film(WatchKey.tmdbFilm(2), ExternalIds(), "A Film", 2017)).isEmpty())
            assertNull(p.health())
            assertTrue(s.paths().count { it == "/api/v2/users/anonymous" } <= 1)
            assertEquals(1, s.paths().count { it == "/on-demand" })
        }
    }

    @Test fun publicGuideWorksWithoutGuestOrCountryInThirdPartyList() = runBlocking<Unit> {
        TestServer().use { s ->
            s.text("/live-tv", page(lineup))
            val p = FreeServices.plex(s.http(), FreeLiveLists(s.base) { listOf("in") }, "client", s.base, s.base, s.base)
            val ch = p.channels().single()
            assertEquals("Cricket Gold", ch.name)
            assertEquals(listOf("Sports"), ch.categories)
            val airing = p.guide(listOf(ch), 1797808190000L, 1797812334000L).single()
            assertEquals("Test", airing.title)
            assertEquals(1797812334000L, airing.stopMs)
            val offer = p.streams(PlayTarget.Live(ch)).single()
            assertEquals("https://watch.plex.tv/live-tv/channel/cricket-gold", offer.url)
            assertTrue(offer.isLive && offer.isPlayable && offer.headers.isEmpty())
            assertEquals("PLEX_WEB", offer.protocol.name)
            assertNull(p.health())
            assertTrue(p.streams(PlayTarget.Live(ch.copy(key = WatchKey.channel(p.id, "other"), epgId = "other"))).isEmpty())
        }
    }

    @Test fun regionalPublicPlexPages() = runBlocking<Unit> {
        org.junit.Assume.assumeTrue(System.getenv("COSMOTUNE_WATCH_LIVE_TEST") == "1")
        val p = FreeServices.plex(com.cosmotune.watch.http.WatchHttp(okhttp3.OkHttpClient()), FreeLiveLists(), java.util.UUID.randomUUID().toString())
        val films = p.catalogPage(p.catalogs().first { it.type == TitleType.FILM })
        val film = films.first()
        val stream = p.streams(PlayTarget.Film(film.key, film.ids, film.name, film.year)).single()
        assertTrue(stream.isPlayable && stream.url.startsWith("https://watch.plex.tv/watch/movie/"))
        val channels = p.channels()
        val programmes = p.guide(channels, System.currentTimeMillis() - 3600000L, System.currentTimeMillis() + 3600000L)
        assertTrue(programmes.isNotEmpty())
        println("Plex: ${films.size} films on page one, ${channels.size} channels, ${programmes.size} programmes")
    }
}
