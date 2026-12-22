package com.cosmotune.desktop

import com.cosmotune.music.data.DebugLog
import com.cosmotune.music.data.canvas.CanvasVideoPicks
import com.cosmotune.music.data.canvas.OpenCanvasProvider
import com.cosmotune.music.data.canvas.refreshCanvasVideo
import com.cosmotune.music.desktop.DesktopCanvasCache
import com.cosmotune.music.desktop.DesktopCanvasDecoder
import com.opencanvas.core.OpenCanvas
import com.opencanvas.core.models.OpenCanvasResolution
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Optional real-delivery check. A saved timing map and a URL alone do not establish playback. */
class SelectedMusicVideoLiveTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun manualSelection() = verify("Pesamale", "Siri Xander, Arra Aria Khayal", "jifBuWCqGJ8", 178L, "ptwUYrguUI8")

    @Test fun dekhoNa() = verify("Dekho Na", "Alka Yagnik, Udit Narayan", "spmrzwUtG8U", 347L, "aYm91X8ZTGw")

    @Test fun automaticSelection() = verify("Rathinamo", "Saurav Srisan", "O-Av6mKnYBY", 189L, null)

    @Test fun explicitPublisherVideo() = verify("Rathinamo", "Saurav Srisan", "O-Av6mKnYBY", 189L, "Wjew3Rc1PYI", lookupFirst = true)

    private fun verify(title: String, artist: String, trackId: String, seconds: Long, pick: String?, lookupFirst: Boolean = false) = runBlocking<Unit> {
        assumeTrue(System.getenv("COSMOTUNE_SONG_VIDEO_LIVE") == "true")
        val maps = temporary.newFolder()
        val mapName = "${trackId}_$pick.json"
        if (pick != null) System.getenv("COSMOTUNE_TEST_MAPS")?.let { dir ->
            File(dir, mapName).takeIf { it.isFile }?.copyTo(File(maps, mapName))
        }
        val previous = DebugLog.sink
        DebugLog.sink = DebugLog.Sink { _, tag, line, _ ->
            if (tag == "OpenCanvas" && "http" !in line) println("CANVAS $title ${line.take(180)}")
        }
        try {
            OpenCanvasProvider.configure(maps)
            if (lookupFirst) {
                val auto = OpenCanvasProvider.search(title, artist, null, trackId, "1080p", seconds)
                val result = OpenCanvasProvider.status.value[OpenCanvasProvider.lookupKey(title, artist)]
                val preview = OpenCanvasProvider.unconfirmedChoice(trackId)
                println("DELIVERY $title before selection=$result preview=${preview?.videoId}")
                if (auto == null && result == OpenCanvasProvider.Lookup.ALIGNMENT_UNCONFIRMED) {
                    assertEquals(pick, preview?.videoId)
                }
            }
            CanvasVideoPicks.set(title, artist, pick)
            val clip = OpenCanvasProvider.search(title, artist, null, trackId, "1080p", seconds)
            val result = OpenCanvasProvider.status.value[OpenCanvasProvider.lookupKey(title, artist)]
            println("DELIVERY $title lookup=$result video=${clip?.videoId}")
            assertNotNull(clip, "No video stream for $title ($result)")
            if (pick != null) assertEquals(pick, clip.videoId)
            else assertEquals(OpenCanvasProvider.Lookup.MATCHED, result)
            var source = DesktopCanvasCache.progressiveSource(clip.url, clip.headers)
            val decoder = DesktopCanvasDecoder()
            try {
                var opened = decoder.open(source)
                if (opened.isFailure) {
                    println("DELIVERY $title first open failed (${source.lastFailure?.javaClass?.simpleName ?: opened.exceptionOrNull()?.javaClass?.simpleName})")
                    source.close()
                    val retry = assertNotNull(refreshCanvasVideo(clip, clip.url), "No fresh rendition for $title")
                    source = DesktopCanvasCache.progressiveSource(retry.url, retry.headers)
                    opened = decoder.open(source)
                }
                assertTrue(opened.isSuccess, "Unable to open $title after recovery")
                val pixels = ByteArray(decoder.width * decoder.height * 4)
                assertTrue(decoder.nextFrame(pixels, loop = false))
                val target = 19_000L + assertNotNull(clip.syncMap).offsetNear(19_000L)
                if (!decoder.seekToMs(target) || !decoder.nextFrame(pixels, loop = false)) {
                    val failure = source.lastFailure?.message.orEmpty()
                    val code = Regex("HTTP [0-9]{3}").find(failure)?.value
                    println("DELIVERY $title seek failed ${code ?: source.lastFailure?.javaClass?.simpleName}, reopening")
                    decoder.close()
                    source.close()
                    val fresh = assertNotNull(OpenCanvas.freshVideoStream(assertNotNull(clip.videoId), OpenCanvasResolution.FULL_HD_1080P))
                    source = DesktopCanvasCache.progressiveSource(fresh.url, fresh.headers)
                    assertTrue(decoder.open(source).isSuccess)
                    assertTrue(decoder.seekToMs(target))
                    assertTrue(decoder.nextFrame(ByteArray(decoder.width * decoder.height * 4), loop = false))
                }
                assertTrue(kotlin.math.abs(decoder.lastPtsMs - target) <= 500, "Frame time ${decoder.lastPtsMs}, expected $target")
                println("DELIVERY $title decoded ${decoder.width}x${decoder.height} at ${decoder.lastPtsMs}ms")
            } finally {
                decoder.close()
                source.close()
            }
        } finally {
            CanvasVideoPicks.set(title, artist, null)
            OpenCanvasProvider.configure(null)
            DebugLog.sink = previous
        }
    }
}
