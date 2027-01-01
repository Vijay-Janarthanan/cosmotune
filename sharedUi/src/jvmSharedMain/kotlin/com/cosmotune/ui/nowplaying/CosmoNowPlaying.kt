package com.cosmotune.ui.nowplaying

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cosmotune.design.NowPlayingLayout
import com.cosmotune.design.TypeScale
import com.cosmotune.design.VideoView
import com.cosmotune.lyrics.styles.LyricSurface
import com.cosmotune.music.data.canvas.CanvasArtwork
import com.cosmotune.music.data.canvas.CanvasVideoPicks
import com.cosmotune.music.data.canvas.OpenCanvasProvider
import com.cosmotune.music.data.lyrics.LyricLine
import com.cosmotune.music.data.lyrics.LyricsBlocks
import com.cosmotune.music.data.lyrics.LyricsSource
import com.cosmotune.music.data.lyrics.OwnLyrics
import com.cosmotune.music.data.model.LikeStatus
import com.cosmotune.music.data.model.PlaybackSourceType
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.durationMillis
import com.cosmotune.music.data.settings.LastPlayerScreen
import com.cosmotune.music.playback.BACK_RESTARTS_AFTER_MS
import com.cosmotune.music.playback.PlaybackPosition
import com.cosmotune.music.playback.rememberLivePlayhead
import com.cosmotune.music.sharedui.resources.Res
import com.cosmotune.music.sharedui.resources.lyrics_loading_lines
import com.cosmotune.music.sharedui.resources.played_by
import com.cosmotune.music.sharedui.resources.playing_radio
import com.cosmotune.music.sharedui.resources.queue
import com.cosmotune.music.ui.LyricsProviderState
import com.cosmotune.music.ui.haptics.Haptic
import com.cosmotune.music.ui.haptics.rememberHaptics
import com.cosmotune.music.ui.player.AudioOutputSheet
import com.cosmotune.music.ui.player.AudioPipelineDialog
import com.cosmotune.music.ui.player.CanvasSyncSource
import com.cosmotune.music.ui.player.KeepScreenOn
import com.cosmotune.music.ui.player.ListenTogetherMembersSheet
import com.cosmotune.music.ui.player.LyricsEditorSheet
import com.cosmotune.music.ui.player.LyricsOffsetSheet
import com.cosmotune.music.ui.player.LyricsProviderSheet
import com.cosmotune.music.ui.player.LyricsSearchSheet
import com.cosmotune.music.ui.player.NEXT_CANVAS_PREFETCH_DELAY_MS
import com.cosmotune.music.ui.player.PlayerBackHandler
import com.cosmotune.music.ui.player.PlayerPlatform
import com.cosmotune.music.ui.player.PlayerSettings
import com.cosmotune.music.ui.player.RepeatModes
import com.cosmotune.music.ui.player.adjustedLyricsSeekTarget
import com.cosmotune.music.ui.player.livePlayheadMs
import com.cosmotune.music.ui.player.rememberCanvasArtwork
import com.cosmotune.music.ui.player.rememberCanvasBlockedByMobileData
import com.cosmotune.music.ui.player.rememberControlsLocked
import com.cosmotune.music.ui.player.rememberLyricPlayhead
import com.cosmotune.music.ui.player.rememberLyricsTranslation
import com.cosmotune.music.ui.player.rememberOutputPicker
import com.cosmotune.music.ui.player.rememberOwnLyrics
import com.cosmotune.music.ui.player.rememberPlayerScrub
import com.cosmotune.music.ui.player.rememberRemoteArtworkUrl
import com.cosmotune.music.ui.theme.StatusBarIcons
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.modes.LocalModeLinks
import com.cosmotune.ui.modes.musicVideoLink
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.pip.PipOwner
import com.cosmotune.ui.pip.rememberPip
import com.cosmotune.ui.sleep.SleepTimerMenu
import com.cosmotune.ui.sleep.SleepTimerUi
import com.cosmotune.ui.sleep.rememberSleepTimer
import com.cosmotune.ui.theme.CosmoMotion
import com.cosmotune.ui.theme.LocalCosmoColors
import com.cosmotune.ui.theme.LocalCosmoShell
import com.cosmotune.ui.theme.LocalReducedMotion
import com.cosmotune.ui.theme.PlayerSky
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource

/**
 * Now Playing in the Orbit language (the board in `docs/superpowers/design/cosmotune/now-playing-orbit/board-v2.html`): the page
 * wears the playing cover; the song's video (shown Whole, Fill or in Cinema, never with anything on it) or, without one, the
 * record whose orbit is the progress; the song card in the cover's colour with play / pause in its bite; and the Lyrics, Up next
 * and Related panels behind Home's chips. A wide window (the desktop, a tablet on its side: [NowPlayingLayout.choose]) gets
 * [NowPlayingWide]; a phone held upright [NowPlayingPhone]; a phone on its side shows a video in Cinema, or
 * [NowPlayingPhoneLandscape]. It takes [NowPlayingScreen]'s parameters, name for name, so [NowPlayingSwitch] can hand every one
 * over; the album flag, the version switch and the sign-in are accepted for the day a screen needs them.
 *
 * What it keeps from the old screen, in the old screen's order: the song's artwork address, the clip's clock
 * ([CanvasSyncSource]), the clip and its mobile-data guard, the prefetch of the next song's clip, the scrub state, the party
 * lock, the output picker, the panel (restored from and written back to the last-screen setting), the lyrics' playhead,
 * translation and sharing, and the player's own sheets. [reveal] (0 = the record, 1 = the video) is the one number the clip's
 * alpha and the record's fade follow.
 */
