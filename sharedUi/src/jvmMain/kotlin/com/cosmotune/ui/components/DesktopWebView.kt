package com.cosmotune.ui.components

import ca.weblite.webview.swing.WebViewComponent
import ca.weblite.webview.swing.WebViewHeavyweightComponent
import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.User32
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinError
import com.sun.jna.platform.win32.WinNT
import java.awt.EventQueue
import java.util.concurrent.CompletableFuture
import javax.swing.Timer

/** Each player owns its own private browser. Adopted popups would share a worker and must never use this factory. */
fun createPlayerWebView(): WebViewComponent =
    if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) WindowsPlayerWebView()
    else WebViewComponent.create()

/**
 * swingwebview 1.16.0, windows/webview_embed.cc: destroy_engine posts a quit request and deletes the engine
 * while engine_thread can still be using its controller in Close/Release. AWT calls dispose from the canvas's
 * removeNotify too. Intercept both paths, let that dedicated worker leave its message loop normally, then
 * delegate to Swing once the OS reports the thread has exited. Each new view gets a fresh ephemeral store.
 */
internal class WindowsPlayerWebView : WebViewHeavyweightComponent() {
    // Resolve the Win32 APIs before a native peer can be created.
    private val kernel = Kernel32.INSTANCE
    private val user = User32.INSTANCE
    private val teardown = WebViewTeardown { super.dispose() }
    internal val released get() = teardown.released

    override fun dispose() {
        if (!EventQueue.isDispatchThread()) {
            EventQueue.invokeLater { dispose() }
            return
        }
        teardown.close(isEngineCreated) {
            val swingThread = kernel.GetCurrentThreadId()
            // dispatch() is queued to this top-level view's dedicated WebView2 worker by webview_embed_dispatch.
            dispatch {
                if (kernel.GetCurrentThreadId() == swingThread || EventQueue.isDispatchThread()) {
                    teardown.failed("The WebView2 worker did not receive the close request")
                    return@dispatch
                }
                val handle = kernel.OpenThread(WinNT.SYNCHRONIZE, false, kernel.GetCurrentThreadId())
                // WM_QUIT belongs to the calling thread. GetMessage returns zero, then the library itself
                // closes and releases WebView2 on its owning apartment, while the native engine is still alive.
                user.PostQuitMessage(0)
                if (handle == null) teardown.failed("Could not observe WebView2 shutdown")
                else EventQueue.invokeLater { awaitExit(handle) }
            }
        }
    }

    /** Never block the EDT or the AWT tree lock in removeNotify. Never guess that a timeout means safe release. */
    private fun awaitExit(handle: WinNT.HANDLE) {
        val poll = Timer(16, null)
        fun checkExit() {
            when (kernel.WaitForSingleObject(handle, 0)) {
                WinError.WAIT_TIMEOUT -> return
                WinBase.WAIT_OBJECT_0 -> try {
                    teardown.workerExited()
                } finally {
                    poll.stop()
                    kernel.CloseHandle(handle)
                }
                else -> {
                    poll.stop()
                    kernel.CloseHandle(handle)
                    teardown.failed("Could not confirm WebView2 shutdown")
                }
            }
        }
        poll.addActionListener { checkExit() }
        poll.start()
        checkExit()
    }
}

/** Both explicit disposal and canvas removal can request closure. Only a confirmed worker exit permits release. */
internal class WebViewTeardown(private val release: () -> Unit) {
    val released = CompletableFuture<Unit>()
    private var closing = false

    fun close(hasPeer: Boolean, stopWorker: () -> Unit) {
        check(EventQueue.isDispatchThread())
        if (closing) return
        closing = true
        if (hasPeer) stopWorker() else workerExited()
    }

    fun workerExited() {
        check(EventQueue.isDispatchThread())
        if (!closing || released.isDone) return
        release()
        released.complete(Unit)
    }

    fun failed(reason: String) {
        System.err.println("Cosmotune player: $reason")
        released.completeExceptionally(IllegalStateException(reason))
    }
}
