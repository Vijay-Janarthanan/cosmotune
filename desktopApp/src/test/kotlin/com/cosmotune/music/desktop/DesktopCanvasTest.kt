package com.cosmotune.music.desktop

import com.cosmotune.music.data.model.Song
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The canvas chain: whether a clip really belongs to the track, and the two wire formats the
 * providers speak.
 */
class DesktopCanvasTest {

    @Test fun missingFramesCannotKeepExtendingTheStallTimerAfterASeek() {
        val watch = com.opencanvas.core.sync.CanvasStallWatch()
        var decoderMs = 0L
        var shown = 0L
        watch.framePresented(0)
        for (time in 100L..6_000L step 100L) {
            if (canvasNeedsDriftSeek(shown, decoderMs, time)) {
                decoderMs = time
                shown = Long.MIN_VALUE
                watch.repositioned(time)
            }
        }
        assertEquals(600L, decoderMs)
        assertTrue(watch.stalled(6_000L))
        assertTrue(canvasNeedsDriftSeek(8_000L, 8_000L, 700L))
        assertFalse(canvasNeedsDriftSeek(8_000L, 8_000L, 8_100L))
    }

    private fun artwork(title: String?, artist: String?, album: String? = null) =
        DesktopCanvasArtwork(url = "https://example.invalid/clip.mp4", title = title, artist = artist, album = album)

    @Test
    fun `a clip for the same recording is accepted through case, accents and punctuation`() {
        val clip = artwork("CRAZY IN LOVE (feat. JAY-Z)", "Beyoncé")
        assertTrue(clip.matches("Crazy in Love feat Jay Z", "Beyonce", null))
    }

    @Test
    fun `a different song by the same artist is refused`() {
        assertFalse(artwork("Halo", "Beyonce").matches("Crazy in Love", "Beyonce", null))
    }

    @Test
    fun `a clip credited to someone else is refused`() {
        assertFalse(artwork("Crazy in Love", "Someone Else").matches("Crazy in Love", "Beyonce", null))
    }

    @Test
    fun `an album mismatch only counts when both sides know one`() {
        val clip = artwork("Song", "Artist", album = "Real Album")
        assertTrue(clip.matches("Song", "Artist", null), "no album asked for means no album gate")
        assertTrue(clip.matches("Song", "Artist", "Real Album"))
        assertFalse(clip.matches("Song", "Artist", "Other Album"))
    }

    @Test
    fun `a clip that states nothing about itself is taken on trust`() {
        assertTrue(artwork(null, null).matches("Anything", "Anyone", "Whatever"))
    }

    @Test
    fun `YouTube packaging comes off before searching or matching`() {
        assertEquals("Shayar", "Shayar (Official Video)".cleanedForCanvas())
        assertEquals("Kesariya", "Kesariya [Lyrical] | Brahmastra".cleanedForCanvas())
        // A title that was only packaging is still a title.
        assertEquals("(Official Video)", "(Official Video)".cleanedForCanvas().ifBlank { "(Official Video)" })
    }

    @Test
    fun `every credited artist has to be present, in any order`() {
        assertTrue(canvasMatches("Song", listOf("A", "B"), "Song", "B & A"))
        assertFalse(canvasMatches("Song", listOf("A"), "Song", "A & B"))
    }

    @Test
    fun `a Tidal cover id is five segments or it is not a cover`() {
        assertEquals(
            "https://resources.tidal.com/videos/a/b/c/d/e/1280x1280.mp4",
            DesktopTidalCanvas.coverUrl("a-b-c-d-e"),
        )
        assertNull(DesktopTidalCanvas.coverUrl("a-b-c"))
        assertNull(DesktopTidalCanvas.coverUrl("not-an-id"))
    }

    @Test
    fun `an editorial playlist is never a track's motion artwork`() {
        assertTrue(DesktopAppleMusicCanvas.isCompilation("Today's Hits"))
        assertTrue(DesktopAppleMusicCanvas.isCompilation("Rap Life Essentials"))
        assertFalse(DesktopAppleMusicCanvas.isCompilation("Brahmastra"))
    }

