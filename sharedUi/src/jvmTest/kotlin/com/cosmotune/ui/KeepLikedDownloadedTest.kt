package com.cosmotune.ui

import com.cosmotune.music.data.model.LikeStatus
import com.cosmotune.music.data.model.Song
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.settings.KeyValueStore
import com.cosmotune.settings.PlaylistDownloadSchedule
import com.cosmotune.ui.pages.KeepDownloaded
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Liked songs kept downloaded (upstream 1.10): with Liked Music's "Keep downloaded" switch on, a new like brings a quick pass over
 * its newest page instead of waiting for the daily one. The switch stays the listener's (off until turned on), as every playlist's.
 */
class KeepLikedDownloadedTest {
    private class MapStore : KeyValueStore {
        private val map = HashMap<String, Any>()
        override fun getBoolean(key: String, default: Boolean) = map[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
        override fun getString(key: String, default: String) = map[key] as? String ?: default
        override fun putString(key: String, value: String) { map[key] = value }
    }

    private fun song(id: String) = Song(id, "Title $id", "Artist", null)

    @Test fun scheduleAndAacChoiceSurviveRestartWithoutOptingInAnyPlaylist() {
        val store = MapStore()
        val settings = CosmoLookSettings(store)
        assertEquals(PlaylistDownloadSchedule.DAILY, settings.playlistDownloadSchedule.value)
        assertFalse(settings.requireM4aDownload())
        assertTrue(settings.requireM4aDownload(export = true))
        assertFalse(settings.aacDownloads.value, "the export requirement does not overwrite the private setting")
        settings.setAacDownloads(true)
        settings.setPlaylistDownloadSchedule(PlaylistDownloadSchedule.TWELVE_HOURS)
        val reopened = CosmoLookSettings(store)
        assertTrue(reopened.requireM4aDownload())
        assertEquals(PlaylistDownloadSchedule.TWELVE_HOURS, reopened.playlistDownloadSchedule.value)
        assertTrue(reopened.keepDownloaded.value.isEmpty())
        assertEquals(0, reopened.smartDownloads.value)
        reopened.setAacDownloads(false)
        assertFalse(CosmoLookSettings(store).requireM4aDownload())
    }

    @Test fun dueChecksUseElapsedWallTimeAcrossRestartAndClockCorrections() {
        val store = MapStore()
        CosmoLookSettings(store).apply {
            setKeepDownloaded("VLmine", true)
            setPlaylistDownloadSchedule(PlaylistDownloadSchedule.SIX_HOURS)
            setKeepDownloadedCheckedMs(1_000L)
        }
        val reopened = CosmoLookSettings(store)
        val schedule = reopened.playlistDownloadSchedule.value
        val last = reopened.keepDownloadedCheckedMs()
        assertEquals(21_600_000L, KeepDownloaded.remainingMs(last, 1_000L, schedule))
        assertEquals(1L, KeepDownloaded.remainingMs(last, 21_600_999L, schedule))
        assertTrue(KeepDownloaded.due(last, 21_601_000L, schedule))
        assertTrue(KeepDownloaded.due(last, 999L, schedule))
        assertFalse(KeepDownloaded.due(last, 21_601_000L, PlaylistDownloadSchedule.WEEKLY))
        assertFalse(KeepDownloaded.due(0L, 21_601_000L, PlaylistDownloadSchedule.PAUSED))
        assertEquals(setOf("VLmine"), KeepDownloaded.scheduled(reopened.keepDownloaded.value + "local:downloads"))
    }

