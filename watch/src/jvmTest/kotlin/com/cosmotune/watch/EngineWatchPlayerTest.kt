package com.cosmotune.watch

import com.cosmotune.media.segments.FakeSegmentProvider
import com.cosmotune.video.library.FakeVideoLibrary
import com.cosmotune.video.player.FakeVideoPlayback
import com.cosmotune.video.player.FakeVideoPlayerEngine
import com.cosmotune.video.player.EngineTrack
import com.cosmotune.video.player.FirstStreamChooser
import com.cosmotune.video.player.NoSegmentDecider
import com.cosmotune.video.player.TrackType
import com.cosmotune.video.player.VideoPlayerEngine
import com.cosmotune.video.player.MediaInput
import com.cosmotune.video.player.PlayerErrorKind
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.UrlKind
import com.cosmotune.video.player.controller.VideoPlayerController
import com.cosmotune.video.settings.FakeVideoSettingsRepository
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.source.VideoSourceError
import com.cosmotune.watch.model.Container
import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.ExternalIds
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamHint
import com.cosmotune.watch.model.StreamProtocol
import com.cosmotune.watch.model.StreamSource
import com.cosmotune.watch.model.Subtitle
import com.cosmotune.watch.model.SubtitleOrigin
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProgress
import com.cosmotune.watch.player.EngineWatchPlayer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import java.util.concurrent.atomic.AtomicInteger

class EngineWatchPlayerTest {
    private val film = TitleSummary(WatchKey.tmdbFilm(2), TitleType.FILM, "Ember Road", 2021, runtimeMin = 112, ids = ExternalIds(tmdb = 2))

    private fun stream(plugin: String, url: String, protocol: StreamProtocol = StreamProtocol.PROGRESSIVE) =
        Stream(StreamSource(plugin, plugin, plugin), "1080p", url = url, protocol = protocol, container = Container.MKV, height = 1080,
            headers = mapOf("Referer" to "https://ref"), filename = "ember.mkv",
            subtitles = listOf(Subtitle("s1", "https://subs/en.srt", "eng", "English", "srt", SubtitleOrigin.STREAM)))

    /** The fake repository with a fixed list of copies and saved progress. */
    private class Repo(val list: List<Stream>, val saved: WatchProgress? = null) : WatchRepository by FakeWatchRepository() {
        val savedProgress = mutableListOf<WatchProgress>()
        override fun sources(target: PlayTarget, hint: StreamHint?): Flow<SourcesState> = flowOf(SourcesState(target, list, emptySet()))
        override suspend fun progress(key: WatchKey) = saved
        override suspend fun saveProgress(progress: WatchProgress) { savedProgress += progress }
    }

    private suspend fun until(what: String, check: () -> Boolean) = withTimeout(5_000) { while (!check()) delay(20) }.also { assertTrue(check(), what) }

    @Test fun audioFilterFollowsTheDecodedLanguageOnceAndDoesNotRestartTheSameCopy() = runBlocking<Unit> {
        val source = stream("plex", "https://plex/ember.mkv")
        val repo = Repo(listOf(source))
        val base = FakeVideoPlayerEngine()
        val selections = java.util.concurrent.CopyOnWriteArrayList<String>()
        val engine = object : VideoPlayerEngine by base {
            override val tracks = kotlinx.coroutines.flow.MutableStateFlow(emptyList<EngineTrack>())
            override fun selectAudioTrack(id: String) { selections.add(id) }
        }
        val player = EngineWatchPlayer(repo, engine, settleMs = 0)
        try {
            player.open(repo.targetOf(film), film, source.copy(requestedAudioLanguage = "Tamil"))
            until("loaded") { base.lastRequest != null }
            val request = base.lastRequest
            val first = EngineTrack("17", TrackType.AUDIO, "eng", "Main audio")
            val second = EngineTrack("42", TrackType.AUDIO, "ta_IN", "Original")
            engine.tracks.value = listOf(first, second)
            until("Tamil") { selections.size == 1 }
            assertEquals(listOf("42"), selections.toList())
            player.switchStream(source.copy(requestedAudioLanguage = "English"))
            assertEquals(listOf("42", "17"), selections.toList())
            assertTrue(request === base.lastRequest)
            player.switchStream(source.copy(requestedAudioLanguage = "Hindi"))
            player.selectAudio("42")
            engine.tracks.value = listOf(first, second, EngineTrack("15", TrackType.AUDIO, "hin", "Hindi"))
            until("updated tracks") { player.state.value.audioTracks.size == 3 }
            assertEquals(listOf("42", "17", "42"), selections.toList())
        } finally { player.stop() }
    }

