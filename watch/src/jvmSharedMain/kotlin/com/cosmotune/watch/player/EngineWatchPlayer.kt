package com.cosmotune.watch.player

import com.cosmotune.video.model.SubtitleTrack
import com.cosmotune.video.player.EngineTrack
import com.cosmotune.video.player.MediaInput
import com.cosmotune.video.player.PlaybackRequest
import com.cosmotune.video.player.PlaybackUiState
import com.cosmotune.video.player.PlayerSnapshot
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.PlayerErrorKind
import com.cosmotune.video.player.TrackType
import com.cosmotune.video.player.UrlKind
import com.cosmotune.video.player.VideoPlayback
import com.cosmotune.video.player.VideoPlayerEngine
import com.cosmotune.watch.ServerDefaultSubtitle
import com.cosmotune.watch.WatchPlayer
import com.cosmotune.watch.model.PlexWeb
import com.cosmotune.watch.WatchPlaybackLease
import com.cosmotune.watch.WatchPlayerState
import com.cosmotune.watch.WatchPlayerStatus
import com.cosmotune.watch.WatchRepository
import com.cosmotune.watch.SourcesState
import com.cosmotune.watch.isReleased
import com.cosmotune.watch.routesWith
import com.cosmotune.watch.model.AudioTrack
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamHint
import com.cosmotune.watch.model.StreamProtocol
import com.cosmotune.watch.model.Subtitle
import com.cosmotune.watch.model.SubtitleOrigin
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.WatchProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/**
 * [WatchPlayer] on the platform's [VideoPlayerEngine] (Video mode's own engine: Media3 on the phone and TV, libmpv on the
 * desktop). Resolves the target, starts the best copy at the saved position (or [WatchPlayer.open]'s), lists the engine's
 * audio and subtitle tracks, loads external subtitles, fails over to the next copy on an error, saves progress every
 * [saveEveryMs] and when it stops, and moves on to the next episode at the end (with a countdown in the last
 * [countdownMs]). Video's controller resolves YouTube titles and can switch to its embedded player.
 */
