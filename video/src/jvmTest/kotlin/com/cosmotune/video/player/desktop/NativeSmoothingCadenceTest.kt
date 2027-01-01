package com.cosmotune.video.player.desktop

import com.cosmotune.video.player.*
import com.cosmotune.video.player.smooth.SmoothingPipeline
import com.cosmotune.video.settings.SmoothMode
import com.cosmotune.video.settings.SmoothnessSettings
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.*

/** Optional wall-clock probe: real mpv decoding and app smoothing, with native raster readbacks.
 * This measures submissions to a raster surface, not a physical display's scanout. */
class NativeSmoothingCadenceTest {
    @Test fun decoded24FpsVideoReportsMeasuredChangingOutputAndFrameTimes() {
        val folder = File("../build/video-playback-review")
        val media = File(folder, "cadence24.mp4")
        val mpv = testMpv()
        assumeTrue("Generated local clip and libmpv required", media.isFile && mpv != null)
        org.jetbrains.skia.impl.Library.staticLoad()
        val snapshots = MutableStateFlow(PlayerSnapshot.Idle)
        val exchange = FrameExchange()
        val pipeline = SmoothingPipeline(displayHz = { 60f })
        exchange.smoothing = pipeline
        pipeline.configure(SmoothnessSettings(mode = SmoothMode.SMOOTH, strength = 100, targetFps = 60))
        val player = MpvPlayer(mpv!!, snapshots, MutableStateFlow(emptyList()),
            MpvPlayer.DEFAULT_OPTIONS + ("ao" to "null"), latestLoad = { 1 }, onVideoSize = exchange::setVideoSize)
        val renderer = MpvRenderer(mpv, player.handle, exchange)
        val surface = Surface.makeRasterN32Premul(640, 360)
        val bitmap = Bitmap().also { it.allocN32Pixels(640, 360) }
        val whole = Rect.makeWH(640f, 360f)
        val clock = ProbeFrameClock()
        try {
            assertTrue(renderer.start())
            exchange.request(Any(), 640, 360, VideoScale.FIT)
            player.load(1, media.absolutePath, 0, false, true, false, null, emptyList())
            val readyDeadline = System.nanoTime() + 15_000_000_000L
            while (snapshots.value.status != PlayerStatus.READY) {
                check(System.nanoTime() < readyDeadline) { "Native player did not become ready" }
                Thread.sleep(10)
            }
            player.set("pause", "no")
            while (exchange.frames.value < 18) {
                check(System.nanoTime() < readyDeadline) { "Native decoder did not produce frames" }
                Thread.sleep(10)
            }
            val wakeTimes = ArrayList<Long>()
            val drawTimes = ArrayList<Long>()
            val frameTimes = ArrayList<Long>()
            val completions = ArrayList<Long>()
            val changes = ArrayList<Long>()
            var previous: Long? = null
            var refused = 0
            var unrendered = 0
            val sourceStart = exchange.frames.value
            val start = System.nanoTime()
            val end = start + 4_000_000_000L
            var slot = 0L
            while (slot < 240L) {
                val scheduled = start + slot * 1_000_000_000L / 60
                clock.await(scheduled)
                val before = System.nanoTime()
                if (before >= end) break
                wakeTimes += before - scheduled
                if (!pipeline.animating(before) || !pipeline.vsync(before, scheduled)) {
                    refused++
                } else if (pipeline.draw(surface.canvas, 640f, 360f, whole, whole, 640, 360, before)) {
                    val drawn = System.nanoTime()
                    drawTimes += drawn - before
                    assertTrue(surface.readPixels(bitmap, 0, 0))
                    var fingerprint = 17L
                    for (y in 20 until 360 step 40) for (x in 10 until 640 step 20) {
                        fingerprint = fingerprint * 31 + bitmap.getColor(x, y)
                    }
                    val completed = System.nanoTime()
                    if (previous != fingerprint) changes += completed
                    previous = fingerprint
                    frameTimes += completed - before
                    completions += completed
                } else {
                    unrendered++
                }
                // Move to the next future deadline. No catch-up submissions after a slow frame.
                slot = maxOf(slot + 1, (System.nanoTime() - start) * 60 / 1_000_000_000L + 1)
            }
            val elapsed = (maxOf(end, System.nanoTime()) - start) / 1e9
            val sourceCount = exchange.frames.value - sourceStart
            val readout = pipeline.readout.value
            fun List<Long>.percentile(fraction: Double): Double = if (isEmpty()) Double.NaN else
                sorted()[((size - 1) * fraction).toInt()] / 1e6
            val gaps = completions.zipWithNext { a, b -> (b - a) / 1e6 }
            val changingGaps = changes.zipWithNext { a, b -> b - a }
            val report = "source_clip_fps=24\nsource_readout=${readout.sourceFps}\n" +
                "clock=${clock.name}\ntarget_fps=60\nexpected_slots=240\nmissed_deadlines=${240 - wakeTimes.size}\n" +
                "clock_rejected=$refused\ndraw_failed=$unrendered\ndecoded_frames=$sourceCount\n" +
                "effective_mode=${readout.mode}\nnotice=${readout.notice}\n" +
                "changing_outputs=${changes.size}\nsubmissions=${completions.size}\n" +
                "rolling_output_fps=${readout.presentedFps}\naverage_submission_fps=${completions.size / elapsed}\n" +
                "changing_output_fps=${changes.size / elapsed}\nchanging_gap_p95_ms=${changingGaps.percentile(.95)}\n" +
                "wake_late_p95_ms=${wakeTimes.percentile(.95)}\ndraw_only_p95_ms=${drawTimes.percentile(.95)}\n" +
                "readback_probe_p95_ms=${frameTimes.zip(drawTimes) { total, draw -> total - draw }.percentile(.95)}\n" +
                "draw_and_readback_p50_ms=${frameTimes.percentile(.5)}\ndraw_and_readback_p95_ms=${frameTimes.percentile(.95)}\n" +
                "submission_gaps_over_25ms=${gaps.count { it > 25 }}\nmax_submission_gap_ms=${gaps.maxOrNull()}\n" +
                "decoder_dropped_frames=${snapshots.value.droppedFrames}\n" +
                "scope=Native decoder plus app smoothing and raster readback; no window/display scanout claim\n"
            File(folder, "native-smoothing-report.txt").writeText(report)
            println(report)
            // A plain 24 fps delivery easily passed the old '24 changes in four seconds' check.
            assertTrue(changes.size / elapsed >= 54.0, "Fewer than 90% of target refreshes changed picture: $report")
            assertTrue(changingGaps.count { it > 25_000_000L } <= changingGaps.size / 10, "Too many visible stalls: $report")
            assertTrue(changingGaps.none { it > 100_000_000L }, "Visible freeze: $report")
        } finally {
            clock.close()
            renderer.close(); player.close(); exchange.smoothing = null
            pipeline.close(); bitmap.close(); surface.close()
        }
    }
}
