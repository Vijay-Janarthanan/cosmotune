package com.cosmotune.video.player.desktop

import com.cosmotune.video.player.PlayerSnapshot
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.VideoScale
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A picture nobody shows (a minimised window, another page over the player) is not a slow computer: the frames mpv hands out then
 * must not count as dropped, or Auto quality steps down and loads the video again every ten seconds.
 */
class HiddenPictureDropsTest {

    private val sample = File("D:/Vijay/Personal/Canvas/docs/superpowers/design/cosmotune/ui/media/canvas-rain.mp4")

    @Test
    fun framesOfAHiddenPictureAreNotDropped() {
        val hidden = dropsOver(3_000, shown = false)
        val shown = dropsOver(3_000, shown = true)
        println("HiddenPictureDropsTest: hidden $hidden dropped, shown $shown dropped")
        assertTrue(hidden <= 5, "a hidden picture dropped $hidden frames in 3 s (a shown one $shown)")
    }

    private fun dropsOver(ms: Long, shown: Boolean): Int {
        val mpv = testMpv()
        assumeTrue("libmpv and the sample are on this machine", mpv != null && sample.isFile)
        val snapshot = MutableStateFlow(PlayerSnapshot.Idle)
        val exchange = FrameExchange()
        val options = MpvPlayer.DEFAULT_OPTIONS + mapOf("ao" to "null", "loop-file" to "inf")
        val player = MpvPlayer(mpv!!, snapshot, MutableStateFlow(emptyList()), options, latestLoad = { 1 }, onVideoSize = exchange::setVideoSize)
        val renderer = MpvRenderer(mpv, player.handle, exchange)
        try {
            assertTrue(renderer.start())
            val screen = Any()
            exchange.request(screen, 320, 180, VideoScale.FIT)
            player.load(1, sample.absolutePath, 0, live = false, remote = false, audioOnly = false, userAgent = null, headerFields = emptyList())
            waitFor { snapshot.value.status == PlayerStatus.READY }
            player.set("pause", "no")
            waitFor { exchange.frames.value > 5 }
            if (!shown) exchange.forget(screen)
            Thread.sleep(300)
            val before = snapshot.value.droppedFrames
            Thread.sleep(ms)
            return snapshot.value.droppedFrames - before
        } finally {
            renderer.close()
            player.close()
        }
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 15_000
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "the player did not get there: timed out" }
            Thread.sleep(20)
        }
    }
}
