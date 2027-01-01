package com.cosmotune.video.player.smooth

import com.cosmotune.video.player.desktop.FrameBuffer
import com.cosmotune.video.settings.SmoothMode
import com.cosmotune.video.settings.SmoothnessSettings
import com.sun.jna.Pointer
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The screen draws the pipeline's snapshots while the render thread closes them (the ring reuses a snapshot, a new size rebuilds the
 * whole pool, smoothing stops, the engine closes the pipeline). Drawing with an image that was closed meanwhile is not an exception
 * but a native crash of the whole process, so each of these runs a drawing thread against the thread that closes, many times over:
 * the test passing means the process lived and nothing was thrown.
 */
class SmoothingPipelineRaceTest {
    private val interval = 41_708_333L // 23.976 fps

    @Test fun motionDropsToBlendOnlyAfterRepeatedDrawCostJumps() {
        val cadence = MotionDrawCadence()
        val period = 16_666_667L
        var at = 0L
        fun draw(ms: Long) {
            cadence.record(at, ms * 1_000_000, period)
            at += period
        }
        repeat(40) { draw(12) } // consistently expensive, still paced
        repeat(2) { draw(1); draw(12) }
        assertTrue(!cadence.useBlend)
        repeat(24) { draw(12) } // old spikes have aged out
        repeat(2) { draw(1); draw(12) }
        assertTrue(!cadence.useBlend)
        at += period * 100 // pause
        repeat(2) { draw(1); draw(12) }
        assertTrue(!cadence.useBlend)
        draw(1)
        draw(12)
        assertTrue(cadence.useBlend)
        cadence.reset()
        repeat(32) { draw(1); draw(7) }
        assertTrue(!cadence.useBlend)
    }

    private fun frames(width: Int, height: Int, count: Int): List<FrameBuffer> = List(count) { k ->
        FrameBuffer(width, height).also { Pointer(it.address).setMemory(0L, (it.stride * it.height).toLong(), (40 + 20 * k).toByte()) }
    }

    /**
     * Draws as fast as it can until [stop], into a surface of its own; counts the draws that showed something. With a [clock] it draws at the
     * time of the newest frame fed, so a slow runner that gets few turns still draws inside the frames' time range; without one it counts up.
     */
    private class Drawer(
        val pipeline: SmoothingPipeline,
        val stop: AtomicBoolean,
        val failure: AtomicReference<Throwable?>,
        val clock: AtomicLong? = null,
    ) : Thread("test-draw") {
        val drawn = AtomicInteger()

        override fun run() {
            org.jetbrains.skia.impl.Library.staticLoad()
            val surface = Surface.makeRasterN32Premul(320, 180)
            try {
                val whole = Rect.makeWH(320f, 180f)
                var now = 10_000_000_000L
                while (!stop.get()) {
                    now = if (clock != null) clock.get() + 20_000_000L else now + 7_000_000L
                    // The size the plain frame would be placed for does not matter to the race; the pipeline places by [src] and [dst].
                    if (pipeline.draw(surface.canvas, 320f, 180f, whole, whole, 320, 180, now)) drawn.incrementAndGet()
                }
            } catch (e: Throwable) {
                failure.set(e)
            } finally {
                surface.close()
            }
        }
    }

    @org.junit.Test(timeout = 30_000)
    fun drawingWhileTheRingReusesSnapshotsAndTheSizeChangesRebuildsThePoolIsSafe() {
        val pipeline = SmoothingPipeline(displayHz = { 60f })
        pipeline.configure(SmoothnessSettings(mode = SmoothMode.BLEND))
        val stop = AtomicBoolean()
        val failure = AtomicReference<Throwable?>()
        val clock = AtomicLong(10_000_000_000L)
        val drawer = Drawer(pipeline, stop, failure, clock).also { it.start() }
        try {
            val big = frames(320, 180, 3)
            val small = frames(256, 144, 3)
            var at = 10_000_000_000L
            for (k in 0 until 600) {
                // a new size every 30 frames: the whole pool is closed and made again under the drawing thread
                val set = if ((k / 30) % 2 == 0) big else small
                pipeline.onSourceFrame(set[k % set.size], at)
                clock.set(at)
                at += interval
                if (k % 100 == 99) {
                    pipeline.configure(SmoothnessSettings()) // smoothing stops: the pool is let go
                    pipeline.configure(SmoothnessSettings(mode = SmoothMode.BLEND))
                }
            }
            // The loop ends on a reset, so the pool is fed again, and a runner that gave the drawing thread few turns is given time to show something.
            for (k in 0 until 14) {
                pipeline.onSourceFrame(big[k % big.size], at)
                clock.set(at)
                at += interval
            }
            val deadline = System.nanoTime() + 10_000_000_000L
            while (drawer.drawn.get() == 0 && System.nanoTime() < deadline) Thread.sleep(5)
        } finally {
            stop.set(true)
            drawer.join(10_000)
            pipeline.close()
        }
        assertNull(failure.get(), "the drawing thread threw: ${failure.get()}")
        assertTrue(drawer.drawn.get() > 0, "something was drawn while this went on")
        assertTrue(drawer.isAlive.not())
    }

