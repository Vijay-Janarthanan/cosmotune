package com.cosmotune.watch

import com.cosmotune.watch.http.WatchHttp
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugins.iptv.GuideCache
import com.cosmotune.watch.plugins.iptv.IptvOrgPlugin
import com.cosmotune.watch.plugins.iptv.XmltvParser
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import okio.source
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class IptvOrgDirectoryTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun fullDirectoryRetainsEveryPlayableStreamAcrossLargeSparseFeeds() = runBlocking<Unit> {
        // Serve the fixture off disk so the test itself never keeps a copy of the four lists in memory.
        val count = Integer.getInteger("cosmotune.iptv.testSize", 2_000).coerceIn(100, 50_000)
        val folder = temporary.newFolder()
        fun records(name: String, size: Int, entry: (Int) -> String) {
            File(folder, "$name.json").bufferedWriter().use { out ->
                out.write("[")
                repeat(size) { i ->
                    if (i != 0) out.write(",")
                    out.write(entry(i))
                }
                out.write("]")
            }
        }
        records("streams", count) { """{"channel":"Channel$it.us","url":"https://example.org/live/stream-$it.m3u8","quality":"720p","labels":["Public"]}""" }
        records("channels", count * 4) { """{"id":"Channel$it.us","name":"Channel $it","country":"US","categories":["regional","news"],"languages":["eng"],"is_nsfw":false,"closed":null}""" }
        records("logos", count * 4) { """{"channel":"Channel$it.us","feed":null,"url":"https://example.org/channels/$it.png"}""" }
        records("feeds", count * 4) { """{"channel":"Channel$it.us","languages":["ENG","spa"],"id":"HD"}""" }
        val calls = AtomicInteger()
        val http = WatchHttp(OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            val file = File(folder, chain.request().url.pathSegments.last())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(file.source().buffer().asResponseBody(contentLength = file.length())).build()
        }.build())
        val plugin = IptvOrgPlugin(http)
        val all = plugin.channels()
        assertEquals(count, all.size)
        assertEquals(count, plugin.urlHashes.size)
        val last = all.single { it.key == WatchKey.channel("iptv", "Channel${count - 1}.us") }
        assertEquals(listOf("eng", "spa"), last.languages)
        assertEquals(listOf("Regional", "News"), last.categories)
        assertEquals("https://example.org/channels/${count - 1}.png", last.logoUrl)
        assertEquals(720, last.maxHeight)
        assertEquals("https://example.org/live/stream-${count - 1}.m3u8", plugin.streams(PlayTarget.Live(last)).single().url)
        assertSame(all, plugin.channels())
        assertEquals(4, calls.get())
    }

    @Test fun duplicateStreamsKeepTheirHeadersLabelsAndGuideWhileBrokenOptionalDataIsDiscarded() = runBlocking<Unit> {
        TestServer().use { server ->
            server.json("/channels.json", """[{"id":"News.uk","name":"News","logo":"default","languages":["eng"]}]""")
            server.json("/streams.json", """[
                {"channel":"News.uk","url":"https://example.org/news1.m3u8","quality":"720p","labels":["Live"]},
                {"channel":"News.uk","url":"https://example.org/news2.m3u8","quality":"1080p","labels":["Live","HD"],"referrer":"https://example.org/"},
                {"channel":"Unknown.us","url":"https://example.org/other.m3u8","title":"Unlisted"}
            ]""")
            server.json("/feeds.json", """[{"channel":"News.uk","languages":["wrong"]},{"languages":{}}]""")
            server.json("/logos.json", """[{"channel":"News.uk","url":"wrong"},{"url":{}}]""")
            server.text("/epg.xml", """<tv><programme start="20261106200000 +0000" stop="20261106210000 +0000" channel="News.uk"><title>Evening</title></programme></tv>""")
            val now = XmltvParser.time("20261106203000 +0000")!!
            val http = server.http()
            val plugin = IptvOrgPlugin(http, server.base, { listOf(server.url("/epg.xml")) }, GuideCache(http, { now }))
            val channels = plugin.channels()
            assertEquals(listOf("News", "Unlisted"), channels.map { it.name })
            val news = channels.first()
            assertEquals("default", news.logoUrl)
            assertEquals(listOf("eng"), news.languages)
            assertEquals(1080, news.maxHeight)
            assertEquals(listOf("Live", "HD"), news.labels)
            assertEquals(2, plugin.urlHashes.getValue(news.key).size)
            val streams = plugin.streams(PlayTarget.Live(news))
            assertTrue(streams.first().isPublic)
            assertEquals("https://example.org/", streams.last().headers["Referer"])
            assertFalse(streams.last().isPublic)
            assertEquals("Evening", plugin.guide(channels, now, now + 60000).single().title)
            assertEquals(setOf("News.uk"), plugin.guideIds(now, now + 60000))
        }
    }
}
