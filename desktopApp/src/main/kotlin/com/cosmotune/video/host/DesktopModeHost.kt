package com.cosmotune.video.host

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import com.cosmotune.design.AppMode
import com.cosmotune.design.AppModes
import com.cosmotune.desktop.LocalCosmoPlayPause
import com.cosmotune.desktop.LocalCosmoPlaying
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.ui.modes.ModeLinks
import com.cosmotune.ui.theme.LocalCosmoShell
import com.cosmotune.video.graph.stopVideoForMusic
import com.cosmotune.video.ui.PendingVideo
import com.cosmotune.video.ui.VideoHostLinks
import com.cosmotune.video.ui.desktop.VideoDesktopPage
import com.cosmotune.video.ui.player.EmbeddedYoutubePlayer
import com.cosmotune.music.data.model.Song

/**
 * The desktop's side of Video mode (hook table rows 8 and 9). The window keeps Music's frame; while the stored mode is Video
 * ([desktopVideoShown]) the page, the sidebar, the top bar's back button and drawer entries and the keys follow it, and the music
 * player bar and side panel stand aside. [active] is the same fact for code that is not composable (the window's key handler), kept up
 * to date by [desktopVideoShown].
 */
object DesktopModeHost {
    /** True while Video is the mode that is drawn. Written by [desktopVideoShown] from a side effect; read by the key handler. */
    @Volatile
    var active: Boolean = false
    @Volatile var mangaActive: Boolean = false
    @Volatile var podioActive: Boolean = false
    @Volatile var watchActive: Boolean = false

    /** True while Read's or Manga's reader is open: the music player bar, which stands under their pages, steps aside for it. */
    var readerOpen: Boolean by mutableStateOf(false)

    /**
     * A video waiting to be opened, set by the host when Music asks for one ("Watch the music video", Y-26). It is snapshot state, so a
     * request that arrives while Video is open is noticed; [DesktopVideoPage]'s links read it and clear it when the page is opened.
     */
    var askedVideo: PendingVideo? by mutableStateOf(null)

    /** A link from outside (the browser add-on) asked for a video: Video mode is shown first, then its watch page opens. */
    var linkWantsVideo: Boolean by mutableStateOf(false)

    fun openFromLink(videoId: String, startMs: Long?) {
        askedVideo = PendingVideo(videoId, startMs)
        linkWantsVideo = true
    }
}

/** "Play this song" in Music, provided by the desktop root ([rememberStableSongAction], Y-26); null where nothing provides it. */
val LocalDesktopPlaySong = staticCompositionLocalOf<((Song) -> Unit)?> { null }

/**
 * Whether Video is the mode that is drawn: there is a shell (a CosmoLookTheme), the stored mode is Video and Video is available
 * ([AppModes.available]); the phone's host uses the same rule. It reads the stored mode, so a composable that calls it recomposes when
 * the mode changes, and it keeps [DesktopModeHost.active] equal to the answer.
 */
@Composable
fun desktopVideoShown(): Boolean {
    val shell = LocalCosmoShell.current
    val mode = shell?.settings?.mode?.collectAsState()?.value ?: AppMode.MUSIC
    val shown = shell != null && mode == AppMode.VIDEO && AppModes.available(AppMode.VIDEO)
    // A stored mode that does not work (Video, after Video was switched off again) becomes Music: Music's own chrome draws only for the
    // stored mode, so without this the Music window would stand without its bottom bar.
    if (shell != null && !AppModes.available(mode)) LaunchedEffect(mode) { shell.settings.setMode(AppMode.MUSIC) }
    if (shell != null && DesktopModeHost.linkWantsVideo && AppModes.available(AppMode.VIDEO)) LaunchedEffect(Unit) {
        DesktopModeHost.linkWantsVideo = false
        if (mode != AppMode.VIDEO) shell.settings.setMode(AppMode.VIDEO)
    }
    SideEffect { DesktopModeHost.active = shown }
    return shown
}

/**
 * Whether Video's own player has something on (a video or a local file, playing or paused, on its page or in the capsule). Only
 * then does Music's player bar stand aside in Video mode: while Video plays nothing, music that goes on keeps its control on screen.
 */
@Composable
fun desktopVideoPlaying(): Boolean {
    val graph = com.cosmotune.video.graph.desktopVideoGraph(build = false) ?: return false
    val state = graph.playback.state.collectAsState().value
    return state.item != null && state.status != com.cosmotune.video.player.PlayerStatus.IDLE && state.status != com.cosmotune.video.player.PlayerStatus.ENDED
}