@Composable
fun CosmoNowPlaying(
    song: Song,
    playedBy: String? = null,
    isPlaying: Boolean,
    isLoading: Boolean,
    position: PlaybackPosition,
    durationMs: Long,
    audioVersionSwitching: Boolean,
    qualityUpgraded: Boolean,
    queue: List<Song>,
    queueIndex: Int,
    hasPrevious: Boolean,
    hasNext: Boolean,
    repeatMode: Int,
    shuffleEnabled: Boolean,
    autoplayEnabled: Boolean,
    signedIn: Boolean,
    accountName: String?,
    likeStatus: LikeStatus,
    onToggleLike: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onBlockedControl: () -> Unit,
    onSeek: (Long) -> Unit,
    onSeekFraction: (Float) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleAutoplay: () -> Unit,
    onJumpTo: (Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    /** Puts a song removed from Up next back at its place ("Removed · Undo"); null where the host cannot, and no Undo is offered. */
    onRestoreToQueue: ((Song, Int) -> Unit)? = null,
    onMoveInQueue: (Int, Int) -> Unit,
    onQueueDragActiveChange: (Boolean) -> Unit = {},
    onClearQueue: () -> Unit,
    onOpenMenu: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (browseId: String?, name: String) -> Unit,
    onOpenPlaybackSource: () -> Unit,
    onListenTogether: () -> Unit,
    lyrics: List<LyricLine>?,
    lyricsSource: LyricsSource?,
    lyricsProviderStates: Map<LyricsSource, LyricsProviderState>,
    onSelectLyricsProvider: (LyricsSource) -> Unit,
    lyricsUnavailable: Boolean,
    lyricsOffsetOpen: Boolean,
    onDismissLyricsOffset: () -> Unit,
    windowWidth: Dp,
    windowHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val hideStatusBar by PlayerSettings.hideStatusBar.collectAsStateWithLifecycle()
    com.cosmotune.music.ui.theme.HideStatusBar(hideStatusBar)
    val shell = LocalCosmoShell.current
    val reduced = LocalReducedMotion.current
    val layout = NowPlayingLayout.choose(windowWidth.value, windowHeight.value)
    val wide = layout == NowPlayingLayout.WIDE
    val landscape = layout == NowPlayingLayout.LANDSCAPE

    // ---- what the old screen sets up first, in its order ----------------------------------------------------------------
    // Remote tracks whose art lives inside the file resolve it here, once; every surface reads the same value.
    val remoteArt = rememberRemoteArtworkUrl(song)
    // A canvas that follows the song (an OpenCanvas music video) reads the same playhead; set while composing, not in an
    // effect, so a clip mounted in this pass already sees it.
    remember(position) { CanvasSyncSource.attach(position) }
    DisposableEffect(position) { onDispose { CanvasSyncSource.detach(position) } }
    val canvas = rememberCanvasArtwork(song)
    // "Watch the music video" (Video mode's link): only when Video is available and the canvas is a music video that follows the song.
    val watchMusicVideo = rememberWatchMusicVideo(song, canvas, position, isPlaying)
    // True only while the mobile-data guard is the reason there is no video; the media then carries the host's line that says so.
    val blockedByMobileData = rememberCanvasBlockedByMobileData(song)
    // The next song's clip is looked up while this one plays, so skipping to it shows the video at once. Same guards as the
    // current song's lookup; the answer lands in the host's cache and is picked up from there.
    val prefetchCanvasEnabled by PlayerSettings.animatedCanvas.collectAsStateWithLifecycle()
    val prefetchOverCellular by PlayerSettings.canvasOverCellular.collectAsStateWithLifecycle()
    val prefetchMetered by PlayerSettings.meteredConnection.collectAsStateWithLifecycle()
    LaunchedEffect(song.videoId, queue.getOrNull(queueIndex + 1)?.videoId, prefetchCanvasEnabled, prefetchOverCellular, prefetchMetered) {
        if (!prefetchCanvasEnabled || (prefetchMetered == true && !prefetchOverCellular)) return@LaunchedEffect
        val upNext = queue.getOrNull(queueIndex + 1)?.takeIf { it.videoId != song.videoId } ?: return@LaunchedEffect
        // Behind the current song's own lookup, which the hosts serialise anyway.
        delay(NEXT_CANVAS_PREFETCH_DELAY_MS)
        PlayerPlatform.host.prefetchCanvas(upNext)
    }
    val reconnecting by com.cosmotune.music.playback.recovery.PlaybackReconnectStatus.reconnecting.collectAsState()
    // Restored from the last session, the player does not know the length until the song is prepared: the song's own length
    // stands in, so the seek line's end says how long it is from the start, as on a fresh play.
    val songLengthMs = remember(song.videoId, song.durationText) { song.durationMillis() }
    val shownDurationMs = if (durationMs > 0) durationMs else songLengthMs
    val scrub = rememberPlayerScrub(song.videoId, position, shownDurationMs)
    val controlsLocked = rememberControlsLocked()
    val skipHaptics = rememberHaptics()
    val transport = NowPlayingTransport(
        song = song, coverUrl = remoteArt, isPlaying = isPlaying, position = position, durationMs = shownDurationMs, scrub = scrub,
        liked = likeStatus == LikeStatus.LIKE, shuffle = shuffleEnabled, repeatMode = repeatMode, hasPrevious = hasPrevious, hasNext = hasNext,
        onPlayPause = onPlayPause,
        onPrevious = { if (controlsLocked) onBlockedControl() else { skipHaptics.play(Haptic.SkipPrevious); onPrevious() } },
        onNext = { if (controlsLocked) onBlockedControl() else { skipHaptics.play(Haptic.SkipNext); onNext() } },
        onToggleShuffle = onToggleShuffle, onCycleRepeat = onCycleRepeat, onToggleLike = onToggleLike, onSeekFraction = onSeekFraction,
        onOpenArtist = { onOpenArtist(song.artistId, song.artist) },
        // Waiting for the network is loading too, whichever host is playing.
        isLoading = isLoading || reconnecting == song.videoId,
        live = rememberLivePlayhead(position, isPlaying),
        queueLabel = if (queue.size > 1 && queueIndex in queue.indices) "${queueIndex + 1} of ${queue.size}" else null,
    )
    val inParty = rememberInParty()
    val sheets = remember { NowPlayingSheetFlags() }
    val openAudioOutput = rememberOutputPicker { sheets.output = true }
    val panels = remember { NowPlayingPanels(PlayerSettings.lastPlayerScreen.value) }
    LaunchedEffect(panels.panel) { PlayerSettings.setLastPlayerScreen(panels.screen) }
    // In a wide window one panel is always there (the chips choose it), so it is not a layer that back peels off.
    PlayerBackHandler(enabled = panels.lyricsOpen && !wide) { panels.closeLyrics() }
    PlayerBackHandler(enabled = panels.queueOpen && !wide) { panels.closeQueue() }
    PlayerBackHandler(enabled = panels.relatedOpen && !wide) { panels.closeRelated() }

    // ---- the lyrics: the playhead their clock reads, the romanisation and translation, where a tap on a line goes ----------
    // The listener's own lyrics for the song (a search pick or lines they timed) are laid over the host's answer.
    val ownLyrics = rememberOwnLyrics(song.videoId)
    val lyricLines = ownLyrics?.lines ?: lyrics
    val lyricSource = if (ownLyrics != null) LyricsSource.OWN else lyricsSource
    val noLyrics = ownLyrics == null && lyricsUnavailable
    val haptics = rememberHaptics()
    val lyricsPlayhead = rememberLyricPlayhead(position)
    val lyricsOffsetMs by PlayerSettings.lyricsOffsetMs.collectAsStateWithLifecycle()
    val seekToLyric: (Long) -> Unit = { lineTimeMs -> onSeek(adjustedLyricsSeekTarget(lineTimeMs, lyricsOffsetMs)) }
    val lyricsLoadingLines = stringArrayResource(Res.array.lyrics_loading_lines)
    val lyricsLoadingText = remember(song.videoId) { lyricsLoadingLines.random() }
    val lyricsTranslation = rememberLyricsTranslation(
        trackId = song.videoId, lyrics = lyricLines, lyricsSource = lyricSource, lyricsUnavailable = noLyrics,
        loadingText = lyricsLoadingText, haptics = haptics,
    )
    // Choosing lines to share as a card, and the card they make (the phone's; the desktop has none).
    val lyricShare = rememberCosmoLyricShare(song, lyricLines, lyricsTranslation.subLines, remoteArt, haptics)

    // ---- the video: whether it is wanted, how it is shown, and the one number that follows it -----------------------------
    // Reduced motion: the video does not start by itself; the person turns it on. Kept outside the screen and in the look
    // settings, so "Off" holds when Now Playing is closed and opened again, and after a restart.
    val keptVideoOff = shell?.settings?.nowPlayingVideoOff?.collectAsStateWithLifecycle()?.value
    var videoHidden by NowPlayingVideoChoice.state(reduced, keptVideoOff) { shell?.settings?.setNowPlayingVideoOff(it) }
    // The video is wanted when a canvas exists, the person has not hidden it, and the player's morph has settled. Read in
    // a derived state: the progress moves every frame of the morph, the answer changes once.
    val settled by remember(shell) { derivedStateOf { shell?.playerSettled != false } }
    // A canvas is either a music video that follows the song (it has a map of the song onto the video) or a short animated cover
    // loop. The music video is shown as the view says; the loop plays silently inside the record's disc.
    val musicVideo = canvas != null && canvas.syncMap != null
    val coverLoop = canvas != null && canvas.syncMap == null
    // Picture-in-picture for the music video (NowPlayingPip.kt). While the desktop's small window holds it, the page shows the record.
    val pip = rememberPip(PipOwner.MUSIC_VIDEO)
    val videoAway = pip.active && pip.manual
    val wantVideo = musicVideo && !videoHidden && settled && !videoAway
    val wantLoop = coverLoop && !videoHidden && settled
    // How the video is shown (Whole or Fill, kept in the look settings), whether Cinema is up, and the clip's own shape.
    val keptView = shell?.settings?.videoView?.collectAsStateWithLifecycle()?.value ?: VideoView.WHOLE
    val setView: (VideoView) -> Unit = { shell?.settings?.setVideoView(it) }
    var cinema by rememberSaveable { mutableStateOf(false) }
    // A phone turned on its side shows its video in Cinema, until Cinema is left; turning it upright again forgets that.
    var leftTurnedCinema by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(landscape) { if (!landscape) leftTurnedCinema = false }
    var videoAspect by remember(canvas?.url) { mutableFloatStateOf(0f) }
    var videoMenuOpen by remember { mutableStateOf(false) }
    val cinemaShown = (cinema || (landscape && !leftTurnedCinema)) && wantVideo
    val leaveCinema: () -> Unit = { cinema = false; if (landscape) leftTurnedCinema = true }
    PlayerBackHandler(enabled = cinemaShown) { leaveCinema() }
    // Keyed on the clip (a version switch that keeps it carries this through) and on whether it is wanted at all: a clip that
    // is mounted again has to show a frame again before the record gives way.
    var rendered by remember(canvas?.url, wantVideo || wantLoop) { mutableStateOf(false) }
    val videoShown = (wantVideo || wantLoop) && rendered
    // 0 = the record, 1 = the video all the way in. A State, read only in layer and draw lambdas.
    val reveal = animateFloatAsState(if (videoShown) 1f else 0f, CosmoMotion.slow(reduced), label = "reveal")
    // What picture-in-picture shows and does for the song's video: ready (leaving the app enters it) while the video shows and plays.
    val pipBinding = rememberMusicVideoPip(pip, musicVideoPipWish(
        song, canvas?.takeIf { musicVideo }, ready = wantVideo && rendered && isPlaying, isPlaying = isPlaying, aspect = videoAspect,
        onPlayPause = onPlayPause, onPrevious = transport.onPrevious, onNext = transport.onNext, position = position,
    ))

    // Now Playing is one of the zones the cover colours: its colours are the cover's palette, not the chrome's, in both themes.
    val colors = shell?.coverColors ?: LocalCosmoColors.current
    // Dark status icons in the light theme; light over Cinema's black.
    StatusBarIcons(dark = shell != null && !colors.dark && !cinemaShown)
    // The lyrics keep the screen on while they show, and so does Cinema, and so does the song's video while it shows and play is
    // wanted: a video that stalls to buffer (play pressed, frames not moving yet) keeps the screen on too.
    // Settings, Player, Keep the screen on can also hold it while the player is open and a song plays.
    val screenOnPolicy by com.cosmotune.settings.Extras.settings.screenOn.collectAsStateWithLifecycle()
    KeepScreenOn(enabled = screenOnPolicy.keepsOn(
        playerOpen = true,
        lyricsOrVideo = (if (wide) panels.widePanel == NowPlayingPanel.LYRICS else panels.lyricsOpen) || cinemaShown ||
            nowPlayingVideoKeepsScreenOn(videoShowing = wantVideo && rendered, isPlaying = isPlaying, isLoading = isLoading),
        isPlaying = isPlaying,
    ))

    // ---- the Orbit pieces: the look of the colours above, the screen button's menu, the more menu ------------------------
    val orbitType = orbitFonts()
    val orbitInk = orbitLook(colors)
    val enterPip: (() -> Unit)? = if (pip.supported && musicVideo) ({ if (videoAway) pip.exit() else { videoHidden = false; pip.enter() } }) else null
    val leavePip: () -> Unit = { if (videoAway) pip.exit() }
    val videoTimings by com.cosmotune.settings.Extras.settings.videoTimings.collectAsStateWithLifecycle()
    val videoMenu: @Composable () -> Unit = {
        OrbitMenu(
            open = videoMenuOpen, onDismiss = { videoMenuOpen = false }, fonts = orbitType, look = orbitInk, header = "Show the video",
            items = videoViewItems(keptView, cinemaShown, !videoHidden, { leavePip(); setView(it) }, { leavePip(); if (it) cinema = true else leaveCinema() },
                { leavePip(); videoHidden = !it }, pip = enterPip, inPip = pip.active) +
                videoTimingItems(canvas?.videoId?.takeIf { musicVideo }, videoTimings, com.cosmotune.settings.Extras.settings::nudgeVideoTiming),
        )
    }
    val inlineLyrics by com.cosmotune.settings.Extras.settings.inlineLyrics.collectAsStateWithLifecycle()
    var playerOptionsOpen by remember { mutableStateOf(false) }
    if (playerOptionsOpen) PlayerOptions(song.videoId, PlayerPlatform.host.bluetoothReconnectSupported, { playerOptionsOpen = false })
    var mixViewOpen by remember { mutableStateOf(false) }
    if (mixViewOpen) MixViewDialog(song, queue.getOrNull(queueIndex + 1)?.takeIf { it.videoId != song.videoId }) { mixViewOpen = false }
    var marksOpen by remember { mutableStateOf(false) }
    val abLoop by com.cosmotune.settings.Extras.settings.abLoop.collectAsStateWithLifecycle()
    val looping = abLoop?.let { it.songId == song.videoId && it.endMs != null } == true
    val canMark = com.cosmotune.settings.SongPlaybackMemory.isMusic(song.videoId) && !controlsLocked
    val canPractice = canMark && !inParty && shownDurationMs > 0 && com.cosmotune.lyrics.SungFraction.isSynced(lyricLines.orEmpty())
    var practice by remember(song.videoId, lyricLines) { mutableStateOf<Set<Int>?>(null) }
    if (canPractice) practice?.let { selected ->
        LyricPracticeDialog(song.videoId, lyricLines.orEmpty(), selected, position.positionMs, shownDurationMs, lyricsOffsetMs,
            onStart = { onSeek(it); if (!isPlaying) onPlayPause() }, onDismiss = { practice = null })
    }
    if (marksOpen && canMark) SongMarksDialog(song, { livePlayheadMs(position, isPlaying) }, onSeek, { marksOpen = false })
    var visualsOpen by rememberSaveable { mutableStateOf(false) }
    if (visualsOpen) LocalVisualsPresentation.current({ visualsOpen = false }) { PlayerVisualsContent(song, { visualsOpen = false }) }
    val together: () -> Unit = { if (inParty) sheets.members = true else onListenTogether() }
    // What is switched on stays in sight: solid chips in the chip row (the sleep timer's pill first), not a state that only a
    // menu shows.
    val features by PlayerPlatform.host.activeFeatures.collectAsStateWithLifecycle()
    val automixOn by PlayerSettings.smartFadeEnabled.collectAsStateWithLifecycle()
    val active = NowPlayingActive(
        shuffle = shuffleEnabled, repeatMode = repeatMode, crossfade = features.crossfade, automix = automixOn,
        equaliser = features.equaliser, castingTo = features.castingTo, inRoom = inParty, abLoop = looping,
        pureAudio = features.pureAudio,
    )
    // Best part (upstream 1.10): where YouTube's "Most replayed" curve says the song's best part starts, pulled to a lyric line;
    // a song with no curve (a file, an add-on's track, a little-watched video) falls back to its chorus, the first time the most
    // repeated line of its synced lyrics comes round. No chip with neither.
    val bestPartOn by com.cosmotune.settings.Extras.settings.bestPart.collectAsStateWithLifecycle()
    val bestPartLines = lyricLines?.takeIf { lines -> lines.count { it.timeMs > 0 } >= 4 }.orEmpty()
    val bestPartMs by androidx.compose.runtime.produceState<Long?>(null, song.videoId, bestPartOn, durationMs > 0, bestPartLines) {
        value = null
        if (bestPartOn && !controlsLocked) {
            val heat = com.cosmotune.music.data.bestpart.BestPart.heatmapFor(song.videoId)
            value = com.cosmotune.music.data.bestpart.BestPart.pick(heat, bestPartLines, durationMs)
        }
    }
    val bestPart: (() -> Unit)? = bestPartMs?.takeIf { !controlsLocked }?.let { at -> { onSeek(at) } }
    val statusChips: @Composable (Boolean) -> Unit = { transportOnCard ->
        NowPlayingStatusChips(
            activeChips(active, transportOnCard, onToggleShuffle, onCycleRepeat, { sheets.details = true }, { sheets.cast = true }, together) { marksOpen = true },
            orbitType, orbitInk, bestPart,
        )
    }
    val openCanvasOn by PlayerSettings.openCanvasEnabled.collectAsStateWithLifecycle()
    var chooseVideoOpen by remember(song.videoId) { mutableStateOf(false) }
    var videoHelp by remember(song.videoId) { mutableStateOf(false) }
    PlayerBackHandler(enabled = chooseVideoOpen) { chooseVideoOpen = false }
    val picks by CanvasVideoPicks.revision.collectAsStateWithLifecycle()
    val pick = remember(song.title, song.artist, picks) { CanvasVideoPicks.pick(song.title, song.artist) }
    val selectedId = pick?.takeUnless { it == CanvasVideoPicks.NO_VIDEO }
    val lookups by OpenCanvasProvider.status.collectAsStateWithLifecycle()
    val lookup = lookups[OpenCanvasProvider.lookupKey(song.title, song.artist)]
    val videoProblem = selectedId != null && !rendered && lookup?.selectionFailed == true
    val timingGap by remember(canvas, videoTimings, position) {
        val policy = canvas?.syncMap?.let { map ->
            val timing = canvas.videoId?.let { videoTimings[it] } ?: 0L
            com.opencanvas.core.sync.CanvasSyncPolicy(com.cosmotune.listening.VideoTimings.apply(map, timing), canvas.videoDurationMs)
        }
        derivedStateOf { policy?.isVisible(position.positionMs) == false }
    }
    val betweenScenes = wantVideo && !rendered && !videoProblem && timingGap
    val needsVideoHelp = !musicVideo || videoProblem
    val modeLinks = LocalModeLinks.current
    val songTransport = com.cosmotune.ui.modes.LocalSongVideoTransport.current
    fun openRecording(videoId: String, title: String, artist: String) {
        if (canvas?.videoId == videoId && watchMusicVideo != null) return watchMusicVideo()
        if (modeLinks == null) return
        // A manually chosen clip may not have a map yet. Preserve the song position without assuming identical edits.
        if (songTransport != null && songTransport.currentId() == song.videoId) {
            val session = com.cosmotune.ui.modes.SongVideoSession(song.videoId, videoId, com.opencanvas.core.sync.SyncMap(emptyList()),
                0L, livePlayheadMs(position, isPlaying), isPlaying)
            songTransport.pause()
            modeLinks.watchSongVideo(session, title, artist)
        } else modeLinks.watchMusicVideo(videoId, title, artist, null)
    }
    val openSelected: (() -> Unit)? = if (selectedId != null && modeLinks != null && !blockedByMobileData) ({
        openRecording(selectedId, song.title, song.artist)
    }) else null
    val chosenVideoLine = when {
        pick == CanvasVideoPicks.NO_VIDEO -> "No video"
        selectedId != null && !prefetchCanvasEnabled -> "Saved · animated canvas is off"
        selectedId != null && blockedByMobileData -> "Saved · waiting for Wi-Fi"
        videoProblem && lookup == OpenCanvasProvider.Lookup.VERIFICATION_REQUIRED -> "Saved · YouTube verification required"
        videoProblem -> "Saved · playback unavailable"
        betweenScenes -> "No video for this part of the song"
        selectedId != null && lookup == OpenCanvasProvider.Lookup.SEARCHING -> "Opening your video…"
        selectedId != null && musicVideo && lookup == OpenCanvasProvider.Lookup.SELECTED_UNSYNCED -> "Your pick · approximate timing"
        selectedId != null && musicVideo -> "Your pick"
        selectedId != null -> "Saved · tap for options"
        musicVideo -> "Found for this song"
        else -> "None found yet"
    }
    val sleepTimer = rememberSleepTimer()
    var sleepMenuOpen by remember { mutableStateOf(false) }
    // The song's YouTube comments, in Video mode's own sheet (see MusicComments).
    var commentsOpen by remember(song.videoId) { mutableStateOf(false) }
    val commentsSheet = MusicComments.sheet?.takeIf { MusicComments.applies(song.videoId) }
    if (commentsOpen && commentsSheet != null) commentsSheet(song.videoId) { commentsOpen = false }
    var repeatTimesOpen by remember { mutableStateOf(false) }
    val repeatHold by com.cosmotune.music.playback.RepeatTimes.hold.collectAsState()
    val repeatMenu: @Composable () -> Unit = {
        RepeatTimesMenu(repeatTimesOpen, { repeatTimesOpen = false }, song.videoId, orbitType, orbitInk)
    }
    val sourceLabel = nowPlayingSource(song, playedBy)
    val openOrigin: () -> Unit = {
        // The caption's way back, as the old one's: the party for a song someone else queued, Up next for a queue-built
        // session, and otherwise the album or playlist the session was started from.
        when {
            playedBy != null -> onListenTogether()
            song.playbackSourceType == PlaybackSourceType.QUEUE -> panels.openQueue()
            else -> onOpenPlaybackSource()
        }
    }
    // The rarer actions, in "more" (the phone adds shuffle and repeat, which its card has no room for).
    val moreItems: (Boolean) -> List<OrbitMenuItem> = { phone ->
        buildList {
            // Choosing the song's video by hand (board E1), first: which video is in use, and the sheet of the ones found.
            if (openCanvasOn) add(OrbitMenuItem("Choose the video", chosenVideoLine, CosmoIcons.Video) { chooseVideoOpen = true })
            if (needsVideoHelp || betweenScenes) add(OrbitMenuItem("Why no music video?", null, CosmoIcons.Video) { videoHelp = true })
            add(OrbitMenuItem("Player options", "Lyrics, song speed and playback behavior", CosmoIcons.Equaliser) { playerOptionsOpen = true })
            add(OrbitMenuItem("Song options", "Playlists, sharing, quality and the rest", CosmoIcons.MoreVertical, onClick = onOpenMenu))
            if (canPractice) add(OrbitMenuItem("Practice these lines", "Loop a passage from the lyrics", CosmoIcons.Lyrics) { practice = emptySet() })
            if (canMark) add(OrbitMenuItem("Bookmarks", if (looping) "Repeating a part" else "Mark moments and repeat a part", CosmoIcons.Repeat, selected = looping) { marksOpen = true })
            // Says what is left while one runs ("23:41 left"), rather than going quiet once it is set.
            if (SleepTimerUi.control != null) {
                add(OrbitMenuItem("Sleep timer", sleepTimer?.line() ?: "Pause after a while", CosmoIcons.Timer, selected = sleepTimer != null) { sleepMenuOpen = true })
            }
            add(repeatTimesItem(repeatHold) { repeatTimesOpen = true })
            // Where the music comes from (the wide page's top row says it), and what goes with the song: they have no button of their own.
            add(OrbitMenuItem("Related", "More from the artist, the album and songs like it", CosmoIcons.Explore, selected = panels.relatedOpen) { panels.panel = NowPlayingPanel.RELATED })
            if (phone) add(OrbitMenuItem("Go to where it's from", sourceLabel, CosmoIcons.ArrowLeft, onClick = openOrigin))
            if (phone) {
                add(OrbitMenuItem(if (shuffleEnabled) "Shuffle is on" else "Shuffle", null, CosmoIcons.Shuffle, selected = shuffleEnabled, keepOpen = true, onClick = onToggleShuffle))
                add(OrbitMenuItem(repeatLabel(repeatMode), null, if (repeatMode == RepeatModes.ONE) CosmoIcons.RepeatOne else CosmoIcons.Repeat, selected = repeatMode != RepeatModes.OFF, keepOpen = true, onClick = onCycleRepeat))
            }
            add(OrbitMenuItem("Play on", "Speakers, headphones and other devices", CosmoIcons.Devices, onClick = openAudioOutput))
            add(OrbitMenuItem("Listen together", if (inParty) "Who is in the room" else "Start or join a room", CosmoIcons.Together, onClick = together))
            if (watchMusicVideo != null) add(OrbitMenuItem("Watch the music video", "In Video mode, from this moment", CosmoIcons.Video, onClick = watchMusicVideo))
            else if (openSelected != null) add(OrbitMenuItem("Play selected video", "Open your pick in Video mode", CosmoIcons.Video, onClick = openSelected))
            if (coverLoop) add(OrbitMenuItem(if (videoHidden) "Animated cover" else "Still cover", if (videoHidden) "Play the cover's loop in the record" else "Show the cover without its loop", CosmoIcons.Canvas) { videoHidden = !videoHidden })
            add(OrbitMenuItem("Visuals", "Artwork, pulse or waveform, full screen", CosmoIcons.Waveform) { visualsOpen = true })
            add(OrbitMenuItem("Audio details", "The signal path, from source to output", CosmoIcons.Equaliser) { sheets.details = true })
            if (com.cosmotune.settings.SongPlaybackMemory.isMusic(song.videoId)) {
                add(OrbitMenuItem("Mix view", "Tempo, key and how Automix blends this song", CosmoIcons.Waveform) { mixViewOpen = true })
            }
            add(OrbitMenuItem("Lyrics source", "Choose, search for or time the lyrics", CosmoIcons.Lyrics) { sheets.providers = true })
            if (commentsSheet != null) {
                add(OrbitMenuItem("Comments", "What people say about this song on YouTube", CosmoIcons.Comments) { commentsOpen = true })
            }
        }
    }

    // ---- what the pages are made of --------------------------------------------------------------------------------------
    val playerHaze = remember { HazeState() }
    val coverPlaced: (Rect) -> Unit = { shell?.playerCoverBounds = it }
    val lyricStageSong = remember(song.title, song.artist, song.albumName, remoteArt) { LyricStageSong(song.title, song.artist, song.albumName, remoteArt) }
    val lyricsPanel: @Composable (Modifier, LyricsStyle, Dp) -> Unit = { m, style, topPadding ->
        CosmoLyricsPanel(
            lyrics = lyricLines, lyricsUnavailable = noLyrics, loadingText = lyricsLoadingText, translation = lyricsTranslation,
            trackKey = song.videoId, playhead = lyricsPlayhead, isPlaying = isPlaying && position.advancing,
            onSeekToLine = seekToLyric, onOpenProviders = { sheets.providers = true },
            // No lyrics found: "Search for lyrics" opens the lyrics search, where the listener picks the right ones.
            onSearchLyrics = { sheets.lyricsSearch = true },
            style = style, modifier = m, topPadding = topPadding, share = lyricShare,
            onPractice = if (canPractice) ({ practice = it }) else null,
            song = lyricStageSong, surface = if (wide) LyricSurface.DESKTOP else LyricSurface.PHONE,
        )
    }
    val upNextPanel: @Composable (Modifier, Boolean) -> Unit = { m, header ->
        NowPlayingUpNext(
            queue = queue, queueIndex = queueIndex, autoplayEnabled = autoplayEnabled, controlsLocked = controlsLocked,
            isPlaying = isPlaying, progress = transport::progress, onJumpTo = onJumpTo, onRemove = onRemoveFromQueue,
            onMove = onMoveInQueue, onClear = onClearQueue, onToggleAutoplay = onToggleAutoplay,
            onDragActiveChange = onQueueDragActiveChange, fonts = orbitType, look = orbitInk, modifier = m, header = header,
            onRestore = onRestoreToQueue,
        )
    }
    val relatedPanel: @Composable (Modifier, Boolean) -> Unit = { m, header ->
        NowPlayingRelated(
            song = song, queue = queue, queueIndex = queueIndex, sourceLabel = sourceLabel, autoplayEnabled = autoplayEnabled,
            controlsLocked = controlsLocked, onOpenArtist = onOpenArtist, onOpenAlbum = onOpenAlbum, onOpenOrigin = openOrigin,
            onJumpTo = onJumpTo, onToggleAutoplay = onToggleAutoplay, fonts = orbitType, look = orbitInk, modifier = m, header = header,
        )
    }
    // The video or the cover in the box given, the cover as a square in its middle. The page's video is not mounted while Cinema shows
    // its own.
    val pageMedia: @Composable (Modifier, Boolean) -> Unit = { m, pinch ->
        // Nothing on top of media (Orbit rule 9): the mobile-data note stands under the frame, the frame taking the rest.
        Column(m) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            NowPlayingCover(
                remoteArt, isPlaying || isLoading || musicVideo && wantVideo, Modifier.fillMaxSize().then(if (musicVideo) Modifier.fadedBy(reveal) else Modifier), onPlaced = coverPlaced,
                loop = if (wantLoop) { lm -> NowPlayingCoverLoop(canvas, isPlaying, reveal, onRenderedChanged = { rendered = it }, modifier = lm) } else null
            )
            if (wantVideo && !cinemaShown) {
                NowPlayingVideo(
                    canvas = canvas, isPlaying = isPlaying, view = keptView, aspect = videoAspect, onAspect = { videoAspect = it },
                    reveal = reveal, onRenderedChanged = { rendered = it }, coverUrl = remoteArt, radius = COVER_RADIUS, glow = false,
                    modifier = Modifier.fillMaxSize(), onDoubleTap = { cinema = true }, onPinch = if (pinch) setView else null,
                    onFramePlaced = { coverPlaced(it); pipBinding.bounds(it) },
                )
            }
        }
        if (blockedByMobileData) Box(Modifier.fillMaxWidth().padding(top = 8.dp)) { PlayerPlatform.host.CanvasMobileDataHint(Modifier) }
        }
    }
    // The measured quality in the card's time row, for the video and the cover alike: a tap opens the audio details.
    val cardQuality: @Composable (androidx.compose.ui.graphics.Color) -> Unit = { ink -> RecordAudioDetails(song.videoId, orbitType, ink) { sheets.details = true } }
    val likeButton = CardButton(if (transport.liked) CosmoIcons.HeartFill else CosmoIcons.Heart, if (transport.liked) "Remove from liked" else "Like", onToggleLike, on = transport.liked)
    // As the old transport: back restarts the song once it is a few seconds in, so it works on the first song too; in a party
    // whose host holds the controls both stay enabled and say so (onBlockedControl) instead of acting.
    val pastRestartPoint by remember(position) { derivedStateOf { position.positionMs > BACK_RESTARTS_AFTER_MS } }
    val previousButton = CardButton(CosmoIcons.Previous, "Previous", transport.onPrevious, enabled = controlsLocked || hasPrevious || pastRestartPoint)
    val nextButton = CardButton(CosmoIcons.Next, "Next", transport.onNext, enabled = controlsLocked || hasNext)

    val panelOpen = panels.panel != NowPlayingPanel.NONE
    val shuffleButton = CardButton(CosmoIcons.Shuffle, if (shuffleEnabled) "Shuffle on" else "Shuffle off", onToggleShuffle, on = shuffleEnabled)
    val repeatButton = CardButton(if (repeatMode == RepeatModes.ONE) CosmoIcons.RepeatOne else CosmoIcons.Repeat, repeatLabel(repeatMode), onCycleRepeat, on = repeatMode != RepeatModes.OFF)
    // The pill of icons (the Moonlight board). On the phone an open panel's button closes it again; in a wide window one is always open.
    val footButtons: (Boolean) -> List<CardButton> = { phone ->
        val shown = if (phone) panels.panel else panels.widePanel
        fun open(which: NowPlayingPanel) { panels.panel = if (phone && shown == which) NowPlayingPanel.NONE else which }
        listOfNotNull(
            CardButton(CosmoIcons.Lyrics, "Lyrics", { open(NowPlayingPanel.LYRICS) }, on = shown == NowPlayingPanel.LYRICS),
            // With a video: how it is shown; from a panel, back to it. Without one, why there is none.
            CardButton(
                CosmoIcons.Video, if (needsVideoHelp) "Why no music video?" else "How the video is shown",
                { if (needsVideoHelp) videoHelp = true else if (phone && panelOpen) panels.panel = NowPlayingPanel.NONE else videoMenuOpen = true },
                on = videoMenuOpen || (phone && !panelOpen && wantVideo), menu = videoMenu,
            ),
            CardButton(CosmoIcons.Devices, "Play on another device", openAudioOutput, on = sheets.output),
            if (SleepTimerUi.control == null) null else CardButton(
                CosmoIcons.Timer, "Sleep timer", { sleepMenuOpen = true }, on = sleepMenuOpen || sleepTimer != null,
                menu = { SleepTimerMenu(sleepMenuOpen, { sleepMenuOpen = false }, orbitType, orbitInk) },
            ),
            CardButton(CosmoIcons.Queue, "Up next", { open(NowPlayingPanel.UP_NEXT) }, on = shown == NowPlayingPanel.UP_NEXT),
        )
    }
    val inlinePreview: @Composable (Modifier) -> Unit = { m ->
        CosmoLyricsView(lyricLines.orEmpty(), lyricsTranslation.subLines, song.videoId, lyricsPlayhead, isPlaying && position.advancing,
            seekToLyric, LyricsStyle(TypeScale.BODY, 1f, 0.9f), modifier = m, topPadding = 8.dp)
    }
    val skyCover = remoteArt.takeIf { shell?.settings?.coverColours?.collectAsStateWithLifecycle()?.value != false }
    val sky: @Composable (Modifier, Float, Float) -> Unit = { m, x, y -> PlayerSky(skyCover, isPlaying || isLoading, transport::progress, x, y, m) }
    val songTitle: @Composable (Modifier, Boolean) -> Unit = { m, phone ->
        NowPlayingTitle(transport, orbitType, orbitInk, likeButton, { MoreButton(moreItems(phone), orbitType, orbitInk, overlay = repeatMenu) }, m)
    }

    // The wide page: the song on the left, the open panel on the right over the pill of icons. One panel is always open.
    val widePage: @Composable BoxScope.() -> Unit = {
        val preview = inlineLyrics && panels.widePanel != NowPlayingPanel.LYRICS && windowHeight >= 620.dp && !lyricLines.isNullOrEmpty()
        NowPlayingWide(
            hazeState = playerHaze,
            sky = { m -> sky(m, 0.24f, 0.40f) },
            topRow = { m -> NowPlayingTopRow(sourceLabel, openOrigin, orbitType, orbitInk, m) { statusChips(true) } },
            aspect = if (!wantVideo) 1f else if (keptView == VideoView.FILL) null else videoAspect.takeIf { it > 0f } ?: VideoView.DEFAULT_ASPECT,
            media = { m -> pageMedia(m, false) },
            title = { m -> songTitle(m, false) },
            controls = { m ->
                Column(m) {
                    NowPlayingSeek(transport, orbitType, orbitInk, cardQuality)
                    NowPlayingButtons(transport, orbitInk, previousButton, nextButton, play = 60.dp, start = shuffleButton, end = repeatButton)
                }
            },
            moreHeight = if (preview) 112.dp else 0.dp, more = inlinePreview,
            panel = { m ->
                NowPlayingPanelSwitch(
                    panels.widePanel, modifier = m,
                    lyrics = { lm -> lyricsPanel(lm, WIDE_LYRICS_STYLE, WIDE_LYRICS_TOP_PADDING) },
                    upNext = { um -> upNextPanel(um.panelFade().padding(horizontal = PANEL_INSET), true) },
                    related = { rm -> relatedPanel(rm.panelFade().padding(horizontal = PANEL_INSET), true) },
                )
            },
            foot = { m ->
                Row(m, horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    OrbitVolume(orbitInk.ink)
                    NowPlayingFoot(footButtons(false), orbitInk, spread = false)
                }
            },
            // F (or a double click on the video) enters Cinema.
            modifier = Modifier.cinemaKey(enabled = musicVideo && !videoHidden) { cinema = true },
        )
    }

    // The phone: upright, the picture (or the panel an icon opened, under the song's small header) over the controls; on its side, beside
    // them.
    val phonePanel: (@Composable (Modifier) -> Unit)? = if (!panelOpen) null else { m ->
        Column(m) {
            NowPlayingHead(
                transport, orbitType, orbitInk, likeButton, { panels.panel = NowPlayingPanel.NONE },
                { MoreButton(moreItems(true), orbitType, orbitInk, overlay = repeatMenu) }, Modifier.fillMaxWidth().padding(start = PANEL_INSET, end = PANEL_INSET, bottom = 12.dp),
            )
            NowPlayingPanelSwitch(
                panels.panel, modifier = Modifier.weight(1f).fillMaxWidth(),
                lyrics = { lm -> lyricsPanel(lm.padding(horizontal = PANEL_INSET), if (landscape) LyricsStyle.Landscape else LyricsStyle.Portrait, PHONE_LYRICS_TOP_PADDING) },
                upNext = { um ->
                    Column(um) {
                        NowPlayingModes(
                            listOf(shuffleButton, repeatButton, CardButton(CosmoIcons.Endless, "Keep playing similar songs", onToggleAutoplay, on = autoplayEnabled, enabled = !controlsLocked)),
                            orbitInk, Modifier.padding(start = PANEL_INSET, end = PANEL_INSET, bottom = 6.dp),
                        )
                        upNextPanel(Modifier.weight(1f).fillMaxWidth().panelFade().padding(horizontal = PANEL_INSET), false)
                    }
                },
                related = { rm -> relatedPanel(rm.panelFade().padding(horizontal = PANEL_INSET), false) },
            )
        }
    }
    val phoneControls: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            NowPlayingSeek(transport, orbitType, orbitInk, cardQuality)
            NowPlayingButtons(transport, orbitInk, previousButton, nextButton, Modifier.padding(horizontal = 14.dp))
            if (inlineLyrics && !panelOpen && !landscape && windowHeight >= 620.dp && !lyricLines.isNullOrEmpty()) inlinePreview(Modifier.fillMaxWidth().height(112.dp))
            NowPlayingFoot(footButtons(true), orbitInk, Modifier.fillMaxWidth().padding(top = 12.dp))
        }
    }
    val phoneStatus: (@Composable (Modifier) -> Unit)? =
        if (activeChips(active, false, {}, {}, {}, {}, {}).isEmpty() && sleepTimer == null && repeatHold == null && bestPart == null) null
        else { m -> PhoneStatus(m) { statusChips(false) } }
    val phonePage: @Composable BoxScope.() -> Unit = {
        NowPlayingPhone(
            hazeState = playerHaze, sky = { m -> sky(m, 0.5f, 0.33f) }, grab = { NowPlayingGrab(orbitType, orbitInk) },
            media = { m -> pageMedia(m, true) }, panel = phonePanel, title = { m -> songTitle(m, true) }, controls = phoneControls, status = phoneStatus,
        )
    }
    val phoneLandscapePage: @Composable BoxScope.() -> Unit = {
        NowPlayingPhoneLandscape(
            hazeState = playerHaze, sky = { m -> sky(m, 0.25f, 0.5f) }, grab = { NowPlayingGrab(orbitType, orbitInk) },
            media = { m -> pageMedia(m, false) }, panel = phonePanel, title = { m -> songTitle(m, true) }, controls = phoneControls, status = phoneStatus,
        )
    }

    // The phone's picture-in-picture window is the app itself: the song's video alone, nothing else of the page.
    if (pip.active && !pip.manual && musicVideo) {
        NowPlayingPipPicture(canvas, isPlaying, videoAspect, { videoAspect = it }, { rendered = it }, remoteArt, modifier)
        return
    }
    CompositionLocalProvider(LocalCosmoColors provides colors, LocalOpenAudioDetails provides { sheets.details = true }) {
        Box(modifier.fillMaxSize()) {
            when (layout) {
                NowPlayingLayout.PORTRAIT -> phonePage()
                NowPlayingLayout.LANDSCAPE -> phoneLandscapePage()
                NowPlayingLayout.WIDE -> widePage()
            }
            if (cinemaShown) {
                NowPlayingCinema(
                    canvas = canvas, isPlaying = isPlaying, aspect = videoAspect, onAspect = { videoAspect = it },
                    reveal = reveal, onRenderedChanged = { rendered = it }, coverUrl = remoteArt, t = transport, onSeek = onSeek,
                    hasPrevious = controlsLocked || hasPrevious || pastRestartPoint, hasNext = controlsLocked || hasNext, onLeave = leaveCinema,
                    pictureInPicture = enterPip?.let { enter -> { leaveCinema(); enter() } },
                )
            }
            if (chooseVideoOpen) ChooseVideoSheet(song, canvas?.takeIf { musicVideo }?.videoId, playerHaze, onPick = { id, choice ->
                PlayerPlatform.host.forgetCanvas(song)
                CanvasVideoPicks.set(song.title, song.artist, id, choice)
                if (id != CanvasVideoPicks.NO_VIDEO) {
                    leavePip()
                    videoHidden = false
                }
                chooseVideoOpen = false
            }, onWatch = if (modeLinks == null || blockedByMobileData) null else { choice ->
                chooseVideoOpen = false
                openRecording(choice.videoId, choice.title, choice.channel.ifBlank { song.artist })
            }) { chooseVideoOpen = false }
            if (videoHelp) {
                val manualPick = pick
                val reason = when {
                    !openCanvasOn -> "OpenCanvas is off."
                    !prefetchCanvasEnabled -> "Animated canvas is off. Enable it in Playback settings to show music videos."
                    blockedByMobileData -> "Music video playback is disabled on this metered connection."
                    manualPick == CanvasVideoPicks.NO_VIDEO -> "You chose to keep this song on its cover."
                    betweenScenes -> "This part of the song has no matching footage. The cover appears while the song continues."
                    else -> lookup?.message ?: "Video lookup has not provided a result for this version."
                }
                com.cosmotune.ui.sheets.CosmoAlertDialog(onDismissRequest = { videoHelp = false },
                    title = "Music video", message = reason,
                    confirmLabel = "Choose video".takeIf { openCanvasOn }, onConfirm = { videoHelp = false; chooseVideoOpen = true },
                    dismissLabel = "Close",
                    content = {
                        if (openSelected != null) {
                            androidx.compose.material3.TextButton(onClick = {
                                videoHelp = false
                                openSelected()
                            }) { androidx.compose.material3.Text("Play in Video mode", color = orbitInk.ink) }
                        }
                        if (openCanvasOn && prefetchCanvasEnabled && !blockedByMobileData && manualPick != CanvasVideoPicks.NO_VIDEO) {
                            androidx.compose.material3.TextButton(onClick = {
                                PlayerPlatform.host.forgetCanvas(song)
                                CanvasVideoPicks.retryLookup(song.title, song.artist)
                                if (selectedId != null) videoHidden = false
                                videoHelp = false
                            }) { androidx.compose.material3.Text("Retry lookup", color = orbitInk.ink) }
                        }
                    },
                )
            }
            NowPlayingSheets(
                song = song, flags = sheets, hazeState = playerHaze, accountName = accountName, isPlaying = isPlaying,
                lyricsSource = lyricSource, lyricsProviderStates = lyricsProviderStates, onSelectLyricsProvider = onSelectLyricsProvider,
                lyrics = lyricLines, ownLyricsFrom = ownLyrics?.let { it.from.orEmpty() }, durationMs = durationMs,
                livePositionMs = { livePlayheadMs(position, isPlaying) }, onSeek = onSeek, onPlayPause = onPlayPause,
                lyricsOffsetOpen = lyricsOffsetOpen, onDismissLyricsOffset = onDismissLyricsOffset, onListenTogether = onListenTogether,
            )
            // After the sheets: back reaches the card, then the pick, before any of them.
            CosmoLyricShareHost(lyricShare, playerHaze)
            // "Lyrics removed · Undo" stands at the foot of the player (the shell's own sits under it, behind the page).
            com.cosmotune.ui.orbit.OrbitUndoHost(com.cosmotune.ui.orbit.LocalOrbitUndo.current, Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 16.dp).testTag("nowplaying:lyrics:undo"))
        }
    }
}

