package com.cosmotune.video

import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cosmotune.video.player.*
import com.cosmotune.video.player.android.AndroidVideoEngine
import com.cosmotune.video.player.android.VideoPlayerHolder
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * With -e moviePort <port>, serve a 150s+ indexed MP4 at /movie.mp4 through adb reverse.
 * Use a rate-limited server with short 206 responses to exercise continuation and seeks.
 */
@RunWith(AndroidJUnit4::class)
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class MovieSeekAndroidTest {
    @Test fun rapidSkipsAndScrubsRenderAndReadAhead() {
        val port = InstrumentationRegistry.getArguments().getString("moviePort")?.toIntOrNull() ?: 0
        assumeTrue(port in 1024..65535)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(context.packageName == "com.cosmotune.dev")
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            lateinit var engine: AndroidVideoEngine
            scenario.onActivity { activity ->
                engine = AndroidVideoEngine(activity)
                activity.setContent { engine.Surface(Modifier.fillMaxSize(), VideoScale.FIT) }
            }
            fun verify(target: Long) {
                val deadline = SystemClock.elapsedRealtime() + 25_000
                var firstFrames: Int? = null
                while (SystemClock.elapsedRealtime() < deadline) {
                    var done = false
                    scenario.onActivity {
                        val state = engine.snapshot.value
                        check(state.status != PlayerStatus.ERROR) { "Decoder failed: ${state.error}" }
                        val pos = engine.positionMs()
                        val counters = VideoPlayerHolder.player?.videoDecoderCounters ?: return@onActivity
                        counters.ensureUpdated()
                        val frames = counters.renderedOutputBufferCount
                        if (pos >= target && state.playing && firstFrames == null) firstFrames = frames
                        val rendered = frames - (firstFrames ?: frames)
                        if (pos in target + 1500..target + 10_000 && state.playing &&
                            state.bufferedMs > pos + 1500 && rendered >= 5) {
                            Log.i("MovieSeek", "target=$target at=$pos frames=$rendered buffered=${state.bufferedMs}")
                            done = true
                        }
                    }
                    if (done) return
                    SystemClock.sleep(150)
                }
                error("No continuous playback at $target, position=${engine.positionMs()} snapshot=${engine.snapshot.value}")
            }
            try {
                engine.load(PlaybackRequest("t:movie", MediaInput.Url("http://127.0.0.1:$port/movie.mp4",
                    UrlKind.PROGRESSIVE, "video/mp4"), emptyList(), emptyMap(), 0L, false, "Fixture", null, null))
                engine.play()
                verify(0)
                var target = 0L
                scenario.onActivity {
                    target = engine.positionMs() + 60_000
                    repeat(2) { engine.seekTo(engine.positionMs() + 30_000) }
                }
                verify(target)
                engine.seekTo(125_000)
                verify(125_000)
                engine.seekTo(18_000)
                verify(18_000)
            } finally {
                engine.release()
            }
        }
    }
}
