package com.cosmotune.video.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import com.cosmotune.ui.components.NativeWindowFrame
import com.cosmotune.ui.components.createPlayerWebView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import ca.weblite.webview.swing.WebViewComponent
import com.cosmotune.video.player.smooth.LocalVideoHostWindow
import com.sun.net.httpserver.HttpServer
import java.awt.BorderLayout
import java.awt.Frame
import java.awt.Window
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.WindowStateListener
import java.net.InetSocketAddress
import java.util.UUID
import javax.swing.JPanel

/** Keep all Swing and native view work on the desktop UI thread. Each session owns its view and private data store. */
@Composable
internal actual fun EmbeddedYoutubeView(session: EmbeddedYoutubeSession, modifier: Modifier) {
    val window = LocalVideoHostWindow.current
    key(session, window) {
        val player = remember { DesktopEmbeddedPlayer(session, window) }
        NativeWindowFrame(modifier.onGloballyPositioned { layout ->
            val visible = layout.boundsInWindow()
            player.visibility(visible.width * visible.height > layout.size.width * layout.size.height * 0.5f)
        }) { frame ->
            SwingPanel(background = Color.Black, factory = { player.panel }, modifier = frame)
        }
        DisposableEffect(player) {
            player.attach()
            onDispose { player.close() }
        }
        LaunchedEffect(player) { session.scripts.collect { player.runScript(it) } }
    }
}

private class DesktopEmbeddedPlayer(
    private val session: EmbeddedYoutubeSession,
    private val window: Window?,
) : AutoCloseable {
    val panel = JPanel(BorderLayout()).apply { background = java.awt.Color.BLACK }
    private var page: EmbeddedPlayerPage? = null
    private var browser: WebViewComponent? = null
    private var attached = false
    private var onScreen = false
    private var active = false
    private val windowState = WindowStateListener { visibility(onScreen) }
    private val hierarchy = HierarchyListener {
        if (it.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) visibility(onScreen)
    }

    fun attach() {
        attached = true
        window?.addWindowStateListener(windowState)
        panel.addHierarchyListener(hierarchy)
        visibility(onScreen)
    }

    /** A precomposed page cannot start playback. Minimise, hide-to-tray and scrolling away all pause it. */
    fun visibility(shown: Boolean) {
        onScreen = shown
        val minimized = ((window as? Frame)?.extendedState ?: 0) and Frame.ICONIFIED != 0
        val show = attached && shown && panel.isShowing && !minimized
        if (active == show) return
        active = show
        if (!show) {
            pause()
        } else if (browser == null) {
            try {
                open()
            } catch (_: Exception) {
                fail()
            } catch (_: LinkageError) {
                // A system WebView or one of its native libraries is unavailable.
                fail()
            }
        }
    }

    private fun open() {
        val view = createPlayerWebView()
        browser = view
        check(WebViewComponent.isNavigationHandlerSupported() && view.isEphemeralDataSupported)
        val local = EmbeddedPlayerPage.start(session::html)
        page = local
        view.setEphemeral(true)
        view.setNavigationHandler { local.allowsNavigation(it.url()) }
        // The library's null handlers explicitly refuse popups, file downloads and browser dialogs.
        view.setPopupHandler(null)
        view.setDownloadHandler(null)
        view.setDialogHandler(null)
        view.setPermissionHandler { it.deny() }
        view.setPrintHandler { _, _ -> false }
        view.setDefaultContextMenuEnabled(false)
        view.addConsoleListener { message ->
            // WebView2 reports an anonymous source for inline code. The session also checks its nonce.
            if (browser !== view || !message.text.startsWith("CosmotuneYT ")) return@addConsoleListener
            // The window could have been hidden before the page even defined its pause function.
            if (!active && message.text.endsWith(" ready")) pause()
            session.onMessage(message.text)
        }
        view.setUrl(local.url)
        panel.add(view, BorderLayout.CENTER)
        panel.revalidate()
    }

    fun runScript(script: String) {
        if (active) browser?.eval(script)
    }

    private fun pause() {
        browser?.eval("window.cosmo && window.cosmo('pause')")
    }

    private fun fail() {
        close()
        session.failed()
    }

    override fun close() {
        attached = false
        active = false
        window?.removeWindowStateListener(windowState)
        panel.removeHierarchyListener(hierarchy)
        page?.close()
        page = null
        val view = browser ?: return
        browser = null
        panel.remove(view)
        view.dispose()
    }
}

/** A single local document gives the iframe a real origin and an automatic Referer, without exposing any files or API. */
internal class EmbeddedPlayerPage private constructor(private val server: HttpServer, val url: String) : AutoCloseable {
    // The native navigation callback covers both the document and its frames, but does not distinguish them.
    fun allowsNavigation(address: String): Boolean =
        address == url || address == "about:blank" || address == "about:srcdoc" ||
            playerFrame.matches(address.substringBefore('?'))

    override fun close() = server.stop(0)

    companion object {
        private val playerFrame = Regex("""https://www\.youtube(?:-nocookie)?\.com/embed/[A-Za-z0-9_-]{11}""")

        fun start(html: (String) -> String): EmbeddedPlayerPage {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 4)
            val host = "127.0.0.1:${server.address.port}"
            val origin = "http://$host"
            val path = "/${UUID.randomUUID()}"
            try {
                val content = html(origin).toByteArray()
                server.createContext("/") { request ->
                    request.use {
                        if (it.requestMethod != "GET" || it.requestURI.toString() != path || it.requestHeaders["Host"] != listOf(host)) {
                            it.sendResponseHeaders(404, -1)
                            return@use
                        }
                        it.responseHeaders.apply {
                            set("Content-Type", "text/html; charset=utf-8")
                            set("Cache-Control", "no-store")
                            set("Referrer-Policy", "strict-origin-when-cross-origin")
                            set("Content-Security-Policy",
                                "default-src 'none'; frame-ancestors 'none'; base-uri 'none'; style-src 'unsafe-inline'; " +
                                    "frame-src https://www.youtube.com https://www.youtube-nocookie.com; " +
                                    "script-src 'unsafe-inline' https://www.youtube.com https://s.ytimg.com")
                        }
                        it.sendResponseHeaders(200, content.size.toLong())
                        it.responseBody.write(content)
                    }
                }
                server.start()
                return EmbeddedPlayerPage(server, origin + path)
            } catch (error: Throwable) {
                server.stop(0)
                throw error
            }
        }
    }
}
