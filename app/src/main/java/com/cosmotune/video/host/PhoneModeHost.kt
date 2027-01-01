package com.cosmotune.video.host

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.core.util.Consumer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cosmotune.design.AppMode
import com.cosmotune.design.AppModes
import com.cosmotune.music.auth.SignInRequest
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.podio.openPhonePlayer
import com.cosmotune.ui.modes.LocalModeLinks
import com.cosmotune.ui.modes.ModeLinks
import com.cosmotune.ui.theme.CosmoShellState
import com.cosmotune.ui.theme.LocalCosmoShell
import com.cosmotune.video.ui.CosmoVideoApp
import com.cosmotune.video.ui.PendingVideo
import com.cosmotune.video.ui.VideoHostLinks
import com.cosmotune.video.ui.player.EmbeddedYoutubePlayer
import com.cosmotune.music.ui.room.PhoneRoomLauncher
import com.cosmotune.ui.room.LocalRoomLauncher
import com.cosmotune.music.playback.LinkRequest
import com.cosmotune.music.playback.MusicLink

/**
 * The phone's root while Video mode exists (hook table row 6): `MainActivity` draws Music's root, `CosmotuneApp`, inside [music], and
 * this host draws it, or Video's screen ([CosmoVideoApp]) in its place, by the stored mode ([com.cosmotune.settings.CosmoLookSettings.mode]).
 *
 * Video is drawn only when there is a shell (always, under `CosmoLookTheme`), the stored mode is Video and Video is available
 * ([AppModes.available]); in every other case Music is drawn, so with the mode on Music the app is as it was. A stored
 * mode that is not available (Video, after Video was switched off again) is reset to Music.
 * The two are never composed together: each stands in its own [androidx.compose.runtime.saveable.SaveableStateHolder] slot, so a
 * flip of the mode keeps what a screen saved with `rememberSaveable` (the tab, the scroll position, Video's pages) and brings it back
 * when the mode comes back.
 *
 * What leaves composition when the mode flips: everything that Music's root holds in `remember` (its controller connection, its
 * transient state, its effects) is released and rebuilt on the way back; what it holds in `rememberSaveable` is kept by the
 * holder; the activity-scoped view models stay, and so does the music service, which keeps playing until a video takes audio
 * focus (the platform then pauses Music, which is why [VideoHostLinks.pauseMusic] is empty here). The host itself stays composed
 * across the flip, so the video that Music asked for (`asked` below) lives through it.
 *
 * Links that other apps hand to the activity ([MusicLink]) are served inside Music's composition. While Video is on screen a link to
 * one video is Video's (it opens the watch page); any other (an album, an artist, a search, "play music") switches the mode to Music so that
 * Music serves it.
 *
 * Music's own way into Video, "Watch the music video" in its Now Playing (spec section 9), reads [LocalModeLinks], which this host
 * provides around both slots only while Video is available and there is a shell ([phoneModeLinks]); otherwise Music sees null
 * and draws no such tool.
 */