/** Where the first line of the phone's lyrics starts: their panel already sits under the top row. */
private val PHONE_LYRICS_TOP_PADDING = 8.dp

/**
 * The wide page's lyrics (board section 3): title-m, the line being sung a little larger and in wide Archivo (the lyrics board's
 * Orbit Read), the others in the text face, the sung ones smaller.
 */
private val WIDE_LYRICS_STYLE = LyricsStyle(TypeScale.TITLE_L, 1.16f, 0.9f)

/** The wide column starts at the top of the media, so the list needs only a little air at its top. */
private val WIDE_LYRICS_TOP_PADDING = 8.dp

/** How long a panel takes to fade in or out. */
internal const val PANEL_FADE_MS = 240

/**
 * Whether this device is in a Listen Together party, as it changes and only then: the party's own state is replaced on every
 * heartbeat, none of which moves this answer, and a read of the whole state would recompose the screen with each one.
 */
@Composable
private fun rememberInParty(): Boolean {
    val inParty = remember { PlayerPlatform.host.party.map { it.inParty }.distinctUntilChanged() }
    return inParty.collectAsStateWithLifecycle(initialValue = PlayerPlatform.host.party.value.inParty).value
}

/**
 * The action of "Watch the music video" for the song that plays, or null when there is none ([musicVideoLink]): Video mode is
 * available (its host provides [LocalModeLinks]), and [canvas] is a music video that OpenCanvas found and that follows the song
 * (an id and a map). Decided once per canvas; the playhead is read when it is chosen, so the video opens at the song's moment
 * then and nothing here recomposes with the position.
 */