    @Test fun resumesTheBestCopyAsASingleAddressWithItsHeadersAndSubtitles() = runBlocking<Unit> {
        val engine = FakeVideoPlayerEngine()
        val repo = Repo(listOf(stream("jf", "https://jf/ember.mkv"), stream("plex", "https://plex/ember.m3u8", StreamProtocol.HLS)),
            WatchProgress(film.key, 2_412_000, 6_720_000, 1, film))
        val player = EngineWatchPlayer(repo, engine, scope = CoroutineScope(SupervisorJob() + Dispatchers.Default), settleMs = 0, tickMs = 20)
        player.open(repo.targetOf(film), film)
        until("loaded") { engine.lastRequest != null }
        val request = engine.lastRequest!!
        val input = assertIs<MediaInput.Url>(request.input)
        assertEquals("https://jf/ember.mkv", input.url)
        assertEquals(UrlKind.PROGRESSIVE, input.kind)
        assertEquals("video/x-matroska", input.mimeHint)
        assertEquals(2_412_000, request.startMs, "resumes where it was left")
        assertEquals("https://ref", request.headers["Referer"])
        assertEquals("application/x-subrip", request.subtitles.single().mimeType)
        assertEquals("Ember Road", request.title)
        // The copy fails: the next one plays, from where it was.
        engine.setPosition(2_500_000)
        engine.fail(PlayerErrorKind.NETWORK)
        until("failed over") { (engine.lastRequest?.input as? MediaInput.Url)?.url == "https://plex/ember.m3u8" }
        assertEquals(UrlKind.HLS, (engine.lastRequest!!.input as MediaInput.Url).kind)
        assertEquals(2_500_000, engine.lastRequest!!.startMs)
        player.stop()
        assertTrue(engine.unloadCount >= 1)
    }

    @Test fun savesProgressWithTheReleaseAndEndsOnTheLastCopysError() = runBlocking<Unit> {
        val engine = FakeVideoPlayerEngine()
        val repo = Repo(listOf(stream("jf", "https://jf/ember.mkv")))
        val player = EngineWatchPlayer(repo, engine, scope = CoroutineScope(SupervisorJob() + Dispatchers.Default), settleMs = 0, tickMs = 20, saveEveryMs = 0)
        player.open(repo.targetOf(film), film, startMs = 0)
        until("loaded") { engine.lastRequest != null }
        engine.setSnapshot { it.copy(status = PlayerStatus.READY, playing = true, durationMs = 6_720_000) }
        engine.setPosition(60_000)
        until("saved") { repo.savedProgress.lastOrNull()?.durationMs == 6_720_000L }
        val saved = repo.savedProgress.last()
        assertEquals(film.key, saved.key)
        assertEquals("ember.mkv", saved.lastHint?.filename)
        assertEquals(6_720_000, saved.durationMs)
        engine.fail(PlayerErrorKind.DECODER, "no decoder")
        until("error shown") { player.state.value.status == WatchPlayerStatus.ERROR }
        assertEquals("The player could not decode this copy. Try another source.", player.state.value.error)
    }

