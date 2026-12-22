package com.cosmotune.music.ui.tv.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.cosmotune.music.ui.tv.components.TvActivityIndicator
import com.cosmotune.music.ui.tv.components.TvArtwork
import com.cosmotune.music.ui.tv.components.TvButton
import com.cosmotune.music.ui.tv.components.TvDialog
import com.cosmotune.music.ui.tv.components.TvDialogList
import com.cosmotune.music.ui.tv.components.TvListRow
import com.cosmotune.music.ui.tv.components.tvFocusRing
import com.cosmotune.music.ui.tv.components.tvInitialFocus
import com.cosmotune.music.ui.tv.theme.TvDimensions
import com.cosmotune.music.ui.tv.theme.TvGlass
import com.cosmotune.music.ui.tv.theme.TvType
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitPlayButton
import com.cosmotune.ui.orbit.OrbitRoundButton
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import com.cosmotune.ui.pip.PipOwner
import com.cosmotune.ui.pip.rememberPip
import com.cosmotune.ui.watch.LocalWatchRepository
import com.cosmotune.ui.watch.channelAfter
import com.cosmotune.ui.watch.rememberWatchPip
import com.cosmotune.watch.ChannelFilter
import com.cosmotune.watch.model.Channel
import com.cosmotune.ui.watch.WatchBackend
import com.cosmotune.ui.watch.WatchEngineSubtitles
import kotlinx.coroutines.launch
import com.cosmotune.ui.watch.WatchNav
import com.cosmotune.ui.watch.WatchPlayback
import com.cosmotune.ui.watch.WatchRoute
import com.cosmotune.ui.watch.WatchSourcesMenu
import com.cosmotune.ui.watch.WatchSurfaceScale
import com.cosmotune.ui.watch.WatchTab
import com.cosmotune.watch.LiveNowItem
import com.cosmotune.watch.LiveShift
import com.cosmotune.watch.liveAlternatives
import com.cosmotune.watch.WATCH_SKIP_MS
import com.cosmotune.watch.detail
import com.cosmotune.watch.WatchPlayer
import com.cosmotune.watch.WatchPlayerState
import com.cosmotune.watch.WatchPlayerStatus
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.AudioTrack
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.plugin.BuiltInPlugins
import com.cosmotune.watch.watchAudio
import com.cosmotune.watch.watchLanguageLabel
import com.cosmotune.watch.watchQuality
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** How long the film card stays up after the last press while the film plays. */
private const val CARD_MS = 5_000L

/**
 * Watch's player on the TV: the picture fills the screen (Watch's Media3 surface from [WatchPlayback]) and the film card comes up
 * over its foot only when asked. With the card down the remote drives the film: centre plays and pauses, left and right seek
 * by 30 seconds, and up brings up the card (focus on its play button); the play and media keys work at any time. The card has
 * back and forward, Sources, Audio, Subtitles and the screen (Whole or Fill), and goes again five seconds after the last press while
 * the film plays. Back hides the visible card before leaving the player. The route's target is opened unless
 * the room already holds it, and stopped when the player goes.
 */