@Composable
internal fun rememberWatchMusicVideo(song: Song, canvas: CanvasArtwork?, position: PlaybackPosition, playing: Boolean): (() -> Unit)? {
    val links = LocalModeLinks.current
    val transport = com.cosmotune.ui.modes.LocalSongVideoTransport.current
    val timings by com.cosmotune.settings.Extras.settings.videoTimings.collectAsStateWithLifecycle()
    val timing = canvas?.videoId?.let { timings[it] } ?: 0L
    return remember(links, canvas, song, position, playing, timing, transport) {
        musicVideoLink(links, canvas, song.title, song.artist, song.videoId, timing, playing, transport) {
            livePlayheadMs(position, playing)
        }
    }
}

/**
 * Which panel is open: the lyrics, Up next or Related (or none, on the phone), restored from the last-screen setting when the
 * player opens and written back when it changes (Related is kept as the main screen).
 */
@Stable
internal class NowPlayingPanels(restored: LastPlayerScreen) {
    var panel by mutableStateOf(
        when (restored) {
            LastPlayerScreen.LYRICS -> NowPlayingPanel.LYRICS
            LastPlayerScreen.QUEUE -> NowPlayingPanel.UP_NEXT
            else -> NowPlayingPanel.NONE
        },
    )

    val lyricsOpen: Boolean get() = panel == NowPlayingPanel.LYRICS
    val queueOpen: Boolean get() = panel == NowPlayingPanel.UP_NEXT
    val relatedOpen: Boolean get() = panel == NowPlayingPanel.RELATED

