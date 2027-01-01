package com.cosmotune.ui.watch

import com.cosmotune.watch.isReleased
import com.cosmotune.watch.localAirDate

import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.design.VideoView
import com.cosmotune.ui.videoplayer.PlayerButton
import com.cosmotune.ui.videoplayer.PlayerCaptions
import com.cosmotune.ui.videoplayer.PlayerChapter
import com.cosmotune.ui.videoplayer.PlayerLayer
import com.cosmotune.ui.videoplayer.PlayerLayerLayout
import com.cosmotune.ui.videoplayer.PlayerLive
import com.cosmotune.ui.videoplayer.PlayerMenu
import com.cosmotune.ui.videoplayer.PlayerProblem
import com.cosmotune.ui.videoplayer.PlayerSpec
import com.cosmotune.ui.videoplayer.PlayerToggle
import com.cosmotune.ui.videoplayer.PlayerVolume
import com.cosmotune.ui.videoplayer.FullScreenLayoutBox
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.orbit.OrbitFonts
import com.cosmotune.ui.orbit.OrbitLabel
import com.cosmotune.ui.orbit.OrbitLook
import com.cosmotune.ui.orbit.OrbitMenu
import com.cosmotune.ui.orbit.OrbitMenuItem
import com.cosmotune.ui.orbit.WatchCardChip
import com.cosmotune.ui.orbit.WatchMessage
import com.cosmotune.ui.orbit.WatchPicture
import com.cosmotune.ui.orbit.WatchRoundButton
import com.cosmotune.ui.orbit.WatchRowFrame
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.ui.theme.LocalCosmoShell
import com.cosmotune.watch.SourcesState
import com.cosmotune.watch.WatchPlayerState
import com.cosmotune.watch.detail
import com.cosmotune.watch.liveAlternatives
import com.cosmotune.watch.WatchPlayerStatus
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.Stream
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the player screen does; the page binds these to [com.cosmotune.watch.WatchPlayer] and its engine. */
internal class WatchPlayerControls(
    val playPause: () -> Unit,
    val seekTo: (Long) -> Unit,
    val switchStream: (Stream) -> Unit,
    val selectAudio: (String) -> Unit,
    val selectSubtitle: (String?) -> Unit,
    val searchSubtitles: () -> Unit,
    val subtitleDelay: (Long) -> Unit,
    val playNext: () -> Unit,
    val cancelNext: () -> Unit,
    val close: () -> Unit,
    /** Plays what is on for the room, from where it is. */
    val watchTogether: () -> Unit = {},
    val retry: (() -> Unit)? = null,
    val toggleMute: () -> Unit = {},
    val cast: (() -> Unit)? = null,
    val remote: Boolean = false,
    val buffered: () -> Long = { 0L },
    /** Enters picture-in-picture now; null where there is none (no support, or the film plays on a cast receiver). */
    val pictureInPicture: (() -> Unit)? = null,
    /** The engine's speed, for full screen's long press at 2x; null where it cannot change (a cast receiver). */
    val speed: com.cosmotune.ui.fullscreen.FullScreenSpeed? = null,
    /** The sound mix (Night, Clear voices) and the way to change it, kept for every video. */
    val sound: com.cosmotune.watch.WatchAudioMix = com.cosmotune.watch.WatchAudioMix.NORMAL,
    val setSound: (com.cosmotune.watch.WatchAudioMix) -> Unit = {},
    /** Whether Sync automatically can listen now (a subtitle file is shown, the sound can be decoded). */
    val canAutoSync: () -> Boolean = { false },
    val autoSync: () -> Unit = {},
    /** The picture looks this device's player draws (none where it draws only the picture as made), the one in use, and the way to change it. */
    val pictures: List<com.cosmotune.watch.WatchPictureChoice> = emptyList(),
    val picture: com.cosmotune.watch.WatchPictureFilter = com.cosmotune.watch.WatchPictureFilter.NORMAL,
    val setPicture: (com.cosmotune.watch.WatchPictureFilter) -> Unit = {},
    /** Software decoding (Watch settings' switch), also offered under Picture size for a picture that stutters; null hides it. */
    val softwareDecoding: Boolean? = null,
    val setSoftwareDecoding: (Boolean) -> Unit = {},
    val previousChannel: (() -> Unit)? = null,
    val nextChannel: (() -> Unit)? = null,
)

/** The Audio menu's rows: the audio tracks when there is a choice, then the sound mixes. */
internal fun watchAudioItems(state: WatchPlayerState, controls: WatchPlayerControls): List<OrbitMenuItem> = buildList {
    if (state.audioTracks.size > 1) state.audioTracks.forEach { t ->
        add(OrbitMenuItem(t.label, listOfNotNull(t.codec, t.channels?.let { "$it ch" }).joinToString(", ").ifBlank { null }, selected = t.selected) { controls.selectAudio(t.trackId) })
    }
    com.cosmotune.watch.WatchSoundChoice.all.forEach { choice ->
        add(OrbitMenuItem(choice.label, choice.detail, selected = controls.sound == choice.mix) { controls.setSound(choice.mix) })
    }
}

/**
 * The player (board notes: "the same player as Now Playing"): the picture, then the film card in the title's colour with play in
 * its bite, where you are, back and forward, audio, subtitles and the screen button (Whole, Fill, Cinema); the next episode
 * counts down on its own row near the end. Opens the route's target through the host's [com.cosmotune.watch.WatchPlayer], which
 * resumes from saved progress. Closing the page leaves the film playing in the small player where Watch draws one
 * ([LocalWatchKeepsPlaying]); elsewhere it stops when the page goes.
 */