    @Test fun pausingOrOptingOutDuringAReadPreventsTheHandoverAndKeepsSavedSongs() = runBlocking {
        val look = CosmoLookSettings(MapStore())
        look.setKeepDownloaded("VLmine", true)
        look.addKeptSongs("VLmine", listOf("saved"))
        look.setKeepDownloadedCheckedMs(123L)
        val pause = PlaylistDownloadSchedule.PAUSED
        val handover: suspend (String, List<Song>) -> Unit = { _, _ -> error("An opted-out playlist was downloaded") }
        KeepDownloaded.run(look, { look.setPlaylistDownloadSchedule(pause); listOf(song("new")) }, { false }, handover)
        assertEquals(123L, look.keepDownloadedCheckedMs())
        assertEquals(setOf("saved"), look.keptSongs("VLmine"))
        assertTrue("VLmine" in look.keepDownloaded.value)
        var reads = 0
        KeepDownloaded.run(look, { reads++; emptyList() }, { false }, handover)
        assertEquals(0, reads)
        look.setPlaylistDownloadSchedule(PlaylistDownloadSchedule.DAILY)
        assertEquals(0L, look.keepDownloadedCheckedMs(), "resuming permits catch-up")
        KeepDownloaded.run(look, { look.setKeepDownloaded(it, false); listOf(song("new")) }, { false }, handover)
        assertEquals(setOf("saved"), look.keptSongs("VLmine"))
    }

    @Test fun aFailedReadDoesNotHideTheNextCheckOrBlockAnotherPlaylist() = runBlocking {
        val look = CosmoLookSettings(MapStore())
        look.setKeepDownloaded("VLa", true)
        look.setKeepDownloaded("VLb", true)
        val count = KeepDownloaded.run(look, { if (it == "VLa") error("network") else listOf(song("b")) },
            { false }, { _, _ -> }, nowMs = 100L)
        assertEquals(1, count)
        assertEquals(0L, look.keepDownloadedCheckedMs())
        assertEquals(setOf("b"), look.keptSongs("VLb"))
    }

    @Test fun aNewLikeAsksForAPassOnlyWhileLikedMusicIsKept() {
        val before = mapOf("a" to LikeStatus.LIKE, "b" to LikeStatus.INDIFFERENT)
        val now = before + ("b" to LikeStatus.LIKE)
        assertTrue(KeepDownloaded.likedPassWanted(before, now, kept = setOf(KeepDownloaded.LIKED_MUSIC)))
        assertFalse(KeepDownloaded.likedPassWanted(before, now, kept = setOf("VLother")), "the switch is off: nothing is fetched")
        assertFalse(KeepDownloaded.likedPassWanted(before, now, kept = emptySet()))
    }

    @Test fun anUnlikeADislikeOrALikeAlreadyKnownAsksForNothing() {
        val kept = setOf(KeepDownloaded.LIKED_MUSIC)
        val liked = mapOf("a" to LikeStatus.LIKE)
        assertFalse(KeepDownloaded.likedPassWanted(liked, liked, kept))
        assertFalse(KeepDownloaded.likedPassWanted(liked, mapOf("a" to LikeStatus.INDIFFERENT), kept), "an unlike keeps the file and fetches nothing")
        assertFalse(KeepDownloaded.likedPassWanted(emptyMap(), mapOf("c" to LikeStatus.DISLIKE), kept))
    }

    @Test fun theQuickPassHandsOverTheNewLikeButLeavesTheDailyGateAlone() = runBlocking {
        val look = CosmoLookSettings(MapStore())
        look.setKeepDownloaded(KeepDownloaded.LIKED_MUSIC, true)
        look.setKeepDownloadedCheckedMs(500)
        val handed = mutableListOf<String>()
        val count = KeepDownloaded.run(
            look, { listOf(song("new"), song("old")) }, onDevice = { it == "old" }, download = { _, list -> handed += list.map { it.videoId } },
            playlists = listOf(KeepDownloaded.LIKED_MUSIC), nowMs = 9_000, stamp = false,
        )
        assertEquals(1, count)
        assertEquals(listOf("new"), handed)
        assertEquals(500, look.keepDownloadedCheckedMs(), "a quick pass reads one page, so the whole daily pass is still due")
    }
}
