package com.cosmotune.music.desktop

import com.cosmotune.audio.PlaybackStartPolicy
import com.cosmotune.music.data.model.SearchResult
import com.cosmotune.music.data.model.Song
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in actual audio output. Only Kimiko Ishizaka's CC0 Open Goldberg recording. */
class FastPlaybackLiveTest {
    @Test fun fastPlaybackAndNextTrack() = checkHandoff(false)
    @Test fun youtubeMusicHandoff() = checkHandoff(true)
    @Test fun bothStartersEnabled() = checkHandoff(true, both = true)

    private fun checkHandoff(youtube: Boolean, both: Boolean = false) = runBlocking<Unit> {
        assumeTrue(System.getenv("COSMOTUNE_CC0_HANDOFF") == "1")
        val log = File(when {
            both -> "build/cc0-both.txt"
            youtube -> "build/cc0-youtube.txt"
            else -> "build/cc0-handoff.txt"
        }).apply { parentFile.mkdirs(); writeText("") }
        val previous = DesktopSourceRegistry.configSource
        val previousQuality = DesktopSourceRegistry.qualitySource
        val previousPolicy = DesktopSourceRegistry.startPolicySource
        val service = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val flac = "https://upload.wikimedia.org/wikipedia/commons/7/7d/Goldberg_Variations_BWV_988_01_Aria.flac"
        val opens = AtomicInteger()
        fun json(path: String, value: String, delayMs: Long = 0) {
            service.createContext(path) { req ->
                if (delayMs > 0) { opens.incrementAndGet(); Thread.sleep(delayMs) }
                val bytes = value.toByteArray()
                req.responseHeaders.set("Content-Type", "application/json")
                req.sendResponseHeaders(200, bytes.size.toLong())
                req.responseBody.use { it.write(bytes) }
            }
        }
        val artist = "Kimiko Ishizaka"
        val title = "Goldberg Variations, BWV 988: Aria"
        val album = "Bach: Goldberg Variations, BWV 988 (The Open Goldberg Variations)"
        json("/manifest.json", """{"id":"cc0","resources":["search","stream"]}""")
        json("/search", """{"tracks":[{"id":"aria","title":"$title","artist":"$artist","album":"$album","duration":300}]}""")
        json("/stream/aria", """{"url":"$flac","codec":"flac","sampleRate":96000,"bitDepth":24}""", 7000)
        service.start()
        val backup = DesktopSourceConfig("cc0", DesktopSourceKind.ADDON, baseUrl = "http://127.0.0.1:${service.address.port}")
        val jio = DesktopSourceConfig("jiosaavn", DesktopSourceKind.JIOSAAVN)
        val starter = if (youtube) DesktopSourceConfig("youtube", DesktopSourceKind.YOUTUBE) else jio
        val starters = if (both) listOf(starter, jio) else listOf(starter)
        DesktopSourceRegistry.configSource = { starters + backup }
        DesktopSourceRegistry.qualitySource = { DesktopAudioQuality.LOSSLESS }
        DesktopSourceRegistry.startPolicySource = { PlaybackStartPolicy.FAST_START }
        val engine = DesktopPlaybackEngine(onEnded = {})
        try {
            engine.setVolume(0.10f)
            engine.setAudioQuality("LOSSLESS")
            engine.setAutomixEnabled(false)
            engine.setCrossfadeSeconds(0)
            engine.setSkipMixEnabled(false)
            suspend fun find(query: String, expected: String, duration: String): Song =
                DesktopJioSaavn.search("$artist $query").getOrThrow().filterIsInstance<SearchResult.Track>()
                    .map { it.song }.first { it.title == expected && it.albumName == album &&
                        (artist in it.artist || it.artists.any { a -> a.name == artist }) && it.durationText == duration }
            val secondTitle = "Goldberg Variations, BWV 988: Variatio 1 a 1 Clav."
            val first = if (youtube) Song(videoId = "Rsm98TqDpHw", title = title,
                artist = artist, thumbnailUrl = null, albumName = album, durationText = "5:00") else find("Aria", title, "5:00")
            val next = if (youtube) first.copy(videoId = "T7J_MHLgRt4", title = secondTitle, durationText = "1:55")
                else find("Variatio 1", secondTitle, "1:55")
            val start = System.nanoTime()
            fun ms() = (System.nanoTime() - start) / 1_000_000L
            fun record(text: String) { log.appendText("${ms()} $text\n") }
            record("matched=2")
            engine.load(first)
            engine.prepareNext(next)
            var started = false
            var firstSource: String? = null
            var upgraded = false
            var previousMs = 0L
            var lastChange = 0L
            var longestPause = 0L
            var jumpBack = 0L
            var jumpForward = 0L
            while (ms() < 28_000) {
                val now = engine.state.value
                if (now.error != null) { record("error=true"); break }
                if (!started && now.positionMs > 0 && now.isPlaying) {
                    started = true
                    firstSource = now.streamSourceId
                    record("firstPCM=${engine.firstOutputNanos(first.videoId)?.let { (it - start) / 1_000_000 }}")
                    record("firstProgress source=${now.streamSourceId} decoder=${now.streamFormat?.summary}")
                    lastChange = ms()
                }
                if (started && now.positionMs != previousMs) {
                    longestPause = maxOf(longestPause, ms() - lastChange)
                    jumpBack = maxOf(jumpBack, previousMs - now.positionMs)
                    jumpForward = maxOf(jumpForward, now.positionMs - previousMs)
                    previousMs = now.positionMs
                    lastChange = ms()
                }
                if (now.streamSourceId == "cc0" && now.streamFormat?.isLossless == true) {
                    if (!upgraded) {
                        record("upgrade position=${now.positionMs} decoder=${now.streamFormat.summary}")
                        upgraded = true
                    }
                    if (now.positionMs >= 18000) break
                }
                delay(20)
            }
            record("end upgraded=$upgraded requests=${opens.get()} back=$jumpBack forward=$jumpForward maxProgressInterval=$longestPause")
            val preloaded = engine.isPreloaded(next.videoId)
            record("preloaded=$preloaded")
            // Re-run the same settings and queue callbacks as a tail update on Home.
            engine.setAutomixEnabled(false)
            engine.setCrossfadeSeconds(0)
            engine.setSkipMixEnabled(false)
            engine.prepareNext(next.copy())
            delay(150)
            check(engine.isPreloaded(next.videoId)) { "A queue refresh discarded the prepared track" }
            val skip = ms()
            val skipNs = System.nanoTime()
            engine.load(next)
            withTimeout(15_000) {
                while (engine.state.value.let { it.song?.videoId != next.videoId || !it.isPlaying || it.positionMs <= 0 }) delay(10)
            }
            record("nextProgress elapsed=${ms()-skip} source=${engine.state.value.streamSourceId}")
            record("nextPCM=${engine.firstOutputNanos(next.videoId)?.let { (it - skipNs) / 1_000_000 }}")
            delay(2100)
            check(engine.state.value.let { it.song?.videoId == next.videoId && it.positionMs >= 1800 && it.isPlaying })
            check(started && starters.any { it.id == firstSource } && upgraded && preloaded &&
                jumpBack == 0L && jumpForward < 1200 && longestPause < 1200 && opens.get() == 1)
        } finally {
            engine.shutdown()
            service.stop(0)
            DesktopAddonSource.forget("cc0")
            DesktopSourceRegistry.configSource = previous
            DesktopSourceRegistry.qualitySource = previousQuality
            DesktopSourceRegistry.startPolicySource = previousPolicy
        }
    }
}
