package com.cosmotune.video.ui.player

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Both Android apps use the same player. Only the TV gives the picture the remote when it opens. */
@Composable
internal actual fun EmbeddedYoutubeView(session: EmbeddedYoutubeSession, modifier: Modifier) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val television = remember(context) {
        (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION ||
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }
    key(session, lifecycle) {
        val player = remember { EmbeddedPlayer(session, lifecycle, "https://${context.packageName}") }
        val controls = if (television) Modifier.remoteControls(player) else Modifier
        AndroidView(
            factory = { player.create(it, television) },
            modifier = modifier.then(controls).onGloballyPositioned { layout ->
                val visible = layout.boundsInWindow()
                player.visibility(visible.width * visible.height > layout.size.width * layout.size.height * 0.5f)
            },
            onRelease = { player.release() },
        )
        LaunchedEffect(player) { session.scripts.collect { player.runScript(it) } }
    }
}

/** Wait until the outer page has taken its initial focus. The WebView itself cannot use the TV's OK button. */
@Composable
private fun Modifier.remoteControls(player: EmbeddedPlayer): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) {
        withFrameNanos { }
        focus.requestFocus()
    }
    return focusRequester(focus).onPreviewKeyEvent { event ->
        embeddedRemoteKey(event.key, event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) { action ->
            player.runScript("window.cosmo && window.cosmo('$action')")
        }
    }.focusable()
}

/** One WebView for this session only. The frame lets us remove a failed renderer even before recomposition. */
private class EmbeddedPlayer(
    private val session: EmbeddedYoutubeSession,
    private val lifecycle: Lifecycle,
    private val origin: String,
) {
    private val page = "$origin/"
    private var web: WebView? = null
    private var visible = false
    private var active = false
    private var loaded = false
    private val observer = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_RESUME, Lifecycle.Event.ON_PAUSE -> visibility(visible)
            Lifecycle.Event.ON_DESTROY -> release()
            else -> Unit
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun create(context: Context, television: Boolean): FrameLayout {
        val frame = FrameLayout(context)
        // Some Android TV builds have no enabled WebView provider.
        val view = try {
            WebView(context)
        } catch (_: RuntimeException) {
            session.failed()
            return frame
        }
        web = view
        if (television) frame.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        frame.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        view.setBackgroundColor(android.graphics.Color.BLACK)
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // Remote and Compose button presses arrive outside the WebView.
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // With no onCreateWindow handler this rejects popup links.
            setSupportMultipleWindows(true)
        }
        view.setDownloadListener { _, _, _, _, _ -> }
        view.webViewClient = client
        view.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                // Only the locally loaded document reports state. No Java object is exposed to frames.
                val line = message.message()
                if (web === view && message.sourceId() == page && line.startsWith("CosmotuneYT ")) {
                    // A scroll or Home press can precede installation of the page's pause handler.
                    if (!active && (line.endsWith(" ready") || " state 1 " in line)) view.pausePlayer()
                    session.onMessage(line)
                }
                return true
            }
        }
        lifecycle.addObserver(observer)
        return frame
    }

    private val client = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            request.isForMainFrame || request.url.scheme != "https"

        // A failing optional subresource must not end a working stream.
        private fun WebResourceRequest.playerResource() = isForMainFrame ||
            (url.host == "www.youtube.com" && (url.path == "/iframe_api" || url.path?.startsWith("/embed/") == true))

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (web === view && request.playerResource()) session.failed()
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (web === view && request.playerResource()) session.failed()
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (web === view) {
                release()
                session.failed()
            }
            return true
        }
    }

    /** Do not start a precomposed list item, or keep playing behind the launcher. */
    fun visibility(shown: Boolean) {
        visible = shown
        val view = web ?: return
        val show = visible && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        if (active == show) return
        active = show
        if (!show) {
            view.pausePlayer()
            view.onPause()
        } else if (loaded) {
            view.onResume()
        } else {
            loaded = true
            view.loadDataWithBaseURL(page, session.html(origin), "text/html", "UTF-8", page)
        }
    }

    private fun WebView.pausePlayer() {
        evaluateJavascript("window.cosmo && window.cosmo('pause')", null)
    }

    fun runScript(script: String) {
        if (active) web?.evaluateJavascript(script, null)
    }

    fun release() {
        lifecycle.removeObserver(observer)
        val view = web ?: return
        web = null
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroy()
    }
}