@Composable
internal fun WatchPlayerPage(route: WatchRoute.Play, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame) {
    val playback = LocalWatchPlayback.current
    if (playback == null) { WatchPlayerUnavailable(route, actions, fonts, look, frame); return }
    val player = playback.player
    // An item the room opened here is already playing (the room follower drives it): shown as it is, and left going on the way out.
    LaunchedEffect(route) { if (!route.attached && !playback.roomHolds(route.target.key)) player.open(route.target, route.summary, route.stream) }
    // The page's picture-in-picture: asked for here, before the page's own leaving, which reads it.
    val pip = com.cosmotune.ui.pip.rememberPip(com.cosmotune.ui.pip.PipOwner.WATCH)
    // Where Watch draws the small player, closing the page leaves the film playing there; elsewhere it stops as the page goes.
    val keepsPlaying = LocalWatchKeepsPlaying.current
    DisposableEffect(player, route, keepsPlaying) {
        WatchMini.keptInPip = false
        onDispose {
            val key = player.state.value.target?.key ?: route.target.key
            // In picture-in-picture the film plays on in the small window after the page has gone (its session is kept there).
            val returned = WatchPipReturns.take(key.value)
            WatchMini.keptInPip = pip.active
            // The mini player's artwork cannot host a live iframe. Only the room can keep this picture visible.
            if (player.state.value.embedded) return@onDispose stopWhenLeaving(playback)
            if (!keepsPlaying && (!route.attached || returned) && !playback.roomHolds(key) && !pip.active) player.stop()
        }
    }
    val state by player.state.collectAsState()
    if (state.embedded && state.stream?.protocol == com.cosmotune.watch.model.StreamProtocol.PLEX_WEB) {
        PlexPlayerPage(state, player)
        return
    }
    val snapshot by player.engine.snapshot.collectAsState()
    val watchPrefs by actions.repository.preferences.collectAsState()
    LaunchedEffect(player, watchPrefs.sound) { player.setSoundMix(watchPrefs.sound) }
    LaunchedEffect(player, watchPrefs.softwareDecoding) { player.setSoftwareDecoding(watchPrefs.softwareDecoding) }
    LaunchedEffect(player, watchPrefs.passthrough) { player.engine.setAudioPassthrough(watchPrefs.passthrough) }
    LaunchedEffect(player, watchPrefs.picture) { player.engine.setPictureFilter(watchPrefs.picture) }
    LaunchedEffect(player, watchPrefs.mpvOptions) { if (player.engine.takesPlayerOptions) player.engine.setPlayerOptions(com.cosmotune.watch.MpvOptions.parse(watchPrefs.mpvOptions).options) }
    val casting = remember(player, route) { com.cosmotune.watch.WatchCasting(player, actions.repository) }
    DisposableEffect(casting) { onDispose { casting.close() } }
    var castOpen by remember { mutableStateOf(false) }
    val castRenderer by casting.renderer.collectAsState()
    val remoteState by (castRenderer?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(com.cosmotune.music.data.cast.dlna.DlnaState()) }).collectAsState()
    val castScope = rememberCoroutineScope()
    if (castOpen) WatchCastSheet(casting, state.stream, fonts, look) { castOpen = false }
    val roomOwnsPlayback = playback.roomHolds(route.target.key)
    // Keep the provider's playlist order. "Also on now" is ranked by programme and changes on each tune.
    val channel = (route.target as? PlayTarget.Live)?.channel
    val channelRing by androidx.compose.runtime.key(actions.repository, channel?.pluginId) {
        androidx.compose.runtime.produceState(emptyList<com.cosmotune.watch.model.Channel>()) {
            if (channel != null) value = runCatching {
                actions.repository.channels(com.cosmotune.watch.ChannelFilter(
                    pluginId = channel.pluginId, webcams = channel.pluginId == com.cosmotune.watch.plugin.BuiltInPlugins.WEBCAMS,
                ))
            }.getOrDefault(emptyList())
        }
    }
    val controls = remember(player, actions, route, channelRing, roomOwnsPlayback, castRenderer, pip, pip.supported,
        watchPrefs.sound, watchPrefs.picture, watchPrefs.softwareDecoding) {
        WatchPlayerControls(
            previousChannel = channel?.let { channelAfter(channelRing.asReversed(), it.key) }?.let { prev -> { actions.playChannel(prev) } },
            nextChannel = channel?.let { channelAfter(channelRing, it.key) }?.let { next -> { actions.playChannel(next) } },
            playPause = { val target = castRenderer; if (target != null) castScope.launch { if (target.state.value.playing) target.pause() else target.play() }
                else if (player.engine.snapshot.value.playing) player.engine.pause() else player.engine.play() },
            seekTo = { position -> val target = castRenderer; if (target != null) castScope.launch { target.seek(position) } else player.seekTo(position) },
            buffered = { if (castRenderer != null) 0L else player.engine.snapshot.value.bufferedMs },
            switchStream = player::switchStream,
            selectAudio = player::selectAudio,
            selectSubtitle = player::selectSubtitle,
            searchSubtitles = { player.searchSubtitles() },
            subtitleDelay = player::setSubtitleDelay,
            canAutoSync = player::canAutoSync,
            autoSync = player::autoSyncSubtitles,
            playNext = player::playNextEpisode,
            cancelNext = player::cancelNextEpisode,
            close = { WatchNav.back() },
            retry = if (roomOwnsPlayback) null else ({
                val start = if (route.target is com.cosmotune.watch.model.PlayTarget.Live) 0L
                    else player.engine.positionMs().takeIf { it > 0 }
                val selected = player.state.value.takeIf { it.target?.key == route.target.key }?.stream ?: route.stream
                val local = selected?.takeIf { it.isTorrent || it.protocol == com.cosmotune.watch.model.StreamProtocol.LOCAL_FILE }
                // Use the release as a preference when resolving sources again. Local files and torrents can reopen directly.
                player.open(route.target, route.summary, local, startMs = start, hint = selected?.hint(),
                    fallback = selected.takeUnless { it == local })
            }),
            toggleMute = player::toggleMute,
            cast = if (roomOwnsPlayback) null else ({ castOpen = true }),
            remote = castRenderer != null,
            pictureInPicture = if (pip.supported && castRenderer == null) ({ pip.enter() }) else null,
            speed = if (castRenderer == null) com.cosmotune.ui.fullscreen.FullScreenSpeed({ player.engine.snapshot.value.speed }, player.engine::setSpeed) else null,
            sound = watchPrefs.sound,
            setSound = { mix -> castScope.launch { actions.repository.setPreferences(actions.repository.preferences.value.copy(sound = mix)) } },
            pictures = if (castRenderer == null) com.cosmotune.watch.WatchPictureChoice.of(player.engine) else emptyList(),
            picture = watchPrefs.picture,
            setPicture = { filter -> castScope.launch { actions.repository.setPreferences(actions.repository.preferences.value.copy(picture = filter)) } },
            softwareDecoding = if (castRenderer == null) watchPrefs.softwareDecoding else null,
            setSoftwareDecoding = { on -> castScope.launch { actions.repository.setPreferences(actions.repository.preferences.value.copy(softwareDecoding = on)) } },
            watchTogether = {
                val s = player.state.value
                s.target?.let { t -> actions.watchTogether(t, s.summary ?: route.summary, s.stream, s.durationMs.takeIf { it > 0 } ?: player.engine.snapshot.value.durationMs) }
            },
        )
    }
    val aspect = if (snapshot.videoWidth > 0 && snapshot.videoHeight > 0) snapshot.videoWidth.toFloat() / snapshot.videoHeight else VideoView.DEFAULT_ASPECT
    // A channel: what is on it now (from the guide, when the guide has it, checked again each minute) and, on the phone, the other
    // channels on now under the card, so the half of the screen under the player is not empty.
    val clock = LocalWatchClock.current
    val programme by androidx.compose.runtime.produceState<String?>(null, channel, clock) {
        value = null
        if (channel == null || channel.pluginId == com.cosmotune.watch.plugin.BuiltInPlugins.WEBCAMS) return@produceState
        var last: com.cosmotune.watch.LiveNowItem? = null
        while (true) {
            last = runCatching { actions.repository.nowNext(channel) }.getOrNull() ?: last
            val now = clock()
            val schedule = com.cosmotune.watch.GuideRow(channel, listOfNotNull(last?.now, last?.next)).nowAndNext(now)
            value = listOfNotNull(
                schedule.now?.let { "On now · ${hm(it.startMs)}–${hm(it.stopMs)} · ${it.title}" } ?: "No current listing",
                schedule.next?.let { "Up next · ${hm(it.startMs)}–${hm(it.stopMs)} · ${it.title}" },
            ).joinToString("\n")
            val boundary = schedule.now?.stopMs ?: schedule.next?.startMs
            delay(boundary?.let { (it - now).coerceIn(1_000L, 60_000L) } ?: 60_000L)
        }
    }
    val otherChannels by androidx.compose.runtime.produceState(emptyList<com.cosmotune.watch.LiveNowItem>(), channel) {
        value = emptyList()
        if (channel != null) value = runCatching { actions.repository.liveAlternatives(channel, 12) }.getOrDefault(emptyList())
    }
    val shellSettings = LocalCosmoShell.current?.settings
    val pipBinding = rememberWatchPip(
        pip, player, state, playing = castRenderer == null && snapshot.playing, videoWidth = snapshot.videoWidth, videoHeight = snapshot.videoHeight,
        local = castRenderer == null && !state.embedded, nextChannel = controls.nextChannel, surface = playback.surface,
        reopen = {
            shellSettings?.setMode(com.cosmotune.design.AppMode.WATCH)
            player.state.value.target?.let { WatchNav.showPlaying(it, player.state.value.summary) }
        },
    )
    val summary = state.summary ?: route.summary
    val episodeTarget = (state.target ?: route.target) as? PlayTarget.EpisodeOf
    // Episodes on the picture (board frame 5): the season of the episode playing, a tap plays another.
    val episodesMenu: (@Composable (Boolean, () -> Unit) -> Unit)? = if (episodeTarget != null && summary != null) {
        { open, dismiss ->
            val revision by actions.repository.progressRevision.collectAsState()
            val list by androidx.compose.runtime.produceState(emptyList<com.cosmotune.watch.model.Episode>(), summary.key, episodeTarget.season, revision) {
                value = runCatching { actions.repository.episodes(summary.key, episodeTarget.season) }.getOrDefault(emptyList())
            }
            OrbitMenu(open, dismiss, fonts = fonts, look = com.cosmotune.ui.videoplayer.PlayerLook, header = "Season ${episodeTarget.season}", width = 320.dp,
                items = list.map { e ->
                    val released = e.isReleased(actions.repository.today())
                    OrbitMenuItem("E${e.number}, ${e.name}", if (released) e.runtimeMin?.let { "$it min" } else "Airs ${e.localAirDate}",
                    enabled = released, selected = e.number == episodeTarget.episode,
                    testTag = "watch:episode") { actions.playEpisode(summary, e) } })
        }
    } else null
    val details: (@Composable () -> Unit)? = if (channel == null && summary != null) {
        {
            WatchPlayerDetails(summary, route.episode?.takeIf { it.key == episodeTarget?.key }, episodeTarget, actions, fonts, look, frame)
        }
    } else null
    WatchPlayerScreen(
        state = state,
        playing = if (castRenderer != null) remoteState.playing else snapshot.playing,
        aspect = aspect,
        position = { castRenderer?.state?.value?.positionMs ?: player.positionMs() },
        durationMs = remoteState.durationMs.takeIf { castRenderer != null && it > 0 } ?: state.durationMs.takeIf { it > 0 } ?: snapshot.durationMs,
        surface = playback.surface,
        embedded = playback.embedded.takeIf { state.embedded && castRenderer == null },
        controls = controls,
        watchTogether = actions.watchTogetherReady,
        fonts = fonts,
        look = look,
        wide = frame.wide,
        padding = frame.padding,
        programme = programme,
        channels = otherChannels,
        onChannel = { actions.playChannel(it) },
        details = details,
        pip = pipBinding,
        episodesMenu = episodesMenu,
    )
}

