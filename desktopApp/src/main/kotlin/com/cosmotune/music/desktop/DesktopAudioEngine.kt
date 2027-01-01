package com.cosmotune.music.desktop

import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.settings.AutomixPerformanceMode
import com.cosmotune.music.data.settings.MixBlend
import com.cosmotune.music.data.settings.SmartAnalysis
import com.cosmotune.music.data.settings.TrackAnalysisState
import com.cosmotune.music.data.settings.TransitionWindow
import com.cosmotune.music.data.innertube.StreamResolver
import com.cosmotune.music.playback.EqCurve
import com.cosmotune.music.playback.smart.TransitionAudition
import com.cosmotune.music.playback.recovery.NetworkOutage
import com.cosmotune.music.playback.recovery.PlaybackFailureKind
import com.cosmotune.music.playback.recovery.PlaybackProgressWatchdog
import com.cosmotune.music.playback.recovery.PlaybackReconnectStatus
import com.cosmotune.music.playback.TransitionFilter
import com.cosmotune.music.playback.smart.CrossfadeMode
import com.cosmotune.music.playback.smart.TransitionPlan
import com.cosmotune.music.playback.smart.TransitionStyle
import com.cosmotune.music.playback.smart.TransitionTrackInfo
import com.cosmotune.music.playback.smart.echoTailSeconds
import com.cosmotune.music.playback.smart.planTransition
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil

/** Playback, decoded here rather than behind JavaFX. */
/**
 * Interleaved samples the blend has fed the incoming decoder, as that track's own elapsed time.
 *
 * A crossfade plays the incoming track underneath the outgoing one for the whole fade, so by the
 * time it becomes current it is already seconds in. Reporting its start instead left the scrubber
 * and the lyrics a fade-length behind the audio — words arriving late, fixable only by dragging
 * the scrubber.
 */
/** What the player says about a song no source can play. */
private const val UNAVAILABLE_MESSAGE = "This song isn't available"
private const val SKIPPING_MESSAGE = "This song isn't available — skipping"

internal fun blendElapsedUs(samples: Long, channels: Int, sampleRate: Int): Long {
    if (sampleRate <= 0 || channels <= 0 || samples <= 0L) return 0L
    return (samples / channels) * 1_000_000L / sampleRate
}