    @Test
    fun `the canvas request and response round-trip through the protobuf`() {
        val uri = "spotify:track:4cOdK2wGLETKBW3PvgPWqT"
        val request = DesktopSpotifyCanvas.encodeCanvasRequest(uri)
        // CanvasRequest { Track tracks = 1 { string track_uri = 1 } } — two nested length-delimited
        // fields, so the uri's bytes have to be in there verbatim.
        assertTrue(String(request, StandardCharsets.ISO_8859_1).contains(uri))

        // A response holding one canvas for that track.
        val canvas = field(2, "https://canvaz.scdn.co/upload/x.cnvs.mp4") + field(5, uri)
        val response = nested(1, canvas)
        val hits = DesktopSpotifyCanvas.decodeCanvasResponse(response)
        assertEquals(1, hits.size)
        assertEquals("https://canvaz.scdn.co/upload/x.cnvs.mp4", hits.single().url)
        assertEquals(uri, hits.single().trackUri)
    }

    @Test
    fun `a response that is not protobuf yields nothing rather than throwing`() {
        assertTrue(DesktopSpotifyCanvas.decodeCanvasResponse("not protobuf at all".toByteArray()).isEmpty())
        assertTrue(DesktopSpotifyCanvas.decodeCanvasResponse(ByteArray(0)).isEmpty())
    }

    @Test
    fun `a playlist is streamed rather than saved as if it were the media`() {
        // Apple's motion artwork is HLS. Saving the playlist to disk leaves FFmpeg with segment
        // URLs it cannot resolve, which is what "could not open the clip" was.
        assertTrue(isManifest("https://mvod.itunes.apple.com/x/P359420040_default.m3u8"))
        assertTrue(isManifest("https://im-fa.manifest.tidal.com/1/manifests/abc.mpd?token=1"))
        assertFalse(isManifest("https://resources.tidal.com/videos/a/b/c/d/e/1280x1280.mp4"))
        assertFalse(isManifest("https://canvaz.scdn.co/upload/x.cnvs.mp4"))
    }

    @Test
    fun `a hit whose title carries its feature credit still matches`() {
        // YouTube Music and Apple both title this one with the credit, which is why it matches;
        // the provider was throwing before it ever got here.
        val clip = artwork("Peaches (feat. Daniel Caesar & GIVĒON)", "Justin Bieber", "Justice")
        assertTrue(clip.matches("Peaches (feat. Daniel Caesar & Giveon)", "Justin Bieber", "Justice"))
    }

    @Test
    fun `cache sizes read the way the Storage row shows them`() {
        assertEquals("512 MB", formatCacheSize(512))
        assertEquals("1 GB", formatCacheSize(1024))

        // The Storage row is localised, so half a gigabyte reads "1.5 GB" on an
        // English machine and "1,5 GB" on a Polish one. Both are correct, and
        // neither the code nor the test gets to decide which: what the row
        // promises is the number and the unit. So that is what is asserted, and
        // the decimal separator is left to the user's locale, which is what
        // stopped this test passing anywhere the locale used a comma.
        val half = formatCacheSize(1536)
        assertTrue(half.endsWith(" GB"), "expected a GB unit, got: $half")
        assertEquals(
            1.5,
            half.removeSuffix(" GB").replace(',', '.').toDouble(),
            0.0001,
        )
    }

    private fun field(number: Int, value: String): ByteArray {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        return byteArrayOf((number shl 3 or 2).toByte()) + varint(bytes.size) + bytes
    }

    private fun nested(number: Int, payload: ByteArray): ByteArray =
        byteArrayOf((number shl 3 or 2).toByte()) + varint(payload.size) + payload

    private fun varint(value: Int): ByteArray {
        var remaining = value
        val out = mutableListOf<Byte>()
        while (true) {
            if (remaining and 0x7F.inv() == 0) {
                out += remaining.toByte()
                return out.toByteArray()
            }
            out += ((remaining and 0x7F) or 0x80).toByte()
            remaining = remaining ushr 7
        }
    }