    /** What to remember as the last screen. */
    val screen: LastPlayerScreen
        get() = when (panel) {
            NowPlayingPanel.LYRICS -> LastPlayerScreen.LYRICS
            NowPlayingPanel.UP_NEXT -> LastPlayerScreen.QUEUE
            else -> LastPlayerScreen.MAIN
        }

    /** The wide page always shows one: the lyrics unless another is chosen. */
    val widePanel: NowPlayingPanel get() = if (panel == NowPlayingPanel.NONE) NowPlayingPanel.LYRICS else panel

    fun openQueue() { panel = NowPlayingPanel.UP_NEXT }
    fun closeLyrics() { if (lyricsOpen) panel = NowPlayingPanel.NONE }
    fun closeQueue() { if (queueOpen) panel = NowPlayingPanel.NONE }
    fun closeRelated() { if (relatedOpen) panel = NowPlayingPanel.NONE }
}

/** Which of the player's own sheets is up. */
@Stable
internal class NowPlayingSheetFlags {
    var output by mutableStateOf(false)
    var providers by mutableStateOf(false)
    var details by mutableStateOf(false)
    var pipeline by mutableStateOf(false)
    var cast by mutableStateOf(false)
    var members by mutableStateOf(false)
    var lyricsSearch by mutableStateOf(false)
    var lyricsEditor by mutableStateOf(false)
}