    @Test
    fun closingThePipelineWhileTheScreenDrawsIsSafe() {
        repeat(25) {
            val pipeline = SmoothingPipeline(displayHz = { 60f })
            pipeline.configure(SmoothnessSettings(mode = SmoothMode.BLEND))
            val set = frames(320, 180, 3)
            var at = 10_000_000_000L
            for (k in 0 until 14) {
                pipeline.onSourceFrame(set[k % set.size], at)
                at += interval
            }
            assertTrue(pipeline.engaged(), "smoothing is in effect before the race")
            val stop = AtomicBoolean()
            val failure = AtomicReference<Throwable?>()
            val drawer = Drawer(pipeline, stop, failure).also { it.start() }
            Thread.sleep(5)
            val closed = CountDownLatch(1)
            Thread { pipeline.close(); closed.countDown() }.start()
            assertTrue(closed.await(10, TimeUnit.SECONDS))
            stop.set(true)
            drawer.join(10_000)
            assertNull(failure.get(), "the drawing thread threw: ${failure.get()}")
        }
    }

    @Test
    fun anEstimatorWaitingDuringAResizeSkipsTheOldPoolAndAcceptsTheNewPair() {
        val executor = object : ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue()) {
            var waiting: Runnable? = null
            override fun execute(command: Runnable) { waiting = command }
            fun runPending() = checkNotNull(waiting).also { waiting = null }.run()
        }
        var measured = 0L
        val pipeline = SmoothingPipeline(displayHz = { 60f }, nanos = { ++measured }, analysisExecutor = executor)
        try {
            pipeline.configure(SmoothnessSettings(mode = SmoothMode.SMOOTH))
            val big = frames(320, 180, 3)
            val small = frames(256, 144, 2)
            var at = 10_000_000_000L
            for (k in 0 until 14) {
                pipeline.onSourceFrame(big[k % big.size], at)
                at += interval
                if (executor.waiting != null) break
            }
            pipeline.onSourceFrame(small.first(), at)
            executor.runPending()
            assertEquals(0L, measured, "a resized pool must discard stale work before estimation")
            pipeline.onSourceFrame(small.last(), at + interval)
            executor.runPending()
            assertTrue(measured > 0L, "new frames still reach the estimator")
        } finally {
            pipeline.close()
        }
    }

    @Test
    fun aPoolRebuiltOnAnotherSizeDoesNotDrawTheOldPair() {
        val pipeline = SmoothingPipeline(displayHz = { 60f })
        try {
            pipeline.configure(SmoothnessSettings(mode = SmoothMode.BLEND))
            val a = frames(320, 180, 3)
            var at = 10_000_000_000L
            for (k in 0 until 14) {
                pipeline.onSourceFrame(a[k % a.size], at)
                at += interval
            }
            val b = frames(256, 144, 1)
            pipeline.onSourceFrame(b[0], at) // the pool is made again for the new size
            org.jetbrains.skia.impl.Library.staticLoad()
            val surface = Surface.makeRasterN32Premul(256, 144)
            val whole = Rect.makeWH(256f, 144f)
            // the pair now is the new frame alone (its older picture was of the closed pool): drawing it does not touch a closed image
            assertEquals(true, pipeline.draw(surface.canvas, 256f, 144f, whole, whole, 256, 144, at + interval / 2))
            surface.close()
        } finally {
            pipeline.close()
        }
    }
}
