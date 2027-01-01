package com.cosmotune.video.player.controller

import com.cosmotune.video.library.VideoLibrary
import com.cosmotune.video.local.LocalVideo
import com.cosmotune.video.model.AudioStream
import com.cosmotune.video.model.AudioTrackKind
import com.cosmotune.video.model.Description
import com.cosmotune.video.model.ListItem
import com.cosmotune.video.model.StreamKind
import com.cosmotune.video.model.StreamSet
import com.cosmotune.video.model.SubtitleTrack
import com.cosmotune.video.model.VideoDetails
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.player.LiveWindow
import com.cosmotune.video.player.EmbeddedPlayback
import com.cosmotune.video.player.EmbeddedPlayback.Command
import com.cosmotune.video.player.LocalBundle
import com.cosmotune.video.player.MediaInput
import com.cosmotune.video.player.PlaybackRequest
import com.cosmotune.video.player.PlaybackUiState
import com.cosmotune.video.player.PlayerErrorKind
import com.cosmotune.video.player.PlayerSnapshot
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.QualityOption
import com.cosmotune.video.player.RelatedState
import com.cosmotune.video.player.SegmentDecider
import com.cosmotune.video.player.SegmentDecision
import com.cosmotune.video.player.Selection
import com.cosmotune.video.player.StartupTrace
import com.cosmotune.video.player.StreamChooser
import com.cosmotune.video.player.VideoPlayback
import com.cosmotune.video.player.VideoPlayerEngine
import com.cosmotune.video.player.VideoUiError
import com.cosmotune.media.segments.SegmentCategory
import com.cosmotune.media.segments.SegmentMath
import com.cosmotune.media.segments.SegmentProvider
import com.cosmotune.media.segments.SkipSegment
import com.cosmotune.video.settings.SegmentBehaviour
import com.cosmotune.video.settings.VideoSettings
import com.cosmotune.video.settings.VideoSettingsRepository
import com.cosmotune.video.source.VideoSource
import com.cosmotune.video.source.VideoSourceError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.jvm.Synchronized

/**
 * The player controller (plan task Y-10; spec 6.1): what the watch page, the chrome, the mini capsule and the Shorts pager
 * drive. It opens a video (details cached for 10 minutes, the stream choice, the resume position, the request to [engine]),
 * refreshes the streams when the engine reports an expired address (at most twice in five minutes, then "This video stopped
 * loading"; a start that never got ready asks for another set up to [STARTUP_ROUTES] times first), writes history every 10 s
 * of playing and on pause, stop and leaving, keeps the queue and autoplay, applies the SponsorBlock policy at a 250 ms tick, goes audio-only or pauses when the UI leaves, plays Shorts (loop, no resume, no
 * autoplay, the mute kept) and plays downloaded files without a source call. It is pure coroutines: no platform class, no
 * network of its own; [source], [engine], [library], [settings], [segments], [chooser] and [decider] are interfaces.
 *
 * State. [state] is rebuilt from the engine's snapshot flow and the controller's own choices on events only (a snapshot, a
 * call, a finished fetch); the playhead is never in it, [positionMs] reads the engine. `queue` in the state is what plays
 * after the current video; the played ones are kept inside for Previous.
 *
 * What screens must know of the state. `queue` is the items after the current video (not the whole list); Previous works from
 * a trail kept inside. When a video ends and nothing is next (no loop, no queue, no autoplay pick) the state stays `ENDED` so
 * a page can offer "Replay", and the engine is unloaded (`VideoPlayerEngine.unload`); play on an ENDED video, or a seek in
 * it, loads it again. `stop()` pauses, unloads and returns to Idle. A Short that was paused because the UI left stays paused
 * until the pager plays it again. A downloaded video (`playLocal`) makes no source call: its `details` is a stand-in with the
 * bundle's chapters and subtitles, its `segments` are the bundle's.
 *
 * Live (spec 5.13; plan task Y-28). A live stream plays its HLS address as it is (Auto, no ladder, no audio track choice), always
 * from the live edge (no resume, no explicit start), with no history and no SponsorBlock; its `durationMs` is the end of the
 * engine's seekable window, and seeks stay inside the window, never past the live edge ([LiveWindow]). Previous never seeks a
 * live stream back to its window's start. When a live stream ends it is loaded again once, if fresh details still call it live (a
 * dropped stream); a second end within [LIVE_RELOAD_WINDOW_MS] is the end. An upcoming video never reaches the engine: the state
 * is `UNAVAILABLE` with the premiere as its item, whose `uploadedAtMs` is the start time; a premiere known to be ahead is not even
 * asked for, and the source refusing one (it does for a stream that has not started) shows the premiere we knew of.
 *
 * Threads. The calls come from the UI thread and the coroutines run on [scope] (any dispatcher): every entry point takes the
 * controller's own lock, and a suspending fetch never holds it. The lock is held across calls into [engine], [library] and
 * [settings], so an engine must not block on the thread of a caller of the controller from inside a method (the engines
 * post to their own thread, spec 6.2, 6.3).
 *
 * Time. [clock] is milliseconds since the epoch (stream addresses carry an expiry in epoch time); it also times the details
 * cache, the refresh budget, history and the frame-drop window, so virtual time drives all of them in tests.
 */
