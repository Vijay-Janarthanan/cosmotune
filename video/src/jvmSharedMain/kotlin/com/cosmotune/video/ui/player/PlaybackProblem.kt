package com.cosmotune.video.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import com.cosmotune.ui.videoplayer.PlayerProblem
import com.cosmotune.ui.videoplayer.PlayerProblemAction
import com.cosmotune.video.account.AccountHostRegistry
import com.cosmotune.video.account.AccountState
import com.cosmotune.video.graph.LocalVideoGraph
import com.cosmotune.video.player.LiveWindow
import com.cosmotune.video.player.PlaybackUiState
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.VideoPlayback
import com.cosmotune.video.player.VideoUiError
import com.cosmotune.video.resources.Res
import com.cosmotune.video.resources.video_account_sign_in_again
import com.cosmotune.video.resources.video_badge_upcoming
import com.cosmotune.video.resources.video_open_link
import com.cosmotune.video.resources.video_open_link_failed
import com.cosmotune.video.resources.video_open_link_hint
import com.cosmotune.video.resources.video_sign_in
import com.cosmotune.video.resources.video_verify_required
import com.cosmotune.video.resources.video_embed_failed
import com.cosmotune.video.resources.video_embed_restricted
import com.cosmotune.video.resources.video_embed_unavailable
import com.cosmotune.video.resources.video_watch_failed
import com.cosmotune.video.resources.video_verify_sign_in
import com.cosmotune.video.resources.video_verify_signed_in
import com.cosmotune.video.ui.watch.WatchRules
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

private val PUBLIC_VIDEO_ID = Regex("[A-Za-z0-9_-]{11}")

/** Only the public watch page. Never pass a provider URL, a file path or stream credentials to another app. */
internal fun publicWatchLink(state: PlaybackUiState): String? {
    if (state.embeddedFailed && state.embeddedErrorCode == 100) return null
    when (state.error) {
        VideoUiError.BOT, VideoUiError.PARSING, VideoUiError.STOPPED -> Unit
        else -> return null
    }
    val item = state.item
    val id = state.failedVideoId ?: item?.id ?: return null
    if (!PUBLIC_VIDEO_ID.matches(id)) return null
    if (item != null && (item.id != id || item.isUpcoming || item.isPaid || item.isPlaylistCard)) return null
    if (state.details?.let(WatchRules::isOfflineStandIn) == true) return null

    // The engine can still have the previous video's position when this one failed before loading.
    val seconds = if (state.live || item?.isLive == true || state.short || item?.isShort == true) 0L
        else (state.failedPositionMs ?: 0L) / 1_000
    val url = "https://www.youtube.com/watch?v=$id"
    return if (seconds > 0) "$url&t=${seconds}s" else url
}

/** Keep the failed load and its queue while the person opens the video elsewhere or uses the host's sign-in screen. */
@Composable
internal fun playbackProblem(playback: VideoPlayback, state: PlaybackUiState): PlayerProblem? {
    val id = state.item?.id ?: state.failedVideoId ?: return null
    val retry = {
        val now = playback.state.value
        if ((now.item?.id ?: now.failedVideoId) == id && (now.error != null || now.status == PlayerStatus.ERROR)) {
            when {
                // A downloaded file may itself have a perfectly valid public id.
                now.details?.let(WatchRules::isOfflineStandIn) == true -> playback.togglePlayPause()
                now.embeddedFailed -> playback.retryNative()
                else -> playback.play(id, startMs = now.failedPositionMs, short = now.short)
            }
        }
    }
    if (LiveWindow.isUpcoming(state)) {
        return PlayerProblem(stringResource(Res.string.video_badge_upcoming), upcomingText(state), retry)
    }
    val message = stringResource(errorMessage(state.error ?: VideoUiError.STOPPED))
    val embedDetail = when {
        !state.embeddedFailed -> null
        state.embeddedErrorCode == 101 || state.embeddedErrorCode == 150 -> Res.string.video_embed_restricted
        state.embeddedErrorCode == 100 -> Res.string.video_embed_unavailable
        else -> Res.string.video_embed_failed
    }
    val url = publicWatchLink(state)
    if (url == null) {
        return if (embedDetail != null) PlayerProblem(stringResource(Res.string.video_watch_failed), stringResource(embedDetail), retry)
        else PlayerProblem(message, null, retry)
    }
    val uriHandler = LocalUriHandler.current
    val account = LocalVideoGraph.current.account
    val identity by account.state.collectAsState()
    val host by AccountHostRegistry.host.collectAsState()
    val verification = state.error == VideoUiError.BOT
    val signedIn = identity as? AccountState.SignedIn
    val canSignIn = verification && host != null && signedIn?.expired != false
    val scope = rememberCoroutineScope()
    var openFailed by remember(url) { mutableStateOf(false) }
    var signInRequested by remember(url) { mutableStateOf(false) }
    val open = PlayerProblemAction(stringResource(Res.string.video_open_link)) {
        openFailed = try {
            uriHandler.openUri(url)
            false
        } catch (_: Exception) {
            true
        }
    }
    val signIn = if (canSignIn) {
        val label = stringResource(if (signedIn == null) Res.string.video_sign_in else Res.string.video_account_sign_in_again)
        PlayerProblemAction(label) {
            openFailed = false
            signInRequested = true
            scope.launch { account.signInRequest() }
        }
    } else null
    // Sign-in is fire-and-forget. A later session change must never start playback on its own.
    val hint = when {
        openFailed -> Res.string.video_open_link_failed
        signInRequested && signedIn?.expired == false -> Res.string.video_verify_signed_in
        embedDetail != null -> embedDetail
        canSignIn -> Res.string.video_verify_sign_in
        else -> Res.string.video_open_link_hint
    }
    return PlayerProblem(
        title = when {
            verification -> stringResource(Res.string.video_verify_required)
            embedDetail != null -> stringResource(Res.string.video_watch_failed)
            else -> message
        },
        detail = stringResource(hint),
        onRetry = retry,
        actions = listOfNotNull(open, signIn),
    )
}
