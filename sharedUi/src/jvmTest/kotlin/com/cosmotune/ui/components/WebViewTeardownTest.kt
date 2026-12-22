package com.cosmotune.ui.components

import java.awt.EventQueue
import java.io.File
import java.util.concurrent.TimeUnit
import javax.swing.JFrame
import javax.swing.Timer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebViewTeardownTest {
    @Test fun removalAndExplicitCloseShareOneStopAndWaitForTheWorker() {
        EventQueue.invokeAndWait {
            var stops = 0
            var frees = 0
            val owner = WebViewTeardown { frees++ }
            repeat(2) { owner.close(hasPeer = true) { stops++ } }
            assertEquals(1, stops)
            assertEquals(0, frees)
            assertFalse(owner.released.isDone)
            repeat(2) { owner.workerExited() }
            owner.close(hasPeer = false) { stops++ }
            assertEquals(1, frees)
            assertTrue(owner.released.isDone)
        }
    }

    @Test fun anUnpaintedViewNeedsNoWorkerAndAnUnconfirmedExitCannotFreeTheEngine() {
        EventQueue.invokeAndWait {
            var frees = 0
            val pending = WebViewTeardown { frees++ }
            pending.close(hasPeer = false) { error("there is no worker") }
            assertTrue(pending.released.isDone)
            val unsafe = WebViewTeardown { frees++ }
            unsafe.close(hasPeer = true) { unsafe.failed("Simulated failure") }
            unsafe.close(hasPeer = false) { error("already closed") }
            assertTrue(unsafe.released.isCompletedExceptionally)
            assertEquals(1, frees)
        }
    }
}

/** Opt-in Windows integration check. No account, remote content, or existing browser state. */
object WindowsWebViewSmoke {
    @JvmStatic fun main(args: Array<String>) {
        val count = args.firstOrNull()?.toInt() ?: 12
        require(count in 1..100)
        val temp = File(System.getProperty("java.io.tmpdir")).canonicalFile
        require(temp == File(System.getProperty("user.home")).canonicalFile && temp == File(System.getenv("TMP")).canonicalFile) {
            "Run with the isolated Windows WebView smoke task"
        }
        val releases = mutableListOf<java.util.concurrent.CompletableFuture<Unit>>()
        try {
            repeat(count) { index ->
                val painted = java.util.concurrent.CompletableFuture<Unit>()
                lateinit var frame: JFrame
                lateinit var web: WindowsPlayerWebView
                lateinit var poll: Timer
                EventQueue.invokeAndWait {
                    frame = JFrame().apply {
                        isUndecorated = true
                        isAutoRequestFocus = false
                        setBounds(-10_000, -10_000, 320, 180)
                    }
                    web = createPlayerWebView() as WindowsPlayerWebView
                    web.setEphemeral(true)
                    web.setNavigationHandler { it.url() == "about:blank" }
                    web.setUrl("about:blank")
                    frame.add(web)
                    frame.isVisible = true
                    // Windows can omit WM_PAINT for a completely offscreen window. The library attaches
                    // to the canvas on its first paint, once addNotify has created the HWND.
                    val canvas = web.components.filterIsInstance<java.awt.Canvas>().single()
                    val graphics = java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB).createGraphics()
                    try { canvas.paint(graphics) } finally { graphics.dispose() }
                    poll = Timer(40) {
                        web.dispatch {
                            if (EventQueue.isDispatchThread()) painted.completeExceptionally(IllegalStateException("Dispatch ran on Swing"))
                            else painted.complete(Unit)
                        }
                    }.also { it.start() }
                }
                painted.get(30, TimeUnit.SECONDS)
                EventQueue.invokeAndWait {
                    poll.stop()
                    // Exercise automatic removeNotify, explicit disposal and their overlap.
                    if (index % 3 == 0) web.dispose()
                    frame.remove(web)
                    if (index % 3 != 1) web.dispose()
                    frame.dispose()
                    releases += web.released
                }
                if (index % 2 == 1) releases.takeLast(2).forEach { it.get(15, TimeUnit.SECONDS) }
            }
            releases.forEach { it.get(15, TimeUnit.SECONDS) }
            // The library deletes its own throwaway data asynchronously after WebView2 lets go of it.
            // Give that cleanup its ten-second retry window before terminating the test JVM.
            val prefix = "swingwebview-ephemeral-${ProcessHandle.current().pid()}-"
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
            while (checkNotNull(temp.list()).any { it.startsWith(prefix) }) {
                check(System.nanoTime() < deadline) { "A private WebView2 test folder was left behind" }
                Thread.sleep(100)
            }
            println("Closed $count private WebView2 players after confirmed native worker exit and profile cleanup")
            kotlin.system.exitProcess(0)
        } catch (error: Throwable) {
            error.printStackTrace()
            kotlin.system.exitProcess(1)
        }
    }
}