    @Test fun plexUsesItsOwnSurfaceThenSwitchesBackWithoutSendingHtmlToTheDecoder() = runBlocking<Unit> {
        val plex = com.cosmotune.watch.model.PlexWeb.offer("https://watch.plex.tv/movie/ember-road")!!
        val native = stream("Server", "https://example.org/movie.mp4")
        val engine = FakeVideoPlayerEngine()
        val player = EngineWatchPlayer(Repo(listOf(plex, native)), engine, scope = CoroutineScope(SupervisorJob() + Dispatchers.Default), settleMs = 0)
        try {
            player.open(PlayTarget.Film(film.key, film.ids, film.name), film)
            until("Plex surface") { player.state.value.embedded }
            assertEquals(null, engine.lastRequest)
            player.plexPlayback(plex, WatchPlayerStatus.PLAYING)
            assertEquals(WatchPlayerStatus.PLAYING, player.state.value.status)
            player.switchStream(native)
            until("native stream") { engine.lastRequest != null }
            player.plexPlayback(plex, WatchPlayerStatus.ERROR)
            assertTrue(!player.state.value.embedded && player.state.value.error == null)
            assertEquals(native.url, (engine.lastRequest!!.input as MediaInput.Url).url)
        } finally { player.stop() }
    }

    @Test fun plexWebDestinationIsKeptAndExplainedWithoutSendingHtmlToThePlayer() = runBlocking<Unit> {
        val page = stream("Plex", "https://watch.plex.tv/movie/ember-road", StreamProtocol.EXTERNAL)
        val player = EngineWatchPlayer(Repo(listOf(page)), FakeVideoPlayerEngine(), scope = CoroutineScope(SupervisorJob() + Dispatchers.Default), settleMs = 0)
        player.open(PlayTarget.Film(film.key, film.ids, film.name), film)
        until("external option") { player.state.value.status == WatchPlayerStatus.NOT_FOUND }
        val state = player.state.value
        assertEquals(null, state.stream)
        assertEquals(page.url, state.streams.single().url)
        assertTrue(state.error.orEmpty().contains("Plex"))
        assertTrue(state.error.orEmpty().contains("Sources"))
    }

    @Test fun nothingFoundSaysSo() = runBlocking<Unit> {
        val player = EngineWatchPlayer(Repo(emptyList()), FakeVideoPlayerEngine(), scope = CoroutineScope(SupervisorJob() + Dispatchers.Default), settleMs = 0)
        player.open(PlayTarget.Film(film.key, film.ids, film.name), film)
        until("not found") { player.state.value.status == WatchPlayerStatus.NOT_FOUND }
    }

    @Test fun startsAnAvailableCopyWhileAnotherPluginIsStillWaiting() = runBlocking<Unit> {
        val engine = FakeVideoPlayerEngine()
        val first = stream("one", "https://one/film.mp4")
        val slow = stream("two", "https://two/film.mp4")
        val releaseSlowSource = CompletableDeferred<Unit>()
        val repo = object : WatchRepository by Repo(emptyList()) {
            override fun sources(target: PlayTarget, hint: StreamHint?) = flow {
                emit(SourcesState(target, listOf(first), setOf("two")))
                releaseSlowSource.await()
                emit(SourcesState(target, listOf(slow, first), emptySet()))
            }
        }
        val player = EngineWatchPlayer(repo, engine, settleMs = 50, tickMs = 20)
        try {
            player.open(repo.targetOf(film), film)
            until("started before the slow plugin answered") { (engine.lastRequest?.input as? MediaInput.Url)?.url == first.url }
            releaseSlowSource.complete(Unit)
            until("late source is still listed") { slow in player.state.value.streams }
            assertEquals(first.url, (engine.lastRequest?.input as? MediaInput.Url)?.url)
        } finally {
            player.stop()
        }
    }

