package com.cosmotune.video.player.android

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.cosmotune.video.player.net.GooglevideoRequests

/**
 * Media3's own retries, less one kind: a YouTube address that was refused (403) stays refused, so asking for it three more times
 * only keeps the viewer waiting some five seconds. It is reported at once, and the engine asks for new addresses.
 */
@OptIn(UnstableApi::class)
class RefusalAwareLoadErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (isRefusal(loadErrorInfo.exception)) C.TIME_UNSET else super.getRetryDelayMsFor(loadErrorInfo)

    private fun isRefusal(error: Throwable): Boolean {
        val refused = generateSequence(error) { it.cause }.take(CAUSE_DEPTH).filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
        return refused?.responseCode == 403 && GooglevideoRequests.isVideoplayback(refused.dataSpec.uri.toString())
    }

    private companion object {
        const val CAUSE_DEPTH = 8
    }
}
