/*
 * Source: FORK.md companion source record TV-0025
 * Adaptations recorded in tv/UPSTREAM_IMPORT.json; authors credited in NOTICE.md.
 */
package com.cosmotune.music.ui.tv.player

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import com.cosmotune.music.data.LikeState
import com.cosmotune.music.data.model.LikeStatus
import com.cosmotune.music.data.settings.AppSettings
import com.cosmotune.music.playback.PlayerState
import com.cosmotune.music.playback.toggleAutoplay
import com.cosmotune.music.playback.toggleShuffle
import com.cosmotune.music.ui.MainViewModel
import com.cosmotune.music.ui.tv.dialogs.TvSongActionMenuDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long the transport stays up after the last key press. */
private const val ControlsTimeoutMs = 5_000L

/** One D-pad press on the scrubber. */
private const val ScrubStepMs = 10_000L

/** How long the scrubber waits for more presses before it actually seeks. */
private const val ScrubCommitDelayMs = 650L

private enum class PlayerSheet { Menu, Sleep }

/**
 * Now Playing on the TV, in Orbit.
 *
 * The screen is the song: the ground washed in the cover's colour, the cover as a
 * disc with the orbit round it and — when there are lyrics — the lyrics beside
 * it. The transport (the song's colour card: title, buttons, seek line and play
 * in the bite) rises on any press and steps away after a few idle seconds. Down
 * from the scrubber opens Up Next. Back closes Up Next, then the transport,
 * then the player.
 *
 * The playhead is read only inside [TvScrubber]'s draw pass and its once-a-second
 * time labels, so playback ticks recompose nothing else on this screen.
 */