class DesktopPlaybackEngine(
    private val onEnded: () -> Unit,
    private val onCrossfaded: (Song) -> Unit = {},
    /**
     * Moves the queue past a song no source can play, without the end-of-song bookkeeping (a scrobble, the sleep
     * timer) of [onEnded]; false when there is nothing to move on to.
     */
    private val onUnavailable: () -> Boolean = { false },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(DesktopPlaybackState())
    val state: StateFlow<DesktopPlaybackState> = _state.asStateFlow()

    // The computer stays awake while something plays (DesktopKeepAwake).
    private val keepAwakeJob = scope.launch {
        var playing = false
        state.collect { snapshot -> if (snapshot.isPlaying != playing) { playing = snapshot.isPlaying; DesktopKeepAwake.playing(playing) } }
    }

    private val podioSkipper = com.cosmotune.podio.PodioSkipper()
    private val skipLibrary by lazy { com.cosmotune.podio.PodioLibrary(com.cosmotune.podio.PodioLibrary.desktopFile()) }

    // Episode progress belongs to playback, not to whichever page is currently visible.
    private val podioProgressJob = scope.launch {
        var tracker: com.cosmotune.podio.PodioProgressTracker? = null
        try {
            state.collect { snapshot ->
                if (snapshot.song?.videoId?.startsWith("podio:episode:") == true && tracker == null) {
                    tracker = runCatching { com.cosmotune.podio.PodioProgressTracker(com.cosmotune.podio.PodioLibrary(com.cosmotune.podio.PodioLibrary.desktopFile())) }.getOrNull()
                }
                tracker?.observe(snapshot.song?.videoId, snapshot.positionMs, snapshot.isPlaying, snapshot.isLoading, snapshot.durationMs)
                // A show's own intro and outro lengths (its settings sheet) are skipped as it plays.
                if (tracker != null) skipLibrary.let { library ->
                    podioSkipper.check(library, snapshot.song?.videoId, snapshot.positionMs, snapshot.durationMs, snapshot.isPlaying && !snapshot.isLoading)?.let(::seekTo)
                }
            }
        } finally {
            val snapshot = state.value
            tracker?.observe(snapshot.song?.videoId, snapshot.positionMs, snapshot.isPlaying, snapshot.isLoading, snapshot.durationMs)
            tracker?.close()
        }
    }

    private val sink = DesktopAudioSink()

    /** Automix's evidence. */
    private val analyzer = DesktopTrackAnalyzer(
        performance = { automixPerformance },
        // Automix is off in a party, so whatever was queued for it before the party began is
        // dropped rather than run to completion.
        stopped = { DesktopListenTogether.state.value.inParty },
    )
    private val commands = ConcurrentLinkedQueue<Command>()
    private val running = AtomicBoolean(true)
    private val mixWatchdog = DesktopMixWatchdog()

    // The output sheet changes the persisted mixer directly. Observe that single source of truth
    // here so both the shared main-player sheet and the desktop settings dialog move the live
    // stream, on Windows and Linux alike.
    private var observedOutputDevice = DesktopAudioDevices.selected.value
    private val outputDeviceJob = scope.launch {
        DesktopAudioDevices.selected.collect { selected ->
            if (selected != observedOutputDevice) {
                observedOutputDevice = selected
                commands += Command.Reconfigure
            }
        }
    }
    // SponsorBlock in YouTube podcast episodes (Player options > Skip sponsors in podcasts).
    private val podioSponsorJob = com.cosmotune.podio.PodioSponsorSkip.watch(scope, { com.cosmotune.settings.Extras.settings.podioSkipSponsors.value },
        { _state.value.let { it.song?.videoId to it.positionMs } }, ::seekTo)
    // Aâ€“B repeat (Player menu > Bookmarks): back to A each time the song reaches B.
    private val abLoopJob = scope.launch {
        com.cosmotune.settings.Extras.settings.abLoop.collectLatest { loop ->
            if (loop?.endMs == null) return@collectLatest
            while (isActive) {
                val shown = _state.value
                loop.seekTarget(shown.song?.videoId, shown.positionMs)?.let(::seekTo)
                delay(100)
            }
        }
    }
    private val outputModeJob = scope.launch {
        var previous = DesktopOutputMode.direct.value
        DesktopOutputMode.direct.collect { selected ->
            if (selected != previous) { previous = selected; commands += Command.Reconfigure }
        }
    }

    init {
        // Windows' endpoint watcher bumps the same signal from the OS's own push; Linux asks the
        // kernel on a poll — see [DesktopLinuxAudioWatcher]. A device change reconfigures a
        // playing line only when the line was opened on a per-device mixer that is no longer
        // there; the plain `default` mixer follows the desktop's routing on its own under
        // PipeWire, so it needs no help.
        DesktopLinuxAudioWatcher.ensureStarted()
        scope.launch {
            DesktopOutputMode.dopDevice.collect { if (current?.directDsd == true) commands += Command.Reconfigure }
        }
        scope.launch {
            DesktopOutputMode.nativeDsdDevice.collect { if (current?.directDsd == true) commands += Command.Reconfigure }
        }
        scope.launch {
            DesktopAudioDevices.changes.collect {
                if (DesktopPlatform.isWindows) return@collect // its native side moves the stream itself
                observedOutputDevice.let { chosen ->
                    if (chosen != DesktopAudioDevices.SYSTEM_DEFAULT && !chosen.startsWith("alsa:") && !chosen.startsWith("coreaudio:") &&
                        DesktopAudioDevices.mixerFor(chosen) == null
                    ) {
                        // The stored device is gone: fall back to the system default rather than
                        // leaving playback pointed at a mixer that no longer exists.
                        // Playing music pauses (the speakers are not what the listener chose); paused music stays
                        // paused. Nothing here ever resumes it.
                        val decision = com.cosmotune.music.playback.AudioRoutePolicy.decide(
                            com.cosmotune.music.playback.RouteChange.CHOSEN_OUTPUT_GONE, playing = !paused)
                        if (decision.action == com.cosmotune.music.playback.RouteAction.PAUSE) pause()
                        DesktopAudioDevices.select(DesktopAudioDevices.SYSTEM_DEFAULT)
                        observedOutputDevice = DesktopAudioDevices.SYSTEM_DEFAULT
                        commands += Command.Reconfigure
                    }
                }
            }
        }
    }

    private var resolveJob: Job? = null
    private var upgradeJob: Job? = null
    private var nextResolveJob: Job? = null
    private var starterPreloadJob: Job? = null

    @Volatile private var playbackSpeed = 1f
    private fun tuningFor(id: String?) = com.cosmotune.settings.Extras.settings.playbackTuningFor(id, playbackSpeed)
    private fun pureAudio() = com.cosmotune.settings.Extras.settings.pureAudioFor(current?.song?.videoId)
    // Latched once per audio block so the gain, effects and time processors agree for that block.
    private var bypassProcessing = false
    private var blendTuning = com.cosmotune.settings.SongPlaybackTuning()
    private fun audibleTuning(): com.cosmotune.settings.SongPlaybackTuning {
        // The sound effects follow the song heard now, which may have one of its own (Player options, For this song).
        com.cosmotune.settings.Extras.settings.playingSongId = current?.song?.videoId
        return if (fadeRemaining > 0 && !pureAudio()) blendTuning else tuningFor(current?.song?.videoId)
    }
    val playbackRate: Float get() = audibleTuning().speed
    @Volatile private var volume = 1f
    private val muteResume = com.cosmotune.settings.MuteResume()
    @Volatile private var loudnessNormalization = true

    fun setLoudnessNormalization(enabled: Boolean) { loudnessNormalization = enabled }
    @Volatile private var paused = true
    // Volatile, every one of them: these are set from the UI thread when a setting changes and read
    // from the audio thread on the next block.
    @Volatile private var audioQuality = "HIGH"
    @Volatile private var crossfadeSeconds = 0
    @Volatile private var automixEnabled = false
    /**
     * Whether a manual skip may blend into the next track instead of cutting. When on but neither
     * Automix nor a Crossfade length is set, it still keeps the incoming deck prepared so a skip has
     * something to mix into — see [transitionSecondsFor] and [beginSkipMix].
     */
    @Volatile private var skipMixEnabled = false
    /**
     * Apple-style Automix phrase length in bars: 0 leaves the adaptive planner in
     * charge, 8 or 16 asks the shared planner for a mix of exactly that many bars.
     */
    @Volatile private var automixPhraseBars = 0
    @Volatile private var nextSong: Song? = null

    /** [nextSong]'s downloaded file, when it has one, for its analysis. */
    @Volatile private var nextLocalStream: DesktopStream? = null

    /**
     * The track whose incoming deck is open and ready to blend into, read from outside the audio
     * thread only to answer [beginSkipMix] — a manual skip can only mix when this already names the
     * song being skipped to. It is set when a [Command.Upcoming] lands and cleared once the deck is
     * promoted, flushed or dropped.
     */
    @Volatile private var nextDeckOpenId: String? = null
    internal fun isPreloaded(id: String) = nextDeckOpenId == id && upcoming?.decoder?.hasBufferedAudio == true
    internal fun firstOutputNanos(id: String): Long? =
        current?.takeIf { it.song.videoId == id }?.firstOutputNanos?.takeIf { it > 0 }

    /** Whether a blend is currently running, so a second skip cannot interrupt one at its seam. */
    @Volatile private var blendActive = false
    internal val isBlending: Boolean get() = blendActive

    /**
     * A [nextSong] an addon may serve, not yet resolved: it is held until the transition into it
     * is close, then armed by [armAddonUpcoming].
     */
    private val awaitingArm = java.util.concurrent.atomic.AtomicReference<Song?>(null)
    private var retryingSongId: String? = null

    /**
     * The network outage a song is waiting out, shared in shape with the phone (see [NetworkOutage]).
     * Touched from the audio thread, the resolve coroutines and the UI, so always under [outageLock].
     */
    private val outage = NetworkOutage(now = { System.nanoTime() / 1_000_000L })
    private val outageLock = Any()

    /** Whether an outage is open, read on the audio thread for every published position. */
    @Volatile private var outageOpen = false
    @Volatile private var reconnectJob: Job? = null

    /** Set around the [onEnded] an outage's one skip makes, so the [load] it causes keeps the outage. */
    @Volatile private var outageSkip = false

    /** The run of songs skipped because nothing could play them; see [skipUnavailable]. */
    private val unavailableSkips = com.cosmotune.music.playback.recovery.UnavailableSkips()

    @Volatile private var shortEndRetry: String? = null
    private val progressWatchdog = PlaybackProgressWatchdog(now = { System.nanoTime() / 1_000_000L })

    /** Owned by the audio thread once handed over; never touched from outside. */
    private class Track(
        val song: Song,
        val decoder: DesktopDecodeAhead,
        val stream: DesktopStream,
        /**
         * Where in this track its first rendered sample sits.
         *
         * A `var` because Automix moves it: cueing the incoming track to a downbeat seeks its
         * decoder, and a position published against an unmoved start is short by the whole cue.
         */
        var startUs: Long,
        val dsdTransport: DesktopDsdTransport? = null,
        /** This copy's loudness by song time, for a handover; null unless alignment is on. */
        val alignment: com.cosmotune.audio.AcousticAlignment.Envelope? = null,
    ) {
        val directDsd get() = dsdTransport != null
        var gain = 1f
        var normalizer = com.cosmotune.audio.LoudnessNormalizer()
        var finished = false
        var mixHandoff = false
        var quickPreload = false
        @Volatile var firstOutputNanos = 0L
        var tempo: DesktopTempoBuffer? = null
        var tempoRate = 1.0
        var tempoEaseStep = 0.0
        var tempoEaseEveryFrames = 0L
        var tempoEaseNextFrame = Long.MAX_VALUE
        var tempoOutputFrames = 0L
        /** The stretch has eased out and [tempo] is only playing off what it still held. */
        var tempoDrained = false
        /** Brings this track to the output stream's rate, when the two differ; see [readSource]. */
        var converter: DesktopRateConverter? = null

        /** Back to the decoder at the listener's speed, dropping any beatmatch stretch. */
        fun dropTempo() {
            // The converter's history is from before whatever moved the decoder.
            converter = null
            tempo = null
            tempoRate = 1.0
            tempoEaseStep = 0.0
            tempoEaseNextFrame = Long.MAX_VALUE
            tempoDrained = false
        }
    }

    private sealed interface Command {
        class Start(val track: Track, val playWhenReady: Boolean) : Command
        /** Replaces only the playing deck; a quality upgrade must not discard the prepared next deck. */
        class ReplaceCurrent(val track: Track, val playWhenReady: Boolean, val expected: Track? = null,
            val expectedSeeks: Int? = null, val offsetMs: Long = 0L) : Command
        class Upcoming(val track: Track) : Command
        class PlayPrepared(val track: Track, val play: Boolean) : Command
        /** A better copy of the incoming track, found after it was opened; see [upgradeIncoming]. */
        class ReplaceUpcoming(val track: Track) : Command
        class SeekTo(val millis: Long) : Command
        class Preview(val from: Track, val to: Song, val format: DesktopPcmFormat, val samples: FloatArray,
                      val done: kotlinx.coroutines.CompletableDeferred<Boolean>) : Command
        /** Blend into the already-prepared next track right now, over [fadeSeconds]. */
        class MixNow(val fadeSeconds: Int) : Command
        data object ClearUpcoming : Command
        data object Reconfigure : Command
        data object Flush : Command
    }

    @Volatile private var previewCandidate: Song? = null
    private val joinPreview = object : TransitionAudition.Host {
        override fun canPrepare(join: TransitionAudition.Join): Boolean {
            val from = current ?: return false
            val to = previewCandidate ?: return false
            return join.valid && join.from == from.song.videoId && join.to == to.videoId &&
                !pureAudio() && !blendActive && !from.directDsd && upcoming?.directDsd != true && !sink.isDirect &&
                (from.decoder.durationUs ?: 0L) > 18_000_000L && (upcoming?.decoder?.durationUs ?: Long.MAX_VALUE) > 8_000_000L &&
                !DesktopListenTogether.state.value.inParty && tuningFor(join.from) == tuningFor(join.to) &&
                running.get() && sink.isOpen
        }

        override fun edited(join: TransitionAudition.Join) {
            if (canPrepare(join)) prepareNext(previewCandidate)
        }

        override suspend fun preview(edit: TransitionAudition.Edit): Boolean {
            if (!canPrepare(edit.join)) return false
            val from = current ?: return false
            val to = previewCandidate ?: return false
            val format = sink.format
            val playing = !paused
            val device = DesktopAudioDevices.selected.value
            val result = kotlinx.coroutines.CompletableDeferred<Boolean>()
            pause()
            return try {
                val samples = withContext(Dispatchers.IO) {
                    val incoming = upcoming?.takeIf { it.song.videoId == to.videoId }?.stream
                        ?: DesktopDownloadManager.savedFile(to)?.let { DesktopStream(it.toAbsolutePath().toString()) }
                        ?: DesktopMusicSources.resolve(to, audioQuality).getOrThrow()
                    DesktopTransitionPreview.render(edit, from.stream, incoming, (from.decoder.durationUs ?: 0L) / 1000, format)
                }
                if (!paused || !canPrepare(edit.join) || device != DesktopAudioDevices.selected.value) return false
                commands += Command.Preview(from, to, format, samples, result)
                withTimeoutOrNull(15_000) { result.await() } == true
            } finally {
                result.cancel()
                if (playing && running.get() && paused && current === from &&
                    device == DesktopAudioDevices.selected.value && _state.value.song == from.song) play()
            }
        }
    }

    init { TransitionAudition.host = joinPreview }

    private val thread = Thread(::pump, "Cosmotune-Audio").apply {
        isDaemon = true
        priority = Thread.NORM_PRIORITY + 2
        start()
    }

    // ---- the surface the application uses -------------------------------

    fun load(song: Song, playWhenReady: Boolean = true, startAtMs: Long = 0L) {
        retryingSongId = null
        shortEndRetry = null
        // A song asked for by the listener (or the queue moving on by itself) is a fresh start,
        // unless it is the one skip a lost connection allowed: that keeps the outage it came from.
        if (!outageSkip) resetOutage()
        val ready = upcoming
        if (startAtMs == 0L && ready != null && ready.quickPreload && !blendActive &&
            ready.song.videoId == song.videoId && nextSong?.videoId == song.videoId &&
            ready.decoder.hasBufferedAudio && !ready.decoder.readFailed && refusedSources[song.videoId] == null &&
            DesktopSourceRegistry.startPolicySource().allowsAutomaticUpgrade && !DesktopOriginalVersion.isPinned(song.videoId)) {
            resolveJob?.cancel()
            upgradeJob?.cancel()
            nextResolveJob?.cancel()
            commands += Command.PlayPrepared(ready, playWhenReady)
            current?.decoder?.interruptWait()
            return
        }
        loadInternal(
            song,
            playWhenReady,
            excludedSourceId = refusedSources[song.videoId],
            startAtMs = startAtMs.coerceAtLeast(0L),
        )
    }

    /**
     * Sources that handed over a URL they could not actually serve, by track.
     *
     * Remembered for the session, not just for the retry: without it every play of the same track
     * asks the same dead source again and waits for it to fail before falling back.
     */
    private val refusedSources = ConcurrentHashMap<String, String>()

    private fun loadInternal(
        song: Song,
        playWhenReady: Boolean,
        excludedSourceId: String? = null,
        startAtMs: Long = 0L,
        /** Why the first attempt failed, when this call is the retry. */
        priorFailure: Throwable? = null,
        recoverHandoff: Boolean = false,
        /**
         * Set when the song is being picked up where it stopped - a reconnect or a stall
         * recovery - so the player keeps showing that position and length while it loads.
         */
        resumeDurationMs: Long? = null,
    ) {
        resolveJob?.cancel()
        nextResolveJob?.cancel()
        upgradeJob?.cancel()
        commands += Command.Flush
        searchingBetterFor = null
        incomingSearchingFor = null
        _state.value = DesktopPlaybackState(song = song, volume = volume, isLoading = true,
            positionMs = if (recoverHandoff || resumeDurationMs != null) startAtMs else 0,
            durationMs = resumeDurationMs ?: 0L)
        resolveJob = scope.launch {
            // Only when the file is really there: a download record can outlive the file it names,
            // and handing the decoder a path that is not there fails as "could not open stream"
            // with nothing to say why. A missing one falls through to the sources instead.
            // The plain path, not a file:// URI. FFmpeg does not percent-decode what it is given,
            // so a URI for "Justin Bieber - Peaches (feat. …).m4a" sent it looking for a file
            // literally named "Justin%20Bieber%20-%20…" and it answered ENOENT for a file that was
            // sitting right there.
            val localUrl = DesktopDownloadManager.savedFile(song)?.toAbsolutePath()?.toString()
            val resolved = localUrl?.let { Result.success(DesktopLiveResolution(DesktopStream(it))) }
                ?: DesktopMusicSources.resolveLive(song, audioQuality, excludedSourceId)
            resolved.fold(
                onSuccess = { live ->
                    val opened = try {
                        openTrack(song, live.stream, startAtMs)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        live.pendingSubstitute?.cancel()
                        throw cancelled
                    }
                    if (!isActive) {
                        live.pendingSubstitute?.cancel()
                        opened.getOrNull()?.decoder?.close()
                        return@launch
                    }
                    opened.fold(
                        onSuccess = { track ->
                            track.mixHandoff = recoverHandoff
                            searchingBetterFor = song.videoId.takeIf { live.pendingSubstitute != null }
                            unavailableSkips.played()
                            commands += Command.Start(track, playWhenReady)
                            live.pendingSubstitute?.let { watchForUpgrade(song, it) }
                        },
                        onFailure = { failure ->
                            live.pendingSubstitute?.cancel()
                            retryAfterFailure(song, playWhenReady, live.stream, failure, startAtMs, recoverHandoff)
                        },
                    )
                },
                onFailure = { failure ->
                    // No source could even be asked: offline, that is the network, not the song.
                    if (DesktopStreamFailures.classify(failure) == PlaybackFailureKind.NETWORK) {
                        waitOutNetwork(song, failure, startAtMs, playWhenReady, resumeDurationMs ?: 0L)
                        return@fold
                    }
                    val reported = priorFailure ?: failure
                    // The reason is on screen as an error and was nowhere else: a song that will not play left no trace.
                    DesktopTrackLog.log("could not play '${song.title}': ${reported.message ?: reported.javaClass.simpleName}")
                    if (com.cosmotune.music.playback.recovery.UnavailableSkips.isUnavailable(failure)) {
                        skipUnavailable(song)
                        return@fold
                    }
                    _state.value = DesktopPlaybackState(
                        song = song,
                        volume = volume,
                        positionMs = if (recoverHandoff) startAtMs else 0,
                        error = reported.message ?: "Playback failed",
                    )
                },
            )
        }
    }

    /**
     * A song whose upload is gone and that no other source holds: said plainly, and the queue moved on, as the phone
     * does, instead of the error sitting on screen until the listener presses next. It stays on screen, saying so, when
     * there is nothing to move on to, or when the run of such songs has come round to this one again or grown too long.
     */
    private fun skipUnavailable(song: Song) {
        _state.value = DesktopPlaybackState(song = song, volume = volume, error = UNAVAILABLE_MESSAGE)
        if (unavailableSkips.shouldSkip(song.videoId) && onUnavailable()) {
            DesktopPlayerHost.showMessage(SKIPPING_MESSAGE)
            DesktopTrackLog.log("'${song.title}' cannot be played from any source; skipping it")
            return
        }
        DesktopTrackLog.log("'${song.title}' cannot be played from any source; stopping on it")
    }

    /**
     * The playing [track]'s stream stopped short, on the audio thread. A network failure keeps the
     * song and its position and waits for the connection ([waitOutNetwork]); an expired link is
     * resolved again; anything else is left to end the song as it always did.
     *
     * @return false when the caller should finish the track as before.
     */
    private fun streamFailed(track: Track): Boolean {
        val failure = track.decoder.readFailure
        val kind = DesktopStreamFailures.classify(failure)
        DesktopTrackLog.log("'${track.song.title}' stopped short at ${_state.value.positionMs}ms (${kind.name.lowercase()}): ${failure?.message}")
        if (kind == PlaybackFailureKind.OTHER) return false
        val visible = _state.value
        val positionMs = visible.positionMs
        val playWhenReady = !paused
        // Torn down as a stall restart is: nothing of this deck or the next one survives the wait.
        nextSong = null
        awaitingArm.set(null)
        clearUpcomingDeck()
        current?.decoder?.close()
        current = null
        sink.flush()
        framesWritten = sink.framesPlayed()
        if (kind == PlaybackFailureKind.STALE_LINK) {
            retryAfterFailure(track.song, playWhenReady, track.stream, failure ?: DesktopStreamException("link expired"), positionMs, recoverHandoff = false)
        } else {
            waitOutNetwork(track.song, failure, positionMs, playWhenReady, visible.durationMs)
        }
        return true
    }

    /**
     * Keeps [song] at [positionMs] while the network is gone: the player says "Reconnecting…" and
     * the song is loaded again on the outage's backoff (1, 2, 4, 8 s, then every 10 s) or as soon
     * as the system has a network again. After two minutes the outage gives up: the first song it
     * gives up on that had been playing ends as it used to, moving the queue on once; anything
     * after that in the same outage stops with an error, and play starts it over.
     */
    private fun waitOutNetwork(song: Song, failure: Throwable?, positionMs: Long, playWhenReady: Boolean, durationMs: Long) {
        val (decision, elapsedMs) = synchronized(outageLock) {
            outageOpen = true
            outage.onNetworkFailure() to outage.elapsedMs()
        }
        when (decision) {
            is NetworkOutage.Decision.Retry -> {
                DesktopTrackLog.log(
                    "'${song.title}' lost the network at ${positionMs}ms; reconnect ${decision.attempt} in ${decision.delayMs}ms " +
                        "(${elapsedMs}ms into the outage): ${failure?.message}",
                )
                _state.value = DesktopPlaybackState(song = song, volume = volume, isLoading = true,
                    positionMs = positionMs, durationMs = durationMs)
                PlaybackReconnectStatus.begin(song.videoId)
                reconnectJob?.cancel()
                reconnectJob = scope.launch {
                    waitForNetwork(decision.delayMs)
                    if (_state.value.song?.videoId != song.videoId || !_state.value.isLoading) return@launch
                    DesktopTrackLog.log("reconnecting '${song.title}' at ${positionMs}ms")
                    loadInternal(song, playWhenReady, excludedSourceId = refusedSources[song.videoId],
                        startAtMs = positionMs, resumeDurationMs = durationMs)
                }
            }
            NetworkOutage.Decision.GiveUp -> {
                PlaybackReconnectStatus.end()
                val skip = positionMs > 0 && synchronized(outageLock) { outage.claimSkip() }
                DesktopTrackLog.log(
                    "'${song.title}' is still without a network after ${elapsedMs}ms; " +
                        if (skip) "moving on once" else "stopping here",
                )
                if (skip) {
                    _state.update { it.copy(isLoading = false) }
                    outageSkip = true
                    try { onEnded() } finally { outageSkip = false }
                } else {
                    paused = true
                    _state.value = DesktopPlaybackState(song = song, volume = volume, positionMs = positionMs,
                        durationMs = durationMs, error = "No connection")
                }
            }
        }
    }

    /** Waits [delayMs], or less if the operating system's network comes back meanwhile. */
    private suspend fun waitForNetwork(delayMs: Long) {
        val until = System.nanoTime() + delayMs * 1_000_000L
        var wasUsable = DesktopNetwork.usable()
        while (true) {
            val left = (until - System.nanoTime()) / 1_000_000L
            if (left <= 0) return
            delay(minOf(left, NETWORK_POLL_MS))
            val usable = DesktopNetwork.usable()
            if (usable && !wasUsable && synchronized(outageLock) { outage.onNetworkAvailable() }) {
                DesktopTrackLog.log("the network is back; reconnecting now")
                return
            }
            wasUsable = usable
        }
    }

    /** Audio is moving again after a failure: the outage is over. */
    private fun onAudible(song: Song) {
        val lasted = synchronized(outageLock) {
            outageOpen = false
            outage.onPlaybackResumed()
        }
        PlaybackReconnectStatus.end()
        lasted?.let { DesktopTrackLog.log("reconnected '${song.title}' after ${it}ms; playing on from where it stopped") }
    }

    private fun resetOutage() {
        reconnectJob?.cancel()
        reconnectJob = null
        synchronized(outageLock) {
            outageOpen = false
            outage.reset()
        }
        PlaybackReconnectStatus.end()
    }

    /**
     * Samples the playing song for [progressWatchdog]: shown as playing, not loading, not blending,
     * and its position has not moved for twelve seconds means a stall nothing reported.
     */
    private val watchdogJob = scope.launch {
        while (isActive) {
            delay(PlaybackProgressWatchdog.SAMPLE_EVERY_MS)
            val shown = _state.value
            val verdict = progressWatchdog.sample(
                songId = shown.song?.videoId,
                playing = shown.isPlaying && !paused && current != null && !blendActive && shown.error == null,
                buffering = shown.isLoading || shown.awaitingAudio,
                positionMs = shown.positionMs,
            )
            when (verdict) {
                is PlaybackProgressWatchdog.Verdict.Recover -> shown.song?.let { recoverStall(it, shown, verdict) }
                PlaybackProgressWatchdog.Verdict.GaveUp -> DesktopTrackLog.log(
                    "'${shown.song?.title}' stalled again after ${PlaybackProgressWatchdog.MAX_RECOVERIES_PER_SONG} recoveries; leaving it",
                )
                PlaybackProgressWatchdog.Verdict.Fine -> Unit
            }
        }
    }

    /** Re-opens a stalled song where it stands, on a freshly resolved link. */
    private fun recoverStall(song: Song, shown: DesktopPlaybackState, verdict: PlaybackProgressWatchdog.Verdict.Recover) {
        DesktopTrackLog.log(
            "'${song.title}' is playing but has not moved from ${shown.positionMs}ms for ${verdict.stalledMs}ms; " +
                "re-preparing it (stall recovery ${verdict.attempt} of ${PlaybackProgressWatchdog.MAX_RECOVERIES_PER_SONG})",
        )
        StreamResolver.forgetResolved(song.videoId)
        retryingSongId = null
        val stalled = current
        loadInternal(song, playWhenReady = true, excludedSourceId = refusedSources[song.videoId],
            startAtMs = shown.positionMs, resumeDurationMs = shown.durationMs)
        // The audio thread may be parked waiting on the stuck decoder; let it go so it reads the flush.
        stalled?.decoder?.interruptWait()
    }

    /** Opens a decoder on [stream], off the audio thread. */
    private suspend fun openTrack(song: Song, stream: DesktopStream, startAtMs: Long, forUpgrade: Boolean = false): Result<Track> =
        withContext(Dispatchers.IO) {
            val transport = DesktopOutputMode.dsdTransport()
            if (transport != null && DesktopDopSource.isCandidate(stream.url)) {
                return@withContext DesktopDopSource.open(stream.url).map { source ->
                    if (startAtMs > 0) source.seek(startAtMs * 1_000)
                    val ahead = DesktopDecodeAhead(source, source.format, source.info.durationUs, source.measured,
                        aheadSamples = minOf(source.format.sampleRate, 352_800) * source.format.channels,
                        name = "Cosmotune-DSD ${song.title.take(24)}")
                    Track(song, ahead, stream, startAtMs * 1_000, dsdTransport = transport)
                }
            }
            // Metered only while handover alignment is on; otherwise the decoder runs exactly as
            // it did, with no callback on its thread.
            val meter = if (audioQuality == "LOSSLESS" && !song.isVideo && !song.videoId.startsWith("podio:") && !song.videoId.startsWith("read:audio:"))
                com.cosmotune.audio.AcousticAlignment.Envelope() else null
            val decoder = DesktopAudioDecoder(meter?.let { m -> { samples, count, from, rate, channels -> m.add(samples, count, from, rate, channels) } })
            // A dropped connection must read as a failure, not as the end of the song; see [streamFailed].
            decoder.failOnEarlyEnd = true
            decoder.open(
                url = stream.url,
                headers = stream.headers,
                // Float throughout: the processors work in it and the sink converts once, at the
                // end.
                requested = DesktopPcmFormat(44_100, 2, bytesPerSample = 4, isFloat = true),
                windowed = stream.windowedReads || (forUpgrade && stream.transport == null && stream.url.startsWith("https://") &&
                    stream.format.codec.equals("flac", ignoreCase = true)),
                transport = stream.transport,
                live = song.videoId.startsWith("podio:radio:"),
                audiobook = song.videoId.startsWith("read:audio:"),
            ).mapCatching {
                if (startAtMs > 0 && !decoder.seek(startAtMs * 1_000) && forUpgrade) error("Could not position the decoder")
                // From here the decoder belongs to its own read-ahead thread: the audio thread only
                // ever takes what has already been decoded, so a slow network read is not a gap.
                val ahead = DesktopDecodeAhead(
                    source = decoder,
                    outputFormat = decoder.outputFormat,
                    durationUs = decoder.durationUs,
                    measuredFormat = decoder.measuredFormat,
                    name = "Cosmotune-Decode ${song.title.take(24)}",
                )
                Track(song, ahead, stream, startAtMs * 1_000, alignment = meter)
            }.onFailure { decoder.close() }
        }

    /**
     * A source that cannot actually be decoded is struck off and the track asked for again, once.
     */
    private fun retryAfterFailure(
        song: Song, playWhenReady: Boolean, stream: DesktopStream, failure: Throwable,
        startAtMs: Long, recoverHandoff: Boolean,
    ) {
        // A source that could not be opened for want of a connection is not a source to strike off.
        when (DesktopStreamFailures.classify(failure)) {
            PlaybackFailureKind.NETWORK -> {
                waitOutNetwork(song, failure, startAtMs, playWhenReady, _state.value.durationMs)
                return
            }
            PlaybackFailureKind.STALE_LINK -> {
                // An expired link: forget it and resolve again from the same source, once.
                StreamResolver.onPlaybackRefused(stream.url, (failure as? DesktopStreamException)?.httpStatus ?: 403)
                StreamResolver.forgetResolved(song.videoId)
                if (retryingSongId != song.videoId) {
                    retryingSongId = song.videoId
                    DesktopTrackLog.log("the link for '${song.title}' has expired; resolving it again")
                    loadInternal(song, playWhenReady, startAtMs = startAtMs, priorFailure = failure,
                        recoverHandoff = recoverHandoff, resumeDurationMs = _state.value.durationMs.takeIf { startAtMs > 0 })
                    return
                }
            }
            PlaybackFailureKind.OTHER -> stream.sourceId?.let {
                com.cosmotune.music.data.sources.AudioSourceComparisons.playbackFailed(
                    com.cosmotune.music.data.sources.TrackMatcher.targetOf(song), it, stream.comparison)
            }
        }
        if (retryingSongId != song.videoId) {
            retryingSongId = song.videoId
            DesktopTrackLog.log("could not decode '${song.title}' from ${DesktopMusicSources.sourceNameFor(stream)}: ${failure.javaClass.simpleName}")
            stream.sourceId?.let { refusedSources[song.videoId] = it }
            loadInternal(song, playWhenReady, excludedSourceId = stream.sourceId, startAtMs = startAtMs,
                priorFailure = failure, recoverHandoff = recoverHandoff)
        } else {
            _state.value = DesktopPlaybackState(
                song = song,
                volume = volume,
                positionMs = startAtMs,
                error = "Could not play this track: ${failure.message}",
            )
        }
    }

    /**
     * The second look: a track that started on YouTube because the other sources were still
     * searching gets swapped once one of them answers.
     */
    private fun watchForUpgrade(song: Song, pending: Deferred<DesktopStream?>) {
        if (!DesktopSourceRegistry.startPolicySource().allowsAutomaticUpgrade) {
            pending.cancel()
            searchingBetterFor = null
            _state.update { it.copy(searchingBetter = false) }
            return
        }
        upgradeJob = scope.launch {
            try {
                // The live race takes the first copy that beats YouTube, so a slower lossless
                // source can still be searching when a lossy one wins — and a source that failed
                // that minute may answer properly now. Android asks again; so does this, also after
                // a lossy copy was swapped in, until the song is lossless, has moved on, or the
                // ceiling is below lossless.
                val settled = LosslessFollowUp.run(
                    rounds = LOSSLESS_FOLLOW_UPS,
                    first = try {
                        pending.await()
                    } catch (failure: Exception) {
                        if (!isActive) throw failure
                        null // A failed background lookup must never stop the playing decoder.
                    } finally {
                        if (!isActive) pending.cancel()
                    },
                    playingNow = {
                        val current = _state.value
                        current.takeIf {
                            it.song?.videoId == song.videoId && it.streamFormat?.isLossless != true &&
                                it.streamFormat?.isDolbyAtmos != true &&
                                DesktopMusicSources.ceiling(null) == DesktopAudioQuality.LOSSLESS
                        }?.let { DesktopStream(url = "", format = it.streamFormat ?: DesktopStreamFormat(), sourceId = it.streamSourceId) }
                    },
                    ask = { playing ->
                        DesktopMusicSources.upgradeFor(DesktopTrackMatcher.withKnownLength(song, _state.value.durationMs), playing)
                    },
                    take = { better -> take(song, better) },
                )
                if (!settled) DesktopTrackLog.log("no better copy of '${song.title}' was found")
            } finally {
                // Settled either way: the badge stops saying "upgrading" the moment the search
                // stops, never on a timer.
                // Only this song's: by now the queue may have blended on to another whose own
                // search is still running.
                if (searchingBetterFor == song.videoId) searchingBetterFor = null
                _state.update { if (it.song?.videoId == song.videoId) it.copy(searchingBetter = false) else it }
            }
        }
    }

    /**
     * What is playing, as the upgrade rule compares it: the decoder's measurement, with the source's own figures where
     * the decoder measured none (FFmpeg gives no bit rate for a WebM stream read in windows).
     */
    private fun playingFormat(state: DesktopPlaybackState): DesktopStreamFormat? {
        val measured = state.streamFormat ?: return state.streamOffer
        val offer = state.streamOffer ?: return measured
        return measured.copy(
            codec = measured.codec ?: offer.codec,
            kbps = measured.kbps?.takeIf { it > 0 } ?: offer.kbps,
        )
    }

    /** Swaps [better] in when it is worth the break, and says whether the question is settled. */
    private suspend fun take(song: Song, better: DesktopStream?): Boolean {
        if (better == null) return false
        // The preferred source can finish while the first decoder is being opened.
        withTimeoutOrNull(5_000) {
            while (_state.value.song?.videoId == song.videoId && _state.value.isLoading) delay(15)
        }
        val current = _state.value
        if (current.song?.videoId != song.videoId) return true
        if (DesktopOriginalVersion.isPinned(song.videoId)) return true
        if (!DesktopMusicSources.worthSwapping(better.format, playingFormat(current))) {
            com.cosmotune.music.data.sources.AudioSourceComparisons.explain(
                com.cosmotune.music.data.sources.TrackMatcher.targetOf(song), better.sourceId,
                com.cosmotune.music.data.sources.AudioSourceComparisons.Decision.QUALITY, ticket = better.comparison)
            DesktopTrackLog.log(
                "keeping '${song.title}' on what is playing — " +
                    "${DesktopMusicSources.sourceNameFor(better)} offered nothing better",
            )
            return false
        }
        DesktopTrackLog.log(
            "upgrading '${song.title}' to ${better.format.summary.ifBlank { "another rendition" }}" +
                " from ${DesktopMusicSources.sourceNameFor(better)}",
        )
        swapStream(song, better, current.positionMs, automatic = true)
        return true
    }

    /** Re-opens the current track on a different stream, carrying the playhead over. */
    private fun swapStream(song: Song, stream: DesktopStream, positionMs: Long, automatic: Boolean = false) {
        fun explain(reason: com.cosmotune.music.data.sources.AudioSourceComparisons.Decision) {
            if (automatic) DesktopTrackLog.log("decoder handover: $reason")
            if (automatic) com.cosmotune.music.data.sources.AudioSourceComparisons.explain(
                com.cosmotune.music.data.sources.TrackMatcher.targetOf(song), stream.sourceId, reason, ticket = stream.comparison)
        }
        explain(com.cosmotune.music.data.sources.AudioSourceComparisons.Decision.VERIFYING)
        val expected = current
        val seekGeneration = _state.value.seeks
        if (automatic && (expected == null || expected.song.videoId != song.videoId || expected.directDsd || pureAudio()))
            return explain(com.cosmotune.music.data.sources.AudioSourceComparisons.Decision.RETAINED)
        val duration = expected?.decoder?.durationUs?.div(1_000)
        scope.launch {
            // The two decoder envelopes let a lossless upgrade account for encoder padding.
            // [current] belongs to the audio thread; it is volatile and only its immutable song and
            // meter are read here.
            val reference = current?.takeIf { it.song.videoId == song.videoId && !it.directDsd }?.alignment
            val preRoll = when {
                !automatic -> positionMs
                // A short sequential read is faster than a remote binary seek on FLAC without a seek table.
                positionMs <= 7_000 -> 0L
                reference != null -> (positionMs - UPGRADE_ALIGN_PREROLL_MS).coerceAtLeast(0)
                else -> positionMs
            }
            openTrack(song, stream, preRoll, forUpgrade = automatic).fold(
                onSuccess = { track ->
                    if (automatic) DesktopTrackLog.log("decoder handover: opened, durations $duration and ${track.decoder.durationUs?.div(1000)}ms")
                    // Until [commands] owns it, the opened copy is this coroutine's to close: a
                    // song change or a cancelled engine scope during the wait must not leak its
                    // decoder thread and native context.
                    var handedOver = false
                    try {
                        val copy = track.alignment
                        val offset = if (automatic && reference != null && copy != null) awaitUpgradeOffset(reference, copy, positionMs) else null
                        if (automatic) {
                            if (!DesktopSourceRegistry.startPolicySource().allowsAutomaticUpgrade)
                                return@fold explain(com.cosmotune.music.data.sources.AudioSourceComparisons.Decision.POLICY)
                            if (!com.cosmotune.audio.RecordingUpgradePolicy.compatibleDuration(duration, track.decoder.durationUs?.div(1_000)))
                                return@fold explain(com.cosmotune.music.data.sources.AudioSourceComparisons.Decision.LENGTH)
                            // Keep the original running while the replacement decodes past
                            // the moving playhead. No second network seek at the handoff.
                            val rate = track.decoder.outputFormat.sampleRate
                            val ready = withTimeoutOrNull(12_000) {
                                while (current === expected && !track.decoder.readFailed && _state.value.seeks == seekGeneration) {
                                    val elapsed = (_state.value.positionMs + (offset ?: 0) - track.startUs / 1000).coerceAtLeast(0)
                                    if (track.decoder.bufferedFrames >= (elapsed + 600) * rate / 1000) return@withTimeoutOrNull true
                                    // A slow open may put the initial pre-roll farther behind
                                    // than the bounded decode queue can hold. Free old audio
                                    // while waiting, without interrupting the playing decoder.
                                    if (elapsed >= 2000 && track.decoder.trimForUpgrade(rate.toLong()))
                                        track.startUs += 1_000_000
                                    delay(15)
                                }
                                false
                            } == true
                            if (!ready) return@fold explain(com.cosmotune.music.data.sources.AudioSourceComparisons.Decision.DECODER)
                        }
                        val latest = _state.value
                        if (latest.song?.videoId != song.videoId || automatic && (current !== expected || DesktopOriginalVersion.isPinned(song.videoId)))
                            return@fold explain(com.cosmotune.music.data.sources.AudioSourceComparisons.Decision.RETAINED)
                        // Resolving and opening the better rendition can take a few seconds. Hand it
                        // over at the live playhead rather than jumping back to the position at which
                        // the upgrade was first offered.
                        if (!automatic && kotlin.math.abs(latest.positionMs - positionMs) >= UPGRADE_RESEEK_THRESHOLD_MS) {
                            val aligned = (latest.positionMs + (offset ?: 0)).coerceAtLeast(0) * 1000
                            track.decoder.seek(aligned)
                            track.startUs = aligned
                        }
                        explain(com.cosmotune.music.data.sources.AudioSourceComparisons.Decision.READY)
                        commands += Command.ReplaceCurrent(track, playWhenReady = latest.isPlaying,
                            expected = expected.takeIf { automatic }, expectedSeeks = seekGeneration.takeIf { automatic },
                            offsetMs = offset ?: 0L)
                        handedOver = true
                    } finally {
                        if (!handedOver) track.decoder.close()
                    }
                },
                onFailure = { failure ->
                    explain(com.cosmotune.music.data.sources.AudioSourceComparisons.Decision.DECODER)
                    DesktopTrackLog.log(
                        "could not open the copy of '${song.title}' from " +
                            "${DesktopMusicSources.sourceNameFor(stream)}: ${failure.javaClass.simpleName}" +
                            ((failure as? DesktopStreamException)?.httpStatus?.let { ", HTTP $it" } ?: "") +
                            (failure.cause?.let { ", ${it.cause?.javaClass?.simpleName ?: it.javaClass.simpleName}" } ?: ""),
                    )
                    if (!automatic) _state.update { it.copy(
                        error = "Could not switch version. That copy would not open.",
                    ) }
                },
            )
        }
    }

    /**
     * Waits briefly for the new copy's read-ahead to decode past the comparison window, then
     * compares it with what the old copy already played. Null when it never gets there or the
     * comparison is not confident.
     */
    private suspend fun awaitUpgradeOffset(
        reference: com.cosmotune.audio.AcousticAlignment.Envelope,
        copy: com.cosmotune.audio.AcousticAlignment.Envelope,
        positionMs: Long,
    ): Long? {
        repeat(15) {
            com.cosmotune.audio.AcousticAlignment.alignedOffset(reference, copy, positionMs)?.let { return it }
            delay(50)
        }
        return null
    }

    /** Re-opens the current track, keeping the playhead. */
    fun reloadCurrent(forceSourceRefresh: Boolean = false) {
        val current = _state.value
        val song = current.song ?: return
        if (forceSourceRefresh) DesktopAddonSource.clearCompletedTrackCalls()
        upgradeJob?.cancel()
        DesktopTrackLog.log(
            "re-opening '${song.title}' — pinned to the original: " +
                "${DesktopOriginalVersion.isPinned(song.videoId)}",
        )
        scope.launch {
            DesktopMusicSources.resolve(song, audioQuality).fold(
                onSuccess = { stream ->
                    if (_state.value.song?.videoId != song.videoId) return@fold
                    DesktopTrackLog.log("re-opened from ${DesktopMusicSources.sourceNameFor(stream)}")
                    swapStream(song, stream, current.positionMs)
                },
                onFailure = { failure ->
                    DesktopTrackLog.log("could not re-open '${song.title}': ${failure.message}")
                    _state.update { it.copy(
                        error = "Could not switch version: ${failure.message ?: "no source answered"}",
                    ) }
                },
            )
        }
    }

    fun togglePlayPause() {
        if (paused) play() else pause()
    }

    fun play() {
        muteResume.manual()
        if (current?.directDsd == true && (volume != 1f || playbackRate != 1f || audibleTuning().pitchSemitones != 0)) {
            stopDirectDsd("Direct DSD requires player volume 100% and speed 1×. Use the DAC volume control, or disable direct DSD and replay.")
            return
        }
        paused = false
        // Stopped on a failure (the network gone for two minutes, a song nobody could serve): play
        // tries the song again where it stopped, with a fresh outage, rather than doing nothing.
        val stopped = _state.value
        if (current == null && stopped.error != null && resolveJob?.isActive != true && reconnectJob?.isActive != true) {
            shortEndRetry = null
            stopped.song?.let { song ->
                resetOutage()
                retryingSongId = null
                loadInternal(song, playWhenReady = true, excludedSourceId = refusedSources[song.videoId],
                    startAtMs = stopped.positionMs, resumeDurationMs = stopped.durationMs)
                return
            }
        }
        _state.update { it.copy(isPlaying = true) }
    }

    fun pause() {
        muteResume.manual()
        paused = true
        // A reconnect the listener has paused is no longer wanted; play picks the song up again.
        if (reconnectJob?.isActive == true) {
            resetOutage()
            _state.update { it.copy(isPlaying = false, isLoading = false, error = "Connection lost") }
        }
        _state.update { it.copy(isPlaying = false) }
    }

    fun seekTo(positionMs: Long) {
        // TEMP seek diagnostics: who asked, so a seek undone by a second one shows up.
        DesktopTrackLog.log(
            "seek requested: ${positionMs}ms (at ${_state.value.positionMs}ms) from " +
                Throwable().stackTrace.drop(1).take(6).joinToString(" < ") { "${it.fileName}:${it.lineNumber}" },
        )
        commands += Command.SeekTo(positionMs.coerceAtLeast(0))
    }

    fun setPlaybackSpeed(speed: Float) {
        playbackSpeed = speed.coerceIn(0.25f, 3.0f)
    }

    fun setVolume(value: Float) {
        val previousVolume = volume
        volume = value.coerceIn(0f, 1f)
        val muteOn = com.cosmotune.settings.Extras.settings.pauseOnMute.value
        val id = current?.song?.videoId
        if (previousVolume > 0f && volume == 0f && muteOn && com.cosmotune.settings.SongPlaybackMemory.isMusic(id)) {
            val wasPlaying = !paused
            pause()
            if (wasPlaying) muteResume.pausedForMute(id)
        } else if (previousVolume == 0f && volume > 0f && muteOn && muteResume.unmuted(id, paused)) {
            // Back up from zero: the song paused for the mute plays on, loud enough to be heard.
            volume = volume.coerceAtLeast(com.cosmotune.settings.MuteResume.FLOOR)
            play()
        }
        sink.gain = outputGain()
        _state.update { it.copy(volume = volume) }
        if (current?.directDsd == true && volume != 1f) stopDirectDsd("Direct DSD paused: software volume cannot alter DSD. Use the DAC volume control, or disable direct DSD and replay.")
    }

    /** Sets the source quality ceiling used the next time a track is resolved. */
    fun setAudioQuality(quality: String) {
        val ceiling = quality.uppercase()
        if (audioQuality == ceiling) return
        audioQuality = ceiling
        if (upcoming?.quickPreload == true || starterPreloadJob?.isActive == true) {
            starterPreloadJob?.cancel()
            clearUpcoming()
        }
    }

    fun setCrossfadeSeconds(seconds: Int) {
        if (crossfadeSeconds == seconds.coerceIn(0, MAX_CROSSFADE_SECONDS)) return
        crossfadeSeconds = seconds.coerceIn(0, MAX_CROSSFADE_SECONDS)
        if (crossfadeSeconds == 0 && !automixEnabled && !skipMixEnabled) clearUpcoming()
    }

    /** Enables Android's separate Automix setting. */
    fun setAutomixEnabled(enabled: Boolean) {
        if (automixEnabled == enabled) return
        automixEnabled = enabled
        if (!enabled && crossfadeSeconds == 0 && !skipMixEnabled) clearUpcoming()
    }

    /** Enables blending into the next track on a manual skip; see [beginSkipMix]. */
    fun setSkipMixEnabled(enabled: Boolean) {
        if (skipMixEnabled == enabled) return
        skipMixEnabled = enabled
        if (!enabled && !automixEnabled && crossfadeSeconds == 0) clearUpcoming()
    }

    /**
     * Sets the Apple-style Automix phrase length. Only 8 or 16 bars are meaningful;
     * anything else (including 0) turns the fixed-phrase mix off and hands timing
     * back to the adaptive planner.
     */
    fun setAutomixPhraseBars(bars: Int) {
        automixPhraseBars = if (bars == 8 || bars == 16) bars else 0
    }

    /**
     * Asks the engine to blend into the already-prepared next track right now, rather than waiting
     * for the outgoing one to run out. Returns whether such a blend could be started — a manual
     * skip only mixes when the incoming deck for [nextVideoId] is already open (it is whenever
     * Automix or a Crossfade length is set) and no blend is already under way; otherwise the caller
     * does an ordinary cut, exactly as before. The mix itself runs on the audio thread; this just
     * queues it.
     */
    fun beginSkipMix(nextVideoId: String, fadeSeconds: Int): Boolean {
        if (pureAudio() || !mixWatchdog.overlapAllowed) return false
        if (current?.directDsd == true || upcoming?.directDsd == true) return false
        if (blendActive || nextDeckOpenId != nextVideoId) return false
        if (TransitionAudition.forPair(current?.song?.videoId, nextVideoId)?.choice == TransitionAudition.Choice.CUT) return false
        commands += Command.MixNow(fadeSeconds.coerceIn(2, MAX_CROSSFADE_SECONDS * 2))
        return true
    }

    /**
     * The pair (current id, next id) the app has verified as an album played through from its page,
     * or null; see [isAlbumPlayThrough]. Keyed by both ids so a flag set for one pair can never
     * carry over to another, whatever order prepareNext and track changes arrive in.
     */
    @Volatile private var albumPlayThrough: Pair<String, String>? = null

    /** Marks the join from [currentId] into [nextId] as one to keep gapless, or clears it. */
    fun setAlbumPlayThrough(currentId: String?, nextId: String?) {
        albumPlayThrough = if (currentId != null && nextId != null) currentId to nextId else null
    }

    /** Resolves and prepares the next queue item without starting it. */
    fun prepareNext(song: Song?) {
        // Past the midpoint of a blend the player already shows the incoming song, and the app
        // answers that by asking for the track *after* it — which would clear the upcoming track
        // this blend is still playing. Held until the blend ends, and then carried out.
        synchronized(blendLock) {
            if (displaySwitched) {
                deferredNext = song
                hasDeferredNext = true
                return
            }
        }
        // A queue refresh can arrive before the first packet. Restarting the same
        // lookup also restarts its foreground grace period and can starve the preload.
        val ready = upcoming
        val preparing = starterPreloadJob?.isActive == true && nextResolveJob === starterPreloadJob && nextSong == song
        val prepared = ready?.quickPreload == true && ready.song.videoId == song?.videoId && !ready.decoder.readFailed
        if (song != null && nextSong?.videoId == song.videoId && (preparing || prepared) && transitionSecondsFor(song) == 0 &&
            !pureAudio() && !com.cosmotune.settings.Extras.settings.pureAudioFor(song.videoId) &&
            !DesktopOriginalVersion.isPinned(song.videoId) && DesktopSourceRegistry.startPolicySource().allowsAutomaticUpgrade
        ) return
        nextResolveJob?.cancel()
        clearUpcoming()
        previewCandidate = song
        TransitionAudition.movedTo(_state.value.song?.videoId, song?.videoId)
        if (song == null) return
        if (transitionSecondsFor(song) == 0) {
            if (pureAudio() || com.cosmotune.settings.Extras.settings.pureAudioFor(song.videoId) ||
                song.isVideo || song.videoId.startsWith("podio:") || song.videoId.startsWith("read:audio:") ||
                !DesktopSourceRegistry.startPolicySource().allowsAutomaticUpgrade) return
            nextSong = song
            val playing = _state.value.song?.videoId
            nextResolveJob = scope.launch {
                // Give foreground playback the connection first. Keep one decoded
                // starter and leave paid/slow provider lookups until the song plays.
                while (isActive && _state.value.song?.videoId == playing && !_state.value.isPlaying) delay(150)
                delay(600)
                if (!isActive || _state.value.song?.videoId != playing || nextSong !== song) return@launch
                val local = DesktopDownloadManager.savedFile(song)?.toAbsolutePath()?.toString()
                val stream = local?.let { DesktopStream(it) } ?: runCatching {
                    DesktopSourceRegistry.previewNext(song, audioQuality)
                }.getOrNull() ?: return@launch
                if (!isActive || nextSong !== song) return@launch
                val ready = openTrack(song, stream, 0).getOrNull() ?: return@launch
                ready.quickPreload = true
                if (isActive && nextSong === song && _state.value.song?.videoId == playing) commands += Command.Upcoming(ready)
                else ready.decoder.close()
            }.also { starterPreloadJob = it }
            return
        }
        nextSong = song
        // A download plays from its file, here as in [loadInternal] — never from whichever source
        // would have answered for it.
        val local = DesktopDownloadManager.savedFile(song)?.toAbsolutePath()?.toString()?.let { DesktopStream(it) }
        nextLocalStream = local
        // Measured on YouTube Opus (or the file) whatever will end up serving it, so Automix has
        // its analysis without anything being fetched from the source that will play it.
        if (automixEnabled && !song.isVideoOrigin) {
            analyzer.request(song, local, song.durationText.durationSeconds())
        }
        if (local == null && DesktopMusicSources.mayServeFromAddon(song)) {
            // Android does not read an addon's track ahead; it is asked for a stream only once the
            // track is about to play. Held here and armed shortly before the transition — see
            // [armAddonUpcoming].
            DesktopTrackLog.log("'${song.title}' may come from an addon, so it is not read ahead")
            awaitingArm.set(song)
            return
        }
        resolveUpcoming(song, local)
    }

    /**
     * Resolves [song] (or takes its file) and opens it as the incoming track, off the audio thread.
     *
     * [race] is for a track armed shortly before its transition: the sources ranked above YouTube
     * are raced against it, as when a track is started by hand, so the blend never waits on a slow
     * addon — an addon routinely takes 10-15s to answer, which outlasted the arming lead and left
     * the marker on the scrubber with no transition behind it. Whatever the race was still waiting
     * on is swapped in when it answers; see [upgradeIncoming].
     */
    private fun resolveUpcoming(song: Song, local: DesktopStream? = null) {
        nextResolveJob = scope.launch {
            val askedAt = System.nanoTime()
            val resolved: Result<DesktopLiveResolution> = when {
                local != null -> Result.success(DesktopLiveResolution(local))
                else -> DesktopMusicSources.resolveLive(song, audioQuality)
            }
            resolved.fold(
                onSuccess = { live ->
                    openTrack(song, live.stream, startAtMs = 0).fold(
                        onSuccess = { track ->
                            // A newer [prepareNext] may have asked for another track while this one
                            // was resolving.
                            if (nextSong?.videoId != song.videoId) {
                                track.decoder.close()
                                live.pendingSubstitute?.cancel()
                                return@fold
                            }
                            DesktopTrackLog.log(
                                "incoming '${song.title}' ready from ${DesktopMusicSources.sourceNameFor(live.stream)}" +
                                    " in ${(System.nanoTime() - askedAt) / 1_000_000}ms",
                            )
                            commands += Command.Upcoming(track)
                            live.pendingSubstitute?.let { upgradeIncoming(song, track.stream, it) }
                        },
                        onFailure = { failure ->
                            DesktopTrackLog.log("could not open incoming '${song.title}': ${failure.message}")
                            live.pendingSubstitute?.cancel()
                            if (nextSong?.videoId == song.videoId) nextSong = null
                        },
                    )
                },
                onFailure = { failure ->
                    DesktopTrackLog.log("could not resolve incoming '${song.title}': ${failure.message}")
                    if (nextSong?.videoId == song.videoId) nextSong = null
                },
            )
        }
    }

    /**
     * Swaps in the better copy a raced resolve of the incoming track was still waiting on.
     *
     * Not a child of [nextResolveJob]: the next [prepareNext] cancels that the moment the blend
     * moves the queue on, and by then this answer belongs to the track now playing.
     */
    private fun upgradeIncoming(song: Song, opened: DesktopStream, pending: Deferred<DesktopStream?>) {
        if (!DesktopSourceRegistry.startPolicySource().allowsAutomaticUpgrade) { pending.cancel(); return }
        // The player says "upgrading" for this track from the moment it is shown, mid-blend.
        incomingSearchingFor = song.videoId
        scope.launch {
            val better = runCatching { pending.await() }.getOrNull()
                ?.takeIf { DesktopMusicSources.worthSwapping(it.format, opened.format) }
            if (better == null) {
                settleIncomingSearch(song)
                return@launch
            }
            // Not heard yet: the incoming deck itself is replaced, with nothing to interrupt.
            if (upcoming?.song?.videoId == song.videoId && fadeRemaining <= 0 && !displaySwitched) {
                openTrack(song, better, startAtMs = 0).fold(
                    onSuccess = { commands += Command.ReplaceUpcoming(it) },
                    onFailure = { settleIncomingSearch(song) },
                )
                return@launch
            }
            playingUpgrade(song, better)
        }
    }

    /** The incoming track's search is over without anything for the playing-track upgrade. */
    private fun settleIncomingSearch(song: Song) {
        if (incomingSearchingFor != song.videoId) return
        incomingSearchingFor = null
        _state.update { if (it.song?.videoId == song.videoId) it.copy(searchingBetter = false) else it }
    }

    /**
     * Hands a better copy of [song] to the ordinary playing-track upgrade, once the blend into it
     * has finished — [replaceCurrent] refuses anything mid-blend.
     */
    private fun playingUpgrade(song: Song, better: DesktopStream) {
        scope.launch {
            repeat(BLEND_WAIT_POLLS) {
                val playing = _state.value.song?.videoId == song.videoId
                if (playing && !displaySwitched && fadeRemaining <= 0) {
                    // Handed over: from here the search is the playing track's, and ends with it.
                    searchingBetterFor = song.videoId
                    if (incomingSearchingFor == song.videoId) incomingSearchingFor = null
                    watchForUpgrade(song, kotlinx.coroutines.CompletableDeferred(better))
                    return@launch
                }
                // Skipped past, or never reached.
                if (!playing && upcoming?.song?.videoId != song.videoId) {
                    settleIncomingSearch(song)
                    return@launch
                }
                delay(BLEND_WAIT_POLL_MS)
            }
            settleIncomingSearch(song)
        }
    }

    fun release() {
        if (TransitionAudition.host === joinPreview) TransitionAudition.host = null
        reconnectJob?.cancel()
        PlaybackReconnectStatus.end()
        analyzer.release()
        running.set(false)
        resolveJob?.cancel()
        nextResolveJob?.cancel()
        upgradeJob?.cancel()
        thread.interrupt()
        scope.cancel()
    }

    /**
     * [release], then waits for the audio thread to close its decoders and the output stream.
     *
     * For quitting. exitProcess tears native libraries down underneath any thread still inside
     * them, and the audio thread is always inside FFmpeg or WASAPI — quitting from the tray
     * mid-song ended in a native crash rather than a clean exit.
     */
    fun shutdown(timeoutMs: Long = 2_000) {
        release()
        runCatching { thread.join(timeoutMs) }
    }

    private fun clearUpcoming() {
        starterPreloadJob = null
        nextSong = null
        nextLocalStream = null
        awaitingArm.set(null)
        commands += Command.ClearUpcoming
    }

    private fun transitionSecondsFor(next: Song?): Int = when {
        next == null || pureAudio() || com.cosmotune.settings.Extras.settings.pureAudioFor(next.videoId) -> 0
        (TransitionAudition.forPair(_state.value.song?.videoId, next.videoId)?.choice?.fadeMs ?: 0L) > 0L -> 6
        crossfadeSeconds > 0 -> crossfadeSeconds
        automixEnabled -> AUTOMIX_FALLBACK_SECONDS
        // Skip-mix needs the incoming deck open to blend into, even when neither Automix nor a
        // Crossfade length would otherwise prepare one.
        skipMixEnabled -> AUTOMIX_FALLBACK_SECONDS
        else -> 0
    }

    // ---- the audio thread -----------------------------------------------

    // Volatile because an upgrade's alignment reads it from the engine scope; everything else
    // touches it on the audio thread only.
    @Volatile private var current: Track? = null
    @Volatile private var upcoming: Track? = null
    private var speedProcessor: DesktopAudioSpeed? = null
    /** One widener per side of a mix, because widening is a property of a track. */
    private var spatial: DesktopSpatialAudio? = null
    private var spatialIncoming: DesktopSpatialAudio? = null

    /**
     * One equaliser over each side of a mix, matching Android's per-player pair.
     *
     * Ahead of the transition filter for the reason Android's chain gives: the equaliser belongs to
     * the listener and the whole session, while the filter belongs to one handoff and has to have
     * the last word on it.
     */
    private var equalizer = DesktopEqualizer()
    private var equalizerIncoming = DesktopEqualizer()
    private var silence: DesktopSilenceSkipper? = null

    /** The playing track's heard position, on the sink's played-frame count; see [play]. */
    private val playhead = DesktopPlayhead()
    private var fadeRemaining = 0
    private var fadeTotal = 0
    /** Fade plus any echo/roll/reverb tail. [fadeTotal] remains the nominal fader span. */
    private var transitionTotal = 0
    private var transitionEcho: DesktopTransitionEcho? = null

    /**
     * Beat-roll and reverb-tail sends on the outgoing deck, for a smart transition whose plan asked
     * for no echo. The echo already owns "repeats as it leaves" when the planner chose one; these
     * are the subtler variant — a frozen 1/4- or 1/8-beat roll plus a decaying tail — and never
     * stack with it. [beatRepeatLatched] flips once, at the point the roll freezes.
     */
    private var transitionBeatRepeat: DesktopTransitionBeatRepeat? = null
    private var transitionReverb: DesktopTransitionReverb? = null

    /**
     * The one rotating texture send on the outgoing deck — flanger, crush, phaser, vibrato or
     * stereo width — chosen per transition by [chooseTexture] from what the plan reports about the
     * pair. Only one is live at a time, and, like the roll and reverb, it never arms alongside an
     * echo; the echo already owns "repeats as it leaves".
     */
    private var transitionTexture: DesktopTransitionTexture? = null
    private var beatRepeatActive = false
    private var beatRepeatLatched = false
    private var reverbActive = false
    private var textureActive = false

    /**
     * Samples of the incoming track already rendered under the outgoing one.
     *
     * A blend plays the next track for the whole length of the fade before it
     * becomes the current one, so at handover it is seconds in — not at its
     * start. Android has no equivalent because it crossfades between two whole
     * players and the session simply moves onto the one already playing; here
     * there is a single sink, so what the incoming track has actually consumed
     * has to be counted to be known.
     */
    private var incomingSourceFrames = 0.0
    private var mixed = FloatArray(0)
    private var endPadding = FloatArray(0)
    private val transitionGains = FloatArray(2)
    private var currentReadCount = 0
    private var incomingReadCount = 0

    /**
     * Output frames handed to the sink, on the same count as [DesktopAudioSink.framesPlayed]:
     * the difference is what is queued but not yet heard. Re-synced wherever the sink drops or
     * restarts its queue.
     */
    private var framesWritten = 0L

    /**
     * Whether the player has already moved to the incoming song. Set halfway through a blend,
     * matching Android: the outgoing song stays on screen while it is the louder of the two, and
     * the incoming one takes over the moment it is. The audio carries on blending to the end.
     */
    @Volatile private var displaySwitched = false
    private val blendLock = Any()
    private var deferredNext: Song? = null
    private var hasDeferredNext = false

    /** One filter over each side of a mix. */
    private val outgoingFilter = TransitionFilter()
    private val incomingFilter = TransitionFilter()

    /** The plan the running fade was started from, for the filter ride. */
    private var activePlan: TransitionPlan? = null

    private fun pump() {
        try {
            while (running.get()) {
                try {
                    step()
                } catch (failure: Exception) {
                    if (failure is InterruptedException) return
                    DesktopTrackLog.log("audio thread recovered from: ${failure.message}")
                    val incoming = upcoming
                    val track = current
                    if (fadeRemaining > 0 && incoming != null) rejectIncoming(incoming, "mix failed")
                    else if (track?.mixHandoff == true) recoverOutgoing(track, "playback failed after handoff")
                    else Thread.sleep(MIX_DECODE_POLL_MS)
                }
            }
        } catch (_: InterruptedException) {
            // The audio thread is released when the app shuts down.
        } finally {
            closeEverything()
        }
    }

    /** Stop any overlap on the track the UI already owns, keeping its decoder and position.
     * Clear the histories on the rendering thread so old echoes and pitch buffers cannot replay. */
    private fun updateProcessingMode() {
        if (current == null) return
        val pure = pureAudio()
        if (bypassProcessing == pure) return
        bypassProcessing = pure
        if (!pure) return
        if (displaySwitched && upcoming != null) promoteUpcoming() else clearUpcomingDeck()
        current?.let { track ->
            if (track.tempo != null) track.dropTempo()
            track.normalizer = com.cosmotune.audio.LoudnessNormalizer()
        }
        resetProcessors()
        _state.update { it.copy(transitionWindow = null, mixing = false) }
    }

    private fun step() {
        drainCommands()
        updateProcessingMode()
        val track = current
        if (track == null || paused) {
            if (paused) sink.pause()
            if (paused && fadeRemaining > 0) publishBlend(playing = false)
            mixWatchdog.resetClocks()
            Thread.sleep(20)
            return
        }
        sink.resume()

        val guarding = fadeRemaining > 0 || track.mixHandoff
        val block = try {
            readCurrent(track, MIX_DECODE_POLL_MS.takeIf { guarding })
        } catch (_: DesktopDecodePending) {
            // Outside a blend this is a wait let go on purpose (see [recoverStall]), not a stall.
            if (guarding && mixWatchdog.outgoingStalled(System.nanoTime())) recoverOutgoing(track, "decoder stopped supplying audio")
            return
        }
        val count = currentReadCount
        if (count > 0) mixWatchdog.outgoingReady()
        if (block == null) {
            val duration = track.decoder.durationUs
            val deliveredUs = playhead.peek(framesWritten)
            val earlyEnd = com.cosmotune.music.playback.recovery.AudioDelivery.shortEnd(deliveredUs, duration)
            if (guarding && (track.decoder.readFailed || earlyEnd)) {
                recoverOutgoing(track, "decoder failed during handoff")
                return
            }
            // The stream stopped short of the end. A dropped connection used to end the song right
            // there and move the queue on; now it waits for the network and picks up where it was.
            if (track.decoder.readFailed && (earlyEnd || duration == null) && streamFailed(track)) return
            if (earlyEnd && !guarding && !track.song.videoId.startsWith("podio:radio:")) {
                // Never promote a queued deck or finish a listen at an unexpected clean EOF.
                // Use the played frame, since we are about to discard the device's queued tail.
                val song = track.song
                if (_state.value.song?.videoId != song.videoId || commands.isNotEmpty()) return
                val resume = (outgoingHeardUs() / 1_000L).coerceAtLeast(0L)
                clearUpcomingDeck()
                track.decoder.close()
                current = null
                sink.flush()
                framesWritten = sink.framesPlayed()
                if (shortEndRetry == song.videoId) {
                    paused = true
                    _state.update { it.copy(positionMs = resume, isPlaying = false, isLoading = false,
                        error = "Audio ended early again. Retry or choose another source.") }
                } else {
                    shortEndRetry = song.videoId
                    StreamResolver.forgetResolved(song.videoId)
                    loadInternal(song, playWhenReady = !paused, excludedSourceId = refusedSources[song.videoId],
                        startAtMs = resume, resumeDurationMs = _state.value.durationMs)
                }
                return
            }
            if (fadeRemaining > 0 && upcoming != null) {
                val channels = sink.format.channels.coerceAtLeast(1)
                val wanted = MIX_END_PADDING_FRAMES * channels
                if (endPadding.size < wanted) endPadding = FloatArray(wanted)
                java.util.Arrays.fill(endPadding, 0, wanted, 0f)
                val (blended, blendedCount) = blend(track, endPadding, wanted, outgoingEnded = true)
                if (blendedCount == 0) return
                val (stretched, stretchedCount) = stretch(blended, blendedCount)
                play(track, stretched, stretchedCount)
                publishPosition(track)
                return
            }
            finishTrack(track)
            return
        }
        if (count == 0) {
            if (guarding && mixWatchdog.outgoingStalled(System.nanoTime())) recoverOutgoing(track, "decoder produced no samples")
            return
        }

        if (track.directDsd) {
            try {
                check(volume == 1f && playbackRate == 1f && audibleTuning().pitchSemitones == 0 && DesktopOutputMode.dsdTransport() == track.dsdTransport) { "Direct DSD requires its confirmed device, volume 100% and speed 1×" }
                check(sink.dsdTransport == track.dsdTransport && sink.format == track.decoder.outputFormat) { "Direct DSD requires the exact carrier format" }
                play(track, block, count)
                publishPosition(track)
            } catch (failure: Exception) { stopDirectDsd("Direct DSD stopped: ${failure.message}. Disable direct DSD and replay for PCM conversion.") }
            return
        }

        if (bypassProcessing) {
            // The device may still require rate conversion. Keep volume, the cap and sleep timer.
            outputGain().let { if (sink.gain != it) sink.gain = it }
            play(track, block, count)
            publishPosition(track)
            return
        }
        val (blended, blendedCount) = blend(track, block, count)
        if (blendedCount == 0) return
        val quiet = silence?.also { it.enabled = skipSilence(track) }
        val skippedBefore = quiet?.skippedFrames ?: 0L
        val trimmed = quiet?.process(blended, blendedCount) ?: blended
        val trimmedCount = quiet?.outputCount ?: blendedCount
        val skipped = (quiet?.skippedFrames ?: 0L) - skippedBefore
        val (stretched, stretchedCount) = stretch(trimmed, trimmedCount)
        play(track, stretched, stretchedCount, skipped)
        publishPosition(track)
    }

    /**
     * Hands a block to the sink, first telling [playhead] how it maps onto [track]: at what rate,
     * and how much silence was cut ahead of it. Recorded against the frame it starts on, so it
     * takes effect when that frame is heard rather than a queue's length early.
     */
    private fun play(track: Track, samples: FloatArray, count: Int, skippedFrames: Long = 0L) {
        val rate = sink.format.sampleRate
        if (rate > 0) {
            val deck = deckRate(track)
            playhead.change(
                frame = framesWritten,
                usPerFrame = usPerFrame(track),
                // Cut before the listener's stretch, so it is the deck's time, not the speaker's.
                skippedUs = skippedFrames.coerceAtLeast(0L) * 1_000_000.0 / rate * deck,
            )
        }
        // The Pulse lyric style's levels: read-only, dated by what the device still has queued ahead of this block, and a
        // single flag check while nothing listens. Never for an exclusive DSD stream, whose samples are not PCM.
        if (!track.directDsd && DesktopAudioLevels.meter.active) {
            DesktopAudioLevels.offer(samples, count, rate, sink.format.channels, framesWritten - sink.framesPlayed())
        }
        val written = sink.write(samples, count)
        if (track.directDsd) check(written == count * 3) { "The exclusive DSD device stopped accepting complete frames" }
        val accepted = com.cosmotune.music.playback.recovery.AudioDelivery.acceptedFrames(
            written, count * sink.format.bytesPerSample, sink.format.frameBytes)
        framesWritten += accepted
        if (accepted > 0 && track.firstOutputNanos == 0L) track.firstOutputNanos = System.nanoTime()
        if (accepted > 0 && _state.value.awaitingAudio) _state.update { it.copy(awaitingAudio = false) }
    }

    /** The beatmatch stretch [track] is actually rendered at — [DesktopTempoBuffer]'s clamp included. */
    private fun deckRate(track: Track): Double =
        if (track.tempo != null && !track.tempoDrained) track.tempoRate.coerceIn(1.0, 1.1) else 1.0

    /** Source time each output frame of [track] covers: the listener's speed times the deck's. */
    private fun usPerFrame(track: Track): Double =
        1_000_000.0 / sink.format.sampleRate.coerceAtLeast(1) * (if (track.directDsd) 1f else playbackRate) * deckRate(track)

    /** Starts [playhead] over: what the speakers are playing right now is [positionUs] of [track]. */
    private fun resetPlayhead(track: Track, positionUs: Long) {
        playhead.reset(sink.framesPlayed(), positionUs, usPerFrame(track))
    }

    /** Mixes the outgoing track with the one coming in, filtering each side. */
    private fun blend(track: Track, block: FloatArray, count: Int, outgoingEnded: Boolean = false): Pair<FloatArray, Int> {
        val incoming = upcoming
        // Widened first, whether or not a mix is running, then equalised.
        widen(spatial, track, block, count)
        equalise(equalizer, block, count)
        if (fadeRemaining <= 0 || incoming == null) return block to count

        if (mixed.size < count) mixed = FloatArray(count)
        val other = try {
            readIncoming(incoming, count)
        } catch (_: DesktopDecodePending) {
            if (mixWatchdog.incomingStalled(System.nanoTime())) rejectIncoming(incoming, "incoming decoder stalled")
            else if (displaySwitched || outgoingEnded) Thread.sleep(MIX_DECODE_POLL_MS)
            // Hold the envelope while the standby decoder is waiting. Until handoff, the
            // outgoing track can keep playing at full level with no silence or queue change.
            return block to if (displaySwitched || outgoingEnded || current == null) 0 else count
        }
        val otherCount = incomingReadCount
        if (otherCount == 0) {
            val duration = incoming.decoder.durationUs
            val earlyEnd = duration != null && incoming.startUs + incomingElapsedUs() + MIX_END_TOLERANCE_US < duration
            if (!displaySwitched || incoming.decoder.readFailed || earlyEnd) {
                val handedOff = displaySwitched
                rejectIncoming(incoming, "incoming audio ended during the blend")
                return block to if (handedOff || outgoingEnded) 0 else count
            }
            promoteUpcoming()
            return block to 0
        }
        mixWatchdog.incomingReady()
        val incomingRate = deckRate(incoming)
        incomingSourceFrames += otherCount.toDouble() / sink.format.channels.coerceAtLeast(1) * incomingRate
        if (other != null) {
            widen(spatialIncoming, incoming, other, otherCount)
            equalise(equalizerIncoming, other, otherCount)
        }
        val channels = sink.format.channels.coerceAtLeast(1)
        val plan = activePlan
        val subBlock = TransitionFilter.GLIDE_FRAMES * channels

        var index = 0
        while (index < count) {
            val progress = ((transitionTotal - fadeRemaining).toFloat() / fadeTotal.coerceAtLeast(1))
            val styleProgress = progress.coerceIn(0f, 1f)
            plan?.let { DesktopTransitionRide.aim(it, styleProgress, outgoingFilter, incomingFilter) }
            outgoingFilter.advance()
            incomingFilter.advance()

            if (plan != null) DesktopTransitionRide.gains(plan, styleProgress, transitionGains)
            val out = if (plan != null) transitionGains[0] else kotlin.math.sqrt(1f - styleProgress)
            val into = if (plan != null) transitionGains[1] else kotlin.math.sqrt(styleProgress)
            // Equal-power gains sum past 1 — up to 1.41 at the midpoint — and two loud masters
            // peaking together would be clipped hard by the sink. A smooth trim of
            // 1 / sqrt(out + into) holds that to 1.19 for at most 1.5 dB, and reshapes nothing:
            // the same trim Android's two players take.
            val outgoingLevel = if (plan != null && plan.echoSeconds > 0.0) {
                DesktopTransitionRide.echoLevel(plan, progress)
            } else {
                out
            }
            val trim = 1f / kotlin.math.sqrt((outgoingLevel + into).coerceAtLeast(1f))
            val stop = minOf(count, index + subBlock)
            val span = stop - index
            while (index < stop) {
                val channel = index % channels
                var leaving = outgoingFilter.filter(channel, block[index])
                if (plan != null && plan.echoSeconds > 0.0) {
                    val echoAt = DesktopTransitionRide.echoAt(plan)
                    val echoFrom = DesktopTransitionRide.echoFrom(plan)
                    if (progress >= echoFrom) {
                        val send = if (progress >= echoAt) 0f else ((progress - echoFrom) / (echoAt - echoFrom)).coerceIn(0f, 1f)
                        val kill = DesktopTransitionRide.echoKill(plan)
                        val dry = (1f - ((progress - echoAt) / kill).coerceIn(0f, 1f))
                        leaving = transitionEcho?.process(leaving, send, dry) ?: leaving
                    }
                }
                val arriving = if (index < otherCount) {
                    incomingFilter.filter(channel, other!![index])
                } else {
                    0f
                }
                // Post-fader sends on the outgoing deck: a frozen beat-roll and a reverb tail. Added
                // after the fader so they keep sounding once the outgoing dry has faded to nothing,
                // ringing out over the incoming track through the extended tail.
                var fxSend = 0f
                if (beatRepeatActive) {
                    val roll = transitionBeatRepeat
                    if (roll != null) {
                        if (progress >= ROLL_START && !beatRepeatLatched) {
                            roll.latch()
                            beatRepeatLatched = true
                        }
                        // Fed every sample so the ring always holds the last slice of live audio.
                        val wet = roll.process(leaving, 1f, 0f)
                        val ramp = ((progress - ROLL_START) / (1f - ROLL_START)).coerceIn(0f, 1f) * ROLL_SEND
                        fxSend += wet * ramp
                    }
                }
                if (reverbActive) {
                    val reverb = transitionReverb
                    if (reverb != null) {
                        val ramp = ((progress - REVERB_START) / (1f - REVERB_START)).coerceIn(0f, 1f) * REVERB_SEND
                        // Only fed once the ramp opens, so the tail is of the outgoing's exit, not a
                        // wash of its whole fade; afterwards it rings from the combs' own feedback.
                        if (ramp > 0f) fxSend += reverb.process(channel, leaving) * ramp
                    }
                }
                if (textureActive) {
                    val texture = transitionTexture
                    if (texture != null) {
                        val ramp = ((progress - TEXTURE_START) / (1f - TEXTURE_START)).coerceIn(0f, 1f) * TEXTURE_SEND
                        if (ramp > 0f) fxSend += texture.process(channel, leaving) * ramp
                    }
                }
                mixed[index] = ((leaving * out + arriving * into) + fxSend) * trim
                index++
            }
            fadeRemaining -= span
        }
        val progress = ((transitionTotal - fadeRemaining).toFloat() / fadeTotal.coerceAtLeast(1))
        val handoffAt = plan?.let(DesktopTransitionRide::handoffAt) ?: DISPLAY_SWITCH_AT
        if (!displaySwitched && progress >= handoffAt && fadeRemaining > 0) switchDisplay(incoming)
        if (fadeRemaining <= 0) promoteUpcoming() else publishBlend(playing = true)
        return mixed to count
    }

    /** Reads the playing deck, preserving a tempo buffer inherited from its incoming handoff. */
    private fun readCurrent(track: Track, waitMs: Long?): FloatArray? {
        // An eased-out stretch whose held audio has all been played: back on the decoder itself.
        // Left in place, the stretcher went on windowing the track at 1x until it ended — never
        // quite transparent, and heard as the tempo and the pitch never coming back.
        if (track.tempoDrained && track.tempo?.available == 0) {
            track.tempo = null
            track.tempoDrained = false
        }
        val tempo = track.tempo ?: run {
            val block = readSource(track, waitMs)
            currentReadCount = if (block == null) 0 else sourceReadCount
            return block
        }
        while (tempo.available == 0) {
            val source = readSource(track, waitMs) ?: run {
                currentReadCount = 0
                return null
            }
            tempo.speed = track.tempoRate.toFloat()
            tempo.push(source, sourceReadCount)
        }
        val block = tempo.take(DEFAULT_TEMPO_OUTPUT_SAMPLES)
        currentReadCount = tempo.outputCount
        advanceTempoEase(track, currentReadCount / sink.format.channels.coerceAtLeast(1))
        if (track.tempoRate <= 1.0 && !track.tempoDrained) {
            // Nothing more is pushed from here; what the stretcher holds is queued unstretched and
            // the decoder takes over once it has played.
            tempo.finish()
            track.tempoDrained = true
        }
        return block
    }

    /** Supplies exactly one outgoing block of the incoming deck, retaining any stretched surplus. */
    private fun readIncoming(track: Track, wanted: Int): FloatArray? {
        // Always through a buffer, even unstretched. Read raw, the incoming deck gave one decoder
        // block per outgoing block whatever its size: a shorter one (Opus hands over 20ms at a
        // time) left the rest of the mix block silent, and a longer one had its end cut off — the
        // crackle all through an Automix blend. At 1x the buffer is a plain FIFO, and once the
        // track is promoted [readCurrent] drains it and goes back to the decoder.
        val tempo = track.tempo ?: DesktopTempoBuffer(
            sink.format.channels.coerceAtLeast(1),
            sink.format.sampleRate,
        ).also { track.tempo = it }
        while (tempo.available < wanted) {
            val source = try {
                readSource(track, waitMs = 0)
            } catch (pending: DesktopDecodePending) {
                if (tempo.available == 0) throw pending
                break
            } ?: break
            tempo.speed = track.tempoRate.toFloat()
            tempo.push(source, sourceReadCount)
        }
        if (tempo.available == 0) {
            incomingReadCount = 0
            return null
        }
        val block = tempo.take(wanted)
        incomingReadCount = tempo.outputCount
        return block
    }

    /** How much of the array [readSource] returned is this block. */
    private var sourceReadCount = 0

    /**
     * The next block of [track], at the output stream's rate.
     *
     * The stream is opened at the rate of the track that started it, and a decoder hands over its
     * file's own rate. Mixed in unconverted — the incoming track of every Automix blend whose rate
     * differed — 48 kHz audio on a 44.1 kHz stream plays 8% slow and a semitone and a half flat,
     * and stayed that way for the rest of the track, until Next reopened the stream at its rate.
     * Android never meets it: each of its players has its own output.
     */
    private fun readSource(track: Track, waitMs: Long?): FloatArray? {
        val block = track.decoder.readSamples(waitMs) ?: return null
        val count = track.decoder.sampleCount
        if (track.directDsd) { sourceReadCount = count; return block }
        if (!bypassProcessing) track.normalizer.process(
            block, count, track.decoder.outputFormat.channels, track.decoder.outputFormat.sampleRate,
            if (track.stream.sourceId == "youtube") com.cosmotune.music.data.innertube.StreamResolver.loudnessDbFor(track.song.videoId)
            else com.cosmotune.audio.LibraryLoudness.loudnessDbFor(track.song.videoId),
            loudnessNormalization,
        )
        val from = track.decoder.outputFormat.sampleRate
        val to = sink.format.sampleRate
        if (from <= 0 || to <= 0 || from == to) {
            track.converter = null
            sourceReadCount = count
            return block
        }
        val converter = track.converter?.takeIf { it.fromRate == from && it.toRate == to }
            ?: DesktopRateConverter(from, to, sink.format.channels.coerceAtLeast(1)).also {
                DesktopTrackLog.log("converting '${track.song.title}' from $from Hz to the stream's $to Hz")
                track.converter = it
            }
        val converted = converter.process(block, count)
        sourceReadCount = converter.outputCount
        return converted
    }

    /** Eases a promoted beatmatch stretch back by at most 0.75% on each beat. */
    private fun advanceTempoEase(track: Track, outputFrames: Int) {
        if (track.tempoEaseStep <= 0.0 || outputFrames <= 0) return
        track.tempoOutputFrames += outputFrames
        while (track.tempoOutputFrames >= track.tempoEaseNextFrame && track.tempoRate > 1.0) {
            track.tempoRate = (track.tempoRate - track.tempoEaseStep).coerceAtLeast(1.0)
            track.tempoEaseNextFrame += track.tempoEaseEveryFrames
        }
        if (track.tempoRate <= 1.0001) track.tempoRate = 1.0
    }

    /** Widens one track's samples, unless the audio is Dolby Atmos. */
    private fun widen(widener: DesktopSpatialAudio?, track: Track, samples: FloatArray, count: Int) {
        val processor = widener ?: return
        processor.enabled = spatialEnabled && !track.stream.isDolbyAtmos
        processor.process(samples, count)
    }

    /** The listener's own tuning, applied to one side of the mix. */
    private fun equalise(processor: DesktopEqualizer, samples: FloatArray, count: Int) {
        val comparison = com.cosmotune.audio.HeadphoneComparison.current.value
        if (comparison != null) processor.setTuning(true, comparison.curve, 0f)
        else processor.setTuning(equalizerEnabled, equalizerCurve, equalizerBalance)
        processor.process(samples, count)
    }

    private fun stretch(samples: FloatArray, count: Int): Pair<FloatArray, Int> {
        // The maximum-volume cap (Extras) can move at any time; the sink's gain follows it here, once per block.
        outputGain().let { if (sink.gain != it) sink.gain = it }
        val processor = speedProcessor ?: return samples to count
        // Pitch apart from speed (Extras): stretch by speed / pitch, then resample by pitch, which brings the length back
        // to the listener's speed and moves every frequency by the pitch factor.
        val tuning = audibleTuning()
        val pitch = if (current?.directDsd == true) 1f else tuning.pitchFactor
        processor.speed = tuning.speed / pitch
        val out = processor.process(samples, count)
        val resampler = pitchResampler ?: return out to processor.outputCount
        if (pitch == 1f && resampler.ratio != 1.0) resampler.reset()
        resampler.ratio = pitch.toDouble()
        val shifted = resampler.process(out, processor.outputCount)
        return shifted to resampler.outputCount
    }

    /** The sleep timer's fade ([com.cosmotune.music.playback.SleepFade]): 1 except over a timer's last 30 seconds. */
    @Volatile var sleepFadeGain = 1f

    /** The volume the sink plays at: the listener's, under the maximum-volume cap and the sleep fade. DoP is never scaled. */
    private fun outputGain(): Float =
        if (current?.directDsd == true) volume else volume * com.cosmotune.settings.Extras.settings.maxVolumeGain * sleepFadeGain *
            // Podio's voice boost for the playing episode (Settings › Podio, or its show's sheet).
            com.cosmotune.podio.PodioShowRules.gainFor(skipLibrary.state.value, current?.song?.videoId)

    private var pitchResampler: com.cosmotune.audio.PitchResampler? = null

    /** End of a track. */
    private fun finishTrack(track: Track) {
        if (upcoming != null) {
            promoteUpcoming()
            return
        }
        track.finished = true
        sink.drain()
        current = null
        track.decoder.close()
        _state.update {
            it.copy(isPlaying = false, positionMs = it.durationMs, positionSampledAtNanos = System.nanoTime())
        }
        onEnded()
    }

    private fun promoteUpcoming() {
        val incoming = upcoming ?: return
        shortEndRetry = null
        incoming.mixHandoff = blendActive
        if (current?.directDsd == true || incoming.directDsd) {
            sink.drain()
            upcoming = null; nextSong = null; nextDeckOpenId = null
            incomingSourceFrames = 0.0
            endBlend()
            startTrack(incoming, !paused)
            onCrossfaded(incoming.song)
            return
        }
        val plan = activePlan
        clearTransitionEffects()
        current?.decoder?.close()
        current = incoming
        if (incoming.tempo != null && incoming.tempoRate > 1.0) {
            val steps = ceil((incoming.tempoRate - 1.0) / TEMPO_STEP_PER_BEAT).toInt().coerceAtLeast(1)
            incoming.tempoEaseStep = (incoming.tempoRate - 1.0) / steps
            incoming.tempoEaseEveryFrames = (
                (plan?.beatSeconds ?: 0.0).takeIf { it > 0.0 } ?: EASE_FALLBACK_SECONDS
                ).times(sink.format.sampleRate).toLong().coerceAtLeast(1L)
            incoming.tempoEaseNextFrame = incoming.tempoOutputFrames + incoming.tempoEaseEveryFrames
        }
        // The equalisers swap with the tracks they belong to. The incoming one has been filtering
        // this track for the whole crossfade, and its sections — a 60 Hz shelf above all — are
        // ringing with that audio; handing the track over to the other one instead would hand it
        // the outgoing track's history at the seam.
        val promoted = equalizerIncoming
        equalizerIncoming = equalizer
        equalizer = promoted
        // Whichever is now idle starts the next incoming track clean.
        equalizerIncoming.reset()
        upcoming = null
        nextSong = null
        fadeRemaining = 0
        speedProcessor?.reset()
        pitchResampler?.reset()
        // Where the incoming track really is, not where it starts. Published as
        // its start left the scrubber and the lyrics a whole fade behind the
        // audio, which only a manual seek could put right.
        // Less what is still queued in the sink: [playhead] restarts from the played-frame count
        // here, so the queued audio — this track's — is counted again as it plays out.
        val handoverUs = incoming.startUs + incomingElapsedUs() - queuedSourceUs(deckRate(incoming))
        resetPlayhead(incoming, handoverUs)
        DesktopTrackLog.log(
            "transition complete: '${incoming.song.title}' resumes at " +
                "${"%.1f".format(handoverUs / 1_000_000.0)}s " +
                "(cued ${"%.1f".format(incoming.startUs / 1_000_000.0)}s " +
                "+ ${"%.1f".format(incomingElapsedUs() / 1_000_000.0)}s blended)",
        )
        publishTrack(incoming, isPlaying = !paused, positionUs = handoverUs)
        upgradePreload(incoming)
        incomingSourceFrames = 0.0
        val announced = displaySwitched
        endBlend()
        nextDeckOpenId = null
        blendActive = false
        if (!announced) onCrossfaded(incoming.song)
    }

    /**
     * Moves the player onto the incoming song halfway through the blend: its title, its
     * artwork, its position — and the app's queue, through [onCrossfaded]. The audio is
     * untouched and keeps blending to the end; [promoteUpcoming] then only retires the
     * outgoing decoder.
     */
    private fun switchDisplay(incoming: Track) {
        synchronized(blendLock) { displaySwitched = true }
        DesktopTrackLog.log("blend midpoint: showing '${incoming.song.title}'")
        publishTrack(incoming, isPlaying = !paused, positionUs = incomingHeardUs(incoming))
        onCrossfaded(incoming.song)
    }

    /**
     * Clears everything a blend leaves behind — the scrubber's beat, the switched display — and
     * carries out a [prepareNext] that arrived while it ran. Called however the blend ended.
     */
    private fun endBlend() {
        mixWatchdog.resetClocks()
        DesktopPlayerSettings.smartMixBlend.value = null
        var had = false
        var next: Song? = null
        synchronized(blendLock) {
            displaySwitched = false
            had = hasDeferredNext
            next = deferredNext
            hasDeferredNext = false
            deferredNext = null
        }
        if (had) prepareNext(next)
    }

    /** Source time of audio written to the sink but not yet heard. */
    private fun queuedSourceUs(deckRate: Double = 1.0): Long {
        val rate = sink.format.sampleRate
        if (rate <= 0) return 0L
        val queued = (framesWritten - sink.framesPlayed()).coerceAtLeast(0L)
        return (queued * 1_000_000L / rate * playbackRate * deckRate).toLong()
    }

    /** Where in the incoming track the listener is right now, mid-blend. */
    private fun incomingHeardUs(incoming: Track): Long =
        (incoming.startUs + incomingElapsedUs() - queuedSourceUs(deckRate(incoming))).coerceAtLeast(incoming.startUs)

    /**
     * Tells the shared scrubber where the blend's beats fall — see Android's
     * `CrossfadeController.publishBlend`, whose rules this follows: the grid of whichever song is
     * the louder, placed against what is heard rather than what is decoded, and only re-sent when
     * it has moved further than a tick's jitter.
     */
    private fun publishBlend(playing: Boolean) {
        if (!automixEnabled) return
        val track = current ?: return
        val incoming = upcoming ?: return
        val last = DesktopPlayerSettings.smartMixBlend.value
        if (last != null && !playing && !last.playing) return
        val listenerSpeed = playbackRate.toDouble().takeIf { it > 0.0 } ?: 1.0
        val outgoingHeardUs = _state.value.let { state ->
            if (state.song?.videoId == track.song.videoId) state.positionMs * 1_000 else null
        } ?: outgoingHeardUs()
        val sides = listOf(
            Triple(analyzer.analysisFor(track.song.videoId), outgoingHeardUs, listenerSpeed * track.tempoRate),
            Triple(analyzer.analysisFor(incoming.song.videoId), incomingHeardUs(incoming), listenerSpeed * incoming.tempoRate),
        ).let { if (displaySwitched) it.reversed() else it }
        val side = sides.firstOrNull { (analysis, _, _) -> analysis.beatInterval > 0.0 || analysis.bpm > 0.0 }
        var beatMs = 0f
        var anchor = 0L
        if (side != null) {
            val (analysis, heardUs, speed) = side
            val beat = if (analysis.beatInterval > 0.0) analysis.beatInterval else 60.0 / analysis.bpm
            val sinceBeat = ((heardUs / 1_000_000.0 - analysis.firstBeat) % beat + beat) % beat
            beatMs = (beat * 1000.0 / speed).toFloat()
            anchor = System.nanoTime() - (sinceBeat / speed * 1e9).toLong()
        }
        if (last != null && last.playing == playing && sameGrid(last, beatMs, anchor)) return
        DesktopPlayerSettings.smartMixBlend.value = MixBlend(beatMs = beatMs, beatAnchorNanos = anchor, playing = playing)
    }

    /** The outgoing track's heard position, from the sink's clock — [publishPosition]'s sum. */
    private fun outgoingHeardUs(): Long = playhead.at(sink.framesPlayed())

    private fun sameGrid(last: MixBlend, beatMs: Float, anchor: Long): Boolean {
        if (beatMs <= 0f || last.beatMs <= 0f) return beatMs <= 0f && last.beatMs <= 0f
        if (kotlin.math.abs(beatMs - last.beatMs) > beatMs * 0.005f) return false
        val beatNanos = (beatMs * 1_000_000.0).toLong().coerceAtLeast(1L)
        val offset = Math.floorMod(anchor - last.beatAnchorNanos, beatNanos)
        return minOf(offset, beatNanos - offset) <= ANCHOR_TOLERANCE_NANOS
    }

    private fun drainCommands() {
        while (true) {
            when (val command = commands.poll() ?: return) {
                is Command.Start -> startTrack(command.track, command.playWhenReady)
                is Command.ReplaceCurrent -> {
                    if (command.expected != null && (current !== command.expected || _state.value.seeks != command.expectedSeeks ||
                        DesktopOriginalVersion.isPinned(command.track.song.videoId) ||
                        !DesktopSourceRegistry.startPolicySource().allowsAutomaticUpgrade)) {
                        command.track.decoder.close()
                        com.cosmotune.music.data.sources.AudioSourceComparisons.explain(
                            com.cosmotune.music.data.sources.TrackMatcher.targetOf(command.track.song), command.track.stream.sourceId,
                            com.cosmotune.music.data.sources.AudioSourceComparisons.Decision.RETAINED, ticket = command.track.stream.comparison)
                    }
                    else if (command.expected != null) handOver(command.expected, command.track, command.offsetMs)
                    else replaceCurrent(command.track, command.playWhenReady)
                }
                is Command.PlayPrepared -> {
                    val ready = command.track
                    if (upcoming === ready && !blendActive && !ready.decoder.readFailed) {
                        upcoming = null
                        nextDeckOpenId = null
                        if (nextSong === ready.song) nextSong = null
                        sink.flush()
                        startTrack(ready, command.play)
                        upgradePreload(ready)
                    } else if (current !== ready && commands.none { it is Command.PlayPrepared || it === Command.Flush }) {
                        loadInternal(ready.song, command.play)
                    }
                }
                is Command.Upcoming -> {
                    if (command.track.quickPreload && (nextSong !== command.track.song || command.track.decoder.readFailed)) {
                        command.track.decoder.close()
                        continue
                    }
                    upcoming?.decoder?.close()
                    upcoming = command.track
                    nextDeckOpenId = command.track.song.videoId
                }
                is Command.ReplaceUpcoming -> {
                    val track = command.track
                    if (upcoming?.song?.videoId == track.song.videoId && fadeRemaining <= 0 && !displaySwitched) {
                        DesktopTrackLog.log(
                            "incoming '${track.song.title}' upgraded to " +
                                "${track.stream.format.summary.ifBlank { "another rendition" }} before its transition",
                        )
                        upcoming?.decoder?.close()
                        upcoming = track
                        settleIncomingSearch(track.song)
                    } else {
                        // The blend began while it was opening: it is heard on the playing deck instead.
                        track.decoder.close()
                        playingUpgrade(track.song, track.stream)
                    }
                }
                is Command.SeekTo -> performSeek(command.millis)
                is Command.Preview -> playPreview(command)
                is Command.MixNow -> startSkipMix(command.fadeSeconds)
                Command.Reconfigure -> reconfigureSink()
                Command.ClearUpcoming -> if (displaySwitched && upcoming != null) promoteUpcoming() else clearUpcomingDeck()
                Command.Flush -> {
                    current?.decoder?.close()
                    current = null
                    upcoming?.decoder?.close()
                    upcoming = null
                    nextDeckOpenId = null
                    fadeRemaining = 0
                    blendActive = false
                    clearTransitionEffects()
                    sink.flush()
                    framesWritten = sink.framesPlayed()
                    endBlend()
                }
            }
        }
    }

    private fun playPreview(command: Command.Preview) {
        val done = command.done
        if (!paused || current !== command.from || previewCandidate?.videoId != command.to.videoId || sink.format != command.format ||
            !done.isActive || pureAudio() || blendActive || sink.isDirect) {
            done.complete(false)
            return
        }
        val resume = (outgoingHeardUs() / 1000L).coerceAtLeast(0)
        var success = false
        try {
            sink.flush()
            sink.resume()
            val block = FloatArray(1024 * command.format.channels)
            var pos = 0
            while (pos < command.samples.size && running.get() && paused && done.isActive &&
                commands.isEmpty() && !pureAudio() && !DesktopListenTogether.state.value.inParty) {
                val count = minOf(block.size, command.samples.size - pos)
                command.samples.copyInto(block, 0, pos, pos + count)
                sink.gain = outputGain()
                if (sink.write(block, count) != count * command.format.bytesPerSample) break
                pos += count
            }
            if (pos == command.samples.size && done.isActive) {
                sink.drain()
                success = true
            }
        } finally {
            try {
                sink.pause()
                performSeek(resume)
            } finally { done.complete(success) }
        }
    }

    private fun clearUpcomingDeck() {
        val abandoned = upcoming
        upcoming = null
        nextDeckOpenId = null
        val wasBlending = fadeRemaining > 0
        fadeRemaining = 0
        blendActive = false
        if (wasBlending) {
            clearTransitionEffects()
            _state.update { it.copy(transitionWindow = null, mixing = false) }
            endBlend()
        }
        abandoned?.decoder?.close()
    }

    private fun reportMixFault(reason: String) {
        val count = mixWatchdog.recordFault()
        DesktopTrackLog.log("mix fault #$count: $reason")
        if (count == 3) DesktopTrackLog.log("mix safety: switching to plain fades for this session")
        if (count == 6) DesktopTrackLog.log("mix safety: switching to gapless handoffs for this session")
    }

    private fun rejectIncoming(incoming: Track, reason: String) {
        reportMixFault(reason)
        if (displaySwitched) restartStalledTrack(incoming, reason)
        else {
            // No queue change has been announced. Leave the outgoing track at full gain;
            // the ordinary queue advance will resolve the incoming song again.
            nextSong = null
            clearUpcomingDeck()
        }
    }

    private fun recoverOutgoing(track: Track, reason: String) {
        reportMixFault(reason)
        val incoming = upcoming
        if (fadeRemaining > 0 && incoming != null &&
            (incoming.decoder.hasBufferedAudio || (incoming.tempo?.available ?: 0) > 0)
        ) {
            promoteUpcoming()
        } else restartStalledTrack(if (displaySwitched && incoming != null) incoming else track, reason)
    }

    private fun restartStalledTrack(track: Track, reason: String) {
        val visible = _state.value
        if (visible.song != track.song) return // A newer queue command already owns playback.
        val positionMs = if (displaySwitched) incomingHeardUs(track) / 1_000 else visible.positionMs
        nextSong = null
        awaitingArm.set(null)
        clearUpcomingDeck()
        current?.decoder?.close()
        current = null
        sink.flush()
        framesWritten = sink.framesPlayed()
        retryAfterFailure(track.song, visible.isPlaying, track.stream, IllegalStateException(reason), positionMs, recoverHandoff = true)
    }

    /**
     * Starts a skip-mix on the audio thread: the already-open [upcoming] deck blends in over the
     * remaining seconds, capped at the requested length, instead of the outgoing track cutting. The
     * request is gated in [beginSkipMix], which only queues it when the incoming deck is open and no
     * blend is running; this just builds the forced plan the shared [armIncomingBlend] arms with.
     */
    private fun startSkipMix(fadeSeconds: Int) {
        val outgoing = current ?: return
        val incoming = upcoming ?: return
        if (fadeRemaining > 0) return
        val positionMs = _state.value.positionMs
        val remainingOutMs = (outgoing.decoder.durationUs ?: 0L).let { if (it > 0) it / 1_000 - positionMs else Long.MAX_VALUE }
        val remainingInMs = incoming.decoder.durationUs?.let { it / 1_000 } ?: Long.MAX_VALUE
        val fade = fadeSeconds.toDouble()
            .coerceAtMost(remainingOutMs / 1000.0)
            .coerceAtMost(remainingInMs / 1000.0)
            .coerceAtLeast(2.0)
        val nowSec = positionMs / 1000.0
        val plan = TransitionPlan(
            shouldStart = true,
            transitionStart = nowSec,
            transitionEnd = nowSec + fade,
            fadeSeconds = fade,
            transitionStyle = TransitionStyle.EQUAL_POWER,
        )
        DesktopTrackLog.log("skip-mix into '${incoming.song.title}': ${"%.1f".format(fade)}s")
        armIncomingBlend(incoming, plan)
    }

    /** The preloader only resolved a starter. Ask for the better copy once it is playing. */
    private fun upgradePreload(track: Track) {
        if (!track.quickPreload || track.stream.sourceId == null || track.stream.format.isLossless ||
            audioQuality != "LOSSLESS" || DesktopOriginalVersion.isPinned(track.song.videoId) ||
            !DesktopSourceRegistry.startPolicySource().allowsAutomaticUpgrade) return
        val pending = scope.async { DesktopMusicSources.upgradeFor(track.song, track.stream) }
        watchForUpgrade(track.song, pending)
    }

    private fun handOver(old: Track, replacement: Track, offsetMs: Long) {
        // The sink still owns the audio between the heard and written positions.
        // Append at its write cursor and preserve both the queued audio and DSP history.
        val cursor = playhead.peek(framesWritten)
        val elapsed = cursor + offsetMs * 1000 - replacement.startUs
        val frames = (elapsed * replacement.decoder.outputFormat.sampleRate + 500_000) / 1_000_000
        if (fadeRemaining > 0 || displaySwitched || old.directDsd || replacement.directDsd || pureAudio() ||
            elapsed < 0 || old.decoder.outputFormat.channels != replacement.decoder.outputFormat.channels ||
            !replacement.decoder.trimForUpgrade(frames)) {
            replacement.decoder.close()
            com.cosmotune.music.data.sources.AudioSourceComparisons.explain(
                com.cosmotune.music.data.sources.TrackMatcher.targetOf(old.song), replacement.stream.sourceId,
                com.cosmotune.music.data.sources.AudioSourceComparisons.Decision.RETAINED, ticket = replacement.stream.comparison)
            return
        }
        replacement.decoder.blendIn(old.decoder.overlap(), old.decoder.outputFormat.sampleRate)
        DesktopTrackLog.log("decoder handover: appended at ${cursor / 1000}ms, offset ${offsetMs}ms, " +
            "${framesWritten - sink.framesPlayed()} device frames queued")
        replacement.mixHandoff = old.mixHandoff
        current = replacement
        old.decoder.close()
        _state.update { state ->
            if (state.song?.videoId != replacement.song.videoId) state else state.copy(
                streamFormat = replacement.decoder.measuredFormat, streamOffer = replacement.stream.format,
                streamSourceId = replacement.stream.sourceId, searchingBetter = false)
        }
    }

    /** Manual replacement resets the sink while preserving the next deck. */
    private fun replaceCurrent(track: Track, playWhenReady: Boolean) {
        // An upgrade that arrives after the handoff has begun is no longer worth interrupting the
        // audible transition. Keep the running pair intact and retire the unused decoder.
        if (fadeRemaining > 0 || displaySwitched) {
            track.decoder.close()
            return
        }
        sink.flush()
        framesWritten = sink.framesPlayed()
        track.mixHandoff = current?.let { it.song.videoId == track.song.videoId && it.mixHandoff } == true
        clearTransitionEffects()
        startTrack(track, playWhenReady)
    }

    private fun clearTransitionEffects() {
        activePlan = null
        transitionEcho = null
        transitionBeatRepeat = null
        transitionReverb = null
        transitionTexture = null
        beatRepeatActive = false
        beatRepeatLatched = false
        reverbActive = false
        textureActive = false
        outgoingFilter.open()
        incomingFilter.open()
    }

    private fun startTrack(track: Track, playWhenReady: Boolean) {
        // Never the one being started: a restart of the current track would otherwise close the
        // decoder it is about to read from.
        if (current !== track) current?.decoder?.close()
        current = track
        fadeRemaining = 0
        mixWatchdog.resetClocks()

        val decoded = track.decoder.outputFormat
        if (track.directDsd && (volume != 1f || playbackRate != 1f || audibleTuning().pitchSemitones != 0)) {
            stopDirectDsd("Direct DSD requires player volume 100% and speed 1×. Disable direct DSD and replay for PCM conversion.")
            return
        }
        // Only renegotiate when the device would actually have to change.
        val output = if (track.dsdTransport != null) sink.openDsd(decoded, track.dsdTransport) else if (
            !sink.isOpen ||
            sink.dsdTransport != null ||
            !sink.isUsingSelection(DesktopAudioDevices.selected.value) ||
            sink.format.sampleRate != decoded.sampleRate ||
            sink.format.channels != decoded.channels
        ) {
            sink.open(decoded.copy(bytesPerSample = precisionBytes(), isFloat = preferFloat))
        } else {
            Result.success(sink.format)
        }
        output.onFailure { failure ->
            paused = true
            DesktopTrackLog.log("audio output failed: ${failure.message}")
            _state.update { it.copy(isPlaying = false, error = "No audio output: ${failure.message}") }
            return
        }
        sink.gain = outputGain()
        framesWritten = sink.framesPlayed()
        speedProcessor = DesktopAudioSpeed(sink.format.channels, sink.format.sampleRate)
        pitchResampler = com.cosmotune.audio.PitchResampler(sink.format.channels)
        spatial = DesktopSpatialAudio(sink.format.channels, sink.format.sampleRate)
        spatialIncoming = DesktopSpatialAudio(sink.format.channels, sink.format.sampleRate)
        equalizer.configure(sink.format.channels, sink.format.sampleRate)
        equalizerIncoming.configure(sink.format.channels, sink.format.sampleRate)
        silence = DesktopSilenceSkipper(sink.format.channels, sink.format.sampleRate)
            .apply { enabled = skipSilence(track) }
        outgoingFilter.configure(sink.format.channels, sink.format.sampleRate)
        incomingFilter.configure(sink.format.channels, sink.format.sampleRate)
        resetPlayhead(track, track.startUs)
        paused = !playWhenReady
        publishTrack(track, isPlaying = playWhenReady)
    }

    /** Reopens the output on the current decoder, keeping the track playing. */
    private fun reconfigureSink() {
        com.cosmotune.audio.HeadphoneComparison.stop()
        val track = current ?: return
        if (track.directDsd) {
            stopDirectDsd("Direct DSD output changed. Replay on the confirmed DAC, or disable direct DSD for PCM conversion.")
            return
        }
        val decoded = track.decoder.outputFormat
        // Where the next block written carries on from: what was queued on the old line is dropped
        // with it, and the decoder is already past it.
        val positionUs = playhead.peek(framesWritten)
        sink.open(decoded.copy(bytesPerSample = precisionBytes(), isFloat = preferFloat))
            .onSuccess {
                sink.gain = outputGain()
                framesWritten = sink.framesPlayed()
                buildChain()
                // A reopened line counts frames from zero again, so the clock has to be rebased
                // onto wherever the track had got to.
                resetPlayhead(track, positionUs)
            }
            .onFailure { failure ->
                _state.update { it.copy(error = "No audio output: ${failure.message}") }
            }
    }

    private fun buildChain() {
        speedProcessor = DesktopAudioSpeed(sink.format.channels, sink.format.sampleRate)
        pitchResampler = com.cosmotune.audio.PitchResampler(sink.format.channels)
        spatial = DesktopSpatialAudio(sink.format.channels, sink.format.sampleRate)
        spatialIncoming = DesktopSpatialAudio(sink.format.channels, sink.format.sampleRate)
        equalizer.configure(sink.format.channels, sink.format.sampleRate)
        equalizerIncoming.configure(sink.format.channels, sink.format.sampleRate)
        silence = DesktopSilenceSkipper(sink.format.channels, sink.format.sampleRate)
            .apply { enabled = skipSilence(current) }
        outgoingFilter.configure(sink.format.channels, sink.format.sampleRate)
        incomingFilter.configure(sink.format.channels, sink.format.sampleRate)
    }

    /** Asks for a track to be analysed, if Automix is on and there is anything to analyse. */
    private fun requestAnalysis(track: Track) {
        if (!automixEnabled || pureAudio()) return
        val seconds = (track.decoder.durationUs ?: 0L) / 1_000_000.0
        val known = seconds.takeIf { it > 0 }
            ?: (track.song.durationText.durationSeconds())
        analyzer.request(track.song, track.stream, known)
    }

    /** Measures the pair around the playhead — the playing track first, then the one after it. */
    private fun requestAnalysisAround(track: Track) {
        if (!automixEnabled || pureAudio()) return
        val next = upcoming
        // A track held back from read-ahead has no decoder yet, but is measured all the same.
        val held = if (next == null) nextSong else null
        if (track.song.isVideoOrigin || next?.song?.isVideoOrigin == true || held?.isVideoOrigin == true) return
        requestAnalysis(track)
        next?.let(::requestAnalysis)
        held?.let { analyzer.request(it, nextLocalStream, it.durationText.durationSeconds()) }
    }

    private fun resetProcessors() {
        speedProcessor?.reset()
        pitchResampler?.reset()
        spatial?.reset()
        spatialIncoming?.reset()
        equalizer.reset()
        equalizerIncoming.reset()
        silence?.reset()
    }

    private fun performSeek(millis: Long) {
        // Past the midpoint the listener is looking at — and seeking in — the incoming song, so
        // the blend is finished on the spot and the seek lands on that one.
        if (displaySwitched && upcoming != null) promoteUpcoming()
        val track = current ?: return
        val landed = track.decoder.seek(millis * 1_000)
        // TEMP seek diagnostics.
        DesktopTrackLog.log("seek performed: ${millis}ms on '${track.song.title}' ${if (landed) "ok" else "FAILED"}")
        // The stretcher still holds audio from before the seek, which would play first; and a
        // listener who has moved the playhead is past the handoff, so the ease ends here — as it
        // does on Android.
        track.dropTempo()
        sink.flush()
        framesWritten = sink.framesPlayed()
        resetProcessors()
        resetPlayhead(track, millis * 1_000)
        // Cleared by [play] once the first of the new position's audio is on its way out.
        _state.update {
            it.copy(
                positionMs = millis,
                positionSampledAtNanos = System.nanoTime(),
                seeks = it.seeks + 1,
                awaitingAudio = true,
            )
        }
    }

    /** The track a second look is running for, started as it began playing. */
    @Volatile
    private var searchingBetterFor: String? = null

    /**
     * The incoming track whose raced resolve is still waiting on a better copy — see
     * [upgradeIncoming]. Separate from [searchingBetterFor] because both can be running at once:
     * the playing track's search and the next one's.
     */
    @Volatile
    private var incomingSearchingFor: String? = null

    /** How much of the incoming track the blend has already played, in source time. */
    private fun incomingElapsedUs(): Long =
        (incomingSourceFrames * 1_000_000.0 / sink.format.sampleRate.coerceAtLeast(1)).toLong()

    private fun publishTrack(track: Track, isPlaying: Boolean, positionUs: Long = track.startUs) {
        DesktopExtras.offerAudioForLyricsOffset(track.song.videoId, track.stream)
        _state.value = DesktopPlaybackState(
            song = track.song,
            isPlaying = isPlaying,
            volume = volume,
            isLoading = false,
            positionMs = positionUs / 1_000,
            positionSampledAtNanos = System.nanoTime(),
            // A track opened, or the playing one replaced, starts the playhead somewhere new.
            seeks = _state.value.seeks + 1,
            durationMs = (track.decoder.durationUs ?: 0L) / 1_000,
            // What the decoder is actually being fed, falling back to what the source promised only
            // until something has been measured.
            streamFormat = track.decoder.measuredFormat,
            streamOffer = track.stream.format,
            streamSourceId = track.stream.sourceId,
            searchingBetter = track.song.videoId.let { it == searchingBetterFor || it == incomingSearchingFor },
            smartAnalysis = analysisStatus(track),
        )
    }

    /** Position from what the device has actually rendered, not from what has been decoded. */
    private fun publishPosition(track: Track) {
        val format = sink.format
        if (format.sampleRate == 0) return
        if (displaySwitched) {
            val incoming = upcoming ?: return
            val positionMs = incomingHeardUs(incoming) / 1_000
            val sampledAt = System.nanoTime()
            if (_state.value.positionMs / 250 == positionMs / 250) return
            _state.update {
                it.copy(
                    positionMs = positionMs,
                    positionSampledAtNanos = sampledAt,
                    isPlaying = !paused,
                    mixing = isSmartMixInProgress(),
                )
            }
            return
        }
        val positionMs = (playhead.at(sink.framesPlayed()) / 1_000).coerceAtLeast(0)
        // Taken with the reading, here on the audio thread: see DesktopPlaybackState.
        val sampledAt = System.nanoTime()
        if (_state.value.song?.videoId != track.song.videoId) return
        requestAnalysisAround(track)
        val status = analysisStatus(track)
        // Published when the clock moves *or* when Automix's answer does.
        val moved = _state.value.positionMs / 250 != positionMs / 250
        if (moved && outageOpen) onAudible(track.song)
        if (!moved && _state.value.smartAnalysis == status) return
        _state.update {
            it.copy(
                positionMs = positionMs,
                positionSampledAtNanos = sampledAt,
                isPlaying = !paused,
                smartAnalysis = status,
                mixing = isSmartMixInProgress(),
            )
        }

        maybeStartCrossfade(track, positionMs)
    }

    /**
     * Matches Android's Automix signal: a plain equal-power fallback is still a crossfade, but it
     * does not light the Automix animation unless analysis changed the style, cue or tempo.
     */
    private fun isSmartMixInProgress(): Boolean {
        val plan = activePlan ?: return false
        return automixEnabled && fadeRemaining > 0 && (
            plan.transitionStyle == TransitionStyle.DJ_BLEND ||
                plan.transitionStyle == TransitionStyle.DJ_FILTER ||
                plan.incomingCueTime > 0.0 ||
                plan.incomingPlaybackRate != 1.0
            )
    }

    /** Both halves of the next transition, for the player's Automix line. */
    private fun analysisStatus(track: Track): SmartAnalysis = SmartAnalysis(
        current = analyzer.stateFor(track.song.videoId),
        next = analyzer.stateFor(upcoming?.song?.videoId ?: nextSong?.videoId.orEmpty()),
    )

    private fun maybeStartCrossfade(track: Track, positionMs: Long) {
        val incoming = upcoming
        if (bypassProcessing || track.directDsd || incoming?.directDsd == true) {
            _state.update { it.copy(transitionWindow = null) }
            return
        }
        if (incoming == null) {
            // A next track not open yet — held back from read-ahead, or still resolving — is
            // still planned for on its catalogue length, so the marker shows from the start of the
            // song rather than only once the incoming deck is open.
            val held = nextSong
            val duration = (track.decoder.durationUs ?: 0L) / 1_000
            if (held == null || duration <= 0) {
                _state.update { it.copy(transitionWindow = null) }
                return
            }
            val nextMs = (held.durationText.durationSeconds() * 1_000).toLong()
            val plan = transitionPlan(track, held, nextMs, positionMs, duration)
            publishTransitionWindow(track, plan, duration)
            armAddonUpcoming(held, plan, positionMs, duration)
            return
        }
        if (fadeRemaining > 0) return
        val duration = (track.decoder.durationUs ?: return) / 1_000
        if (duration <= 0) return

        val plan = transitionPlan(track, incoming.song, (incoming.decoder.durationUs ?: 0L) / 1_000, positionMs, duration)
        publishTransitionWindow(track, plan, duration)

        if (!plan.shouldStart || plan.blocked) return
        armIncomingBlend(incoming, plan)
    }

    /**
     * Open the blend that is already armed on both decks. Shared by the position-gated planner and
     * by a manual skip that asks to mix now: the only difference is which [TransitionPlan] is handed
     * in, so both routes get the same cue, tempo, echo and texture arming.
     */
    private fun armIncomingBlend(incoming: Track, plan: TransitionPlan) {
        if (pureAudio() || !mixWatchdog.overlapAllowed) return
        // The final stretch is shared after mixing; unequal song tunings must hand over
        // without overlapping so one song's pitch/rate cannot process the other recording.
        val outgoingTuning = tuningFor(current?.song?.videoId)
        if (outgoingTuning != tuningFor(incoming.song.videoId)) return
        blendTuning = outgoingTuning
        if (current?.directDsd == true || incoming.directDsd) return
        val seconds = plan.fadeSeconds.takeIf { it > 0 } ?: return
        // A planned transition says where the incoming track should be entered, which is the whole
        // difference between Automix and a crossfade.
        if (plan.incomingCueTime > 0) {
            val cueUs = (plan.incomingCueTime * 1_000_000).toLong()
            incoming.decoder.seek(cueUs)
            // The track now begins here, and every position reported for it is measured from it.
            // Left at zero, the scrubber and the lyrics ran the whole cue behind the audio for the
            // rest of the track — which only a manual seek could put right.
            incoming.startUs = cueUs
        }
        DesktopTrackLog.log(
            "transition into '${incoming.song.title}': ${"%.1f".format(seconds)}s" +
                ", ${plan.transitionStyle}" +
                (if (plan.transitionBeats > 0) ", ${plan.transitionBeats} beats" else "") +
                (if (plan.incomingCueTime > 0) ", cued at ${"%.1f".format(plan.incomingCueTime)}s" else ""),
        )
        fadeTotal = (seconds * sink.format.sampleRate * sink.format.channels).toInt()
        val echoTail = (echoTailSeconds(plan.echoSeconds) * sink.format.sampleRate * sink.format.channels).toInt()
        // The beat-roll and reverb-tail are the subtler alternative to a planned echo, so they only
        // arm on a smart DJ transition the planner gave no echo to, and never stack with one.
        val djStyle = plan.transitionStyle == TransitionStyle.DJ_BLEND ||
            plan.transitionStyle == TransitionStyle.DJ_FILTER
        val noEcho = plan.echoSeconds <= 0.0
        beatRepeatActive = noEcho && djStyle && plan.beatSeconds > 0.0 && plan.transitionBeats >= 4
        reverbActive = noEcho && djStyle
        val textureKind = if (noEcho && djStyle) chooseTexture(plan) else TransitionTexture.NONE
        textureActive = textureKind != TransitionTexture.NONE
        beatRepeatLatched = false
        transitionBeatRepeat = if (beatRepeatActive) {
            val division = if (plan.beatSeconds < EIGHTH_NOTE_MAX_BEAT_SECONDS) 2.0 else 1.0
            DesktopTransitionBeatRepeat(sink.format.sampleRate, sink.format.channels)
                .also { it.configure(plan.beatSeconds / division) }
        } else null
        transitionReverb = if (reverbActive) {
            DesktopTransitionReverb(sink.format.sampleRate, sink.format.channels).also { it.reset() }
        } else null
        transitionTexture = if (textureActive) {
            newTexture(textureKind, sink.format.sampleRate, sink.format.channels).also { it.reset() }
        } else null
        val fxTail = (
            (if (beatRepeatActive) ROLL_TAIL_SECONDS else 0.0) +
                (if (reverbActive) REVERB_TAIL_SECONDS else 0.0) +
                (if (textureActive) TEXTURE_TAIL_SECONDS else 0.0)
            ).let { (it * sink.format.sampleRate * sink.format.channels).toInt() }
        transitionTotal = fadeTotal + echoTail + fxTail
        fadeRemaining = transitionTotal
        mixWatchdog.resetClocks()
        incomingSourceFrames = 0.0
        activePlan = plan
        incoming.tempo = if (plan.incomingPlaybackRate > 1.0001) {
            DesktopTempoBuffer(sink.format.channels, sink.format.sampleRate).also {
                it.speed = plan.incomingPlaybackRate.toFloat()
            }
        } else null
        incoming.tempoRate = plan.incomingPlaybackRate.coerceAtLeast(1.0)
        transitionEcho = if (plan.echoSeconds > 0.0) {
            DesktopTransitionEcho(sink.format.sampleRate, sink.format.channels).also { it.configure(plan.echoSeconds) }
        } else null
        outgoingFilter.flush()
        incomingFilter.flush()
        blendActive = true
    }

    /**
     * Which texture the outgoing tail gets for this plan, read from what the planner already knows
     * about the pair rather than from a user choice — one effect is applied per transition, never a
     * stack. Fast, sparse material takes the bit-crush; a tempo gap between the two grids takes the
     * phaser's whoosh to bridge it; slow, sustained material takes the vibrato's pitch sway; two
     * vocals singing over each other take the stereo spread to pull them apart. The flanger is the
     * default when nothing more specific applies.
     */
    private fun chooseTexture(plan: TransitionPlan): TransitionTexture {
        val bpm = plan.outgoingBpm
        if (bpm <= 0.0) return TransitionTexture.FLANGER
        val gap = kotlin.math.abs(plan.incomingBpm - plan.outgoingBpm)
        return when {
            plan.vocalOverlap >= 0.5 -> TransitionTexture.STEREO
            bpm >= 128.0 && plan.vocalOverlap <= 0.15 -> TransitionTexture.CRUSH
            gap > 4.0 -> TransitionTexture.PHASER
            bpm < 95.0 -> TransitionTexture.VIBRATO
            else -> TransitionTexture.FLANGER
        }
    }

    private fun newTexture(
        kind: TransitionTexture,
        sampleRate: Int,
        channels: Int,
    ): DesktopTransitionTexture = when (kind) {
        TransitionTexture.CRUSH -> DesktopTransitionCrush(sampleRate, channels)
        TransitionTexture.PHASER -> DesktopTransitionPhaser(sampleRate, channels)
        TransitionTexture.VIBRATO -> DesktopTransitionVibrato(sampleRate, channels)
        TransitionTexture.STEREO -> DesktopTransitionStereo(sampleRate, channels)
        else -> DesktopTransitionFlanger(sampleRate, channels)
    }

    /** The marker on the scrubber, showing where the mix will happen before it happens. */
    private fun publishTransitionWindow(track: Track, plan: TransitionPlan, duration: Long) {
        val status = analysisStatus(track)
        val markable = !plan.blocked &&
            plan.markerVisible &&
            status.current == TrackAnalysisState.ANALYSED &&
            status.next in MEASURED_ENOUGH_TO_ENTER_ON
        _state.update {
            it.copy(
                transitionWindow = if (markable) {
                    TransitionWindow(
                        start = (plan.transitionStart * 1_000.0 / duration).toFloat().coerceIn(0f, 1f),
                        end = (plan.transitionEnd * 1_000.0 / duration).toFloat().coerceIn(0f, 1f),
                    )
                } else {
                    null
                },
            )
        }
    }

    /**
     * Resolves the held-back addon track once the transition into it is [ADDON_ARM_LEAD_MS] away —
     * Android's arming, with a longer lead because an addon is slower to answer than a cache.
     *
     * The plan is made on the next song's catalogue length, since it has no decoder yet; the
     * analysis it reads is already there, measured on YouTube Opus. A track that would not blend
     * is armed the same distance before its end, so the hand-over is still gapless.
     */
    private fun armAddonUpcoming(song: Song, plan: TransitionPlan, positionMs: Long, duration: Long) {
        if (awaitingArm.get() !== song) return
        val startMs = if (!plan.blocked && plan.fadeSeconds > 0) {
            (plan.transitionStart * 1_000).toLong()
        } else {
            duration - transitionSecondsFor(song) * 1_000L
        }
        if (startMs - positionMs > ADDON_ARM_LEAD_MS) return
        // Whichever of this thread and a newer [prepareNext] gets there first owns it.
        if (!awaitingArm.compareAndSet(song, null)) return
        DesktopTrackLog.log(
            "arming '${song.title}' ${"%.1f".format((startMs - positionMs).coerceAtLeast(0) / 1_000.0)}s " +
                "before its transition",
        )
        resolveUpcoming(song)
    }

    /** What the shared planner makes of this pair. */
    private fun transitionPlan(
        track: Track,
        next: Song,
        nextDurationMs: Long,
        positionMs: Long,
        durationMs: Long,
    ): TransitionPlan {
        if (com.cosmotune.settings.Extras.settings.abLoop.value?.songId == track.song.videoId) return TransitionPlan()
        if (mixWatchdog.overlapAllowed && !pureAudio()) {
            TransitionAudition.forPair(track.song.videoId, next.videoId)?.let { return it.plan(positionMs, durationMs) }
        }
        val manualSeconds = crossfadeSeconds
        val smart = automixEnabled && mixWatchdog.beatMatchAllowed
        if (!mixWatchdog.overlapAllowed || !automixEnabled && manualSeconds <= 0) return TransitionPlan()
        val album = albumPlayThrough == (track.song.videoId to next.videoId)
        // A plain crossfade over an album's joins is exactly what gapless protection is for: no
        // overlap, the same hand-over as crossfade off. Automix gets the planner's own gapless plan.
        if (album && !smart) return TransitionPlan()
        return planTransition(
            analysis = analyzer.analysisFor(track.song.videoId),
            nextAnalysis = analyzer.analysisFor(next.videoId),
            currentTrack = track.song.transitionInfo(durationMs),
            nextTrack = next.transitionInfo(nextDurationMs),
            currentTime = positionMs / 1_000.0,
            duration = durationMs / 1_000.0,
            fadeSeconds = if (manualSeconds > 0) manualSeconds.toDouble() else AUTOMIX_FALLBACK_SECONDS.toDouble(),
            mode = if (smart) CrossfadeMode.SMART else CrossfadeMode.STANDARD,
            albumSequential = album,
            advanced = smart,
            // A fixed phrase length only means anything under Automix; a manual
            // crossfade keeps its slider length.
            phraseBars = if (smart) automixPhraseBars else 0,
            // The last/first 30 s window; the phone's planner calls leave it off.
            mixWindow = true,
        )
    }

    private fun closeEverything() {
        current?.decoder?.close()
        upcoming?.decoder?.close()
        current = null
        upcoming = null
        sink.close()
    }

    // ---- output precision ------------------------------------------------

    @Volatile private var preferFloat = false
    @Volatile private var spatialEnabled = false

    @Volatile private var equalizerEnabled = false

    @Volatile private var equalizerCurve: EqCurve = EqCurve.FLAT

    @Volatile private var equalizerBalance = 0f
    @Volatile private var skipSilenceEnabled = false
    @Volatile private var automixPerformance = AutomixPerformanceMode.BALANCED

    /** Android's "Automix performance": how much CPU background analysis may use. */
    fun setAutomixPerformance(mode: AutomixPerformanceMode) {
        automixPerformance = mode
    }

    /** Android's "Spatial audio". */
    /**
     * Aims the equaliser.
     *
     * The curve is rendered by the caller because working out the make-up attenuation walks the
     * whole response ([EqCurve]), and the audio thread is the one place that must not do that.
     */
    fun setEqualizer(enabled: Boolean, curve: EqCurve, balance: Float) {
        equalizerCurve = curve
        equalizerBalance = balance.coerceIn(-1f, 1f)
        equalizerEnabled = enabled
    }

    fun setSpatialAudio(enabled: Boolean) {
        spatialEnabled = enabled
    }

    /** Android's "Skip silence", on the same terms. */
    fun setSkipSilence(enabled: Boolean) {
        skipSilenceEnabled = enabled
        if (!skipSilence(current)) silence?.reset()
    }

    private fun skipSilence(track: Track?): Boolean = track?.song?.takeIf { it.videoId.startsWith("podio:episode:") }
        ?.podcastSkipSilence ?: skipSilenceEnabled

    private fun precisionBytes(): Int = if (preferFloat) 4 else 2

    /** Android's "Output precision", which is two rungs there and two here. */
    fun setOutputPrecision(mode: String) {
        val wanted = mode.uppercase() == "FLOAT_32"
        if (wanted == preferFloat) return
        preferFloat = wanted
        commands += Command.Reconfigure
    }

    /**
     * The whole signal chain as it stands, for the pipeline readout: what arrived, what decoded it,
     * whether it is being resampled, what is processing it, and what it is being written to.
     */
    internal fun pipeline(): DesktopAudioPipeline {
        val track = current
        val pure = pureAudio()
        val processing = !pure && track?.directDsd != true
        val tuning = tuningFor(track?.song?.videoId)
        val extras = com.cosmotune.settings.Extras.settings
        val decoded = track?.decoder?.outputFormat
        val out = sink.format
        return DesktopAudioPipeline(
            sourceFormat = if (track?.directDsd == true) track.decoder.measuredFormat else track?.stream?.format,
            decoderName = track?.stream?.format?.codec,
            dsdOverPcm = track?.dsdTransport == DesktopDsdTransport.DOP && sink.dsdTransport == DesktopDsdTransport.DOP,
            nativeDsd = track?.dsdTransport == DesktopDsdTransport.ALSA_NATIVE && sink.dsdTransport == DesktopDsdTransport.ALSA_NATIVE,
            decodedSampleRateHz = decoded?.sampleRate,
            decodedChannels = decoded?.channels,
            outputSampleRateHz = out.sampleRate.takeIf { sink.isOpen },
            outputChannels = out.channels.takeIf { sink.isOpen },
            outputIsFloat = out.isFloat.takeIf { sink.isOpen },
            outputBytesPerSample = out.bytesPerSample.takeIf { sink.isOpen },
            deviceName = sink.deviceName,
            bufferBytes = sink.bufferBytes,
            pureAudio = pure,
            equalizerEnabled = processing && equalizerEnabled,
            skipSilence = processing && skipSilence(track),
            outputApi = sink.outputApi,
            directOutput = sink.isDirect,
            processingStage = when {
                track?.directDsd == true -> null
                extras.maxVolumeGain < 1f -> "maximum volume cap"
                sleepFadeGain < 1f -> "sleep timer"
                pure -> null
                fadeRemaining > 0 -> "crossfade or Automix"
                tuning.speed != 1f || (track?.tempo != null && !track.tempoDrained) -> "time stretching"
                tuning.pitchSemitones != 0 -> "pitch shift"
                extras.volumeBoostGain > 1f -> "volume boost"
                extras.effectNow() != com.cosmotune.audio.SoundEffect.NONE -> "sound effects"
                com.cosmotune.audio.KaraokeDsp.level.value > 0f -> "karaoke"
                spatialEnabled && track?.stream?.isDolbyAtmos != true -> "spatial processing"
                else -> null
            },
            loudnessActive = track != null && processing && loudnessNormalization && (
                if (track.stream.sourceId == "youtube") com.cosmotune.music.data.innertube.StreamResolver.loudnessDbFor(track.song.videoId)
                else com.cosmotune.audio.LibraryLoudness.loudnessDbFor(track.song.videoId)
                ) != null,
            volumeBelowFull = volume < 1f && track?.directDsd != true,
            systemName = when {
                DesktopPlatform.isWindows -> "Windows"
                DesktopPlatform.isMac -> "macOS"
                else -> "the system"
            },
        )
    }

    private fun stopDirectDsd(message: String) {
        paused = true
        _state.update { it.copy(isPlaying = false, awaitingAudio = false, error = message) }
        DesktopOutputMode.status.value = message
    }

    /** What the device actually accepted, for the settings screen to report. */
    fun outputSummary(): String = if (!sink.isOpen) "Not started" else with(sink.format) {
        val depth = if (isFloat) "32-bit float" else "${bytesPerSample * 8}-bit"
        "$depth · ${sampleRate / 1000.0} kHz · ${if (channels == 2) "stereo" else "$channels ch"}"
    }

    companion object {
        /** How many times a lossy substitute is asked to be beaten before the question is closed. */
        private const val LOSSLESS_FOLLOW_UPS = 2

        /** Avoid a decoder seek for sub-tick drift while an upgraded rendition is opening. */
        private const val UPGRADE_RESEEK_THRESHOLD_MS = 250L
        /** How far before the playhead an aligned upgrade opens, so its comparison window is decoded. */
        private const val UPGRADE_ALIGN_PREROLL_MS = 3_500L

        /** Enough of a measurement on the incoming track to cue into it. */
        val MEASURED_ENOUGH_TO_ENTER_ON = setOf(
            TrackAnalysisState.ANALYSED,
            TrackAnalysisState.REFINING,
        )

        /** Where in a blend the player moves to the incoming song: halfway, as on Android. */
        private const val DISPLAY_SWITCH_AT = 0.5f

        /** Jitter tolerated in a republished beat anchor; see [publishBlend]. */
        private const val ANCHOR_TOLERANCE_NANOS = 25_000_000L

        private const val MIX_END_PADDING_FRAMES = 2_048
        private const val MIX_DECODE_POLL_MS = 20L

        /** How often a waiting reconnect asks the operating system whether the network is back. */
        private const val NETWORK_POLL_MS = 1_000L
        private const val MIX_END_TOLERANCE_US = 2_000_000L
        private const val DEFAULT_TEMPO_OUTPUT_SAMPLES = 4_096
        private const val TEMPO_STEP_PER_BEAT = 0.0075
        private const val EASE_FALLBACK_SECONDS = 0.5

        /**
         * How far ahead of its transition a held-back addon track is resolved and opened. Android
         * arms 4s ahead from a disk cache; an addon has a network round trip or two and a fresh
         * stream to open, and an incoming track that is not ready by the transition misses it.
         */
        private const val ADDON_ARM_LEAD_MS = 15_000L

        /** How long a better copy waits for the blend into its track to finish: up to a minute. */
        private const val BLEND_WAIT_POLLS = 300
        private const val BLEND_WAIT_POLL_MS = 200L

        const val MAX_CROSSFADE_SECONDS = 12
        const val AUTOMIX_FALLBACK_SECONDS = 6

        // ---- outgoing-track FX for a smart transition the planner gave no echo ----
        // A beat faster than this slices on the 1/8 (half-beat); slower material rolls on the 1/4
        // (whole beat), so the repeat never turns into a machine-gun at high tempi.
        private const val EIGHTH_NOTE_MAX_BEAT_SECONDS = 0.4
        /** Where in the fade the roll freezes and starts repeating, and how loud its send peaks. */
        private const val ROLL_START = 0.55f
        private const val ROLL_SEND = 0.5f
        /** Extra blend time so the roll and the reverb ring out after the outgoing dry is gone. */
        private const val ROLL_TAIL_SECONDS = 0.9
        private const val REVERB_TAIL_SECONDS = 1.4
        /** The reverb opens over the last part of the fade and holds through the tail. */
        private const val REVERB_START = 0.5f
        private const val REVERB_SEND = 0.55f
        /** The texture send widens or grits the outgoing tail over the last stretch of the fade. */
        private const val TEXTURE_START = 0.4f
        private const val TEXTURE_SEND = 0.4f
        private const val TEXTURE_TAIL_SECONDS = 0.6
    }
}
