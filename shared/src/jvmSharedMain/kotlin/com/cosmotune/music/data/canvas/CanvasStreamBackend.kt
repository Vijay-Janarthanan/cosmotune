package com.cosmotune.music.data.canvas

import com.cosmotune.video.model.AudioCodec
import com.cosmotune.video.model.AudioTrackKind
import com.cosmotune.video.model.Delivery
import com.cosmotune.video.model.StreamSet
import com.cosmotune.video.model.VideoCodec
import com.cosmotune.video.source.VideoSourceError
import com.cosmotune.video.source.newpipe.NewPipeVideoSource
import com.opencanvas.core.models.OpenCanvasResolution
import com.opencanvas.core.OpenCanvas
import com.opencanvas.core.stream.AudioStream
import com.opencanvas.core.stream.InnerTubeBackend
import com.opencanvas.core.stream.StreamBackend
import com.opencanvas.core.stream.StreamInfo
import com.opencanvas.core.stream.isMediaStreamExpired
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** The silent picture must work with both hosts' progressive MP4 decoders. */
internal fun StreamSet.canvasVideo(
    resolution: OpenCanvasResolution,
    now: Long,
    failedUrl: String? = null,
): StreamInfo? {
    if (isExpired(now)) return null
    val formats = if (failedUrl != null) muxed + videoOnly else videoOnly + muxed
    val video = formats.filter {
        it.delivery != Delivery.HLS && it.codec == VideoCodec.H264 && it.mimeType.startsWith("video/mp4") &&
            it.url != failedUrl && it.url.startsWith("https://") && !isMediaStreamExpired(it.url, now) &&
            it.height in 1..resolution.maxHeight && it.width <= (resolution.maxWidth ?: Int.MAX_VALUE)
    }.maxByOrNull { it.height } ?: return null
    return StreamInfo(video.url, durationMs ?: 0L, video.width, video.height, requestHeaders)
}

/** If opening a song video fails, ask once for a smaller rendition of that exact video. Keep the audio and map. */
suspend fun recoverCanvasStream(
    videoId: String?,
    failedUrl: String,
    resolve: suspend (String, OpenCanvasResolution) -> StreamInfo? = OpenCanvas::freshVideoStream,
): StreamInfo? {
    if (videoId.isNullOrBlank()) return null
    return try {
        withContext(Dispatchers.IO) {
            withTimeoutOrNull(8_000L) { resolve(videoId, OpenCanvasResolution.LOW_360P) }
        }?.takeIf { it.url != failedUrl && it.url.startsWith("https://") && !isMediaStreamExpired(it.url) }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }
}

/** Keep the active pick's session and timing while replacing just its expired or refused picture. */
suspend fun refreshCanvasVideo(
    canvas: CanvasArtwork,
    failedUrl: String,
    resolution: OpenCanvasResolution = OpenCanvasResolution.LOW_360P,
): StreamInfo? = withContext(Dispatchers.IO) {
    val selected = canvas.selection
    if (selected != null && !selected.current) return@withContext null
    if (selected?.usedSession != true) {
        recoverCanvasStream(canvas.videoId, failedUrl) { id, _ ->
            OpenCanvas.freshVideoStream(id, resolution)
        }?.let { return@withContext it }
    }
    selected?.stream(resolution, failedUrl)
}

/** Share one anonymous Video lookup between timing and picture when the normal backend
 * has no compatible format. Do not send account credentials or retry a verification prompt. */
internal class CanvasStreamBackend(
    private val primary: StreamBackend = InnerTubeBackend.visionOs(),
    private val now: () -> Long = System::currentTimeMillis,
    private val streams: suspend (String) -> StreamSet = NewPipeVideoSource()::streams,
) : StreamBackend by primary {
    private class Entry {
        val lock = Mutex()
        var formats: StreamSet? = null
        var until = 0L
    }

    private val entries = LinkedHashMap<String, Entry>()
    @Volatile private var blockedUntil = 0L
    val verificationRequired: Boolean get() = now() < blockedUntil

    override fun forget(videoId: String) {
        primary.forget(videoId)
        synchronized(entries) { entries.remove(videoId) }
    }

    private suspend fun formats(id: String): StreamSet? {
        val entry = synchronized(entries) {
            entries.getOrPut(id) { Entry() }.also {
                if (entries.size > 16) entries.remove(entries.keys.first())
            }
        }
        return entry.lock.withLock {
            val time = now()
            if (time < entry.until && entry.formats?.isExpired(time) != true) return@withLock entry.formats
            if (time < blockedUntil) return@withLock null
            val result = try {
                withTimeoutOrNull(6_000L) { streams(id) }?.takeUnless { it.isExpired(now()) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: VideoSourceError.BotCheck) {
                blockedUntil = now() + 120_000L
                null
            } catch (_: Exception) {
                null
            }
            entry.formats = result
            entry.until = now() + if (result == null) 15_000L else 90_000L
            result
        }
    }

    private fun usable(url: String) = url.startsWith("https://") && !isMediaStreamExpired(url, now())

    private suspend fun <T> preferred(request: suspend () -> T?): T? = try {
        request()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: java.io.IOException) {
        null
    }

    override suspend fun resolveVideo(videoId: String, resolution: OpenCanvasResolution): StreamInfo? {
        preferred { primary.resolveVideo(videoId, resolution) }?.takeIf { usable(it.url) }?.let { return it }
        return formats(videoId)?.canvasVideo(resolution, now())
    }

    override suspend fun resolveAudio(videoId: String): AudioStream? {
        preferred { primary.resolveAudio(videoId) }?.takeIf { usable(it.url) }?.let { return it }
        val set = formats(videoId) ?: return null
        val duration = set.durationMs ?: 0L
        set.muxed.filter {
            it.hasAudio && it.delivery != Delivery.HLS && it.mimeType.startsWith("video/mp4") && usable(it.url)
        }.minByOrNull { it.bitrate }?.let {
            return AudioStream(it.url, set.requestHeaders, duration, it.contentLength ?: 0L)
        }
        val audio = set.audio.filter {
            it.delivery != Delivery.HLS && it.codec == AudioCodec.AAC && it.mimeType.startsWith("audio/mp4") &&
                usable(it.url) && (it.trackKind == AudioTrackKind.ORIGINAL || it.trackKind == AudioTrackKind.UNKNOWN)
        }.minByOrNull { it.bitrate } ?: return null
        return AudioStream(audio.url, set.requestHeaders, duration, audio.contentLength ?: 0L)
    }
}