@Composable
fun TvNowPlayingScreen(
    viewModel: MainViewModel,
    mediaController: MediaController?,
    playerState: PlayerState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val song = playerState.song
    if (song == null) {
        BackHandler(onBack = onBack)
        TvNothingPlaying(onBrowse = onBack, modifier = modifier)
        return
    }

    val scope = rememberCoroutineScope()
    val isPlaying = playerState.isPlaying

    // Keep the TV awake (no screensaver) while a song plays on this screen.
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(isPlaying) {
        view.keepScreenOn = isPlaying
        onDispose { view.keepScreenOn = false }
    }
    val position = playerState.position
    val durationMs = playerState.durationMs

    val remoteLyrics by viewModel.lyrics.collectAsState()
    val lyrics = com.cosmotune.music.ui.player.rememberOwnLyricsLines(song.videoId) ?: remoteLyrics
    val lyricsOffset by AppSettings.lyricsOffsetMs.collectAsState()
    var practice by remember(song.videoId) { mutableStateOf(false) }
    val canPractice = durationMs > 0 && com.cosmotune.settings.SongPlaybackMemory.isMusic(song.videoId) &&
        com.cosmotune.lyrics.SungFraction.isSynced(lyrics.orEmpty())
    if (practice && canPractice) com.cosmotune.ui.nowplaying.LyricPracticeDialog(
        song.videoId, lyrics.orEmpty(), emptySet(), position.positionMs, durationMs, lyricsOffset,
        onStart = { mediaController?.seekTo(it); mediaController?.play() }, onDismiss = { practice = false },
    )
    val lyricsChecked by viewModel.lyricsChecked.collectAsState()
    val likeOverrides by LikeState.overrides.collectAsState()
    val isLiked = likeOverrides[song.videoId] == LikeStatus.LIKE
    val shuffle by com.cosmotune.music.playback.QueueShuffle.enabled.collectAsState()
    val autoplay by AppSettings.autoplay.collectAsState()

    LaunchedEffect(song.videoId, durationMs) {
        viewModel.loadLyrics(
            videoId = song.videoId,
            title = song.title,
            artist = song.artist,
            durationMs = durationMs.coerceAtLeast(0L),
            album = song.albumName,
        )
    }

    var lyricsHidden by rememberSaveable { mutableStateOf(false) }
    // Lyrics are looked up once the song's length is known, so until then (and for a live station, which has none) the lines on
    // hand are the last song's: they are not shown.
    val knownLength = durationMs > 0
    val hasLyrics = knownLength && !lyrics.isNullOrEmpty()
    val showLyrics = hasLyrics && !lyricsHidden
    // The lyric style (the same choice the phone and the desktop keep), stepped through with the card's Style button.
    val styleChoice = com.cosmotune.ui.nowplaying.rememberLyricStyleChoice(song.videoId, lyrics.orEmpty(), com.cosmotune.lyrics.styles.LyricSurface.TV)
    val nextLyricStyle: () -> Unit = {
        val offered = styleChoice.offered
        styleChoice.choose(offered[(offered.indexOf(styleChoice.style) + 1) % offered.size])
    }

    var controlsVisible by remember { mutableStateOf(true) }
    var upNextOpen by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<PlayerSheet?>(null) }
    var lastInput by remember { mutableLongStateOf(0L) }
    var flash by remember { mutableStateOf<TvFlash?>(null) }
    var flashTick by remember { mutableIntStateOf(0) }
    // A scrub in progress: where the playhead will go once the presses stop.
    var scrubTarget by remember { mutableStateOf<Long?>(null) }
    var scrubJob by remember { mutableStateOf<Job?>(null) }

    val stageFocus = remember { FocusRequester() }
    val scrubberFocus = remember { FocusRequester() }
    val upNextFocus = remember { FocusRequester() }

    val togglePlay: () -> Unit = {
        mediaController?.let { if (it.isPlaying) it.pause() else it.play() }
    }
    val showFlash: (TvFlash) -> Unit = {
        flash = it
        flashTick++
    }
    val skipNext: () -> Unit = {
        mediaController?.seekToNextMediaItem()
        if (!controlsVisible) showFlash(TvFlash.Next)
    }
    val skipPrevious: () -> Unit = {
        mediaController?.seekToPrevious()
        if (!controlsVisible) showFlash(TvFlash.Previous)
    }
    val commitScrub: () -> Unit = {
        scrubJob?.cancel()
        scrubTarget?.let { mediaController?.seekTo(it) }
        scrubTarget = null
    }
    val scrubBy: (Long) -> Unit = { delta ->
        val from = scrubTarget ?: position.positionMs
        scrubTarget = (from + delta).coerceIn(0L, durationMs.coerceAtLeast(0L))
        scrubJob?.cancel()
        scrubJob = scope.launch {
            delay(ScrubCommitDelayMs)
            commitScrub()
        }
    }
    val revealControls: () -> Unit = { controlsVisible = true }
    val hideControls: () -> Unit = {
        upNextOpen = false
        controlsVisible = false
    }

    // The transport steps away after a few idle seconds — never while Up Next
    // or a sheet is open, a scrub is pending, or the music is paused.
    LaunchedEffect(controlsVisible, lastInput, upNextOpen, sheet, isPlaying, scrubTarget) {
        if (controlsVisible && !upNextOpen && sheet == null && isPlaying && scrubTarget == null) {
            delay(ControlsTimeoutMs)
            hideControls()
        }
    }
    // Focus follows what's on screen: the scrubber when the transport rises,
    // the stage (which takes the remote's presses) when it goes.
    LaunchedEffect(controlsVisible) {
        delay(60)
        runCatching { if (controlsVisible) scrubberFocus.requestFocus() else stageFocus.requestFocus() }
    }
    LaunchedEffect(upNextOpen) {
        if (upNextOpen) {
            delay(60)
            runCatching { upNextFocus.requestFocus() }
        } else if (controlsVisible) {
            runCatching { scrubberFocus.requestFocus() }
        }
    }

    // Leaving: the screen fades out while the shell takes focus back, so it must not reach for it again.
    var leaving by remember { mutableStateOf(false) }
    BackHandler(enabled = sheet == null) {
        when {
            upNextOpen -> upNextOpen = false
            controlsVisible -> hideControls()
            else -> { leaving = true; onBack() }
        }
    }
    // Something on screen always holds focus: if the piece that had it goes (the transport or Up Next stepping away mid-press),
    // focus goes to whatever is showing now rather than falling to the root, where presses would do nothing.
    var screenHasFocus by remember { mutableStateOf(false) }
    LaunchedEffect(screenHasFocus, controlsVisible, upNextOpen, sheet, leaving) {
        if (screenHasFocus || sheet != null || leaving) return@LaunchedEffect
        delay(90)
        runCatching {
            when {
                upNextOpen -> upNextFocus.requestFocus()
                controlsVisible -> scrubberFocus.requestFocus()
                else -> stageFocus.requestFocus()
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            // A group, so the focus it reports is anything's on the screen, not only the first piece in it.
            .onFocusChanged { screenHasFocus = it.hasFocus }
            .focusGroup()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                lastInput = System.nanoTime()
                when (event.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> {
                        togglePlay()
                        if (!controlsVisible) showFlash(if (isPlaying) TvFlash.Pause else TvFlash.Play)
                        true
                    }
                    KeyEvent.KEYCODE_MEDIA_PLAY -> { mediaController?.play(); true }
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> { mediaController?.pause(); true }
                    KeyEvent.KEYCODE_MEDIA_NEXT -> { skipNext(); true }
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { skipPrevious(); true }
                    KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { revealControls(); scrubBy(ScrubStepMs); true }
                    KeyEvent.KEYCODE_MEDIA_REWIND -> { revealControls(); scrubBy(-ScrubStepMs); true }
                    else -> false
                }
            },
    ) {
        TvPlayerBackground(artworkUrl = song.thumbnailUrl)

        // The stage: takes the remote while the transport is down. Select or a
        // vertical press brings the transport up; left and right change track.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .focusRequester(stageFocus)
                .onKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown || controlsVisible) return@onKeyEvent false
                    when (event.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { revealControls(); true }
                        KeyEvent.KEYCODE_DPAD_LEFT -> { skipPrevious(); true }
                        KeyEvent.KEYCODE_DPAD_RIGHT -> { skipNext(); true }
                        else -> false
                    }
                }
                .focusable(),
        )

        // Up Next takes the screen: the disc and the lyrics go, rather than showing through round the card cut short.
        val dim by animateFloatAsState(if (upNextOpen) 0f else 1f, tween(280), label = "stageDim")
        TvNowPlayingStage(
            song = song,
            isPlaying = isPlaying,
            position = position,
            durationMs = durationMs,
            lyrics = lyrics.orEmpty(),
            showLyrics = showLyrics,
            lyricsLoading = knownLength && !lyricsChecked && lyrics == null && !lyricsHidden,
            controlsVisible = controlsVisible,
            onSeek = { mediaController?.seekTo(it) },
            modifier = Modifier.graphicsLayer { alpha = dim },
            lyricStyle = styleChoice.style,
            onWatchVideo = mediaController?.let { controller ->
                { session ->
                    if (controller.currentMediaItem?.mediaId == session.songId &&
                        !com.cosmotune.music.data.listentogether.ListenTogether.state.value.inParty) {
                        controller.pause()
                        com.cosmotune.video.host.RoomVideo.opening.value = com.cosmotune.video.ui.PendingVideo(
                            session.videoId, session.startMs, song = session,
                        )
                    }
                }
            },
        )

        AnimatedVisibility(
            visible = controlsVisible,
            enter = fadeIn(tween(240)) + slideInVertically(tween(320)) { it / 6 },
            exit = fadeOut(tween(320)) + slideOutVertically(tween(320)) { it / 6 },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            TvTransport(
                song = song,
                isPlaying = isPlaying,
                isLoading = playerState.isLoading,
                position = position,
                durationMs = durationMs,
                scrubTarget = scrubTarget,
                isLiked = isLiked,
                lyricsAvailable = hasLyrics,
                lyricsOn = showLyrics,
                upNextOpen = upNextOpen,
                scrubberFocus = scrubberFocus,
                onScrub = scrubBy,
                onSelectOnScrubber = {
                    if (scrubTarget != null) commitScrub() else togglePlay()
                },
                onTogglePlay = togglePlay,
                onOpenUpNext = { upNextOpen = true },
                onToggleLike = { viewModel.toggleLike(song.videoId) },
                onToggleLyrics = { lyricsHidden = !lyricsHidden },
                onToggleUpNext = { upNextOpen = !upNextOpen },
                onMore = { sheet = PlayerSheet.Menu },
                shuffle = shuffle,
                repeatMode = playerState.repeatMode,
                onSleepTimer = { sheet = PlayerSheet.Sleep },
                lyricStyle = if (hasLyrics) styleChoice.style else null,
                onNextLyricStyle = nextLyricStyle,
                onPractice = if (canPractice) ({ practice = true }) else null,
                upNext = {
                    TvUpNext(
                        queue = playerState.queue,
                        currentIndex = playerState.queueIndex,
                        shuffle = shuffle,
                        repeatMode = playerState.repeatMode,
                        autoplay = autoplay,
                        firstCardFocus = upNextFocus,
                        onJump = { index ->
                            mediaController?.seekToDefaultPosition(index)
                            mediaController?.play()
                        },
                        onToggleShuffle = { mediaController?.toggleShuffle() },
                        onCycleRepeat = {
                            mediaController?.let {
                                val next = when (it.repeatMode) {
                                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                    else -> Player.REPEAT_MODE_OFF
                                }
                                AppSettings.setRepeatMode(next)
                                it.repeatMode = next
                            }
                        },
                        onToggleAutoplay = { mediaController?.toggleAutoplay() },
                    )
                },
            )
        }

        TvFlashGlyph(
            flash = flash,
            tick = flashTick,
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // Ambient: two minutes without a press while a song with lyrics plays and nothing is open, and the screen becomes the
        // line as a Poster. Any press (it updates lastInput) brings Now Playing back.
        var ambient by remember { mutableStateOf(false) }
        LaunchedEffect(lastInput, isPlaying, showLyrics, controlsVisible, upNextOpen, sheet) {
            ambient = false
            if (isPlaying && showLyrics && !controlsVisible && !upNextOpen && sheet == null) {
                delay(TV_AMBIENT_IDLE_MS)
                ambient = true
            }
        }
        androidx.compose.animation.AnimatedVisibility(visible = ambient, enter = fadeIn(tween(900)), exit = fadeOut(tween(320))) {
            TvLyricsAmbient(song, isPlaying, position, lyrics.orEmpty(), onSeek = { mediaController?.seekTo(it) })
        }
    }

    when (sheet) {
        PlayerSheet.Menu -> TvSongActionMenuDialog(
            song = song,
            isLiked = isLiked,
            viewModel = viewModel,
            mediaController = mediaController,
            onToggleLike = { viewModel.toggleLike(song.videoId) },
            onDismiss = { sheet = null },
        )
        PlayerSheet.Sleep -> com.cosmotune.music.ui.tv.dialogs.TvSleepTimerDialog(onDismiss = { sheet = null })
        null -> Unit
    }
}
