package com.cosmotune.watch

import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.EpgProgramme
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamProtocol
import com.cosmotune.watch.model.StreamSource
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugin.BuiltInPlugins
import com.cosmotune.watch.plugin.Capability
import com.cosmotune.watch.plugin.PluginKind
import com.cosmotune.watch.plugin.WatchPlugin
import com.cosmotune.watch.store.UnsealedWatchFiles
import com.cosmotune.watch.store.WatchStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveDirectoryTest {
    private val now = 1_780_000_000_000L

    private class Source(
        override val id: String,
        private val list: List<Channel>,
        override val urlHashes: Map<WatchKey, Set<Long>> = emptyMap(),
        val schedule: List<EpgProgramme> = emptyList(),
    ) : WatchPlugin, ChannelIdentities, ChannelGuideIndex {
        override val kind = PluginKind.IPTV_ORG
        override val displayName = id
        override val badge = id.uppercase()
        override val capabilities = setOf(Capability.LIVE, Capability.EPG)
        var requests = 0
        var lookups = 0
        override suspend fun channels() = list
        override suspend fun guideIds(fromMs: Long, toMs: Long) = schedule.map { it.epgId }.toSet()
        override suspend fun guide(channels: List<Channel>, fromMs: Long, toMs: Long): List<EpgProgramme> {
            lookups++
            return schedule.filter { p -> channels.any { it.epgId == p.epgId && it.pluginId == id } }
        }
        override suspend fun streams(target: PlayTarget): List<Stream> {
            requests++
            val channel = (target as PlayTarget.Live).channel
            require(channel.pluginId == id && list.any { it.key == channel.key })
            return listOf(Stream(StreamSource(id, id, badge), id, url = "https://$id.example/${channel.key.id}.m3u8",
                protocol = StreamProtocol.HLS, isLive = true, height = channel.maxHeight))
        }
    }

    private fun using(vararg plugins: WatchPlugin, test: suspend (DefaultWatchRepository) -> Unit) = runBlocking<Unit> {
        val dir = Files.createTempDirectory("live-directory").toFile()
        val repo = DefaultWatchRepository(WatchConfig(OkHttpClient(), dir, null, now = { now }, place = { WatchPlace("in", "ta") }),
            WatchStore(dir.resolve("watch.json"), UnsealedWatchFiles), builtIns = { _, _ -> plugins.toList() })
        try { test(repo) } finally { repo.close(); dir.deleteRecursively() }
    }

    private val original = Channel(WatchKey.channel("iptv", "News.in"), "iptv", "One News",
        countries = listOf("IN"), languages = listOf("tam"), categories = listOf("News"), maxHeight = 720)
    private val alias = Channel(WatchKey.channel(BuiltInPlugins.FAMELACK, "other"), BuiltInPlugins.FAMELACK, "Channel One",
        countries = listOf("India"), languages = listOf("tamil", "English"), categories = listOf("India", "Sport"), maxHeight = 1080, epgId = "alias")
    private val other = Channel(WatchKey.channel("abc", "London"), "abc", "Local", countries = listOf("GB"),
        languages = listOf("eng"), categories = listOf("Sports"), epgId = "no-schedule")
    private val hashes = setOf(channelUrlHash("https://public.example/news.m3u8"))

    @Test fun exactAddressJoinsPreserveOwnersFacetsAndAliases() {
        val primary = Source(original.pluginId, listOf(original), mapOf(original.key to hashes))
        val secondary = Source(alias.pluginId, listOf(alias), mapOf(alias.key to hashes))
        val unrelated = Source(other.pluginId, listOf(other))
        val sameKey = Source("copy", listOf(original.copy(pluginId = "copy")))
        using(primary, secondary, sameKey, unrelated) { repo ->
            assertEquals(2, repo.channelFacets().total)
            val filter = ChannelFilter(country = "India", languages = setOf("te", "ta"), category = "Sports", minHeight = 1080)
            val one = repo.channels(filter).single()
            assertEquals(original.key, one.key)
            assertEquals(original.key, repo.channel(alias.key)?.key)
            assertEquals(setOf("ta", "en"), one.languages.toSet())
            assertEquals(setOf("News", "Sports"), one.categories.toSet())
            val facets = repo.channelFacets(filter)
            assertEquals(1, facets.total)
            assertEquals(1, facets.languages.single { it.id == "ta" }.count)
            assertEquals(setOf(primary.id, secondary.id, sameKey.id), facets.providers.map { it.id }.toSet())
            assertEquals(1, repo.channelFacets(ChannelFilter(category = "News")).countries.single().count)
            assertEquals(2, repo.channelFacets(ChannelFilter(category = "Sports")).countries.size)
            assertEquals(1, repo.channels(ChannelFilter(country = "uk", languages = setOf("tam", "eng"))).size)
            assertEquals(one.key, repo.findChannels(WatchQuery("channelone", sources = setOf(secondary.id))).single().key)
            repo.setFavouriteChannel(alias.key, true)
            assertEquals(setOf(one.key), repo.favouriteChannels.value)
            repo.setFavouriteChannel(one.key, false)
            assertTrue(repo.favouriteChannels.value.isEmpty())
            assertEquals(0, unrelated.requests)
            val streams = repo.sourcesNow(PlayTarget.Live(one)).streams
            assertEquals(3, streams.size)
            assertEquals(0, unrelated.requests, "a channel lookup must not probe other providers")
            assertTrue(repo.channels(ChannelFilter(workingOnly = true)).isEmpty())
            repo.livePlayback(one, streams.first(), false)
            assertEquals(streams.first().url, repo.sourcesNow(PlayTarget.Live(one)).streams.last().url)
            repo.livePlayback(one, streams.last(), true)
            assertEquals(one.key, repo.channels(ChannelFilter(workingOnly = true)).single().key)
            withTimeout(3_000) { while (repo.recentChannels().isEmpty()) delay(10) }
            assertEquals(one.key, repo.recentChannels().single().key)
        }
    }

    @Test fun alternateGuideIsDiscoveredInBulkAndProvidesAConsistentNowNext() {
        val primary = Source(original.pluginId, listOf(original), mapOf(original.key to hashes))
        val secondary = Source(alias.pluginId, listOf(alias), mapOf(alias.key to hashes), listOf(
            EpgProgramme("alias", now - 300_000, now + 300_000, "News"),
            EpgProgramme("alias", now + 300_000, now + 600_000, "Weather"),
        ))
        using(primary, secondary, Source(other.pluginId, listOf(other))) { repo ->
            val channel = repo.channels(ChannelFilter(guideOnly = true)).single()
            assertEquals(original.key, channel.key)
            assertTrue(channel.hasGuide)
            assertEquals(0, secondary.lookups, "no per-channel schedule probing for a filter")
            val slots = repo.nowNext(channel)
            assertEquals("News", slots.now?.title)
            assertEquals("Weather", slots.next?.title)
        }
    }

    @Test fun publicPlaylistGroupsSupplyCountryLanguageAndGenreWithoutCountryChipsAmongGenres() {
        assertFalse(ChannelMerge.nameKey("கலை") == ChannelMerge.nameKey("காலா"))
        val grouped = original.copy(countries = emptyList(), languages = emptyList(),
            categories = listOf("VOD Italy", "VOD Movies (EN)", "News (AR)", "Documentaries (EN)"))
        val row = ChannelMerge.byName(listOf(grouped)).single()
        assertEquals(listOf("it"), row.countries)
        assertEquals(listOf("en", "ar"), row.languages)
        assertEquals(listOf("Movies", "News", "Documentary"), row.categories)
    }

    @Test fun guideOptionsCanBeDisabledOverriddenAndResetWithoutSavingUnsafeInput() = using { repo ->
        assertEquals(LiveGuideSettings(), repo.liveGuideSettings())
        val feed = "https://guide.example.org/listings.xml.gz"
        assertEquals(null, repo.saveLiveGuideSettings(LiveGuideSettings(false, listOf(" $feed ", feed, ""))))
        for (bad in listOf("http://news.example.org/guide.xml", "https://localhost/guide.xml", "file:///guide.xml",
            "https://user:pw@news.example.org/guide", "$feed\n$feed")) {
            assertTrue(repo.saveLiveGuideSettings(LiveGuideSettings(xmltv = listOf(bad))) != null)
        }
        assertEquals(LiveGuideSettings(false, listOf(feed)), repo.liveGuideSettings())
        assertEquals(null, repo.saveLiveGuideSettings(LiveGuideSettings(regional = false)))
        assertEquals(LiveGuideSettings(regional = false), repo.liveGuideSettings())
        assertEquals(null, repo.saveLiveGuideSettings(LiveGuideSettings()))
        assertEquals(LiveGuideSettings(), repo.liveGuideSettings())
    }

    @Test fun searchReturnsEveryChannelAndWebcamsStaySeparate() {
        val tv = (1..74).map { original.copy(key = WatchKey.channel("iptv", "TV$it"), name = "Network $it") }
        val camera = original.copy(key = WatchKey.channel(BuiltInPlugins.WEBCAMS, "one"), pluginId = BuiltInPlugins.WEBCAMS, name = "Network 1")
        using(Source("iptv", tv), Source(camera.pluginId, listOf(camera))) { repo ->
            assertEquals(74, repo.channelFacets().total)
            assertEquals(74, repo.findChannels(WatchQuery("network", kind = WatchKind.LIVE)).size)
            assertEquals(camera.key, repo.channels(ChannelFilter(webcams = true)).single().key)
            assertEquals(camera.key, repo.channels(ChannelFilter(pluginId = BuiltInPlugins.WEBCAMS)).single().key)
            assertEquals(1, repo.channelFacets(ChannelFilter(pluginId = BuiltInPlugins.WEBCAMS)).total)
            assertEquals(camera.key, repo.findChannels(WatchQuery("network", sources = setOf(camera.pluginId))).single().key)
            assertFalse(repo.liveNow(100).any { it.channel.key == camera.key })
            assertTrue(repo.liveAlternatives(camera, 20).isEmpty())
            assertTrue(repo.liveAlternatives(tv.first(), 4).all { it.channel.pluginId == "iptv" && it.channel.key != tv.first().key })
        }
    }
}