/**
 * The player screen itself, from the player's state alone (the page above binds it; a render test draws it with a state of
 * its own). [position] is read in draw.
 */
@Composable
internal fun WatchPlayerScreen(
    state: WatchPlayerState,
    playing: Boolean,
    aspect: Float,
    position: () -> Long,
    durationMs: Long,
    surface: @Composable (WatchSurfaceScale, Modifier) -> Unit,
    controls: WatchPlayerControls,
    watchTogether: Boolean,
    fonts: OrbitFonts,
    look: OrbitLook,
    wide: Boolean,
    padding: PaddingValues,
    startInCinema: Boolean = false,
    /** A channel's programme on now, from the guide; null without one. */
    programme: String? = null,
    /** The other channels on now, listed under the card on the phone. */
    channels: List<com.cosmotune.watch.LiveNowItem> = emptyList(),
    onChannel: (com.cosmotune.watch.model.Channel) -> Unit = {},
    details: (@Composable () -> Unit)? = null,
    /** Picture-in-picture: the phone then shows the picture alone, the desktop a stand-in while its small window holds it. */
    pip: com.cosmotune.ui.pip.PipBinding? = null,
    /** The episodes of the season, a menu opened from the picture's Episodes button; null hides the button. */
    episodesMenu: (@Composable (Boolean, () -> Unit) -> Unit)? = null,
    embedded: (@Composable (Modifier) -> Unit)? = null,
) {
    val settings = LocalCosmoShell.current?.settings
    val keptView = settings?.videoView?.collectAsState()?.value
    var localView by remember { mutableStateOf(VideoView.WHOLE) }
    val view = keptView ?: localView
    val setView: (VideoView) -> Unit = { v -> if (settings != null) settings.setVideoView(v) else localView = v }
    var cinema by rememberSaveable { mutableStateOf(startInCinema) }
    val summary = state.summary
    val (fill, _) = coverFill(summary?.backdropUrl ?: summary?.posterUrl, summary?.key?.value ?: "watch")
    val pipHandle = pip?.handle
    val inPip = pipHandle?.active == true
    val picture: @Composable (Modifier, Dp, VideoView, Dp) -> Unit = { m, radius, shown, clearance ->
        val placed = if (pip != null && !inPip) m.onGloballyPositioned { pip.bounds(it.boundsInWindow()) } else m
        if (inPip && pipHandle.manual) {
            WatchPipStandIn(summary?.backdropUrl ?: summary?.posterUrl, summary?.key?.value ?: "watch", radius, fonts, onReturn = { pipHandle.exit() }, modifier = placed)
        } else {
            // In full screen the shared player takes the taps; on the page a double tap goes full screen.
            WatchVideo(shown, aspect, radius, surface, still = summary?.backdropUrl, key = summary?.key?.value ?: "watch", modifier = placed, clearance = clearance)
        }
    }
    var subtitleLook by remember { mutableStateOf(false) }
    if (subtitleLook) WatchSubtitleLookDialog { subtitleLook = false }
    var episodesOpen by remember { mutableStateOf(false) }
    var sourcePicker by remember(state.target?.key) { mutableStateOf(false) }
    val spec = { full: Boolean ->
        watchSpec(state, playing, position, durationMs, controls, view, setView, onFullScreen = { cinema = !full }, programme, channels, onChannel,
            onEpisodes = episodesMenu?.let { { episodesOpen = true } }, onSubtitleLook = { subtitleLook = true },
            onSources = { sourcePicker = true })
    }
    // The controls on the picture (the player-controls board, approved 2026-11-30): the page's own (frame 1, 5; the desktop's row
    // on a wide page) and full screen's, with what stays over them (Skip intro, the next episode, the loading note).
    val layer: @Composable (Modifier, Dp, Boolean, PlayerLayerLayout, Boolean) -> Unit = { m, radius, full, layout, below ->
        val failed = state.status == WatchPlayerStatus.ERROR || state.status == WatchPlayerStatus.NOT_FOUND
        if (sourcePicker) WatchSourcesMenu(true, { sourcePicker = false }, state, fonts, look, controls.switchStream)
        if (embedded != null) {
            // Leave the provider's controls unobstructed. Full screen still needs a way back on touch devices.
            if (!full) embedded(m)
            else Column(m) {
                embedded(Modifier.fillMaxWidth().weight(1f))
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.End) {
                    WatchCardChip("Exit full screen", Color.White, fonts, onClick = { cinema = false }, icon = CosmoIcons.ChevronDown)
                }
            }
        } else PlayerLayer(
            spec(full), layout = layout,
            transportBelow = below,
            modifier = m.clip(RoundedCornerShape(radius)).testTag(if (full) "watch:fullscreen" else "watch:picture"), fullScreen = full,
            picture = { visible ->
                val clearance = com.cosmotune.ui.videoplayer.bottomClearance(layout, visible)
                picture(Modifier.fillMaxSize(), radius, if (full && view == VideoView.FILL) VideoView.FILL else if (full) VideoView.WHOLE else view, clearance)
            },
        ) { over ->
            if (below || !over.controlsShown) WatchLoading(state, fonts)
            if (!failed && !state.isLive && durationMs > 0) {
                var tick by remember { mutableIntStateOf(0) }
                LaunchedEffect(playing) { while (playing) { delay(500); tick++ } }
                tick
                state.skipIntervals.firstOrNull { position() in it.startMs until it.endMs }?.let { skip ->
                    Box(Modifier.align(Alignment.BottomEnd).padding(end = over.endClearance, bottom = over.bottomClearance).testTag("watch:skip")) {
                        WatchCardChip(skip.label, Color.White, fonts, onClick = { controls.seekTo(skip.endMs) }, solid = true, onSolid = Color(0xFF241C18))
                    }
                }
            }
            if (!failed && state.nextEpisode != null && ((full && state.nextEpisodeInMs != null) || state.stillWatching)) {
                BoxWithConstraints(Modifier.align(Alignment.BottomCenter).padding(start = 24.dp, end = 24.dp, bottom = over.bottomClearance).widthIn(max = 860.dp).fillMaxWidth().testTag("watch:cinema:next")) {
                    NextEpisodeRow(state, controls, maxWidth >= 560.dp, fonts, look)
                }
            }
            episodesMenu?.let { menu -> Box(Modifier.align(Alignment.TopEnd).padding(top = 48.dp, end = 12.dp)) { menu(episodesOpen) { episodesOpen = false } } }
        }
    }
    // The keyboard (the desktop's): Esc leaves full screen, else closes the player; F goes in and out of full screen; the
    // player's other keys (Space, K, J, L, the arrows, M, C, the numbers, the chapters) work on the picture's controls.
    val keyHandler: (androidx.compose.ui.input.key.KeyEvent) -> Boolean = handler@ { e ->
        if (e.type != KeyEventType.KeyDown || e.isCtrlPressed || e.isMetaPressed || e.isAltPressed) return@handler false
        when (e.key) {
            Key.Escape -> { if (cinema) cinema = false else controls.close(); true }
            Key.F -> { cinema = !cinema; true }
            Key.M -> { controls.toggleMute(); true }
            else -> com.cosmotune.ui.videoplayer.handleLayerKey(e, spec(cinema), cinema) {}
        }
    }
    val content: @Composable () -> Unit = {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Box(Modifier.fillMaxSize().focusRequester(focus).focusable().onPreviewKeyEvent(keyHandler)) {
            WatchPlayerLayout(state, playing, position, durationMs, controls, watchTogether, view, setView,
                { m, r, below -> layer(m, r, false, if (wide) PlayerLayerLayout.DESK else PlayerLayerLayout.PAGE, below) },
                spec(false), fonts, look, wide, padding, fill,
                programme = programme, channels = channels, onChannel = onChannel, details = details)
        }
    }
    when {
        // The phone's picture-in-picture window is the app itself: the picture alone, nothing over it.
        inPip && !pipHandle.manual -> Box(Modifier.fillMaxSize().background(Color.Black)) { picture(Modifier.fillMaxSize(), 0.dp, view, 0.dp) }
        // Full screen: the one plain player Now Playing and Video use, in the host's full window (a wide film held in landscape).
        cinema -> com.cosmotune.ui.fullscreen.FullScreenWindow({ cinema = false }, landscape = aspect >= 1f) {
            Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent(keyHandler)) { FullScreenLayoutBox { layout -> layer(Modifier.fillMaxSize(), 0.dp, true, layout, false) } }
        }
        else -> content()
    }
}

