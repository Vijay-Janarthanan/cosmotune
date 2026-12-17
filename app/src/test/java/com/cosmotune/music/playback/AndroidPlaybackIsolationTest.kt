package com.cosmotune.music.playback

import android.media.AudioFormat
import com.cosmotune.music.data.settings.OutputPcmMode
import com.cosmotune.music.playback.audio.bluetooth.BluetoothTelemetry
import com.cosmotune.music.playback.smart.AnalysisMemory
import org.junit.Assert.*
import org.junit.Test

class AndroidPlaybackIsolationTest {
    @Test fun profileChangeRetiresEveryAutoSearchAndRejectsLateResults() {
        var epoch = 4L
        val before = AutoLibrary(epoch, true) { epoch }
        before.storeSearchResults("personal", emptyList(), emptyList(), 5)
        assertTrue(before.searchResults.containsKey("personal"))
        epoch++
        val after = AutoLibrary(epoch, false) { epoch }
        before.storeSearchResults("late", emptyList(), emptyList(), 5)
        assertFalse(before.isCurrent())
        assertFalse(before.searchResults.containsKey("late"))
        assertTrue(after.isCurrent())
        assertTrue(after.searchResults.isEmpty())
        assertTrue(after.searchBrowseResults.isEmpty())
        assertTrue(after.songCache.isEmpty())
    }

    @Test fun restoreCannotOverwriteFreshAnalysisAndOldestIsRetired() {
        val retired = mutableListOf<String>()
        val cache = AnalysisMemory<String>(2) { retired.add(it) }
        cache["one"] = "fresh"
        cache["two"] = "less recent"
        cache.putIfAbsent("one", "stale")
        assertEquals("fresh", cache["one"])
        cache["three"] = "newest"
        assertNull(cache["two"])
        assertEquals(listOf("two"), retired)
        cache.putIfAbsent("two", "restored")
        assertEquals("restored", cache["two"])
        assertEquals(listOf("two", "one"), retired)
    }

    @Test fun onlyConfirmedAacWithSelectableLdacGetsAnUpgradeSuggestion() {
        val active = BluetoothTelemetry(isConnected = true, codecName = "AAC", isAuthoritative = true, ldacSelectable = true)
        assertTrue(active.suggestLdac)
        assertFalse(active.copy(codecName = "LDAC").suggestLdac)
        assertFalse(active.copy(ldacSelectable = false).suggestLdac)
        assertFalse(active.copy(isConnected = false).suggestLdac)
        assertFalse(active.copy(isAuthoritative = false).suggestLdac)
    }

    @Test fun onlyMeasuredDepthReductionsAreShownAndIncludeTheReason() {
        val measured = AudioOutputStatus.Snapshot(
            actualEncoding = AudioFormat.ENCODING_PCM_16BIT,
            requestedPcmMode = OutputPcmMode.PCM_16,
        )
        assertTrue(depthReduction(measured, 24)!!.contains("selected"))
        assertTrue(depthReduction(measured.copy(requestedPcmMode = OutputPcmMode.FLOAT_32), 24)!!.contains("requested"))
        assertNull(depthReduction(measured, 16))
        assertNull(depthReduction(measured, null))
        assertNull(depthReduction(measured.copy(actualEncoding = null), 24))
        assertNull(depthReduction(measured.copy(actualEncoding = AudioFormat.ENCODING_PCM_FLOAT), 24))
    }

    @Test fun sourceRollbackKeepsNewSeekAndAccountsForEncoderDelay() {
        assertEquals(48_000L, UpgradeRecovery.position(15_000, 48_060, 60, 160_000, false))
        assertEquals(0L, UpgradeRecovery.position(15_000, 0, 60, 160_000, false))
        assertEquals(159_999L, UpgradeRecovery.position(15_000, 181_000, 0, 160_000, false))
        assertEquals(15_000L, UpgradeRecovery.position(15_000, 5_000, 60, 160_000, true))
    }
}