class EngineWatchPlayer(
    private val repository: WatchRepository,
    engine: VideoPlayerEngine,
    /** For hosts with only a native engine. */
    private val onYouTube: (videoId: String, startMs: Long) -> Unit = { _, _ -> },
    /** Stops what Video mode itself plays before Watch loads the engine. */
    private val stopOthers: () -> Unit = {},
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val now: () -> Long = System::currentTimeMillis,
    private val saveEveryMs: Long = 10_000,
    private val countdownMs: Long = 20_000,
    /** How many episodes play in a row, untouched, before the next waits for the viewer to say they are still watching. */
    private val stillWatchingAfter: Int = 3,
    /** How long to wait for more plugins once one copy is found, before starting. */
    private val settleMs: Long = 1_500,
    private val tickMs: Long = 500,
    /** How long a torrent may buffer before it is picked up again where it stopped. */
    private val torrentStallMs: Long = 45_000,
    /** Hears the copy's sound for Sync automatically; null where the platform cannot decode it. */
    private val speech: com.cosmotune.watch.WatchSpeechSampler? = null,
    /** Reads a subtitle file's text (Sync automatically reads its times). */
    private val subtitleText: suspend (String) -> String = ::readSubtitleText,
    /** Draws seek thumbnails for files on this device that bring none; null where the platform cannot. */
    private val frames: com.cosmotune.watch.WatchFrameGrabber? = null,
    /** Where those thumbnails are kept (they are drawn once per file). */
    private val previewDir: java.io.File? = null,
    /** Live channels sometimes never leave LOADING, especially when the playlist has expired. */
    private val liveStallMs: Long = 15_000,
    /** Optional so hosts without Video mode can still play ordinary streams. */
    videoPlayback: VideoPlayback? = null,
) : WatchPlayer {
    private val video = videoPlayback?.let { WatchVideoEngine(engine, it, scope) }
    override val engine: VideoPlayerEngine = video ?: engine
    private val mutable = MutableStateFlow(WatchPlayerState())
    override val state: StateFlow<WatchPlayerState> = mutable.asStateFlow()

    private var job: Job? = null
    private var sourceRetry: Job? = null
    private var ticker: Job? = null
    private var playbackResolve: Job? = null
    private val playbackLock = Any()
    private var playbackId = 0L
    private var playbackLease: WatchPlaybackLease? = null
    @Volatile private var openingPositionMs: Long? = null
    @Volatile private var confirmedMs = 0L
    @Volatile private var interruptedMs: Long? = null
    private val tried = mutableSetOf<Pair<String, Int?>>()
    private var liveStarted = false
    private var external = listOf<Subtitle>()
    private val added = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Subtitles unpacked from ZIPs for the open title, deleted when another opens. */
    private val unpacked = mutableListOf<java.io.File>()
    private var lastSavedAt = 0L
    private var countdownCancelled = false
    private var autoNextDone = false
    /** Episodes played one after another with no pause or choice from the viewer; 1 for the one they started. */
    @Volatile private var inARow = 1
    /** Set while [advance] opens the next episode, so that opening does not count as the viewer's own choice. */
    @Volatile private var advancing = false
    private var lastCheckpoint: String? = null
    private var skipLookupKey: String? = null
    @Volatile private var remotePlayback = false
    override fun setRemotePlayback(active: Boolean) { remotePlayback = active }

    /** The copy the server was last told stopped, so finishing an episode and then opening the next one reports it once. */
    private var stoppedReportedFor: String? = null
    /** Whether the server's default subtitle was already applied to what plays, so the person's own choice (even Off) is never undone. */
    private var serverSubtitleApplied = false
    private var requestedAudio: String? = null

    init {
        scope.launch {
            engine.tracks.collect { tracks ->
                mutable.update { it.copy(audioTracks = audioOf(tracks), subtitles = subtitlesOf(tracks)) }
                applyRequestedAudio()
                applyServerSubtitle()
            }
        }
    }

    /** Wait for real track IDs. A source's advertised language order need not match the decoder's. */
    private fun applyRequestedAudio() = synchronized(playbackLock) {
        val language = requestedAudio ?: return@synchronized
        val tracks = engine.tracks.value.filter { track ->
            track.type == TrackType.AUDIO && track.language?.let {
                com.cosmotune.watch.LanguageCodes.same(it.replace('_', '-'), language)
            } == true
        }
        val match = tracks.firstOrNull() ?: return@synchronized
        requestedAudio = null
        if (tracks.none { it.selected }) engine.selectAudioTrack(match.id)
    }

    /** Shows the subtitle the server names as its default for this copy, once, while the person has chosen nothing. */
    private fun applyServerSubtitle() {
        val s = state.value
        if (serverSubtitleApplied || s.selectedSubtitleId != null) return
        val preferred = repository.preferences.value.sources.subtitles
        val pick = if (preferred != null) s.subtitles.firstOrNull { com.cosmotune.watch.LanguageCodes.same(it.language, preferred) }
            ?: return else ServerDefaultSubtitle.pick(s.stream, s.subtitles) ?: return
        serverSubtitleApplied = true
        selectSubtitle(pick.id)
    }

    /** The room host's length for what plays (a room item); a copy that differs by more than a minute is noted in the state. */
    @Volatile var roomDurationMs: Long? = null
    private var fallback: Stream? = null
    /** What plays after this item in its queue (the next video of the same torrent). */
    @Volatile private var queued: Pair<PlayTarget, Stream>? = null

    override fun open(target: PlayTarget, summary: TitleSummary?, stream: Stream?, startMs: Long?, hint: StreamHint?, fallback: Stream?) {
        this.fallback = fallback
        if (!advancing) inARow = 1
        queued = null
        remotePlayback = false
        skipLookupKey = null
        if (!advancing) saveNow(stopping = true)
        job?.cancel(); sourceRetry?.cancel(); ticker?.cancel(); releasePlayback()
        engine.unload()
        tried.clear(); external = emptyList(); added.clear(); countdownCancelled = false; autoNextDone = false
        // The previous title's unpacked subtitles; Android never runs deleteOnExit, so they would pile up in its cache.
        synchronized(unpacked) { unpacked.forEach { it.delete() }; unpacked.clear() }
        stallSince = 0L; resumedTorrent = null
        preloadJob?.cancel(); preloadJob = null; preloaded = null
        val muted = state.value.muted
        mutable.value = WatchPlayerState(WatchPlayerStatus.RESOLVING, target, summary, subtitleLine(target), isLive = target is PlayTarget.Live, muted = muted)
        job = scope.launch {
            val saved = if (target is PlayTarget.Live) null else runCatching { repository.progress(target.key) }.getOrNull()
            ensureActive()
            val start = startMs ?: saved?.takeIf { !it.completed }?.positionMs ?: 0L
            val wanted = hint ?: saved?.lastHint
            if (stream != null) {
                mutable.update { it.copy(streams = listOf(stream)) }
                play(stream, start)
                launch { collectSources(target, wanted, startWith = null) }
            } else collectSources(target, wanted, startWith = start)
            if (target is PlayTarget.EpisodeOf) {
                // A manual mark or a tracker update can invalidate a copy already preloaded for this episode.
                repository.progressRevision.collectLatest {
                    val next = runCatching { repository.nextEpisode(target.key) }.getOrNull()
                        ?.takeIf { it.isReleased(repository.today()) }
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    if (state.value.target != target || state.value.nextEpisode == next) return@collectLatest
                    preloadJob?.cancel()
                    preloadJob = null
                    preloaded = null
                    mutable.update { if (it.target == target) it.copy(nextEpisode = next, nextEpisodeInMs = null) else it }
                }
            } else if (target is PlayTarget.Item) {
                // A torrent of several videos (a season, a course) plays straight through: the next one counts down like an episode.
                val next = runCatching { repository.queueNext(target) }.getOrNull()
                queued = next
                (next?.first as? PlayTarget.Item)?.let { item ->
                    mutable.update { it.copy(nextEpisode = com.cosmotune.watch.model.Episode(item.key, item.key, 1, 1, item.name)) }
                }
            }
        }
    }

    /** Fills [WatchPlayerState.streams] as plugins answer; with [startWith], starts the best copy once the list settles. */
    private suspend fun collectSources(target: PlayTarget, hint: StreamHint?, startWith: Long?) = coroutineScope {
        val updates = repository.sources(target, hint).produceIn(this)
        var settle: Deferred<Unit>? = null
        var started = startWith == null

        fun start(stream: Stream) {
            started = true
            settle?.cancel()
            settle = null
            play(stream, checkNotNull(startWith))
        }

        var last: SourcesState? = null
        while (true) {
            val timer = settle
            val update = if (timer == null) updates.receiveCatching() else select<ChannelResult<SourcesState>?> {
                timer.onAwait { null }
                updates.onReceiveCatching { it }
            }
            ensureActive()
            if (state.value.target?.key != target.key) {
                updates.cancel()
                return@coroutineScope
            }
            if (state.value.stream != null) {
                started = true
                settle?.cancel()
                settle = null
            }
            if (update == null) {
                settle = null
                if (!started) last?.best?.let(::start)
                continue
            }
            update.exceptionOrNull()?.let { throw it }
            val sources = update.getOrNull() ?: break
            last = sources
            synchronized(playbackLock) {
                mutable.update { it.withSources(sources) }
                val current = state.value
                if (started && current.status == WatchPlayerStatus.ERROR &&
                    sources.streams.any { it.isPlayable && (it.url to it.torrentFileIndex) !in tried }) {
                    failover(current.error ?: "That source failed")
                }
            }
            if (started) continue
            val best = sources.best ?: continue
            if (sources.done || settleMs <= 0) start(best)
            else if (settle == null) settle = async { delay(settleMs) }
        }
        settle?.cancel()
        if (!started) {
            val best = last?.best ?: fallback?.also { backup -> mutable.update { it.copy(streams = listOf(backup)) } }
            if (best != null) start(best)
            else mutable.update { it.copy(status = WatchPlayerStatus.NOT_FOUND, error =
                it.externalService?.let { name -> "Open Sources and choose $name to watch in your browser." }
                    ?: last?.errors?.values?.firstOrNull { it == com.cosmotune.watch.plugins.stremio.BundledTorrentPlayback.DISABLED }
                    ?: when {
                        last?.timedOut.orEmpty().isNotEmpty() -> "A source timed out before returning a playable copy. Retry or check the source in Plugins."
                        last?.errors.orEmpty().isNotEmpty() -> "A source could not answer and the others offered no playable copy. Retry or check Plugins."
                        else -> "Your enabled plugins returned no playable copy."
                    }) }
        }
    }

    private fun play(stream: Stream, startMs: Long, directLive: Boolean = false) {
        val current = state.value
        val target = current.target ?: return
        val attempt = releasePlayback()
        confirmedMs = startMs
        interruptedMs = null
        ticker?.cancel()
        video?.leaveVideo()
        stallSince = 0L
        tried += stream.url to stream.torrentFileIndex
        liveStarted = false
        serverSubtitleApplied = false
        stoppedReportedFor = null
        lastSavedAt = now()
        if (stream.isTorrent && !stream.isLive && target !is PlayTarget.Live) openingPositionMs = startMs
        mutable.update { it.copy(status = WatchPlayerStatus.LOADING, stream = stream, embedded = false, error = null, durationMs = stream.durationMs ?: 0, isLive = stream.isLive || target is PlayTarget.Live) }
        val rewind = !directLive && target is PlayTarget.Live && stream.protocol == StreamProtocol.HLS &&
            stream.isPublic && stream.headers.isEmpty() && repository.preferences.value.localLiveRewind
        if (stream.isTorrent || rewind) {
            stopOthers()
            engine.unload()
            val resolve = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                val lease = try {
                    if (rewind) repository.openLiveRewind(stream) ?: WatchPlaybackLease(stream.url) {}
                    else repository.openPlayback(stream)
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (error: Exception) {
                    ensureActive()
                    failover(error.message ?: "This torrent could not start.")
                    return@launch
                }
                synchronized(playbackLock) {
                    if (attempt != playbackId || !isActive) {
                        lease.close()
                    } else {
                        playbackLease = lease
                        lease.resolvedBy?.let { name -> mutable.update { it.copy(stream = stream.copy(source = stream.source.copy(pluginName = "${stream.source.pluginName}, $name"))) } }
                        load(stream, lease.url, openingPositionMs ?: startMs, current, target)
                        openingPositionMs = null
                        startTicker()
                    }
                }
            }
            synchronized(playbackLock) {
                if (attempt == playbackId) { playbackResolve = resolve; resolve.start() }
                else resolve.cancel()
            }
            return
        }
        when (stream.protocol) {
            StreamProtocol.EXTERNAL -> { failover("That source only opens elsewhere"); return }
            StreamProtocol.PLEX_WEB -> synchronized(playbackLock) {
                if (attempt != playbackId) return
                if (!PlexWeb.accepts(stream)) {
                    failover("Invalid Plex player address")
                    return
                }
                stopOthers()
                engine.unload()
                // Keep the official player entirely out of mpv/Media3 and the native progress ticker.
                mutable.update { it.copy(embedded = true, failover = null, audioTracks = emptyList(), subtitles = emptyList()) }
                return
            }
            StreamProtocol.YOUTUBE -> synchronized(playbackLock) {
                if (attempt != playbackId) return
                val id = stream.url.substringAfter("v=").substringBefore('&')
                if (video == null) onYouTube(id, startMs)
                else {
                    if (!id.matches(Regex("[A-Za-z0-9_-]{11}"))) {
                        failover("This video address is invalid. Try another source.")
                        return
                    }
                    video.openVideo(id, startMs, current.muted)
                }
                startTicker()
                return
            }
            else -> {
                stopOthers()
                load(stream, stream.url, startMs, current, target)
            }
        }
        startTicker()
    }

    private fun load(stream: Stream, url: String, startMs: Long, current: WatchPlayerState, target: PlayTarget) {
        val live = stream.isLive || target is PlayTarget.Live
        loadedUrl = url
        syncJob?.cancel()
        mutable.update { it.copy(subtitleSync = com.cosmotune.watch.SubtitleSyncState.Idle) }
        engine.load(PlaybackRequest(
            videoId = target.key.value,
            input = MediaInput.Url(url, kindOf(stream.protocol), mimeOf(stream)),
            // A ZIP is unpacked when it is chosen (selectSubtitle); handed to the player as it is, it would fail to load.
            subtitles = stream.subtitles.filter { it.url != null && !SubtitleZip.looksZipped(it.format, it.url) }.map { SubtitleTrack(it.url!!, mimeOfSubtitle(it), it.language, it.label, false) },
            headers = stream.headers,
            startMs = if (live) 0 else startMs,
            live = live,
            title = current.summary?.name ?: (target as? PlayTarget.Live)?.channel?.name ?: "",
            channel = current.subtitleLine,
            thumbnailUrl = current.summary?.posterUrl ?: (target as? PlayTarget.Live)?.channel?.logoUrl,
        ))
        engine.setMuted(state.value.muted)
        engine.setAudioMix(soundMix)
        engine.setSoftwareDecoding(softwareDecoding)
        synchronized(playbackLock) {
            requestedAudio = stream.requestedAudioLanguage ?: repository.preferences.value.sources.audio
            applyRequestedAudio()
        }
        engine.play()
    }

    @Volatile private var soundMix = com.cosmotune.video.player.AudioMix.NORMAL

    @Volatile private var softwareDecoding = false

    override fun setSoftwareDecoding(on: Boolean) {
        if (softwareDecoding == on) return
        softwareDecoding = on
        engine.setSoftwareDecoding(on)
        // The decoder is chosen when a copy opens: open this one again where it is.
        val s = state.value
        if (s.stream != null && !remotePlayback && s.status in setOf(WatchPlayerStatus.PLAYING, WatchPlayerStatus.PAUSED, WatchPlayerStatus.BUFFERING)) switchStream(s.stream)
    }

    override fun setSoundMix(mix: com.cosmotune.video.player.AudioMix) {
        soundMix = mix
        engine.setAudioMix(mix)
    }

    private fun startTicker() {
        val attempt = playbackId
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                synchronized(playbackLock) {
                    if (attempt != playbackId) return@launch
                    tick()
                }
                delay(tickMs)
            }
        }
    }

    private fun tick() {
        if (remotePlayback) return
        // A just-opened copy must never inherit a previous copy's error or ended state.
        val snap = video?.currentSnapshot() ?: engine.snapshot.value
        val s = state.value
        val status = when (snap.status) {
            PlayerStatus.IDLE -> if (s.stream != null) WatchPlayerStatus.LOADING else WatchPlayerStatus.IDLE
            PlayerStatus.LOADING -> WatchPlayerStatus.LOADING
            PlayerStatus.BUFFERING -> WatchPlayerStatus.BUFFERING
            PlayerStatus.READY -> if (snap.playing) WatchPlayerStatus.PLAYING else WatchPlayerStatus.PAUSED
            PlayerStatus.ENDED -> WatchPlayerStatus.ENDED
            PlayerStatus.ERROR -> WatchPlayerStatus.ERROR
        }
        // A torrent that stalls (it has been buffering a long while, or its engine gave up) is picked up again once where it stopped,
        // with its peers looked for afresh, before another copy is tried.
        val torrent = s.stream?.takeIf { it.isTorrent }
        val live = s.target as? PlayTarget.Live
        val embedded = video?.embedded == true
        // The iframe times its own initial load, starting only once the picture is visible.
        val buffering = if (live != null) status == WatchPlayerStatus.BUFFERING || (!embedded && status == WatchPlayerStatus.LOADING)
            else status == WatchPlayerStatus.BUFFERING && s.stream?.protocol != StreamProtocol.YOUTUBE
        if (!liveStarted && live != null && status == WatchPlayerStatus.PLAYING && s.stream != null) {
            liveStarted = true
            repository.livePlayback(live.channel, s.stream, working = true)
        }
        if (buffering) {
            if (stallSince == 0L || snap.bufferedMs > stallBufferedMs) stallSince = now()
            stallBufferedMs = snap.bufferedMs
        } else {
            stallSince = 0L
            stallBufferedMs = 0L
        }
        val stalled = torrent != null && (status == WatchPlayerStatus.ERROR || (stallSince > 0 && now() - stallSince >= torrentStallMs))
        if (stalled && resumedTorrent != torrent!!.url to torrent.torrentFileIndex) {
            resumedTorrent = torrent.url to torrent.torrentFileIndex
            stallSince = 0L
            val at = engine.positionMs().coerceAtLeast(0)
            mutable.update { it.copy(failover = "The torrent stalled; picking it up again where it stopped") }
            play(torrent, at)
            return
        }
        if (status == WatchPlayerStatus.ERROR) {
            val error = if (s.stream?.isTorrent == true) "The torrent engine could not play this copy. Try another copy with available peers."
                else when (snap.error?.kind) {
                    PlayerErrorKind.UNSUPPORTED -> "This player does not support this stream format. Try another source."
                    PlayerErrorKind.DECODER -> "The player could not decode this copy. Try another source."
                    PlayerErrorKind.NETWORK -> "The connection to this stream failed. Retry or try another source."
                    PlayerErrorKind.SOURCE_EXPIRED -> "This stream link may have expired. Retry or try another source."
                    else -> "The player could not start this copy. Retry or try another source."
                }
            failover(error)
            return
        }
        val timeout = if (live != null) liveStallMs else torrentStallMs
        if (buffering && stallSince > 0 && now() - stallSince >= timeout) {
            failover("This stream stopped buffering. Retry or try another source.")
            return
        }
        if (status == WatchPlayerStatus.ENDED && s.isLive) {
            failover("The live stream ended. Retry to reconnect.")
            return
        }
        val duration = if (status == WatchPlayerStatus.ENDED && s.durationMs > 0) s.durationMs
            else if (snap.durationMs > 0) snap.durationMs else s.durationMs
        val position = engine.positionMs()
        if (status == WatchPlayerStatus.PLAYING || status == WatchPlayerStatus.PAUSED) confirmedMs = position.coerceAtLeast(0)
        if (status == WatchPlayerStatus.ENDED && duration > 0) {
            // Some decoders reset the clock or report the nominal duration on a broken connection.
            val finalPosition = if (position in 1 until duration || confirmedMs == 0L) position else confirmedMs
            if (!com.cosmotune.watch.model.atCredits(finalPosition, duration)) {
                interruptedMs = finalPosition.coerceAtLeast(0)
                mutable.update { it.copy(durationMs = duration, nextEpisodeInMs = null) }
                saveNow(stopping = true)
                failover("Playback ended early. Retry from your last position or choose another source.")
                return
            }
        }
        val skipKey = "${s.target?.key}:${s.stream?.url}:$duration"
        val skipTarget = s.target
        if (!s.isLive && skipTarget != null && skipTarget !is PlayTarget.Live && duration > 0 && skipLookupKey != skipKey) {
            skipLookupKey = skipKey
            val stream = s.stream
            scope.launch {
                val extras = runCatching { repository.playbackExtras(skipTarget, stream, duration) }.getOrDefault(com.cosmotune.watch.model.PlaybackExtras())
                mutable.update { if (it.target?.key == skipTarget.key && it.stream?.url == stream?.url) it.copy(skipIntervals = extras.skips, chapters = extras.chapters, previews = extras.previews) else it }
                if (extras.previews == null && stream != null) localPreviews(stream, duration)
            }
        }
        val remaining = duration - position
        val next = s.nextEpisode
        if (next != null && !s.isLive && duration > 0 && remaining in 0..PRELOAD_MS && preloadJob == null) preload(s, next)
        if (status == WatchPlayerStatus.PAUSED) inARow = 1
        val asking = inARow >= stillWatchingAfter
        val countdown = if (next != null && !asking && !countdownCancelled && !s.isLive && duration > 0 && remaining in 0..countdownMs) remaining else null
        val note = if (s.isLive) null else com.cosmotune.watch.WatchRoom.lengthNote(roomDurationMs, snap.durationMs.takeIf { it > 0 })
        mutable.update { it.copy(status = status, embedded = embedded, durationMs = duration, nextEpisodeInMs = countdown, lengthNote = note,
            failover = if (status == WatchPlayerStatus.PLAYING) null else it.failover) }
        if (!s.isLive && (status == WatchPlayerStatus.PLAYING) && now() - lastSavedAt >= saveEveryMs) saveNow()
        if (status == WatchPlayerStatus.PAUSED && (s.status != WatchPlayerStatus.PAUSED || now() - lastSavedAt >= saveEveryMs)) saveNow()
        if (status == WatchPlayerStatus.ENDED) {
            saveNow(ended = true)
            when {
                next == null || countdownCancelled || autoNextDone -> ticker?.cancel()
                asking -> { autoNextDone = true; mutable.update { it.copy(stillWatching = true) }; ticker?.cancel() }
                else -> { autoNextDone = true; inARow++; advance() }
            }
        }
    }

    /** The next copy not tried yet, or the error. */
    private fun failover(reason: String) = synchronized(playbackLock) {
        val s = state.value
        if (playbackLease?.buffered == true && s.stream != null) {
            mutable.update { it.copy(failover = "Reconnecting to the live stream") }
            play(s.stream, 0, directLive = true)
            return@synchronized
        }
        if (s.target is PlayTarget.Live && s.stream != null && s.status != WatchPlayerStatus.ERROR)
            repository.livePlayback(s.target.channel, s.stream, working = false)
        val next = s.streams.firstOrNull { it.isPlayable && (it.url to it.torrentFileIndex) !in tried }
        if (next == null) {
            ticker?.cancel()
            releasePlayback()
            mutable.update { it.copy(status = WatchPlayerStatus.ERROR, embedded = false, error = reason, failover = null) }
            return@synchronized
        }
        mutable.update { it.copy(failover = "That source failed, trying ${next.source.pluginName}") }
        play(next, if (s.isLive) 0 else positionMs().coerceAtLeast(0))
    }

    private fun WatchPlayerState.withSources(answer: SourcesState): WatchPlayerState {
        // The playing copy may have been supplied by a room, or the provider may have issued a fresh address.
        val active = stream
        val copies = if (active != null && answer.streams.none { it.url == active.url && it.torrentFileIndex == active.torrentFileIndex })
            listOf(active) + answer.streams else answer.streams
        return copy(streams = copies, sources = answer)
    }

    override fun retrySources(ids: Set<String>) {
        val target = state.value.target ?: return
        val previous = state.value.sources?.takeIf { it.done } ?: return
        if (sourceRetry?.isActive == true) return
        val revision = repository.sessionRevision.value
        sourceRetry = scope.launch {
            fun publish(answer: SourcesState) {
                mutable.update {
                    if (isActive && it.target == target && repository.sessionRevision.value == revision) it.withSources(answer) else it
                }
            }
            try {
                repository.retrySources(previous, ids).collect { publish(it) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                publish(previous.copy(errors = previous.errors + ids.ifEmpty { setOf("lookup") }.associateWith { "Unavailable" }))
            }
        }
    }

    override fun plexPlayback(stream: Stream, status: WatchPlayerStatus) {
        if (!PlexWeb.accepts(stream)) return
        mutable.update { current ->
            if (!current.embedded || current.stream !== stream) current else current.copy(status = status,
                error = if (status == WatchPlayerStatus.ERROR) "Plex could not start this video." else null)
        }
    }

    override fun positionMs(): Long = interruptedMs ?: openingPositionMs ?: engine.positionMs()

    override fun seekTo(ms: Long) = synchronized(playbackLock) {
        // The decoder was unloaded while the helper finds peers. Keep only the last
        // position requested for this opening, without reopening the source.
        if (openingPositionMs != null) openingPositionMs = ms.coerceAtLeast(0L) else engine.seekTo(ms)
    }

    override fun switchStream(stream: Stream) {
        val current = state.value
        if (stream.requestedAudioLanguage != null && current.status != WatchPlayerStatus.ERROR &&
            current.stream?.url == stream.url && current.stream?.torrentFileIndex == stream.torrentFileIndex) {
            synchronized(playbackLock) {
                requestedAudio = stream.requestedAudioLanguage
                applyRequestedAudio()
            }
            return
        }
        val position = if (state.value.isLive) 0 else positionMs()
        saveNow()
        tried.remove(stream.url to stream.torrentFileIndex)
        play(stream, position)
    }

    override fun selectAudio(trackId: String) = synchronized(playbackLock) {
        requestedAudio = null
        engine.selectAudioTrack(trackId)
    }

    override fun toggleMute() {
        val muted = !state.value.muted
        engine.setMuted(muted)
        mutable.update { it.copy(muted = muted) }
    }

    override fun selectSubtitle(id: String?) {
        serverSubtitleApplied = true
        mutable.update { it.copy(selectedSubtitleId = id) }
        if (id == null) { engine.selectTextTrack(null); return }
        val sub = state.value.subtitles.firstOrNull { it.id == id } ?: return
        when {
            sub.trackId != null -> engine.selectTextTrack(sub.trackId)
            sub.url != null && SubtitleZip.looksZipped(sub.format, sub.url) -> if (added.add(sub.url)) scope.launch {
                // A failed download or unpack can be chosen again.
                val (format, bytes) = runCatching { SubtitleZip.subtitleIn(readSubtitleBytes(sub.url)) }.getOrNull()
                    ?: run { added.remove(sub.url); return@launch }
                val file = runCatching {
                    java.io.File.createTempFile("cosmotune-sub-", ".$format").apply { deleteOnExit(); writeBytes(bytes) }
                }.getOrNull() ?: run { added.remove(sub.url); return@launch }
                synchronized(unpacked) { unpacked += file }
                engine.addSubtitle(file.toURI().toString(), sub.language, sub.label, mimeOfSubtitle(sub.copy(format = format)))
            } else engine.tracks.value.firstOrNull { it.type == TrackType.TEXT && it.external && it.label == sub.label }?.let { engine.selectTextTrack(it.id) }
            sub.url != null -> if (added.add(sub.url)) engine.addSubtitle(sub.url, sub.language, sub.label, mimeOfSubtitle(sub))
                else engine.tracks.value.firstOrNull { it.type == TrackType.TEXT && it.external && it.label == sub.label }?.let { engine.selectTextTrack(it.id) }
        }
    }

    override fun searchSubtitles(languages: List<String>) {
        val s = state.value
        val target = s.target ?: return
        scope.launch {
            val found = runCatching { repository.subtitles(target, s.stream, languages) }.getOrDefault(emptyList())
            external = (external + found).distinctBy { it.url ?: it.id }
            mutable.update { it.copy(subtitles = subtitlesOf(engine.tracks.value)) }
        }
    }

    override fun setSubtitleDelay(ms: Long) {
        mutable.update { it.copy(subtitleDelayMs = ms) }
        engine.setSubtitleDelay(ms)
    }

    @Volatile private var loadedUrl: String? = null
    private var stallSince = 0L
    private var stallBufferedMs = 0L
    /** The torrent already picked up again after a stall in this opening (once each). */
    private var resumedTorrent: Pair<String, Int?>? = null

    /** Draws (once per file) and shows seek thumbnails for [stream] when it is a file on this device. */
    private suspend fun localPreviews(stream: Stream, duration: Long) {
        val grabber = frames ?: return
        val dir = previewDir ?: return
        val path = com.cosmotune.watch.LocalPreviews.pathOf(stream.url) ?: return
        val file = java.io.File(path)
        if (!file.isFile) return
        val plan = com.cosmotune.watch.LocalPreviews.plan(duration) ?: return
        val name = "${(path + ":" + file.length() + ":" + file.lastModified()).hashCode().toUInt().toString(16)}.jpg"
        val out = java.io.File(dir, name)
        if (!out.isFile || out.length() == 0L) {
            dir.mkdirs()
            val part = java.io.File(dir, "$name.part")
            val made = runCatching {
                grabber.sheet(path, com.cosmotune.watch.LocalPreviews.times(plan), plan.columns, plan.frameWidth, plan.frameHeight, part.path)
            }.getOrDefault(false)
            if (!made || !part.renameTo(out)) { part.delete(); return }
        }
        val previews = plan.copy(sheets = listOf(out.toURI().toString()))
        mutable.update { if (it.stream?.url == stream.url && it.previews == null) it.copy(previews = previews) else it }
    }
    private var syncJob: Job? = null

    private fun selectedSubtitleFile(): Subtitle? = state.value.let { s -> s.subtitles.firstOrNull { it.id == s.selectedSubtitleId }?.takeIf { it.url != null } }

    override fun canAutoSync(): Boolean {
        val s = state.value
        return speech != null && !s.isLive && !remotePlayback && loadedUrl != null && selectedSubtitleFile() != null
    }

    override fun autoSyncSubtitles() {
        val sampler = speech ?: return
        val sub = selectedSubtitleFile() ?: return
        val url = loadedUrl ?: return
        val headers = state.value.stream?.headers.orEmpty()
        syncJob?.cancel()
        mutable.update { it.copy(subtitleSync = com.cosmotune.watch.SubtitleSyncState.Listening) }
        syncJob = scope.launch {
            val result = runCatching {
                val cues = com.cosmotune.watch.SubtitleSync.cueTimes(subtitleText(sub.url!!))
                if (cues.isEmpty()) return@runCatching com.cosmotune.watch.SubtitleSyncState.Failed("This subtitle file has no times to move")
                val duration = state.value.durationMs
                val listen = com.cosmotune.watch.SubtitleSync.LISTEN_MS
                val from = engine.positionMs().let { if (duration > 0) it.coerceAtMost(duration - listen) else it }.coerceAtLeast(0)
                val clip = sampler.sample(url, headers, from, listen)
                    ?: return@runCatching com.cosmotune.watch.SubtitleSyncState.Failed("Couldn't hear this copy's sound")
                val voices = com.cosmotune.watch.SubtitleSync.speech(clip)
                    ?: return@runCatching com.cosmotune.watch.SubtitleSyncState.Failed("No clear voices here; try where people talk")
                val delay = com.cosmotune.watch.SubtitleSync.align(voices, clip.startMs, cues)
                    ?: return@runCatching com.cosmotune.watch.SubtitleSyncState.Failed("Couldn't match the lines to the voices here")
                com.cosmotune.watch.SubtitleSyncState.Synced(delay)
            }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else com.cosmotune.watch.SubtitleSyncState.Failed("Couldn't hear this copy's sound") }
            if (state.value.selectedSubtitleId != sub.id) return@launch
            if (result is com.cosmotune.watch.SubtitleSyncState.Synced) setSubtitleDelay(result.delayMs)
            mutable.update { it.copy(subtitleSync = result) }
        }
    }

    /** The viewer chose the next episode (or said they are still watching): the count of untouched episodes starts again. */
    override fun playNextEpisode() {
        inARow = 1
        advance()
    }

    private fun advance() {
        advancing = true
        try { advanceNow() } finally { advancing = false }
    }

    private fun advanceNow() {
        val s = state.value
        queued?.let { (target, stream) ->
            saveNow(ended = true)
            val summary = s.summary?.copy(key = target.key, name = (target as? PlayTarget.Item)?.name ?: target.key.value)
            open(target, summary, stream = stream, startMs = 0)
            return
        }
        val next = s.nextEpisode ?: return
        val current = s.target as? PlayTarget.EpisodeOf ?: return
        saveNow(ended = true)
        val target = nextTarget(current, next)
        // The same release family plays the next episode (Stremio's binge group, the same plugin).
        val hint = hintAfter(s)
        // The copy found while this one was ending starts at once; the full list still fills in behind it.
        val ready = preloaded?.takeIf { it.first == target.key }?.second
        preloaded = null
        open(target, s.summary, stream = ready, hint = hint)
    }

    private fun nextTarget(current: PlayTarget.EpisodeOf, next: com.cosmotune.watch.model.Episode) =
        current.copy(key = next.key, season = next.season, episode = next.number, episodeIds = next.ids, episodeName = next.name,
            absoluteEpisode = null, providerRefs = next.routesWith(current.providerRefs.map { it.copy(videoId = null) }))

    private fun hintAfter(s: WatchPlayerState) = s.stream?.let { StreamHint(pluginId = it.source.pluginId, bingeGroup = it.bingeGroup) }

    /** The next episode's best copy, looked up in the last [PRELOAD_MS] so it starts without the wait for sources. */
    @Volatile private var preloaded: Pair<com.cosmotune.watch.model.WatchKey, Stream>? = null
    private var preloadJob: Job? = null

    private fun preload(s: WatchPlayerState, next: com.cosmotune.watch.model.Episode) {
        val current = s.target as? PlayTarget.EpisodeOf ?: return
        val target = nextTarget(current, next)
        val hint = hintAfter(s)
        preloadJob = scope.launch {
            val best = runCatching { repository.sourcesNow(target, hint).best }.getOrNull()
            // Torrents are left to start when chosen: looking one up starts its engine.
            if (isActive && state.value.nextEpisode?.key == target.key && best != null && best.isPlayable && !best.isTorrent) preloaded = target.key to best
        }
    }

    override fun cancelNextEpisode() {
        countdownCancelled = true
        mutable.update { it.copy(nextEpisodeInMs = null, stillWatching = false) }
    }

    override fun stop() {
        saveNow(stopping = true)
        preloadJob?.cancel(); preloadJob = null; preloaded = null
        job?.cancel(); sourceRetry?.cancel(); ticker?.cancel(); releasePlayback()
        val restoreNativeMute = state.value.muted && video?.selectedVideo != true
        engine.unload()
        if (restoreNativeMute) engine.setMuted(false)
        mutable.value = WatchPlayerState()
    }

    private fun releasePlayback(): Long = synchronized(playbackLock) {
        openingPositionMs = null
        requestedAudio = null
        playbackResolve?.cancel()
        playbackResolve = null
        playbackLease?.close()
        playbackLease = null
        ++playbackId
    }

    /** Saves where this is (films and episodes; never a channel), with the release played so it reopens the same copy. */
    private fun saveNow(ended: Boolean = false, stopping: Boolean = false) {
        if (remotePlayback) return
        val s = state.value
        val target = s.target ?: return
        val stream = s.stream ?: return
        if (target is PlayTarget.Live || s.isLive || stream.protocol == StreamProtocol.PLEX_WEB) return
        val duration = if (s.durationMs > 0) s.durationMs else engine.snapshot.value.durationMs
        if (duration <= 0) return
        val position = if (ended || s.status == WatchPlayerStatus.ENDED) duration else positionMs().coerceIn(0, duration)
        if (position < 5_000 && !ended) return
        lastSavedAt = now()
        val episode = target as? PlayTarget.EpisodeOf
        val progress = WatchProgress(target.key, position, duration, now(), s.summary, episode?.episodeName, stream.hint().copy(durationMs = duration),
            videoRefs = episode?.providerRefs.orEmpty().filter { it.videoId != null })
        val action = if (ended || stopping) "stop" else if (engine.snapshot.value.playing) "start" else "pause"
        if (action == "stop" && stream.serverItemId != null && stoppedReportedFor != stream.url) {
            // Moving to the next episode, closing the player or reaching the end: the server learns where this copy stopped.
            stoppedReportedFor = stream.url
            scope.launch { runCatching { repository.playbackStopped(stream, position) } }
        }
        val checkpoint = "${target.key}:$action:${position / 1000}"
        val shouldFlush = action != "start" && checkpoint != lastCheckpoint
        if (shouldFlush) lastCheckpoint = checkpoint
        scope.launch {
            runCatching { repository.saveProgress(progress) }
            if (shouldFlush) com.cosmotune.watch.WatchSyncSignals.checkpoint()
            runCatching { repository.tracking?.report(progress, action) }
        }
    }

    private fun audioOf(tracks: List<EngineTrack>) = tracks.filter { it.type == TrackType.AUDIO }.map {
        AudioTrack(it.id, it.language, it.label, it.codec, it.channels, it.selected)
    }

    /** Embedded and side-loaded tracks from the engine, then the fetched ones not loaded yet. */
    private fun subtitlesOf(tracks: List<EngineTrack>): List<Subtitle> {
        val engineSubs = tracks.filter { it.type == TrackType.TEXT }.map {
            Subtitle("engine:${it.id}", null, it.language ?: "und", it.label, it.codec, if (it.external) SubtitleOrigin.STREAM else SubtitleOrigin.EMBEDDED, trackId = it.id)
        }
        val streamSubs = state.value.stream?.subtitles.orEmpty()
        val loadedLabels = engineSubs.map { it.label }.toSet()
        return engineSubs + (streamSubs + external).filter { it.url != null && it.label !in loadedLabels }.distinctBy { it.url }
    }

    private fun subtitleLine(target: PlayTarget): String? = when (target) {
        is PlayTarget.EpisodeOf -> listOfNotNull("S${target.season} E${target.episode}", target.episodeName).joinToString(", ")
        is PlayTarget.Live -> "Live"
        else -> null
    }

    companion object {
        /** How long before the end the next episode's copy is looked up. */
        const val PRELOAD_MS = 120_000L
        fun kindOf(protocol: StreamProtocol) = when (protocol) {
            StreamProtocol.HLS -> UrlKind.HLS
            StreamProtocol.DASH -> UrlKind.DASH
            StreamProtocol.PROGRESSIVE, StreamProtocol.LOCAL_FILE -> UrlKind.PROGRESSIVE
            else -> UrlKind.AUTO
        }

        fun mimeOf(stream: Stream): String? = when (stream.container) {
            com.cosmotune.watch.model.Container.MP4 -> "video/mp4"
            com.cosmotune.watch.model.Container.MKV -> "video/x-matroska"
            com.cosmotune.watch.model.Container.WEBM -> "video/webm"
            com.cosmotune.watch.model.Container.TS -> "video/mp2t"
            else -> null
        }.takeIf { stream.protocol == StreamProtocol.PROGRESSIVE || stream.protocol == StreamProtocol.LOCAL_FILE }

        fun mimeOfSubtitle(sub: Subtitle): String = when ((sub.format ?: sub.url?.substringBefore('?')?.substringAfterLast('.'))?.lowercase()) {
            "srt" -> "application/x-subrip"
            "ass", "ssa" -> "text/x-ssa"
            "ttml", "dfxp" -> "application/ttml+xml"
            else -> "text/vtt"
        }
    }
}