/**
 * The drawers and dialogs the player raises over itself, each over [hazeState] (the page's ground and video): the audio output
 * drawer (with the pipeline and the cast picker it opens), the lyrics provider chooser, the Listen Together members and the
 * lyrics offset. The old ones, called as the old screen calls them. Back closes the topmost one first: a later registration
 * is the one back reaches first, so the order here is the order of `NowPlayingScreen.kt:1022-1053`, with the lyrics and the
 * queue (registered before this) under all of them.
 */
@Composable
private fun NowPlayingSheets(
    song: Song,
    flags: NowPlayingSheetFlags,
    hazeState: HazeState,
    accountName: String?,
    isPlaying: Boolean,
    lyricsSource: LyricsSource?,
    lyricsProviderStates: Map<LyricsSource, LyricsProviderState>,
    onSelectLyricsProvider: (LyricsSource) -> Unit,
    lyrics: List<LyricLine>?,
    ownLyricsFrom: String?,
    durationMs: Long,
    livePositionMs: () -> Long,
    onSeek: (Long) -> Unit,
    onPlayPause: () -> Unit,
    lyricsOffsetOpen: Boolean,
    onDismissLyricsOffset: () -> Unit,
    onListenTogether: () -> Unit,
) {
    val undo = com.cosmotune.ui.orbit.LocalOrbitUndo.current
    PlayerBackHandler(enabled = flags.output) { flags.output = false }
    PlayerBackHandler(enabled = flags.providers) { flags.providers = false }
    PlayerBackHandler(enabled = flags.lyricsSearch) { flags.lyricsSearch = false }
    PlayerBackHandler(enabled = flags.lyricsEditor) { flags.lyricsEditor = false }
    PlayerBackHandler(enabled = flags.members) { flags.members = false }
    PlayerBackHandler(enabled = flags.details) { flags.details = false }
    PlayerBackHandler(enabled = flags.pipeline) { flags.pipeline = false }
    PlayerBackHandler(enabled = flags.cast) { flags.cast = false }
    PlayerBackHandler(enabled = lyricsOffsetOpen, onBack = onDismissLyricsOffset)
    if (flags.output) {
        AudioOutputSheet(
            hazeState = hazeState,
            accountName = accountName,
            onDismiss = { flags.output = false },
            onOpenPipeline = { flags.pipeline = true },
            onOpenCast = { flags.cast = true },
        )
    }
    if (flags.providers) {
        LyricsProviderSheet(
            hazeState = hazeState,
            currentSource = lyricsSource,
            states = lyricsProviderStates,
            onSelect = onSelectLyricsProvider,
            onDismiss = { flags.providers = false },
            ownLyricsFrom = ownLyricsFrom,
            onSearch = { flags.providers = false; flags.lyricsSearch = true },
            onEdit = { flags.providers = false; flags.lyricsEditor = true },
            onRemoveOwn = { OwnLyrics.remove(song.videoId) },
            onRemoveLyrics = if (ownLyricsFrom == null && lyricsSource == null) null else ({
                val shown = if (ownLyricsFrom != null) LyricsSource.OWN else lyricsSource
                LyricsBlocks.removeShown(song.videoId, shown)?.let { restore -> undo?.show("Lyrics removed", restore) }
            }),
        )
    }
    if (flags.lyricsSearch) {
        LyricsSearchSheet(
            hazeState = hazeState, title = song.title, artist = song.artist, durationMs = durationMs,
            onPick = { hit ->
                OwnLyrics.save(song.videoId, hit.lines, from = "LRCLIB")
                flags.lyricsSearch = false
            },
            onDismiss = { flags.lyricsSearch = false },
        )
    }
    if (flags.lyricsEditor) {
        LyricsEditorSheet(
            hazeState = hazeState, initial = lyrics, durationMs = durationMs, isPlaying = isPlaying,
            livePositionMs = livePositionMs, onSeek = onSeek, onPlayPause = onPlayPause,
            onSave = { lines -> OwnLyrics.save(song.videoId, lines) },
            onDismiss = { flags.lyricsEditor = false },
        )
    }
    if (flags.details) {
        AudioDetailsSheet(song, hazeState, onDismiss = { flags.details = false },
            onPipeline = { flags.details = false; flags.pipeline = true })
    }
    if (flags.pipeline) {
        AudioPipelineDialog(hazeState = hazeState, isPlaying = isPlaying, onDismiss = { flags.pipeline = false })
    }
    if (flags.cast) {
        PlayerPlatform.host.CastDialog(hazeState = hazeState, onDismiss = { flags.cast = false })
    }
    if (flags.members) {
        ListenTogetherMembersSheet(
            hazeState = hazeState,
            onDismiss = { flags.members = false },
            onManage = {
                flags.members = false
                onListenTogether()
            },
        )
    }
    if (lyricsOffsetOpen) {
        LyricsOffsetSheet(hazeState = hazeState, onDismiss = onDismissLyricsOffset)
    }
}