/** Manga and Read leave the music service running but own page navigation and keyboard input. */
@Composable
fun desktopMangaShown(): Boolean {
    val shell = LocalCosmoShell.current
    val mode = shell?.settings?.mode?.collectAsState()?.value ?: AppMode.MUSIC
    val shown = shell != null && (mode == AppMode.MANGA || mode == AppMode.READ) && AppModes.available(mode)
    SideEffect { DesktopModeHost.mangaActive = shown }
    return shown
}

@Composable fun desktopPodioShown(): Boolean {
    val mode = LocalCosmoShell.current?.settings?.mode?.collectAsState()?.value
    val shown = mode == AppMode.PODIO
    SideEffect { DesktopModeHost.podioActive = shown }
    return shown
}

/** Watch (films, series, live TV) owns the page, the sidebar and the keys; the music player bar and side panel stand aside. */
@Composable fun desktopWatchShown(): Boolean {
    val shell = LocalCosmoShell.current
    val mode = shell?.settings?.mode?.collectAsState()?.value
    val shown = shell != null && mode == AppMode.WATCH && AppModes.available(AppMode.WATCH)
    SideEffect { DesktopModeHost.watchActive = shown }
    return shown
}

/**
 * Watch's page in the window's content area. The sidebar carries its tabs ([com.cosmotune.ui.watch.WatchNav]); the repository is
 * the desktop's real one ([com.cosmotune.desktop.DesktopWatch.repository], also installed as [com.cosmotune.ui.watch.WatchBackend]'s),
 * and QR codes are drawn with the desktop's zxing.
 */
@Composable
fun DesktopWatchPage(contentPadding: PaddingValues) {
    val repository = remember { com.cosmotune.desktop.DesktopWatch.repository.also(com.cosmotune.ui.watch.WatchBackend::install) }
    val playback = rememberDesktopWatchPlayback()
    val downloads = remember { com.cosmotune.desktop.DesktopWatch.downloads }
    // In a room, the Plugins page offers this member's add-ons in its chat and lists the packs the others offered.
    val joined by com.cosmotune.music.desktop.DesktopRooms.joined.collectAsState()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val roomPacks = if (joined) remember(scope) {
        com.cosmotune.ui.watch.WatchRoomPacks.of(com.cosmotune.music.desktop.DesktopRooms.room, { com.cosmotune.music.desktop.DesktopRooms.selfUid() },
            { text -> com.cosmotune.music.desktop.DesktopRooms.sendChat(text) }, scope)
    } else null
    val linkHandler = remember {
        if (com.cosmotune.desktop.DesktopWatchLinks.available) com.cosmotune.ui.watch.WatchLinkHandler(com.cosmotune.desktop.DesktopWatchLinks::isSet, com.cosmotune.desktop.DesktopWatchLinks::set) else null
    }
    com.cosmotune.ui.watch.ProvideWatch(repository = repository, playback = playback, downloads = downloads, roomPacks = roomPacks, linkHandler = linkHandler,
        qrCode = { payload, size -> com.cosmotune.music.desktop.DesktopQrCode(payload, size) }) {
        // A compact window has no sidebar: the page then carries its own navigation, as on the phone (the bottom bar under 600 dp, the
        // rail from 600 dp), and keeps no room for Music's dock, which does not draw in Watch.
        androidx.compose.foundation.layout.Box {
            val compact = !LocalDesktopSidebarShown.current
            // Beside the sidebar the page keeps Music's 28 dp gutters, so its cards line up with the other modes' pages.
            com.cosmotune.ui.watch.WatchApp(contentPadding = modePagePadding(contentPadding, compact), showNavigation = compact, side = if (compact) null else 28.dp)
        }
    }
}

/**
 * Watch's player on the desktop: [com.cosmotune.desktop.DesktopWatch.player] on Video mode's libmpv engine, built the first time a
 * player page opens (so browsing Watch never starts Video's player), and its picture drawn with the engine's own surface, as Video's
 * watch page draws it. Audio stays one at a time: Watch starting pauses Music, and Music starting pauses Watch.
 */
@Composable
private fun rememberDesktopWatchPlayback(): com.cosmotune.ui.watch.WatchPlayback? {
    val stack by com.cosmotune.ui.watch.WatchNav.stack.collectAsState()
    val wanted = stack.any { it is com.cosmotune.ui.watch.WatchRoute.Play }
    val player = remember(wanted) { if (wanted || com.cosmotune.desktop.DesktopWatch.playerBuilt) com.cosmotune.desktop.DesktopWatch.playerOrNull() else null }
    val musicPlaying = rememberUpdatedState(LocalCosmoPlaying.current)
    val playPause = rememberUpdatedState(LocalCosmoPlayPause.current)
    if (player != null) {
        LaunchedEffect(player) {
            player.engine.snapshot.collect { if (it.playing && musicPlaying.value) playPause.value?.invoke() }
        }
        val music = LocalCosmoPlaying.current
        LaunchedEffect(music) { if (music && player.engine.snapshot.value.playing) player.engine.pause() }
    }
    return remember(player) {
        player?.let { p ->
            val graph = com.cosmotune.video.graph.desktopVideoGraph(build = false) ?: return@remember null
            com.cosmotune.ui.watch.WatchPlayback(
                p,
                roomHolds = { key -> com.cosmotune.music.desktop.DesktopRoomWatch.holds(key.value) },
                embedded = { modifier -> EmbeddedYoutubePlayer(graph.playback, modifier) },
            ) { scale, modifier ->
                graph.surface?.Surface(modifier,
                    if (scale == com.cosmotune.ui.watch.WatchSurfaceScale.CROP) com.cosmotune.video.player.VideoScale.FILL else com.cosmotune.video.player.VideoScale.FIT)
            }
        }
    }
}