@Composable
private fun WatchPlayerLayout(
    state: WatchPlayerState,
    playing: Boolean,
    position: () -> Long,
    durationMs: Long,
    controls: WatchPlayerControls,
    watchTogether: Boolean,
    view: VideoView,
    setView: (VideoView) -> Unit,
    picture: @Composable (Modifier, Dp, Boolean) -> Unit,
    spec: PlayerSpec,
    fonts: OrbitFonts,
    look: OrbitLook,
    wide: Boolean,
    padding: PaddingValues,
    fill: Color,
    programme: String? = null,
    channels: List<com.cosmotune.watch.LiveNowItem> = emptyList(),
    onChannel: (com.cosmotune.watch.model.Channel) -> Unit = {},
    details: (@Composable () -> Unit)?,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        WatchWash(fill, look)
        val compactLandscape = maxWidth >= 600.dp && maxHeight < 540.dp && maxWidth > maxHeight * 1.2f
        val twoPane = maxWidth >= 1100.dp && maxHeight >= 600.dp && details != null
        if (compactLandscape) {
            Row(Modifier.fillMaxSize().padding(padding).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1f).fillMaxSize()) { picture(Modifier.fillMaxSize(), 22.dp, false) }
                Column(Modifier.weight(0.85f).fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PlayerTopRow(state, controls, watchTogether, false, fonts, look, LocalWatchDownloads.current, spec.onFullScreen)
                    if (state.status == WatchPlayerStatus.ERROR || state.status == WatchPlayerStatus.NOT_FOUND) WatchPlaybackFailure(state, controls, fonts, look)
                    else if (!state.embedded) FilmCard(state, playing, position, durationMs, controls, view, setView, fonts, look,
                        slim = true, wide = false, programme = programme, channels = channels, onChannel = onChannel)
                    NextEpisodeRow(state, controls, false, fonts, look)
                    details?.invoke()
                }
            }
            return@BoxWithConstraints
        }
        // Allow room for wrapping labels and the programme controls. Keep the picture bounded
        // even when live actions expand or a large type size makes the page scroll.
        val textScale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 2f)
        val space = maxHeight - padding.calculateTopPadding() - padding.calculateBottomPadding()
        val playerHeight = (space - 265.dp - 96.dp * (textScale - 1f))
            .coerceIn(if (state.embedded) 200.dp else 180.dp, if (details == null) 840.dp else 560.dp)
        val playerContent: @Composable ColumnScope.() -> Unit = {
            PlayerTopRow(state, controls, watchTogether, wide, fonts, look, LocalWatchDownloads.current, spec.onFullScreen)
            state.failover?.let { Text(it, style = fonts.body, color = look.dim, modifier = Modifier.padding(start = 6.dp, top = 8.dp)) }
            state.lengthNote?.let { Text(it, style = fonts.body, color = look.dim, modifier = Modifier.padding(start = 6.dp, top = 8.dp)) }
            Spacer(Modifier.height(14.dp))
            if (state.status == WatchPlayerStatus.NOT_FOUND || state.status == WatchPlayerStatus.ERROR) {
                WatchPlaybackFailure(state, controls, fonts, look)
            } else {
                val size = when {
                    !wide && state.embedded -> Modifier.fillMaxWidth().heightIn(min = 200.dp).aspectRatio(16f / 9f)
                    !wide -> Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                    else -> Modifier.fillMaxWidth().height(playerHeight)
                }
                Box(size) { picture(Modifier.fillMaxSize(), if (wide) 20.dp else 10.dp, !wide) }
                Spacer(Modifier.height(14.dp))
                if (!wide && !state.embedded) WatchInlineControls(state, spec, controls, fonts, look, programme, channels, onChannel)
                NextEpisodeRow(state, controls, wide, fonts, look)
                if (wide && !state.embedded) FilmCard(state, playing, position, durationMs, controls, view, setView, fonts, look, slim = false, wide = true,
                    programme = programme, channels = channels, onChannel = onChannel)
            }
            if (details == null && !wide && state.isLive && channels.isNotEmpty()) {
                // The phone's lower half: the other channels on now, a tap switches to one.
                val clock = LocalWatchClock.current
                Column(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OrbitLabel("Also on now", fonts, look.dim, Modifier.padding(start = 6.dp, bottom = 2.dp))
                    channels.forEach { item ->
                        LiveRow(item, fonts, look, clock) { onChannel(item.channel) }
                    }
                }
            }
        }
        val content = Modifier.fillMaxSize().padding(padding)
        if (twoPane) {
            Row(content.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1.6f).verticalScroll(rememberScrollState()), content = playerContent)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { details() }
            }
        } else if (details == null && wide) {
            Column(content.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp), content = playerContent)
        } else {
            Column(content.verticalScroll(rememberScrollState()).padding(top = 14.dp)) {
                Column(Modifier.padding(horizontal = 16.dp), content = playerContent)
                details?.invoke()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WatchPlaybackFailure(state: WatchPlayerState, controls: WatchPlayerControls, fonts: OrbitFonts, look: OrbitLook) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        WatchMessage(
            if (state.status == WatchPlayerStatus.NOT_FOUND) "Sources" else "Playback",
            state.externalService?.let { "Available on $it" } ?: if (state.status == WatchPlayerStatus.NOT_FOUND) "No playable copy yet" else "This copy did not play",
            state.error ?: "The source could not start.", fonts, look,
            action = "Try again".takeIf { controls.retry != null }, onAction = controls.retry,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.sources != null || state.streams.any { it.isPlayable && it != state.stream }) {
                PlayerSourcesButton(state, controls, fonts, look, label = if (state.externalService != null) "Sources" else "Try another source")
            }
            WatchCardChip("Open Plugins", look.ink, fonts, onClick = { controls.close(); WatchNav.go(WatchTab.PLUGINS) })
        }
    }
}

