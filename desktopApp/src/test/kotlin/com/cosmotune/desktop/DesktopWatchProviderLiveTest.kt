package com.cosmotune.desktop

import com.cosmotune.video.player.desktop.DesktopVideoEngine
import com.cosmotune.watch.DefaultWatchRepository
import com.cosmotune.watch.WatchConfig
import com.cosmotune.watch.WatchStreamFilter
import com.cosmotune.watch.WatchStreamSort
import com.cosmotune.watch.model.Container
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.player.EngineWatchPlayer
import com.cosmotune.watch.plugin.BuiltInPlugins
import com.cosmotune.watch.store.UnsealedWatchFiles
import com.cosmotune.watch.store.WatchStore
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue

/** Opt-in test of the desktop's actual Watch resolver and native player using a public Blender film and a scratch viewer. */
class DesktopWatchProviderLiveTest {
    @Test fun archiveCopyDecodesAndSeeksInTheDesktopEngine() = runBlocking<Unit> {
        assumeTrue(System.getenv("COSMOTUNE_WATCH_LIVE_TEST") == "1")
        val root = Files.createTempDirectory("cosmo-watch-decode").toFile()
        val client = OkHttpClient()
        val repository = DefaultWatchRepository(
            WatchConfig(client, root, null, language = "en-IN", region = "IN", timeoutMs = 25_000),
            WatchStore(root.resolve("watch.json"), UnsealedWatchFiles),
        )
        val engine = DesktopVideoEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val player = EngineWatchPlayer(repository, engine, scope = scope)
        try {
            val film = TitleSummary(WatchKey.film("ia", "BigBuckBunny_328"), TitleType.FILM, "Big Buck Bunny")
            val target = repository.targetOf(film)
            val result = repository.sources(target).last()
            val stream = WatchStreamFilter(providerId = BuiltInPlugins.ARCHIVE, sort = WatchStreamSort.SIZE)
                .applyTo(result.streams).first { it.container == Container.MP4 && it.url.startsWith("https://archive.org/") }
            player.toggleMute()
            player.open(target, film, stream)
            withTimeout(60_000) {
                while (engine.positionMs() < 1000 || engine.snapshot.value.videoWidth <= 0) delay(100)
            }
            assertEquals(stream.url, player.state.value.stream?.url)
            val before = engine.positionMs()
            engine.seekTo(before + 5_000)
            withTimeout(30_000) { while (engine.positionMs() < before + 5_500) delay(100) }
            val frame = engine.snapshot.value
            assertTrue(frame.muted && frame.videoHeight > 0)
            println("Internet Archive via libmpv ${frame.videoWidth}x${frame.videoHeight}, ${before} ms to ${engine.positionMs()} ms")
        } finally {
            player.stop()
            scope.cancel()
            engine.release()
            repository.close()
            client.dispatcher.executorService.shutdown()
            client.connectionPool.evictAll()
            root.deleteRecursively()
        }
    }
}
