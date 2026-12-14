package com.cosmotune.music.desktop

import com.cosmotune.video.host.DesktopVideoNow
import com.cosmotune.video.host.DesktopVideoTray
import com.cosmotune.watch.WatchPlayerState
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** What the system's media controls are told while Video or Watch is on. */
class DesktopVideoNowTest {
    private fun video(at: Long, playing: Boolean = true, id: String = "a", speed: Float = 1f) =
        DesktopVideoNow(id, "Title", "Channel", "https://example.com/a.jpg", playing, at, 600_000, speed)

    private fun jumps(from: DesktopVideoNow, to: DesktopVideoNow) = DesktopVideoTray.counted(from, to, 1_000).jumps

    @Test fun theControlsStayWithWhatPlayedLast() {
        val music = DesktopVideoTray.playedLast(before = false, musicPlaying = true, videoPlaying = false)
        assertEquals(true, DesktopVideoTray.playedLast(music, musicPlaying = false, videoPlaying = false), "the song was paused over a paused video")
        val video = DesktopVideoTray.playedLast(music, musicPlaying = false, videoPlaying = true)
        assertEquals(false, video, "a video plays")
        assertEquals(false, DesktopVideoTray.playedLast(video, musicPlaying = false, videoPlaying = false), "and is paused")
    }

    @Test fun onlyASeekCountsAsAJump() {
        assertEquals(0, jumps(video(10_000), video(11_000)), "playing on")
        assertEquals(0, jumps(video(10_000, speed = 2f), video(12_000, speed = 2f)), "playing on at double speed")
        assertEquals(0, jumps(video(10_000), video(10_300, playing = false)), "paused part-way through the second")
        assertEquals(0, jumps(video(10_000, playing = false), video(10_800)), "started again")
        assertEquals(1, jumps(video(10_000), video(90_000)), "forward")
        assertEquals(1, jumps(video(90_000), video(10_000)), "back")
        assertEquals(1, jumps(video(10_000, playing = false), video(40_000, playing = false)), "moved while paused")
        assertEquals(0, jumps(video(90_000), video(0, id = "b")), "the next video is not a seek in this one")
    }

    @Test fun aVideoIsShownWithItsChannelAndPictureUnderAnIdNoSongHas() {
        val shown = video(10_000).asPlayback()
        assertEquals("video:a", shown.song?.videoId)
        assertEquals(listOf("Title", "Channel", "https://example.com/a.jpg"), shown.song?.run { listOf(title, artist, thumbnailUrl) })
        assertEquals(10_000, shown.positionMs)
        assertEquals(600_000, shown.durationMs)
    }

    @Test fun watchShowsTheEpisodeAndALiveChannelHasNoLength() {
        val show = TitleSummary(WatchKey("show"), TitleType.SERIES, "A show", posterUrl = "https://example.com/p.jpg")
        val episode = DesktopVideoTray.watchNow(WatchPlayerState(summary = show, subtitleLine = "S2 E4, Low Water"), true, 5_000, 60_000, 1f)
        assertEquals("S2 E4, Low Water", episode?.channel)
        assertEquals("https://example.com/p.jpg", episode?.thumbnailUrl)
        assertEquals(60_000, episode?.durationMs)
        val live = DesktopVideoTray.watchNow(WatchPlayerState(summary = show, isLive = true), true, 5_000, 60_000, 1f)
        assertEquals(0, live?.durationMs)
        assertNull(DesktopVideoTray.watchNow(WatchPlayerState(), true, 0, 0, 1f), "nothing to name yet")
    }
}
