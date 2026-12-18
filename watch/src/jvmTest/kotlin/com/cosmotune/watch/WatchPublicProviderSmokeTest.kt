package com.cosmotune.watch

import com.cosmotune.watch.model.ExternalIds
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugin.BuiltInPlugins
import com.cosmotune.watch.store.UnsealedWatchFiles
import com.cosmotune.watch.store.WatchStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request

/** Opt in with COSMOTUNE_WATCH_LIVE_TEST=1. Uses a throwaway profile and only built-in, public endpoints. */
class WatchPublicProviderSmokeTest {
    @Test fun providerResultsReachWatch() {
        if (System.getenv("COSMOTUNE_WATCH_LIVE_TEST") != "1") return
        val root = Files.createTempDirectory("watch-public").toFile()
        val client = OkHttpClient()
        val repository = DefaultWatchRepository(
            WatchConfig(client, root, null, language = "en-IN", region = "IN", timeoutMs = 25_000),
            WatchStore(root.resolve("watch.json"), UnsealedWatchFiles),
        )
        try {
            runBlocking {
                val home = repository.home()
                val archive = home.rows.firstOrNull { it.pluginId == BuiltInPlugins.ARCHIVE && it.items.isNotEmpty() }
                println("Home: ${home.rows.count { it.items.isNotEmpty() }} populated rows, archive: ${archive?.items?.size}")
                val series = TitleSummary(WatchKey.series("imdb", "tt11280740"), TitleType.SERIES, "Severance",
                    ids = ExternalIds(imdb = "tt11280740"))
                val title = repository.title(series)
                val episodes = repository.episodes(title?.summary?.key ?: series.key, 1)
                println("Cinemeta: ${title?.summary?.name}, ${episodes.size} episodes")
                val channels = repository.channels(ChannelFilter(pluginId = BuiltInPlugins.IPTV_ORG))
                val cameras = repository.channels(ChannelFilter(pluginId = BuiltInPlugins.WEBCAMS, webcams = true))
                val famelack = repository.channels(ChannelFilter(pluginId = BuiltInPlugins.FAMELACK))
                println("TV: ${channels.size} IPTV, ${famelack.size} Famelack, ${cameras.size} webcams")
                val live = channels.firstOrNull()?.let { repository.sources(repository.targetOf(it)).last() }
                println("Live stream offers: ${live?.streams?.size}")
                val film = TitleSummary(WatchKey.film("ia", "BigBuckBunny_328"), TitleType.FILM, "Big Buck Bunny")
                val results = repository.sources(repository.targetOf(film)).last()
                val direct = WatchStreamFilter(providerId = BuiltInPlugins.ARCHIVE, sort = WatchStreamSort.SIZE)
                    .applyTo(results.streams)
                println("Archive offers: ${direct.size}, known sizes: ${direct.count { it.sizeBytes != null }}")
                val http = direct.firstOrNull { it.url.startsWith("https://archive.org/") }
                if (http != null) {
                    val request = Request.Builder().url(http.url).header("Range", "bytes=0-511").build()
                    client.newCall(request).execute().use { response ->
                        println("Media HTTP ${response.code}, ${response.header("Content-Type")}")
                        assertTrue(response.isSuccessful && response.body.source().request(512))
                    }
                }
                assertTrue(home.rows.any { it.items.isNotEmpty() })
                assertEquals("Severance", title?.summary?.name)
                assertTrue(episodes.isNotEmpty())
                assertTrue(live?.streams?.isNotEmpty() == true)
                assertTrue(http != null)
            }
        } finally {
            repository.close()
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
            root.deleteRecursively()
        }
    }
}