@Composable
internal fun PlayerSourcesButton(
    state: WatchPlayerState, controls: WatchPlayerControls, fonts: OrbitFonts, look: OrbitLook,
    label: String = "Sources", onMenuOpen: (Boolean) -> Unit = {},
) {
    var open by remember { mutableStateOf(false) }
    DisposableEffect(open) {
        onMenuOpen(open)
        onDispose { if (open) onMenuOpen(false) }
    }
    Box {
        WatchCardChip(label, look.ink, fonts, onClick = { open = true }, icon = CosmoIcons.Queue,
            enabled = state.streams.isNotEmpty() || state.sources != null)
        WatchSourcesMenu(open, { open = false }, state, fonts, look, controls.switchStream)
    }
}

@Composable
private fun WatchLoading(state: WatchPlayerState, fonts: OrbitFonts) {
    val label = when (state.status) {
        WatchPlayerStatus.RESOLVING -> if (state.isLive) "Finding a live stream" else "Finding a copy"
        WatchPlayerStatus.LOADING -> "Starting playback"
        WatchPlayerStatus.BUFFERING -> "Buffering"
        else -> return
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(label, style = fonts.body, color = Color.White,
            modifier = Modifier.background(Color.Black.copy(alpha = 0.78f), RoundedCornerShape(16.dp)).padding(12.dp))
    }
}

/** The picture in its box: Whole at its own shape and centred (never cut), Fill cut to the box. Nothing is drawn on it. */
@Composable
private fun WatchVideo(view: VideoView, aspect: Float, radius: Dp, surface: @Composable (WatchSurfaceScale, Modifier) -> Unit, still: String?, key: String, modifier: Modifier, clearance: Dp, onDoubleTap: (() -> Unit)? = null) {
    val doubled by rememberUpdatedState(onDoubleTap)
    BoxWithConstraints(modifier) {
        val box = watchPictureFrame(view, maxWidth.value, maxHeight.value, aspect)
        val captionClearance = (clearance - (maxHeight - box[1].dp - box[3].dp)).coerceAtLeast(0.dp)
        Box(
            Modifier.offset(box[0].dp, box[1].dp).size(box[2].dp, box[3].dp).clip(RoundedCornerShape(radius)).background(Color.Black)
                .then(if (onDoubleTap != null) Modifier.pointerInput(Unit) { detectTapGestures(onDoubleTap = { doubled?.invoke() }) } else Modifier),
        ) {
            if (still != null) WatchPicture(still, key, Modifier.fillMaxSize(), radius = 0.dp)
            // The engine draws on a SurfaceView, which can keep the place and size it was first laid out at when only the boxes
            // round it move (the video's shape becoming known, the window going into or out of picture-in-picture): the picture
            // then sat off to one side, too large. A new frame gets a new surface, laid out where the frame is now.
            androidx.compose.runtime.key(surfaceFrameKey(box)) {
                surface(if (view == VideoView.FILL) WatchSurfaceScale.CROP else WatchSurfaceScale.FIT, Modifier.fillMaxSize())
            }
            // The subtitles: the engines hand the cues to the app, which draws them in the viewer's look.
            LocalWatchPlayback.current?.let { playback ->
                val preferences by watchRepository().preferences.collectAsState()
                val playing by playback.player.state.collectAsState()
                val repository = watchRepository()
                val keepStyle = rememberCoroutineScope()
                WatchEngineSubtitles(playback.player.engine, preferences.subtitles, playing.subtitles, playing.selectedSubtitleId, playing.subtitleDelayMs,
                    bottomClearance = captionClearance,
                    onStyle = { style -> keepStyle.launch { repository.setPreferences(repository.preferences.value.copy(subtitles = style)) } })
            }
        }
    }
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun PlayerTopRow(state: WatchPlayerState, controls: WatchPlayerControls, watchTogether: Boolean, wide: Boolean, fonts: OrbitFonts, look: OrbitLook,
    downloads: com.cosmotune.watch.WatchDownloads?, onFullScreen: (() -> Unit)?) {
    var download by remember { mutableStateOf(false) }
    var more by remember(state.target?.key) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        WatchRoundButton(CosmoIcons.ChevronDown, "Close the player", look, onClick = controls.close, size = 44.dp)
        Column(Modifier.weight(1f)) {
            Text(state.summary?.name ?: "Watch", style = fonts.title, color = look.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val subtitle = state.subtitleLine ?: state.summary?.let { listOfNotNull(it.year, runtimeText(it.runtimeMin)).joinToString(" · ") }
            if (!subtitle.isNullOrBlank()) Text(subtitle, style = fonts.body, color = look.dim, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (wide && !controls.remote) PlayerSourcesButton(state, controls, fonts, look)
        if (state.embedded && onFullScreen != null) WatchRoundButton(CosmoIcons.Expand, "Full screen", look, onClick = onFullScreen, size = 44.dp)
        WatchRoundButton(CosmoIcons.More, "More player actions", look, { more = !more }, size = 44.dp, on = more)
      }
      if (more) FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!wide && !controls.remote) PlayerSourcesButton(state, controls, fonts, look)
        if (!state.embedded) controls.cast?.let { cast -> WatchRoundButton(CosmoIcons.Devices, if (controls.remote) "Casting, receiver controls" else "Cast video", look, onClick = cast, on = controls.remote) }
        if (!state.embedded && downloads != null && !state.isLive && state.target != null) Box {
            val list by downloads.items.collectAsState()
            val stream = state.stream
            val target = state.target
            val kept = if (stream != null && target != null) list.firstOrNull { it.id == downloads.find(target, stream)?.id } else null
            WatchRoundButton(if (kept?.status == com.cosmotune.watch.WatchDownload.Status.DONE) CosmoIcons.Downloaded else CosmoIcons.Download, "Download", look, onClick = { download = true })
            val why = stream?.let { downloads.whyNot(it) } ?: "Nothing is playing yet."
            OrbitMenu(download, { download = false }, fonts = fonts, look = look, header = "Download", width = 320.dp, items = listOf(
                when {
                    stream?.protocol == com.cosmotune.watch.model.StreamProtocol.LOCAL_FILE -> OrbitMenuItem("On this device", "This copy plays from a file here", enabled = false) {}
                    kept?.status == com.cosmotune.watch.WatchDownload.Status.DONE -> OrbitMenuItem("Downloaded", "In Downloads", CosmoIcons.Downloaded) { controls.close(); WatchNav.go(WatchTab.DOWNLOADS) }
                    kept?.status == com.cosmotune.watch.WatchDownload.Status.DOWNLOADING -> OrbitMenuItem("Downloading", kept.fraction?.let { "${(it * 100).toInt()}%" } ?: "Starting", CosmoIcons.Download) { controls.close(); WatchNav.go(WatchTab.DOWNLOADS) }
                    stream != null && target != null && downloads.canDownload(stream) -> OrbitMenuItem("Download this copy", listOfNotNull(stream.source.pluginName, stream.label, sizeText(stream.sizeBytes)).joinToString(", "), CosmoIcons.Download) {
                        downloads.start(target, state.summary, stream, state.subtitleLine ?: listOfNotNull(stream.source.pluginName, stream.label).joinToString(", "))
                    }
                    else -> OrbitMenuItem("Can't download this copy", why, enabled = false) {}
                },
            ))
        }
        // Another player on this device (VLC, mpv, MX Player): for a codec this one cannot play, or a player the viewer prefers.
        if (!state.embedded && !controls.remote) WatchOpenElsewhere(state, controls, fonts, look)
        if (!state.embedded && !controls.remote && state.stream != null) WatchPlaybackInfoButton(state, look)
        if (wide) WatchCardChip("Watch together", look.ink, fonts, onClick = controls.watchTogether, icon = CosmoIcons.Together, enabled = watchTogether && state.target != null)
        else WatchRoundButton(CosmoIcons.Together, "Watch together", look, onClick = controls.watchTogether, enabled = watchTogether && state.target != null)
      }
    }
}

