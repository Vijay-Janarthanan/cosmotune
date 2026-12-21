package com.cosmotune.podio

import kotlin.test.*
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class FamelackRadioTest {
    private val station = """{"nanoid":"K0e6iOT3DzfdVS","name":"80s Tamil Hits","country":"in","languages":["tam","eng"],
        "sources":{"streams":["https://radio.example/live","https://radio.example/alt"]},"isGeoBlocked":true}"""
    private val other = """{"nanoid":"A_B-c","name":"Morning news","country":"ca","languages":["fra"],
        "sources":{"streams":["https://example.org/news"]},"extra":"ignored"}"""
    private val browserStation = """[{"stationuuid":"abc-123","name":"Hits","url_resolved":"https://radio.example/live/",
        "countrycode":"IN","geo_lat":13.08,"geo_long":80.27,"codec":"MP3","bitrate":128}]"""
    private val only = RadioDirectories.FAMELACK

    @Test fun filtersByLanguageAndNameAndReusesTheWorldPageForRegionsAndSavedStations() = runBlocking {
        MockWebServer().use { server ->
            val data = PodioCatalogue(radioMirrors = emptyList(), famelackBase = server.url("/radio").toString())
            server.enqueue(MockResponse().setBody("[$station,$other]"))
            val result = data.stations(" hits ", language = " tamil ", source = only).single()
            assertEquals("/radio/categories/all.json", server.takeRequest().path)
            assertEquals("IN", result.countryCode)
            assertEquals("India", result.country)
            assertEquals("Tamil, English", result.language)
            assertEquals("https://radio.example/live", result.item().song().localUri)
            assertEquals(listOf("https://radio.example/alt"), result.alternateUrls)
            assertTrue(result.fromFamelack)
            assertTrue(result.geoRestricted)
            assertNotNull(PodioStationCheck.status(result))
            assertEquals("Famelack", podioSourceName(result.item().id))
            assertTrue(requireNotNull(result.mapPoint()).approximate)
            assertEquals(result.id, data.stations(globe = true, countryCode = "IN", source = only).single().id)
            assertEquals("Morning news", data.stations(countryCode = "CA", language = "French", source = only).single().name)
            assertTrue(data.stations(countryCode = "CA", language = "Tamil", source = only).isEmpty())
            val old = result.copy(name = "My station", url = "https://old.example/live", alternateUrls = emptyList(), geoRestricted = false)
            val saved = PodioStationCheck.merge(PodioSaved(stations = listOf(old)), data.stationsById(listOf(old.id)), 100)
            assertEquals(result.copy(name = old.name), saved.stations.single())
            assertFalse(data.vote(result.id))
            data.stationPlayed(result.id)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun countryAndGenreQueriesFetchOneRelevantFileAndRejectInvalidStreams() = runBlocking {
        MockWebServer().use { server ->
            val data = PodioCatalogue(radioMirrors = emptyList(), famelackBase = server.url("/radio/").toString())
            val invalid = """{"nanoid":"invalid","name":"Bad","sources":{"streams":["file:///etc/passwd","https://user:pass@example.org/a"]}}"""
            server.enqueue(MockResponse().setBody("[$station,$invalid,$station,null]"))
            assertEquals("80s Tamil Hits", data.stations(countryCode = "IN", source = only).single().name)
            assertEquals("/radio/countries/in.json", server.takeRequest().path)
            server.enqueue(MockResponse().setBody("[$station,$other]"))
            val result = data.stations(countryCode = "IN", tag = "hip hop", language = "English", source = only)
            assertEquals("hip hop", result.single().tags)
            assertEquals("/radio/categories/hip-hop.json", server.takeRequest().path)
            assertEquals(2, server.requestCount)
            server.enqueue(MockResponse().setResponseCode(404))
            assertTrue(data.stations(countryCode = "AQ", source = only).isEmpty())
            assertEquals("/radio/countries/aq.json", server.takeRequest().path)
            server.enqueue(MockResponse().setBody("[" + other.replace("\"ca\"", "\"uk\"") + "]"))
            assertEquals("GB", data.stations(countryCode = "GB", source = only).single().countryCode)
            assertEquals("/radio/countries/uk.json", server.takeRequest().path)
        }
    }

    @Test fun combinedDirectoryKeepsBrowserIdentityAndCoordinatesAndAddsAlternativeStreams() = runBlocking {
        MockWebServer().use { browser -> MockWebServer().use { extra ->
            browser.enqueue(MockResponse().setBody(browserStation))
            extra.enqueue(MockResponse().setBody("[$station,$other]"))
            val data = PodioCatalogue(radioMirrors = listOf(browser.url("/").toString()), famelackBase = extra.url("/").toString())
            val rows = data.stations()
            assertEquals(listOf("abc-123", "famelack-A_B-c"), rows.map { it.id })
            assertEquals(13.08, rows.first().latitude)
            assertEquals(listOf("https://radio.example/alt"), rows.first().alternateUrls)
            browser.enqueue(MockResponse().setBody(browserStation))
            val updated = data.stationsById(rows.map { it.id })
            assertEquals(rows.map { it.id }.toSet(), updated.map { it.id }.toSet())
            browser.takeRequest()
            assertEquals("abc-123", browser.takeRequest().requestUrl?.queryParameter("uuids"))
            assertEquals(1, extra.requestCount)
        } }
    }

    @Test fun eitherDirectoryCanFailWithoutLosingTheOther() = runBlocking {
        MockWebServer().use { browser -> MockWebServer().use { extra ->
            val data = PodioCatalogue(radioMirrors = listOf(browser.url("/").toString()), famelackBase = extra.url("/").toString())
            browser.enqueue(MockResponse().setBody(browserStation))
            extra.enqueue(MockResponse().setResponseCode(503))
            assertEquals("abc-123", data.stations().single().id)
            browser.enqueue(MockResponse().setResponseCode(503))
            extra.enqueue(MockResponse().setBody("[$other]"))
            assertEquals("famelack-A_B-c", data.stations().single().id)
            browser.enqueue(MockResponse().setBody(browserStation))
            assertEquals("abc-123", data.stations(source = RadioDirectories.BROWSER).single().id)
            assertEquals(2, extra.requestCount)
        } }
    }

    @Test fun playResolvesPlaylistAndFallsBackFromAnOfflineStationWithoutProbingDirectSingles() = runBlocking {
        MockWebServer().use { server ->
            val data = PodioCatalogue(radioMirrors = emptyList())
            val direct = server.url("/stream").toString()
            val row = RadioStation("famelack-live", "Radio", direct)
            assertEquals(direct, data.playableStation(row).url)
            assertEquals(0, server.requestCount)
            server.enqueue(MockResponse().setBody("#EXTM3U\n$direct\n"))
            assertEquals(direct, data.playableStation(row.copy(url = server.url("/live.m3u").toString())).url)
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody("audio").setHeader("Content-Type", "audio/aac"))
            val backup = server.url("/second").toString()
            val resolved = data.playableStation(row.copy(alternateUrls = listOf(backup)))
            assertEquals(backup, resolved.url)
            assertEquals(row.item().id, resolved.item().id)
            assertEquals(listOf(direct), resolved.alternateUrls)
        }
    }
}
