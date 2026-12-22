package com.cosmotune.music.ui.tv

import androidx.compose.ui.input.key.Key
import com.cosmotune.music.ui.tv.player.tvRetryStream
import com.cosmotune.music.ui.tv.player.tvAudioName
import com.cosmotune.music.ui.tv.player.tvSourceLine
import com.cosmotune.music.ui.tv.player.tvWatchStageKey
import com.cosmotune.ui.watch.WatchRoute
import com.cosmotune.watch.WATCH_SKIP_MS
import com.cosmotune.watch.WatchPlayerState
import com.cosmotune.watch.model.AudioTrack
import com.cosmotune.watch.model.ExternalIds
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamProtocol
import com.cosmotune.watch.model.StreamSource
import com.cosmotune.watch.model.Subtitle
import com.cosmotune.watch.model.WatchKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvWatchPlayerTest {
    private val stream = Stream(
        StreamSource("library", "Library", ""), "Release", url = "https://example.test/media",
        protocol = StreamProtocol.PROGRESSIVE,
    )

    @Test
    fun retryCannotReuseAnOlderEpisodesStreamAfterAutoplay() {
        fun episode(n: Int) = PlayTarget.EpisodeOf(WatchKey.tmdbEpisode(9, 1, n), ExternalIds(9), "Series", 1, n)
        val route = WatchRoute.Play(episode(1), stream = stream)
        assertEquals(stream, WatchPlayerState(target = episode(1)).tvRetryStream(route))
        val advanced = WatchPlayerState(target = episode(2))
        assertNull(advanced.tvRetryStream(route))
        val second = stream.copy(url = "https://example.test/second")
        assertEquals(second, advanced.copy(stream = second).tvRetryStream(route))
    }

    @Test
    fun playbackMetadataUsesActiveTracksAndNeverInfersMissingFields() {
        val state = WatchPlayerState(stream = stream)
        assertEquals("Library · Quality unknown · Audio unknown", state.tvSourceLine())
        val selected = state.copy(
            stream = stream.copy(height = 2160, hdr = "HDR10", audioLanguages = listOf("ta", "hi")),
            audioTracks = listOf(AudioTrack("1", label = "Hindi"), AudioTrack("2", label = "Tamil 5.1", selected = true)),
            subtitles = listOf(Subtitle("3", language = "en", label = "English")),
        )
        assertEquals("Library · 4K UHD · HDR10 · Tamil 5.1", selected.tvSourceLine())
        assertEquals("Library · 4K UHD · HDR10 · Tamil 5.1 · CC English", selected.copy(selectedSubtitleId = "3").tvSourceLine())
        assertNull(WatchPlayerState().tvSourceLine())
    }

    @Test
    fun sourceLineReportsTheSelectedLanguageAndCodecWithoutRepeatingTrackLabels() {
        val selected = AudioTrack("2", language = "ta", label = "Commentary", codec = "AAC", selected = true)
        val state = WatchPlayerState(
            stream = stream.copy(height = 2160, videoCodec = "hevc", audioLanguages = listOf("hi", "ta")),
            audioTracks = listOf(AudioTrack("1", label = "Hindi", codec = "AC3"), selected),
        )
        assertEquals("Library · 4K UHD · HEVC · Tamil · Commentary · AAC", state.tvSourceLine())
        assertEquals("Tamil 5.1", selected.copy(label = "Tamil 5.1").tvAudioName())
        assertEquals("Tamil", selected.copy(label = "").tvAudioName())
        assertEquals("Audio unknown", selected.copy(label = "", language = "und").tvAudioName())
        assertEquals("Library · 4K UHD · HEVC · Tamil AAC",
            state.copy(audioTracks = listOf(selected.copy(label = "Tamil AAC"))).tvSourceLine())
    }

    @Test
    fun remoteSeeksFilmsAndOpensLiveControlsWithoutSeeking() {
        var toggles = 0
        var controls = 0
        val jumps = mutableListOf<Long>()
        fun press(key: Key, live: Boolean = false) = tvWatchStageKey(
            key, live, onPlayPause = { toggles++ }, onSeek = { jumps += it }, onCard = { controls++ },
        )
        assertTrue(press(Key.DirectionCenter))
        assertTrue(press(Key.DirectionLeft))
        assertTrue(press(Key.DirectionRight))
        assertTrue(press(Key.DirectionUp))
        assertFalse(press(Key.Back))
        assertTrue(press(Key.DirectionLeft, live = true))
        assertTrue(press(Key.DirectionRight, live = true))
        assertTrue(press(Key.DirectionCenter, live = true))
        assertEquals(listOf(-WATCH_SKIP_MS, WATCH_SKIP_MS), jumps)
        assertEquals(1, toggles)
        assertEquals(4, controls)
    }
}
