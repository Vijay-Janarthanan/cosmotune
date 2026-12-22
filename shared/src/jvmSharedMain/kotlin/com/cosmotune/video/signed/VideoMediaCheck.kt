package com.cosmotune.video.signed

import com.cosmotune.music.data.Http
import com.cosmotune.video.model.StreamSet
import com.cosmotune.video.player.net.GooglevideoRequests
import com.cosmotune.video.source.VideoProxy
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Authenticator
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response

/**
 * A successful player response can contain a whole ladder of freshly refused links.
 * Check one progressive video before it wins the source race and cancels other candidates.
 * Only a definitive refusal disqualifies it. An inconclusive check leaves the decoder in charge.
 */
internal class VideoMediaCheck(
    private val status: suspend (Request) -> Int? = ::mediaStatus,
) {
    suspend fun usable(set: StreamSet): StreamSet? {
        suspend fun refused(address: String): Boolean {
            if (!address.startsWith("https://") || !GooglevideoRequests.isVideoplayback(address)) return false
            val request = Request.Builder().url(address).apply {
                for ((name, value) in set.requestHeaders) {
                    if (name.lowercase() in PUBLIC_HEADERS) header(name, value)
                }
            }.header("Range", "bytes=0-511").header("Accept-Encoding", "identity").build()
            return when (status(request)) {
                401, 403, 404, 410 -> true
                else -> false
            }
        }

        val split = set.videoOnly.firstOrNull()
        if (split != null && !refused(split.url)) return set
        // A separate combined stream can still be available, particularly for music videos.
        val combined = set.muxed.firstOrNull()
        if (combined != null && !refused(combined.url)) {
            return if (split == null) set else set.copy(videoOnly = emptyList(), audio = emptyList())
        }
        return if (set.hlsUrl == null) null else set.copy(videoOnly = emptyList(), audio = emptyList(), muxed = emptyList())
    }

    companion object {
        private val PUBLIC_HEADERS = setOf("user-agent", "origin", "referer")
    }
}

private val probeClient by lazy {
    Http.transportClient.newBuilder()
        .proxySelector(VideoProxy.selector)
        .proxyAuthenticator(Authenticator.NONE)
        .followRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(1500, TimeUnit.MILLISECONDS)
        .build()
}

private suspend fun mediaStatus(request: Request): Int? = suspendCancellableCoroutine { continuation ->
    val call = probeClient.newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resume(null)
        override fun onResponse(call: Call, response: Response) {
            val status = response.use { it.code }
            continuation.resume(status)
        }
    })
}
