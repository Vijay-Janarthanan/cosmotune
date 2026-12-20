package com.cosmotune.video.graph

import com.cosmotune.video.settings.needsBackgroundWork
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import com.cosmotune.ui.theme.LocalCosmoShell
import com.cosmotune.video.account.InnerTubeVideoAccount
import com.cosmotune.video.downloads.desktop.DesktopDownloadController
import com.cosmotune.video.feed.RefreshLimitedFeed
import com.cosmotune.video.feed.SubscriptionFeedEngine
import com.cosmotune.video.feed.rss.OkHttpFeedFetcher
import com.cosmotune.video.library.FileLibraryFiles
import com.cosmotune.video.library.LibraryPlatform
import com.cosmotune.video.library.VideoLibraryStore
import com.cosmotune.video.library.videoLibraryDir
import com.cosmotune.video.player.controller.VideoPlayerController
import com.cosmotune.video.player.desktop.DesktopVideoEngine
import com.cosmotune.media.segments.DeArrowClient
import com.cosmotune.media.segments.RydClient
import com.cosmotune.video.segments.SegmentPolicy
import com.cosmotune.media.segments.SponsorBlockClient
import com.cosmotune.media.segments.WebServicesHttp
import com.cosmotune.video.select.StreamSelector
import com.cosmotune.video.settings.VideoSettingsStore
import com.cosmotune.video.shorts.ShortsQueueEngine
import com.cosmotune.video.signed.SignedVideoSource
import com.cosmotune.video.source.VideoSource
import com.cosmotune.video.source.newpipe.NewPipeVideoSource
import com.cosmotune.video.ui.VideoHostLinks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
actual fun rememberVideoGraph(links: VideoHostLinks): VideoGraph {
    AttachHostLinks(DesktopVideoProcess.relay, links)
    val graph = DesktopVideoProcess.graph
    val modes = LocalCosmoShell.current?.settings?.mode
    SideEffect { DesktopVideoProcess.audio?.watch(modes) }
    PauseMusicWhileVideoPlays(graph.playback, links)
    return graph
}

/**
 * Audio is exclusive across the two modes (the controller's ruling): the desktop host calls this when Music starts playing while
 * Video is drawn (the system's media controls can start it), and a video that plays stops. Nothing happens before the graph is
 * built (no video can be playing then).
 */
fun stopVideoForMusic() {
    DesktopVideoProcess.audio?.musicStarted()
}

/**
 * The same graph for desktop code that drives Video's player away from its page: a room plays its videos in this player, on every
 * device its own. With [build] false it answers null until something has built the graph (the audio wiring is its last step), so
 * asking does not start Video's player.
 */
fun desktopVideoGraph(build: Boolean = true): VideoGraph? =
    if (build || DesktopVideoProcess.audio != null) DesktopVideoProcess.graph else null

/**
 * The desktop's new-video alerts: a little after start and then every hour, while a bell is on for some channel, the feed is read and
 * the new uploads are handed to [notify] (the tray's message). The settings file is peeked first, so Video's graph is built only when
 * a bell is on. Call once.
 */
fun watchNewUploads(notify: (title: String, text: String) -> Unit) {
    DesktopVideoProcess.watchUploads(notify)
}

/** The desktop's graph: built on first use, then shared by every visit to Video. */
private object DesktopVideoProcess {
    val relay = HostLinksRelay()

    /** Every long-lived job of Video mode (the stores' writes, the feed, the player's ticks, the downloads): one per process. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val clock: () -> Long = System::currentTimeMillis

    /** The two modes' audio, once the graph is built. */
    @Volatile
    var audio: ModeAudio? = null
        private set

    val graph: VideoGraph by lazy { build() }

    private var watching = false

    @Synchronized
    fun watchUploads(notify: (String, String) -> Unit) {
        if (watching) return
        watching = true
        scope.launch {
            kotlinx.coroutines.delay(UPLOAD_FIRST_MS)
            while (true) {
                val wanted = runCatching {
                    if (audio != null) graph.settings.settings.value.needsBackgroundWork()
                    else com.cosmotune.video.settings.settingsNeedBackgroundWork(FileLibraryFiles(videoLibraryDir(LibraryPlatform.Desktop)))
                }.getOrDefault(false)
                if (wanted) {
                    val items = runCatching { com.cosmotune.video.alerts.checkNewUploads(graph) }.getOrDefault(emptyList())
                    com.cosmotune.video.feed.UploadAlerts.text(items)?.let { (title, text) -> notify(title, text) }
                    runCatching { com.cosmotune.video.alerts.runAutoBackupIfDue(graph, com.cosmotune.video.alerts.FileBackupFolder.desktop()) }
                }
                kotlinx.coroutines.delay(UPLOAD_EVERY_MS)
            }
        }
    }

