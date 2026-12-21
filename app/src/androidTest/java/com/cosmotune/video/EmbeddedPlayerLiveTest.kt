package com.cosmotune.video

import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.runtime.collectAsState
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cosmotune.media.segments.FakeSegmentProvider
import com.cosmotune.video.graph.androidVideoGraph
import com.cosmotune.video.player.VideoScale
import com.cosmotune.video.library.FakeVideoLibrary
import com.cosmotune.video.player.FakeVideoPlayerEngine
import com.cosmotune.video.player.FirstStreamChooser
import com.cosmotune.video.player.NoSegmentDecider
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.controller.VideoPlayerController
import com.cosmotune.video.settings.FakeVideoSettingsRepository
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.source.VideoSourceError
import com.cosmotune.video.ui.player.EmbeddedYoutubePlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in on a disposable devDebug install. videoLive=production runs the actual source and engine.
 * videoLive=true exercises the real fallback deterministically by simulating a native refusal. */
@RunWith(AndroidJUnit4::class)
class EmbeddedPlayerLiveTest {
    @Test fun signedOutVideoPlaysAndReleasesThePlayer() = runBlocking<Unit> {
        val mode = InstrumentationRegistry.getArguments().getString("videoLive")
        assumeTrue(mode == "true" || mode == "production")
        assumeTrue(InstrumentationRegistry.getInstrumentation().targetContext.packageName == "com.cosmotune.dev")
        val graph = if (mode == "production") withContext(Dispatchers.Main) {
            androidVideoGraph(InstrumentationRegistry.getInstrumentation().targetContext)
        } else null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = FakeVideoPlayerEngine()
        val source = FakeVideoSource().apply { failNext(VideoSourceError.BotCheck("verification")) }
        val playback = graph?.playback ?: VideoPlayerController(
            source, engine, FakeVideoLibrary(), FakeVideoSettingsRepository(), FakeSegmentProvider(),
            FirstStreamChooser(), NoSegmentDecider(), metered = { false }, scope = scope,
            embeddedEnabled = true, clock = System::currentTimeMillis,
        )
        suspend fun await(label: String, timeoutMs: Long = 15_000, done: () -> Boolean) {
            val end = SystemClock.elapsedRealtime() + timeoutMs
            while (!done()) {
                val state = playback.state.value
                assertTrue(
                    "$label: ${state.status} ${state.error} iframe=${state.embeddedErrorCode} at ${playback.positionMs()}ms",
                    state.status != PlayerStatus.ERROR && SystemClock.elapsedRealtime() < end,
                )
                delay(100)
            }
            Log.i("EmbeddedPlayerLive", "$label at ${playback.positionMs()}ms")
        }
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        if (playback.state.collectAsState().value.embedded != null) {
                            EmbeddedYoutubePlayer(playback, Modifier.fillMaxSize())
                        } else {
                            graph?.surface?.Surface(Modifier.fillMaxSize(), VideoScale.FIT)
                        }
                    }
                    playback.setMuted(true)
                    val id = InstrumentationRegistry.getArguments().getString("videoId") ?: "M7lc1UVf-VE"
                    require(Regex("[A-Za-z0-9_-]{11}").matches(id))
                    playback.playSingle(id, 0L)
                }
                await("playing", 75_000) { playback.state.value.playing && playback.positionMs() >= 2_000 }
                assertTrue(playback.state.value.muted)
                val embedded = playback.state.value.embedded != null
                Log.i("EmbeddedPlayerLive", "mode=$mode embedded=$embedded")
                if (graph == null) {
                    assertTrue(embedded)
                    assertNull(engine.lastRequest)
                }
                var web: WebView? = null
                if (embedded) scenario.onActivity { activity ->
                    val player = checkNotNull(activity.window.decorView.findPlayer())
                    assertTrue(player.isShown)
                    web = player
                }

                withContext(Dispatchers.Main) { playback.togglePlayPause() }
                await("paused") { playback.state.value.status == PlayerStatus.READY && !playback.state.value.playing }
                val paused = playback.positionMs()
                delay(1_300)
                assertTrue(kotlin.math.abs(paused - playback.positionMs()) < 250)
                withContext(Dispatchers.Main) { playback.togglePlayPause() }
                await("resumed") { playback.state.value.playing && playback.positionMs() > paused + 500 }
                val target = playback.positionMs() + 25_000
                withContext(Dispatchers.Main) { playback.seekTo(target) }
                await("seeked") { playback.state.value.playing && playback.positionMs() >= target - 2_000 }

                withContext(Dispatchers.Main) { playback.stop() }
                web?.let { player -> await("released") {
                    var removed = false
                    scenario.onActivity { removed = player.parent == null && !player.isAttachedToWindow }
                    removed
                } }
                assertEquals(PlayerStatus.IDLE, playback.state.value.status)
                assertNull(playback.state.value.embedded)
            }
        } finally {
            withContext(Dispatchers.Main) { playback.stop() }
            scope.cancel()
        }
    }

    private fun View.findPlayer(): WebView? {
        if (this is WebView) return this
        if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).findPlayer()?.let { return it }
        return null
    }
}