    @Test fun retryUpdatesThePickerWithoutInterruptingThePlayingCopy() = runBlocking<Unit> {
        val first = stream("one", "https://one/film.mp4")
        val second = stream("two", "https://two/film.mp4")
        val engine = FakeVideoPlayerEngine()
        val repo = object : WatchRepository by Repo(emptyList()) {
            override fun sources(target: PlayTarget, hint: StreamHint?) =
                flowOf(SourcesState(target, listOf(first), emptySet(), timedOut = setOf("two")))
            override fun retrySources(previous: SourcesState, ids: Set<String>) = flow {
                assertEquals(setOf("two"), ids)
                emit(previous.copy(streams = listOf(second, first), timedOut = emptySet()))
            }
        }
        val player = EngineWatchPlayer(repo, engine, settleMs = 0)
        try {
            player.open(repo.targetOf(film), film)
            until("started") { engine.lastRequest != null }
            val request = engine.lastRequest
            assertEquals(setOf("two"), player.state.value.sources?.timedOut)
            player.retrySources(setOf("two"))
            until("retry completed") { player.state.value.sources?.timedOut?.isEmpty() == true }
            assertEquals(listOf(second, first), player.state.value.streams)
            assertEquals(first, player.state.value.stream)
            assertTrue(request === engine.lastRequest)
        } finally { player.stop() }
    }

    @Test fun recoversWhenTheNextCopyArrivesAfterTheFirstHasAlreadyFailed() = runBlocking<Unit> {
        val engine = FakeVideoPlayerEngine()
        val first = stream("one", "https://one/film.mp4")
        val next = stream("two", "https://two/film.mp4")
        val reply = CompletableDeferred<Unit>()
        val repo = object : WatchRepository by Repo(emptyList()) {
            override fun sources(target: PlayTarget, hint: StreamHint?) = flow {
                emit(SourcesState(target, listOf(first), setOf("two")))
                reply.await()
                emit(SourcesState(target, listOf(first, next), emptySet()))
            }
        }
        val player = EngineWatchPlayer(repo, engine, settleMs = 0, tickMs = 20)
        try {
            player.open(repo.targetOf(film), film)
            until("first copy started") { (engine.lastRequest?.input as? MediaInput.Url)?.url == first.url }
            engine.fail(PlayerErrorKind.NETWORK)
            until("waiting for a replacement") { player.state.value.status == WatchPlayerStatus.ERROR }
            reply.complete(Unit)
            until("late copy started") { (engine.lastRequest?.input as? MediaInput.Url)?.url == next.url }
        } finally {
            player.stop()
        }
    }

    @Test fun stalledLiveStartReportsTheFailedCopyAndOnlyTheWorkingAlternateAsPlaying() = runBlocking<Unit> {
        val engine = FakeVideoPlayerEngine().apply { statusOnLoad = PlayerStatus.LOADING }
        val first = stream("one", "https://one/live.m3u8", StreamProtocol.HLS)
        val second = stream("two", "https://two/live.m3u8", StreamProtocol.HLS)
        val target = PlayTarget.Live(Channel(WatchKey.channel("one", "news"), "one", "News"))
        val events = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Boolean>>()
        val repo = object : WatchRepository by Repo(listOf(first, second)) {
            override fun livePlayback(channel: Channel, stream: Stream, working: Boolean) {
                events += stream.url to working
                if (!working) engine.statusOnLoad = PlayerStatus.READY
            }
        }
        val player = EngineWatchPlayer(repo, engine, settleMs = 0, tickMs = 10, liveStallMs = 60)
        try {
            player.open(target)
            until("working copy reached") { events.size >= 2 }
            assertEquals(listOf(first.url to false, second.url to true), events.toList())
            assertEquals(0, engine.lastRequest!!.startMs)
        } finally { player.stop() }
    }