    private const val UPLOAD_FIRST_MS = 3 * 60_000L
    private const val UPLOAD_EVERY_MS = 60 * 60_000L

    // One slot per line, a blank line between slots: the wiring task replaces its lines, the Shorts task only its own.
    private fun build(): VideoGraph {
        val files = FileLibraryFiles(videoLibraryDir(LibraryPlatform.Desktop))
        val agent = WebServicesHttp.userAgent(System.getProperty("cosmotune.version") ?: FALLBACK_VERSION)

        // Signed in, the watch page, comments and playlists use the one session; NewPipe stays the anonymous way and the fallback.
        val source = SignedVideoSource(NewPipeVideoSource(clock), clock)

        val library = VideoLibraryStore(files, scope, clock)

        val settings = VideoSettingsStore(files, scope)

        val segments = SponsorBlockClient(clock = clock, userAgent = agent)

        val branding = DeArrowClient(clock = clock, userAgent = agent)

        val votes = RydClient(clock = clock, userAgent = agent)

        val feed = RefreshLimitedFeed(SubscriptionFeedEngine(library, source, OkHttpFeedFetcher(), files, settings, scope, clock), library, clock)

        val downloads = DesktopDownloadController(source, settings, scope, segments)

        val metered = { false }   // Y-16 replaces this line (a computer is never on a metered connection here: it stays)

        val engine = DesktopVideoEngine.shared
        val playback = VideoPlayerController(source, engine, library, settings, segments, StreamSelector(), SegmentPolicy, metered, scope, embeddedEnabled = true, clock = clock)

        val surface = engine

        val music = HostMusicBridge(relay.links)   // Y-16 replaces this line (the host's bridge: it stays)

        val shorts = ShortsQueueEngine(source, feed, library, settings)

        // The listener's own YouTube data, on the sign-in Music holds (one per process).
        val account = InnerTubeVideoAccount.shared

        wire(library, settings, source, playback)
        return VideoGraph(
            source = source, library = library, settings = settings, segments = segments, branding = branding, votes = votes,
            feed = feed, downloads = downloads, playback = playback, surface = surface, music = music, metered = metered,
            shorts = shorts, account = account,
        )
    }

    /**
     * What the graph needs besides its slots: the source follows the region settings (the device's by default); the stores are
     * written out when the application ends (a change younger than 500 ms would be lost otherwise); the two modes' audio is exclusive.
     */
    private fun wire(library: VideoLibraryStore, settings: VideoSettingsStore, source: VideoSource, playback: VideoPlayerController) {
        val device = Locale.getDefault()
        scope.followRegion(settings, source, device.country, device.language)
        scope.followSmoothness(settings, playback.engine)
        scope.followAudio(settings, playback.engine)
        scope.prepareVideoStart(source)
        Runtime.getRuntime().addShutdownHook(
            Thread({
                runCatching { library.flush() }
                runCatching { settings.flush() }
            }, "cosmotune-video-flush"),
        )
        // An output going away pauses playing video, as it does music; one coming back never starts it.
        scope.launch {
            com.cosmotune.music.playback.AudioRouteEvents.changes.collect { change ->
                val playing = playback.engine.snapshot.value.playing
                if (com.cosmotune.music.playback.AudioRoutePolicy.decide(change, playing).action == com.cosmotune.music.playback.RouteAction.PAUSE) playback.engine.pause()
            }
        }
        audio = ModeAudio(playback, scope)
        // The sleep timer pauses this player too, when it holds a video (mpv keeps its pause across files, so pausing an
        // idle player would leave the next video starting paused).
        com.cosmotune.ui.sleep.SleepPausers.add { if (sleepPauses(playback.engine.snapshot.value.status)) playback.engine.pause() }
        // The desktop's Space key plays or pauses this player in Video and Watch, only with a video loaded, never building it.
        com.cosmotune.ui.components.ModePlayPause.video = {
            val snapshot = playback.engine.snapshot.value
            when {
                snapshot.playing -> { playback.engine.pause(); true }
                snapshot.status == com.cosmotune.video.player.PlayerStatus.READY ||
                    snapshot.status == com.cosmotune.video.player.PlayerStatus.BUFFERING -> { playback.engine.play(); true }
                else -> false
            }
        }
    }

    /** The version the desktop application reports when it was started without one (as its settings footer and update check do). */
    private const val FALLBACK_VERSION = "1.0.0"
}

/** Whether the sleep timer should pause Video's player in [status]: only while it holds a video. */
internal fun sleepPauses(status: com.cosmotune.video.player.PlayerStatus): Boolean =
    status == com.cosmotune.video.player.PlayerStatus.LOADING || status == com.cosmotune.video.player.PlayerStatus.READY ||
        status == com.cosmotune.video.player.PlayerStatus.BUFFERING