@Composable
fun DesktopMangaPage(contentPadding: PaddingValues) {
    val shell = LocalCosmoShell.current ?: return
    val mode = shell.settings.mode.collectAsState().value
    // The sidebar carries the tabs on the desktop, so the pages draw no tabs of their own; a compact window has no sidebar, and
    // the page then carries its own navigation with Music's small player (LocalCosmoMusicMini, from the root), as Watch does and as
    // on the phone. The tab is the same either way (ModeNav). While a chapter or a book is open the music player bar stands aside.
    androidx.compose.foundation.layout.Box {
        val compact = !LocalDesktopSidebarShown.current
        val padding = modePagePadding(contentPadding, compact)
        val reader: (Boolean) -> Unit = { DesktopModeHost.readerOpen = it }
        // Beside the sidebar the pages keep Music's 28 dp gutters (their own 16 and 12 more), so they line up with the other modes;
        // an open chapter or book keeps the whole width.
        val gutter = if (compact || DesktopModeHost.readerOpen) 0.dp else MODE_PAGE_EXTRA_GUTTER
        androidx.compose.foundation.layout.Box(Modifier.padding(horizontal = gutter)) {
            if (mode == AppMode.READ) com.cosmotune.reading.ui.ReadApp(contentPadding = padding, onMusic = { shell.settings.setMode(AppMode.MUSIC) }, showNavigation = compact, onReaderVisibility = reader)
            else com.cosmotune.manga.ui.MangaApp(padding, onMusic = { shell.settings.setMode(AppMode.MUSIC) }, showNavigation = compact, onReaderVisibility = reader)
        }
    }
}

/**
 * Whether the window shows the sidebar beside the page (the frame knows; a page must not guess it from its own width, which the
 * sidebar has already taken its share of: in a middling window the page then drew a second navigation beside the sidebar).
 */
val LocalDesktopSidebarShown = androidx.compose.runtime.compositionLocalOf { false }

/** What Manga and Read add to their own 16 dp page gutters beside the sidebar, to make Music's 28. */
private val MODE_PAGE_EXTRA_GUTTER = 12.dp

/**
 * The padding a mode page that draws its own navigation gets: in a compact window the frame keeps room for Music's dock, which
 * does not draw in the other modes, so the page keeps only the top; a wide window's padding (the player bar's room) is kept.
 */
internal fun modePagePadding(contentPadding: PaddingValues, compact: Boolean): PaddingValues =
    if (compact) PaddingValues(top = contentPadding.calculateTopPadding()) else contentPadding

/**
 * Video's page in the window's content area, with the desktop's links: leave for Music, "play as a song" (the mode becomes Music, then
 * Music plays the song if the root has provided [LocalDesktopPlaySong]), pause Music when a video starts and the video that Music asked
 * for. The playing flag and the actions are read in composition and kept current, so a link used later sees the player as it is then.
 *
 * When the page opens the video Music asked for ("Watch the music video"), it pauses Music at once through [LocalCosmoPlayPause],
 * before the video has loaded: the links of [rememberDesktopModeLinks] are built in the root's provider list, where that local is not
 * provided yet, so the pause happens here, as the request is handled.
 */