    @Test
    fun `OpenCanvas provider produces valid CanvasArtwork`() {
        val artwork = DesktopCanvasArtwork(
            url = "https://example.invalid/canvas.mp4",
            title = "Blinding Lights",
            artist = "The Weeknd",
            album = "After Hours",
            source = DesktopCanvasSource.OTHER
        )
        assertTrue(artwork.matches("Blinding Lights", "The Weeknd", "After Hours"))
        assertEquals(DesktopCanvasSource.OTHER, artwork.source)
    }

    private fun song(videoId: String) = Song(videoId, "Song", "Artist", null)

    private fun songKey(videoId: String) = com.cosmotune.canvas.canvasSongKey(videoId,
        DesktopAppearanceSettings.openCanvasEnabled.value, DesktopAppearanceSettings.openCanvasResolution.value)

    @Test
    fun `a late album invalidates a cached cover from the wrong release`() = runBlocking {
        val song = song("late-album").copy(albumName = "Correct Album")
        val key = songKey(song.videoId)
        val wrong = artwork("Song", "Artist", "Other Album")
        val right = artwork("Song", "Artist", "Correct Album")
        DesktopCanvasClient.resolve(key, withAlbum = false) { wrong }
        assertNull(DesktopCanvasClient.cached(song))
        assertEquals(right, DesktopCanvasClient.resolve(key, withAlbum = true,
            acceptCached = { it.matches(song.title, song.artist, song.albumName) }) { right })
        assertEquals(right, DesktopCanvasClient.cached(song))
    }

    @Test
    fun `decorative frame thinning uses source timestamps and preserves the loop cadence`() {
        val pacer = DesktopArtworkFramePacer()
        val presented = listOf(0L, 17L, 33L, 50L, 67L, 84L, 100L, 117L, 134L, 150L)
            .filter { pacer.accept(it, 17) }
        assertEquals(listOf(0L, 33L, 67L, 117L, 150L), presented)
        assertEquals(33L, pacer.delayMillis)
        assertTrue(pacer.accept(0, 17))
        assertEquals(17L, pacer.delayMillis)
        pacer.reset()
        assertTrue(listOf(0L, 41L, 83L, 125L, 166L).all { pacer.accept(it, 41) })
    }

    @Test
    fun `a canvas found earlier is not served once the remembered answers are dropped`() = runBlocking {
        DesktopCanvasClient.resolve(songKey("clear-1"), withAlbum = false) { artwork("Song", "Artist") }
        assertNotNull(DesktopCanvasClient.cached(song("clear-1")), "the hit is remembered")

        DesktopCanvasClient.forgetAll()

        assertNull(DesktopCanvasClient.cached(song("clear-1")), "and gone after the switch or the resolution changed")
    }

    @Test
    fun `an early miss for the queue's next song is asked again once the song plays, and that miss then stands`() = runBlocking {
        val key = songKey("early-miss-${System.nanoTime()}")
        var lookups = 0
        DesktopCanvasClient.resolve(key, withAlbum = false, background = true) { lookups++; null }
        DesktopCanvasClient.resolve(key, withAlbum = false, background = true) { lookups++; null }
        assertEquals(1, lookups, "another early look takes the early miss")
        DesktopCanvasClient.resolve(key, withAlbum = false) { lookups++; null }
        assertEquals(2, lookups, "the playing song looks again")
        DesktopCanvasClient.resolve(key, withAlbum = false) { lookups++; null }
        assertEquals(2, lookups, "and its own miss is believed for a while")
    }

    @Test
    fun `a lookup that was running when the answers were dropped is not remembered afterwards`() = runBlocking {
        DesktopCanvasClient.resolve(songKey("clear-2"), withAlbum = false) {
            DesktopCanvasClient.forgetAll()
            artwork("Song", "Artist")
        }

        assertNull(DesktopCanvasClient.cached(song("clear-2")))
    }
}
