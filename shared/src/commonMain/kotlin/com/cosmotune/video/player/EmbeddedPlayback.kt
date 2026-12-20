package com.cosmotune.video.player

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlin.concurrent.Volatile

/** One fallback attempt per native load. Only the active on-screen host consumes commands.
 * The browser gets an opaque video id and playback options, never source URLs, cookies or headers. */
class EmbeddedPlayback internal constructor(
    val videoId: String,
    startMs: Long,
    internal val cause: VideoUiError,
    private val report: (EmbeddedPlayback, PlayerStatus, Boolean, Long, Long) -> Unit,
) {
    sealed interface Command {
        data object Toggle : Command
        data object Pause : Command
        data object Replay : Command
        data class Seek(val ms: Long) : Command
        data class Mute(val muted: Boolean) : Command
        data class Speed(val rate: Float) : Command
    }

    private val requests = MutableSharedFlow<Command>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val commands = requests.asSharedFlow()
    internal fun send(command: Command) { requests.tryEmit(command) }

    @Volatile var positionMs: Long = startMs
        internal set
    @Volatile var playWhenReady: Boolean = true
        internal set

    /** Public IFrame API error code, never a URL or response body. */
    @Volatile internal var errorCode: Int? = null
        private set

    fun update(status: PlayerStatus, playing: Boolean, position: Long, duration: Long) {
        report(this, status, playing, position, duration)
    }
    fun failed(code: Int? = null) {
        errorCode = code
        update(PlayerStatus.ERROR, false, positionMs, 0L)
    }

    // The host has gone away. Keep the resume intent for a move to fullscreen or a tap on the mini player.
    fun detached() = update(PlayerStatus.IDLE, false, positionMs, 0L)
}