/**
 * Near the end of an episode: "Next episode in 8 s", what it is, Play now and Cancel. After several episodes in a row untouched,
 * "Still watching?" instead, with Keep watching and Not now.
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun NextEpisodeRow(state: WatchPlayerState, controls: WatchPlayerControls, wide: Boolean, fonts: OrbitFonts, look: OrbitLook) {
    val next = state.nextEpisode ?: return
    val asking = state.stillWatching
    val inMs = state.nextEpisodeInMs
    if (!asking && inMs == null) return
    val words: @Composable (Modifier) -> Unit = { m ->
        Column(m) {
            // A torrent's next video has no season or number of its own: its name alone.
            val queued = state.target is PlayTarget.Item
            OrbitLabel(if (asking) "Still watching?" else (if (queued) "Next video in " else "Next episode in ") + "${((inMs ?: 0) + 999) / 1000} s", fonts, look.accent)
            Text(if (queued) next.name else "S${next.season} E${next.number}, ${next.name}", style = fonts.title.copy(fontSize = 14.sp), color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val buttons: @Composable () -> Unit = {
        WatchCardChip(if (asking) "Keep watching" else "Play now", look.ink, fonts, onClick = controls.playNext, solid = true, onSolid = look.ground)
        WatchCardChip(if (asking) "Not now" else "Cancel", look.ink, fonts, onClick = controls.cancelNext)
    }
    if (wide) WatchRowFrame(look, Modifier.padding(bottom = 12.dp), height = 66.dp, highlighted = true, card = true) {
        WatchPicture(next.stillUrl, next.key.value, Modifier.padding(start = 2.dp).size(84.dp, 48.dp), radius = 12.dp)
        words(Modifier.weight(1f))
        buttons()
    } else WatchRowFrame(look, Modifier.padding(bottom = 12.dp), height = 118.dp, highlighted = true, card = true) {
        WatchPicture(next.stillUrl, next.key.value, Modifier.padding(start = 4.dp).size(84.dp, 48.dp), radius = 12.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            words(Modifier)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
        }
    }
}

/**
 * What is playing, flat on the page under the picture: the quiet line, the title and the episode line, and the buttons the picture does not have
 * (mute, audio, subtitles with their look and search, picture in picture, the picture size; for a live channel jump to live and
 * the channels on now). Play, the seek line, back and ahead, Skip intro and the chapters are on the picture (the player-controls
 * board the owner approved on 2026-11-30), so nothing shows twice. [slim] is the landscape phone's.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilmCard(
    state: WatchPlayerState,
    playing: Boolean,
    position: () -> Long,
    durationMs: Long,
    controls: WatchPlayerControls,
    view: VideoView,
    setView: (VideoView) -> Unit,
    fonts: OrbitFonts,
    look: OrbitLook,
    slim: Boolean,
    wide: Boolean = true,
    programme: String? = null,
    channels: List<com.cosmotune.watch.LiveNowItem> = emptyList(),
    onChannel: (com.cosmotune.watch.model.Channel) -> Unit = {},
    onMenuOpen: (Boolean) -> Unit = {},
) {
    val ink = look.ink
    var audio by remember { mutableStateOf(false) }
    // The phone's page is narrow: the title may take two lines, and Audio and Subtitles are round buttons so all the controls fit one line.
    val narrow = !wide && !slim
    var subtitles by remember { mutableStateOf(false) }
    var styleOpen by remember { mutableStateOf(false) }
    if (styleOpen) WatchSubtitleLookDialog { styleOpen = false }
    var screen by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf(false) }
    val menuOpen = audio || subtitles || screen || guide
    DisposableEffect(menuOpen) {
        onMenuOpen(menuOpen)
        onDispose { if (menuOpen) onMenuOpen(false) }
    }
    // The label is redrawn every half second, not every frame.
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(playing) { while (playing) { delay(500); tick++ } }
    val summary = state.summary
    Box(Modifier.fillMaxWidth().testTag("watch:card")) {
        Column(Modifier.padding(horizontal = 6.dp).padding(bottom = if (slim) 6.dp else 10.dp)) {
            val label = if (state.isLive) { tick; com.cosmotune.watch.LiveShift.label(durationMs, position()) } else run {
                tick
                val p = position()
                when (state.status) {
                    WatchPlayerStatus.RESOLVING -> "Finding the best copy"
                    WatchPlayerStatus.LOADING, WatchPlayerStatus.BUFFERING -> "Loading, ${longClock(p)}"
                    else -> (if (wide) "Now watching, " else "") + (if (durationMs > p) leftText(durationMs - p) else longClock(durationMs))
                }
            }
            OrbitLabel(label, fonts, ink.copy(alpha = 0.72f))
            Text(summary?.name ?: "Watch", style = fonts.heroTitle.copy(fontSize = if (slim) 20.sp else 24.sp, lineHeight = if (slim) 22.sp else 26.sp), color = ink,
                maxLines = if (narrow) 2 else 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            // A channel's line is what is on it now when the guide knows; its own line otherwise.
            (if (state.isLive && programme != null) programme else state.subtitleLine)?.let { Text(it, style = fonts.body, color = ink.copy(alpha = 0.82f), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp)) }
            FlowRow(Modifier.padding(top = if (slim) 8.dp else 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.isLive) {
                    // Behind live, it goes back to the live picture in what is kept; at live, it opens the channel again.
                    val behind = run { tick; com.cosmotune.watch.LiveShift.isBehind(durationMs, position()) }
                    if (behind) WatchRoundButton(CosmoIcons.Replay, "Jump to live", look, onClick = { controls.seekTo(durationMs) }, ink = ink)
                    else controls.retry?.let { WatchRoundButton(CosmoIcons.Replay, "Jump to live", look, onClick = it, ink = ink) }
                    if (channels.isNotEmpty()) Box {
                        WatchRoundButton(CosmoIcons.Queue, "Channels", look, onClick = { guide = true }, ink = ink)
                        OrbitMenu(guide, { guide = false }, fonts = fonts, look = look, header = "Also on now", items =
                            channels.map { row -> OrbitMenuItem(row.channel.name, row.now?.title) { onChannel(row.channel) } })
                    }
                }
                if (!controls.remote) WatchRoundButton(CosmoIcons.Volume, if (state.muted) "Unmute" else "Mute", look,
                    onClick = controls.toggleMute, ink = ink, on = state.muted)
                if (!controls.remote) Box {
                    // The audio track gets the waveform, so it does not read as a second Mute beside the speaker.
                    if (narrow) WatchRoundButton(CosmoIcons.Waveform, "Audio", look, onClick = { audio = true }, ink = ink)
                    else WatchCardChip("Audio", ink, fonts, onClick = { audio = true }, icon = CosmoIcons.Waveform)
                    OrbitMenu(audio, { audio = false }, fonts = fonts, look = look, header = "Audio", width = 300.dp,
                        items = watchAudioItems(state, controls))
                }
                if (!controls.remote) Box {
                    if (narrow) WatchRoundButton(CosmoIcons.Lyrics, "Subtitles", look, onClick = { subtitles = true }, ink = ink)
                    else WatchCardChip("Subtitles", ink, fonts, onClick = { subtitles = true }, icon = CosmoIcons.Lyrics)
                    OrbitMenu(subtitles, { subtitles = false }, fonts = fonts, look = look, header = "Subtitles", width = 300.dp, items = buildList {
                        add(OrbitMenuItem("Off", null, selected = state.selectedSubtitleId == null) { controls.selectSubtitle(null) })
                        state.subtitles.forEach { s -> add(OrbitMenuItem(s.label, listOfNotNull(s.sourceLabel, if (s.hearingImpaired) "SDH" else null).joinToString(", "), selected = s.id == state.selectedSubtitleId) { controls.selectSubtitle(s.id) }) }
                        add(OrbitMenuItem("Find more subtitles", "OpenSubtitles and your subtitle plugins", CosmoIcons.Search) { controls.searchSubtitles() })
                        add(OrbitMenuItem("Subtitle look", "Size, colour, background and height", CosmoIcons.Lyrics) { styleOpen = true })
                        if (state.selectedSubtitleId != null) {
                            add(OrbitMenuItem("Earlier by 0.5 s", "Now ${"%+.1f".format(state.subtitleDelayMs / 1000f)} s", keepOpen = true) { controls.subtitleDelay(state.subtitleDelayMs - 500) })
                            add(OrbitMenuItem("Later by 0.5 s", null, keepOpen = true) { controls.subtitleDelay(state.subtitleDelayMs + 500) })
                            if (controls.canAutoSync()) add(OrbitMenuItem("Sync automatically", state.subtitleSync.detail(), CosmoIcons.Waveform,
                                enabled = state.subtitleSync != com.cosmotune.watch.SubtitleSyncState.Listening, keepOpen = true) { controls.autoSync() })
                        }
                    })
                }
                controls.pictureInPicture?.let { WatchRoundButton(CosmoIcons.Pip, "Picture in picture", look, onClick = it, ink = ink) }
                Box {
                    WatchRoundButton(CosmoIcons.Canvas, "Picture size", look, onClick = { screen = true }, ink = ink)
                    OrbitMenu(screen, { screen = false }, fonts = fonts, look = look, header = "Picture size", items = listOf(
                        OrbitMenuItem("Fit", "Shows the full picture", selected = view == VideoView.WHOLE) { setView(VideoView.WHOLE) },
                        OrbitMenuItem("Fill", "Fills the frame and crops the edges", selected = view == VideoView.FILL) { setView(VideoView.FILL) },
                    ) + controls.pictures.map { choice ->
                        OrbitMenuItem(choice.label, choice.detail, selected = controls.picture == choice.filter) { controls.setPicture(choice.filter) }
                    } + listOfNotNull(controls.softwareDecoding?.let { on ->
                        OrbitMenuItem("Software decoding", if (on) "On: turn off for smoother, cooler playback" else "Try this if the picture stutters, tears or stays black",
                            selected = on) { controls.setSoftwareDecoding(!on) }
                    }))
                }
            }
        }
    }
}

/**
 * The player page while the host has no Watch player yet: the title's card and the copies the plugins found, so Play shows
 * what it would play.
 */
