package com.cosmotune.video.ui

import com.cosmotune.ui.modes.ModeLinks
import com.cosmotune.ui.modes.SongVideoSession
import com.cosmotune.ui.modes.SongVideoTransport
import com.cosmotune.ui.modes.musicVideoLink
import com.cosmotune.ui.modes.musicVideoMomentMs
import com.cosmotune.music.data.canvas.CanvasArtwork
import com.opencanvas.core.sync.SyncMap
import com.opencanvas.core.sync.SyncSegment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * The link between Music and Video (plan task Y-26, spec section 9): "Watch the music video" in Music's Now Playing, "Play as a song"
 * on the desktop, the music video's id carried from OpenCanvas to the player, and the seam (Music never names Video). The decision
 * and the moment are run; what needs a window is pinned by reading the source.
 */
class MusicLinkContractTest {

    /** A recorder of what the hosts are asked. */
    private class Recorder : ModeLinks {
        var session: SongVideoSession? = null
        override fun watchSongVideo(session: SongVideoSession, title: String, artist: String) {
            this.session = session
            super.watchSongVideo(session, title, artist)
        }
        val asked = ArrayList<List<Any?>>()
        override fun watchMusicVideo(videoId: String, title: String, artist: String, atVideoMs: Long?) {
            asked += listOf(videoId, title, artist, atVideoMs)
        }
    }

    private val synced = CanvasArtwork(
        url = "https://example.invalid/clip.mp4",
        syncMap = SyncMap.constant(2_000L),
        videoDurationMs = 200_000L,
        videoId = "dQw4w9WgXcQ",
    )

    // ---- The decision: the tool exists only behind the three conditions --------------------------------------------------------

    @Test fun theToolNeedsTheLinksTheMusicVideosIdAndItsMap() {
        val links = Recorder()
        assertNull(musicVideoLink(null, synced, "Song", "Artist") { 0L }, "no links: Video is not available (or the look is off)")
        assertNull(musicVideoLink(links, null, "Song", "Artist") { 0L }, "no canvas")
        assertNull(musicVideoLink(links, synced.copy(videoId = null), "Song", "Artist") { 0L }, "a clip with no music video id (every source but OpenCanvas)")
        assertNull(musicVideoLink(links, synced.copy(syncMap = null), "Song", "Artist") { 0L }, "a looping clip, not a video that follows the song")
        assertNotNull(musicVideoLink(links, synced, "Song", "Artist") { 0L }, "all three: the tool is drawn")
        assertEquals(emptyList(), links.asked, "deciding asks nothing of the host")
    }

    @Test fun theToolAsksForTheVideoAtTheSongsMomentReadWhenItIsPressed() {
        val links = Recorder()
        var songMs = 1_000L
        val action = assertNotNull(musicVideoLink(links, synced, "Song", "Artist") { songMs })
        songMs = 61_000L
        action()
        assertEquals(listOf(listOf<Any?>("dQw4w9WgXcQ", "Song", "Artist", 63_000L)), links.asked, "the position when pressed, plus the offset")
        songMs = 199_000L
        action()
        assertEquals(listOf<Any?>("dQw4w9WgXcQ", "Song", "Artist", null), links.asked.last(), "past the video's end: no moment, the video opens as it was left")
    }

    @Test fun adjustedRoundTripPreservesRecordingAndStopsTheVideoBeforeMusic() {
        for (timing in listOf(-300L, 300L)) {
            val actions = mutableListOf<String>()
            val links = Recorder()
            var id = "original"
            val transport = SongVideoTransport({ id }, { actions.add("pause") }, { ms, play -> actions.add("$id $ms $play") })
            val map = SyncMap(listOf(SyncSegment(0, 30_000, 4_000), SyncSegment(40_000, 80_000, 9_000, rate = 1.25)))
            assertNotNull(musicVideoLink(links, synced.copy(syncMap = map), "Song", "Artist", id, timing, true, transport) { 20_000 })()
            val session = assertNotNull(links.session)
            assertEquals(24_000L + timing, session.startMs)
            assertEquals(50_000L, session.mappedSongMs(61_500L + timing))
            assertNull(session.mappedSongMs(1_000L))
            assertNull(session.mappedSongMs(40_000L))
            session.restore(transport, 61_500L + timing) { actions.add("stop video") }
            assertEquals(listOf("pause", "stop video", "original 50000 true"), actions)
            session.restore(transport, null) { actions.add("unavailable") }
            assertEquals("original 20000 true", actions.last())
            id = "other"
            assertEquals(false, session.restore(transport, 12_000L) { error("queue changed") })
        }
    }

    @Test fun theMomentIsThePolicysTargetAndNullOutsideTheVideo() {
        assertEquals(12_000L, musicVideoMomentMs(SyncMap.constant(2_000L), 200_000L, 10_000L))
        assertNull(musicVideoMomentMs(SyncMap.constant(-5_000L), 200_000L, 1_000L), "before the video's start")
        assertEquals(0L, musicVideoMomentMs(SyncMap.constant(-5_000L), 200_000L, 5_000L), "its first frame")
        assertNull(musicVideoMomentMs(SyncMap.constant(2_000L), 200_000L, 198_000L), "at its end")
        assertEquals(199_999L, musicVideoMomentMs(SyncMap.constant(2_000L), 200_000L, 197_999L), "its last moment")
        assertEquals(1_002_000L, musicVideoMomentMs(SyncMap.constant(2_000L), 0L, 1_000_000L), "an unknown length bounds only the start")
        assertNull(musicVideoMomentMs(SyncMap(emptyList()), 200_000L, 10_000L), "a map with no segment has no moment")
        // An edit of the song: the offset of the segment in force, and of the nearest one where the song has no picture.
        val edit = SyncMap(listOf(SyncSegment(0L, 30_000L, 4_000L), SyncSegment(40_000L, 180_000L, 9_000L)))
        assertEquals(24_000L, musicVideoMomentMs(edit, 200_000L, 20_000L))
        assertEquals(59_000L, musicVideoMomentMs(edit, 200_000L, 50_000L))
        assertEquals(36_000L, musicVideoMomentMs(edit, 200_000L, 32_000L), "in the gap, nearer the first segment")
        assertEquals(47_000L, musicVideoMomentMs(edit, 200_000L, 38_000L), "in the gap, nearer the second")
    }

}
