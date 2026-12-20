package com.cosmotune.video.ui

import androidx.compose.ui.input.key.Key
import com.cosmotune.video.ui.player.embeddedRemoteKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class AndroidEmbeddedPlayerTest {
    @Test fun tvRemoteSendsOneCommandPerPress() {
        val bindings = mapOf(
            "toggle" to listOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.MediaPlayPause),
            "play" to listOf(Key.MediaPlay),
            "pause" to listOf(Key.MediaPause),
            "back" to listOf(Key.DirectionLeft, Key.MediaRewind),
            "forward" to listOf(Key.DirectionRight, Key.MediaFastForward),
        )
        for ((command, keys) in bindings) for (key in keys) {
            val sent = mutableListOf<String>()
            for (firstPress in listOf(true, false, false)) {
                assertTrue(embeddedRemoteKey(key, firstPress) { sent += it })
            }
            assertEquals(listOf(command), sent, "down, repeat and release for $key")
        }
    }

    @Test fun tvRemoteCanLeaveThePictureAndUseThePage() {
        for (key in listOf(Key.DirectionUp, Key.DirectionDown, Key.Tab, Key.Back, Key.Escape, Key.F, Key.VolumeUp)) {
            assertFalse(embeddedRemoteKey(key, true) { fail("$key must reach the page or system") })
        }
    }

    // The platform APIs are absent on the JVM. Guard the WebView boundary as in AndroidEngineStructureTest.
    private val android by lazy {
        VideoSourceContract.read("video/src/androidMain/kotlin/com/cosmotune/video/ui/player/EmbeddedPlayer.android.kt")
    }

    @Test fun webViewUsesTheInstalledIdentityAndNoExternalHandoff() {
        assertTrue("https://\${context.packageName}" in android)
        assertTrue("loadDataWithBaseURL(page, session.html(origin)" in android)
        assertTrue("message.sourceId() == page" in android)
        assertTrue("request.isForMainFrame || request.url.scheme != \"https\"" in android)
        assertTrue("allowFileAccess = false" in android && "allowContentAccess = false" in android)
        assertTrue("setSupportMultipleWindows(true)" in android && "override fun onCreateWindow" !in android)
        for (unsafe in listOf("addJavascriptInterface", "startActivity(", "loadUrl(", "CookieManager", "userAgentString")) {
            assertFalse(unsafe in android, unsafe)
        }
    }

    @Test fun offscreenWebViewPausesAndDisposalDetachesBeforeDestroying() {
        assertTrue("Lifecycle.Event.ON_PAUSE" in android && "Lifecycle.State.RESUMED" in android)
        assertTrue("window.cosmo('pause')" in android && "view.onPause()" in android)
        assertTrue("onRelease = { player.release() }" in android)
        val cleanup = VideoSourceContract.functionBody(android, "release")
        assertTrue("lifecycle.removeObserver" in cleanup)
        assertTrue("removeView(view)" in cleanup && cleanup.indexOf("removeView(view)") < cleanup.indexOf("view.destroy()"))
    }
}
