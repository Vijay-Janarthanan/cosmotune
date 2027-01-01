package com.cosmotune.video.player.desktop

import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.ptr.LongByReference
import com.sun.jna.win32.StdCallLibrary
import java.util.concurrent.locks.LockSupport

/**
 * Headless tests have no hardware refresh callback. Windows can round parkNanos to a whole
 * scheduler tick, longer than the time left after a raster draw. A private high-resolution timer
 * sleeps until the next deadline without polling or changing the machine's global timer settings.
 * Unsupported systems use the JVM wait and report that choice with the observed wake-up error.
 */
internal class ProbeFrameClock : AutoCloseable {
    private interface Kernel : StdCallLibrary {
        fun CreateWaitableTimerExW(attributes: Pointer?, name: Pointer?, flags: Int, access: Int): Pointer?
        fun SetWaitableTimer(handle: Pointer, due: LongByReference, period: Int, callback: Pointer?, arg: Pointer?, resume: Int): Int
        fun WaitForSingleObject(handle: Pointer, millis: Int): Int
        fun CloseHandle(handle: Pointer): Int
    }

    private val windows = if (Platform.isWindows()) Native.load("kernel32", Kernel::class.java) else null
    private val timer = windows?.CreateWaitableTimerExW(null, null, 0x2, 0x00100002)
    private val due = LongByReference()
    val name = if (timer != null) "windows_waitable_timer" else "jvm_park"

    fun await(deadline: Long) {
        while (true) {
            if (Thread.interrupted()) throw InterruptedException()
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0L) return
            if (timer != null && windows != null) {
                // Negative values are relative, in 100 ns units.
                due.value = -((remaining + 99L) / 100L)
                check(windows.SetWaitableTimer(timer, due, 0, null, null, 0) != 0)
                check(windows.WaitForSingleObject(timer, 1000) == 0)
            } else {
                LockSupport.parkNanos(remaining)
            }
        }
    }

    override fun close() {
        if (timer != null) windows?.CloseHandle(timer)
    }
}