/**
 * Watch drives one engine for its controls, progress, failover and room synchronisation. During a Video
 * handoff the native engine can be idle while the iframe plays. Follow only the video that Watch opened.
 */
private class WatchVideoEngine(
    private val native: VideoPlayerEngine,
    private val playback: VideoPlayback,
    scope: CoroutineScope,
) : VideoPlayerEngine by native {
    private data class Selection(val id: String, val single: Boolean, val previousMute: Boolean)
    private val selected = MutableStateFlow<Selection?>(null)
    val selectedVideo: Boolean get() = selected.value != null
    val embedded: Boolean get() {
        val selection = selected.value ?: return false
        val state = playback.state.value
        return state.belongsTo(selection) && state.embedded?.videoId == selection.id
    }

    fun openVideo(id: String, startMs: Long, muted: Boolean) {
        if (native.snapshot.value.status != PlayerStatus.IDLE) native.unload()
        val previousMute = playback.state.value.muted
        playback.playSingle(id, startMs)
        selected.value = Selection(id, playback.state.value.singleVideoId == id, previousMute)
        if (previousMute != muted) playback.setMuted(muted)
    }

    fun leaveVideo() {
        val selection = selected.value ?: return
        selected.value = null
        if (!playback.state.value.belongsTo(selection)) return
        playback.stop()
        if (playback.state.value.muted != selection.previousMute) playback.setMuted(selection.previousMute)
    }

    // Single-item requests retain their identity even while metadata is loading. Other VideoPlayback
    // implementations can use the default playSingle(), which publishes only the item.
    private fun PlaybackUiState.belongsTo(selection: Selection) =
        (if (selection.single) singleVideoId else item?.id ?: failedVideoId) == selection.id

    override val snapshot = combine(selected, playback.state, native.snapshot, ::snapshotOf)
        .stateIn(scope, SharingStarted.Eagerly, native.snapshot.value)

    fun currentSnapshot() = snapshotOf(selected.value, playback.state.value, native.snapshot.value)

    private fun snapshotOf(selection: Selection?, state: PlaybackUiState, raw: PlayerSnapshot): PlayerSnapshot {
        if (selection == null) return raw
        if (!state.belongsTo(selection)) return PlayerSnapshot.Idle
        return (if (state.embedded == null) raw else PlayerSnapshot.Idle).copy(
            status = state.status, playing = state.playing, durationMs = state.durationMs, bufferedMs = state.bufferedMs,
            speed = state.speed, muted = state.muted, audioOnly = state.audioOnly,
            error = raw.error.takeIf { state.status == PlayerStatus.ERROR },
        )
    }

    private inline fun route(local: () -> Unit, video: (PlaybackUiState) -> Unit) {
        val selection = selected.value ?: return local()
        val state = playback.state.value
        if (state.belongsTo(selection)) video(state)
    }

    override fun positionMs(): Long {
        val selection = selected.value ?: return native.positionMs()
        val state = playback.state.value
        if (!state.belongsTo(selection)) return 0L
        return state.failedPositionMs ?: if (state.status == PlayerStatus.ENDED) state.durationMs else playback.positionMs()
    }

    override fun play() = route(native::play) { if (!it.playing) playback.togglePlayPause() }
    override fun pause() = route(native::pause) { if (it.playing) playback.togglePlayPause() }
    override fun seekTo(ms: Long) = route({ native.seekTo(ms) }) { playback.seekTo(ms) }
    override fun setSpeed(speed: Float) = route({ native.setSpeed(speed) }) { playback.setSpeed(speed) }
    override fun setMuted(muted: Boolean) = route({ native.setMuted(muted) }) { playback.setMuted(muted) }
    override fun unload() = if (selected.value == null) native.unload() else leaveVideo()
}


/** A subtitle file's text (web address or file on this device), gzip and ZIP opened, at most 8 MB. */
internal suspend fun readSubtitleText(url: String): String {
    val bytes = readSubtitleBytes(url)
    return String(SubtitleZip.subtitleIn(bytes)?.second ?: bytes, Charsets.UTF_8)
}

/** A subtitle file's bytes (web address or file on this device), gzip opened, at most 8 MB. */
internal suspend fun readSubtitleBytes(url: String): ByteArray = kotlinx.coroutines.withContext(Dispatchers.IO) {
    val connection = java.net.URI(url).toURL().openConnection().apply { connectTimeout = 15_000; readTimeout = 20_000; setRequestProperty("User-Agent", "Cosmotune") }
    val bytes = connection.getInputStream().use { input -> input.readNBytes(8 * 1024 * 1024) }
    if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) java.util.zip.GZIPInputStream(bytes.inputStream()).use { it.readNBytes(16 * 1024 * 1024) } else bytes
}