@Composable
fun PhoneModeHost(windowWidth: Dp, windowHeight: Dp, music: @Composable () -> Unit) {
    val shell = LocalCosmoShell.current
    val mode = shell?.settings?.mode?.collectAsStateWithLifecycle()?.value ?: AppMode.MUSIC
    val videoShell = shell?.takeIf { mode == AppMode.VIDEO && AppModes.available(AppMode.VIDEO) }
    // Video's account is Music's sign-in, published by MainViewModel; a launch straight into Video has composed no Music yet, so the
    // view model is asked for here, and the account is known as soon as Video opens.
    if (videoShell != null) androidx.lifecycle.viewmodel.compose.viewModel<com.cosmotune.music.ui.MainViewModel>()
    // A stored mode that does not work (Video, after Video was switched off again) becomes Music: Music's own chrome draws only for the
    // stored mode, so without this a Music root would stand without its tab bar and its mini player.
    if (shell != null && !AppModes.available(mode)) LaunchedEffect(mode) { shell.settings.setMode(AppMode.MUSIC) }
    val holder = rememberSaveableStateHolder()
    var commonSettings by androidx.compose.runtime.saveable.rememberSaveable {
        mutableStateOf<com.cosmotune.ui.settings.SettingsCategory?>(null)
    }
    val openCommonSettings: (com.cosmotune.ui.settings.SettingsCategory) -> Unit = remember { { commonSettings = it } }
    val fullScreenWindow: com.cosmotune.ui.fullscreen.FullScreenWindowHost = remember {
        { exit, landscape, content -> com.cosmotune.video.ui.watch.WatchFullWindow(exit, landscape, content) }
    }
    // Video asks for the Google sign-in in place: PhoneVideo draws the one login screen over Video (see there); Music is not made the mode.
    // A video that Music asked for ("Watch the music video", Y-26 sets it); Video opens it first.
    val asked = remember { mutableStateOf<PendingVideo?>(null) }
    OpenVideoFiles(shell, asked)
    // Route at the common host. A Settings dialog owns a second Music composition,
    // and must not consume an incoming action or cover the destination underneath.
    val musicLink by MusicLink.pending.collectAsStateWithLifecycle()
    LaunchedEffect(musicLink, shell) {
        val link = musicLink ?: return@LaunchedEffect
        commonSettings = null
        if (shell != null && mode != AppMode.MUSIC && (mode != AppMode.VIDEO || belongsToMusic(link))) {
            shell.settings.setMode(AppMode.MUSIC)
        }
    }
    val jamInvite by com.cosmotune.music.data.listentogether.JamInviteLink.pending.collectAsStateWithLifecycle()
    val preview by com.cosmotune.music.widget.PreviewTile.pending.collectAsStateWithLifecycle()
    val openPlayer by com.cosmotune.music.playback.PlayerDeepLink.pending.collectAsStateWithLifecycle()
    LaunchedEffect(jamInvite, preview, openPlayer, shell) {
        if (jamInvite != null || preview || openPlayer) {
            commonSettings = null
            if (shell != null && mode != AppMode.MUSIC) shell.settings.setMode(AppMode.MUSIC)
        }
    }
    LaunchedEffect(asked.value) {
        if (asked.value != null) commonSettings = null
    }
    // A video the room plays ([RoomVideo]) is opened the same way: the video first, then the mode.
    val roomVideo = RoomVideo.opening.collectAsStateWithLifecycle()
    LaunchedEffect(roomVideo.value, shell) {
        val wanted = roomVideo.value ?: return@LaunchedEffect
        if (shell != null && AppModes.available(AppMode.VIDEO)) {
            asked.value = wanted
            shell.settings.setMode(AppMode.VIDEO)
        }
        RoomVideo.opening.value = null
    }
    // A Watch install or pack link opened from another app ([com.cosmotune.music.watch.AndroidWatch.consume]) opens Watch, where
    // its sheet waits.
    val watchLink = com.cosmotune.watch.WatchLinks.pending.collectAsStateWithLifecycle()
    LaunchedEffect(watchLink.value, shell) {
        if (watchLink.value != null && shell != null && AppModes.available(AppMode.WATCH)) {
            commonSettings = null
            shell.settings.setMode(AppMode.WATCH)
        }
    }
    // A radio station link opened from another app ([com.cosmotune.podio.PodioIntentLink]) opens Podio, where Add a station waits.
    val stationLink = com.cosmotune.podio.PodioLinks.pending.collectAsStateWithLifecycle()
    LaunchedEffect(stationLink.value, shell) {
        if (stationLink.value != null && shell != null && AppModes.available(AppMode.PODIO)) {
            commonSettings = null
            shell.settings.setMode(AppMode.PODIO)
        }
    }
    // A book the Reading now widget opens ([com.cosmotune.reading.ReadingWidget]): Read becomes the mode and opens it.
    val readBook = com.cosmotune.reading.ui.ReadingAndroidShelf.pendingBook.collectAsStateWithLifecycle()
    LaunchedEffect(readBook.value, shell) {
        if (readBook.value != null && shell != null && AppModes.available(AppMode.READ)) {
            commonSettings = null
            shell.settings.setMode(AppMode.READ)
        }
    }
    // A Watch item the room opens here ([com.cosmotune.music.watch.RoomWatch]): Watch becomes the mode, its player page attached.
    val roomWatch = com.cosmotune.music.watch.RoomWatch.opening.collectAsStateWithLifecycle()
    LaunchedEffect(roomWatch.value, shell) {
        val (target, summary) = roomWatch.value ?: return@LaunchedEffect
        if (shell != null && AppModes.available(AppMode.WATCH)) {
            commonSettings = null
            shell.settings.setMode(AppMode.WATCH)
            com.cosmotune.ui.watch.WatchNav.showPlaying(target, summary)
        }
        com.cosmotune.music.watch.RoomWatch.opening.value = null
    }
    // Music's way into Video: no shell (no theme above) or Video not available, no links. One identity per shell, so the static
    // local does not change from frame to frame.
    val links = remember(shell, asked) { shell?.let { phoneModeLinks(it.settings, asked) } }
    val songController = com.cosmotune.music.playback.rememberMediaController()
    val songTransport = remember(songController, shell) {
        songController?.let { controller ->
            com.cosmotune.ui.modes.SongVideoTransport(
                currentId = { controller.currentMediaItem?.mediaId },
                pause = controller::pause,
                resume = { ms, play ->
                    controller.seekTo(ms)
                    shell?.settings?.setMode(AppMode.MUSIC)
                    if (play) controller.play()
                },
            )
        }
    }
    val profileAction: (@Composable () -> Unit)? = if (shell != null && (mode == AppMode.MANGA || mode == AppMode.READ || mode == AppMode.PODIO || mode == AppMode.WATCH)) {
        { com.cosmotune.ui.chrome.PhoneModeProfileButton(shell.settings, mode) }
    } else null
    // The Spotlight, around every mode: the strip under each page's top bar, its sheet, the reminders and goals.
    val liveContext = LocalContext.current
    val liveSettings = com.cosmotune.ui.live.rememberLiveNowSettings()
    val notificationPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    val live = remember(shell, liveSettings, liveContext) {
        shell?.let {
            com.cosmotune.ui.live.LiveNowHost(
                events = { interest -> com.cosmotune.music.watch.AndroidWatch.repository(liveContext).liveEvents(interest) },
                settings = liveSettings,
                play = com.cosmotune.ui.live.watchModePlay(it.settings),
                detail = { event -> com.cosmotune.music.watch.AndroidWatch.repository(liveContext).matchDetail(event) },
                following = {
                    com.cosmotune.ui.live.spotlightFollowing(java.io.File(liveContext.filesDir, "cosmotune-listening.json"),
                        com.cosmotune.podio.PodioRefreshWorker.libraryFile(liveContext),
                        com.cosmotune.music.watch.AndroidWatch.repository(liveContext), it.settings)
                },
                scheduleProgramme = { event, enabled ->
                    com.cosmotune.music.watch.ProgrammeReminderWorker.schedule(liveContext, event, enabled)
                    if (enabled && android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(liveContext,
                            android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
            )
        }
    }
    if (live != null) com.cosmotune.ui.live.LiveNowReminders(live)
    // Music sets its bars' glyphs itself (it knows when its player is up); every other mode draws them for its own ground, so a dark
    // mode is never left with the dark icons a light page before it asked for.
    val otherMode = shell != null && (mode == AppMode.MANGA || mode == AppMode.READ || mode == AppMode.PODIO || mode == AppMode.WATCH || videoShell != null)
    // Over a page's own picture (Watch's stage) the clock is light whatever the theme; when the picture leaves, the ground decides again.
    if (otherMode) {
        val ground = com.cosmotune.music.ui.theme.GroundUnderStatusBar.colour ?: com.cosmotune.ui.orbit.orbitLook().ground
        val pictured = com.cosmotune.music.ui.theme.PictureUnderStatusBar.shown
        androidx.compose.runtime.key(pictured, ground) {
            com.cosmotune.music.ui.theme.SystemBarGlyphsOn(ground)
            if (pictured) com.cosmotune.music.ui.theme.StatusBarIcons(dark = false)
        }
    }
    // The room, around every mode: "Play in room" on any page, the room icon, the full-screen room and its video ([RoomVideo]).
    com.cosmotune.music.ui.room.PhoneRoomRoot(RoomVideo) {
    CompositionLocalProvider(com.cosmotune.ui.live.LocalLiveNow provides live, com.cosmotune.ui.live.LocalLiveNowInPage provides (live != null)) {
    CompositionLocalProvider(
        com.cosmotune.ui.blocks.LocalModeProfileAction provides profileAction,
        // Settings in every mode's profile menu opens the common Settings over that mode (drawn below, outside every branch).
        com.cosmotune.ui.settings.LocalOpenCommonSettings provides openCommonSettings,
    ) {
    // The one full-screen player's window (Now Playing's Cinema, Video's and Watch's full screen): a dialog drawn into the cutout
    // with the system bars hidden.
    CompositionLocalProvider(
        LocalModeLinks provides links?.takeIf { AppModes.available(AppMode.VIDEO) },
        com.cosmotune.ui.modes.LocalSongVideoTransport provides songTransport,
        com.cosmotune.ui.fullscreen.LocalFullScreenWindow provides fullScreenWindow,
    ) {
        // The common Settings, over whichever mode is drawn: a second Music root in its own window, asked through
        // LocalCommonSettingsRequest to show only Settings at the chosen section. It belongs to no mode's branch below.
        commonSettings?.let { category ->
            val closeSettings = { commonSettings = null }
            androidx.compose.ui.window.Dialog(
                onDismissRequest = closeSettings,
                properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                androidx.compose.runtime.key(category) {
                    CompositionLocalProvider(
                        com.cosmotune.ui.settings.LocalCommonSettingsRequest provides com.cosmotune.ui.settings.CommonSettingsRequest(category, closeSettings),
                    ) { music() }
                }
            }
        }
        if (shell != null && mode == AppMode.MANGA) holder.SaveableStateProvider("manga") {
            androidx.activity.compose.BackHandler { shell.settings.setMode(AppMode.MUSIC) }
            // Manga, Read and Watch paint no ground of their own; the window under them is black in both themes. Music's small player
            // stands above their bar, so music (or a podcast) that keeps playing has its control on screen.
            CompositionLocalProvider(com.cosmotune.ui.shell.LocalCosmoMusicMini provides rememberPhoneMusicMini(shell.settings)) {
                com.cosmotune.ui.theme.ModeGround { com.cosmotune.manga.ui.MangaApp(onMusic = { shell.settings.setMode(AppMode.MUSIC) }, showLeave = true) }
            }
        }
        else if (shell != null && mode == AppMode.READ) holder.SaveableStateProvider("read") {
            androidx.activity.compose.BackHandler { shell.settings.setMode(AppMode.MUSIC) }
            CompositionLocalProvider(com.cosmotune.ui.shell.LocalCosmoMusicMini provides rememberPhoneMusicMini(shell.settings)) {
                // Audiobooks play on the app's own player, so they go on with the screen off and show in Music's small player.
                val readContext = LocalContext.current.applicationContext
                CompositionLocalProvider(
                    com.cosmotune.reading.ui.LocalReadingAudio provides com.cosmotune.reading.rememberPhoneReadingAudio(),
                    com.cosmotune.reading.ui.LocalReadingDownloads provides { com.cosmotune.music.watch.AndroidWatch.downloads(readContext) },
                ) {
                    com.cosmotune.ui.theme.ModeGround { com.cosmotune.reading.ui.ReadApp(onMusic = { shell.settings.setMode(AppMode.MUSIC) }, showLeave = true) }
                }
            }
        }
        else if (shell != null && mode == AppMode.PODIO) holder.SaveableStateProvider("podio") {
            com.cosmotune.podio.PhonePodioPage(onMusic = { shell.settings.setMode(AppMode.MUSIC) })
        }
        else if (shell != null && mode == AppMode.WATCH) holder.SaveableStateProvider("watch") {
            // Back closes Watch's top page, then goes Home, then leaves for Music.
            androidx.activity.compose.BackHandler { if (!com.cosmotune.ui.watch.WatchNav.back()) shell.settings.setMode(AppMode.MUSIC) }
            val watchContext = LocalContext.current
            WatchSearchInputMode()
            val repository = remember(watchContext) { com.cosmotune.music.watch.AndroidWatch.repository(watchContext).also(com.cosmotune.ui.watch.WatchBackend::install) }
            val playback = rememberPhoneWatchPlayback(watchContext)
            val downloads = remember(watchContext) { com.cosmotune.music.watch.AndroidWatch.downloads(watchContext) }
            // In a room, the Plugins page offers this member's add-ons in its chat and lists the packs the others offered.
            val roomCode = com.cosmotune.music.data.room.PhoneRooms.code.collectAsStateWithLifecycle()
            val packScope = androidx.compose.runtime.rememberCoroutineScope()
            val roomPacks = if (roomCode.value != null) remember(packScope) {
                com.cosmotune.ui.watch.WatchRoomPacks.of(com.cosmotune.music.data.room.PhoneRooms.room, { com.cosmotune.music.data.room.PhoneRooms.selfUid },
                    { text -> com.cosmotune.music.data.room.PhoneRooms.sendChat(text) }, packScope)
            } else null
            com.cosmotune.ui.watch.ProvideWatch(repository = repository, playback = playback, downloads = downloads, roomPacks = roomPacks,
                qrCode = { payload, size -> com.cosmotune.music.ui.components.QrCode(payload, size = size) }) {
                com.cosmotune.ui.theme.ModeGround {
                    com.cosmotune.ui.watch.WatchApp(
                        contentPadding = androidx.compose.foundation.layout.WindowInsets.safeDrawing.asPaddingValues(),
                        showNavigation = true,
                    )
                }
            }
        }
        else if (videoShell == null) holder.SaveableStateProvider("music") { music() }
        // While the room screen draws the room's video over the app ([RoomVideo.covered]), Video's pages step aside so the one player
        // has one picture; the holder keeps what they saved, as on a mode flip.
        else if (RoomVideo.covered) Unit
        else holder.SaveableStateProvider("video") { PhoneVideo(videoShell, windowWidth, windowHeight, asked) }
    }
    }
    }
    }
    // The picture-in-picture window is the app: a film or a song's video kept there after its page went (a link switched the
    // mode) is drawn over everything, so the small window keeps showing it.
    com.cosmotune.ui.pip.PipKeptPicture()
}

/**
 * Music's player for Read's and Manga's dock ([com.cosmotune.ui.shell.LocalCosmoMusicMini]): the music service's controller, as
 * Podio's page binds it, so what keeps playing under those modes (a song, an episode, a station) has its small player. Play and
 * next go to the service; a tap opens the player where it lives: Podio's for an episode or a station, Music's for a song (Music
 * becomes the mode and its root opens Now Playing, as a widget tap does).
 */
@Composable
private fun rememberPhoneMusicMini(settings: CosmoLookSettings): com.cosmotune.ui.shell.CosmoMusicMini {
    val controller = com.cosmotune.music.playback.rememberMediaController()
    val state = com.cosmotune.music.playback.rememberPlayerState(controller)
    return com.cosmotune.ui.shell.CosmoMusicMini(
        song = state.song,
        isPlaying = state.isPlaying,
        isLoading = state.isLoading,
        position = state.position,
        durationMs = state.durationMs,
        onPlayPause = { controller?.let { if (it.isPlaying) it.pause() else it.play() } },
        onNext = { controller?.seekToNextMediaItem() },
        onExpand = {
            settings.openPhonePlayer(controller?.currentMediaItem?.mediaId ?: state.song?.videoId) {
                settings.setMode(AppMode.MUSIC)
                com.cosmotune.music.playback.PlayerDeepLink.request()
            }
        },
    )
}

/**
 * Watch's player on the phone: [com.cosmotune.music.watch.AndroidWatch.player] on Video mode's Media3 engine, built the first time a
 * player page opens, its picture drawn with the engine's own surface as Video's watch page draws it. Audio focus keeps Music and
 * Watch from playing over each other, as it does for Video.
 */
@Composable
private fun rememberPhoneWatchPlayback(context: Context): com.cosmotune.ui.watch.WatchPlayback? {
    val stack = com.cosmotune.ui.watch.WatchNav.stack.collectAsStateWithLifecycle()
    val wanted = stack.value.any { it is com.cosmotune.ui.watch.WatchRoute.Play }
    val player = remember(context, wanted) {
        if (wanted || com.cosmotune.music.watch.AndroidWatch.playerBuilt) runCatching { com.cosmotune.music.watch.AndroidWatch.player(context) }.getOrNull() else null
    }
    return remember(player) {
        player?.let { p ->
            val graph = com.cosmotune.video.graph.androidVideoGraph(context.applicationContext)
            com.cosmotune.ui.watch.WatchPlayback(p,
                roomHolds = { key -> com.cosmotune.music.watch.RoomWatch.holds(key.value) },
                embedded = { modifier ->
                    // The room overlays this page and owns the only visible instance of the player.
                    val room = LocalRoomLauncher.current as? PhoneRoomLauncher
                    if (room == null || !room.inRoom || !room.isOpen) EmbeddedYoutubePlayer(graph.playback, modifier)
                },
            ) { scale, modifier ->
                graph.surface?.Surface(modifier,
                    if (scale == com.cosmotune.ui.watch.WatchSurfaceScale.CROP) com.cosmotune.video.player.VideoScale.FILL else com.cosmotune.video.player.VideoScale.FIT)
            }
        }
    }
}

/** Video's screen with the phone's links, and the routing of the links that arrive while it is on screen. */
@Composable
private fun PhoneVideo(shell: CosmoShellState, windowWidth: Dp, windowHeight: Dp, asked: MutableState<PendingVideo?>) {
    val request = MusicLink.pending.collectAsStateWithLifecycle()
    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize()) {
    val links = rememberPhoneLinks(shell, asked, request)
    // The room's video follower reaches Video's player through the graph these links build ([RoomVideo.Attach]).
    RoomVideo.Attach(links)
    CosmoVideoApp(windowWidth, windowHeight, links)
    // The one Google sign-in of the app, opened from Video's account sheet and drawn over Video: the same screen and the same
    // validation Music uses (MainViewModel.onWebSession), so one sign-in serves both modes and Video stays where it was.
    val signIn = SignInRequest.pending.collectAsStateWithLifecycle()
    if (signIn.value) {
        val viewModel = androidx.lifecycle.viewmodel.compose.viewModel<com.cosmotune.music.ui.MainViewModel>()
        com.cosmotune.music.auth.YouTubeSignInOverlay(
            mode = com.cosmotune.music.auth.WebSessionMode.SIGN_IN,
            viewModel = viewModel,
            initialCookie = null,
            onClose = { SignInRequest.handled() },
            onSignedIn = { SignInRequest.handled() },
        )
    }
    }
}

/**
 * The links Video gets from the phone: leave for Music, "play as a song" (Music serves a track link as it does for one shared from
 * another app), a video waiting to be opened and that it was. [asked] is read first, then a pending [LinkRequest.Track]; both are
 * snapshot state, so a link that arrives while Video is open is noticed.
 */
@Composable
private fun rememberPhoneLinks(shell: CosmoShellState, asked: MutableState<PendingVideo?>, request: State<LinkRequest?>): VideoHostLinks =
    remember(shell, asked, request) {
        val settings = shell.settings
        VideoHostLinks(
            switchToMusic = { settings.setMode(AppMode.MUSIC) },
            playAsSong = { id, _, _, _ ->
                // The mode first: the request must be pending when Music is already the mode, or Video would take it for its own.
                settings.setMode(AppMode.MUSIC)
                MusicLink.consume(Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/watch?v=" + Uri.encode(id))))
            },
            // Audio focus pauses Music when the video starts (the platform's rule, W2).
            pauseMusic = {},
            pendingVideo = { asked.value ?: if (settings.mode.value == AppMode.VIDEO) videoOf(request.value) else null },
            onPendingHandled = {
                if (asked.value != null) asked.value = null
                else (request.value as? LinkRequest.Track)?.let(MusicLink::handled)
            },
        )
    }

/**
 * Music's way into Video on the phone (spec section 9): "Watch the music video" keeps the video and its moment in [asked], which
 * [rememberPhoneLinks] hands to Video first, then makes Video the mode, so Video opens the watch page as it appears. Music is left
 * playing: the video takes audio focus when it starts, and the platform pauses Music then (W2).
 */
internal fun phoneModeLinks(settings: CosmoLookSettings, asked: MutableState<PendingVideo?>): ModeLinks = object : ModeLinks {
    override fun watchSongVideo(session: com.cosmotune.ui.modes.SongVideoSession, title: String, artist: String) {
        asked.value = PendingVideo(session.videoId, session.startMs, song = session)
        settings.setMode(AppMode.VIDEO)
    }
    override fun watchMusicVideo(videoId: String, title: String, artist: String, atVideoMs: Long?) {
        asked.value = PendingVideo(videoId, atVideoMs)
        settings.setMode(AppMode.VIDEO)
    }
}

/**
 * A video file that another app opens with Cosmotune ("Open with" in a file manager, a gallery, a download) is Video's, and plays in its
 * local player: the activity's launch intent and every later one ([ComponentActivity.addOnNewIntentListener]) are read here, so the
 * activity itself knows nothing of Video. The file is handed to Video as the video [asked] waits for, and the mode becomes Video; where
 * Video is not available the file is dropped.
 */
@Composable
private fun OpenVideoFiles(shell: CosmoShellState?, asked: MutableState<PendingVideo?>) {
    val context = LocalContext.current
    DisposableEffect(context, shell, asked) {
        val activity = context.findComponentActivity()
        if (activity == null) {
            onDispose { }
        } else {
            val open = { intent: Intent? ->
                val file = LocalVideoLink.read(activity, intent)
                if (file != null && shell != null && AppModes.available(AppMode.VIDEO)) {
                    asked.value = file
                    shell.settings.setMode(AppMode.VIDEO)
                }
            }
            open(activity.intent)
            val listener = Consumer<Intent> { open(it) }
            activity.addOnNewIntentListener(listener)
            onDispose { activity.removeOnNewIntentListener(listener) }
        }
    }
}

/** Watch's search makes room for the keyboard itself: Android's push could move the whole rail and the newly compacted field above the
 * screen, especially in landscape. */
@Composable
private fun WatchSearchInputMode() {
    val tab by com.cosmotune.ui.watch.WatchNav.tab.collectAsStateWithLifecycle()
    val stack by com.cosmotune.ui.watch.WatchNav.stack.collectAsStateWithLifecycle()
    com.cosmotune.ui.search.HoldWindowForKeyboard(tab == com.cosmotune.ui.watch.WatchTab.SEARCH && stack.isEmpty())
}

private tailrec fun Context.findComponentActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findComponentActivity()
    else -> null
}

/** The video that a link asks for, or null: only a link to one video ([LinkRequest.Track]) is Video's. */
internal fun videoOf(request: LinkRequest?): PendingVideo? = (request as? LinkRequest.Track)?.let { link ->
    PendingVideo(link.videoId, link.positionMs.takeIf { it > 0L })
}

/** Whether a link that arrived while Video is on screen is Music's (a page, a search, "play music"): the host then leaves Video. */
internal fun belongsToMusic(request: LinkRequest?): Boolean = request != null && request !is LinkRequest.Track