/** "Repeat off", "Repeat all", "Repeat one", for the button and the menu. */
internal fun repeatLabel(mode: Int): String = when (mode) {
    RepeatModes.OFF -> "Repeat off"
    RepeatModes.ONE -> "Repeat one"
    else -> "Repeat all"
}

/** Where the music comes from, for the top row's "FROM ·": who queued it in a party, the radio, the source, the album or the queue. */
@Composable
internal fun nowPlayingSource(song: Song, playedBy: String?): String =
    playedBy?.let { stringResource(Res.string.played_by, it) }
        ?: song.radioName?.let { stringResource(Res.string.playing_radio, it) }
        ?: song.playbackSource?.takeIf { it.isNotBlank() }
        ?: song.albumName?.takeIf { it.isNotBlank() }
        ?: stringResource(Res.string.queue)

/**
 * F enters Cinema ([onCinema]) on a page that has the keyboard: the page takes focus when it opens, so the key reaches it even
 * when nothing on it was clicked.
 */
@Composable
private fun Modifier.cinemaKey(enabled: Boolean, onCinema: () -> Unit): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    return focusRequester(focus).focusable().onKeyEvent { event ->
        if (enabled && event.type == KeyEventType.KeyDown && event.key == Key.F && !event.isCtrlPressed && !event.isMetaPressed && !event.isAltPressed) { onCinema(); true } else false
    }
}

/**
 * Whether the song's video keeps the screen on: while it shows ([videoShowing]) and play is wanted, which is while it plays
 * ([isPlaying]) and while it waits to play ([isLoading]: buffering after play was pressed, or a party waiting to start). A
 * paused video lets the screen sleep.
 */
internal fun nowPlayingVideoKeepsScreenOn(videoShowing: Boolean, isPlaying: Boolean, isLoading: Boolean): Boolean =
    videoShowing && (isPlaying || isLoading)
