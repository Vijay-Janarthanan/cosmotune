package com.cosmotune.music

import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.cosmotune.remote.TvLibrarySync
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
        val result = TvLibrarySync.exchange(pair, selection)
        assertEquals("LG TV", result.name)
        assertTrue(result.videos.single().saved)
        assertEquals(37, result.videos.single().position)
        assertEquals("aqz-KE-bpKQ", result.videos.single().id)
    }
}
