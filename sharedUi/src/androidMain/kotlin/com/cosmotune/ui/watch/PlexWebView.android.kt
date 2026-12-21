package com.cosmotune.ui.watch

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cosmotune.music.ui.player.PlayerBackHandler

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal actual fun PlexWebView(surface: PlexSurface, visible: Boolean, modifier: Modifier) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val tv = LocalWatchTv.current
    val currentVisible by rememberUpdatedState(visible)
    var view by remember { mutableStateOf<WebView?>(null) }
    var fullscreen by remember { mutableStateOf<View?>(null) }
    var onExit by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    fun exit() {
        val child = fullscreen ?: return
        fullscreen = null
        (child.parent as? FrameLayout)?.removeView(child)
        val callback = onExit
        onExit = null
        callback?.onCustomViewHidden()
    }
    PlayerBackHandler(enabled = fullscreen != null && visible) { exit() }
    DisposableEffect(lifecycle, surface) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> { surface.control("pause"); view?.onPause() }
                Lifecycle.Event.ON_START -> view?.onResume()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    AndroidView(modifier = modifier, factory = { context ->
        val host = FrameLayout(context)
        val web = try { WebView(context) } catch (_: RuntimeException) {
            host.post { surface.report("error") }
            return@AndroidView host
        }
        view = web
        host.addView(web, FrameLayout.LayoutParams(-1, -1))
        web.setBackgroundColor(android.graphics.Color.BLACK)
        web.isFocusable = !tv
        web.isFocusableInTouchMode = !tv
        web.settings.apply {
            allowContentAccess = false
            allowFileAccess = false
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(true) // Block popups via the default onCreateWindow.
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                return url.scheme != "https" || (request.isForMainFrame && (url.host != "watch.plex.tv" ||
                    url.userInfo != null || url.port !in listOf(-1, 443)))
            }
            override fun onPageStarted(v: WebView, url: String, favicon: Bitmap?) {
                if (!url.startsWith("https://watch.plex.tv/")) {
                    v.stopLoading()
                    surface.report("error")
                }
            }
            override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) surface.report("error")
            }
            override fun onReceivedHttpError(v: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) surface.report("error")
            }
            override fun onRenderProcessGone(v: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                exit()
                surface.evaluate = null
                host.removeView(v)
                view = null
                v.destroy()
                surface.report("error")
                return true
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(child: View, callback: CustomViewCallback) {
                exit()
                fullscreen = child
                onExit = callback
                host.addView(child, FrameLayout.LayoutParams(-1, -1))
            }
            override fun onHideCustomView() = exit()
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                if (message.message().startsWith("CosmoPlex ") && view === web) {
                    val status = message.message().removePrefix("CosmoPlex ")
                    surface.report(status)
                    if ((!currentVisible || !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) &&
                        (status == "silent" || status == "playing")) surface.control("pause")
                }
                return true
            }
        }
        surface.evaluate = { if (view === web) web.evaluateJavascript(it, null) }
        web.loadUrl(surface.stream.url)
        host
    }, update = { host ->
        host.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }, onRelease = { host ->
        exit()
        surface.evaluate = null
        val web = view
        view = null
        host.removeAllViews()
        web?.stopLoading()
        web?.webChromeClient = null
        web?.destroy()
    })
}
