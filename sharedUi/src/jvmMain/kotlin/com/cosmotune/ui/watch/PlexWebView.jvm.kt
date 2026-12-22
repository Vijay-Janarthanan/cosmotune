package com.cosmotune.ui.watch

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import com.cosmotune.ui.components.NativeWindowFrame
import com.cosmotune.ui.components.createPlayerWebView
import androidx.compose.ui.graphics.Color
import ca.weblite.webview.swing.WebViewComponent
import java.awt.BorderLayout
import java.awt.Frame
import java.awt.event.HierarchyEvent
import java.awt.event.WindowStateListener
import javax.swing.JPanel
import javax.swing.SwingUtilities

// The navigation handler applies to child frames too. Plex uses Google's IMA frames for its ads.
internal fun plexDesktopNavigation(url: String): Boolean = url == "about:blank" || url == "about:srcdoc" ||
    url.startsWith("https://watch.plex.tv/") || url.startsWith("https://imasdk.googleapis.com/") ||
    url.startsWith("https://ep2.adtrafficquality.google/")

@Composable
internal actual fun PlexWebView(surface: PlexSurface, visible: Boolean, modifier: Modifier) {
    val host = remember(surface) { PlexPanel(surface) }
    NativeWindowFrame(modifier) { frame ->
        SwingPanel(background = Color.Black, modifier = frame, factory = { host }, update = { it.reveal(visible) })
    }
    DisposableEffect(host) {
        host.mount()
        onDispose { host.release() }
    }
}

private class PlexPanel(private val surface: PlexSurface) : JPanel(BorderLayout()) {
    private var view: WebViewComponent? = null
    private var frame: Frame? = null
    private var shown = true
    private val frameState = WindowStateListener { checkVisibility() }

    init {
        background = java.awt.Color.BLACK
        addHierarchyListener {
            if (it.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) checkVisibility()
        }
    }

    private fun active() = shown && isShowing && ((frame?.extendedState ?: 0) and Frame.ICONIFIED == 0)
    private fun checkVisibility() {
        val window = SwingUtilities.getWindowAncestor(this) as? Frame
        if (window != frame) {
            frame?.removeWindowStateListener(frameState)
            frame = window
            window?.addWindowStateListener(frameState)
        }
        if (!active()) surface.control("pause")
    }

    fun reveal(visible: Boolean) {
        if (visible == shown) return
        shown = visible
        if (!visible) surface.control("pause")
        view?.isVisible = visible
    }

    fun mount() {
        try {
            val web = createPlayerWebView()
            view = web
            check(web.isEphemeralDataSupported && WebViewComponent.isNavigationHandlerSupported())
            web.setEphemeral(true)
            web.setNavigationHandler { plexDesktopNavigation(it.url()) }
            web.setPopupHandler(null)
            web.setDownloadHandler(null)
            web.setDialogHandler(null)
            web.setPermissionHandler { it.deny() }
            web.setPrintHandler { _, _ -> false }
            web.setDefaultContextMenuEnabled(false)
            web.addConsoleListener { event ->
                val msg = event.text
                if (msg.startsWith("CosmoPlex ")) SwingUtilities.invokeLater {
                    if (view === web) {
                        val value = msg.removePrefix("CosmoPlex ")
                        surface.report(value)
                        if (!active() && (value == "playing" || value == "silent")) surface.control("pause")
                    }
                }
            }
            surface.evaluate = { script -> if (view === web) web.eval(script) }
            web.setUrl(surface.stream.url)
            web.isVisible = shown
            add(web, BorderLayout.CENTER)
            revalidate()
            checkVisibility()
        } catch (_: Exception) {
            surface.report("error")
            release()
        } catch (_: LinkageError) {
            surface.report("error")
            release()
        }
    }

    fun release() {
        frame?.removeWindowStateListener(frameState)
        frame = null
        surface.evaluate = null
        val web = view ?: return
        view = null
        remove(web)
        web.dispose()
    }
}