    @Test fun aLiveStreamThatEndsSwitchesSourceAtTheLiveEdge() = runBlocking<Unit> {
        val engine = FakeVideoPlayerEngine()
        val first = stream("one", "https://one/live.m3u8", StreamProtocol.HLS)
        val second = stream("two", "https://two/live.m3u8", StreamProtocol.HLS)
        val target = PlayTarget.Live(Channel(WatchKey.channel("one", "news"), "one", "News"))
        val player = EngineWatchPlayer(Repo(listOf(first, second)), engine, settleMs = 0, tickMs = 20)
        player.open(target)
        until("channel loaded") { (engine.lastRequest?.input as? MediaInput.Url)?.url == first.url }
        player.toggleMute()
        engine.setSnapshot { it.copy(status = PlayerStatus.ENDED) }
        until("alternate live source loaded") { (engine.lastRequest?.input as? MediaInput.Url)?.url == second.url }
        assertTrue(engine.lastRequest!!.live)
        assertEquals(0, engine.lastRequest!!.startMs)
        assertTrue(player.state.value.muted)
        player.stop()
    }

    @Test fun shortFilmsKeepResumeAndUnexpectedEndsDoNotCompleteTheTitle() = runBlocking<Unit> {
        val mark = WatchProgress(film.key, 40_000, 120_000, 1, film)
        assertEquals(false, mark.completed)
        assertTrue(mark.copy(watched = true).completed)
        assertTrue(mark.copy(positionMs = 5_300_000, durationMs = 5_400_000).completed)
        val engine = FakeVideoPlayerEngine().apply { durationOnLoadMs = 5_400_000 }
        val repo = Repo(listOf(stream("one", "https://one/film"), stream("two", "https://two/film")))
        val player = EngineWatchPlayer(repo, engine, settleMs = 0, tickMs = 10)
        try {
            player.open(repo.targetOf(film), film)
            until("playing") { player.state.value.status == WatchPlayerStatus.PLAYING }
            engine.seekTo(2_220_000)
            engine.setSnapshot { it.copy(status = PlayerStatus.ENDED) }
            until("retry at minute 37") { engine.lastRequest?.startMs == 2_220_000L && repo.savedProgress.isNotEmpty() }
            assertTrue(repo.savedProgress.all { it.positionMs == 2_220_000L && !it.completed })
            assertEquals(film.key, player.state.value.target?.key)
        } finally { player.stop() }
    }

    @Test fun seekDuringMoviePreparationUsesTheLastRequestedPositionOnFirstLoad() = runBlocking<Unit> {
        val engine = FakeVideoPlayerEngine()
        val torrent = stream("addon", "magnet:?xt=urn:btih:" + "e".repeat(40))
        val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
        val repo = object : WatchRepository by Repo(listOf(torrent)) {
            override suspend fun openPlayback(stream: Stream): WatchPlaybackLease {
                ready.await()
                return WatchPlaybackLease("http://127.0.0.1:3001/local.mp4") {}
            }
        }
        val player = EngineWatchPlayer(repo, engine, settleMs = 0)
        try {
            player.open(repo.targetOf(film), film, startMs = 15_000L)
            until("awaiting source") { player.state.value.stream == torrent }
            player.seekTo(player.positionMs() + 30_000L)
            player.seekTo(player.positionMs() + 30_000L)
            assertEquals(75_000L, player.positionMs())
            player.seekTo(103_456L)
            ready.complete(Unit)
            until("first load") { engine.lastRequest != null }
            assertEquals(103_456L, engine.lastRequest?.startMs)
        } finally { player.stop() }
    }

    @Test fun theTorrentHelperIsReleasedWhenTheViewerSwitchesCopies() = runBlocking<Unit> {
        val engine = FakeVideoPlayerEngine()
        val torrent = stream("addon", "magnet:?xt=urn:btih:" + "a".repeat(40))
        val direct = stream("one", "https://one/movie.mp4")
        val closed = AtomicInteger()
        val repo = object : WatchRepository by Repo(listOf(torrent, direct)) {
            override suspend fun openPlayback(stream: Stream) = WatchPlaybackLease("http://127.0.0.1:3001/local.mp4") { closed.incrementAndGet() }
        }
        val player = EngineWatchPlayer(repo, engine, settleMs = 0, tickMs = 20)
        player.open(repo.targetOf(film), film)
        until("torrent helper used") { (engine.lastRequest?.input as? MediaInput.Url)?.url == "http://127.0.0.1:3001/local.mp4" }
        player.switchStream(direct)
        assertEquals(1, closed.get())
        player.stop()
        assertEquals(1, closed.get())
    }

