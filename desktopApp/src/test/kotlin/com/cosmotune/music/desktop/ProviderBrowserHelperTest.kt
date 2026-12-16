package com.cosmotune.music.desktop

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

/** The sign-in helper and the browser window it starts end together, and a helper error is a line in the log, not a box. */
class ProviderBrowserHelperTest {
    @get:Rule val folder = TemporaryFolder()

    private val windows = System.getProperty("os.name").startsWith("Windows")

    /** Stands in for the helper (cmd) and the Chrome window it started (ping): ending the helper ends its window too. */
    @Test
    fun endingTheHelperEndsTheWindowItStarted() {
        assumeTrue(windows)
        val helper = ProcessBuilder("cmd.exe", "/c", "ping -n 60 127.0.0.1 > nul").start()
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        var window = helper.toHandle().descendants().toList()
        while (window.isEmpty() && System.nanoTime() < deadline) { Thread.sleep(50); window = helper.toHandle().descendants().toList() }
        assertTrue(window.isNotEmpty(), "the stand-in window did not start")

        DesktopProviderVerificationBrowser.endHelper(helper)

        assertTrue(helper.waitFor(5, TimeUnit.SECONDS), "the helper is still running")
        window.forEach { process ->
            val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (process.isAlive && System.nanoTime() < end) Thread.sleep(50)
            assertFalse(process.isAlive, "the helper's window (${process.info().command().orElse("?")}) was left open")
        }
    }

    @Test
    fun aHelperErrorIsReadAsItsFirstLineAndWhereItHappened() {
        val output = File(folder.root, "helper.log").apply {
            writeText("""
                Exception in thread "main" java.util.concurrent.TimeoutException
                	at java.base/java.util.concurrent.CompletableFuture.timedGet(Unknown Source)
                	at com.cosmotune.music.desktop.ProviderChromiumWindow${'$'}Rpc.call(ProviderChromiumWindow.kt:208)
                	at com.cosmotune.music.desktop.ProviderChromiumWindow.run(ProviderChromiumWindow.kt:155)
            """.trimIndent())
        }
        assertEquals("java.util.concurrent.TimeoutException at ProviderChromiumWindow.kt:208",
            DesktopProviderVerificationBrowser.helperError(output))
        assertNull(DesktopProviderVerificationBrowser.helperError(File(folder.root, "missing.log")))
    }
}
