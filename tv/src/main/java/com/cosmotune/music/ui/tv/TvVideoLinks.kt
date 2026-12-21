package com.cosmotune.music.ui.tv

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.dp
import com.cosmotune.music.ui.tv.auth.TvQrCodeView
import com.cosmotune.music.ui.tv.components.TvDialog
import com.cosmotune.music.ui.tv.components.TvDialogButton
import com.cosmotune.video.graph.LocalVideoGraph
import com.cosmotune.video.graph.androidVideoGraph
import com.cosmotune.video.ui.notice.FirstRunNoticeLayer
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

// Restrict the QR code to a public watch page and optional whole-second position.
private val publicWatchPage = Regex("""https://www\.youtube\.com/watch\?v=[A-Za-z0-9_-]{11}(&t=[0-9]+s)?""")

/** Some TVs ship with neither a browser nor an app that accepts watch links. */
@Composable
internal fun TvVideoLinks(content: @Composable () -> Unit) {
    val context = LocalContext.current
    // The TV bar moves focus into the page after selecting a tab. While the notice
    // is open, its button must be the only destination, even if the feed loads first.
    val graph = remember(context.applicationContext) { androidVideoGraph(context.applicationContext) }
    val seen by remember(graph) { graph.settings.settings.map { it.firstRunSeen }.distinctUntilChanged() }
        .collectAsState(graph.settings.settings.value.firstRunSeen)
    if (!seen) {
        CompositionLocalProvider(LocalVideoGraph provides graph) { FirstRunNoticeLayer() }
        return
    }
    val otherLinks = LocalUriHandler.current
    var handoff by remember { mutableStateOf<String?>(null) }
    val handler = remember(context, otherLinks) {
        object : UriHandler {
            override fun openUri(uri: String) {
                if (!publicWatchPage.matches(uri)) return otherLinks.openUri(uri)
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addCategory(Intent.CATEGORY_BROWSABLE)
                // Android TV can advertise a BrowserStub which just shows a 'no app' toast.
                val available = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                    .any { handler ->
                        val target = handler.activityInfo.packageName
                        target != context.packageName && target != "com.android.tv.frameworkpackagestubs"
                    }
                if (available) {
                    try {
                        context.startActivity(intent)
                        return
                    } catch (_: ActivityNotFoundException) {
                        // The handler can be disabled between the lookup and launch.
                    } catch (_: SecurityException) {
                        // A restricted TV profile may not be allowed to launch the handler.
                    }
                }
                handoff = uri
            }
        }
    }
    CompositionLocalProvider(LocalUriHandler provides handler, content = content)
    handoff?.let { url ->
        TvDialog(
            title = "Watch on your phone",
            message = "This TV can’t open the link. Scan the code to open the video on your phone.",
            onDismissRequest = { handoff = null },
        ) {
            TvQrCodeView(content = url)
            Spacer(Modifier.height(16.dp))
            TvDialogButton(text = "Close", onClick = { handoff = null }, initialFocus = true)
        }
    }
}