    @Test fun aStalledTorrentIsPickedUpAgainWhereItStoppedOnceBeforeTheNextCopy() = runBlocking<Unit> {
        val engine = FakeVideoPlayerEngine()
        val torrent = stream("addon", "magnet:?xt=urn:btih:" + "b".repeat(40))
        val direct = stream("one", "https://one/movie.mp4")
        val opened = AtomicInteger()
        val repo = object : WatchRepository by Repo(listOf(torrent, direct)) {
            override suspend fun openPlayback(stream: Stream) = WatchPlaybackLease("http://127.0.0.1:3001/local.mp4") {}.also { opened.incrementAndGet() }
        }
        val player = EngineWatchPlayer(repo, engine, settleMs = 0, tickMs = 20, torrentStallMs = 200)
        player.open(repo.targetOf(film), film, startMs = 0)
        until("torrent playing") { opened.get() == 1 && engine.lastRequest != null }
        engine.setSnapshot { it.copy(status = PlayerStatus.READY, playing = true, durationMs = 6_720_000) }
        engine.setPosition(1_234_000)
        engine.setSnapshot { it.copy(status = PlayerStatus.BUFFERING) }
        until("picked up again") { opened.get() == 2 }
        until("loaded again") { engine.lastRequest?.startMs == 1_234_000L }
        assertEquals("http://127.0.0.1:3001/local.mp4", (engine.lastRequest?.input as? MediaInput.Url)?.url)
        engine.fail(PlayerErrorKind.NETWORK, "no peers")
        until("next copy") { (engine.lastRequest?.input as? MediaInput.Url)?.url == "https://one/movie.mp4" }
        assertEquals(2, opened.get(), "a torrent is picked up again once")
    }

    @Test fun youTubeCopiesGoToVideoModesPlayer() = runBlocking<Unit> {
        var handed: Pair<String, Long>? = null
        val repo = Repo(listOf(stream("youtube", "https://www.youtube.com/watch?v=abc123", StreamProtocol.YOUTUBE)))
        val engine = FakeVideoPlayerEngine()
        val player = EngineWatchPlayer(repo, engine, onYouTube = { id, at -> handed = id to at }, scope = CoroutineScope(SupervisorJob() + Dispatchers.Default), settleMs = 0)
        player.open(repo.targetOf(film), film, startMs = 5_000)
        until("handed over") { handed != null }
        assertEquals("abc123" to 5_000L, handed)
        assertEquals(null, engine.lastRequest)
    }

    private fun videoWithNativeFailure(engine: VideoPlayerEngine, scope: CoroutineScope): VideoPlayerController {
        val source = FakeVideoSource().apply { failNext(VideoSourceError.BotCheck("verification")) }
        return VideoPlayerController(
            source, engine, FakeVideoLibrary(), FakeVideoSettingsRepository(), FakeSegmentProvider(),
            FirstStreamChooser(), NoSegmentDecider(), metered = { false }, scope = scope,
            embeddedEnabled = true, clock = { FakeVideoSource.NOW_MS },
        )
    }