@Composable
fun DesktopVideoPage(contentPadding: PaddingValues) {
    val shell = LocalCosmoShell.current ?: return
    // The pictures of local folders' videos are made with the app's own FFmpeg decoder.
    remember { installLocalThumbnails() }
    val playing = rememberUpdatedState(LocalCosmoPlaying.current)
    val playPause = rememberUpdatedState(LocalCosmoPlayPause.current)
    val playSong = rememberUpdatedState(LocalDesktopPlaySong.current)
    val links = remember(shell) {
        VideoHostLinks(
            switchToMusic = { shell.settings.setMode(AppMode.MUSIC) },
            playAsSong = { id, title, channel, thumbnailUrl ->
                shell.settings.setMode(AppMode.MUSIC)
                playSong.value?.invoke(Song(videoId = id, title = title, artist = channel, thumbnailUrl = thumbnailUrl, isVideo = true))
            },
            pauseMusic = { if (playing.value) playPause.value?.invoke() },
            pendingVideo = { DesktopModeHost.askedVideo },
            onPendingHandled = {
                DesktopModeHost.askedVideo = null
                // Only Music's "Watch the music video" sets the asked video: Music pauses as its video's page opens.
                if (playing.value) playPause.value?.invoke()
            },
        )
    }
    // Audio is exclusive across the modes: Music starting while a video plays (the system's media controls can start it) stops the
    // video; a video starting pauses Music through `pauseMusic` above.
    val musicPlaying = LocalCosmoPlaying.current
    LaunchedEffect(musicPlaying) { if (musicPlaying) stopVideoForMusic() }
    VideoDesktopPage(contentPadding, links)
}

/**
 * Music's way into Video on the desktop ("Watch the music video", spec section 9), for the root's provider list (hook table row 10):
 * null outside a CosmoLookTheme (no shell) or while Video is not available, so Music draws no such tool. One identity per shell, so
 * the static local does not change. It also installs the desktop's picture-in-picture window for every mode
 * ([com.cosmotune.video.player.InstallDesktopPip]), which belongs in the root for the same reason.
 */
@Composable
fun rememberDesktopModeLinks(): ModeLinks? {
    // The one picture-in-picture window of the app (Video's), installed for Watch and Now Playing's music video too: they reach it
    // through sharedUi's hook (`DesktopPipBoard.host`), so Music never names Video.
    com.cosmotune.video.player.InstallDesktopPip()
    val shell = LocalCosmoShell.current
    val links = remember(shell) { shell?.let { desktopModeLinks(it.settings) } }
    return links?.takeIf { AppModes.available(AppMode.VIDEO) }
}

/**
 * "Watch the music video" keeps the video and its moment in [DesktopModeHost.askedVideo], then makes Video the mode; Video's page opens
 * it as it appears and pauses Music then ([DesktopVideoPage]).
 */
internal fun desktopModeLinks(settings: CosmoLookSettings): ModeLinks = object : ModeLinks {
    override fun watchSongVideo(session: com.cosmotune.ui.modes.SongVideoSession, title: String, artist: String) {
        DesktopModeHost.askedVideo = PendingVideo(session.videoId, session.startMs, song = session)
        settings.setMode(AppMode.VIDEO)
    }
    override fun watchMusicVideo(videoId: String, title: String, artist: String, atVideoMs: Long?) {
        DesktopModeHost.askedVideo = PendingVideo(videoId, atVideoMs)
        settings.setMode(AppMode.VIDEO)
    }
}

/**
 * The root's "play this song" for [LocalDesktopPlaySong] (hook table row 10): one identity for as long as it stays in the composition,
 * always calling the latest [action], so the static local never invalidates its readers (the song version of the desktop's
 * `rememberStableAction`).
 */
@Composable
fun rememberStableSongAction(action: (Song) -> Unit): (Song) -> Unit {
    val latest = rememberUpdatedState(action)
    return remember { { song: Song -> latest.value(song) } }
}

/**
 * Hands Video's local folders the desktop's way to picture a video: the canvas decoder opens the file, steps a second in (past a fade
 * from black) and gives one frame at most [widthPx] wide, as a JPEG. Null when the file cannot be decoded.
 */
internal fun installLocalThumbnails() {
    if (com.cosmotune.video.ui.local.LocalVideoThumbnails.grab != null) return
    com.cosmotune.video.ui.local.LocalVideoThumbnails.grab = grab@{ path, widthPx ->
        val decoder = com.cosmotune.music.desktop.DesktopCanvasDecoder()
        try {
            if (decoder.open(path).isFailure) return@grab null
            val (sourceWidth, sourceHeight) = decoder.sourceSize
            if (sourceWidth <= 0 || sourceHeight <= 0) return@grab null
            decoder.showAt(widthPx, widthPx * sourceHeight / sourceWidth)
            if (decoder.width <= 0 || decoder.height <= 0) return@grab null
            val pixels = ByteArray(decoder.width * decoder.height * 4)
            decoder.seekToMs(1_000)
            if (!decoder.nextFrame(pixels, loop = false)) {
                decoder.seekToMs(0)
                if (!decoder.nextFrame(pixels, loop = false)) return@grab null
            }
            val info = org.jetbrains.skia.ImageInfo(decoder.width, decoder.height, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.OPAQUE)
            org.jetbrains.skia.Image.makeRaster(info, pixels, decoder.width * 4)
                .encodeToData(org.jetbrains.skia.EncodedImageFormat.JPEG, 82)?.bytes
        } catch (failure: Throwable) {
            null
        } finally {
            decoder.close()
        }
    }
}
