package com.cosmotune.watch

import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.StreamProtocol
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugin.BuiltInPlugins
import com.cosmotune.watch.plugins.famelack.FamelackPlugin
import com.cosmotune.watch.plugins.iptv.GuideCache
import com.cosmotune.watch.plugins.iptv.IptvOrgPlugin
import com.cosmotune.watch.plugins.iptv.RegionalGuide
import com.cosmotune.watch.plugins.iptv.XmltvParser
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FamelackPluginTest {
    private val direct = "https://media.example.org/live.m3u8"
    private val video = "https://www.youtube-nocookie.com/embed/hw7Fjh6mncQ?autoplay=1"
    private val tv = "/tv/categories/all.json"
    private val cameras = "/webcams/categories/all.json"

    @Test fun catalogueUsesBundledGenresAndRetainsAlternatesWithoutOpeningStreams() = runBlocking<Unit> {
        TestServer().use { s ->
            s.json(tv, """[
                {"nanoid":"o8qSomL2FFW7J9","name":"News","country":"IN","languages":["tam","eng","tam"],
                 "sources":{"streams":["$direct","$direct"],"youtube":["$video"]},"isGeoBlocked":true,"newField":1},
                {"nanoid":"o8qSomL2FFW7J9","name":"Duplicate","sources":{"streams":["$direct"]}},
                {"nanoid":"block1234","name":"Adult","isNsfw":true,"sources":{"streams":["$direct"]}},
                {"nanoid":"empty1234","name":"Unavailable","sources":{"streams":["https://localhost/a.m3u8",
                "https://user:pw@media.example.org/b.m3u8","file:///local.mpd","https://example.org/iframe"],
                "youtube":["https://www.youtube.com.example.org/embed/hw7Fjh6mncQ"]}}
            ]""")
            val plugin = FamelackPlugin(s.http(), s.base, false)
            val entry = plugin.channels().single()
            assertEquals(WatchKey.channel(BuiltInPlugins.FAMELACK, "o8qSomL2FFW7J9"), entry.key)
            assertEquals(listOf("News"), entry.categories)
            assertEquals(listOf("in"), entry.countries)
            assertEquals(listOf("tam", "eng"), entry.languages)
            assertTrue("Geo-blocked" in entry.labels)
            val targets = plugin.streams(PlayTarget.Live(entry))
            assertEquals(listOf(StreamProtocol.HLS, StreamProtocol.YOUTUBE), targets.map { it.protocol })
            assertFalse(targets.first().isPublic)
            assertTrue(targets.all { it.isLive })
            assertEquals("https://www.youtube.com/watch?v=hw7Fjh6mncQ", targets.last().url)
            assertTrue(channelUrlHash(direct) in plugin.urlHashes.getValue(entry.key))
            assertTrue(channelUrlHash("https://www.youtube.com/channel/UCcVF2Fth-qEA4T1Lhn3CgKg") in plugin.urlHashes.getValue(entry.key))
            assertEquals(listOf(tv), s.paths())
        }
    }

    @Test fun cameraLoadingIsIndependentAndABadRefreshKeepsTheLastGoodSnapshot() = runBlocking<Unit> {
        TestServer().use { s ->
            var time = 100L
            var fail = false
            s.on(cameras) { MockResponse().setBody(if (fail) "[]" else
                """[{"nanoid":"coast1234","name":"Harbour","country":"UK","sources":{"youtube":["$video"]}}]""") }
            val plugin = FamelackPlugin(s.http(), s.base, true) { time }
            val entry = plugin.channels().single()
            assertEquals(BuiltInPlugins.WEBCAMS, entry.pluginId)
            assertEquals(listOf("gb"), entry.countries)
            assertEquals(StreamProtocol.YOUTUBE, plugin.streams(PlayTarget.Live(entry)).single().protocol)
            assertTrue(plugin.streams(PlayTarget.Live(entry.copy(pluginId = BuiltInPlugins.FAMELACK))).isEmpty())
            assertTrue(plugin.urlHashes.isEmpty())
            time += 3_600_001
            fail = true
            assertEquals(entry, plugin.channels().single())
            assertEquals(listOf(cameras, cameras), s.paths())
        }
    }

    private val now = requireNotNull(XmltvParser.time("20261217170000 +0530"))
    private fun channel(name: String, country: String = "in") = Channel(WatchKey.channel("iptv", name), "iptv", name,
        countries = listOf(country), epgId = "$name.$country")
    private fun listing(id: String, title: String) =
        """<programme channel="$id" start="20261217163000 +0530" stop="20261217173000 +0530"><title>$title</title></programme>"""

    @Test fun regionalListingMatchesOnlyUnambiguousLocalNamesAndSurvivesBadDates() = runBlocking<Unit> {
        TestServer().use { s ->
            val xml = """<tv><channel id="1"><display-name>My News</display-name></channel>
                <channel id="2"><display-name>Same</display-name></channel>
                <channel id="3"><display-name>Same</display-name></channel>
                <programme channel="1" start="20261232980000 +0530" stop="20261217173000 +0530"/>
                ${listing("1", "Evening")}${listing("2", "Regional")}${listing("3", "National")}
                <programme channel="1" start="20261217173000 +0530" stop="20261217190000 +0530"><title>Next</title></programme>
                </tv>"""
            val bytes = ByteArrayOutputStream()
            GZIPOutputStream(bytes).use { it.write(xml.toByteArray()) }
            val path = "/epg_IN.xml.gz"
            s.on(path) { MockResponse().setBody(Buffer().write(bytes.toByteArray())) }
            val regional = RegionalGuide(s.http(), s.base, { "IN" }) { now }
            val other = channel("My News", "ca")
            assertTrue(regional.programmes(listOf(other), now, now + 1).isEmpty())
            assertTrue(s.paths().isEmpty())
            val local = channel("My-News HD")
            val rows = regional.programmes(listOf(local, other, channel("Same"), channel("News")), now, now + 3_600_000L)
            assertEquals(listOf("Evening", "Next"), rows.map { it.title })
            assertTrue(rows.all { it.epgId == local.epgId })
            assertEquals("Evening", regional.programmes(listOf(local), now, now + 1).single().title)
            assertEquals(listOf(path), s.paths())
            assertNull(XmltvParser.time("20261217170000 +0578"))
        }
    }

    @Test fun configuredXmltvTakesPrecedenceOverRegionalRequests() = runBlocking<Unit> {
        TestServer().use { s ->
            val local = channel("MyNews")
            val http = s.http()
            s.text("/custom", "<tv>" + listing(requireNotNull(local.epgId), "Local guide") + "</tv>")
            val plugin = IptvOrgPlugin(http, guides = { listOf(s.url("/custom")) }, guideCache = GuideCache(http, { now }),
                regional = RegionalGuide(http, s.base, { "in" }) { now })
            assertEquals("Local guide", plugin.guide(listOf(local), now, now + 1).single().title)
            assertEquals(listOf("/custom"), s.paths())
        }
    }
}