@Composable
private fun WatchPlayerUnavailable(route: WatchRoute.Play, actions: WatchActions, fonts: OrbitFonts, look: OrbitLook, frame: WatchFrame) {
    val sources by remember(route.target) { actions.repository.sources(route.target) }.collectAsState(null as SourcesState?)
    val (fill, _) = coverFill(route.summary?.backdropUrl ?: route.summary?.posterUrl, route.summary?.key?.value ?: route.target.key.value)
    Box(Modifier.fillMaxSize()) {
        WatchWash(fill, look)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = frame.padding) {
            frame.header?.let { header -> item { header() } }
            item {
                val title = route.summary?.name ?: "This title"
                val line = route.episode?.let { "S${it.season} E${it.number}, ${it.name}" }
                WatchMessage("Player", listOfNotNull(title, line).joinToString(", "),
                    "The Watch player is not connected on this device yet. These are the copies it would play, best first.", fonts, look,
                    Modifier.padding(horizontal = frame.side).padding(top = 22.dp))
            }
            item {
                Column(Modifier.padding(horizontal = frame.side).padding(top = 16.dp).widthIn(max = 600.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    sources?.streams.orEmpty().forEach { s ->
                        SourceRow(s, best = s == sources?.best, fonts = fonts, look = look, titleRuntimeMin = (route.target as? com.cosmotune.watch.model.PlayTarget.Film)?.runtimeMin)
                    }
                }
            }
        }
    }
}

/** The subtitle look editor in a dialog (the player's subtitle menus and Watch settings), kept for this viewer as it changes. */
@Composable
internal fun WatchSubtitleLookDialog(onDismiss: () -> Unit) {
    val repository = watchRepository()
    val preferences by repository.preferences.collectAsState()
    val scope = rememberCoroutineScope()
    val fonts = com.cosmotune.ui.orbit.orbitFonts()
    val look = com.cosmotune.ui.orbit.orbitLook()
    var fontMessage by remember { mutableStateOf<String?>(null) }
    val keep: (com.cosmotune.watch.WatchSubtitleStyle) -> Unit = { style -> scope.launch { repository.setPreferences(repository.preferences.value.copy(subtitles = style)) } }
    val pickFont = rememberFontFilePicker { name, bytes ->
        scope.launch {
            runCatching { repository.importSubtitleFont(name, bytes) }
                .onSuccess { path -> fontMessage = null; keep(repository.preferences.value.subtitles.copy(font = com.cosmotune.watch.SubtitleFont.YOURS, fontPath = path,
                    fontName = name.substringBeforeLast('.').take(40))) }
                .onFailure { fontMessage = it.message ?: "That font could not be used." }
        }
    }
    WatchDialog("Subtitles", "Subtitle look", onDismiss = onDismiss) {
        WatchSubtitleEditor(preferences.subtitles, keep, fonts, look, onImportFont = pickFont, fontMessage = fontMessage)
    }
}

