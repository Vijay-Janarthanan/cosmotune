package com.cosmotune.video.player.desktop

import com.cosmotune.video.player.MediaInput
import com.cosmotune.video.player.PlaybackRequest
import com.cosmotune.video.player.PlayerSnapshot
import com.cosmotune.video.player.PlayerStatus
import com.sun.jna.Pointer
import com.sun.jna.ptr.DoubleByReference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MpvMovieSeekTest {
    private fun movie(url: String) = PlaybackRequest(
        videoId = "movie", input = MediaInput.Url(url), subtitles = emptyList(), headers = emptyMap(),
        startMs = 0, live = false, title = "Sample", channel = null, thumbnailUrl = null,
    )

    @Test fun onlyDirectOnDemandWatchStreamsUseTheMovieCache() {
        val remote = movie("https://media.example/movie.mkv")
        assertTrue(DesktopVideoEngine.isNetworkMovie(remote))
        assertTrue(DesktopVideoEngine.isNetworkMovie(movie("http://127.0.0.1:1234/stream")))
        assertFalse(DesktopVideoEngine.isNetworkMovie(remote.copy(live = true)))
        assertFalse(DesktopVideoEngine.isNetworkMovie(movie("file:///movie.mkv")))
        assertFalse(DesktopVideoEngine.isNetworkMovie(remote.copy(input = MediaInput.Hls("https://media.example/list.m3u8"))))
    }

    @Test fun oldFramesDoNotUndoASkipAndAnUnconfirmedSeekExpires() {
        val seek = MpvPlayer.SeekTarget(60_000, 0)
        assertFalse(seek.landed(50_040))
        assertTrue(seek.waiting(200_000_000, PlayerStatus.READY))
        assertTrue(seek.waiting(2_000_000_000, PlayerStatus.BUFFERING))
        assertTrue(seek.landed(60_024))
        assertFalse(seek.waiting(2_000_000_000, PlayerStatus.READY))
        assertFalse(seek.waiting(10, PlayerStatus.ERROR))
    }

    /** Delay FILE_LOADED until a second skip is queued behind a busy engine thread. */
    @Test fun loadingCannotReplayAnOlderSeekOverTheLatestSkip() = withTone { mpv, path ->
        val fileLoaded = CountDownLatch(1)
        val deliverEvent = CountDownLatch(1)
        val busy = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val commands = CopyOnWriteArrayList<String>()
        val library = object : MpvLibrary by mpv {
            override fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer {
                val event = mpv.mpv_wait_event(ctx, timeout)
                if (event.getInt(MpvEventLayout.EVENT_ID) == MpvLibrary.MPV_EVENT_FILE_LOADED) {
                    fileLoaded.countDown()
                    deliverEvent.await(10, TimeUnit.SECONDS)
                }
                return event
            }

            override fun mpv_set_property_string(ctx: Pointer, name: String, data: String): Int {
                if (name == "volume") {
                    busy.countDown()
                    resume.await(10, TimeUnit.SECONDS)
                }
                return mpv.mpv_set_property_string(ctx, name, data)
            }

            override fun mpv_command(ctx: Pointer, args: Array<String>): Int {
                if (args.first() == "seek") commands += args[1]
                return mpv.mpv_command(ctx, args)
            }
        }
        val engine = DesktopVideoEngine({ library }, null, mapOf("ao" to "null"))
        try {
            engine.load(movie(path.toUri().toString()))
            assertTrue(fileLoaded.await(10, TimeUnit.SECONDS))
            engine.seekTo(1_000)
            engine.setVolume(0.5f)
            assertTrue(busy.await(10, TimeUnit.SECONDS))
            engine.seekTo(engine.positionMs() + 800)
            deliverEvent.countDown()
            await { engine.snapshot.value.status == PlayerStatus.READY }
            assertEquals(1_800, engine.positionMs())
            resume.countDown()
            await { engine.tracks.value.isNotEmpty() }
            assertEquals(listOf("1.800"), commands.toList())
        } finally {
            deliverEvent.countDown()
            resume.countDown()
            engine.release()
            assertTrue(engine.awaitRelease(10_000))
        }
    }

    @Test fun nativeMovieCacheIsRestoredForTheNextFileAndRejectedSeeksKeepTheRealClock() = withTone { mpv, path ->
        val snapshot = MutableStateFlow(PlayerSnapshot.Idle)
        val library = object : MpvLibrary by mpv {
            override fun mpv_command(ctx: Pointer, args: Array<String>): Int =
                if (args.first() == "seek" && args[1] == "2.500") -12 else mpv.mpv_command(ctx, args)
        }
        val options = MpvPlayer.DEFAULT_OPTIONS + mapOf("vo" to "null", "ao" to "null")
        var generation = 0
        MpvPlayer(library, snapshot, MutableStateFlow(emptyList()), options, latestLoad = { generation }).use { player ->
            fun load(movie: Boolean) {
                player.load(++generation, path.toString(), 0, live = false, remote = movie, audioOnly = true,
                    userAgent = null, headerFields = emptyList(), watchMovie = movie)
                await { snapshot.value.status == PlayerStatus.READY }
            }
            fun cache() = MpvPlayer.MOVIE_CACHE.keys.associateWith { player.string(it) }
            load(false)
            val before = cache()
            load(true)
            assertTrue(cache().all { (key, value) -> value != null && value != before[key] })
            // Read the native playhead itself, independently of the optimistic target shown to the controls.
            val native = DoubleByReference()
            player.seek(1_000)
            await {
                library.mpv_get_property(player.handle, "time-pos", MpvLibrary.MPV_FORMAT_DOUBLE, native) >= 0 &&
                    native.value in 0.90..1.10 && snapshot.value.status == PlayerStatus.READY
            }
            await { player.positionMs() in 900..1_100 }
            player.seek(2_500)
            await { player.positionMs() in 900..1_100 }
            load(false)
            assertEquals(before, cache())
        }
    }

    private fun withTone(block: (MpvLibrary, java.nio.file.Path) -> Unit) {
        val library = testMpv()
        assumeTrue("libmpv is available", library != null)
        val file = Files.createTempFile("cosmotune-seek-", ".m4a")
        try {
            javaClass.getResourceAsStream("/audio/stereo-tone.m4a")!!.use {
                Files.copy(it, file, StandardCopyOption.REPLACE_EXISTING)
            }
            block(library!!, file)
        } finally {
            Files.deleteIfExists(file)
        }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000L
        while (!condition()) {
            check(System.nanoTime() < deadline) { "Timed out waiting for libmpv" }
            Thread.sleep(10)
        }
    }
}