@Composable
internal fun TvWatchPlayer(route: WatchRoute.Play, playback: WatchPlayback?, modifier: Modifier = Modifier) {
    if (playback == null) {
        TvWatchPlayerMessage(
            title = "The player is not ready",
            body = "Watch's player could not start on this TV.",
            modifier = modifier,
        )
        return
    }
    val player = playback.player
    LaunchedEffect(route) { if (!route.attached && !playback.roomHolds(route.target.key)) player.open(route.target, route.summary, route.stream) }
    DisposableEffect(player, route) {
        onDispose {
            val key = player.state.value.target?.key ?: route.target.key
            if (!route.attached && !playback.roomHolds(key)) player.stop()
        }
    }
    // Home on the remote (the app going to the background) pauses the film rather than leaving it playing behind the launcher.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, player) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) player.engine.pause() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val state by player.state.collectAsState()
    if (state.embedded && state.stream?.protocol == com.cosmotune.watch.model.StreamProtocol.PLEX_WEB) {
        com.cosmotune.ui.watch.PlexPlayerPage(state, player, modifier)
        return
    }
    val embedded = playback.embedded
    if (state.embedded && embedded != null) {
        TvEmbeddedWatchPlayer(state, player, embedded, modifier)
        return
    }
    val snapshot by player.engine.snapshot.collectAsState()
    val playing = snapshot.playing
    val durationMs = state.durationMs.takeIf { it > 0 } ?: snapshot.durationMs
    var scale by remember { mutableStateOf(WatchSurfaceScale.FIT) }
    var cardUp by remember(route.target.key) { mutableStateOf(true) }
    var stir by remember { mutableIntStateOf(0) }
    var menu by remember(state.target?.key) { mutableStateOf<TvWatchMenu?>(null) }
    var flash by remember { mutableStateOf<TvFlash?>(null) }
    var flashTick by remember { mutableIntStateOf(0) }
    var seekNote by remember { mutableStateOf<String?>(null) }
    var seekTick by remember { mutableIntStateOf(0) }
    val stage = remember { FocusRequester() }
    val playFocus = remember { FocusRequester() }
    val sourceFocus = remember { FocusRequester() }
    var returnToSource by remember(state.target?.key) { mutableStateOf(false) }
    val failed = state.status == WatchPlayerStatus.NOT_FOUND || state.status == WatchPlayerStatus.ERROR
    val countingDown = state.nextEpisode != null && (state.nextEpisodeInMs != null || state.stillWatching)
    BackHandler(enabled = cardUp && menu == null && !failed) { cardUp = false }

    val playPause: () -> Unit = { if (player.engine.snapshot.value.playing) player.engine.pause() else player.engine.play() }
    val currentTarget = state.target ?: route.target
    val roomActive = route.attached || playback.roomHolds(currentTarget.key)
    val retry: (() -> Unit)? = if (roomActive) null else ({
        val current = player.state.value
        val target = current.target ?: route.target
        val start = if (target is PlayTarget.Live) 0L else player.engine.positionMs().takeIf { it > 0 }
        // Autoplay advances the engine in place. Never reopen the first episode or pass its URL to the next one.
        player.open(target, current.summary ?: route.summary, current.tvRetryStream(route), startMs = start)
    })
    val repository = LocalWatchRepository.current ?: WatchBackend.repository
    val subtitleScope = androidx.compose.runtime.rememberCoroutineScope()
    // Picture-in-picture (Home on the remote, or the card's button): the picture alone in the system's small window, with play and
    // pause and, for an episode the next one, for a channel the next in its playlist. Closing it pauses the film.
    val pip = rememberPip(PipOwner.WATCH)
    val liveChannel = (currentTarget as? PlayTarget.Live)?.channel
    val playlist by produceState(emptyList<Channel>(), repository, liveChannel?.pluginId) {
        value = emptyList()
        if (liveChannel != null) value = runCatching {
            repository.channels(ChannelFilter(pluginId = liveChannel.pluginId, webcams = liveChannel.pluginId == BuiltInPlugins.WEBCAMS))
        }.getOrDefault(emptyList())
    }
    val nextChannel = remember(playlist, liveChannel?.key) { liveChannel?.let { channelAfter(playlist, it.key) } }
    val nextEpisode = if (!roomActive && state.nextEpisode != null) player::playNextEpisode else null
    rememberWatchPip(pip, player, state, playing, snapshot.videoWidth, snapshot.videoHeight, local = true,
        nextChannel = nextChannel?.let { next -> { WatchNav.playChannel(next) } }, surface = playback.surface)
    val seekBy: (Long) -> Unit = { delta ->
        val to = (player.positionMs() + delta).coerceAtLeast(0L).let { if (durationMs > 0) it.coerceAtMost(durationMs) else it }
        player.seekTo(to)
        seekNote = (if (delta < 0) "− ${-delta / 1000} s" else "+ ${delta / 1000} s") + ", " + clock(to)
        seekTick++
    }

    // The card goes a while after the last press, while the film plays and nothing on it needs an answer.
    LaunchedEffect(cardUp, stir, playing, menu, countingDown, failed) {
        if (cardUp && playing && menu == null && !countingDown && !failed) {
            delay(CARD_MS)
            cardUp = false
        }
    }
    LaunchedEffect(countingDown) { if (countingDown) cardUp = true }
    // Focus follows the card: its play button while it is up, the picture (which takes the remote's keys) while it is down.
    LaunchedEffect(cardUp, failed, pip.active, countingDown, menu == TvWatchMenu.SOURCES) {
        if (menu == TvWatchMenu.SOURCES) {
            returnToSource = true
            return@LaunchedEffect
        }
        delay(16)
        val restore = returnToSource
        returnToSource = false
        if (pip.active || countingDown && cardUp) return@LaunchedEffect
        if (restore && (cardUp || failed) && runCatching { sourceFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        if (failed) return@LaunchedEffect
        runCatching { if (cardUp) playFocus.requestFocus() else stage.requestFocus() }
    }

    val keys = Modifier.onPreviewKeyEvent { e ->
        stir++
        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (e.key) {
            Key.MediaPlayPause -> { playPause(); true }
            Key.MediaPlay -> { player.engine.play(); true }
            Key.MediaPause -> { player.engine.pause(); true }
            Key.MediaRewind -> { if (!state.isLive || LiveShift.canShift(durationMs)) seekBy(-WATCH_SKIP_MS); true }
            Key.MediaFastForward -> { if (!state.isLive || LiveShift.canShift(durationMs)) seekBy(WATCH_SKIP_MS); true }
            Key.ChannelUp, Key.ChannelDown -> {
                if (roomActive || liveChannel == null) return@onPreviewKeyEvent false
                val channel = if (e.key == Key.ChannelUp) nextChannel else channelAfter(playlist.asReversed(), liveChannel.key)
                if (channel == null) menu = TvWatchMenu.CHANNELS else WatchNav.playChannel(channel)
                true
            }
            Key.MediaNext -> when {
                !roomActive && nextChannel != null -> { WatchNav.playChannel(nextChannel); true }
                nextEpisode != null -> { nextEpisode(); true }
                else -> false
            }
            else -> if (cardUp || failed) false else tvWatchStageKey(e.key, state.isLive, onPlayPause = {
                playPause()
                flash = if (player.engine.snapshot.value.playing) TvFlash.Pause else TvFlash.Play
                flashTick++
            }, onSeek = seekBy, onCard = { cardUp = true })
        }
    }

    if (pip.active) {
        // In picture-in-picture the window is the picture alone: no card, no notes, nothing over it.
        androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxSize().background(Color.Black)) {
            // A new window size gets a new surface (a SurfaceView can keep its old place and size when only its boxes change).
            androidx.compose.runtime.key(maxWidth, maxHeight) { playback.surface(scale, Modifier.fillMaxSize()) }
        }
        return
    }
    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .then(keys)
            // The player holds the remote: focus never wanders out to the chips behind it; Back leaves.
            .focusProperties { onExit = { cancelFocusChange() } }
            .focusGroup(),
    ) {
        val summary = state.summary ?: route.summary
        val still = summary?.backdropUrl ?: summary?.posterUrl
        if (still != null && !playing && state.status != WatchPlayerStatus.PAUSED) {
            TvArtwork(url = still, shape = RectangleShape, px = 1280, modifier = Modifier.fillMaxSize())
        }
        playback.surface(scale, Modifier.fillMaxSize())
        // The subtitles, in the viewer's look (the engine hands its cues to the app).
        val watchPreferences by repository.preferences.collectAsState()
        WatchEngineSubtitles(player.engine, watchPreferences.subtitles)
        LaunchedEffect(player, watchPreferences.sound) { player.setSoundMix(watchPreferences.sound) }
        LaunchedEffect(player, watchPreferences.softwareDecoding) { player.setSoftwareDecoding(watchPreferences.softwareDecoding) }
        LaunchedEffect(player, watchPreferences.picture) { player.engine.setPictureFilter(watchPreferences.picture) }
        // The picture takes focus while the card is down, so the remote's keys reach [keys].
        Box(Modifier.fillMaxSize().focusRequester(stage).focusable(enabled = !cardUp && !failed).pointerInput(failed) {
            if (!failed) detectTapGestures { cardUp = !cardUp }
        })

        when {
            failed -> TvWatchPlayerMessage(
                title = state.externalService?.let { "Available on $it" } ?: if (state.status == WatchPlayerStatus.NOT_FOUND) "No playable sources" else "This source couldn’t play",
                body = state.error ?: "Retry or check your providers in Plugins.",
                action = "Retry".takeIf { retry != null && state.externalService == null },
                onAction = retry,
                onSources = if (state.sources != null || state.streams.isNotEmpty()) ({ menu = TvWatchMenu.SOURCES }) else null,
                sourceModifier = Modifier.focusRequester(sourceFocus),
                onGuide = if (liveChannel != null) ({ menu = TvWatchMenu.CHANNELS }) else null,
                showPlugins = true,
            )
            state.status == WatchPlayerStatus.IDLE || state.status == WatchPlayerStatus.RESOLVING ||
                state.status == WatchPlayerStatus.LOADING || state.status == WatchPlayerStatus.BUFFERING -> Column(
                Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                TvActivityIndicator(size = 36.dp)
                Text(
                    if (state.status == WatchPlayerStatus.BUFFERING) "Buffering" else if (state.status == WatchPlayerStatus.LOADING) "Loading source" else "Finding sources",
                    style = TvType.Callout, color = TvGlass.TextSecondary, modifier = Modifier.padding(top = 14.dp),
                )
            }
            else -> Unit
        }

        TvFlashGlyph(flash, flashTick, Modifier.align(Alignment.BottomCenter))
        TvSeekNote(seekNote, seekTick, Modifier.align(if (cardUp) Alignment.Center else Alignment.BottomCenter))

        // The time of day, top right, while the card is up (CloudStream's player clock).
        if (cardUp && !failed) TvPlayerClock(Modifier.align(Alignment.TopEnd).padding(top = 28.dp, end = TvDimensions.SafeMarginHorizontal))

        AnimatedVisibility(
            visible = cardUp && !failed,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(200)) + slideInVertically(tween(260)) { it / 4 },
            exit = ExitTransition.None,
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(0f to Color.Transparent, 0.36f to Color.Black.copy(alpha = 0.76f), 1f to Color.Black.copy(alpha = 0.96f)))
                    .padding(start = TvDimensions.SafeMarginHorizontal, end = TvDimensions.SafeMarginHorizontal, top = 62.dp, bottom = 16.dp),
            ) {
                if (countingDown) TvNextEpisode(state, player)
                TvFilmCard(
                    state = state,
                    route = route,
                    player = player,
                    playing = playing,
                    durationMs = durationMs,
                    seekTick = seekTick,
                    playFocus = playFocus,
                    sourceFocus = sourceFocus,
                    onPlayPause = playPause,
                    onSeek = seekBy,
                    onMenu = { menu = it },
                    onLive = retry,
                    onNext = nextEpisode?.takeUnless { countingDown },
                    onFullScreen = { cardUp = false },
                    onPip = if (pip.supported) ({ pip.enter(); Unit }) else null,
                )
            }
        }
    }

    when (menu) {
        TvWatchMenu.SOURCES -> WatchSourcesMenu(
            open = true, dismiss = { menu = null }, state = state,
            fonts = orbitFonts(), look = orbitLook(),
            switch = player::switchStream,
            retrySources = player::retrySources,
        )
        TvWatchMenu.AUDIO -> TvDialog(onDismissRequest = { menu = null }, title = "Audio", width = 520.dp) {
            TvPlayerRows {
                val selectedAudio = state.audioTracks.firstOrNull { it.selected } ?: state.audioTracks.firstOrNull()
                state.audioTracks.forEach { t ->
                    TvListRow(
                        title = t.tvAudioName(),
                        subtitle = listOfNotNull(t.codec?.takeIf(String::isNotBlank), t.channels?.takeIf { it > 0 }?.let { "$it ch" })
                            .joinToString(" · ").ifBlank { null },
                        value = if (t.selected) "On" else null,
                        onClick = { menu = null; player.selectAudio(t.trackId) },
                        modifier = Modifier.tvInitialFocus(t == selectedAudio),
                    )
                }
                val sound = repository.preferences.collectAsState().value.sound
                com.cosmotune.watch.WatchSoundChoice.all.forEach { choice ->
                    TvListRow(
                        title = choice.label,
                        subtitle = choice.detail,
                        value = if (choice.mix == sound) "On" else null,
                        onClick = { menu = null; subtitleScope.launch { repository.setPreferences(repository.preferences.value.copy(sound = choice.mix)) } },
                        modifier = Modifier.tvInitialFocus(selectedAudio == null && choice.mix == sound),
                    )
                }
            }
        }
        TvWatchMenu.SUBTITLES -> TvDialog(onDismissRequest = { menu = null }, title = "Subtitles", width = 560.dp) {
            TvPlayerRows {
                TvListRow(
                    title = "Off",
                    value = if (state.selectedSubtitleId == null) "On" else null,
                    onClick = { menu = null; player.selectSubtitle(null) },
                    modifier = Modifier.tvInitialFocus(state.subtitles.none { it.id == state.selectedSubtitleId }),
                )
                state.subtitles.forEach { s ->
                    TvListRow(
                        title = s.label,
                        subtitle = listOfNotNull(s.sourceLabel, if (s.hearingImpaired) "SDH" else null).joinToString(", "),
                        value = if (s.id == state.selectedSubtitleId) "On" else null,
                        onClick = { menu = null; player.selectSubtitle(s.id) },
                        modifier = Modifier.tvInitialFocus(s.id == state.selectedSubtitleId),
                    )
                }
                TvListRow(title = "Find more subtitles", subtitle = "OpenSubtitles and your subtitle plugins", onClick = { menu = null; player.searchSubtitles() })
                // The look, a step at a time with the remote (the full editor is in Watch settings on the phone and computer).
                val look = repository.preferences.collectAsState().value.subtitles
                fun keep(style: com.cosmotune.watch.WatchSubtitleStyle) = subtitleScope.launch {
                    repository.setPreferences(repository.preferences.value.copy(subtitles = style))
                }
                TvListRow(title = "Subtitle size", value = "${look.sizePercent}%", onClick = {
                    val sizes = com.cosmotune.watch.WatchSubtitleStyle.SIZES
                    keep(look.copy(sizePercent = sizes[(sizes.indexOf(look.sizePercent) + 1).mod(sizes.size)]))
                })
                TvListRow(title = "Subtitle colour", value = look.colour.label, onClick = {
                    val colours = com.cosmotune.watch.SubtitleColour.entries
                    keep(look.copy(colour = colours[(look.colour.ordinal + 1) % colours.size]))
                })
                TvListRow(title = "Behind the words", value = look.background.label, onClick = {
                    val backs = com.cosmotune.watch.SubtitleBackground.entries
                    keep(look.copy(background = backs[(look.background.ordinal + 1) % backs.size]))
                })
                TvListRow(title = "Subtitle height", value = "${look.liftPercent}%", onClick = {
                    val lifts = com.cosmotune.watch.WatchSubtitleStyle.LIFTS
                    keep(look.copy(liftPercent = lifts[(lifts.indexOf(look.liftPercent) + 1).mod(lifts.size)]))
                })
                if (state.selectedSubtitleId != null) {
                    TvListRow(title = "Earlier by 0.5 s", value = "%+.1f s".format(state.subtitleDelayMs / 1000f), onClick = { player.setSubtitleDelay(state.subtitleDelayMs - 500) })
                    TvListRow(title = "Later by 0.5 s", onClick = { player.setSubtitleDelay(state.subtitleDelayMs + 500) })
                    if (player.canAutoSync()) TvListRow(title = "Sync automatically", subtitle = state.subtitleSync.detail(),
                        onClick = { if (state.subtitleSync != com.cosmotune.watch.SubtitleSyncState.Listening) player.autoSyncSubtitles() })
                }
            }
        }
        TvWatchMenu.SCREEN -> TvDialog(onDismissRequest = { menu = null }, title = "Picture size", width = 480.dp) {
            TvPlayerRows {
                TvListRow(title = "Fit", subtitle = "Shows the full picture", value = if (scale == WatchSurfaceScale.FIT) "On" else null,
                    onClick = { menu = null; scale = WatchSurfaceScale.FIT }, modifier = Modifier.tvInitialFocus(scale == WatchSurfaceScale.FIT))
                TvListRow(title = "Fill", subtitle = "Fills the screen, cuts the edges", value = if (scale == WatchSurfaceScale.CROP) "On" else null,
                    onClick = { menu = null; scale = WatchSurfaceScale.CROP }, modifier = Modifier.tvInitialFocus(scale == WatchSurfaceScale.CROP))
                val picture = repository.preferences.collectAsState().value.picture
                com.cosmotune.watch.WatchPictureChoice.of(player.engine).forEach { choice ->
                    TvListRow(title = choice.label, subtitle = choice.detail, value = if (picture == choice.filter) "On" else null,
                        onClick = { subtitleScope.launch { repository.setPreferences(repository.preferences.value.copy(picture = choice.filter)) } })
                }
            }
        }
        TvWatchMenu.CHANNELS -> TvChannelGuide(liveChannel, dismiss = { menu = null })
        null -> Unit
    }
}

