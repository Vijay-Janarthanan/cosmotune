package com.cosmotune.podio

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class PodioRotationTest {
    @Test fun bothRotationsReachPastSixtyAndIncludeTheFiveHundredthShow() {
        val shows = (1..500).map { PodcastShow("$it", "Show $it", "", "feed$it") }
        for (limit in listOf(40, 60)) {
            var cursor: String? = null
            val seen = mutableSetOf<String>()
            repeat((shows.size + limit - 1) / limit) {
                val batch = PodioRefresh.rotation(shows, cursor, limit)
                seen.addAll(batch.map { it.id })
                cursor = shows[(shows.indexOf(batch.last()) + 1) % shows.size].id
            }
            assertEquals(shows.map { it.id }.toSet(), seen)
        }
    }

    @Test fun outagePreservesCachedEpisodesAndRetryAnnouncesOnce() = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        var title = "First"
        var down = false
        server.createContext("/") { exchange ->
            val body = """<rss><channel><title>Feed</title><item><title>$title</title><guid>$title</guid><enclosure url="https://example.test/file.mp3"/></item></channel></rss>""".toByteArray()
            exchange.sendResponseHeaders(if (down || exchange.requestURI.path == "/bad") 503 else 200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()
        val directory = kotlin.io.path.createTempDirectory("podio-test").toFile()
        try {
            val feed = PodcastShow("a", "Feed", "", "http://127.0.0.1:${server.address.port}/ok")
            val library = PodioLibrary(java.io.File(directory, "library.json"))
            library.update { it.copy(shows = listOf(feed, feed.copy(id = "b", feed = feed.feed.replace("/ok", "/bad")))) }
            val catalogue = PodioCatalogue()
            assertTrue(PodioRefresh.run(library, catalogue, 100).isEmpty())
            assertTrue(library.state.value.feedChecks.getValue("b").failed)
            down = true
            assertFailsWith<java.io.IOException> { PodioRefresh.run(library, catalogue, 200) }
            assertEquals(100L, library.state.value.feedChecks.getValue("a").successMs)
            assertEquals(title, library.cachedEpisodes(feed).single().title)
            down = false
            title = "Second"
            assertEquals(title, PodioRefresh.run(library, catalogue, 300).single().episode.title)
            assertTrue(PodioRefresh.run(library, catalogue, 400).isEmpty())
        } finally { server.stop(0); directory.deleteRecursively() }
    }

    @Test fun publisherLabelsDriveListsAndAutomaticDownloads() {
        val xml = """<rss xmlns:itunes="urn:itunes"><channel><title>Feed</title>
            <item><title>Preview</title><itunes:episodeType>trailer</itunes:episodeType><enclosure url="https://a.test/a.mp3"/></item>
            <item><title>Trailer park</title><itunes:episodeType>full</itunes:episodeType><enclosure url="https://a.test/b.mp3"/></item>
            <item><title>Unknown</title><enclosure url="https://a.test/c.mp3"/></item></channel></rss>"""
        val feed = PodioCatalogue.parseFeed(xml, "https://a.test/feed")
        val saved = PodioSaved(autoDownloadNew = true, downloadTypes = setOf("full"))
        val list = PodioSmartList("one", "Full", episodeTypes = setOf("full"))
        val results = PodioSmartLists.match(list, feed.episodes.map { it to feed.show }, saved, emptySet())
        assertEquals(listOf("Trailer park", "Unknown"), results.map { it.first.title })
        val override = PodioShowRules.change(saved, feed.show.id) { it.copy(episodeTypes = setOf("trailer")) }
        val plan = PodioShowRules.afterRefresh(feed.episodes.map { PodioRefresh.Found(it, feed.show) }, override)
        assertEquals(listOf("Preview", "Unknown"), plan.download.map { it.episode.title })
    }

    @Test fun staleOrMovedProgrammesCannotCauseAlerts() {
        val slot = PodioProgramme("Live", 100, 200)
        val alarm = PodioReminder(RadioStation("a", "A", "https://example.test"), slot)
        assertTrue(alarm.live(listOf(slot), 100))
        assertFalse(alarm.live(listOf(slot), 200))
        assertFalse(alarm.live(emptyList(), 100))
        assertFalse(alarm.live(listOf(slot.copy(startMs = 90)), 100))
        assertFalse(alarm.live(listOf(slot.copy(title = "Replacement")), 100))
    }
}
