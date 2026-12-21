package com.cosmotune.music

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cosmotune.music.ui.theme.CosmotuneTheme
import com.cosmotune.ui.PhoneThemeChoice
import com.cosmotune.ui.theme.CosmoLookTheme
import com.cosmotune.ui.watch.PlexPlayerPage
import com.cosmotune.video.player.FakeVideoPlayerEngine
import com.cosmotune.watch.FakeWatchRepository
import com.cosmotune.watch.WatchPlayerStatus
import com.cosmotune.watch.model.*
import com.cosmotune.watch.player.EngineWatchPlayer
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt in with -e plexMovie <regional-free-film-slug>. Observe only the first (feature) video. */
@RunWith(AndroidJUnit4::class)
class PlexPlayerAndroidTest {
    private fun View.browser(): WebView? {
        if (this is WebView) return this
        if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).browser()?.let { return it }
        return null
    }

    @Test fun filmAdvancesInsideWatch() = runBlocking<Unit> {
        val slug = InstrumentationRegistry.getArguments().getString("plexMovie").orEmpty()
        assumeTrue(slug.isNotEmpty())
        val page = requireNotNull(PlexWeb.offer("https://watch.plex.tv/movie/$slug"))
        val backend = FakeVideoPlayerEngine()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val player = EngineWatchPlayer(FakeWatchRepository(), backend, scope = scope)
        val title = TitleSummary(WatchKey.film("plex", "/movie/$slug"), TitleType.FILM, "Plex test")
        try {
            player.open(PlayTarget.Film(title.key, title.ids, title.name), title, page)
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        CosmoLookTheme(dark = true, legacy = { CosmotuneTheme(darkTheme = true, content = it) }, themeChoice = PhoneThemeChoice) {
                            PlexPlayerPage(player.state.collectAsState().value, player)
                        }
                    }
                }
                withTimeout(110_000L) {
                    var before = -1
                    while (true) {
                        delay(1000L)
                        val value = CompletableDeferred<Int>()
                        scenario.onActivity { activity ->
                            val view = activity.window.decorView.browser()
                            if (view == null) value.complete(-1) else view.evaluateJavascript(
                                "(function(){var v=document.querySelector('video');return v && v.videoWidth && !v.paused && v.duration>300 ? Math.floor(v.currentTime) : -1})()"
                            ) { value.complete(it.toIntOrNull() ?: -1) }
                        }
                        val at = withTimeout(5000L) { value.await() }
                        if (before >= 0 && at - before >= 3 && player.state.value.status == WatchPlayerStatus.PLAYING) break
                        if (at >= 0 && before < 0) before = at
                    }
                }
                assertTrue(player.state.value.embedded)
                assertNull(backend.lastRequest)
            }
        } finally {
            player.stop()
            scope.cancel()
        }
    }
}