@Composable
private fun TvPlayerRows(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    TvDialogList(
        Modifier.heightIn(max = (LocalConfiguration.current.screenHeightDp * 0.65f).dp)
            .verticalScroll(rememberScrollState()).padding(10.dp),
        content = content,
    )
}

private enum class TvWatchMenu { SOURCES, AUDIO, SUBTITLES, SCREEN, CHANNELS }

internal fun WatchPlayerState.tvRetryStream(route: WatchRoute.Play): Stream? =
    stream ?: route.stream?.takeIf { target == null || target?.key == route.target.key }

/** One jump back to the full guide, followed by other channels from the repository and their real programme times. */
@Composable
private fun TvChannelGuide(channel: Channel?, dismiss: () -> Unit) {
    val repository = LocalWatchRepository.current ?: WatchBackend.repository
    val cameras = channel?.pluginId == BuiltInPlugins.WEBCAMS
    val guideFocus = remember { FocusRequester() }
    var attempt by remember(channel) { mutableIntStateOf(0) }
    val result by produceState<Result<List<LiveNowItem>>?>(null, channel, repository, attempt) {
        value = null
        value = try {
            Result.success(if (channel == null) emptyList() else repository.liveAlternatives(channel, 20))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    TvDialog(onDismissRequest = dismiss, title = if (cameras) "Webcams" else "Channels", width = 560.dp) {
        TvPlayerRows {
            TvListRow(
                title = "Open the live guide",
                subtitle = channel?.name,
                modifier = Modifier.focusRequester(guideFocus).tvInitialFocus(),
                onClick = { dismiss(); WatchNav.go(WatchTab.LIVE) },
            )
            val rows = result?.getOrNull()
            when {
                result == null -> TvActivityIndicator(size = 32.dp, modifier = Modifier.align(Alignment.CenterHorizontally))
                rows.isNullOrEmpty() -> TvListRow(
                    title = if (rows == null) "Couldn’t load channels" else "No other channels available",
                    value = "Retry", onClick = { guideFocus.requestFocus(); attempt++ },
                )
                else -> rows.forEach { row ->
                    val details = if (cameras) row.channel.countries.joinToString(", ") { it.uppercase() }
                    else listOfNotNull(
                        row.now?.let { "${hourMinute(it.startMs)} – ${hourMinute(it.stopMs)}  ${it.title}" }
                            ?: "No current programme listed",
                        row.next?.let { "Next  ${hourMinute(it.startMs)}  ${it.title}" },
                    ).joinToString("\n").ifBlank { "No guide information" }
                    TvListRow(
                        title = row.channel.name, subtitle = details,
                        value = row.channel.maxHeight.takeIf { it > 0 }?.let { "${it}p" },
                        onClick = { dismiss(); WatchNav.playChannel(row.channel) },
                    )
                }
            }
        }
    }
}

/** Keep the normal full-screen remote layout, with the source controls below the iframe when requested. */
@Composable
private fun TvEmbeddedWatchPlayer(
    state: WatchPlayerState,
    player: WatchPlayer,
    picture: @Composable (Modifier) -> Unit,
    modifier: Modifier,
) {
    var controls by remember { mutableStateOf(false) }
    var sources by remember { mutableStateOf(false) }
    BackHandler(enabled = controls && !sources) { controls = false }
    Column(
        modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent { event ->
                if (sources || (event.key != Key.DirectionUp && event.key != Key.DirectionDown)) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                    controls = !controls || event.key == Key.DirectionDown
                }
                true
            }
            .focusProperties { onExit = { cancelFocusChange() } }
            .focusGroup(),
    ) {
        picture(Modifier.fillMaxWidth().weight(1f).tvInitialFocus(!controls))
        if (controls) Row(
            Modifier.fillMaxWidth().padding(horizontal = TvDimensions.SafeMarginHorizontal, vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TvButton("Full screen", onClick = { controls = false }, modifier = Modifier.tvInitialFocus())
            TvButton("Sources", onClick = { sources = true })
            TvButton("Back", onClick = { WatchNav.back() })
        }
    }
    if (sources) WatchSourcesMenu(
        open = true, dismiss = { sources = false }, state = state,
        fonts = orbitFonts(), look = orbitLook(),
        switch = player::switchStream, retrySources = player::retrySources,
    )
}

/** The remote with the card down: centre plays and pauses, left and right seek (not live), up brings up the card. */
internal fun tvWatchStageKey(key: Key, live: Boolean, onPlayPause: () -> Unit, onSeek: (Long) -> Unit, onCard: () -> Unit): Boolean = when (key) {
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { if (live) onCard() else onPlayPause(); true }
    Key.Spacebar -> { onPlayPause(); true }
    Key.DirectionLeft -> { if (live) onCard() else onSeek(-WATCH_SKIP_MS); true }
    Key.DirectionRight -> { if (live) onCard() else onSeek(WATCH_SKIP_MS); true }
    Key.DirectionUp, Key.DirectionDown -> { onCard(); true }
    else -> false
}

/** Keep provider track names, adding the language when it isn't already part of the name. */
internal fun AudioTrack.tvAudioName(): String {
    val name = label.trim()
    val spoken = language?.let(::watchLanguageLabel) ?: return name.ifBlank { "Audio unknown" }
    return when {
        name.isBlank() || name.equals(language, ignoreCase = true) -> spoken
        name.contains(spoken, ignoreCase = true) -> name
        else -> "$spoken · $name"
    }
}

/** Playback details reflect the selected tracks when known. A source's offered captions are shown in Sources. */
internal fun WatchPlayerState.tvSourceLine(): String? {
    val source = stream ?: return null
    val selected = audioTracks.firstOrNull { it.selected }
    val audio = selected?.tvAudioName() ?: source.watchAudio
    val audioCodec = selected?.codec?.trim()?.takeIf { it.isNotEmpty() && !audio.contains(it, ignoreCase = true) }
    val captions = subtitles.firstOrNull { it.id == selectedSubtitleId }?.label?.takeIf { it.isNotBlank() }
    return listOfNotNull(
        source.source.pluginName.ifBlank { "Provider unknown" }, source.watchQuality,
        source.videoCodec?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(),
        source.hdr?.takeIf { it.isNotBlank() }, audio, audioCodec, captions?.let { "CC $it" },
    ).joinToString(" · ")
}

/** The film title, active source, timeline and transport stay together at the foot of the picture. */
@Composable
private fun TvFilmCard(
    state: WatchPlayerState,
    route: WatchRoute.Play,
    player: WatchPlayer,
    playing: Boolean,
    durationMs: Long,
    seekTick: Int,
    playFocus: FocusRequester,
    sourceFocus: FocusRequester,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onMenu: (TvWatchMenu) -> Unit,
    onLive: (() -> Unit)?,
    onNext: (() -> Unit)?,
    onFullScreen: () -> Unit,
    onPip: (() -> Unit)? = null,
) {
    val summary = state.summary ?: route.summary
    // A channel: what is on it now and what comes next, from the guide, asked again as each programme ends.
    val channel = ((state.target ?: route.target) as? PlayTarget.Live)?.channel
    val repository = LocalWatchRepository.current ?: WatchBackend.repository
    val onAir by produceState<LiveNowItem?>(null, channel, repository) {
        value = null
        if (channel == null || channel.pluginId == BuiltInPlugins.WEBCAMS) return@produceState
        while (true) {
            val now = runCatching { repository.nowNext(channel) }.getOrNull()
            value = now
            val ends = now?.now?.stopMs?.minus(System.currentTimeMillis())
            delay((ends ?: 60_000L).coerceIn(15_000L, 10 * 60_000L))
        }
    }
    val programme = onAir?.now
    val liveLine = if (state.isLive) {
        listOfNotNull(
            channel?.name?.takeIf { programme != null },
            programme?.let { hourMinute(it.startMs) + " – " + hourMinute(it.stopMs) }
                ?: "No current programme listed".takeIf { onAir != null && channel?.pluginId != BuiltInPlugins.WEBCAMS },
            onAir?.next?.let { "Next  " + hourMinute(it.startMs) + "  " + it.title.substringAfter(": ") },
        ).joinToString(" · ").ifBlank { null }
    } else null
    val episode = liveLine ?: state.subtitleLine.takeUnless { state.isLive && it.equals("Live", ignoreCase = true) }
    val source = remember(state.stream, state.audioTracks, state.subtitles, state.selectedSubtitleId) { state.tvSourceLine() }
    val ink = Color.White
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
        Text(
            programme?.title?.substringAfter(": ") ?: summary?.name ?: "Watch", modifier = Modifier.weight(1f),
            style = TvType.Title, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        TvPlaybackTime(player, state, playing, durationMs, seekTick)
    }
    if (!episode.isNullOrBlank()) {
        Text(episode, style = TvType.Headline, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    val note = listOfNotNull(state.failover, state.lengthNote, source).joinToString(" · ")
    if (note.isNotBlank()) {
        Text(note, style = TvType.Body, color = ink.copy(alpha = 0.88f), maxLines = 2,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
    }
    val seekable = !state.isLive || LiveShift.canShift(durationMs)
    if (seekable && durationMs > 0) TvTimeline(player, playing, durationMs, seekTick, playFocus, onSeek)
    Row(
        Modifier.offset(x = (-10).dp).horizontalScroll(rememberScrollState()).padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (seekable) TvWatchRound(CosmoIcons.Replay30, "Back 30 seconds", ink) { onSeek(-WATCH_SKIP_MS) }
        OrbitPlayButton(
            playing, onPlayPause, orbitLook(), size = 48.dp,
            modifier = Modifier.focusRequester(playFocus).tvFocusRing(CircleShape),
        )
        if (seekable) TvWatchRound(CosmoIcons.Forward30, "Forward 30 seconds", ink) { onSeek(WATCH_SKIP_MS) }
        if (channel != null) TvButton("Channels", onClick = { onMenu(TvWatchMenu.CHANNELS) })
        else if (state.isLive) TvButton("Live guide", onClick = { WatchNav.go(WatchTab.LIVE) })
        if (state.sources != null || state.streams.isNotEmpty()) {
            val count = state.streams.count { it.isPlayable }
            TvButton(if (count > 0) "Sources  $count" else "Sources", onClick = { onMenu(TvWatchMenu.SOURCES) },
                modifier = Modifier.focusRequester(sourceFocus))
        }
        TvButton("Audio", onClick = { onMenu(TvWatchMenu.AUDIO) })
        TvButton("Subtitles", onClick = { onMenu(TvWatchMenu.SUBTITLES) })
        onNext?.let { TvButton(if (state.target is PlayTarget.Item) "Next video" else "Next episode", onClick = it) }
        if (state.isLive) {
            if (seekable) TvButton("Jump to live", onClick = { player.engine.seekTo(durationMs) })
            else onLive?.let { TvButton("Jump to live", onClick = it) }
        }
        TvButton(if (state.muted) "Unmute" else "Mute", onClick = player::toggleMute)
        TvWatchRound(CosmoIcons.Canvas, "Picture size", ink) { onMenu(TvWatchMenu.SCREEN) }
        TvWatchRound(CosmoIcons.Expand, "Full screen", ink, onFullScreen)
        onPip?.let { TvWatchRound(CosmoIcons.Pip, "Picture in picture", ink, it) }
    }
}

@Composable
private fun TvPlaybackTime(player: WatchPlayer, state: WatchPlayerState, playing: Boolean, durationMs: Long, seekTick: Int) {
    val position by produceState(player.positionMs(), state.target?.key, playing, state.status, seekTick) {
        do {
            value = player.positionMs().coerceAtLeast(0L)
            delay(500)
        } while (playing)
    }
    val label = when {
        state.isLive -> LiveShift.label(durationMs, position)
        state.status == WatchPlayerStatus.RESOLVING -> "Finding sources"
        durationMs > 0 -> "${clock(position)} / ${clock(durationMs)}" + if (durationMs > position) " · " + left(durationMs - position) else ""
        else -> clock(position)
    }
    Text(label, style = TvType.Body, color = TvGlass.TextPrimary, maxLines = 1)
}

/** Up from transport focuses the timeline. Left and right scrub while Select returns to Play. */
@Composable
private fun TvTimeline(player: WatchPlayer, playing: Boolean, durationMs: Long, seekTick: Int, playFocus: FocusRequester, onSeek: (Long) -> Unit) {
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(playing, seekTick) {
        do { withInfiniteAnimationFrameNanos { frame.longValue = it } } while (playing)
    }
    Box(
        Modifier.fillMaxWidth().padding(top = 10.dp).height(18.dp)
            .tvFocusRing(CircleShape, gap = 1.dp)
            .focusProperties { down = playFocus }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> onSeek(-WATCH_SKIP_MS)
                    Key.DirectionRight -> onSeek(WATCH_SKIP_MS)
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> playFocus.requestFocus()
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
            .semantics { contentDescription = "Seek in 30 second steps" }
            .focusable()
            .padding(horizontal = 6.dp)
            .drawBehind {
                frame.longValue
                val fraction = (player.positionMs().toFloat() / durationMs).coerceIn(0f, 1f)
                val buffered = (player.engine.snapshot.value.bufferedMs.toFloat() / durationMs).coerceIn(0f, 1f)
                val start = Offset(0f, center.y)
                val head = Offset(size.width * fraction, center.y)
                drawLine(Color.White.copy(alpha = 0.35f), start, Offset(size.width, center.y), 3.dp.toPx(), StrokeCap.Round)
                if (buffered > fraction) drawLine(Color.White.copy(alpha = 0.55f), head, Offset(size.width * buffered, center.y), 3.dp.toPx(), StrokeCap.Round)
                drawLine(TvGlass.Peach, start, head, 3.dp.toPx(), StrokeCap.Round)
                drawCircle(TvGlass.Peach, radius = 5.dp.toPx(), center = head)
            },
    )
}

/** "21:45", in the TV's own time zone. */
private fun hourMinute(ms: Long): String =
    java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))

/**
 * Near the end of an episode: "Next episode in 8 s", what it is, Play now (focused) and Cancel. After several episodes in a row
 * untouched, "Still watching?" with Keep watching and Not now.
 */
@Composable
private fun TvNextEpisode(state: WatchPlayerState, player: WatchPlayer) {
    val next = state.nextEpisode ?: return
    val asking = state.stillWatching
    val inMs = state.nextEpisodeInMs
    if (!asking && inMs == null) return
    val playNow = remember { FocusRequester() }
    LaunchedEffect(next.key) { delay(32); runCatching { playNow.requestFocus() } }
    Row(
        Modifier.padding(bottom = 16.dp).clip(RoundedCornerShape(22.dp)).background(TvGlass.FillStrong).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.weight(1f)) {
            val queued = state.target is PlayTarget.Item
            Text(if (asking) "Still watching?" else (if (queued) "Next video in " else "Next episode in ") + "${((inMs ?: 0) + 999) / 1000} s", style = TvType.Label, color = TvGlass.Peach)
            Text(if (queued) next.name else "S${next.season} E${next.number}, ${next.name}", style = TvType.Headline, color = TvGlass.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TvButton(if (asking) "Keep watching" else "Play now", onClick = player::playNextEpisode, isPrimary = true, modifier = Modifier.focusRequester(playNow))
        TvButton(if (asking) "Not now" else "Cancel", onClick = player::cancelNextEpisode)
    }
}

/** A round tonal button on the card, in the card's ink, ringed in peach on focus. */
@Composable
private fun TvWatchRound(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, ink: Color, onClick: () -> Unit) {
    OrbitRoundButton(icon = icon, label = label, ink = ink, size = 44.dp, onClick = onClick, modifier = Modifier.tvFocusRing(CircleShape))
}

/** "+ 30 s · 0:41:02" low on the screen after a seek with the card down. Shows, holds, fades. */
@Composable
private fun TvSeekNote(note: String?, tick: Int, modifier: Modifier = Modifier) {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(tick) {
        if (tick == 0) return@LaunchedEffect
        alpha.snapTo(1f)
        delay(900)
        alpha.animateTo(0f, tween(360))
    }
    val shown = note ?: return
    Text(
        shown,
        style = TvType.Headline,
        color = TvGlass.TextPrimary,
        modifier = modifier
            .padding(bottom = 48.dp)
            .graphicsLayer { this.alpha = alpha.value }
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.6f))
            .padding(horizontal = 22.dp, vertical = 10.dp),
    )
}

/** A message in the middle of the player (no copy, the player missing), with one button and Back to leave. */
@Composable
private fun TvWatchPlayerMessage(title: String, body: String, modifier: Modifier = Modifier, action: String? = null,
    sourceModifier: Modifier = Modifier,
    onAction: (() -> Unit)? = null, onSources: (() -> Unit)? = null, onGuide: (() -> Unit)? = null, showPlugins: Boolean = false) {
    Box(modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.72f)), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 560.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = TvType.Title, color = TvGlass.TextPrimary, textAlign = TextAlign.Center)
            Text(body, style = TvType.Callout, color = TvGlass.TextSecondary, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
            Row(Modifier.padding(top = 16.dp).horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (action != null && onAction != null) TvButton(action, onClick = onAction, isPrimary = true, modifier = Modifier.tvInitialFocus())
                if (onSources != null) TvButton("Sources", onClick = onSources, modifier = sourceModifier.tvInitialFocus(action == null))
                if (onGuide != null) TvButton("Channels", onClick = onGuide, modifier = Modifier.tvInitialFocus(action == null && onSources == null))
                if (showPlugins) TvButton("Open Plugins", onClick = { WatchNav.go(WatchTab.PLUGINS) })
                TvButton("Back", onClick = { WatchNav.back() }, modifier = Modifier.tvInitialFocus(action == null && onSources == null && onGuide == null))
            }
        }
    }
}

/** "0:40:12" for a position in a film. */
private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** "24 min left", "1h 12m left". */
private fun left(ms: Long): String {
    val min = ((ms + 59_999) / 60_000).toInt()
    return if (min >= 60) "${min / 60}h ${"%02d".format(min % 60)}m left" else "$min min left"
}

/** "21:40", the time now, refreshed on the minute. */
@Composable
private fun TvPlayerClock(modifier: Modifier) {
    val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(60_000 - value % 60_000) } }
    val text = remember(now) { java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")) }
    Text(text, style = TvType.Headline, color = TvGlass.TextPrimary,
        modifier = modifier.clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 14.dp, vertical = 6.dp))
}
