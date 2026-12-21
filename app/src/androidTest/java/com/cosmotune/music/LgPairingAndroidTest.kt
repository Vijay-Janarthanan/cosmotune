package com.cosmotune.music

import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cosmotune.remote.TvLibrarySync
import com.cosmotune.music.ui.LgAutoSync
import com.cosmotune.music.ui.LgSyncWhileOpen
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.spotify.LocalPlaylist
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in, disposable emulator only. The LG service fixture supplies a fresh loopback code. */
@RunWith(AndroidJUnit4::class)
class LgPairingAndroidTest {
    @Test fun oneTimeLibraryExchangeCarriesThePositionAcrossPlatforms() = runBlocking<Unit> {
        val code = InstrumentationRegistry.getArguments().getString("lgCode")
        assumeTrue(!code.isNullOrEmpty())
        val link = String(Base64.decode(checkNotNull(code), Base64.URL_SAFE or Base64.NO_WRAP))
        val pair = checkNotNull(TvLibrarySync.parse(link))
        check(pair.host == "127.0.0.1")
        val selection = TvLibrarySync.Shelf("தமிழ்", listOf(TvLibrarySync.Video("aqz-KE-bpKQ", "Big Buck Bunny", position = 93, total = 596)))
        val result = if (pair.automatic) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val (snapshot, device) = TvLibrarySync.connect(pair, selection)
            try {
                LgAutoSync.save(context, device, "playlist/test", "Original name", "test-user")
                val saved = checkNotNull(LgAutoSync.read(context))
                assertEquals("playlist/test", saved.source)
                assertTrue(saved.matches("test-user"))
                assertTrue(!saved.matches("another-user"))
                kotlinx.coroutines.delay(1000)
                LgAutoSync.paired.value = saved
                val songs = listOf(Song("aqz-KE-bpKQ", "Big Buck Bunny", "Blender", ""))
                val renamed = LocalPlaylist("test", "Updated selection", songs)
                ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                    scenario.onActivity { activity ->
                        activity.setContent { LgSyncWhileOpen("test-user", null, { 0L to 0L }, null, listOf(renamed)) }
                    }
                    withTimeout(8000) { LgAutoSync.resume.first { it?.position == 66 } }
                    assertEquals(66, LgAutoSync.resume.value?.position)
                }
            } finally {
                LgAutoSync.forget(context)
            }
            assertEquals(null, LgAutoSync.read(context))
            snapshot
        } else TvLibrarySync.exchange(pair, selection)
        assertEquals("LG TV", result.name)
        assertTrue(result.videos.single().saved)
        assertEquals(37, result.videos.single().position)
        assertEquals("aqz-KE-bpKQ", result.videos.single().id)
    }
}
