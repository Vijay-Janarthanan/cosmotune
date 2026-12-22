package com.cosmotune.music.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.cosmotune.music.MainActivity
import com.cosmotune.music.data.Http
import com.cosmotune.music.data.innertube.StreamResolver
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.sources.SourceResolver
import com.cosmotune.music.data.sources.SourceStream
import com.cosmotune.music.data.sources.TrackMatcher
import com.cosmotune.music.download.Downloads
import com.cosmotune.music.playback.ChunkedDataSource
import com.cosmotune.music.playback.StreamChoice
import com.cosmotune.ui.home.PREVIEW_DURATION_MS
import com.cosmotune.ui.home.PreviewAudio
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

class PreviewTile : TileService() {
    @Suppress("DEPRECATION")
    override fun onClick() {
        super.onClick()
        unlockAndRun {
            val intent = Intent(this, MainActivity::class.java).setAction(ACTION)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            } else startActivityAndCollapse(intent)
        }
    }

    companion object {
        const val ACTION = "com.cosmotune.music.action.PREVIEW"
        val pending = MutableStateFlow(false)

        fun consume(context: Context, intent: Intent?) {
            if (intent?.action != ACTION) return
            intent.action = null
            com.cosmotune.ui.settings.cosmoLookSettings(context).setMode(com.cosmotune.design.AppMode.MUSIC)
            pending.value = true
        }
    }
}

/** Only a failed start is eligible. Never restart an audible preview, a dismissed feed or a loss of focus. */
internal suspend fun previewWithRecovery(
    song: Song,
    report: (String) -> Unit,
    attempt: suspend (alternate: Boolean, started: () -> Unit) -> Unit,
) {
    var started = false
    for (alternate in listOf(false, true)) {
        try {
            attempt(alternate) { started = true }
            return
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            currentCoroutineContext().ensureActive()
            report(generateSequence<Throwable>(failure) { it.cause }.take(4).joinToString(" / ") { it.javaClass.simpleName })
            if (alternate || started || song.isVideo || song.title.isBlank() || song.artist.isBlank()) throw failure
        }
    }
}

/** A single clipped item. This player never writes the real session's queue, history or resume point. */
@androidx.annotation.OptIn(UnstableApi::class)
internal class PhonePreviewAudio(private val context: Context) : PreviewAudio {
    override suspend fun play(song: Song, paused: () -> Boolean, onPosition: (Long) -> Unit) {
        var previous: String? = null
        previewWithRecovery(song, { android.util.Log.w("CosmoPreview", it) }) { alternate, started ->
            val stream = withContext(Dispatchers.IO) {
                withTimeoutOrNull(9_000L) {
                    if (alternate) {
                        // Use the same recording matcher as a normal unavailable track, never an arbitrary search hit.
                        SourceResolver.standInFor(TrackMatcher.targetOf(song))?.takeIf { it.url != previous }
                    } else {
                        Downloads.verifiedSavedUri(song.videoId)?.let { SourceStream(it) }
                            ?: StreamChoice.of(song.videoId)
                            ?: StreamResolver.resolve(song.videoId).let { SourceStream(it, headers = StreamResolver.mediaHeadersFor(it)) }
                    }
                }
            } ?: throw java.io.IOException("No playable preview")
            previous = stream.url
            playClip(stream, paused, onPosition, started)
        }
    }

    private suspend fun playClip(stream: SourceStream, paused: () -> Boolean, onPosition: (Long) -> Unit, started: () -> Unit) {
        val http = OkHttpDataSource.Factory(com.cosmotune.music.data.innertube.PlaybackRoutes.calls).setDefaultRequestProperties(stream.headers)
        val mediaSource = DefaultMediaSourceFactory(DefaultDataSource.Factory(context.applicationContext,
            ChunkedDataSource.Factory(http, 512L * 1024L)))
        val player = ExoPlayer.Builder(context.applicationContext).setMediaSourceFactory(mediaSource).build()
        try {
            player.setAudioAttributes(AudioAttributes.DEFAULT, true)
            player.setHandleAudioBecomingNoisy(true)
            player.setMediaItem(MediaItem.Builder().setUri(stream.url).setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder().setEndPositionMs(PREVIEW_DURATION_MS).build()
            ).build())
            player.prepare()
            var held = paused()
            player.playWhenReady = !held
            while (player.playbackState != Player.STATE_ENDED) {
                player.playerError?.let { throw it }
                val next = paused()
                if (held != next) {
                    held = next
                    player.playWhenReady = !held
                }
                if (!held && !player.playWhenReady) {
                    started() // Audio focus or a disconnected headset interrupted playback. Do not override it.
                    error("Preview interrupted")
                }
                if (player.isPlaying || player.currentPosition > 0) started()
                onPosition(player.currentPosition)
                delay(100L)
            }
        } finally {
            player.release()
        }
    }
}
