package com.cosmotune.video.host

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import com.cosmotune.desktop.DesktopWatch
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.watch.WatchPlayerState
import com.cosmotune.watch.WatchPlayerStatus
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * What Video or Watch plays, for the tray, its menu, the mini player and the system's media controls: the video and its channel (the
 * film or episode, and which one), its picture, and where it is. [jumps] counts the seeks, which the system has to be told about.
 */
data class DesktopVideoNow(
    val id: String,
    val title: String,
    val channel: String,
    val thumbnailUrl: String?,
    val playing: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val speed: Float = 1f,
    val jumps: Int = 0,
)

/**
 * The tray, its menu, the mini player and the media keys follow Video and Watch while one of them is on and Music is not playing
 * (Music keeps them while it plays): Play and Pause, Next and Previous then drive that player.
 */
object DesktopVideoTray {
    private fun playback() = com.cosmotune.video.graph.desktopVideoGraph(build = false)?.playback

    /** Watch's player, only where it was built: asking for it must not start it. */
    private fun watch() = if (DesktopWatch.playerBuilt) DesktopWatch.playerOrNull()?.takeIf { on(it.state.value.status) } else null

    private fun on(status: WatchPlayerStatus) =
        status == WatchPlayerStatus.PLAYING || status == WatchPlayerStatus.PAUSED || status == WatchPlayerStatus.BUFFERING

    @Volatile private var musicPlayedLast = false

    /**
     * The video, film, episode or channel the controls belong to, or null when they are Music's: while it plays ([musicPlaying]), and
     * after it was paused, until a video plays. A video left paused never takes them from the song that was paused after it.
     */
    fun now(musicPlaying: Boolean): DesktopVideoNow? {
        val video = if (musicPlaying) null else loaded()
        musicPlayedLast = playedLast(musicPlayedLast, musicPlaying, video?.playing == true)
        return video.takeUnless { musicPlayedLast }
    }

    /** Whether Music was the last to play, from what it was [before] and what plays at this moment. */
    internal fun playedLast(before: Boolean, musicPlaying: Boolean, videoPlaying: Boolean): Boolean = musicPlaying || (before && !videoPlaying)

    private fun loaded(): DesktopVideoNow? {
        watch()?.let { p ->
            val snapshot = p.engine.snapshot.value
            return watchNow(p.state.value, snapshot.playing, p.engine.positionMs(), snapshot.durationMs, snapshot.speed)
        }
        val p = playback() ?: return null
        val s = p.state.value
        val item = s.item ?: return null
        if (s.status == PlayerStatus.IDLE || s.status == PlayerStatus.ENDED || s.status == PlayerStatus.ERROR) return null
        return DesktopVideoNow(item.id, item.title, item.channelName.orEmpty(), item.thumbnailUrl, s.playing, p.positionMs(), s.durationMs, s.speed)
    }

    /** What Watch plays, in the same words as its own player: the title, and under it the episode when there is one. */
    internal fun watchNow(state: WatchPlayerState, playing: Boolean, positionMs: Long, engineDurationMs: Long, speed: Float): DesktopVideoNow? {
        val title = state.summary?.name ?: return null
        return DesktopVideoNow(
            id = "watch:" + (state.target?.key?.value ?: title), title = title, channel = state.subtitleLine.orEmpty(),
            thumbnailUrl = state.summary?.run { posterUrl ?: backdropUrl }, playing = playing,
            positionMs = if (state.isLive) 0L else positionMs,
            durationMs = if (state.isLive) 0L else state.durationMs.takeIf { it > 0 } ?: engineDurationMs, speed = speed,
        )
    }

    /** [next] with the seeks counted: a place more than a second and a half from where [last] would have played on to in [elapsedMs]. */
    internal fun counted(last: DesktopVideoNow?, next: DesktopVideoNow, elapsedMs: Long): DesktopVideoNow {
        if (last == null || last.id != next.id) return next
        val expected = last.positionMs + if (last.playing) (elapsedMs * last.speed).toLong() else 0L
        // Stopped, or starting again, part-way through the second: anything up to having played it all is no seek.
        val low = if (next.playing && last.playing) expected else last.positionMs
        val high = if (next.playing || last.playing) maxOf(expected, last.positionMs + (elapsedMs * next.speed).toLong()) else expected
        val off = if (next.positionMs < low) low - next.positionMs else if (next.positionMs > high) next.positionMs - high else 0L
        return next.copy(jumps = last.jumps + if (abs(off) > SEEK_MS) 1 else 0)
    }

    private const val SEEK_MS = 1_500L

    fun active(musicPlaying: Boolean): Boolean = now(musicPlaying) != null

    fun playPause() = onUi { watch()?.let { if (it.engine.snapshot.value.playing) it.engine.pause() else it.engine.play() } ?: playback()?.togglePlayPause() }
    fun play() { if (loaded()?.playing == false) playPause() }
    fun pause() { if (loaded()?.playing == true) playPause() }
    fun seekTo(ms: Long) = onUi { watch()?.engine?.seekTo(ms) ?: playback()?.seekTo(ms) }
    fun next() = onUi { watch()?.playNextEpisode() ?: playback()?.playNext() }
    /** Watch has no list to go back in, so Previous starts what plays again. */
    fun previous() = onUi { watch()?.let { if (!it.state.value.isLive) it.engine.seekTo(0) } ?: playback()?.playPrevious() }

    /** The media keys arrive on the system's own threads. */
    private fun onUi(work: () -> Unit) { if (java.awt.EventQueue.isDispatchThread()) work() else java.awt.EventQueue.invokeLater(work) }
}

/** [DesktopVideoTray.now] as state, read once a second (the tray and the mini player need no finer step). */
@Composable
fun rememberDesktopVideoNow(musicPlaying: Boolean): State<DesktopVideoNow?> = produceState<DesktopVideoNow?>(null, musicPlaying) {
    var readAt = System.nanoTime()
    while (true) {
        val at = System.nanoTime()
        value = DesktopVideoTray.now(musicPlaying)?.let { DesktopVideoTray.counted(value, it, (at - readAt) / 1_000_000) }
        readAt = at
        delay(1_000)
    }
}