    @Test fun embeddedCopyDrivesWatchAndItsReplacementResumesAtTheLastPosition() = runTest {
        val youtube = stream("youtube", "https://www.youtube.com/watch?v=fakevideo01", StreamProtocol.YOUTUBE)
        val other = stream("archive", "https://archive/ember.mp4")
        val repo = Repo(listOf(youtube, other))
        val engine = FakeVideoPlayerEngine()
        val playback = videoWithNativeFailure(engine, backgroundScope)
        val player = EngineWatchPlayer(repo, engine, scope = backgroundScope, tickMs = 20, videoPlayback = playback)
        player.open(repo.targetOf(film), film, youtube, startMs = 5_000)
        until("fallback visible") { player.state.value.embedded && other in player.state.value.streams }
        val host = checkNotNull(playback.state.value.embedded)
        assertEquals(5_000L, host.positionMs)
        host.update(PlayerStatus.READY, true, 48_000, 120_000)
        until("watch and room controls follow playback") {
            player.state.value.status == WatchPlayerStatus.PLAYING && player.engine.snapshot.value.playing
        }
        assertEquals(PlayerStatus.IDLE, engine.snapshot.value.status)
        assertEquals(48_000L, player.engine.positionMs())
        assertEquals(120_000L, player.state.value.durationMs)
        host.failed()
        until("replacement loaded") { engine.lastRequest != null }
        assertEquals(other.url, assertIs<MediaInput.Url>(engine.lastRequest!!.input).url)
        assertEquals(48_000L, engine.lastRequest!!.startMs)
        assertEquals(PlayerStatus.IDLE, playback.state.value.status)
        assertTrue(!player.state.value.embedded)
        host.update(PlayerStatus.READY, true, 54_000, 120_000)
        assertEquals(other, player.state.value.stream)
        player.stop()
    }

    @Test fun closingWatchDoesNotCancelAnotherVideoWhileMetadataIsLoading() = runTest {
        val youtube = stream("youtube", "https://www.youtube.com/watch?v=fakevideo01", StreamProtocol.YOUTUBE)
        val repo = Repo(listOf(youtube))
        val engine = FakeVideoPlayerEngine()
        val playback = videoWithNativeFailure(engine, backgroundScope)
        val player = EngineWatchPlayer(repo, engine, scope = backgroundScope, tickMs = 20, videoPlayback = playback)
        player.open(repo.targetOf(film), film, youtube)
        until("fallback visible") { player.state.value.embedded }
        assertEquals("fakevideo01", playback.state.value.singleVideoId)
        playback.play("fakevideo02")
        assertEquals(null, playback.state.value.singleVideoId)
        assertEquals(PlayerStatus.LOADING, playback.state.value.status)
        player.stop()
        until("the new request is preserved") { playback.state.value.item?.id == "fakevideo02" }
        playback.stop()
    }

    @Test fun watchControlsOnlyTheVideoItOpened() = runTest {
        val youtube = stream("youtube", "https://www.youtube.com/watch?v=fakevideo01", StreamProtocol.YOUTUBE)
        val repo = Repo(listOf(youtube))
        val playback = FakeVideoPlayback()
        val player = EngineWatchPlayer(repo, playback.engine, scope = backgroundScope, tickMs = 20, videoPlayback = playback)
        player.open(repo.targetOf(film), film, youtube, startMs = 5_000)
        until("playing") { player.state.value.status == WatchPlayerStatus.PLAYING }
        player.engine.pause()
        until("paused") { player.state.value.status == WatchPlayerStatus.PAUSED }
        player.engine.seekTo(42_000)
        player.engine.play()
        assertEquals(42_000L, playback.positionMs())
        assertTrue(playback.state.value.playing)
        player.stop()
        assertEquals(PlayerStatus.IDLE, playback.state.value.status)

        player.open(repo.targetOf(film), film, youtube)
        until("reopened") { player.state.value.status == WatchPlayerStatus.PLAYING }
        playback.play("fakevideo02")
        player.engine.pause()
        player.stop()
        assertEquals("fakevideo02", playback.state.value.item?.id)
        assertTrue(playback.state.value.playing)
    }

