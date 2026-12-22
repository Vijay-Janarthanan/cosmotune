package com.cosmotune.music.data.canvas

import com.cosmotune.music.data.innertube.Innertube
import com.cosmotune.video.account.obj
import com.cosmotune.video.account.str
import com.cosmotune.video.signed.SignedPlayback
import com.cosmotune.video.signed.SignedPlayerClient
import com.cosmotune.video.signed.SignedPlayerResolver
import com.cosmotune.video.source.VideoSourceError
import com.cosmotune.youtube.account.YouTubeAuthState
import com.cosmotune.youtube.account.YouTubeSession
import com.opencanvas.core.models.OpenCanvasMode
import com.opencanvas.core.models.OpenCanvasResolution
import com.opencanvas.core.models.OpenCanvasTrack
import com.opencanvas.core.models.SyncStage
import com.opencanvas.core.stream.StreamInfo
import com.opencanvas.core.stream.SyncStore
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A foreground pick may use the listener's existing Video session if the regular canvas has no
 * picture. Keep this outside OpenCanvas so an account's addresses never enter its shared sessions,
 * timing probes, previews or automatic matching. A changed account, channel or pick ends the request.
 */
class SelectedCanvasVideo internal constructor(
    internal val title: String,
    internal val artist: String,
    internal val id: String,
    private val pick: () -> String? = { CanvasVideoPicks.pick(title, artist) },
    private val owner: () -> Pair<Long, String?>? = {
        val session = YouTubeSession.shared
        if (session.state.value is YouTubeAuthState.SignedIn) session.generation to Innertube.chosenChannelKey else null
    },
    private val resolve: suspend (String, Set<SignedPlayerClient>) -> SignedPlayback = { videoId, refused ->
        SignedPlayerResolver.shared.resolve(videoId, SignedPlayerClient.SIGNED, refused)
    },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val session = owner()
    @Volatile private var client: SignedPlayerClient? = null
    @Volatile internal var verificationRequired = false
        private set
    internal val usedSession: Boolean get() = client != null
    internal val hasSession: Boolean get() = session != null
    internal val current: Boolean get() = id == pick() && session == owner()

    internal suspend fun stream(resolution: OpenCanvasResolution, failedUrl: String? = null): StreamInfo? {
        if (session == null || !current || verificationRequired) return null
        val playback = try {
            withTimeoutOrNull(8_000L) { resolve(id, setOfNotNull(client)) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: VideoSourceError.BotCheck) {
            verificationRequired = true
            null
        } catch (_: Exception) {
            null
        } ?: return null
        if (!current || playback.player.obj("playabilityStatus").str("status") != "OK" ||
            playback.player.obj("videoDetails").str("videoId") != id) return null
        val video = playback.streams.canvasVideo(resolution, now(), failedUrl) ?: return null
        client = playback.client
        // These are the Video player's media headers. Never pass account headers to a redirect.
        return video.copy(headers = video.headers.filterKeys { it.lowercase() in MEDIA_HEADERS })
    }

    internal suspend fun track(recording: String, resolution: OpenCanvasResolution, maps: File?): OpenCanvasTrack? {
        val video = stream(resolution) ?: return null
        val timing = SyncStore(maps)[recording, id]
        return OpenCanvasTrack(
            videoId = id, videoStreamUrl = video.url, title = title, artist = artist,
            mode = OpenCanvasMode.FULL_SYNCED_VIDEO, resolution = resolution,
            videoHeaders = video.headers, videoDurationMs = video.durationMs,
            syncStage = if (timing != null) SyncStage.MEASURED else SyncStage.NONE,
            audioOffsetMs = timing?.offsetMs ?: 0L, syncConfidence = timing?.confidence ?: 0.0,
            syncSegments = timing?.segments.orEmpty(),
        )
    }

    internal companion object {
        private val MEDIA_HEADERS = setOf("user-agent", "origin", "referer")
        fun forLookup(title: String, artist: String, picked: String?, background: Boolean): SelectedCanvasVideo? =
            if (background || picked.isNullOrBlank() || picked == CanvasVideoPicks.NO_VIDEO) null
            else SelectedCanvasVideo(title, artist, picked)
    }
}