/** "Open in another player": the players this device has, or why this copy cannot go to one; the film here pauses. */
@Composable
private fun WatchOpenElsewhere(state: WatchPlayerState, controls: WatchPlayerControls, fonts: OrbitFonts, look: OrbitLook) {
    val players = rememberExternalPlayers()
    if (players.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    Box {
        WatchRoundButton(CosmoIcons.Share, "Open in another player", look, onClick = { problem = null; open = true })
        val why = problem ?: externalBlock(state.stream)
        val title = listOfNotNull(state.summary?.name, state.subtitleLine).joinToString(", ").ifBlank { "Watch" }
        OrbitMenu(open, { open = false }, fonts = fonts, look = look, header = "Open in another player", width = 300.dp, items =
            if (why != null) listOf(OrbitMenuItem("Can't open elsewhere", why, enabled = false) {})
            else players.map { p -> OrbitMenuItem(p.name, "Plays this copy there", CosmoIcons.Play) {
                val stream = state.stream ?: return@OrbitMenuItem
                runCatching { p.open(stream, title) }.onSuccess { if (state.status == WatchPlayerStatus.PLAYING) controls.playPause() }
                    .onFailure { problem = "${p.name} did not open. ${it.message ?: ""}".trim(); open = true }
            } })
    }
}

/** The name of the chapter playing at [positionMs], when what plays has chapters. */
internal fun chapterAt(state: WatchPlayerState, positionMs: Long): String? =
    state.chapters.lastOrNull { it.startMs <= positionMs }?.title?.takeIf { state.chapters.size > 1 }

/** Every chapter with where it starts; the one playing is ticked, a tap goes to its start. */
private fun chapterItems(state: WatchPlayerState, positionMs: Long, seekTo: (Long) -> Unit): List<OrbitMenuItem> {
    val current = state.chapters.lastOrNull { it.startMs <= positionMs }
    return state.chapters.map { c -> OrbitMenuItem(c.title, longClock(c.startMs), selected = c == current) { seekTo(c.startMs) } }
}

/** The lines of Playback info: the copy, how it plays, and what the engine reports now. */
internal fun playbackInfoLines(state: WatchPlayerState, snapshot: com.cosmotune.watch.WatchEngineSnapshot): List<Pair<String, String>> {
    val s = state.stream ?: return emptyList()
    val method = when {
        s.isTorrent -> "Torrent, through Cosmotune's engine"
        s.protocol == com.cosmotune.watch.model.StreamProtocol.LOCAL_FILE -> "File on this device"
        s.label.startsWith("Transcoded") -> "Converted by your server"
        s.protocol == com.cosmotune.watch.model.StreamProtocol.HLS -> "Stream (HLS)"
        s.protocol == com.cosmotune.watch.model.StreamProtocol.DASH -> "Stream (DASH)"
        else -> "Direct play"
    }
    return listOfNotNull(
        "Source" to listOf(s.source.pluginName, s.label).joinToString(", "),
        "Play method" to method,
        s.container.takeIf { it != com.cosmotune.watch.model.Container.UNKNOWN }?.let { "Container" to it.name },
        (if (snapshot.videoWidth > 0) "${snapshot.videoWidth} × ${snapshot.videoHeight}" else s.qualityBadge)?.let { "Picture" to listOfNotNull(it, s.hdr).joinToString(", ") },
        s.videoCodec?.let { "Video codec" to it.uppercase() },
        state.audioTracks.firstOrNull { it.selected }?.let { a -> "Audio" to listOfNotNull(a.label, a.codec, a.channels?.let { "$it ch" }).joinToString(", ") },
        snapshot.bandwidthKbps?.takeIf { it > 0 }?.let { "Bitrate" to if (it >= 1000) "%.1f Mb/s".format(it / 1000f) else "$it kb/s" },
        snapshot.decoderName?.let { "Decoder" to it },
        "Dropped frames" to "${snapshot.droppedFrames}",
        s.sizeBytes?.let { sizeText(it) }?.let { "Size" to it },
    )
}

/** Playback info (Jellyfin's overlay and Stremio's stats, as a menu over the page, never over the picture). */
@Composable
private fun WatchPlaybackInfoButton(state: WatchPlayerState, look: OrbitLook) {
    val playback = LocalWatchPlayback.current ?: return
    val fonts = com.cosmotune.ui.orbit.orbitFonts()
    var open by remember { mutableStateOf(false) }
    Box {
        WatchRoundButton(CosmoIcons.Settings, "Playback info", look, onClick = { open = true })
        if (open) {
            val snapshot by playback.player.engine.snapshot.collectAsState()
            OrbitMenu(true, { open = false }, fonts = fonts, look = look, header = "Playback info", width = 340.dp,
                items = playbackInfoLines(state, snapshot).map { (k, v) -> OrbitMenuItem(k, v, enabled = false) {} })
        }
    }
}

/**
 * What the one player shows for Watch ([PlayerSpec]): the title and its line (a channel's programme on now), play, the seek bar
 * with the chapters and the thumbnails over it, captions (the last pick back on), the gear's lists (captions with their look and
 * search, audio, sources, the picture size, the channels on now), Episodes, the next episode, the speed, picture in picture, fill,
 * the desktop's mute, Go live for a channel behind its live picture, and the failure with Try again.
 */
internal fun watchSpec(
    state: WatchPlayerState,
    playing: Boolean,
    position: () -> Long,
    durationMs: Long,
    controls: WatchPlayerControls,
    view: VideoView,
    setView: (VideoView) -> Unit,
    onFullScreen: () -> Unit,
    programme: String?,
    channels: List<com.cosmotune.watch.LiveNowItem>,
    onChannel: (com.cosmotune.watch.model.Channel) -> Unit,
    onEpisodes: (() -> Unit)?,
    onSubtitleLook: () -> Unit,
    onSources: (() -> Unit)? = null,
): PlayerSpec {
    val failed = state.status == WatchPlayerStatus.ERROR || state.status == WatchPlayerStatus.NOT_FOUND
    val live = state.isLive
    val shift = live && com.cosmotune.watch.LiveShift.canShift(durationMs)
    val menus = buildList {
        if (!controls.remote) {
            add(PlayerMenu("Subtitles", state.subtitles.firstOrNull { it.id == state.selectedSubtitleId }?.label ?: "Off", CosmoIcons.Lyrics, buildList {
                add(OrbitMenuItem("Off", null, selected = state.selectedSubtitleId == null) { controls.selectSubtitle(null) })
                state.subtitles.forEach { s -> add(OrbitMenuItem(s.label, listOfNotNull(s.sourceLabel, if (s.hearingImpaired) "SDH" else null).joinToString(", ").ifBlank { null },
                    selected = s.id == state.selectedSubtitleId) { controls.selectSubtitle(s.id) }) }
                add(OrbitMenuItem("Find more subtitles", "OpenSubtitles and your subtitle plugins", CosmoIcons.Search) { controls.searchSubtitles() })
                add(OrbitMenuItem("Subtitle look", "Size, colour, background and height", CosmoIcons.Lyrics) { onSubtitleLook() })
                if (state.selectedSubtitleId != null) {
                    add(OrbitMenuItem("Earlier by 0.5 s", "Now ${"%+.1f".format(state.subtitleDelayMs / 1000f)} s", keepOpen = true) { controls.subtitleDelay(state.subtitleDelayMs - 500) })
                    add(OrbitMenuItem("Later by 0.5 s", null, keepOpen = true) { controls.subtitleDelay(state.subtitleDelayMs + 500) })
                    if (controls.canAutoSync()) add(OrbitMenuItem("Sync automatically", state.subtitleSync.detail(), CosmoIcons.Waveform,
                        enabled = state.subtitleSync != com.cosmotune.watch.SubtitleSyncState.Listening, keepOpen = true) { controls.autoSync() })
                }
            }))
            add(PlayerMenu("Audio", state.audioTracks.takeIf { it.size > 1 }?.firstOrNull { it.selected }?.label
                ?: com.cosmotune.watch.WatchSoundChoice.of(controls.sound).label, CosmoIcons.Waveform, watchAudioItems(state, controls)))
            if (state.streams.isNotEmpty() || state.sources != null) add(PlayerMenu("Sources",
                state.stream?.source?.pluginName, CosmoIcons.Queue,
                if (onSources == null) watchSourceItems(state, controls.switchStream) else emptyList(), openPicker = onSources))
        }
        add(PlayerMenu("Picture size", if (view == VideoView.FILL) "Fill" else "Fit", CosmoIcons.Canvas, listOf(
            OrbitMenuItem("Fit", "Shows the full picture", selected = view == VideoView.WHOLE) { setView(VideoView.WHOLE) },
            OrbitMenuItem("Fill", "Fills the frame and crops the edges", selected = view == VideoView.FILL) { setView(VideoView.FILL) },
        ) + controls.pictures.map { choice -> OrbitMenuItem(choice.label, choice.detail, selected = controls.picture == choice.filter) { controls.setPicture(choice.filter) } } +
            listOfNotNull(controls.softwareDecoding?.let { on ->
                OrbitMenuItem("Software decoding", null, selected = on) { controls.setSoftwareDecoding(!on) }
            })))
        if (live && channels.isNotEmpty()) add(PlayerMenu("Also on now", null, CosmoIcons.Explore,
            channels.map { row -> OrbitMenuItem(row.channel.name, row.now?.title) { onChannel(row.channel) } }))
    }
    val firstSubtitle = state.subtitles.firstOrNull()?.id
    return PlayerSpec(
        title = state.summary?.name ?: "Watch",
        subtitle = if (live && programme != null) programme.lineSequence().firstOrNull() else state.subtitleLine,
        playing = playing,
        position = position,
        durationMs = if (failed || (live && !shift)) 0L else durationMs,
        onPlayPause = controls.playPause,
        onSeek = controls.seekTo,
        buffered = controls.buffered,
        live = if (live) PlayerLive(behind = { com.cosmotune.watch.LiveShift.isBehind(durationMs, position()) }, onGoLive = { controls.seekTo(durationMs) }) else null,
        chapters = if (live) emptyList() else state.chapters.map { PlayerChapter(it.startMs, it.title) },
        captions = if (controls.remote) null else PlayerCaptions(on = state.selectedSubtitleId != null, available = state.subtitles.isNotEmpty(),
            onToggle = { controls.selectSubtitle(if (state.selectedSubtitleId != null) null else firstSubtitle) }),
        settings = menus,
        topActions = listOfNotNull(onEpisodes?.let { PlayerButton(com.cosmotune.ui.components.PlayerIcons.Episodes, "Episodes", it, testTag = "watch:episodes") }),
        onNext = if (state.nextEpisode != null) controls.playNext else null,
        speed = controls.speed.takeIf { !live },
        onPip = controls.pictureInPicture,
        volume = if (controls.remote) null else PlayerVolume({ if (state.muted) 0f else 1f }, null, state.muted, controls.toggleMute),
        onFullScreen = onFullScreen,
        fill = PlayerToggle(view == VideoView.FILL) { setView(if (it) VideoView.FILL else VideoView.WHOLE) },
        seekPreview = state.previews?.let { previews -> { at -> WatchSeekThumb(previews, at) } },
        problem = if (!failed) null else PlayerProblem(
            state.externalService?.let { "Available on $it" } ?: if (state.status == WatchPlayerStatus.NOT_FOUND) "No playable copy yet" else "This copy did not play",
            state.error ?: "The source could not start.",
            // In a watch-together room the room holds the film: Try again joins it again from where it is.
            onRetry = controls.retry ?: controls.watchTogether,
        ),
    )
}