    @Test fun theNextEpisodesCopyIsFoundBeforeTheEndAndPlaysAtOnce() = runBlocking<Unit> {
        val series = WatchKey.tmdbSeries(9)
        val first = PlayTarget.EpisodeOf(WatchKey.tmdbEpisode(9, 1, 1), ExternalIds(tmdb = 9), "Harbour Town", 1, 1)
        val second = com.cosmotune.watch.model.Episode(WatchKey.tmdbEpisode(9, 1, 2), series, 1, 2, "The Pier")
        val asked = java.util.concurrent.CopyOnWriteArrayList<WatchKey>()
        val repo = object : WatchRepository by FakeWatchRepository() {
            override fun sources(target: PlayTarget, hint: StreamHint?): Flow<SourcesState> =
                flowOf(SourcesState(target, listOf(stream("p", "https://cdn/${target.key.value}.mkv")), emptySet()))
            override suspend fun sourcesNow(target: PlayTarget, hint: StreamHint?): SourcesState {
                asked += target.key
                return SourcesState(target, listOf(stream("p", "https://cdn/${target.key.value}.mkv")), emptySet())
            }
            override suspend fun nextEpisode(episode: WatchKey) = if (episode == first.key) second else null
            override suspend fun progress(key: WatchKey): WatchProgress? = null
            override suspend fun saveProgress(progress: WatchProgress) {}
        }
        val engine = FakeVideoPlayerEngine()
        val player = EngineWatchPlayer(repo, engine, scope = CoroutineScope(SupervisorJob() + Dispatchers.Default), settleMs = 0, tickMs = 20)
        player.open(first, TitleSummary(series, TitleType.SERIES, "Harbour Town"))
        until("the first episode plays") { engine.lastRequest != null && player.state.value.nextEpisode == second }
        engine.play()
        engine.seekTo(engine.snapshot.value.durationMs - 30_000)
        until("the next episode's copy is looked up before the end") { second.key in asked }
        player.playNextEpisode()
        until("the found copy plays") { (engine.lastRequest?.input as? com.cosmotune.video.player.MediaInput.Url)?.url == "https://cdn/${second.key.value}.mkv" }
        player.stop()
    }

    @Test fun afterThreeEpisodesInARowItAsksBeforeStartingAnother() = runBlocking<Unit> {
        val series = WatchKey.tmdbSeries(9)
        fun ep(n: Int) = com.cosmotune.watch.model.Episode(WatchKey.tmdbEpisode(9, 1, n), series, 1, n, "Episode $n")
        val repo = object : WatchRepository by FakeWatchRepository() {
            override fun sources(target: PlayTarget, hint: StreamHint?): Flow<SourcesState> =
                flowOf(SourcesState(target, listOf(stream("p", "https://cdn/${target.key.value}.mkv")), emptySet()))
            override suspend fun sourcesNow(target: PlayTarget, hint: StreamHint?) = SourcesState(target, emptyList(), emptySet())
            override suspend fun nextEpisode(episode: WatchKey) = (1..9).firstOrNull { ep(it).key == episode }?.let { ep(it + 1) }
            override suspend fun progress(key: WatchKey): WatchProgress? = null
            override suspend fun saveProgress(progress: WatchProgress) {}
        }
        val engine = FakeVideoPlayerEngine()
        val player = EngineWatchPlayer(repo, engine, scope = CoroutineScope(SupervisorJob() + Dispatchers.Default), settleMs = 0, tickMs = 20)
        fun url() = (engine.lastRequest?.input as? com.cosmotune.video.player.MediaInput.Url)?.url
        player.open(PlayTarget.EpisodeOf(ep(1).key, ExternalIds(tmdb = 9), "Harbour Town", 1, 1), TitleSummary(series, TitleType.SERIES, "Harbour Town"))
        for (n in 1..3) {
            until("episode $n plays") { url() == "https://cdn/${ep(n).key.value}.mkv" && player.state.value.nextEpisode == ep(n + 1) }
            engine.play()
            engine.advance(engine.snapshot.value.durationMs)
            if (n < 3) until("episode ${n + 1} starts by itself") { url() == "https://cdn/${ep(n + 1).key.value}.mkv" }
        }
        until("it asks") { player.state.value.stillWatching }
        assertEquals("https://cdn/${ep(3).key.value}.mkv", url(), "the fourth does not start by itself")
        player.playNextEpisode()
        until("the viewer said yes") { url() == "https://cdn/${ep(4).key.value}.mkv" }
        assertEquals(false, player.state.value.stillWatching)
        player.stop()
    }
}