class VideoPlayerController(
    private val source: VideoSource,
    override val engine: VideoPlayerEngine,
    private val library: VideoLibrary,
    private val settings: VideoSettingsRepository,
    private val segments: SegmentProvider,
    private val chooser: StreamChooser,
    private val decider: SegmentDecider,
    private val metered: () -> Boolean,
    private val scope: CoroutineScope,
    private val embeddedEnabled: Boolean = false,
    private val clock: () -> Long,
) : VideoPlayback {

    /**
     * Details with the moment they were fetched, for the 10 minute cache. [ahead] marks details resolved ahead of a click (a card under
     * the pointer, the next video in Up next): they are kept only [PRE_RESOLVE_TTL_MS] unless that video is played.
     */
    private class Cached(val details: VideoDetails, val atMs: Long, val ahead: Boolean = false)

    /** Everything about the video being played; replaced as a whole by every new `play`. Guarded by the controller's lock. */
    private class Load(
        val videoId: String,
        val short: Boolean,
        val local: LocalBundle?,
        var speed: Float,
        var loop: Boolean,
        val budget: RefreshBudget,
        /**
         * What a start that never got going may ask the source for: another set, from another route, each time ([STARTUP_ROUTES]);
         * apart from [budget], which is for addresses that expire while a video plays.
         */
        val startBudget: RefreshBudget,
    ) {
        /** Whether the engine got this video ready once: a failure after that is an expiry, before it a route that does not play. */
        var started = false
        var triedCombined = false
        var resumeEdited = false
        var requestedStartMs: Long? = null

        /** What the UI can show before the details arrive: a queue item, a cached item, or the downloaded item. */
        var knownItem: VideoItem? = null
        var item: VideoItem? = null
        var details: VideoDetails? = null
        var streams: StreamSet? = null
        var selection: Selection? = null
        var live = false
        var triedReplayPlaylist = false

        /** The rung the user picked, or null for Auto. */
        var manual: QualityOption? = null

        /** Auto's ceiling after it stepped down for dropped frames. */
        var autoCap: QualityOption? = null
        /** The share of frames dropped when Auto last stepped down, and how many steps in a row did not lower it. */
        var stepShare: Double? = null
        var stepsInVain = 0
        var audioTrackId: String? = null
        var audioTracks: List<AudioStream> = emptyList()
        var subtitleLanguage: String? = null
        var segments: List<SkipSegment> = emptyList()
        var pendingSkip: SkipSegment? = null
        var lastSkip: SkipSegment? = null
        var mutedSegment: SkipSegment? = null

        /** SponsorBlock UUIDs already skipped or undone in this load, and the ones the user seeked into (spec 7.1). */
        val handled = HashSet<String>()
        val seekedInto = HashSet<String>()

        var error: VideoUiError? = null
        var embedded: EmbeddedPlayback? = null
        /** A failed frame stays closed through retries of this video, even when the native request fails again. */
        var embeddedFailed = false
        var embeddedErrorCode: Int? = null
        var single = false

        /** True when [error] came from the engine, so a later healthy snapshot clears it. */
        var errorFromEngine = false

        /** The video ended with nothing next and the engine was unloaded: the state stays ENDED until it is played again. */
        var endedUnloaded = false

        /** The duration the engine reported when it ended, kept for the state of an unloaded ended video. */
        var endedDurationMs = 0L

        /** When this live stream was last loaded again after it ended (a dropped stream gets one more go a minute, spec 5.13). */
        var liveReloadAtMs: Long? = null

        /** Bumped by every reload, so a slow fetch of an older one is dropped. */
        var opSeq = 0

        /** Whether the video after this one was resolved ahead yet (once, near this one's end). */
        var nextResolved = false

        /** The related videos' second request: where it stands, and the job that runs it. */
        var relatedState = RelatedState.IDLE
        var relatedJob: Job? = null
        var recordedPositionMs = -1L
        var recordedDurationMs = -1L
    }

    private val flow = MutableStateFlow(PlaybackUiState.Idle)
    override val state: StateFlow<PlaybackUiState> = flow.asStateFlow()

    // Everything below is guarded by this controller's lock.
    private var load: Load? = null
    private var engineLoaded = false
    // After a verification request, only explicit play/retry should ask for another watch page.
    private var verificationRequired = false
    private var lastSnap: PlayerSnapshot? = null
    private var endHandled = false
    private var queueState = QueueState()
    private var autoplay: Boolean = settings.settings.value.autoplay
    private var userMuted = false
    private var uiVisible = true
    private var opJob: Job? = null
    private var segmentsJob: Job? = null
    private var tickerJob: Job? = null
    private var skipClearJob: Job? = null
    private val cache = LinkedHashMap<String, Cached>()
    private val inFlight = HashMap<String, Deferred<Result<VideoDetails>>>()
    private val historyTicker = HistoryTicker(clock = clock)
    private val frameDrops = FrameDropWatch(clock = clock)

    init {
        publish()
        scope.launch { engine.snapshot.collect { onSnapshot(it) } }
        scope.launch { settings.settings.collect { onSettings(it) } }
    }

    override fun positionMs(): Long = state.value.embedded?.positionMs ?: engine.positionMs()

    @Synchronized
    override fun streamsForCast(): StreamSet? = load?.takeIf { it.embedded == null && it.error == null }?.streams

    // ------------------------------------------------------------------ opening a video

    @Synchronized
    override fun play(videoId: String, startMs: Long?, queue: List<VideoItem>, short: Boolean) =
        open(videoId, startMs, queue, short, known = null)

    @Synchronized
    override fun playSingle(videoId: String, startMs: Long) {
        recordNow()
        queueState = QueueState()
        begin(videoId, startMs, short = false, local = null, known = null, single = true)
    }

    /** A card's item is known before the source answers: a premiere still ahead goes to its upcoming state with no fetch. */
    @Synchronized
    override fun play(item: VideoItem, startMs: Long?, queue: List<VideoItem>, short: Boolean) =
        open(item.id, startMs, queue, short, known = item)

    @Synchronized
    private fun open(videoId: String, startMs: Long?, queue: List<VideoItem>, short: Boolean, known: VideoItem?) {
        val current = load
        if (current != null && !current.single && current.videoId == videoId && current.local == null && current.short == short &&
            current.error == null && !hasEnded(current)
        ) {
            // The video is already on (a card of the playing video was tapped): keep it going; honour a start and a queue.
            if (queue.isNotEmpty() && !short) {
                queueState = QueueState.playAll(queue, videoId)
                publish()
            }
            if (startMs != null) seekTo(startMs)
            return
        }
        recordNow()
        if (!short) {
            queueState = when {
                queue.isNotEmpty() -> QueueState.playAll(queue, videoId)
                current != null && !current.short && current.videoId != videoId -> queueState.withPlayed(current.item ?: current.knownItem)
                else -> queueState
            }
        }
        // "Try again" on the page plays the same video again: the set in hand is the one the engine failed with.
        val failed = current?.takeIf { it.videoId == videoId && it.local == null && it.error != null }
        // Play all passes an ID and a list. QueueState keeps only the items on either side.
        val selected = known ?: queue.firstOrNull { it.id == videoId && !it.isPlaylistCard }
        begin(videoId, startMs ?: failed?.let(::recoveryPosition), short, local = null, known = selected)
    }

    @Synchronized
    override fun playLocal(item: VideoItem, bundle: LocalBundle, startMs: Long?) {
        val current = load
        if (current != null && current.videoId == item.id && current.local != null && current.error == null && !hasEnded(current)) {
            if (startMs != null) seekTo(startMs)
            return
        }
        recordNow()
        if (current != null && !current.short && current.videoId != item.id) {
            queueState = queueState.withPlayed(current.item ?: current.knownItem)
        }
        begin(item.id, startMs, short = false, local = bundle, known = item)
    }

    @Synchronized
    override fun prefetch(videoId: String) {
        if (verificationRequired || cachedDetails(videoId) != null) return
        scope.launch {
            try {
                detailsFor(videoId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // A prefetch never shows an error: the play that follows asks again and reports it.
            }
        }
    }

    /**
     * Starts a new load: records nothing (callers did), pauses what was playing, and fetches (remote) or loads (local). A premiere
     * known to be ahead goes straight to its upcoming state, with no fetch (spec 5.13).
     */
    @Synchronized
    private fun begin(videoId: String, explicitStartMs: Long?, short: Boolean, local: LocalBundle?, known: VideoItem?, single: Boolean = false) {
        val s = settings.settings.value
        val previous = load
        val retry = previous?.takeIf {
            local == null && it.local == null && it.videoId == videoId && (it.error != null || it.embedded != null)
        }
        val l = Load(
            videoId, short, local, startSpeed(s, videoId, short), loop = short, budget = RefreshBudget(clock = clock),
            startBudget = RefreshBudget(max = STARTUP_ROUTES, clock = clock),
        )
        l.knownItem = known ?: knownItem(videoId, previous)
        l.single = single
        l.requestedStartMs = explicitStartMs
        stopWork()
        // The watch page, transport keys and isolated trailers all retry through this point.
        val rejected = retry?.streams
        if (retry != null) {
            invalidateDetails(videoId)
            l.embeddedFailed = retry.embeddedFailed
            l.embeddedErrorCode = retry.embeddedErrorCode
        }
        if (engineLoaded) {
            engineLoaded = false
            engine.pause()
        }
        lastSnap = null
        endHandled = false
        load = l
        publish()
        val premiere = l.knownItem?.takeIf { local == null && notStartedYet(it) }
        when {
            local != null && known != null -> applyLocal(l, explicitStartMs, known, local)
            premiere != null -> showUpcoming(l, premiere, details = null)
            else -> {
                StartupTrace.click(videoId, if (cachedDetails(videoId) != null) "details cached" else if (inFlight.containsKey(videoId)) "details in flight" else "")
                opJob = scope.launch { startRemote(l, explicitStartMs, rejected) }
            }
        }
    }

    /**
     * What is known of [videoId] before its details arrive: the video [previous] played when it is the same one again, the queue,
     * the details cache, the related videos of [previous], watch later. The UI shows it while loading; a premiere among them is
     * recognised without asking the source (spec 5.13).
     */
    private fun knownItem(videoId: String, previous: Load?): VideoItem? =
        previous?.takeIf { it.videoId == videoId }?.let { it.item ?: it.knownItem }
            ?: queueState.upNext.firstOrNull { it.id == videoId }
            ?: cache[videoId]?.details?.item
            ?: previous?.details?.related?.firstNotNullOfOrNull { entry -> (entry as? ListItem.Video)?.item?.takeIf { it.id == videoId } }
            ?: library.watchLater.value.firstOrNull { it.id == videoId }

    /** A premiere whose start time is known and still ahead: the source would only refuse it. */
    private fun notStartedYet(item: VideoItem): Boolean {
        if (!item.isUpcoming) return false
        val startsAt = item.uploadedAtMs ?: return false
        return startsAt > clock()
    }

    /**
     * An upcoming video (spec 5.13): it never reaches the engine. The state is `UNAVAILABLE` with [item] (the premiere, whose
     * `uploadedAtMs` is its start time) and the [details] the source gave, if any; nothing is recorded and nothing is asked of
     * SponsorBlock. "Try again" goes through [begin] again: still ahead, the same state; else the source is asked.
     */
    private fun showUpcoming(l: Load, item: VideoItem, details: VideoDetails?) {
        if (load !== l) return
        l.item = if (item.isUpcoming) item else item.copy(isUpcoming = true)
        l.details = details
        l.live = false
        l.error = VideoUiError.UNAVAILABLE
        l.errorFromEngine = false
        engineLoaded = false
        publish()
    }

    private suspend fun startRemote(l: Load, explicitStartMs: Long?, rejected: StreamSet?) {
        val details = try {
            detailsFor(l.videoId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            StartupTrace.mark(l.videoId, "details failed", e::class.simpleName.orEmpty())
            failLoad(l, ErrorMapping.map(e))
            return
        }
        StartupTrace.mark(l.videoId, "details ready")
        keepPlayed(l.videoId)
        var streams = details.streams
        // A new response may still contain exactly the rejected addresses. Only ask for a
        // second set in that case, since streams() marks the last route as refused.
        val repeated = rejected != null && rejected.copy(expiresAtMs = streams.expiresAtMs) == streams
        if (repeated || streams.isExpired(clock())) {
            StartupTrace.mark(l.videoId, if (repeated) "the last set failed, asking again" else "cached streams expired, asking again")
            // The cached set is about to stop working, or is the one that just failed: a fresh one before the first request fails (spec 6.1).
            streams = try {
                source.streams(l.videoId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                failLoad(l, ErrorMapping.map(e))
                return
            }
        }
        applyRemote(l, details, streams, explicitStartMs)
    }

    @Synchronized
    private fun failLoad(l: Load, error: VideoUiError, play: Boolean = true) {
        if (load !== l) return
        if (error == VideoUiError.BOT) verificationRequired = true
        val premiere = l.knownItem?.takeIf { it.isUpcoming }
        if (error == VideoUiError.UNAVAILABLE && premiere != null) {
            // The source refuses a stream that has not started (its player answers "offline"): the premiere we knew of (spec 5.13).
            showUpcoming(l, premiere, details = null)
            return
        }
        l.error = error
        l.errorFromEngine = false
        engineLoaded = false
        if (l.local == null) invalidateDetails(l.videoId)
        offerEmbedded(l, play)
        publish()
    }

    /** Preserve the selected card across sparse stream responses, including for
     * the system media session. Playback flags always come from the fresh data. */
    private fun VideoDetails.withCard(card: VideoItem?): VideoDetails {
        if (card == null || card.id != item.id || card.isPlaylistCard) return this
        val sameChannel = item.channelId.isNullOrBlank() || card.channelId.isNullOrBlank() || item.channelId == card.channelId
        val merged = item.copy(
            title = item.title.ifBlank { card.title },
            channelId = item.channelId?.takeIf { it.isNotBlank() } ?: card.channelId,
            channelName = item.channelName?.takeIf { it.isNotBlank() } ?: card.channelName?.takeIf { sameChannel },
            channelAvatarUrl = item.channelAvatarUrl?.takeIf { it.isNotBlank() } ?: card.channelAvatarUrl?.takeIf { sameChannel },
            thumbnailUrl = item.thumbnailUrl?.takeIf { it.isNotBlank() } ?: card.thumbnailUrl,
            durationSec = item.durationSec ?: card.durationSec?.takeUnless { item.isLive || item.isUpcoming },
            viewCount = item.viewCount ?: card.viewCount,
            uploadedAtMs = item.uploadedAtMs ?: card.uploadedAtMs,
            uploadedText = item.uploadedText?.takeIf { it.isNotBlank() } ?: card.uploadedText,
        )
        val snippet = (item.snippet?.takeIf { it.isNotBlank() } ?: card.snippet)?.trim()
        val summary = if (description.text.isBlank() && !snippet.isNullOrEmpty()) Description(snippet, emptyList()) else description
        return if (merged == item && summary === description) this else copy(item = merged, description = summary)
    }

    @Synchronized
    private fun applyRemote(l: Load, response: VideoDetails, streams: StreamSet, explicitStartMs: Long?) {
        if (load !== l) return
        val details = response.withCard(l.knownItem)
        if (details !== response) cache[l.videoId]?.takeIf { it.details === response }?.let {
            cache[l.videoId] = Cached(details, it.atMs, it.ahead)
        }
        val s = settings.settings.value
        val item = if (l.short && !details.item.isShort) details.item.copy(isShort = true) else details.item
        if (item.isUpcoming) {
            // A premiere the source still described: no player (spec 5.13).
            showUpcoming(l, item, details)
            return
        }
        l.item = item
        l.details = details
        l.streams = streams
        l.live = details.kind == StreamKind.LIVE
        l.audioTracks = audioTracksOf(l, streams)
        l.subtitleLanguage = pickSubtitle(details.subtitles, s.captionsLanguage)
        if (streams !== details.streams) refreshCachedStreams(l.videoId, streams)
        val start = startPosition(item.id, explicitStartMs, l.short, l.live, s)
        val selection = select(l, streams, pinned = null, s)
        l.selection = selection
        StartupTrace.mark(l.videoId, "streams chosen", describe(selection))
        doLoad(l, buildRequest(l, item, selection.input, start), play = true)
        if (engineLoaded) startSegments(l, s)
        startRelatedIfMissing(l)
    }

    // ------------------------------------------------------------------ the related videos

    /**
     * The details came with no related videos (the extractor returned none): "Up next" and autoplay would have nothing. The source
     * is asked for them its second way ([VideoSource.related]), after playback has started, so the video never waits for the list.
     */
    private fun startRelatedIfMissing(l: Load) {
        val details = l.details ?: return
        if (l.short || l.local != null || details.related.any { it is ListItem.Video }) return
        fetchRelated(l)
    }

    private fun fetchRelated(l: Load) {
        l.relatedJob?.cancel()
        l.relatedState = RelatedState.LOADING
        l.relatedJob = scope.launch {
            val result = try {
                Result.success(source.related(l.videoId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            finishRelated(l, result)
        }
        publish()
    }

    @Synchronized
    private fun finishRelated(l: Load, result: Result<List<ListItem>>) {
        if (load !== l) return
        val details = l.details ?: return
        val list = result.getOrNull()
        if (list != null && list.any { it is ListItem.Video }) {
            l.details = details.copy(related = list)
            // The cache keeps the filled list too: playing the video again shows it at once.
            cache[l.videoId]?.let { cache[l.videoId] = Cached(it.details.copy(related = list), it.atMs, it.ahead) }
            l.relatedState = RelatedState.IDLE
        } else {
            l.relatedState = if (list == null) RelatedState.FAILED else RelatedState.EMPTY
        }
        publish()
    }

    @Synchronized
    override fun retryRelated() {
        val l = load ?: return
        if (l.short || l.local != null || l.details == null || l.relatedState == RelatedState.LOADING) return
        fetchRelated(l)
    }

    /** A download: no source call. The bundle's chapters, subtitles and segments stand in for the details and the SponsorBlock fetch. */
    @Synchronized
    private fun applyLocal(l: Load, explicitStartMs: Long?, item: VideoItem, bundle: LocalBundle) {
        if (load !== l) return
        val s = settings.settings.value
        val tracks = bundle.subtitles.map { SubtitleTrack(it.path, "text/vtt", it.language, it.label, it.autoGenerated) }
        val enabled = enabledCategories(s)
        l.item = item
        l.live = false
        l.details = offlineDetails(item, bundle, tracks)
        l.segments = bundle.segments.filter { it.category in enabled }
        l.subtitleLanguage = pickSubtitle(tracks, s.captionsLanguage)
        val start = startPosition(item.id, explicitStartMs, short = false, live = false, s)
        doLoad(l, buildRequest(l, item, bundle.files, start), play = true)
    }

    /** What the watch page gets for a download: the item, the chapters and the subtitles; no description, related, comments or streams. */
    private fun offlineDetails(item: VideoItem, bundle: LocalBundle, tracks: List<SubtitleTrack>) = VideoDetails(
        item = item,
        description = Description("", emptyList()),
        likeCount = null,
        category = null,
        tags = emptyList(),
        chapters = bundle.chapters,
        related = emptyList(),
        subtitles = tracks,
        storyboard = null,
        kind = StreamKind.VIDEO,
        streams = StreamSet(emptyList(), emptyList(), emptyList(), null, null, null, emptyMap(), null),
        subscriberCount = null,
        fetchedAtMs = clock(),
    )

    /**
     * Live starts at the live edge, always: 0 with `live` set, which the engines read as their default position (resume and an
     * explicit start never apply, spec 5.13). Otherwise an explicit start wins; else the history position when resume is on and
     * the entry is not watched (spec 6.1); Shorts start at 0.
     */
    private fun recoveryPosition(l: Load): Long {
        l.embedded?.let { return it.positionMs }
        val current = if (engineLoaded) engine.positionMs().takeIf { it > 0 } else null
        val live = l.live || (l.item ?: l.knownItem)?.isLive == true
        return startPosition(l.videoId, current ?: l.requestedStartMs, l.short, live, settings.settings.value)
    }

    private fun startPosition(videoId: String, explicitStartMs: Long?, short: Boolean, live: Boolean, s: VideoSettings): Long {
        if (live) return 0
        if (explicitStartMs != null) return explicitStartMs.coerceAtLeast(0)
        if (short || !s.resume || library.historyPaused.value) return 0
        val stored = library.positionOf(videoId) ?: return 0
        val entry = library.history.value.firstOrNull { it.item.id == videoId }
        if (entry != null && entry.isWatched) return 0
        return stored.coerceAtLeast(0)
    }

    /** The chosen streams as the startup trace says them: resolution, frame rate and codec of the picture, codec and bitrate of the sound. */
    private fun describe(selection: Selection): String {
        val video = selection.video?.let { "${it.width}x${it.height}@${it.fps} ${it.codec.name.lowercase()} ${it.bitrate / 1000}kbps${if (it.hasAudio) " muxed" else ""}" }
        val audio = selection.audio?.let { "${it.codec.name.lowercase()} ${it.bitrate / 1000}kbps" }
        val kind = selection.input::class.simpleName.orEmpty().lowercase()
        return listOfNotNull(video, audio, kind).joinToString(", ")
    }

    /**
     * The streams to play: a live stream's HLS address as it is, Auto only, with no ladder (spec 5.13, 6.2; NewPipe can list
     * video-only streams for a live stream too, which the chooser would take apart); everything else goes to the chooser.
     */
    private fun select(l: Load, streams: StreamSet, pinned: QualityOption?, s: VideoSettings): Selection {
        val hls = streams.hlsUrl
        if (hls != null && (l.live || useReplayPlaylist(l, streams))) {
            return Selection(option = null, input = MediaInput.Hls(hls), video = null, audio = null, ladder = emptyList())
        }
        return choose(l, streams, pinned, s)
    }

    // During processing the provider may advertise a silent picture or unindexed fragments.
    // HLS owns rendition and audio choice, but the replay still has VOD seek/history semantics.
    private fun useReplayPlaylist(l: Load, streams: StreamSet): Boolean {
        if (l.details?.kind != StreamKind.POST_LIVE || streams.hlsUrl.isNullOrBlank()) return false
        if (l.triedReplayPlaylist) return true
        if (streams.videoOnly.isEmpty()) return streams.muxed.isEmpty()
        val videoReady = streams.videoOnly.any { it.height > 0 && (it.contentLength != null || it.index != null) }
        val audioReady = streams.audio.any { it.contentLength != null || it.index != null }
        return !videoReady || !audioReady
    }

    /** The audio tracks offered: one per track; none for a live stream (its HLS address picks its own). */
    private fun audioTracksOf(l: Load, streams: StreamSet): List<AudioStream> =
        if (l.live || useReplayPlaylist(l, streams)) emptyList() else streams.audio.distinctBy { it.selectionKey }

    private fun choose(l: Load, streams: StreamSet, pinned: QualityOption?, s: VideoSettings): Selection = chooser.choose(
        streams = streams,
        caps = engine.capabilities,
        settings = s,
        metered = metered(),
        manual = l.manual ?: pinned ?: l.autoCap,
        audioTrackId = l.audioTrackId,
        bandwidthKbps = engine.snapshot.value.bandwidthKbps,
        durationMs = streams.durationMs ?: knownDurationMs(l),
    )

    private fun buildRequest(l: Load, item: VideoItem, input: MediaInput, startMs: Long) = PlaybackRequest(
        videoId = item.id,
        input = input,
        subtitles = if (l.local != null) emptyList() else l.details?.subtitles.orEmpty(),
        localSubtitles = l.local?.subtitles.orEmpty(),
        headers = l.streams?.requestHeaders.orEmpty(),
        startMs = startMs,
        live = l.live,
        title = item.title,
        channel = item.channelName,
        thumbnailUrl = item.thumbnailUrl,
    )

    /**
     * Hands [request] to the engine and starts it (unless the UI left and the settings do not allow background play), then
     * takes the engine's snapshot as the new truth. The speed, the mute, audio-only and the subtitles are applied again
     * because a new media item can reset them.
     */
    @Synchronized
    private fun doLoad(l: Load, request: PlaybackRequest, play: Boolean) {
        // A successful details response can still have no usable stream. Android's media
        // source requires at least one track and cannot return an engine error for this case.
        val input = request.input
        if (input is MediaInput.Progressive && input.video == null && input.audio == null) {
            l.requestedStartMs = request.startMs
            val loaded = engineLoaded
            failLoad(l, VideoUiError.PARSING, play)
            if (loaded && l.embedded == null) engine.unload()
            return
        }
        tickerJob?.cancel()
        tickerJob = null
        lastSnap = null
        endHandled = false
        engineLoaded = true
        l.error = null
        l.errorFromEngine = false
        val s = settings.settings.value
        engine.load(request)
        engine.setSpeed(l.speed)
        val loaded = engine.snapshot.value
        val mute = userMuted || l.mutedSegment != null
        if (loaded.muted != mute) engine.setMuted(mute)
        val audioOnly = wantsAudioOnly(l, s)
        if (loaded.audioOnly != audioOnly) engine.setAudioOnly(audioOnly)
        l.subtitleLanguage?.let { engine.selectSubtitle(it) }
        if (play && (uiVisible || audioOnly)) engine.play()
        onSnapshot(engine.snapshot.value)
    }

    private fun wantsAudioOnly(l: Load, s: VideoSettings): Boolean = !uiVisible && s.background && !l.short

    private fun pickSubtitle(tracks: List<SubtitleTrack>, language: String?): String? {
        if (language.isNullOrBlank()) return null
        val wanted = language.substringBefore('-')
        val exact = tracks.filter { it.language.equals(language, ignoreCase = true) }
        val candidates = exact.ifEmpty { tracks.filter { it.language.substringBefore('-').equals(wanted, ignoreCase = true) } }
        return (candidates.firstOrNull { !it.autoGenerated } ?: candidates.firstOrNull())?.language
    }

    // ------------------------------------------------------------------ the details cache

    private fun invalidateDetails(id: String) {
        cache.remove(id)
        inFlight.remove(id)?.cancel()
        source.invalidateDetails(id)
    }

    @Synchronized
    private fun cachedDetails(id: String): VideoDetails? {
        val cached = cache[id] ?: return null
        if (clock() - cached.atMs >= if (cached.ahead) PRE_RESOLVE_TTL_MS else DETAILS_TTL_MS) {
            cache.remove(id)
            return null
        }
        return cached.details
    }

    /** The details of [id]: from the cache, or from the source once however many callers ask at the same time. */
    private suspend fun detailsFor(id: String): VideoDetails {
        cachedDetails(id)?.let { return it }
        return fetching(id).await().getOrThrow()
    }

    @Synchronized
    private fun fetching(id: String): Deferred<Result<VideoDetails>> {
        inFlight[id]?.let { return it }
        val deferred = scope.async(start = CoroutineStart.LAZY) {
            val result = try {
                Result.success(source.details(id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            finishFetch(id, coroutineContext[Job], result)
            result
        }
        inFlight[id] = deferred
        deferred.start()
        return deferred
    }

    @Synchronized
    private fun finishFetch(id: String, request: Job?, result: Result<VideoDetails>) {
        if (inFlight[id] !== request) return
        inFlight.remove(id)
        if (result.exceptionOrNull() is VideoSourceError.BotCheck) verificationRequired = true
        val details = result.getOrNull() ?: return
        if (load?.videoId == id) verificationRequired = false
        if (details.item.isUpcoming) return     // a premiere may start any minute: asked again next time (spec 5.13)
        // Fetched for something other than the video being opened: resolved ahead, kept for a short while.
        putInCache(id, details, ahead = load?.videoId != id)
    }

    private fun putInCache(id: String, details: VideoDetails, ahead: Boolean) {
        cache[id] = Cached(details, clock(), ahead)
        while (cache.size > CACHE_MAX) cache.remove(cache.keys.first())
    }

    /** [id] is played: details resolved ahead for it are kept as long as any played video's. */
    @Synchronized
    private fun keepPlayed(id: String) {
        val cached = cache[id]?.takeIf { it.ahead } ?: return
        cache[id] = Cached(cached.details, cached.atMs, ahead = false)
    }

    private fun refreshCachedStreams(id: String, streams: StreamSet) {
        val cached = cache[id] ?: return
        cache[id] = Cached(cached.details.copy(streams = streams), cached.atMs, cached.ahead)
    }

    /**
     * Near the end of [l] ([UP_NEXT_AHEAD_MS] before it), the video that will play after it (the queue's next, else autoplay's pick)
     * is resolved ahead, once, so the move to it starts at once. Nothing for a Short, a live stream, a file on the device or a loop.
     */
    private fun resolveNextAhead(l: Load, positionMs: Long) {
        // A looping video plays itself again: nothing comes after it while the loop is on.
        if (l.nextResolved || l.short || l.live || l.local != null || l.loop) return
        val duration = durationNow(l)
        if (duration <= 0 || duration - positionMs > UP_NEXT_AHEAD_MS) return
        l.nextResolved = true
        val next = queueState.next(l.item)?.item
            ?: if (autoplay) queueState.autoplayPick(l.item, l.details?.related.orEmpty(), library.history.value) else null
        next?.takeUnless { it.isUpcoming || it.isLive || LocalVideo.isLocal(it.id) }?.let { prefetch(it.id) }
    }

    // ------------------------------------------------------------------ the engine's snapshot

    @Synchronized
    private fun onSnapshot(snap: PlayerSnapshot) {
        if (!engineLoaded) return
        val l = load ?: return
        val previous = lastSnap
        lastSnap = snap
        val wasPlaying = previous?.playing == true
        if (snap.playing && !wasPlaying) playStarted(l) else if (!snap.playing && wasPlaying) playStopped()

        if (snap.status == PlayerStatus.READY) l.started = true
        if (snap.status == PlayerStatus.ERROR) {
            val error = snap.error
            if (previous?.status != PlayerStatus.ERROR || previous.error != error) onEngineError(l, error?.kind ?: PlayerErrorKind.OTHER)
        } else if (l.errorFromEngine) {
            l.error = null
            l.errorFromEngine = false
        }

        if (snap.status == PlayerStatus.ENDED) {
            if (!endHandled) {
                endHandled = true
                onEnded(l)
            }
        } else {
            endHandled = false
        }
        publish()
    }

    @Synchronized
    private fun onSettings(s: VideoSettings) {
        autoplay = s.autoplay
        publish()
    }

    private fun playStarted(l: Load) {
        historyTicker.restart()
        frameDrops.reset(lastSnap?.droppedFrames ?: 0)
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                tick(l)
            }
        }
    }

    private fun playStopped() {
        recordNow()
        tickerJob?.cancel()
        tickerJob = null
    }

    /**
     * An error of the engine. An expired address is mended with fresh streams while the budget lasts (spec 6.1). A start that never got
     * ready (a refused or unreadable set) asks the source for another set, which it gives from another route, while [Load.startBudget]
     * lasts: the error shows only when they all failed.
     */
    private fun onEngineError(l: Load, kind: PlayerErrorKind) {
        val startupFailure = kind == PlayerErrorKind.SOURCE_EXPIRED || kind == PlayerErrorKind.OTHER
        val streams = l.streams
        if (!l.started && !l.triedReplayPlaylist && l.details?.kind == StreamKind.POST_LIVE &&
            streams != null && !streams.hlsUrl.isNullOrBlank() && l.selection?.input !is MediaInput.Hls &&
            l.manual == null && l.audioTrackId == null && !streams.isExpired(clock())) {
            l.triedReplayPlaylist = true
            reloadWith(l, streams, recoveryPosition(l), play = true, pinned = null)
            return
        }
        if (!l.started && startupFailure && tryCombinedStream(l)) return
        val refetch = l.local == null && when {
            l.started -> kind == PlayerErrorKind.SOURCE_EXPIRED && l.budget.tryUse()
            else -> startupFailure && l.startBudget.tryUse()
        }
        if (refetch) {
            if (!l.started) StartupTrace.mark(l.videoId, "start failed", "${kind.name.lowercase()}: asking for another set")
            val position = recoveryPosition(l)
            if (position > 0) l.requestedStartMs = position
            engineLoaded = false
            tickerJob?.cancel()
            tickerJob = null
            l.error = null
            l.errorFromEngine = false
            refetchAndReload(l, position, play = true, pinned = l.selection?.takeUnless { it.video?.hasAudio == true }?.option)
            return
        }
        l.error = ErrorMapping.map(kind)
        l.errorFromEngine = true
        if (l.local == null && startupFailure) invalidateDetails(l.videoId)
        offerEmbedded(l)
    }

    /**
     * The video ended (spec 6.1): a live stream is loaded again once (a dropped stream, spec 5.13); else loop (never a live
     * stream); else a Short waits for its pager; else [playOnOrStop].
     */
    private fun onEnded(l: Load) {
        recordNow()
        if (l.live && l.embedded == null && reloadLive(l)) return
        if (l.loop && !l.live) {
            l.embedded?.let { it.send(Command.Replay); return }
            l.handled.clear()
            l.seekedInto.clear()
            engine.seekTo(0)
            engine.play()
            return
        }
        if (l.short) return
        playOnOrStop(l)
    }

    /**
     * After the end: the queue's next; else autoplay's pick; else nothing is next: the state stays ENDED and the engine is
     * unloaded, so no session or notification outlives the video.
     */
    private fun playOnOrStop(l: Load) {
        // A file on the device has its own queue, kept by the local player: the source's queue is not its next.
        val step = if (l.single || LocalVideo.isLocal(l.videoId)) null else queueState.next(l.item)
        if (step != null) {
            queueState = step.queue
            begin(step.item.id, null, short = false, local = null, known = step.item)
            return
        }
        if (autoplay && l.local == null && !l.single) {
            val pick = queueState.autoplayPick(l.item, l.details?.related.orEmpty(), library.history.value)
            if (pick != null) {
                queueState = queueState.withPlayed(l.item)
                begin(pick.id, null, short = false, local = null, known = pick)
                return
            }
        }
        l.endedUnloaded = true
        l.endedDurationMs = durationNow(l)
        l.embedded = null
        engineLoaded = false
        lastSnap = null
        tickerJob?.cancel()
        tickerJob = null
        engine.unload()
    }

    /**
     * A live stream ended (spec 5.13). A dropped stream ends too, so it is loaded again: once, then a second end within
     * [LIVE_RELOAD_WINDOW_MS] is the real end (false: the caller goes on as for any end). Fresh details decide (never the cache):
     * when the source no longer calls the stream live, or gives no HLS address, the broadcast is over. Meanwhile the state says
     * LOADING; a failed check shows its error.
     */
    private fun reloadLive(l: Load): Boolean {
        val now = clock()
        val last = l.liveReloadAtMs
        if (last != null && now - last < LIVE_RELOAD_WINDOW_MS) return false
        l.liveReloadAtMs = now
        engineLoaded = false
        lastSnap = null
        tickerJob?.cancel()
        tickerJob = null
        val seq = ++l.opSeq
        opJob?.cancel()
        opJob = scope.launch {
            val fresh = try {
                source.details(l.videoId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                liveReloadFailed(l, seq, e)
                return@launch
            }
            applyLiveReload(l, seq, fresh)
        }
        return true
    }

    @Synchronized
    private fun applyLiveReload(l: Load, seq: Int, fresh: VideoDetails) {
        if (load !== l || l.opSeq != seq) return
        val details = fresh.withCard(l.item)
        if (!details.item.isUpcoming) putInCache(l.videoId, details, ahead = false)
        if (fresh.kind != StreamKind.LIVE || fresh.streams.hlsUrl == null) {
            playOnOrStop(l)                     // the broadcast is over
            publish()
            return
        }
        l.details = details
        l.item = details.item
        startRelatedIfMissing(l)
        reloadWith(l, fresh.streams, startMs = 0, play = true, pinned = null)
    }

    @Synchronized
    private fun liveReloadFailed(l: Load, seq: Int, error: Throwable) {
        if (load !== l || l.opSeq != seq) return
        failLoad(l, ErrorMapping.map(error))
    }

    // ------------------------------------------------------------------ the tick: history, segments, dropped frames

    @Synchronized
    private fun tick(l: Load) {
        if (load !== l || !engineLoaded) return
        val snap = lastSnap ?: return
        if (!snap.playing) return
        if (historyTicker.poll()) recordNow()
        val position = engine.positionMs()
        evaluateSegments(l, position)
        if (load === l) checkFrameDrops(l, engine.snapshot.value)
        if (load === l) resolveNextAhead(l, position)
    }

    @Synchronized
    override fun onResumeEdited(videoId: String) {
        load?.takeIf { it.videoId == videoId }?.resumeEdited = true
    }

    /** Writes the position to history, unless history is paused, the stream is live, or the engine has no valid position yet (spec 6.1). */
    private fun recordNow() {
        val l = load ?: return
        if (l.resumeEdited) return
        val item = l.item ?: return
        if (l.live || (!engineLoaded && l.embedded == null) || library.historyPaused.value) return
        // A file on the device is not in the watch history (the local player keeps its own recent list and positions).
        if (LocalVideo.isLocal(item.id)) return
        val snap = lastSnap ?: return
        val position = l.embedded?.positionMs ?: engine.positionMs()
        val valid = when (snap.status) {
            PlayerStatus.READY, PlayerStatus.ENDED -> true
            PlayerStatus.BUFFERING, PlayerStatus.ERROR -> position > 0
            PlayerStatus.IDLE, PlayerStatus.LOADING -> false
        }
        if (!valid) return
        val duration = durationNow(l)
        if (l.recordedPositionMs == position && l.recordedDurationMs == duration) return
        l.recordedPositionMs = position
        l.recordedDurationMs = duration
        library.recordWatch(item, position, duration)
    }

    private fun durationNow(l: Load): Long = lastSnap?.durationMs?.takeIf { it > 0 } ?: knownDurationMs(l)

    private fun knownDurationMs(l: Load): Long {
        if (l.live) return 0
        val fromStreams = l.streams?.durationMs
        if (fromStreams != null && fromStreams > 0) return fromStreams
        val seconds = (l.item ?: l.knownItem)?.durationSec
        return if (seconds != null && seconds > 0) seconds * 1000 else 0
    }

    private fun enabledCategories(s: VideoSettings): Set<SegmentCategory> =
        SegmentCategory.entries.filter { (s.segmentBehaviours[it] ?: it.defaultBehaviour) != SegmentBehaviour.OFF }.toSet()

    private fun startSegments(l: Load, s: VideoSettings) {
        if (!s.sponsorBlock || l.live) return   // no SponsorBlock for live streams (spec 5.13)
        val categories = enabledCategories(s)
        if (categories.isEmpty()) return
        segmentsJob?.cancel()
        segmentsJob = scope.launch {
            val found = try {
                segments.segments(l.videoId, categories)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                emptyList()   // offline, rate-limited, or down: no segments, and playback does not depend on them
            }
            applySegments(l, found)
        }
    }

    @Synchronized
    private fun applySegments(l: Load, found: List<SkipSegment>) {
        if (load !== l || l.embedded != null || l.error != null) return
        // The 2 s re-upload rule and the merge of overlapping categories that share a behaviour (spec 7.1; SegmentMath, Y-6).
        l.segments = SegmentMath.prepare(found, durationNow(l), settings.settings.value.segmentBehaviours)
        publish()
    }

    /** Applies the SponsorBlock policy at [positionMs] (spec 6.1, 7.1). Publishes when something the UI shows changed. */
    private fun evaluateSegments(l: Load, positionMs: Long) {
        val s = settings.settings.value
        var changed = false
        val excluded = (l.item ?: l.knownItem)?.channelId?.let { it in s.sponsorBlockExcluded } == true
        if (!s.sponsorBlock || excluded || l.segments.isEmpty()) {
            if (l.mutedSegment != null) {
                endMute(l)
                changed = true
            }
            if (l.pendingSkip != null) {
                l.pendingSkip = null
                changed = true
            }
            if (changed) publish()
            return
        }
        val decision = decider.decide(positionMs, l.segments, s, l.handled, l.seekedInto)
        val muting = l.mutedSegment
        if (muting != null && (positionMs < muting.startMs || positionMs >= muting.endMs) &&
            !(decision is SegmentDecision.Mute && decision.segment.uuid == muting.uuid)
        ) {
            // The position left the muted segment, whatever the policy says about it (a seek, or its end).
            endMute(l)
            changed = true
        }
        when (decision) {
            SegmentDecision.None, SegmentDecision.Unmute -> {
                if (decision == SegmentDecision.Unmute && l.mutedSegment != null) {
                    endMute(l)
                    changed = true
                }
                if (l.pendingSkip != null) {
                    l.pendingSkip = null
                    changed = true
                }
            }
            is SegmentDecision.SkipTo -> {
                l.handled += decision.segment.uuid
                l.pendingSkip = null
                engine.seekTo(decision.ms)
                setLastSkip(l, decision.segment)
                changed = true
            }
            is SegmentDecision.Mute -> {
                if (l.mutedSegment?.uuid != decision.segment.uuid) {
                    l.mutedSegment = decision.segment
                    engine.setMuted(true)
                    changed = true
                }
                if (l.pendingSkip != null) {
                    l.pendingSkip = null
                    changed = true
                }
            }
            is SegmentDecision.Ask -> if (l.pendingSkip?.uuid != decision.segment.uuid) {
                l.pendingSkip = decision.segment
                changed = true
            }
        }
        if (changed) publish()
    }

    private fun endMute(l: Load) {
        l.mutedSegment = null
        engine.setMuted(userMuted)
    }

    private fun setLastSkip(l: Load, segment: SkipSegment) {
        l.lastSkip = segment
        skipClearJob?.cancel()
        skipClearJob = scope.launch {
            delay(LAST_SKIP_MS)
            clearLastSkip(l, segment)
        }
    }

    @Synchronized
    private fun clearLastSkip(l: Load, segment: SkipSegment) {
        if (load !== l || l.lastSkip !== segment) return
        l.lastSkip = null
        publish()
    }

    /** Auto steps down one rung when more than 10 % of the frames dropped over 10 s (spec 6.3); a rung the user picked stays. */
    private fun checkFrameDrops(l: Load, snap: PlayerSnapshot) {
        if (l.manual != null || l.local != null || l.live) return
        val selection = l.selection ?: return
        val option = selection.option ?: return
        if (!frameDrops.check(snap.droppedFrames, option.fps, l.speed)) return
        val ladder = selection.ladder
        val at = ladder.indexOfFirst { it.height == option.height && it.fps == option.fps && it.codec == option.codec && it.hdr == option.hdr }
        if (at < 0 || at + 1 >= ladder.size) return
        // Each step loads the video again. When two in a row did not help, the size of the picture is not what is slow: stay here.
        val before = l.stepShare
        if (before != null) l.stepsInVain = if (frameDrops.share > before * STEP_HELPED) l.stepsInVain + 1 else 0
        l.stepShare = frameDrops.share
        if (l.stepsInVain >= STEPS_IN_VAIN_MAX) return
        l.autoCap = ladder[at + 1]
        StartupTrace.mark(l.videoId, "auto quality", "too many frames dropped: ${option.height}p -> ${ladder[at + 1].height}p")
        requestReload(l)
    }

    // ------------------------------------------------------------------ reloading: quality, audio track, refresh

    @Synchronized
    override fun selectQuality(option: QualityOption?) {
        val l = load ?: return
        if (l.local != null || l.live) return
        l.manual = option
        if (option == null) l.autoCap = null
        requestReload(l)
    }

    @Synchronized
    override fun selectAudioTrack(trackId: String?) {
        val l = load ?: return
        if (l.local != null || l.live) return
        l.audioTrackId = trackId
        requestReload(l)
    }

    /**
     * Loads the video again from the streams in hand, at the current position, playing if it was playing. While a load or a
     * refresh is still in flight there is nothing to reload: it chooses with what [Load.manual] and [Load.audioTrackId] say
     * when it lands.
     */
    private fun requestReload(l: Load) {
        if (!engineLoaded) return
        val streams = l.streams ?: return
        val position = engine.positionMs()
        val playing = lastSnap?.playing == true
        if (streams.isExpired(clock())) refetchAndReload(l, position, playing, pinned = null)
        else reloadWith(l, streams, position, playing, pinned = null)
    }

    private fun refetchAndReload(l: Load, startMs: Long, play: Boolean, pinned: QualityOption?) {
        val seq = ++l.opSeq
        opJob?.cancel()
        opJob = scope.launch {
            val fresh = try {
                source.streams(l.videoId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                reloadFailed(l, seq, e)
                return@launch
            }
            applyFresh(l, seq, fresh, startMs, play, pinned)
        }
    }

    @Synchronized
    private fun applyFresh(l: Load, seq: Int, fresh: StreamSet, startMs: Long, play: Boolean, pinned: QualityOption?) {
        if (load !== l || l.opSeq != seq) return
        reloadWith(l, fresh, startMs, play, pinned)
    }

    @Synchronized
    private fun reloadFailed(l: Load, seq: Int, error: Throwable) {
        if (load !== l || l.opSeq != seq) return
        if (engineLoaded) return          // a quality change that could not fetch: the picture that plays keeps playing
        failLoad(l, ErrorMapping.map(error))
    }

    private fun reloadWith(l: Load, streams: StreamSet, startMs: Long, play: Boolean, pinned: QualityOption?) {
        val item = l.item ?: return
        l.opSeq++
        l.streams = streams
        l.audioTracks = audioTracksOf(l, streams)
        refreshCachedStreams(l.videoId, streams)
        val selection = select(l, streams, pinned, settings.settings.value)
        l.selection = selection
        doLoad(l, buildRequest(l, item, selection.input, startMs), play)
    }

    /** One self-contained rendition from the same response can work when a split input fails.
     * Keep the original ladder available and never replace a chosen language or an accessibility track. */
    private fun tryCombinedStream(l: Load): Boolean {
        if (l.triedCombined || l.local != null || l.live || l.manual != null || l.audioTrackId != null) return false
        val item = l.item ?: return false
        val streams = l.streams ?: return false
        val split = l.selection ?: return false
        if (split.video?.hasAudio != false || split.audio?.trackKind !in setOf(AudioTrackKind.ORIGINAL, AudioTrackKind.UNKNOWN)) return false
        if (streams.isExpired(clock())) return false
        val available = streams.muxed.filter { it.hasAudio && it.url.isNotBlank() && it.url != split.video.url }
        if (available.isEmpty()) return false
        val combined = select(l, streams.copy(videoOnly = emptyList(), audio = emptyList(), muxed = available), null, settings.settings.value)
        if (combined.video?.hasAudio != true) return false
        val position = recoveryPosition(l)
        l.triedCombined = true
        l.selection = combined.copy(ladder = (split.ladder + combined.ladder).distinct())
        StartupTrace.mark(l.videoId, "trying combined stream", describe(combined))
        doLoad(l, buildRequest(l, item, combined.input, position), play = true)
        return true
    }

    // ------------------------------------------------------------------ transport

    @Synchronized
    override fun retryNative() {
        val current = load?.takeIf { it.embedded != null || (it.embeddedFailed && it.error != null) } ?: return
        retry(current)
    }

    @Synchronized
    override fun togglePlayPause() {
        val l = load ?: return
        l.embedded?.let {
            it.playWhenReady = lastSnap?.playing != true
            it.send(Command.Toggle)
            return
        }
        if (l.error != null) {
            retry(l)
            return
        }
        if (l.endedUnloaded) {
            replay(l, 0)
            return
        }
        if (!engineLoaded) return
        val snap = lastSnap ?: engine.snapshot.value
        when {
            snap.status == PlayerStatus.ENDED -> {
                l.handled.clear()
                l.seekedInto.clear()
                endHandled = false
                engine.seekTo(0)
                engine.play()
            }
            snap.playing -> engine.pause()
            else -> engine.play()
        }
    }

    /** "Try again": the same video from where it stopped, with fresh details and, after an engine failure, fresh streams. */
    private fun retry(l: Load) {
        val position = recoveryPosition(l)
        val item = l.item ?: l.knownItem
        val files = l.local
        if (files != null && item != null) {
            begin(l.videoId, position, short = false, local = files, known = item)
        } else {
            begin(l.videoId, position, l.short, local = null, known = item, single = l.single)
        }
    }

    /** An ended video, unloaded, plays again from [startMs] (a Replay, or a drag back on its scrubber). */
    private fun replay(l: Load, startMs: Long) {
        val item = l.item ?: l.knownItem
        begin(l.videoId, startMs, l.short, local = l.local, known = item, single = l.single)
    }

    @Synchronized
    override fun seekTo(ms: Long) {
        val l = load ?: return
        l.embedded?.let {
            if (!l.live) it.send(Command.Seek(ms.coerceIn(0L, durationNow(l).takeIf { d -> d > 0 } ?: Long.MAX_VALUE)))
            return
        }
        if (l.endedUnloaded) {
            val duration = l.endedDurationMs
            replay(l, if (duration > 0) ms.coerceIn(0, duration) else ms.coerceAtLeast(0))
            return
        }
        if (!engineLoaded) return
        val duration = durationNow(l)
        val target = when {
            l.live -> {
                // Only inside the stream's window and never past the live edge; with no window there is nothing to seek in (spec 5.13).
                if (LiveWindow.liveEdgeMs(duration) <= LiveWindow.WINDOW_START_MS) return
                LiveWindow.clampSeek(ms, LiveWindow.WINDOW_START_MS, duration)
            }
            duration > 0 -> ms.coerceIn(0, duration)
            else -> ms.coerceAtLeast(0)
        }
        engine.seekTo(target)
        for (segment in l.segments) {
            if (target >= segment.startMs && target < segment.endMs) l.seekedInto += segment.uuid
        }
        evaluateSegments(l, target)
        publish()
    }

    @Synchronized
    override fun seekBy(deltaMs: Long) {
        val l = load ?: return
        when {
            l.endedUnloaded -> seekTo(l.endedDurationMs + deltaMs)
            engineLoaded || l.embedded != null -> seekTo(positionMs() + deltaMs)
        }
    }

    @Synchronized
    override fun setSpeed(speed: Float) {
        val clamped = speed.coerceIn(MIN_SPEED, MAX_SPEED)
        load?.speed = clamped
        load?.takeIf { !it.short && settings.settings.value.rememberSpeed }?.let { l -> settings.update { it.copy(speedByVideo = remembered(it.speedByVideo, l.videoId, clamped)) } }
        load?.embedded?.send(Command.Speed(clamped)) ?: engine.setSpeed(clamped)
        publish()
    }

    @Synchronized
    override fun setMuted(muted: Boolean) {
        userMuted = muted
        load?.embedded?.send(Command.Mute(muted)) ?: engine.setMuted(muted || load?.mutedSegment != null)
        publish()
    }

    @Synchronized
    override fun selectSubtitles(language: String?) {
        load?.subtitleLanguage = language
        engine.selectSubtitle(language)
        publish()
    }

    @Synchronized
    override fun setLoop(loop: Boolean) {
        load?.loop = loop
        publish()
    }

    @Synchronized
    override fun setAutoplay(on: Boolean) {
        autoplay = on
        settings.update { it.copy(autoplay = on) }
        publish()
    }

    // ------------------------------------------------------------------ queue

    @Synchronized
    override fun addToQueue(item: VideoItem) {
        queueState = queueState.add(item)
        publish()
    }

    @Synchronized
    override fun playNext() {
        val l = load
        if (l?.short == true) return          // the Shorts pager moves on by itself
        if (LocalVideo.isLocal(l?.videoId)) return   // a file on the device: the local player's queue moves on, not the source's
        val current = l?.item ?: l?.knownItem
        val step = queueState.next(current)
        if (step != null) {
            recordNow()
            queueState = step.queue
            begin(step.item.id, null, short = false, local = null, known = step.item)
            return
        }
        // Nothing queued: an explicit Next plays what autoplay would, switch or no switch.
        val pick = queueState.autoplayPick(current, l?.details?.related.orEmpty(), library.history.value) ?: return
        recordNow()
        queueState = queueState.withPlayed(current)
        begin(pick.id, null, short = false, local = null, known = pick)
    }

    @Synchronized
    override fun playPrevious() {
        val l = load ?: return
        if (l.short) return
        // A live stream has no start to go back to (0 is its window's oldest moment): Previous only plays the video before it.
        val restart = !l.live && (engineLoaded || l.embedded != null) && positionMs() > RESTART_AFTER_MS
        val step = if (restart || LocalVideo.isLocal(l.videoId)) null else queueState.previous(l.item ?: l.knownItem)
        if (step == null) {
            if (!l.live) seekTo(0)            // more than 3 s in, or nothing before it: back to the start
            return
        }
        recordNow()
        queueState = step.queue
        begin(step.item.id, null, short = false, local = null, known = step.item)
    }

    // ------------------------------------------------------------------ segments, the UI, stop

    @Synchronized
    override fun skipPending() {
        val l = load ?: return
        val segment = l.pendingSkip ?: return
        if (!engineLoaded) return
        l.handled += segment.uuid
        l.pendingSkip = null
        engine.seekTo(segment.endMs)
        setLastSkip(l, segment)
        publish()
    }

    @Synchronized
    override fun undoSkip() {
        val l = load ?: return
        val segment = l.lastSkip ?: return
        if (!engineLoaded) return
        l.handled += segment.uuid
        l.lastSkip = null
        skipClearJob?.cancel()
        skipClearJob = null
        engine.seekTo(segment.startMs)
        publish()
    }

    @Synchronized
    override fun onUiVisible(visible: Boolean) {
        uiVisible = visible
        val l = load
        if (!visible) {
            recordNow()
            l?.embedded?.let { it.playWhenReady = false; it.send(Command.Pause) }
            if (l != null && engineLoaded) {
                // A Short does not play on out of sight; the rest go audio-only, or pause when the setting says so (spec 6.1).
                if (l.short || !settings.settings.value.background) engine.pause() else engine.setAudioOnly(true)
            }
        } else if (l != null && engineLoaded) {
            engine.setAudioOnly(false)
        }
        publish()
    }

    @Synchronized
    override fun stop() {
        recordNow()
        stopWork()
        if (engineLoaded) engine.pause()
        engine.unload()
        engineLoaded = false
        lastSnap = null
        load = null
        queueState = QueueState()
        publish()
    }

    private fun stopWork() {
        load?.relatedJob?.cancel()
        opJob?.cancel()
        segmentsJob?.cancel()
        tickerJob?.cancel()
        skipClearJob?.cancel()
        opJob = null
        segmentsJob = null
        tickerJob = null
        skipClearJob = null
    }

    private fun hasEnded(l: Load): Boolean = l.endedUnloaded || ((engineLoaded || l.embedded != null) && lastSnap?.status == PlayerStatus.ENDED)

    // ------------------------------------------------------------------ the state

    @Synchronized
    private fun publish() {
        flow.value = compute()
    }

    /** The browser is a last resort for a public video, after the normal stream refresh budget.
     * Don't forward explicit restrictions or reload a failing player in a loop. */
    private fun offerEmbedded(l: Load, play: Boolean = true) {
        if (!embeddedEnabled || l.embeddedFailed || l.embedded != null || l.local != null) return
        val cause = l.error ?: return
        if (!canEmbed(cause)) return
        if (!Regex("[A-Za-z0-9_-]{11}").matches(l.videoId)) return
        val item = l.item ?: l.knownItem
        if (item != null && (item.id != l.videoId || item.isPaid || item.isUpcoming || item.isPlaylistCard)) return
        val position = recoveryPosition(l)
        l.live = l.live || item?.isLive == true
        l.item = item ?: VideoItem(l.videoId, l.videoId, null, null, null, null, null, null, null, null, isShort = l.short)
        // Invalidate late native callbacks, including a quality change or a pending segment lookup.
        l.opSeq++
        engineLoaded = false
        engine.unload()
        tickerJob?.cancel()
        segmentsJob?.cancel()
        skipClearJob?.cancel()
        l.segments = emptyList()
        l.mutedSegment = null
        l.pendingSkip = null
        l.lastSkip = null
        l.selection = null
        l.audioTracks = emptyList()
        l.subtitleLanguage = null
        lastSnap = null
        endHandled = false
        l.error = null
        l.embedded = EmbeddedPlayback(l.videoId, position, cause, ::onEmbedded).also { it.playWhenReady = play && uiVisible }
    }

    /** Only the current host can advance the queue. No segment processing or native media calls on an iframe. */
    @Synchronized
    private fun onEmbedded(host: EmbeddedPlayback, status: PlayerStatus, playing: Boolean, position: Long, duration: Long) {
        val l = load ?: return
        if (l.embedded !== host) return
        if (status == PlayerStatus.IDLE) {
            recordNow()
            lastSnap = (lastSnap ?: PlayerSnapshot.Idle).copy(status = PlayerStatus.READY, playing = false)
            publish()
            return
        }
        if (status == PlayerStatus.ERROR) {
            recordNow()
            l.requestedStartMs = host.positionMs
            l.embedded = null
            lastSnap = null
            l.embeddedFailed = true
            l.embeddedErrorCode = host.errorCode
            l.error = host.cause
            publish()
            return
        }
        if (playing && !uiVisible) {
            host.send(Command.Pause)
            return
        }
        val wasPlaying = lastSnap?.playing == true
        if (position >= 0) host.positionMs = position
        if (status == PlayerStatus.READY || status == PlayerStatus.ENDED) host.playWhenReady = playing
        lastSnap = PlayerSnapshot.Idle.copy(status = status, playing = playing,
            durationMs = duration.takeIf { it > 0 } ?: durationNow(l))
        if (playing && !wasPlaying) historyTicker.restart()
        if ((playing && historyTicker.poll()) || (wasPlaying && !playing)) recordNow()
        if (status == PlayerStatus.ENDED && !endHandled) {
            endHandled = true
            onEnded(l)
        } else if (status == PlayerStatus.READY && playing) endHandled = false
        publish()
    }

    private fun canEmbed(cause: VideoUiError): Boolean =
        cause == VideoUiError.BOT || cause == VideoUiError.PARSING || cause == VideoUiError.STOPPED

    private fun compute(): PlaybackUiState {
        val s = settings.settings.value
        val l = load ?: return PlaybackUiState.Idle.copy(queue = queueState.upNext, autoplay = autoplay, muted = userMuted)
        val snap = if (engineLoaded || l.embedded != null) lastSnap else null
        val error = l.error
        val status = when {
            error != null -> PlayerStatus.ERROR
            l.endedUnloaded -> PlayerStatus.ENDED
            snap == null -> PlayerStatus.LOADING
            else -> snap.status
        }
        val item = l.item ?: l.knownItem
        val selection = l.selection
        val failed = l.takeIf { error != null && it.local == null && !LocalVideo.isLocal(it.videoId) }
        val showEmbedFailure = l.embeddedFailed && error != null && canEmbed(error)
        return PlaybackUiState(
            embedded = l.embedded,
            embeddedFailed = showEmbedFailure,
            embeddedErrorCode = l.embeddedErrorCode.takeIf { showEmbedFailure },
            singleVideoId = l.videoId.takeIf { l.single },
            failedVideoId = failed?.videoId,
            failedPositionMs = failed?.let(::recoveryPosition),
            item = item,
            details = l.details,
            status = status,
            error = error,
            playing = error == null && snap?.playing == true,
            durationMs = snap?.durationMs?.takeIf { it > 0 } ?: if (l.endedUnloaded) l.endedDurationMs else knownDurationMs(l),
            bufferedMs = snap?.bufferedMs ?: 0,
            speed = l.speed,
            ladder = selection?.ladder ?: emptyList(),
            quality = selection?.option,
            autoQuality = l.manual == null,
            audioTracks = l.audioTracks,
            audioTrackId = l.audioTrackId,
            activeAudioStream = selection?.takeUnless { it.video?.hasAudio == true }?.audio,
            subtitles = l.details?.subtitles ?: emptyList(),
            subtitleLanguage = l.subtitleLanguage,
            segments = if (s.sponsorBlock) l.segments else emptyList(),
            pendingSkip = l.pendingSkip,
            lastSkip = l.lastSkip,
            mutedSegment = l.mutedSegment,
            queue = queueState.upNext,
            autoplay = autoplay && !l.single,
            loop = l.loop,
            live = l.live,
            aspect = aspectOf(l, snap, item),
            audioOnly = l.embedded == null && wantsAudioOnly(l, s),
            muted = userMuted,
            short = l.short,
            relatedState = l.relatedState,
        )
    }

    /** The video's own shape once the engine knows it, else the chosen stream's, else 16:9 (9:16 for a Short). */
    private fun aspectOf(l: Load, snap: PlayerSnapshot?, item: VideoItem?): Float {
        val width = snap?.videoWidth ?: 0
        val height = snap?.videoHeight ?: 0
        if (width > 0 && height > 0) return width.toFloat() / height
        val video = l.selection?.video
        if (video != null && video.width > 0 && video.height > 0) return video.width.toFloat() / video.height
        return if (l.short || item?.isShort == true) 9f / 16f else 16f / 9f
    }

    companion object {
        /** The segment ticker (spec 6.1): 250 ms while playing. */
        const val TICK_MS = 250L

        /** The "Skipped" toast stays 4 s (spec 6.5). */
        const val LAST_SKIP_MS = 4_000L

        /** Details are cached 10 minutes (spec 6.1). */
        const val DETAILS_TTL_MS = 10 * 60_000L

        /** A step down helped when the dropped share fell below this part of what it was. */
        const val STEP_HELPED = 0.75

        /** Steps down in a row that did not help before Auto stops trying for this video. */
        const val STEPS_IN_VAIN_MAX = 2

        /** How long details resolved ahead of a click are kept when that video is not played: stream addresses do not last. */
        const val PRE_RESOLVE_TTL_MS = 5 * 60_000L

        /** How long before a video's end the video after it is resolved ahead. */
        const val UP_NEXT_AHEAD_MS = 30_000L

        /** At most this many details are kept. */
        const val CACHE_MAX = 24

        /** Previous restarts the video when it is more than 3 s in (as every player does). */
        const val RESTART_AFTER_MS = 3_000L

        /** The speed range of spec 6.5. */
        const val MIN_SPEED = 0.25f
        const val MAX_SPEED = 4f

        /** A live stream that ends again within a minute of being loaded again has really ended (spec 5.13: once, then stop). */
        const val LIVE_RELOAD_WINDOW_MS = 60_000L

        /**
         * How many other sets a start that never got ready may ask for (within five minutes) before "This video stopped loading":
         * enough for the signed path's other clients and the anonymous source each to have a go, in the order the source gives them.
         */
        const val STARTUP_ROUTES = 4
    }
}

/** The speed a video starts at: the one it was last watched at when the listener asked for that (not for Shorts), else the default. */
internal fun startSpeed(s: com.cosmotune.video.settings.VideoSettings, videoId: String, short: Boolean): Float =
    (if (s.rememberSpeed && !short) s.speedByVideo[videoId] else null) ?: s.defaultSpeed

/** [map] with [videoId] at [speed], newest last, at most 300 videos (the default speed is not kept: it is what they start at anyway). */
internal fun remembered(map: Map<String, Float>, videoId: String, speed: Float): Map<String, Float> =
    (map - videoId).let { rest -> if (speed == 1f) rest else rest + (videoId to speed) }.entries.toList().takeLast(300).associate { it.key to it.value }
