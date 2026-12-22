package com.cosmotune.music

import com.cosmotune.ui.browse.musicRadio
import android.Manifest
import android.content.Context
import com.cosmotune.design.AppMode
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material.icons.rounded.Upgrade
import com.cosmotune.music.data.listentogether.ServerConnectionState
import com.cosmotune.ui.bridge.DropdownMenu
import com.cosmotune.ui.bridge.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import com.cosmotune.ui.bridge.IconButton
import androidx.compose.material3.MaterialTheme
import com.cosmotune.ui.bridge.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cosmotune.music.data.cloud.AndroidCloud
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cosmotune.music.auth.SignInRequest
import com.cosmotune.ui.chrome.ModeNavigationRequest
import com.cosmotune.music.auth.WebSessionMode
import com.cosmotune.music.data.AppUpdateChecker
import com.cosmotune.music.data.LocalMediaRepository
import com.cosmotune.music.data.listentogether.JamInviteLink
import com.cosmotune.music.data.listentogether.ListenTogether
import com.cosmotune.music.data.listentogether.partyQueueIndexOf
import com.cosmotune.music.data.NerdStats
import com.cosmotune.music.data.TrackLog
import com.cosmotune.music.data.innertube.InnertubeParser
import com.cosmotune.music.data.model.BrowseType
import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.LikeStatus
import com.cosmotune.music.data.model.PlaybackSourceType
import com.cosmotune.music.data.model.SearchFilter
import com.cosmotune.music.data.model.SearchResult
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.model.isUnresolvedSpotify
import com.cosmotune.music.data.model.UiState
import com.cosmotune.music.data.model.EntityType
import com.cosmotune.music.data.model.SearchHistoryEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.cosmotune.music.data.model.durationMillis
import com.cosmotune.music.data.settings.AppSettings
import com.cosmotune.music.data.settings.LibrarySort
import com.cosmotune.music.data.settings.ThemeMode
import com.cosmotune.music.ui.components.SpotifyImportAlert
import com.cosmotune.music.ui.screens.AccountAndScrobblingScreen
import com.cosmotune.music.ui.screens.DiscordScreen
import com.cosmotune.music.ui.screens.EqualizerScreen
import com.cosmotune.music.ui.screens.LibraryReplayEntry
import com.cosmotune.music.ui.screens.libraryDeviceItems
import com.cosmotune.music.ui.screens.SPOTIFY_BROWSE_ID
import com.cosmotune.music.ui.screens.libraryLinks
import com.cosmotune.music.ui.screens.CACHE_FOLDER_BROWSE_ID
import com.cosmotune.music.ui.screens.RoomsScreen
import com.cosmotune.ui.room.LocalRoomLauncher
import com.cosmotune.music.ui.screens.SettingsScreen
import com.cosmotune.music.ui.screens.SourcesScreen
import com.cosmotune.music.data.sources.TrackMatcher
import com.cosmotune.music.ui.screens.SpotifyLibraryScreen
import com.cosmotune.music.data.spotify.SPOTIFY_PAGE_PREFIX
import com.cosmotune.music.playback.AudioCache
import com.cosmotune.music.playback.LinkRequest
import com.cosmotune.music.playback.MusicLink
import com.cosmotune.music.playback.OriginalVersion
import com.cosmotune.music.playback.PlayerDeepLink
import com.cosmotune.music.playback.QueueBuilder
import com.cosmotune.music.playback.QueueCoordinator
import com.cosmotune.music.playback.QueueCoordinator.asQueueEntry
import com.cosmotune.music.playback.QueueShuffle
import com.cosmotune.music.playback.QueueSource
import com.cosmotune.music.data.model.QueueTier
import com.cosmotune.music.playback.autoplayEnabledFor
import com.cosmotune.music.playback.autoplaySectionStart
import com.cosmotune.music.playback.beginRadioQueue
import com.cosmotune.music.playback.commitRadioQueue
import com.cosmotune.music.playback.fromAutoplay
import com.cosmotune.music.playback.hasYouTubeOriginal
import com.cosmotune.music.playback.loadAutoplayTracks
import com.cosmotune.music.playback.playSongs
import com.cosmotune.music.playback.playBoundedContext
import com.cosmotune.music.playback.toMediaItem
import com.cosmotune.music.playback.toSong
import com.cosmotune.music.playback.toDirectYouTubeMediaItem
import com.cosmotune.music.playback.toggleAutoplay
import com.cosmotune.music.playback.toggleShuffle
import com.cosmotune.music.playback.upgradeQuality
import com.cosmotune.music.playback.revertToOriginal
import com.cosmotune.music.playback.swapToVersion
import com.cosmotune.music.playback.smart.VersionAudioAligner
import com.cosmotune.music.download.DownloadSession
import com.cosmotune.music.download.DownloadStore
import com.cosmotune.music.download.MediaTagger
import com.cosmotune.music.download.DownloadTarget
import com.cosmotune.music.download.Downloads
import com.cosmotune.music.ui.components.BrowseActionsSheet
import com.cosmotune.music.ui.components.BrowseTarget
import com.cosmotune.music.ui.components.DownloadManagerSheet
import com.cosmotune.music.ui.components.PlaylistPickerSheet
import com.cosmotune.music.ui.components.LongPressOrigin
import com.cosmotune.music.ui.components.SongActionsPresentation
import com.cosmotune.music.ui.components.SongActionsSheet
import com.cosmotune.music.ui.components.HeldContextMenu
import com.cosmotune.music.ui.components.HeldItem
import androidx.media3.session.MediaController
import com.cosmotune.music.playback.QualityUpgrade
import com.cosmotune.music.playback.rememberMediaController
import com.cosmotune.music.playback.rememberPlayerState
import com.cosmotune.music.playback.setQueueDragActive
import com.cosmotune.music.ui.MainViewModel
import com.cosmotune.music.ui.SearchSource
import com.cosmotune.music.ui.components.BottomFadeScrim
import com.cosmotune.music.ui.components.FloatingBarsTapGuard
import com.cosmotune.music.ui.components.FLOATING_BAR_MAX_WIDTH
import com.cosmotune.music.ui.components.LocalAppBackdrop
import com.cosmotune.music.ui.components.LocalLiquidGlassEnabled
import com.cosmotune.music.ui.components.backdrop.backdrops.LayerBackdrop
import com.cosmotune.music.ui.components.backdrop.backdrops.layerBackdrop
import com.cosmotune.music.ui.components.backdrop.backdrops.rememberLayerBackdrop
import com.cosmotune.music.ui.components.QueueActionNotice
import com.cosmotune.music.ui.components.QueueActionNoticeHost
import com.cosmotune.music.ui.screens.SegmentedControl
import com.cosmotune.music.ui.components.SearchField
import com.cosmotune.music.sharedui.resources.Res as SharedRes
import com.cosmotune.music.sharedui.resources.cosmo_liked_songs
import com.cosmotune.music.sharedui.resources.cosmo_releases
import com.cosmotune.music.sharedui.resources.search_hint
import com.cosmotune.music.sharedui.resources.search_library_hint
import com.cosmotune.music.sharedui.resources.search_addons_hint
import com.cosmotune.music.ui.components.TopBarDownloadButton
import com.cosmotune.music.ui.components.topBarContentPadding
import com.cosmotune.music.ui.components.UpdateAvailableDialog
import com.cosmotune.music.ui.icons.CosmotuneIcons
import androidx.media3.common.Player
import com.cosmotune.music.data.YtMusicRepository
import com.cosmotune.ui.nowplaying.NowPlayingSwitch
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.layout.onSizeChanged
import com.cosmotune.music.data.settings.SongSort
import com.cosmotune.music.ui.replay.ReplayScreen
import com.cosmotune.music.ui.replay.cards
import com.cosmotune.music.ui.replay.ReplayShareSheet
import com.cosmotune.music.ui.replay.ReplayStories
import com.cosmotune.music.ui.replay.ReplayStoryPage
import com.cosmotune.music.ui.replay.rememberReplayState
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.shell.CosmoTab
import com.cosmotune.ui.theme.FollowCover
import com.cosmotune.ui.theme.cosmoAmbientGround
import com.cosmotune.music.ui.theme.CosmotuneTheme
import com.cosmotune.music.ui.theme.rememberArtworkPalette
import com.cosmotune.music.data.canvas.AppleArtistArtRepository
import com.cosmotune.music.data.canvas.keyColors
import com.cosmotune.music.ui.theme.SystemBarIcons
import com.cosmotune.music.ui.theme.themeSystemBarGlyphs
import com.cosmotune.music.ui.utils.rememberIosOverscrollFactory
import com.cosmotune.music.ui.performance.resolvePerformanceRefreshRate
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.launch
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.delay
import java.util.Locale

/** A full first screen of a native YouTube Music radio before AutoPlay tops it up. */
/** How much of an artist page's header scrolls away before the top fade begins. */
private const val TOP_FADE_START = 0.55f

/** How much of the header's height the fade takes to reach full strength. */
private const val TOP_FADE_RAMP = 0.3f

private const val INITIAL_RADIO_TRACKS = 24

internal fun shouldSkipAfterDislike(
    previousStatus: LikeStatus,
    targetVideoId: String,
    currentVideoId: String?,
): Boolean = previousStatus != LikeStatus.DISLIKE && targetVideoId == currentVideoId


class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Before super: the launch screen's exit is taken over here, so it dissolves over the first frame instead of cutting to it.
        LaunchHandoff.install(this)
        super.onCreate(savedInstanceState)
        com.cosmotune.music.widget.PreviewTile.consume(this, intent)
        // Room voice asks for the microphone through this, the first time someone unmutes.
        com.cosmotune.music.data.room.voice.MicPermission.attach(this)
        enableEdgeToEdge()
        // Read tells its home-screen widget when the book being read or its place changes.
        com.cosmotune.reading.ui.ReadingAndroidShelf.onChange = com.cosmotune.reading.ReadingWidget::refresh
        // Before the composition, so a cold launch from a widget's artwork has
        // the request already standing by the time CosmotuneApp first reads it.
        // A radio station playlist goes to Podio's Add a station, and to nothing else.
        if (!com.cosmotune.providers.ProviderAuthCallbackBridge.consume(this, intent) && !com.cosmotune.podio.PodioIntentLink.consume(this, intent)) {
            PlayerDeepLink.consume(intent)
            JamInviteLink.consume(intent)
            com.cosmotune.reading.ReadingWidget.consume(intent)
            // A Watch install or pack link is Watch's alone; anything else is Music's.
            if (!com.cosmotune.music.watch.AndroidWatch.consume(intent))
            // Likewise for a link tapped or shared from another app â€” see [MusicLink].
            MusicLink.consume(intent)
        }
        setContent {
            val theme by AppSettings.themeMode.collectAsStateWithLifecycle()
            val highPerformance by AppSettings.highPerformanceMode.collectAsStateWithLifecycle()
            val liquidGlassEnabled by AppSettings.liquidGlass.collectAsStateWithLifecycle()
            val iosOverscrollFactory = rememberIosOverscrollFactory()
            val performanceRefreshRate by AppSettings.performanceRefreshRate.collectAsStateWithLifecycle()
            val composeView = LocalView.current
            LaunchedEffect(highPerformance, performanceRefreshRate, composeView) {
                applyPerformanceMode(highPerformance, performanceRefreshRate, composeView)
            }
            // Video is dark first: while it is the mode, "follow the system" is dark; only an explicit Light choice makes it light.
            val look = com.cosmotune.ui.settings.rememberCosmoLookSettings()
            val videoMode = look.mode.collectAsStateWithLifecycle().value == com.cosmotune.design.AppMode.VIDEO &&
                com.cosmotune.design.AppModes.available(com.cosmotune.design.AppMode.VIDEO)
            val darkTheme = when (theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme() || videoMode
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // The theme choice is also offered by the profile drawer's quick switch (it stores the same AppSettings.themeMode).
            com.cosmotune.ui.theme.CosmoLookTheme(dark = darkTheme, legacy = { CosmotuneTheme(darkTheme = darkTheme, content = it) }, themeChoice = com.cosmotune.ui.PhoneThemeChoice) {
                // The glass surfaces sample this layer, and a layer records only
                // what is drawn into it â€” which, for Cosmotune, is a page that
                // paints no background of its own. Everywhere a page is not
                // showing artwork the recording is transparent, so the glass had
                // nothing to blur there and you saw straight through it to the
                // sharp page underneath: album art came through the bar blurred
                // and text came through it untouched. The window's background is
                // the floor the pages have always been drawn against, so it is
                // laid down here too and the recording is opaque like the screen.
                val windowBackground = MaterialTheme.colorScheme.background
                val paintBackdrop: ContentDrawScope.() -> Unit = remember(windowBackground) {
                    {
                        drawRect(windowBackground)
                        drawContent()
                    }
                }
                val appBackdrop = rememberLayerBackdrop(onDraw = paintBackdrop)
                CompositionLocalProvider(
                    LocalOverscrollFactory provides iosOverscrollFactory,
                    LocalLiquidGlassEnabled provides liquidGlassEnabled,
                    LocalAppBackdrop provides appBackdrop,
                ) {
                // The window's width, measured rather than asked for.
                //
                // `Configuration.screenWidthDp` is the wrong question here: in a
                // freeform or desktop window it can report the display rather
                // than the window it is actually in, and it lands a beat late
                // when that window is dragged. The layout downstream splits in
                // two on the strength of this number and sizes both halves from
                // it, so a stale one is a player pane sized for a window that no
                // longer exists and a page squeezed to a sliver to pay for it.
                // A measured constraint cannot be stale â€” it is the very width
                // the split is about to be laid out in.
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    com.cosmotune.video.host.PhoneModeHost(windowWidth = maxWidth, windowHeight = maxHeight) {
                    // The window's one "Removed · Undo" snackbar, and the slot a page hands its collapsed heading to the top bar through.
                    val orbitUndo = com.cosmotune.ui.orbit.rememberOrbitUndo()
                    val headerSlot = remember { com.cosmotune.ui.orbit.OrbitHeaderSlot() }
                    CompositionLocalProvider(
                        com.cosmotune.ui.orbit.LocalOrbitUndo provides orbitUndo,
                        com.cosmotune.ui.orbit.LocalOrbitHeaderSlot provides headerSlot,
                    ) {
                    CosmotuneApp(
                        darkTheme = darkTheme,
                        windowWidth = maxWidth,
                        windowHeight = maxHeight,
                        appBackdrop = appBackdrop,
                    )
                    }
                    }
                }
                }
            }
        }
    }

    /**
     * Requests a window refresh rate without forcing a display mode or
     * resolution. Android may still lower it for temperature, battery state or
     * hardware limits, which is why Settings describes this as a preference.
     */
    private fun applyPerformanceMode(enabled: Boolean, refreshRate: Int, composeView: View) {
        val supportedRefreshRate = composeView.display.resolvePerformanceRefreshRate(refreshRate)
        window.attributes = window.attributes.apply {
            preferredRefreshRate = if (enabled) supportedRefreshRate.toFloat() else 0f
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.setFrameRatePowerSavingsBalanced(!enabled)
            composeView.requestedFrameRate = if (enabled) {
                supportedRefreshRate.toFloat()
            } else {
                View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
            }
        }
    }

    /**
     * The other half of the relay. This activity is `singleTask`, so once it is
     * running a second tap on the widget does not rebuild anything â€” it arrives
     * here, and [onCreate] never runs again.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        com.cosmotune.music.widget.PreviewTile.consume(this, intent)
        // Replaces what getIntent() returns, so the extra this consumes is the
        // one that just arrived and not the one the task was started with.
        setIntent(intent)
        if (com.cosmotune.providers.ProviderAuthCallbackBridge.consume(this, intent)) return
        // A radio station playlist goes to Podio's Add a station.
        if (com.cosmotune.podio.PodioIntentLink.consume(this, intent)) return
        PlayerDeepLink.consume(intent)
        JamInviteLink.consume(intent)
        com.cosmotune.reading.ReadingWidget.consume(intent)
        // A Watch install or pack link is Watch's alone; anything else is Music's.
        if (!com.cosmotune.music.watch.AndroidWatch.consume(intent)) MusicLink.consume(intent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CosmotuneApp(
    darkTheme: Boolean,
    /** The width of the window this is laid out in â€” see the call site. */
    windowWidth: Dp,
    /**
     * The window's height, measured the same way and for the same reason as
     * [windowWidth] â€” and needed alongside it for exactly one thing: telling
     * a portrait window apart from a landscape one. Width alone can't; a
     * big tablet's portrait width comfortably clears a phone's landscape
     * width, so the two-column player (see [landscapePlayerAvailable])
     * would fire in portrait too if it only ever asked about width.
     */
    windowHeight: Dp,
    appBackdrop: LayerBackdrop,
    viewModel: MainViewModel = viewModel(),
) {
    val cosmoShell = checkNotNull(com.cosmotune.ui.theme.LocalCosmoShell.current) { "CosmotuneApp is composed under CosmoLookTheme" }
    // While a search's field stands in the dock the keyboard must not push the window up as well: the dock rides on it by itself.
    val softInputWindow = (androidx.compose.ui.platform.LocalContext.current as? android.app.Activity)?.window
    val fieldInDock = cosmoShell.dockFields.isNotEmpty()
    DisposableEffect(softInputWindow, fieldInDock) {
        val before = softInputWindow?.attributes?.softInputMode
        @Suppress("DEPRECATION")
        if (fieldInDock) softInputWindow?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        onDispose { if (fieldInDock && before != null) softInputWindow.setSoftInputMode(before) }
    }
    // Drawn by the phone host as the common Settings over another mode: only Settings, opened at its section.
    val commonSettingsRequest = com.cosmotune.ui.settings.LocalCommonSettingsRequest.current
    val commonSettings = commonSettingsRequest?.category
    val closeCommonSettings: () -> Unit = commonSettingsRequest?.close ?: {}
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val hazeState = remember { HazeState() }
    val selectedTabState = rememberSaveable { mutableIntStateOf(0) }
    /**
     * Whether the player's sheet is up. The player is always a full-screen
     * take-over raised over the page, on every window size â€” the library
     * stays full-screen behind a mini player rather than losing a lane to a
     * permanent pane.
     */
    var showNowPlaying by remember { mutableStateOf(false) }
    val dismissPlayer: () -> Unit = { showNowPlaying = false }
    // The far end of the relay from a widget's artwork. Cleared here rather than
    // where it was set, so the request is spent by being served â€” see
    // [PlayerDeepLink.handled]. The sheet itself is gated on there being a track,
    // so on a cold launch this simply arms it and it opens as the controller
    // connects.
    val openPlayerRequested by PlayerDeepLink.pending.collectAsStateWithLifecycle()
    LaunchedEffect(openPlayerRequested) {
        if (openPlayerRequested && commonSettings == null) {
            showNowPlaying = true
            PlayerDeepLink.handled()
        }
    }
    // The flags of the dialogs drawn last, over everything, by PhoneRootDialogs (in ui/PhoneRootDialogs.kt).
    val rootDialogs = remember { com.cosmotune.music.ui.PhoneRootDialogState() }
    /**
     * What the in-app browser is open for, or null while it is closed â€”
     * signing in, or picking a channel in YouTube Music's own Accounts list.
     */
    var webSession by rootDialogs.webSession
    // Video mode asked for the sign-in; the phone's mode host has made Music the mode, which is where the screen lives.
    val signInRequested by SignInRequest.pending.collectAsStateWithLifecycle()
    LaunchedEffect(signInRequested) {
        if (signInRequested && commonSettings == null) {
            webSession = WebSessionMode.SIGN_IN
            SignInRequest.handled()
        }
    }
    var showSettings by rememberSaveable { mutableStateOf(commonSettings != null) }
    // Replay: the page, the stories over it, and the share sheet over those.
    // Three states rather than one enum because they stack â€” the stories are
    // opened from the page and the share sheet from either, and closing one
    // has to reveal what it was opened from.
    var showReplay by rememberSaveable { mutableStateOf(false) }
    // Library cards use the same Replay page as every other entry point, but
    // category cards ask it to start at their matching ranked section.
    var replayLandingPage by rememberSaveable { mutableStateOf(ReplayStoryPage.INTRO) }
    var replayStory by rememberSaveable { mutableStateOf<ReplayStoryPage?>(null) }
    var showReplayShare by rememberSaveable { mutableStateOf(false) }
    /** Which story card the share sheet is for, or null for the whole Replay. */
    var replaySharePage by rememberSaveable { mutableStateOf<ReplayStoryPage?>(null) }
    // Track which sub-screen was opened from Settings so AnimatedContent keeps
    // SettingsSheet mounted underneath and back navigation restores scroll.
    // null = no sub-screen overlay; non-null = that key is rendered as overlay.
    var settingsSubScreen by rememberSaveable { mutableStateOf<String?>(null) }
    var showAccountScrobbling by rememberSaveable { mutableStateOf(false) }
    var showSources by rememberSaveable { mutableStateOf(false) }
    var showListenTogether by rememberSaveable { mutableStateOf(false) }
    // The room screen is drawn around every mode by the phone's mode host (PhoneRoomRoot); this reaches it.
    val roomLauncher = LocalRoomLauncher.current
    var showEqualizer by rememberSaveable { mutableStateOf(false) }
    var showSpotifyCanvasAuth by rootDialogs.spotifyCanvasAuth
    var showSpotifyLogin by rootDialogs.spotifyLogin
    var showSignatureApi by rootDialogs.signatureApi
    var showWearOs by rootDialogs.wearOs

    // Hosted here rather than inside SourcesScreen so its frosted card has
    // something to blur: that screen is drawn inside the `hazeSource` subtree,
    // and a haze effect sampling the layer it is itself part of renders with no
    // background at all. Hosting it here also puts the scrim over the tab bar
    // and the mini player, like every other alert in the app.
    var editingSource by rootDialogs.editingSource
    var confirmJioSaavn by rootDialogs.confirmJioSaavn
    var editingPartyServer by rootDialogs.editingPartyServer
    var showHistory by remember { mutableStateOf(false) }
    // A Library shelf's "Show all" â€” the shelf it was opened from, so its own
    // cards can be laid out again as a full-screen grid. See [LibraryGridPage].
    var libraryShowAll by remember { mutableStateOf<HomeShelf?>(null) }
    var detailActiveShelf by remember { mutableStateOf<HomeShelf?>(null) }
    var librarySortMenuOpen by remember { mutableStateOf(false) }
    var showLyricsSources by rootDialogs.lyricsSources
    var showAppLanguage by rootDialogs.appLanguage
    var showTranslationLanguage by rootDialogs.translationLanguage
    var showAccountSelector by rootDialogs.accountSelector
    var showListenBrainzLogin by rootDialogs.listenBrainzLogin
    var showLastfmLogin by rootDialogs.lastfmLogin
    var showWebDavEditor by rootDialogs.webDavEditor
    var showSmbEditor by rootDialogs.smbEditor
    /**
     * Whether the download manager is open.
     *
     * Not [rememberSaveable]: the list behind it does not survive the process
     * either (see [com.cosmotune.music.download.DownloadSession]), and a sheet
     * restored over an empty one would be a manager with nothing to manage.
     */
    var showDownloadManager by remember { mutableStateOf(false) }
    // Discord Rich Presence: its own page under Account & integrations, its own
    // full-screen sign-in, and one slot for whichever of its alerts is open.
    // The alerts live out here rather than on the page because their scrim has
    // to cover the tab bar and mini player, which are drawn after it.
    var showDiscord by remember { mutableStateOf(false) }
    var showSpotify by remember { mutableStateOf(false) }
    var showDiscordLogin by rootDialogs.discordLogin
    var discordDialog by rootDialogs.discordDialog
    var songActions by remember { mutableStateOf<Song?>(null) }
    var showLyricsOffset by remember { mutableStateOf(false) }
    var listeningToolsOpen by remember { mutableStateOf(false) }
    var listeningToolsOpenOn by remember { mutableStateOf<com.cosmotune.ui.listening.ListeningTab?>(null) }
    /**
     * Whether the track menu that is up was opened from the player.
     *
     * Its copy of the menu carries rows nothing else offers â€” a sleep timer,
     * the track log, share â€” and until now "opened from the player" and "the
     * player is on screen" were the same sentence, because the player was a
     * sheet and nothing else could be up behind it. On a tablet the player is
     * never *the* thing on screen: it is always beside whatever is, so the
     * question has to be answered by whoever opened the menu.
     */
    var menuFromPlayer by remember { mutableStateOf(false) }
    /**
     * The row or card that was held to open the track menu, or null when it
     * was opened any other way. Non-null lifts that item into
     * [HeldContextMenu]; null keeps the bottom sheet â€” which is what the â‹® on
     * the very same row still opens.
     */
    var songMenuOrigin by remember { mutableStateOf<HeldItem?>(null) }
    /** Holding a row anywhere but the player â€” the menu without the player's rows. */
    val openSongMenu: (Song) -> Unit = { song ->
        menuFromPlayer = false
        songMenuOrigin = LongPressOrigin.consume()
        songActions = song
    }
    // Whether the player's album/artist lookup (below, for the current track)
    // is still in flight â€” read by the long-press sheet so it can show a
    // loading row instead of the two just being absent while it waits.
    var linksLoading by remember { mutableStateOf(false) }
    // Which track the playlist picker is adding, or null when it's closed.
    // Separate from [songActions] so the menu can close behind it â€” the picker
    // is the next step, not a second sheet stacked on the first.
    var playlistTarget by remember { mutableStateOf<Song?>(null) }
    // An album or playlist going into playlists whole (its menu's "Add to playlists"), with its songs.
    var playlistRelease by remember { mutableStateOf<Pair<com.cosmotune.music.ui.components.PickerRelease, List<Song>>?>(null) }
    // The picker opened from the Library tab, where there is no track and
    // creating the playlist is the whole errand.
    var creatingPlaylist by remember { mutableStateOf(false) }
    var showSpotifyImportDialog by remember { mutableStateOf(false) }
    var sharedPlaylistLink by rememberSaveable { mutableStateOf<String?>(null) }
    var computerSignIn by remember { mutableStateOf<com.cosmotune.remote.PhoneSignIn.Link?>(null) }
    var pairLgTv by remember { mutableStateOf<com.cosmotune.remote.TvLibrarySync.Pairing?>(null) }
    var manageLgTv by remember { mutableStateOf(false) }
    // Which album or playlist the collection menu is open on, or null when it
    // is shut. One slot for every surface that can open it â€” the shelves on
    // three tabs, the search rows, the artist page's carousels, the release
    // page's own overflow â€” because only one of them can be held at a time.
    var browseActions by remember { mutableStateOf<BrowseTarget?>(null) }
    /** The card held to open [browseActions] â€” see [songMenuOrigin]. */
    var browseMenuOrigin by remember { mutableStateOf<HeldItem?>(null) }
    /** Rename asked for from the popup, which hands it on to the sheet's form. */
    var browseRenameInSheet by remember { mutableStateOf(false) }
    /** The playlist whose cover picker is open, or null while it is shut. */
    var coverRequest by remember { mutableStateOf<com.cosmotune.ui.covers.PlaylistCoverRequest?>(null) }
    /** Opens the cover picker for one of the account's own playlists, fetching its songs first when only a card was held. */
    val openCoverPicker: (com.cosmotune.ui.covers.PlaylistCoverRequest) -> Unit = { request ->
        coverRequest = request
        if (request.songs.isEmpty()) {
            viewModel.collectSongs(request.browseId, request.automatic) { result ->
                result.onSuccess { songs ->
                    coverRequest?.takeIf { it.browseId == request.browseId }?.let { coverRequest = it.copy(songs = songs) }
                }
            }
        }
    }
    /** The playlist being rearranged, or null when the reorder sheet is shut. */
    var reorderTarget by rootDialogs.reorderTarget
    /** Its entries as YouTube has them now â€” fetched fresh when the sheet opens. */
    var reorderEntries by rootDialogs.reorderEntries
    var reorderSaving by rootDialogs.reorderSaving
    /** Holding an album or playlist: the popup when it was a hold, else the sheet. */
    val openBrowseMenu: (BrowseTarget) -> Unit = { target ->
        browseMenuOrigin = LongPressOrigin.consume()
        browseRenameInSheet = false
        browseActions = target
    }
    val autoplay by AppSettings.autoplay.collectAsStateWithLifecycle()
    val partyState by ListenTogether.state.collectAsStateWithLifecycle()
    // The same answer the playback service acts on, rather than a second one
    // derived here â€” see [autoplayEnabledFor]. Drawing the local preference in
    // a party made the toggle lie in both directions: a listener whose own
    // switch was on sat under "AutoPlay on" in a party that had it off, got no
    // suggestions, and pressing the button appeared to do nothing, because it
    // turned the party's setting on while the label already said so.
    val autoplayEnabled = autoplayEnabledFor(partyState, autoplay)
    val partyServerStatus by ListenTogether.serverConnectionState.collectAsStateWithLifecycle()
    val listenBrainzToken by AppSettings.listenBrainzToken.collectAsStateWithLifecycle()
    // Set each time the search tab is tapped, which SearchScreen uses as a
    // signal to focus the input field.
    var searchFocusRequested by remember { mutableStateOf(false) }
    val searchFieldFocus = remember { FocusRequester() }
    // Invalidates an in-flight radio lookup when a later play request wins.
    var playRequestGeneration by remember { mutableIntStateOf(0) }
    // Starting radio from the item already playing must not replace that media
    // item just to add UI metadata. This temporary label covers that seed; all
    // following radio items carry radioName in their MediaItem extras.
    var activeRadioSeed by remember { mutableStateOf<Pair<String, String>?>(null) }

    // The player and a Replay story set the glyphs for the ground they paint.
    // Every other surface, Replay's page among them, follows the theme.
    themeSystemBarGlyphs(darkTheme, playerOpen = showNowPlaying, storyOpen = replayStory != null)
        ?.let {
            // A page whose own picture runs under the bar (Watch's stage) has light icons there; leaving it sets the theme's again.
            val pictured = com.cosmotune.music.ui.theme.PictureUnderStatusBar.shown
            androidx.compose.runtime.key(pictured) {
                SystemBarIcons(dark = it)
                if (pictured) com.cosmotune.music.ui.theme.StatusBarIcons(dark = false)
            }
        }

    val homeState by viewModel.home.collectAsStateWithLifecycle()
    val homeLoadingMore by viewModel.homeLoadingMore.collectAsStateWithLifecycle()
    val homeRecentlyPlayedLoading by viewModel.homeRecentlyPlayedLoading.collectAsStateWithLifecycle()

    // The top bar's icon is the quiet, always-there nudge; this is the
    // once-per-launch popup version of the same news. `updateDialogShown`
    // rides out configuration changes on rememberSaveable so a rotation
    // doesn't bring it back â€” only a fresh launch does.
    var updateDialogShown by rememberSaveable { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    val updateAvailable by viewModel.updateAvailable.collectAsStateWithLifecycle()

    /**
     * The single gate both surfaces read, so the icon can't announce the update
     * a beat before the popup does â€” they're one piece of news, and staggering
     * them made the top bar look like it had caught something the app hadn't.
     */
    val updateNotice = updateAvailable

    LaunchedEffect(updateNotice) {
        if (updateNotice != null && !updateDialogShown) {
            updateDialogShown = true
            showUpdateDialog = true
        }
    }
    val query by viewModel.query.collectAsStateWithLifecycle()
    val results by viewModel.results.collectAsStateWithLifecycle()
    val exploreState by viewModel.explore.collectAsStateWithLifecycle()
    val selectedMoodGenre by viewModel.selectedMoodGenre.collectAsStateWithLifecycle()
    // The tab the page reads: the saved one, except a number that is no tab at all, which is Home. It is decided here, where the tab
    // is read, so no frame composes such a page first.
    var selectedTab by com.cosmotune.ui.chrome.ShownTab(selectedTabState) { stored ->
        com.cosmotune.design.TabRedirect.shown(
            stored,
            homeTab = TAB_HOME,
            releasesTab = TAB_RELEASES,
        )
    }
    // Search is a page the top bar opens over a tab (DESIGN_SYSTEM.md 5.2): back returns to that tab, and that tab stays lit in the dock.
    var searchReturnTab by rememberSaveable { mutableIntStateOf(TAB_HOME) }
    LaunchedEffect(selectedTab) { if (selectedTab != TAB_SEARCH) searchReturnTab = selectedTab }
    val moodGenreShelves by viewModel.moodGenreShelves.collectAsStateWithLifecycle()
    val libraryState by viewModel.library.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    val searchSource by viewModel.searchSource.collectAsStateWithLifecycle()
    val libraryResults by viewModel.libraryResults.collectAsStateWithLifecycle()
    // Search's "In my library" chip: the liked and added songs, the downloads and the saved collections (the board's 6a).
    var searchInMyLibrary by rememberSaveable { mutableStateOf(false) }
    val searchDownloads by androidx.compose.runtime.produceState(emptyList<Song>(), searchInMyLibrary) {
        if (searchInMyLibrary) value = runCatching { Downloads.getDownloadedSongs(context) }.getOrDefault(emptyList())
    }
    val searchMyLibrary = remember(libraryState, searchDownloads) {
        val page = (libraryState as? UiState.Success)?.data
        com.cosmotune.ui.search.MyLibrary.of(page?.likedSongs.orEmpty(), page?.librarySongs.orEmpty(), searchDownloads, page?.shelves.orEmpty())
    }
    val addonResults by viewModel.addonResults.collectAsStateWithLifecycle()
    val addonSearchProgress by viewModel.addonSearchProgress.collectAsStateWithLifecycle()
    val searchInChoice by viewModel.searchInChoice.collectAsStateWithLifecycle()
    // Opens a provider's verification by itself when a search or stream needs it, and closes it on completion.
    com.cosmotune.ui.providers.ProviderVerificationHost(playerOpen = showNowPlaying)
    val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()
    val incomingJamInvite by JamInviteLink.pending.collectAsStateWithLifecycle()
    var activeJamInviteCode by rememberSaveable { mutableStateOf<String?>(null) }
    var activeJamInviteServer by rememberSaveable { mutableStateOf<String?>(null) }

    // An invite is navigation and an action: reveal the Jam settings page now,
    // then let that page join once an account is available. Keeping the code
    // here lets a sign-in round trip return to the invite it started from.
    LaunchedEffect(incomingJamInvite) {
        val invite = incomingJamInvite ?: return@LaunchedEffect
        activeJamInviteCode = invite.code
        activeJamInviteServer = invite.serverUrl
        dismissPlayer()
        showReplay = false
        replayStory = null
        showReplayShare = false
        showAccountScrobbling = false
        showSources = false
        showEqualizer = false
        showHistory = false
        showDiscord = false
        showSpotify = false
        libraryShowAll = null
        viewModel.clearDetail()
        webSession = null
        showSettings = true
        showListenTogether = true
        JamInviteLink.handled()
    }
    LaunchedEffect(signedIn, activeJamInviteCode) {
        if (signedIn && activeJamInviteCode != null) {
            showSettings = true
            showListenTogether = true
        }
    }
    val account by viewModel.account.collectAsStateWithLifecycle()
    val selectedChannelName by viewModel.selectedChannelName.collectAsStateWithLifecycle()
    val googleAccounts by viewModel.googleAccounts.collectAsStateWithLifecycle()
    val activeAccountId by viewModel.activeAccountId.collectAsStateWithLifecycle()
    val activeProfileId by viewModel.activeProfileId.collectAsStateWithLifecycle()
    val historyState by viewModel.history.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    val lyricsSource by viewModel.lyricsSource.collectAsStateWithLifecycle()
    val lyricsChecked by viewModel.lyricsChecked.collectAsStateWithLifecycle()
    val lyricsProviderStates by viewModel.lyricsProviderStates.collectAsStateWithLifecycle()
    val searchHistory by viewModel.searchHistory.collectAsStateWithLifecycle()
    val searchSuggestions by viewModel.suggestions.collectAsStateWithLifecycle()
    val searchLoadingMore by viewModel.searchLoadingMore.collectAsStateWithLifecycle()
    val searchScrollReset by viewModel.searchScrollReset.collectAsStateWithLifecycle()
    val detailStack by viewModel.detailStack.collectAsStateWithLifecycle()
    val releaseLibrary by viewModel.releaseLibrary.collectAsStateWithLifecycle()
    val detail = detailStack.lastOrNull()
    // Local Music has no artwork to wash the top inset in, so it renders with
    // the ordinary bounded status bar rather than the artwork gradient used by
    // album/artist/playlist pages. Downloads is the same page, and the tab row
    // it now carries sits directly under the bar, so it needs that same plain
    // treatment rather than a release-style colour wash over its tabs.
    //
    // A downloaded playlist's page is under `local:` too and is none of that: it
    // has a cover and a track list, so it takes the bar every other release page
    // takes. Hence the folder question rather than the prefix.
    val isLocalDetail = detail?.browseId.isDeviceFolder()
    // Not keyed on the browse id and not remembered here: each page's choice
    // lives in AppSettings keyed by that page â€” Spotify-style, one playlist's
    // order never imposes itself on another, and every page keeps its own
    // across visits.
    val detailSongSorts by AppSettings.detailSongSorts.collectAsStateWithLifecycle()
    val songSort = detail?.browseId?.let { detailSongSorts[it] } ?: SongSort.DEFAULT
    var songSortMenuOpen by rootDialogs.songSortMenuOpen
    val likeStatuses by viewModel.likeStatuses.collectAsStateWithLifecycle()
    // Which tracks are being held on YouTube's own upload, so the player's menu
    // offers the way back out of a revert rather than the revert again.
    val pinnedToOriginal by OriginalVersion.pinned.collectAsStateWithLifecycle()
    val qualityUpgradesInFlight by NerdStats.racingLossless.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val playlistsLoading by viewModel.playlistsLoading.collectAsStateWithLifecycle()

    // Settings has no tab of its own â€” it sits on top of whatever tab was
    // selected. A pushed album/artist page (from the player, search, etc.)
    // should surface above it rather than being hidden behind it.
    LaunchedEffect(detail) { if (detail != null && commonSettings == null) showSettings = false }
    LaunchedEffect(detail?.browseId) { detailActiveShelf = null }
    LaunchedEffect(showSettings) {
        if (!showSettings) {
            showAccountScrobbling = false
            showSpotify = false
        }
    }

    // Manga/Podio replace Music's root. Their shared profile menu opens these real screens,
    // then closing the destination returns to the originating mode instead of stranding it in Music.
    val modeNavigation by ModeNavigationRequest.pending.collectAsStateWithLifecycle()
    var returnToMode by rememberSaveable { mutableStateOf<com.cosmotune.design.AppMode?>(null) }
    var modeDestination by rememberSaveable { mutableStateOf<ModeNavigationRequest.Destination?>(null) }
    LaunchedEffect(modeNavigation) {
        if (commonSettings != null) return@LaunchedEffect
        val request = modeNavigation ?: return@LaunchedEffect
        // Music's saved slot may still contain the page that was open when its mode was left.
        // A new menu destination must not be covered by it or reveal it after Sources closes.
        dismissPlayer()
        showSettings = false
        settingsSubScreen = null
        showAccountScrobbling = false
        showSources = false
        showListenTogether = false
        showEqualizer = false
        showHistory = false
        libraryShowAll = null
        showDiscord = false
        showSpotify = false
        showReplay = false
        replayStory = null
        showReplayShare = false
        showAccountSelector = false
        webSession = null
        viewModel.clearDetail()
        returnToMode = request.returnMode
        modeDestination = request.destination
        when (request.destination) {
            ModeNavigationRequest.Destination.ACCOUNT -> if (signedIn) {
                viewModel.loadChannels()
                showAccountSelector = true
            } else showSettings = true
            ModeNavigationRequest.Destination.SETTINGS -> showSettings = true
            ModeNavigationRequest.Destination.SOURCES -> {
                showSettings = true
                settingsSubScreen = "sources"
                showSources = true
            }
        }
        ModeNavigationRequest.handled(request)
    }
    LaunchedEffect(showSettings, showAccountSelector, webSession, returnToMode, modeDestination, modeNavigation) {
        val origin = returnToMode ?: return@LaunchedEffect
        if (modeNavigation == null && modeDestination != null && !showSettings && !showAccountSelector && webSession == null) {
            returnToMode = null
            modeDestination = null
            // A shared link or a deliberately opened Music page takes precedence over the return trip.
            if (MusicLink.pending.value == null && detail == null) cosmoShell.settings.setMode(origin)
        }
    }
    LaunchedEffect(showSettings, webSession, commonSettings) {
        if (commonSettings != null && !showSettings && webSession == null) closeCommonSettings()
    }

    // The Downloads page is a snapshot of the folder, taken when it was opened.
    // Saving a track or deleting one while it is on screen changes what belongs
    // on it â€” and now that the page groups by artist and album, a stale list is
    // stale counts and a missing row in three places rather than one. So it is
    // taken again whenever the record of what's on disk changes.
    val savedDownloads by Downloads.saved.collectAsStateWithLifecycle()
    val localMusicFolderUri by AppSettings.localMusicFolderUri.collectAsStateWithLifecycle()
    val filterNonMusicAudio by AppSettings.filterNonMusicAudio.collectAsStateWithLifecycle()
    val webdavUrl by AppSettings.webdavUrl.collectAsStateWithLifecycle()
    val smbHost by AppSettings.smbHost.collectAsStateWithLifecycle()
    val librarySort by AppSettings.librarySort.collectAsStateWithLifecycle()
    // The releases those files were asked for as â€” read here rather than in the
    // page so the Downloads folder recomposes when one is added, the same way it
    // does when a file is.
    val savedCollections by Downloads.collections.collectAsStateWithLifecycle()
    // The playlists and albums among them, for the Library page's On Device
    // shelf. Read off both records: the collection record is what says a
    // release was downloaded whole, and what is on disk is what says it still
    // has anything left to open.
    val downloadedReleases = remember(savedCollections, savedDownloads) {
        Downloads.savedReleases()
    }
    // Playlists imported without (or instead of) a YouTube Music account live
    // in the app's own store, and sit on the same shelf as the downloaded ones.
    val localPlaylists by com.cosmotune.music.data.spotify.LocalPlaylistStore.playlists.collectAsStateWithLifecycle()
    val localPlaylistItems = localPlaylists.map { playlist ->
        ShelfItem(
            title = playlist.title,
            subtitle = stringResource(R.string.local_playlist_subtitle, playlist.songs.size),
            thumbnailUrl = playlist.songs.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl,
            videoId = null,
            browseId = playlist.browseId,
        )
    }
    // What a browse id is recorded under in Downloads.collections, when it names
    // a release downloaded whole â€” see BrowseTarget.downloadId. A downloaded
    // playlist's own page and its card both carry the id under the
    // `local:playlist:` prefix; a release still reachable by its real id (an
    // album's own page, a search hit) is looked up directly under that instead.
    val downloadIdFor: (String?) -> String? = { id ->
        id?.let { Downloads.recordIdOf(it) ?: it }?.takeIf { it in savedCollections }
    }
    LaunchedEffect(savedDownloads, savedCollections, detail?.browseId) {
        val openPage = detail ?: return@LaunchedEffect
        val open = openPage.browseId
        // A downloaded playlist's page is a snapshot of the same folder and goes
        // stale for the same reasons â€” and it is the one page a delete can empty
        // out entirely, which is worth saying rather than leaving rows behind
        // that play nothing.
        if (openPage.songs !is UiState.Loading &&
            (open == "local:downloads" || open == CACHE_FOLDER_BROWSE_ID || Downloads.recordIdOf(open) != null ||
                com.cosmotune.music.data.spotify.LocalPlaylistStore.getPlaylist(open) != null)
        ) {
            viewModel.reloadLocalDetail(open)
        }
    }
    LaunchedEffect(localMusicFolderUri, filterNonMusicAudio) {
        if (detail?.browseId == "local:all") {
            viewModel.reloadLocalDetail("local:all")
        }
    }
    LaunchedEffect(webdavUrl) {
        if (detail?.browseId == com.cosmotune.music.data.webdav.WebDavConfig.BROWSE_ID) {
            viewModel.reloadLocalDetail(com.cosmotune.music.data.webdav.WebDavConfig.BROWSE_ID)
        }
    }
    LaunchedEffect(smbHost) {
        if (detail?.browseId == com.cosmotune.music.data.smb.SmbConfig.BROWSE_ID) {
            viewModel.reloadLocalDetail(com.cosmotune.music.data.smb.SmbConfig.BROWSE_ID)
        }
    }
    val controller = rememberMediaController()
    val player = rememberPlayerState(controller)
    // The mode sheet's cards: what each mode was left on, read only while the sheet is open.
    val glanceContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val glanceSong by androidx.compose.runtime.rememberUpdatedState(player.song)
    val modeGlances: @Composable () -> Map<AppMode, com.cosmotune.ui.kit.ModeGlance> = remember(glanceContext) { {
        buildMap {
            glanceSong?.let { put(AppMode.MUSIC, com.cosmotune.ui.kit.ModeGlance(it.title, it.thumbnailUrl)) }
            com.cosmotune.ui.home.watchGlance(com.cosmotune.music.watch.AndroidWatch.repository(glanceContext))?.let { put(AppMode.WATCH, it) }
            com.cosmotune.ui.home.podioGlance(com.cosmotune.podio.PodioRefreshWorker.libraryFile(glanceContext))?.let { put(AppMode.PODIO, it) }
            putAll(com.cosmotune.reading.ui.readingGlances())
        }
    } }
    cosmoShell.FollowCover(player.song, player.queue.getOrNull(player.queueIndex + 1))
    // A resume in a party is performed on the instant the server schedules, not
    // when it was pressed, and nothing about the player moves in between â€” so
    // the transport spends that round trip drawn as though the tap never landed.
    // Folded into the buffering flag every play button already answers to, since
    // to a listener the two are the same fact: it is coming, wait.
    val awaitingPartyStart by ListenTogether.awaitingStart.collectAsStateWithLifecycle()
    // Waiting for the network after a dropped connection is the same fact again: it is coming.
    val reconnecting by com.cosmotune.music.playback.recovery.PlaybackReconnectStatus.reconnecting.collectAsStateWithLifecycle()
    val playPauseBusy = player.isLoading || awaitingPartyStart || (reconnecting != null && reconnecting == player.song?.videoId)
    // Listening in a party whose host has taken the controls. Read once here
    // and handed to every surface, so the player, the mini player and the glass
    // bar can never disagree about whether this device may drive the music.
    val controlsLocked = partyState.controlsLocked
    val previewRequested by com.cosmotune.music.widget.PreviewTile.pending.collectAsStateWithLifecycle()
    LaunchedEffect(previewRequested) {
        if (previewRequested) {
            closeCommonSettings()
            dismissPlayer()
            showSettings = false
            showSources = false
            showHistory = false
            showReplay = false
            showSpotify = false
            showDiscord = false
            showEqualizer = false
            libraryShowAll = null
            viewModel.clearDetail()
            selectedTab = TAB_HOME
        }
    }
    var queueNotice by remember { mutableStateOf<QueueActionNotice?>(null) }
    var queueNoticeId by remember { mutableIntStateOf(0) }
    val showQueueNotice: (String) -> Unit = { message ->
        queueNoticeId += 1
        queueNotice = QueueActionNotice(queueNoticeId, message)
    }
    LaunchedEffect(queueNotice?.id) {
        val shown = queueNotice ?: return@LaunchedEffect
        delay(3_000)
        if (queueNotice?.id == shown.id) queueNotice = null
    }
    // A playlist kept in sync with YouTube Music that could not be synced says so, once.
    LaunchedEffect(Unit) { com.cosmotune.music.data.ytsync.YtMirrorStatus.notice.collect { showQueueNotice(it) } }
    val syncFailures by com.cosmotune.music.data.ytsync.YtMirrorStatus.failed.collectAsStateWithLifecycle()
    // Why a control did nothing, on the same strip above the mini player that
    // already answers "added to queue". Reached from every surface that had a
    // control taken away â€” see [ListenTogether.State.controlsLocked].
    val hostOnlyMessage = stringResource(R.string.listen_together_host_only_notice)
    val showHostOnlyNotice: () -> Unit = { showQueueNotice(hostOnlyMessage) }

    /**
     * Whether the host has taken the music, and say so if they have.
     *
     * Every way the app starts or reorders playback funnels through one of the
     * lambdas below, and each asks this first. Checked here rather than left to
     * the player: the service refuses these actions anyway, but by then the tap
     * has already been half-applied â€” a queue swapped with nothing to play it,
     * or a resume of whatever the party was on â€” which is what a listener saw
     * as the music flickering on and off.
     */
    val refusedByHost: () -> Boolean = {
        val locked = ListenTogether.state.value.controlsLocked
        if (locked) showHostOnlyNotice()
        locked
    }

    /**
     * The one play/pause every surface presses.
     *
     * In a locked party this still works â€” it stops and starts *this* device
     * without touching the party, which is the whole of what a listener is
     * left with. The exception is a party that is itself paused: there is
     * nothing to join and nothing to hold out of, so the tap says why instead
     * of starting a second of audio that [PartySync] then has to stop.
     */
    val togglePlayPause: () -> Unit = {
        controller?.let { c ->
            val party = ListenTogether.state.value
            if (party.controlsLocked && !party.playback.isPlaying && !c.isPlaying) {
                showHostOnlyNotice()
            } else if (c.isPlaying) {
                c.pause()
            } else {
                c.play()
            }
        }
    }
    val shuffleEnabled by QueueShuffle.enabled.collectAsStateWithLifecycle()
    val preferMusicOnly by AppSettings.preferMusicOnly.collectAsStateWithLifecycle()
    // A conversion is deliberately scoped to the current listening session.
    // Keeping the complete original row here lets Revert restore the exact
    // video upload, including its title and playlist identity, rather than
    // trying to reconstruct it from the catalogue match.
    var convertedFromVideo by remember { mutableStateOf<Song?>(null) }
    var convertedAudioId by remember { mutableStateOf<String?>(null) }
    var switchingAudioVersion by remember { mutableStateOf(false) }
    // Revert is an explicit choice for this occurrence of the track. Without
    // remembering it, the automatic preference would see the restored video
    // as a fresh item and immediately convert it again.
    var keepVideoId by remember { mutableStateOf<String?>(null) }
    // Track conversion from audio to video (inverse of above)
    var convertedFromAudio by remember { mutableStateOf<Song?>(null) }
    var convertedVideoId by remember { mutableStateOf<String?>(null) }
    // Optimistically updated track for instant UI updates when switching versions
    var optimisticVersionSong by remember { mutableStateOf<Song?>(null) }
    // Track whether alternate (film/video vs release/audio) version exists for current track
    var hasAlternateVersion by remember { mutableStateOf(false) }

    // Lyrics follow whatever is playing; duration lands a beat after the track.
    // Keyed on the lyric settings too, so turning a source on or off applies to
    // the track already playing rather than only the next one.
    val syncedLyricsEnabled by AppSettings.syncedLyrics.collectAsStateWithLifecycle()
    val lyricsSources by AppSettings.lyricsSources.collectAsStateWithLifecycle()
    // And on the songs whose lyrics the listener removed ("Remove these lyrics"), which ask the other sources instead.
    val lyricsBlocksVersion by com.cosmotune.music.data.lyrics.LyricsBlocks.version.collectAsStateWithLifecycle()
    LaunchedEffect(player.song?.videoId, player.durationMs, syncedLyricsEnabled, lyricsSources, lyricsBlocksVersion) {
        player.song?.let {
            viewModel.loadLyrics(
                it.videoId,
                it.title,
                it.artist,
                // The player's own length, and the catalogue's where it has
                // none yet. Paused, ExoPlayer never finishes preparing the
                // track it was skipped to, so it reports no duration at all â€”
                // and a lookup that waits for one waits for ever, which left
                // the lyrics of a paused track loading until it was played.
                player.durationMs.takeIf { ms -> ms > 0L } ?: it.durationMillis(),
                it.albumName,
                it.localUri,
            )
        }
    }

    val homeListState = rememberLazyListState()
    val homeFocus = remember { com.cosmotune.ui.home.MusicHomeFocus() }
    val exploreListState = rememberLazyListState()
    val moodGenreListState = rememberLazyListState()
    val libraryListState = rememberLazyListState()
    val historyListState = rememberLazyListState()
    val libraryShowAllGridState = rememberLazyGridState()
    val searchListState = rememberLazyListState()
    val releasesListState = rememberLazyListState()
    val currentListState = when (selectedTab) {
        TAB_HOME -> homeListState
        TAB_RELEASES -> releasesListState
        TAB_EXPLORE -> if (selectedMoodGenre == null) exploreListState else moodGenreListState
        TAB_LIBRARY -> libraryListState
        else -> searchListState
    }

    // Pull-to-refresh: the drag lives with the feed, but the indicator is the
    // line under the top bar, so the state has to be visible to both.
    val homePull = rememberPullToRefreshState()
    val explorePull = rememberPullToRefreshState()
    val libraryPull = rememberPullToRefreshState()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    // A feed whose refresh failed while it kept its content: the page shows a small "Couldn't refresh" over it.
    val refreshFailed by viewModel.refreshFailed.collectAsStateWithLifecycle()
    val currentFeed = when {
        showSettings || showAccountScrobbling || detail != null -> null
        selectedTab == TAB_HOME -> MainViewModel.Feed.HOME
        selectedTab == TAB_EXPLORE -> MainViewModel.Feed.EXPLORE
        selectedTab == TAB_LIBRARY -> MainViewModel.Feed.LIBRARY
        else -> null
    }
    // The lead shelf is listening history, so opening Home after playing
    // something is exactly when it needs re-fetching.
    LaunchedEffect(currentFeed) {
        if (currentFeed == MainViewModel.Feed.HOME) viewModel.onHomeShown()
        // Likewise for Library: a playlist created or a song liked since it
        // was last fetched is a change to exactly this page.
        if (currentFeed == MainViewModel.Feed.LIBRARY) viewModel.onLibraryShown()
    }

    val currentPull = when (currentFeed) {
        MainViewModel.Feed.HOME -> homePull
        MainViewModel.Feed.EXPLORE -> explorePull
        MainViewModel.Feed.LIBRARY -> libraryPull
        null -> null
    }
    // Settings and a mood's page lead with their own big heading: the bar's title waits until it has scrolled away instead of
    // repeating it right above it. Each page starts from its top.
    val headingScroll = remember { com.cosmotune.ui.chrome.HeadingScroll() }
    val headingPast = with(androidx.compose.ui.platform.LocalDensity.current) { 56.dp.toPx() }
    LaunchedEffect(showSettings, settingsSubScreen, selectedMoodGenre, selectedTab) { headingScroll.reset() }
    // Read through derivedStateOf, so a scroll recomposes the shell only when the answer flips.
    val headingGone by remember(headingPast) { derivedStateOf { headingScroll.past(headingPast) } }
    val scrolled by remember(currentListState) {
        derivedStateOf {
            currentListState.firstVisibleItemIndex > 0 ||
                currentListState.firstVisibleItemScrollOffset > 24
        }
    }

    // A pushed album/artist/playlist page has a large header of its own â€” the
    // sleeve, or an artist's photo running edge to edge â€” which owns the title
    // until it is scrolled away, exactly as a tab's big heading does. The state
    // is hoisted because the bar lives beside that page rather than inside it,
    // and is rebuilt per page: pushing a second one must not inherit the
    // first's scroll offset.
    // As [detailListState], for Replay: its own large heading owns the title
    // until it is scrolled away, and the bar lives out here rather than on the
    // page. Rebuilt per opening so reopening starts at the top.
    val replayListState = remember(showReplay, replayLandingPage) { LazyListState() }
    val replayScrolled by remember(replayListState) {
        derivedStateOf {
            replayListState.firstVisibleItemIndex > 0 ||
                replayListState.firstVisibleItemScrollOffset > 24
        }
    }

    // AnimatedContent keeps the outgoing page composed during its fade. A
    // single state remembered from only the *current* detail id is therefore
    // handed to both the outgoing and incoming LazyColumns for that interval.
    // Compose lazy state is one-layout state: sharing it between those lists
    // can leave the incoming album attached to the disappearing artist/grid
    // layout and unable to consume scroll gestures. Keep one state per page
    // while it is on the navigation stack instead.
    val detailListStates = remember { mutableMapOf<String, LazyListState>() }
    val detailListState = detail?.browseId?.let { browseId ->
        detailListStates.getOrPut(browseId) { LazyListState() }
    } ?: remember { LazyListState() }
    LaunchedEffect(detailStack.map { it.browseId }) {
        detailListStates.keys.retainAll(detailStack.mapTo(HashSet()) { it.browseId })
    }
    val detailTitleDrop = with(LocalDensity.current) { DETAIL_TITLE_DROP.toPx() }
    val detailScrolled by remember(detailListState, detailTitleDrop) {
        derivedStateOf {
            detailListState.firstVisibleItemIndex > 0 ||
                detailListState.firstVisibleItemScrollOffset > detailTitleDrop
        }
    }

    // Held, not rebuilt. `listOf` hands back a new instance on every pass, and a
    // List is not a type the compiler can call stable, so under strong skipping
    // the bar this is handed to compares it by identity, never matches, and so
    // can never skip. This composable re-runs on every frame of a scroll â€” it
    // reads [scrolled] â€” which made the whole floating bar, both of its states
    // and every glass surface on them recompose once per frame for the length of
    // a fold. Keyed on the labels so a locale change still rebuilds it.
    val homeLabel = stringResource(R.string.home)
    val playLabel = stringResource(R.string.play)
    val exploreLabel = stringResource(R.string.explore)
    val libraryLabel = stringResource(R.string.library)
    val searchLabel = stringResource(R.string.search)
    val releasesLabel = org.jetbrains.compose.resources.stringResource(SharedRes.string.cosmo_releases)
    val likedLabel = org.jetbrains.compose.resources.stringResource(SharedRes.string.cosmo_liked_songs)
    val downloadsLabel = stringResource(R.string.downloads)
    val historyLabel = stringResource(R.string.history)
    val replayLabel = stringResource(R.string.replay)
    val queueLabel = stringResource(R.string.queue)
    val sharedLinkLabel = stringResource(R.string.shared_link)
    // The top bar's title of each tab, by its number.
    val tabLabels = listOf(homeLabel, exploreLabel, libraryLabel, searchLabel)

    val scope = rememberCoroutineScope()

    // Carrying on from another device of the account: what it played, offered in Home's top card while this phone plays nothing.
    // Looked up only while the app is on screen.
    val elsewhereHandoff by com.cosmotune.music.data.cloud.AndroidCloud.handoff.elsewhere.collectAsState()
    val elsewhereLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    // Settings, Player, Keep the screen on: "Whenever music plays" holds it anywhere in the app.
    com.cosmotune.music.ui.player.PlaybackKeepsScreenOn(player.isPlaying)
    LaunchedEffect(player.isPlaying) {
        if (player.isPlaying) {
            com.cosmotune.music.data.cloud.AndroidCloud.handoff.look(isPlaying = true)
            return@LaunchedEffect
        }
        elsewhereLifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) {
                com.cosmotune.music.data.cloud.AndroidCloud.handoff.look(isPlaying = false)
                kotlinx.coroutines.delay(45_000L)
            }
        }
    }
    val elsewhereOffer = elsewhereHandoff?.let { handoff ->
        handoff.song?.let { song ->
            com.cosmotune.ui.home.ElsewhereOffer(
                song, handoff.deviceName, handoff.positionAt(System.currentTimeMillis()), handoff.durationMs, handoff.upNext,
                onContinue = {
                    if (!ListenTogether.state.value.inParty) scope.launch {
                        controller?.playSongs(handoff.songs, handoff.index, handoff.positionAt(System.currentTimeMillis()))
                    }
                },
                onPutAside = { com.cosmotune.music.data.cloud.AndroidCloud.handoff.putAside(handoff) },
            )
        }
    }

    // Copies tracks to the WebDAV server, leaving the local files alone.
    // A clash suspends the batch on WebDavUploads.conflict until the dialog
    // above answers it, so this needs nothing more than the summary.
    fun uploadToWebDav(songs: List<Song>) {
        scope.launch {
            val summary = com.cosmotune.music.data.webdav.WebDavUploads.upload(context, songs)
            if (summary.total > 0) {
                showQueueNotice(
                    context.getString(
                        R.string.webdav_upload_summary,
                        summary.uploaded,
                        summary.skipped,
                        summary.failed,
                    ),
                )
            }
            if (summary.uploaded > 0 &&
                detail?.browseId == com.cosmotune.music.data.webdav.WebDavConfig.BROWSE_ID
            ) {
                viewModel.reloadLocalDetail(com.cosmotune.music.data.webdav.WebDavConfig.BROWSE_ID)
            }
        }
    }

    /**
     * Resolve and apply the catalogue release without replacing the video row
     * up front. That makes the video's title/artwork visible immediately and
     * leaves it in place as the fallback if matching fails.
     *
     * Automatic requests temporarily hold playback because the music-only
     * preference is the version the listener asked to hear. Manual requests
     * preserve the old behaviour and let the video keep playing meanwhile.
     */
    suspend fun switchToMusicOnly(song: Song, pauseWhileResolving: Boolean) {
        val c = controller ?: return
        val index = c.currentMediaItemIndex
        if (index !in 0 until c.mediaItemCount ||
            c.currentMediaItem?.mediaId != song.videoId ||
            switchingAudioVersion
        ) return

        val resumeAfterResolution = pauseWhileResolving && c.playWhenReady
        switchingAudioVersion = true
        keepVideoId = null
        val holdUntilAligned = AppSettings.smartVersionAlignment.value
        if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = true
        if (pauseWhileResolving) c.pause()
        try {
            TrackLog.d("Player", "audio switch requested for '${song.title}'", song.videoId)
            val audio = runCatching { YtMusicRepository.resolveAudio(song) }.getOrNull()
            val stillCurrent = c.currentMediaItemIndex == index &&
                c.currentMediaItem?.mediaId == song.videoId

            // The original MediaItem was never removed, so failure only needs
            // to release the loading state and resume it immediately.
            if (audio == null || audio.videoId == song.videoId) {
                TrackLog.w("Player", "audio switch found no distinct official song", song.videoId)
                if (stillCurrent && resumeAfterResolution) c.play()
                return
            }
            if (!stillCurrent) {
                TrackLog.d("Player", "audio switch discarded; listener changed track", song.videoId)
                return
            }

            convertedFromVideo = song
            convertedAudioId = audio.videoId
            TrackLog.d("Player", "audio switch applying '${audio.title}' (${audio.videoId})", song.videoId)
            val target = audio.copy(
                isVideoOrigin = true,
                queueTier = song.queueTier,
                queueEntryId = song.queueEntryId,
                radioName = song.radioName,
                playbackSource = song.playbackSource,
                playbackSourceType = song.playbackSourceType,
                playbackSourceId = song.playbackSourceId,
            )
            if (!holdUntilAligned || VersionAudioAligner.getCachedOffsetMs(song.videoId, target.videoId) != null) {
                optimisticVersionSong = target
            }
            // Let go of the bar *before* the command goes out: the service
            // raises it again the moment its own job starts, and releasing
            // first is what makes the handover correct whichever way that
            // command dispatches â€” inline or on the next turn of the loop.
            // The same line in the finally is the catch-all for every path
            // that never got this far, where nothing else would release it.
            if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = false
            c.swapToVersion(target)
        } finally {
            if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = false
            switchingAudioVersion = false
        }
    }

    /**
     * Resolve and apply the video version without replacing the audio row
     * up front. This is the inverse of switchToMusicOnly.
     */
    suspend fun switchToVideo(song: Song, pauseWhileResolving: Boolean) {
        val c = controller ?: return
        val index = c.currentMediaItemIndex
        if (index !in 0 until c.mediaItemCount ||
            c.currentMediaItem?.mediaId != song.videoId ||
            switchingAudioVersion
        ) return

        val resumeAfterResolution = pauseWhileResolving && c.playWhenReady
        switchingAudioVersion = true
        // Mirrors the music-only path: the bar lights up for the resolve and
        // the service keeps it lit through the measure-and-cut, and the row
        // stays on the audio version until that swap actually commits â€” see
        // [alignmentPending] at the toggle.
        val holdUntilAligned = AppSettings.smartVersionAlignment.value
        if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = true
        if (pauseWhileResolving) c.pause()
        try {
            TrackLog.d("Player", "video switch requested for '${song.title}'", song.videoId)
            val video = runCatching { YtMusicRepository.resolveVideo(song) }.getOrNull()
            val stillCurrent = c.currentMediaItemIndex == index &&
                c.currentMediaItem?.mediaId == song.videoId

            if (video == null || video.videoId == song.videoId) {
                TrackLog.w("Player", "video switch found no distinct video", song.videoId)
                if (stillCurrent && resumeAfterResolution) c.play()
                return
            }
            if (!stillCurrent) {
                TrackLog.d("Player", "video switch discarded; listener changed track", song.videoId)
                return
            }

            convertedFromAudio = song
            convertedVideoId = video.videoId
            TrackLog.d("Player", "video switch applying '${video.title}' (${video.videoId})", song.videoId)
            val target = video.copy(
                queueTier = song.queueTier,
                queueEntryId = song.queueEntryId,
                radioName = song.radioName,
                playbackSource = song.playbackSource,
                playbackSourceType = song.playbackSourceType,
                playbackSourceId = song.playbackSourceId,
            )
            // Not while an alignment is still owed: claiming the video here
            // would show a version the player is not playing yet, and would
            // make the switch look finished before it had begun.
            if (!holdUntilAligned ||
                VersionAudioAligner.getCachedOffsetMs(song.videoId, target.videoId) != null
            ) {
                optimisticVersionSong = target
            }
            // Released before the handover for the same reason as the
            // music-only path above: the service owns the flag from here, and
            // the finally only exists for the paths that never send.
            if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = false
            c.swapToVersion(target)
        } finally {
            if (holdUntilAligned) AppSettings.versionAlignmentInProgress.value = false
            switchingAudioVersion = false
        }
    }

    fun playFrom(
        allSongs: List<Song>,
        allIndex: Int,
        source: QueueSource,
        // An album or playlist page's own rows go to the service's bounded context window
        // (BC-05); see ReleasePagePlayback.
        boundedContext: Boolean = false,
        continuationToken: String? = null,
    ) {
        // A Spotify page lists songs it has not found on YouTube Music yet (or
        // never will); those can't be queued, so play the rest in their order.
        if (allSongs.getOrNull(allIndex)?.isUnresolvedSpotify == true) return
        val songs = allSongs.filterNot { it.isUnresolvedSpotify }
        val index = songs.indexOf(allSongs.getOrNull(allIndex)).coerceAtLeast(0)
        playRequestGeneration++
        activeRadioSeed = null
        scope.launch {
            if (refusedByHost()) return@launch
            val c = controller ?: return@launch
            val currentTimeline = player.queue.takeIf { it.size == c.mediaItemCount }
                ?: (0 until c.mediaItemCount).map { c.getMediaItemAt(it).toSong() }
            val currentIndex = c.currentMediaItemIndex

            val route = com.cosmotune.music.playback.ReleasePagePlayback.route(
                bounded = boundedContext,
                inParty = ListenTogether.state.value.inParty,
                // A Cast session still owns the full queue on the phone so the receiver can
                // follow its existing queue semantics; the service repeats this guard for
                // commands that race a newly connected receiver.
                casting = com.cosmotune.music.playback.cast.CastController.state.value.casting,
            )
            if (route == com.cosmotune.music.playback.ReleasePagePlayback.Route.PARTY) {
                val selectedSong = songs.getOrNull(index) ?: return@launch
                val party = ListenTogether.state.value
                val partyQueue = party.queue.items
                val partyIndex = partyQueueIndexOf(party.queue, party.playback, party.playback.track?.videoId)
                val upcomingPartyTracks = if (partyIndex >= 0) {
                    partyQueue.drop(partyIndex + 1)
                } else {
                    emptyList()
                }
                val timeline = QueueCoordinator.buildPartyPlaybackQueue(
                    tappedSong = selectedSong,
                    source = source,
                    upcomingPartyTracks = upcomingPartyTracks,
                )
                c.playSongs(timeline, 0)
            } else if (route == com.cosmotune.music.playback.ReleasePagePlayback.Route.BOUNDED) {
                c.playBoundedContext(songs, index, source, continuationToken)
            } else {
                val result = QueueCoordinator.buildContextQueue(
                    currentTimeline = currentTimeline,
                    currentIndex = currentIndex,
                    newContextSongs = songs,
                    selectedIndex = index,
                    contextSource = source,
                )
                c.playSongs(result.timeline, result.startIndex)
            }
            // Start playback in the mini-player; the user opens the full view by tapping it.
        }
    }
    // Kept for entry points whose rows already carry their origin (notably a
    // collection action fetched before this callback). The explicit wrappers
    // below are preferred because a track's album is not necessarily where it
    // was played from.
    val play: (List<Song>, Int) -> Unit = { songs, index ->
        val first = songs.getOrNull(index)
        val source = QueueSource(
            title = first?.playbackSource ?: first?.albumName ?: queueLabel,
            type = first?.playbackSourceType ?: PlaybackSourceType.QUEUE,
            id = first?.playbackSourceId,
        )
        playFrom(songs, index, source)
    }
    com.cosmotune.music.ui.player.BindKaraoke(
        player.song?.takeUnless { ListenTogether.state.value.inParty || com.cosmotune.music.playback.cast.CastController.state.value.casting },
    ) { track -> playFrom(listOf(track), 0, QueueSource("Karaoke", PlaybackSourceType.BROWSE)) }
    LaunchedEffect(player.song?.videoId) {
        if (optimisticVersionSong?.videoId == player.song?.videoId ||
            (optimisticVersionSong != null && player.song?.videoId != convertedAudioId && player.song?.videoId != convertedVideoId && player.song?.videoId != keepVideoId)
        ) {
            optimisticVersionSong = null
        }
        if (activeRadioSeed?.first != player.song?.videoId) activeRadioSeed = null
        if (keepVideoId != player.song?.videoId) keepVideoId = null
        if (player.song?.videoId != convertedAudioId) {
            convertedFromVideo = null
            convertedAudioId = null
            switchingAudioVersion = false
        }
        if (player.song?.videoId != convertedVideoId) {
            convertedFromAudio = null
            convertedVideoId = null
            switchingAudioVersion = false
        }
    }

    // Start with the video MediaItem so the main player is populated at once,
    // then resolve its catalogue counterpart behind the loading indicators.
    // A failed/identical match simply resumes this untouched video.
    LaunchedEffect(player.song?.videoId, preferMusicOnly) {
        if (commonSettings != null) return@LaunchedEffect
        val song = player.song ?: return@LaunchedEffect
        if (preferMusicOnly && song.isVideo && song.videoId != keepVideoId) {
            switchToMusicOnly(song, pauseWhileResolving = true)
        }
    }

    // Check if alternate (video vs audio) version exists in background.
    // Skipped entirely in a Listen Together party: the track playing there is
    // shared by everyone in it, and a per-listener version switch would put
    // each member on their own cut of what is supposed to be one song â€” see
    // [ListenTogether] and the matching guard server-side in
    // [PlaybackService.smoothSwapCurrentTrackVersion].
    LaunchedEffect(player.song?.videoId, convertedAudioId, convertedVideoId, partyState.inParty) {
        val song = player.song
        if (song == null || partyState.inParty) {
            hasAlternateVersion = false
            return@LaunchedEffect
        }
        if ((convertedFromVideo != null && convertedAudioId == song.videoId) ||
            (convertedFromAudio != null && convertedVideoId == song.videoId)) {
            hasAlternateVersion = true
            return@LaunchedEffect
        }
        hasAlternateVersion = false
        val exists = withContext(Dispatchers.IO) {
            if (song.isVideo) {
                runCatching {
                    val resolved = YtMusicRepository.resolveAudio(song)
                    resolved.videoId != song.videoId
                }.getOrDefault(false)
            } else {
                runCatching {
                    YtMusicRepository.resolveVideo(song) != null
                }.getOrDefault(false)
            }
        }
        if (player.song?.videoId == song.videoId) {
            hasAlternateVersion = exists
        }
    }

    /**
     * A song picked on its own â€” off a home card or a search hit â€” starts a
     * station rather than queueing the list it was shown in. Searching
     * "Perfect" and tapping the top hit otherwise queues twenty covers and
     * remixes of the same song. Album, artist and playlist pages keep [play],
     * where the surrounding list *is* the thing the user asked for.
     */
    val playRadio: (Song, QueueSource) -> Unit = { song, source ->
        playRequestGeneration++
        activeRadioSeed = null
        scope.launch {
            if (refusedByHost()) return@launch
            val c = controller ?: return@launch
            val currentTimeline = player.queue.takeIf { it.size == c.mediaItemCount }
                ?: (0 until c.mediaItemCount).map { c.getMediaItemAt(it).toSong() }
            val currentIndex = c.currentMediaItemIndex
            val oneOffQueue = QueueCoordinator.buildOneOffQueue(
                currentTimeline = currentTimeline,
                currentIndex = currentIndex,
                tappedSong = song,
                source = source,
            )
            c.playSongs(oneOffQueue, 0)
            // Start radio in the mini-player; the user opens the full view by tapping it.
        }
    }

    /**
     * Starts the explicit station offered by every song overflow menu.
     *
     * The related tracks come from YouTube Music's own RDAMVM watch queue.
     * Loading happens before the player is touched so a failed request cannot
     * destroy the queue already playing. Once ready, the whole old queue is
     * replaced in one Media3 operation.
     */
    val startRadio: (Song) -> Unit = { song ->
        val originalController = controller
        if (originalController != null && !refusedByHost()) {
            val request = ++playRequestGeneration
            // Ignore AutoPlay's tail: it may legitimately grow while the
            // request is in flight and does not mean the listener chose a
            // different queue. A new album/song queue does.
            val originalManualQueue = (0 until originalController.mediaItemCount)
                .map { originalController.getMediaItemAt(it) }
                .filterNot { it.fromAutoplay }
                .map { it.mediaId }
            scope.launch {
                val seed = song.copy(
                    radioName = song.title,
                    playbackSource = song.title,
                    playbackSourceType = PlaybackSourceType.SHARED_LINK,
                    playbackSourceId = song.videoId,
                )
                val related = loadAutoplayTracks(
                    existing = listOf(seed),
                    seedSong = seed,
                    limit = INITIAL_RADIO_TRACKS,
                ).getOrElse {
                    if (request == playRequestGeneration) {
                        Toast.makeText(context, R.string.couldnt_load_tracks, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                if (related.isEmpty()) {
                    if (request == playRequestGeneration) {
                        Toast.makeText(context, R.string.couldnt_load_tracks, Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val activeController = controller
                val activeManualQueue = (0 until activeController.mediaItemCount)
                    .map { activeController.getMediaItemAt(it) }
                    .filterNot { it.fromAutoplay }
                    .map { it.mediaId }
                if (request != playRequestGeneration || activeManualQueue != originalManualQueue) {
                    return@launch
                }
                // Cancel any armed crossfade/AutoPlay work and erase the old
                // cold-start snapshot before the visible queue is replaced.
                activeController.beginRadioQueue()
                val currentIndex = activeController.currentMediaItemIndex
                val currentItem = activeController.currentMediaItem
                if (currentIndex >= 0 && currentItem?.mediaId == song.videoId) {
                    // Keep the current MediaItem itself untouched. Replacing it,
                    // even with the same song, reparses the source at position
                    // zero and audibly stops/restarts the track.
                    if (currentIndex + 1 < activeController.mediaItemCount) {
                        activeController.removeMediaItems(currentIndex + 1, activeController.mediaItemCount)
                    }
                    if (currentIndex > 0) activeController.removeMediaItems(0, currentIndex)
                    activeController.addMediaItems(1, related.map { it.toMediaItem() })
                    activeRadioSeed = song.videoId to song.title
                } else {
                    activeRadioSeed = null
                    activeController.playSongs(listOf(seed) + related, 0)
                }
                // Make this station â€” never the queue from before it â€” what a
                // fresh process restores, even if it is killed immediately.
                activeController.commitRadioQueue()
                Toast.makeText(
                    context,
                    context.getString(R.string.radio_started, song.title),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
    val addToQueue: (Song) -> Unit = { song ->
        scope.launch {
            if (refusedByHost()) return@launch
            // The end of what the user queued, not the end of the queue: a song
            // asked for by name outranks whatever AutoPlay lined up behind it.
            controller?.let {
                if (ListenTogether.state.value.inParty) {
                    val upcoming = (it.mediaItemCount - (it.currentMediaItemIndex + 1)).coerceAtLeast(0)
                    if (upcoming >= 25) {
                        showQueueNotice(context.getString(R.string.party_queue_full, 25))
                        return@launch
                    }
                }
                val current = it.currentMediaItem?.toSong()
                val timeline = player.queue.takeIf { q -> q.size == it.mediaItemCount }
                    ?: (0 until it.mediaItemCount).map { idx -> it.getMediaItemAt(idx).toSong() }
                val at = QueueCoordinator.findUserQueueInsertionIndex(
                    timeline = timeline,
                    currentIndex = it.currentMediaItemIndex,
                    isNext = false,
                )
                val queued = song.copy(
                    radioName = current?.radioName,
                    playbackSource = current?.playbackSource ?: queueLabel,
                    playbackSourceType = current?.playbackSourceType ?: PlaybackSourceType.QUEUE,
                    playbackSourceId = current?.playbackSourceId,
                ).asQueueEntry(QueueTier.USER_QUEUE)
                it.addMediaItem(at, queued.toMediaItem())
                showQueueNotice(context.getString(R.string.song_added_to_queue))
            }
        }
    }
    val playNext: (Song) -> Unit = { song ->
        scope.launch {
            if (refusedByHost()) return@launch
            controller?.let {
                if (ListenTogether.state.value.inParty) {
                    val upcoming = (it.mediaItemCount - (it.currentMediaItemIndex + 1)).coerceAtLeast(0)
                    if (upcoming >= 25) {
                        showQueueNotice(context.getString(R.string.party_queue_full, 25))
                        return@launch
                    }
                }
                val current = it.currentMediaItem?.toSong()
                val timeline = player.queue.takeIf { q -> q.size == it.mediaItemCount }
                    ?: (0 until it.mediaItemCount).map { idx -> it.getMediaItemAt(idx).toSong() }
                val at = QueueCoordinator.findUserQueueInsertionIndex(
                    timeline = timeline,
                    currentIndex = it.currentMediaItemIndex,
                    isNext = true,
                )
                val queued = song.copy(
                    radioName = current?.radioName,
                    playbackSource = current?.playbackSource ?: queueLabel,
                    playbackSourceType = current?.playbackSourceType ?: PlaybackSourceType.QUEUE,
                    playbackSourceId = current?.playbackSourceId,
                ).asQueueEntry(QueueTier.USER_QUEUE)
                it.addMediaItem(at, queued.toMediaItem())
                showQueueNotice(context.getString(R.string.song_will_play_next))
            }
        }
    }
    val onSongSwipe: (Song) -> Unit = { song ->
        if (AppSettings.swipeToPlayNext.value) playNext(song) else addToQueue(song)
    }
    // A swipe on a search row (the live ones while typing too) queues the song with "Added to queue · Undo", which takes it out again.
    val searchUndo = com.cosmotune.ui.orbit.LocalOrbitUndo.current
    val onSearchSwipe: (Song) -> Unit = { song ->
        val next = AppSettings.swipeToPlayNext.value
        onSongSwipe(song)
        searchUndo?.show(context.getString(if (next) R.string.song_will_play_next else R.string.song_added_to_queue)) {
            controller?.let { c ->
                // Played next it went in just after the playing song; queued, at the end.
                val after = if (next) ((c.currentMediaItemIndex + 1) until c.mediaItemCount) else ((c.mediaItemCount - 1) downTo (c.currentMediaItemIndex + 1))
                after.firstOrNull { c.getMediaItemAt(it).mediaId == song.videoId }?.let(c::removeMediaItem)
            }
        }
    }

    /**
     * Opens an artist or release page given its browse id â€” or, failing that,
     * its name.
     *
     * Replay's charts are the reason this exists. An artist there is counted by
     * *name*, because a name is the only thing every track carries: a browse id
     * rides along only when the row that queued the track happened to have one,
     * which for a home-feed card or an AutoPlay suggestion it does not. So half
     * the rows on a chart would have nothing to open, and a row that does
     * nothing when tapped is worse than a row that isn't tappable â€” it reads as
     * the app having failed rather than as the app not offering.
     *
     * Searching for the name is what the user would do next anyway, and it is
     * what the app already does to find a video's catalogue release (see
     * [YtMusicRepository.resolveAudio]). A search that finds nothing says so,
     * which is at least an answer.
     */
    fun openByName(
        browseId: String?,
        name: String,
        subtitle: String?,
        type: BrowseType,
        artwork: String? = null,
    ) {
        if (browseId != null) {
            val credit = subtitle ?: context.getString(
                if (type == BrowseType.ARTIST) R.string.artist else R.string.album,
            )
            viewModel.openDetail(browseId, name, credit, artwork, type)
            return
        }
        scope.launch {
            val filter = if (type == BrowseType.ARTIST) {
                SearchFilter.ARTISTS
            } else {
                SearchFilter.ALBUMS
            }
            val query = listOfNotNull(name, subtitle).joinToString(" ")
            val hit = YtMusicRepository.search(query, filter).getOrNull()
                ?.filterIsInstance<SearchResult.Browse>()
                ?.firstOrNull()
                ?.item
            if (hit == null) {
                Toast.makeText(
                    context,
                    context.getString(R.string.couldnt_find, name),
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                viewModel.openDetail(
                    hit.browseId,
                    hit.title,
                    hit.subtitle,
                    hit.thumbnailUrl ?: artwork,
                    hit.type,
                )
            }
        }
    }

    /**
     * A whole album, playlist or library list onto the queue in one go.
     *
     * [next] picks which of the two positions the single-track menu already
     * offers it lands in â€” straight after the current track, or behind
     * everything else the user queued but still ahead of AutoPlay (see
     * [addToQueue]). The list keeps its own running order either way: this
     * *adds* a release, it doesn't start one, so [QueueShuffle] has no say here.
     *
     * There is usually nothing on screen to show for it â€” the queue panel is
     * shut, the current track carries on â€” so the count is said out loud, the
     * same way a batch download is.
     */
    val queueSongs: (List<Song>, Boolean) -> Unit = { songs, next ->
        if (songs.isNotEmpty()) {
            scope.launch {
                if (refusedByHost()) return@launch
                val c = controller
                if (c == null || c.mediaItemCount == 0) {
                    // Nothing to queue behind. "Add to queue" on a silent
                    // player can only mean start here â€” and adding without
                    // preparing would leave the list sitting in a player that
                    // never gets round to it.
                    play(songs, 0)
                } else {
                    val toAdd = if (ListenTogether.state.value.inParty) {
                        val upcoming = (c.mediaItemCount - (c.currentMediaItemIndex + 1)).coerceAtLeast(0)
                        val slotsLeft = (25 - upcoming).coerceAtLeast(0)
                        if (slotsLeft <= 0) {
                            showQueueNotice(context.getString(R.string.party_queue_full, 25))
                            return@launch
                        }
                        songs.take(slotsLeft)
                    } else {
                        songs
                    }
                    val timeline = player.queue.takeIf { q -> q.size == c.mediaItemCount }
                        ?: (0 until c.mediaItemCount).map { idx -> c.getMediaItemAt(idx).toSong() }
                    val at = QueueCoordinator.findUserQueueInsertionIndex(
                        timeline = timeline,
                        currentIndex = c.currentMediaItemIndex,
                        isNext = next,
                    )
                    val current = c.currentMediaItem?.toSong()
                    c.addMediaItems(
                        at,
                        toAdd.map {
                            it.copy(
                                radioName = current?.radioName,
                                playbackSource = current?.playbackSource ?: queueLabel,
                                playbackSourceType = current?.playbackSourceType
                                    ?: PlaybackSourceType.QUEUE,
                                playbackSourceId = current?.playbackSourceId,
                            ).asQueueEntry(QueueTier.USER_QUEUE).toMediaItem()
                        },
                    )
                    val message = context.resources.getQuantityString(
                        if (next) R.plurals.songs_will_play_next else R.plurals.songs_added_to_queue,
                        toAdd.size,
                        toAdd.size,
                    )
                    showQueueNotice(message)
                }
            }
        }
    }
    val addSongsToQueue: (List<Song>) -> Unit = { songs -> queueSongs(songs, false) }
    val playSongsNext: (List<Song>) -> Unit = { songs -> queueSongs(songs, true) }

    // ---- Links from outside the app ----

    /**
     * A YouTube Music link tapped elsewhere on the device, a link shared into
     * Cosmotune, or "play something" said to the assistant â€” see [MusicLink].
     *
     * Keyed on the controller as well as the request, because a link is as
     * often as not what cold-starts the app: the session it has to play into is
     * still connecting the first time this runs, and returning empty-handed
     * without spending the request is what lets the second run serve it.
     */
    val linkRequest by MusicLink.pending.collectAsStateWithLifecycle()
    LaunchedEffect(linkRequest, controller) {
        if (commonSettings != null) return@LaunchedEffect
        val request = linkRequest ?: return@LaunchedEffect
        if (request is LinkRequest.ImportPlaylist) {
            dismissPlayer()
            sharedPlaylistLink = request.link
            MusicLink.handled()
            return@LaunchedEffect
        }
        if (request is LinkRequest.SignInComputer) {
            computerSignIn = request.link
            MusicLink.handled()
            return@LaunchedEffect
        }
        // Nothing here can be served without somewhere to play it â€” even the
        // branches that only push a page are a beat away from a tap on one of
        // its rows, and half-serving a request would spend it.
        val session = controller ?: return@LaunchedEffect
        when (request) {
            is LinkRequest.Track -> {
                val song = YtMusicRepository.trackLinks(request.videoId).getOrNull()
                if (song == null) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.couldnt_open_link),
                        Toast.LENGTH_SHORT,
                    ).show()
                } else {
                    // A link is one song named on purpose, which is exactly the
                    // case [playRadio] exists for: play it and let AutoPlay
                    // carry on, rather than queueing something around it.
                    val source = QueueSource(sharedLinkLabel, PlaybackSourceType.SHARED_LINK, song.videoId)
                    if (request.positionMs <= 0) playRadio(song, source)
                    else if (!refusedByHost()) {
                        playRequestGeneration++
                        activeRadioSeed = null
                        val queue = QueueCoordinator.buildOneOffQueue(currentTimeline = player.queue,
                            currentIndex = session.currentMediaItemIndex, tappedSong = song, source = source)
                        session.playSongs(queue, 0, request.positionMs)
                    }
                }
            }
            is LinkRequest.Page -> {
                dismissPlayer()
                // Titled by the page itself once it lands â€” a link carries a
                // browse id and nothing else. See MainViewModel.openDetail.
                viewModel.openDetail(request.browseId, title = "")
            }
            is LinkRequest.Search -> {
                val songs = if (!request.play) null else {
                    YtMusicRepository.search(request.query, SearchFilter.SONGS).getOrNull()
                        ?.filterIsInstance<SearchResult.Track>()
                }
                val top = songs?.firstOrNull()?.song
                if (top != null) {
                    playRadio(top, QueueSource(searchLabel, PlaybackSourceType.SEARCH))
                } else {
                    // Either the link was a search to look at, or "play X"
                    // found nothing to start â€” and the results are a better
                    // answer to a spoken request than silence is.
                    dismissPlayer()
                    selectedTab = TAB_SEARCH
                    viewModel.searchFor(request.query)
                }
            }
            // "Play music", nothing named. The playback service restores its
            // bounded queue before the controller connects, so this resumes
            // both a live session and one recovered after process death.
            LinkRequest.Resume -> if (session.mediaItemCount > 0) session.play()
            // A song file opened from a file manager plays on its own, read from where it is.
            is LinkRequest.AudioFile -> {
                val song = withContext(Dispatchers.IO) { LocalMediaRepository.songForOpenedFile(context, request.uri) }
                if (song == null) {
                    Toast.makeText(context, context.getString(R.string.couldnt_open_link), Toast.LENGTH_SHORT).show()
                } else {
                    play(listOf(song), 0)
                }
            }
            is LinkRequest.ImportPlaylist, is LinkRequest.SignInComputer -> Unit
        }
        MusicLink.handled()
    }

    // ---- Album / playlist menu ----

    /**
     * Holding an album or playlist card, wherever one is drawn.
     *
     * Artists are left out. An artist page is a selection of their work rather
     * than a running order, and "add Radiohead to the queue" has no answer that
     * isn't a guess â€” so holding an artist card does nothing, as it did before.
     */
    val onBrowseLongPress: (ShelfItem) -> Unit = { item ->
        val id = item.browseId
        val type = id?.let { viewModel.browseTypeOf(it) }
        if (id != null && type != BrowseType.ARTIST) {
            openBrowseMenu(
                BrowseTarget(
                    browseId = id,
                    title = item.title,
                    subtitle = item.subtitle,
                    thumbnailUrl = item.thumbnailUrl,
                    type = type ?: BrowseType.OTHER,
                    downloadId = downloadIdFor(id),
                ),
            )
        }
    }

    /**
     * The track a song card stands for, or null if the card is a collection.
     *
     * The card's own subtitle is billed as "Song â€¢ Chelsea Wolfe"; only the
     * credit belongs in the field the player, mini player and everything
     * downstream read.
     */
    val shelfSong: (ShelfItem) -> Song? = { item ->
        item.song ?: item.videoId?.let { videoId ->
            Song(
                videoId = videoId,
                title = item.title,
                artist = InnertubeParser.artistFromSubtitle(item.subtitle),
                thumbnailUrl = item.thumbnailUrl,
            )
        }
    }

    /**
     * Holding a card on a feed whose shelves mix tracks with collections â€”
     * Quick picks and Recently played are songs, Listen again is either.
     *
     * [onBrowseLongPress] alone answered only half of them: a track card
     * carries a videoId and no browse id, so holding one fell through its
     * null check and nothing opened. Dispatched on the same test as the tap
     * below, so a card that plays a song offers the track menu and a card that
     * opens a page offers the album / playlist one.
     */
    val onShelfLongPress: (ShelfItem) -> Unit = { item ->
        val song = shelfSong(item)
        if (song != null) openSongMenu(song) else onBrowseLongPress(item)
    }

    /**
     * Hands [action] the target's whole track list.
     *
     * A card has no tracks behind it â€” its page was never opened â€” so the
     * listing is fetched first, all of it, and the menu that asked has already
     * closed by the time it lands. A release page's overflow passes the rows it
     * is already showing and this is immediate.
     *
     * Album rows arrive with no album name of their own, the same way they do on
     * the page (see `withAlbum` below), so the title is stamped on here too â€”
     * otherwise a track queued from an album card reaches the player and the
     * download folder with nothing to file it under.
     */
    val withBrowseSongs: (BrowseTarget, (List<Song>) -> Unit) -> Unit = { target, action ->
        val stamp: (List<Song>) -> Unit = { songs ->
            action(
                songs.map { song ->
                    song.copy(
                        albumName = if (target.type == BrowseType.ALBUM) {
                            song.albumName ?: target.title
                        } else {
                            song.albumName
                        },
                        playbackSource = target.title,
                        playbackSourceType = PlaybackSourceType.BROWSE,
                        playbackSourceId = target.browseId,
                    )
                },
            )
        }
        when {
            target.songs.isNotEmpty() -> stamp(target.songs)
            target.browseId == null ->
                Toast.makeText(context, context.getString(R.string.no_tracks_here), Toast.LENGTH_SHORT).show()
            else -> viewModel.collectSongs(target.browseId, target.thumbnailUrl) { result ->
                result.fold(
                    onSuccess = stamp,
                    onFailure = {
                        val message = it.message ?: context.getString(R.string.couldnt_load_tracks)
                        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    },
                )
            }
        }
    }

    // ---- Downloads ----
    // Two permissions, and never both on one device: writing to the shared
    // Music folder needs storage access below API 29 and none at all from
    // 29 on, where MediaStore grants an app its own rows; notifications are
    // only asked for from API 33. So the branches below are mutually exclusive
    // by SDK level, and nothing here can stack two dialogs on each other.
    var downloadPending by remember { mutableStateOf<List<Song>>(emptyList()) }
    /**
     * What the pending batch was asked for as, held alongside it for the same
     * reason: the storage-permission dialog is a round trip through another
     * process, and the release has to survive it or a whole album granted
     * permission arrives as forty loose tracks.
     */
    var downloadPendingFrom by remember { mutableStateOf<DownloadTarget?>(null) }
    var downloadPendingQuality by remember { mutableStateOf<com.cosmotune.music.data.downloads.ProviderDownloadChoice?>(null) }
    val notifyPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Refusing costs the progress notification, not the download. */ }
    val storagePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val songs = downloadPending
        val from = downloadPendingFrom
        val selectedQuality = downloadPendingQuality
        downloadPending = emptyList()
        downloadPendingFrom = null
        downloadPendingQuality = null
        when {
            songs.isEmpty() -> Unit
            granted -> {
                songs.forEach { Downloads.enqueue(context, it, from?.title, providerQualityId = selectedQuality?.qualityId) }
                if (from != null) Downloads.markRequested(from.id, songs.map { it.videoId })
            }
            // The one case where refusing is fatal: below API 29 there is no
            // other way to reach the Music folder.
            else -> Toast
                .makeText(context, context.getString(R.string.storage_required_save), Toast.LENGTH_SHORT)
                .show()
        }
    }
    val mediaPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.reloadLocalDetail("local:all")
            viewModel.reloadLocalDetail("local:downloads")
            viewModel.loadLibrarySongs()
        } else {
            Toast.makeText(context, context.getString(R.string.storage_required_read), Toast.LENGTH_SHORT).show()
        }
    }
    val mediaPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    // The Search tab's Library source reads the Local Music folder, so it asks
    // for the same permission opening that folder does.
    val onSearchSourceChange: (SearchSource) -> Unit = { source ->
        if (source == SearchSource.LIBRARY && !LocalMediaRepository.hasStoragePermission(context)) {
            mediaPermissionLauncher.launch(mediaPermission)
        }
        viewModel.setSearchSource(source)
    }
    // Shared by the Library tab itself and by a shelf's "Show all" page, so a
    // card opens the same way from either.
    val onLibraryItemClick: (ShelfItem) -> Unit = { item ->
        item.browseId?.let { id ->
            if (id == SPOTIFY_BROWSE_ID) {
                showSpotify = true
                return@let
            }
            if ((id == "local:all" || id == "local:downloads") && !LocalMediaRepository.hasStoragePermission(context)) {
                mediaPermissionLauncher.launch(mediaPermission)
            }
            // Left set rather than cleared: a card opened from a shelf's
            // "Show all" page stacks a detail page over it exactly as one
            // opened from the Library tab stacks over that, so back from the
            // release lands on the grid rather than skipping past it. Every
            // place that reads `libraryShowAll` alongside `detail` favours
            // `detail` while both are set â€” see the AnimatedContent below.
            viewModel.openDetail(
                browseId = id,
                title = item.title,
                subtitle = item.subtitle,
                thumbnailUrl = item.thumbnailUrl,
            )
        }
    }
    // Takes a list so a single tap on an album/playlist header can queue the
    // whole thing â€” the permission dance only needs to happen once for the
    // batch, not once per track.
    //
    // [from] is what the list *is*, when it is a release rather than a
    // selection: an album or a playlist. It is recorded whole, so the Downloads
    // page can offer the thing that was tapped back rather than the forty rows
    // it decomposed into â€” see [Downloads.rememberCollection]. Null for a single
    // track, which is not a release however many of them are asked for one at a
    // time.
    val startDownloadRequest: (List<Song>, DownloadTarget?, com.cosmotune.music.data.downloads.ProviderDownloadChoice?) -> Unit = { requested, from, selectedQuality ->
        val saved = Downloads.saved.value
        // Already on disk, and already queued or running: neither needs asking
        // again. What's left is what a tap on "Download" actually means.
        //
        // The release's cover is stamped onto any row that hasn't got one, as a
        // last check before the tap becomes a file.
        //
        // An album page bills its artwork once, in the header â€” its track rows
        // carry no thumbnail at all, see [InnertubeParser.parseResponsiveListItem]
        // â€” and a row that reaches [MediaTagger.artworkFor] with a null url is a
        // track saved with no cover in the file and none in [SavedSongMetadata]
        // either, so nothing downstream can draw one afterwards.
        // `MainViewModel.withArtwork` normally fills those in as a page loads and
        // covers the usual route here; this is the backstop for a list that
        // reached this function some other way, and it is worth having precisely
        // because the failure is silent and permanent â€” the file is written
        // without a cover, and re-downloading adopts the untagged copy rather
        // than replacing it.
        val songs = requested
            .filter { selectedQuality != null || it.videoId !in saved }
            .map { song ->
                val cover = from?.thumbnailUrl
                if (song.thumbnailUrl.isNullOrBlank() && !cover.isNullOrBlank()) {
                    song.copy(thumbnailUrl = cover)
                } else {
                    song
                }
            }
        // Asked here as well as inside [Downloads.enqueue] â€” not instead of it.
        // Enqueue is the invariant and has to refuse whoever calls it, including
        // the storage-permission continuation below, which resumes long enough
        // after this check for the connection to have changed under it. This is
        // the one place that knows the tap was for forty tracks and can say so
        // once, rather than leaving forty identical failed rows to be read.
        val blocked = songs.isNotEmpty() && !AppSettings.downloadsAllowedNow
        if (songs.isNotEmpty() && !blocked) {
            val needsStorage = AppSettings.exportDownloads.value && DownloadStore.needsLegacyPermission() &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ) != PackageManager.PERMISSION_GRANTED

            // Asked for here rather than at launch because here is where it means
            // something: a download is the first thing this app does that the user
            // is expected to walk away from.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }

            if (needsStorage) {
                downloadPending = songs
                downloadPendingFrom = from
                downloadPendingQuality = selectedQuality
                storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                songs.forEach { Downloads.enqueue(context, it, from?.title, providerQualityId = selectedQuality?.qualityId) }
                if (from != null) Downloads.markRequested(from.id, songs.map { it.videoId })
            }
        }
        // Recorded for everything that was asked for, not just what still has to
        // be fetched: a release whose tracks are already on the device is still
        // that release, and the point of the record is to group them. Skipped
        // only when the whole batch was refused, since then there will be
        // nothing on disk for it to group.
        if (from != null && !blocked) {
            Downloads.rememberCollection(from, requested)
            // A collection cover is not part of any audio file. Cache the
            // header image separately so its Downloads card still has artwork
            // with no connection, then atomically replace the remote URL in
            // the persisted collection record.
            if (!from.thumbnailUrl.isNullOrBlank()) {
                scope.launch(Dispatchers.IO) {
                    MediaTagger.cacheArtwork(context.applicationContext, from.thumbnailUrl)
                        ?.let { Downloads.rememberCollectionArtwork(from.id, it) }
                }
            }
        }
        when {
            // The row's own icon reports a queued download, so a single tap
            // normally needs no toast â€” but a refused one leaves the row exactly
            // as it was, and a button that visibly does nothing is worse than a
            // long message. So this one is said whatever the count.
            blocked -> Toast.makeText(
                context,
                context.getString(R.string.wifi_only_download_refusal),
                Toast.LENGTH_LONG,
            ).show()
            requested.size > 1 -> {
                val message = if (songs.isEmpty()) {
                    context.getString(R.string.already_downloaded)
                } else {
                    context.resources.getQuantityString(
                        R.plurals.downloading_song_count,
                        songs.size,
                        songs.size,
                    )
                }
                Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            }
        }
    }
    /**
     * One track on its own, which is never a release.
     *
     * A track reached through AutoPlay or a radio queue often has no duration
     * string at all â€” YouTube's watch-queue rows don't always send
     * `lengthText` â€” while the player itself knows exactly how long the same
     * track runs once it has loaded. Backfilled from there when it's the song
     * on screen, so downloading it isn't handed a duration of zero and
     * silently skipped for lyrics â€” see [LyricsTag.forTrack].
     */
    val startDownload: (List<Song>, DownloadTarget?) -> Unit = { songs, from -> startDownloadRequest(songs, from, null) }
    val pickDownloadQuality = com.cosmotune.ui.providers.rememberProviderDownloadQualityPicker { song, choice ->
        startDownloadRequest(listOf(song), null, choice)
    }
    val downloadSong: (Song) -> Unit = { song ->
        val withDuration = if (song.durationMillis() <= 0L &&
            player.song?.videoId == song.videoId && player.durationMs > 0L
        ) {
            song.copy(durationText = formatDurationText(player.durationMs))
        } else {
            song
        }
        if (!pickDownloadQuality(withDuration)) startDownload(listOf(withDuration), null)
    }

    // Content padding leaves room for the frosted bar above and the tab bar
    // (plus mini player) below, so nothing is ever trapped under the glass.
    //
    // The top is measured off the bar rather than guessed at: the bar is pinned
    // under the status bar inset, and that inset varies by device and by window,
    // so a fixed number only ever lines up on the one device it was picked on.
    // See [topBarContentPadding].
    val listPadding = PaddingValues(
        top = topBarContentPadding(),
        bottom = when {
            commonSettings != null -> 32.dp
            // From 600 dp the tabs are in the rail: only the mini player stands under the page.
            com.cosmotune.ui.shell.CosmoNav.usesRail(windowWidth) -> if (player.song != null) 112.dp else 32.dp
            player.song != null -> 210.dp
            else -> 140.dp
        },
    )
    // A root tab's page (Home, Explore, Releases, Library) starts on the bar's own line: its quiet first line and the bar's buttons
    // share it, so there is no empty band over the heading.
    val rootPadding = PaddingValues(top = topBarContentPadding() - 62.dp, bottom = listPadding.calculateBottomPadding())

    // What colour the page currently under the bars is. The fades either end
    // of the screen are flat colour wherever their blur has least to say, so
    // handing them the theme's background puts a black band on a page that is
    // washed in an artwork's colour instead. Off a detail page this resolves
    // to the theme's background anyway, which is exactly right there.
    //
    // An artist page is coloured from Apple's art when it has some, so this has
    // to read the same source the page does or the bars stay the YouTube photo's
    // colour while the page beneath them has moved on.
    val appleArtVersion by AppleArtistArtRepository.updates.collectAsStateWithLifecycle()
    val detailApple = remember(detail?.browseId, detail?.title, detail?.type, appleArtVersion) {
        detail?.takeIf { it.type == BrowseType.ARTIST }
            ?.let { AppleArtistArtRepository.cached(it.title, it.browseId) }
    }
    val detailPalette = rememberArtworkPalette(
        imageUrl = detailApple?.heroUrl ?: detail?.thumbnailUrl,
        keyColors = detailApple?.keyColors(),
    )

    // One set of numbers for the cards, the page, the stories and the shared
    // picture, so they cannot disagree. Read while any of them is on screen â€”
    // which includes the Library tab, since the cards live at the top of it.
    // See [rememberReplayState].
    val replayOpen = showReplay || replayStory != null || showReplayShare ||
        (selectedTab == TAB_LIBRARY && detail == null && !showSettings)
    val (replay, setReplayPeriod) = rememberReplayState(replayOpen)
    val replayCards = remember(replay.summary) {
        replay.summary?.takeUnless { it.isEmpty || it.totalMs < 60_000L }?.cards(context).orEmpty()
    }

    // ---- The track in the player ----
    // Whatever started this track knew its title and its artwork, but rarely
    // which album or artist page it belongs to. Fill that in while the player
    // is actually up â€” when the sheet is raised, so playing an album from the
    // mini player still costs nothing.
    val playerShowing = showNowPlaying
    var links by remember { mutableStateOf<Song?>(null) }
    LaunchedEffect(player.song?.videoId, playerShowing) {
        links = null
        linksLoading = false
        if (!playerShowing) return@LaunchedEffect
        val current = player.song ?: return@LaunchedEffect
        if (current.albumId != null && current.artistId != null) return@LaunchedEffect
        linksLoading = true
        links = YtMusicRepository.trackLinks(current.videoId).getOrNull()
        linksLoading = false
    }
    val playerSong = player.song?.let { current ->
        val extra = links?.takeIf { it.videoId == current.videoId } ?: return@let current
        current.copy(
            artistId = current.artistId ?: extra.artistId,
            albumId = current.albumId ?: extra.albumId,
            albumName = current.albumName ?: extra.albumName,
        )
    }
    // The three-dot menu snapshots the track into songActions when it's opened,
    // so a menu opened before the lookup above resolves would otherwise be
    // stuck without album/artist rows even after the ids come in. Keep it in
    // sync while it's showing this track.
    LaunchedEffect(playerSong) {
        if (playerSong != null && songActions?.videoId == playerSong.videoId) {
            songActions = playerSong
        }
    }

    // The player's whole parameter list, kept apart from the sheet that
    // mounts it so the sheet's own setup reads on its own.
    val nowPlaying: @Composable (Song) -> Unit = { song ->
        val effectiveSong = optimisticVersionSong?.takeIf {
            it.videoId == convertedAudioId || it.videoId == convertedVideoId || it.videoId == keepVideoId ||
            it.videoId == YtMusicRepository.cachedAudioVersion(song.videoId)?.videoId ||
            it.videoId == YtMusicRepository.cachedVideoVersion(song.videoId)?.videoId
        } ?: song
        val displayedSong = activeRadioSeed
            ?.takeIf { (videoId, _) -> effectiveSong.radioName == null && videoId == effectiveSong.videoId }
            ?.let { (videoId, name) ->
                effectiveSong.copy(
                    radioName = name,
                    playbackSource = name,
                    playbackSourceType = PlaybackSourceType.SHARED_LINK,
                    playbackSourceId = videoId,
                )
            }
            ?: effectiveSong
        val playedBy = partyState
            .takeIf {
                it.inParty && it.playback.track?.videoId == displayedSong.videoId
            }
            ?.playback
            ?.let { playback ->
                playback.startedByName?.takeIf(String::isNotBlank)
                    ?: partyState.members.firstOrNull {
                        it.memberId == playback.startedBy
                    }?.displayName?.takeIf(String::isNotBlank)
            }
        // Up next marks the liked and downloaded songs.
        val savedDownloads by com.cosmotune.music.download.Downloads.saved.collectAsStateWithLifecycle()
        val queueMarks = remember(likeStatuses, libraryState, savedDownloads) {
            com.cosmotune.ui.orbit.QueueMarks(
                liked = likeStatuses.filterValues { it == LikeStatus.LIKE }.keys + (libraryState as? UiState.Success)?.data?.likedSongs.orEmpty().map { it.videoId },
                downloaded = savedDownloads.keys,
            )
        }
        androidx.compose.runtime.CompositionLocalProvider(
            com.cosmotune.ui.orbit.LocalQueueMarks provides queueMarks,
            com.cosmotune.ui.kit.LocalModeGlances provides modeGlances,
            com.cosmotune.ui.providers.LocalSaveCataloguePlaylist provides { title, songs ->
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    com.cosmotune.music.data.spotify.LocalPlaylistStore.savePlaylist(title, songs)
                    Unit
                }
            },
        ) {
        NowPlayingSwitch(
            song = displayedSong,
            playedBy = playedBy,
            accountName = account?.name,
            windowWidth = windowWidth,
            windowHeight = windowHeight,
            isPlaying = player.isPlaying,
            isLoading = playPauseBusy,
            position = player.position,
            durationMs = player.durationMs,
            audioVersionSwitching = switchingAudioVersion,
            qualityUpgraded = player.isQualityUpgraded,
            onPlayPause = {
                togglePlayPause()
            },
            onNext = { controller?.seekToNextMediaItem() },
            onPrevious = { controller?.seekToPrevious() },
            onBlockedControl = showHostOnlyNotice,
            onSeekFraction = { fraction ->
                controller?.let { player ->
                    // Read at the moment of the seek, not from the
                    // polled snapshot the screen draws with: a track
                    // change updates the current item before it updates
                    // the duration, so a fraction dropped seconds after
                    // a transition would otherwise be scaled by the
                    // previous song's length.
                    val duration = player.duration
                    if (duration > 0) {
                        player.seekTo(
                            (fraction * duration).toLong()
                                .coerceIn(0L, (duration - SEEK_END_GUARD_MS).coerceAtLeast(0L)),
                        )
                    }
                }
            },
            onSeek = { target ->
                controller?.let { player ->
                    // Clamped here rather than at each caller because
                    // not every caller can clamp. The scrubber's target
                    // is a fraction of the duration and cannot overrun,
                    // but a tapped lyric line seeks to a timestamp from
                    // whichever transcription matched on title, artist
                    // and duration â€” and a match against a slightly
                    // longer master puts every line late, so a tap near
                    // the end asks for a position past the end of this
                    // stream. Media3 answers that by clamping to the
                    // final millisecond, which ends the track and starts
                    // the next one: tapping the last line of a song
                    // skipped it.
                    val duration = player.duration
                    player.seekTo(
                        if (duration > 0) {
                            target.coerceIn(0L, (duration - SEEK_END_GUARD_MS).coerceAtLeast(0L))
                        } else {
                            target.coerceAtLeast(0L)
                        },
                    )
                }
            },
            queue = player.queue,
            queueIndex = player.queueIndex,
            hasPrevious = player.hasPrevious,
            hasNext = player.hasNext,
            repeatMode = player.repeatMode,
            shuffleEnabled = shuffleEnabled,
            autoplayEnabled = autoplayEnabled,
            signedIn = signedIn,
            likeStatus = likeStatuses[song.videoId] ?: LikeStatus.INDIFFERENT,
            onToggleLike = { com.cosmotune.providers.ProviderHub.remember(song); viewModel.toggleLike(song.videoId, song) },
            // The service owns both the queue and the Shuffle state. Keeping
            // the toggle on that side prevents the UI from changing the icon
            // before its asynchronous reorder command has actually landed.
            onToggleShuffle = { controller?.toggleShuffle() },
            onCycleRepeat = {
                controller?.let {
                    val next = when (it.repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                    // Persist the new repeat mode so it survives app restarts.
                    AppSettings.setRepeatMode(next)
                    // Nothing else to do here: PlaybackService watches the
                    // repeat mode itself and takes AutoPlay's tracks out of
                    // the queue for the duration of repeat-all â€” and, unlike
                    // this screen, is still around to put them back when the
                    // loop ends.
                    it.repeatMode = next
                }
            },
            onToggleAutoplay = {
                // PlaybackService owns the setting and queue extension so
                // this path and the notification use exactly one loader.
                controller?.toggleAutoplay()
            },
            onJumpTo = { index ->
                controller?.let { c ->
                    QueueCoordinator.jumpToQueueItem(c, index, player.queue)
                }
            },
            onRemoveFromQueue = { controller?.removeMediaItem(it) },
            // Up next's "Removed · Undo": the song goes back where it stood.
            onRestoreToQueue = { song, at -> controller?.let { c -> c.addMediaItem(at.coerceIn(0, c.mediaItemCount), song.toMediaItem()) } },
            onMoveInQueue = { from, to -> controller?.moveMediaItem(from, to) },
            onQueueDragActiveChange = { active -> controller?.setQueueDragActive(active) },
            // The enriched copy, not player.song â€” otherwise the menu
            // hides the album and artist rows even once their browse
            // ids have been resolved.
            onOpenMenu = {
                menuFromPlayer = true
                songMenuOrigin = null
                songActions = song
            },
            onOpenAlbum = { id ->
                dismissPlayer()
                // The page opens over whatever was under the player; Replay or a
                // settings page left open there would cover it.
                showReplay = false
                settingsSubScreen = null
                viewModel.openDetail(
                    id,
                    song.albumName ?: song.title,
                    song.artist,
                    song.thumbnailUrl,
                    BrowseType.ALBUM,
                )
            },
            // A credit with a channel id opens that channel straight away.
            // YouTube does not give one to every credited artist - on a two-artist
            // track it linked only the first, and neither the byline nor the
            // album header had the second - so the rest go by name, through a
            // lookup that opens a page only when the answer is that name
            // exactly. Otherwise nothing opens, which beats opening a stranger.
            //
            // No artwork: this track's cover isn't the artist's
            // picture, and the page fills its own in once loaded.
            onOpenArtist = { id, name ->
                dismissPlayer()
                showReplay = false
                settingsSubScreen = null
                if (id != null) {
                    viewModel.openDetail(
                        id,
                        name,
                        context.getString(R.string.artist),
                        null,
                        BrowseType.ARTIST,
                    )
                } else {
                    scope.launch {
                        val found = YtMusicRepository.findArtistPageId(name).getOrNull()
                        if (found != null) {
                            viewModel.openDetail(
                                found,
                                name,
                                context.getString(R.string.artist),
                                null,
                                BrowseType.ARTIST,
                            )
                        } else {
                            Toast.makeText(
                                context,
                                context.getString(R.string.couldnt_find, name),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
            },
            onOpenPlaybackSource = openSource@{
                val sourceType = displayedSong.playbackSourceType ?: PlaybackSourceType.QUEUE
                val sourceTitle = displayedSong.playbackSource
                    ?: displayedSong.albumName
                    ?: queueLabel
                val sourceId = displayedSong.playbackSourceId

                // A context link is navigation, not another page stacked over
                // Now Playing. Clear the current route before restoring it.
                dismissPlayer()
                viewModel.clearDetail()
                showSettings = false
                showAccountScrobbling = false
                showSources = false
                showListenTogether = false
                showEqualizer = false
                showReplay = false
                settingsSubScreen = null
                showHistory = false
                showDiscord = false
                showSpotify = false
                libraryShowAll = null

                when (sourceType) {
                    PlaybackSourceType.BROWSE -> {
                        val id = sourceId ?: return@openSource
                        viewModel.closeMoodGenre()
                        viewModel.openDetail(id, sourceTitle)
                    }
                    PlaybackSourceType.HOME -> {
                        viewModel.closeMoodGenre()
                        selectedTab = TAB_HOME
                    }
                    PlaybackSourceType.SEARCH -> {
                        viewModel.closeMoodGenre()
                        selectedTab = TAB_SEARCH
                    }
                    PlaybackSourceType.HISTORY -> showHistory = true
                    PlaybackSourceType.REPLAY -> {
                        replayLandingPage = ReplayStoryPage.INTRO
                        showReplay = true
                    }
                    PlaybackSourceType.EXPLORE -> selectedTab = TAB_EXPLORE
                    PlaybackSourceType.SHARED_LINK -> {
                        val id = sourceId ?: return@openSource
                        context.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("https://music.youtube.com/watch?v=$id"),
                            ),
                        )
                    }
                    // Handled inside NowPlayingScreen by opening its queue.
                    PlaybackSourceType.QUEUE -> Unit
                }
            },
            lyrics = lyrics,
            lyricsSource = lyricsSource,
            lyricsProviderStates = lyricsProviderStates,
            onSelectLyricsProvider = viewModel::selectLyricsProvider,
            lyricsUnavailable = lyricsChecked && lyrics.isNullOrEmpty(),
            lyricsOffsetOpen = showLyricsOffset,
            onDismissLyricsOffset = { showLyricsOffset = false },
            onListenTogether = {
                // The player is a sheet over the page, so it has to come down
                // for the page to be read at all.
                dismissPlayer()
                showSettings = true
                showListenTogether = true
            },
            onClearQueue = {
                // Keep what's playing and context/autoplay; drop user-queued tracks.
                controller?.let { c ->
                    QueueCoordinator.clearUserQueue(c)
                }
            },
        )
        }
    }

    val listeningLibraryPage = (libraryState as? UiState.Success)?.data
    val lgCloud by AndroidCloud.status.collectAsStateWithLifecycle()
    val lgOwner = when {
        signedIn && activeAccountId == null || lgCloud.needsSignIn -> null
        lgCloud.signedIn && !lgCloud.isGuest && lgCloud.email == null -> null
        else -> listOf(signedIn, activeAccountId, activeProfileId,
            if (lgCloud.signedIn && !lgCloud.isGuest) lgCloud.email else null).joinToString("\u0000")
    }
    com.cosmotune.music.ui.LgSyncWhileOpen(
        lgOwner, player.song, { player.position.positionMs to player.durationMs }, listeningLibraryPage?.likedSongs, localPlaylists,
    )
    val listeningHistory = (historyState as? UiState.Success)?.data.orEmpty()
    // First-run setup must not decide "new listener" from the empty first frame: the account library,
    // history and the restored queue arrive asynchronously. Give them a moment, with a ceiling for offline use.
    var listeningSettleFloor by remember { mutableStateOf(false) }
    var listeningSettleCeiling by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1_200); listeningSettleFloor = true
        kotlinx.coroutines.delay(2_800); listeningSettleCeiling = true
    }
    val listeningLibraryKnown = listeningSettleFloor && (listeningSettleCeiling || (controller != null &&
        (!signedIn || (libraryState !is UiState.Loading && historyState !is UiState.Loading))))
    com.cosmotune.listening.PhoneListeningTools(
        lyricAt = { id, position ->
            if (id == player.song?.videoId) com.cosmotune.music.data.lyrics.remoteLine(lyrics, position, AppSettings.lyricsOffsetMs.value) else null
        },
        open = listeningToolsOpen,
        onDismiss = { listeningToolsOpen = false; listeningToolsOpenOn = null },
        openOn = listeningToolsOpenOn,
        likeSongs = { songs ->
            songs.filterNot { likeStatuses[it.videoId] == LikeStatus.LIKE }.forEach { viewModel.setLike(it.videoId, LikeStatus.LIKE, it) }
        },
        library = com.cosmotune.listening.ListeningLibrary(
            songs = listeningLibraryPage?.likedSongs.orEmpty() + listeningLibraryPage?.librarySongs.orEmpty() + localPlaylists.flatMap { it.songs } + listeningHistory + player.queue,
            likedIds = likeStatuses.filterValues { it == LikeStatus.LIKE }.keys + listeningLibraryPage?.likedSongs.orEmpty().map { it.videoId },
            recentIds = listeningHistory.mapTo(mutableSetOf()) { it.videoId },
        ),
        queue = { com.cosmotune.ui.listening.ListeningQueue(player.queue, player.queueIndex, player.position.positionMs, player.repeatMode, shuffleEnabled) },
        controller = controller,
        findMusic = {
            showSettings = false; showReplay = false; showHistory = false; showSpotify = false; showDiscord = false
            libraryShowAll = null; settingsSubScreen = null; showEqualizer = false
            selectedTab = TAB_SEARCH; viewModel.clearDetail()
        },
        importMusic = { showSpotifyImportDialog = true },
        openRelease = { id, title ->
            showSettings = false; showReplay = false; showHistory = false; libraryShowAll = null
            viewModel.openDetail(id, title)
        },
        startLocal = {
            showSettings = false; showReplay = false; showHistory = false; libraryShowAll = null
            onLibraryItemClick(ShelfItem(context.getString(R.string.local_music), "", null, null, "local:all"))
        },
        libraryKnown = listeningLibraryKnown,
    )
    Box(
        Modifier
            .fillMaxSize()
            .cosmoAmbientGround(),
    ) {
        // A pushed album/artist/playlist page replaces the tab content but
        // leaves the tab bar and mini player in place.
        // Replay's three layers unwind in the order they were opened. Ahead of
        // every other handler because they are drawn over everything else.
        BackHandler(enabled = showReplayShare) { showReplayShare = false }
        BackHandler(enabled = replayStory != null && !showReplayShare) { replayStory = null }
        BackHandler(
            enabled = showReplay && replayStory == null && !showReplayShare,
        ) {
            if (settingsSubScreen == "replay") {
                // Dismiss Replay overlay and return to SettingsSheet beneath.
                showReplay = false
                settingsSubScreen = null
            } else {
                showReplay = false
            }
        }
        BackHandler(
            enabled = detail != null && !showSettings && !showAccountScrobbling && !showSources && !showListenTogether &&
                !showEqualizer && !showReplay,
        ) { viewModel.closeDetail() }
        BackHandler(enabled = selectedMoodGenre != null && detail == null && !showSettings && !showReplay) {
            viewModel.closeMoodGenre()
        }
        BackHandler(enabled = showDiscord) {
            showDiscord = false
        }
        BackHandler(enabled = showSpotify && detail == null) {
            showSpotify = false
        }
        BackHandler(enabled = showAccountScrobbling && !showDiscord && !showSpotify) {
            showAccountScrobbling = false
            if (settingsSubScreen == "account_scrobbling") settingsSubScreen = null
        }
        BackHandler(enabled = showSources) {
            showSources = false
            if (settingsSubScreen == "sources") settingsSubScreen = null
        }
        BackHandler(enabled = showListenTogether) {
            showListenTogether = false
            if (settingsSubScreen == "listen_together") settingsSubScreen = null
        }
        BackHandler(enabled = showEqualizer) {
            showEqualizer = false
            if (settingsSubScreen == "equalizer") settingsSubScreen = null
        }
        // One back step out of Settings, or out of any tab but Home, lands on
        // Home rather than exiting â€” only Home itself hands back to the system,
        // which is what actually closes/minimizes the app.
        BackHandler(enabled = showSettings && !showSpotify && !showAccountScrobbling && !showSources && !showListenTogether && !showEqualizer && !showReplay) {
            showSettings = false
        }
        BackHandler(
            enabled = detail == null && !showSettings && !showAccountScrobbling && !showSpotify &&
                !showSources && !showListenTogether && !showEqualizer && !showReplay && selectedMoodGenre == null &&
                selectedTab != TAB_HOME,
        ) {
            selectedTab = if (selectedTab == TAB_SEARCH) searchReturnTab else TAB_HOME
        }
        BackHandler(enabled = showUpdateDialog) { showUpdateDialog = false }
        BackHandler(enabled = showListenBrainzLogin) { showListenBrainzLogin = false }
        BackHandler(enabled = showLastfmLogin) { showLastfmLogin = false }
        BackHandler(enabled = discordDialog != null) { discordDialog = null }
        BackHandler(enabled = editingSource != null) { editingSource = null }
        BackHandler(enabled = editingPartyServer) { editingPartyServer = false }
        BackHandler(enabled = showHistory) { showHistory = false }
        // Disabled while a detail page is open over the grid: that one's own
        // BackHandler below has to close first, or back would skip past it
        // straight to Library. See [onLibraryItemClick].
        BackHandler(enabled = libraryShowAll != null && detail == null) { libraryShowAll = null }
        BackHandler(enabled = detailActiveShelf != null) { detailActiveShelf = null }

        // On a tablet the page and the player stand side by side rather than
        // one over the other: everything a phone stacks in a single column â€”
        // the feed, the frosted bars, the tab row â€” becomes the left half of
        // a row, and the player is the right. Off a tablet the row has the
        // one child it always had and changes nothing.
        // One tab handler, whichever bar is drawing it.
        val onTabSelected: (Int) -> Unit = { index ->
            // The tab already chosen, on its own page with nothing over it: back to the top of it (Search's tap stays Search's).
            val reselect = index != TAB_SEARCH && com.cosmotune.ui.shell.isTabReselect(
                index, selectedTab,
                atRoot = detail == null && selectedMoodGenre == null && !showSettings && settingsSubScreen == null && !showHistory &&
                    libraryShowAll == null && !showReplay && !showSources && !showEqualizer && !showListenTogether &&
                    !showAccountScrobbling && !showSpotify && !showDiscord,
            )
            if (reselect) {
                val page = when (index) {
                    TAB_HOME -> homeListState
                    TAB_RELEASES -> releasesListState
                    TAB_EXPLORE -> exploreListState
                    TAB_LIBRARY -> libraryListState
                    else -> null
                }
                page?.let { scope.launch { com.cosmotune.ui.shell.scrollToTopGently(it) } }
            }
            viewModel.clearDetail()
            viewModel.closeMoodGenre()
            showSettings = false
            showAccountScrobbling = false
            showSources = false
            showListenTogether = false
            showEqualizer = false
            showReplay = false
            settingsSubScreen = null
            showHistory = false
            libraryShowAll = null
            selectedTab = index

            // Every search tab tap resets the field, focuses it, and opens
            // the keyboard through SearchScreen's focus request.
            if (index == TAB_SEARCH) {
                viewModel.onQueryChange("")
                searchFocusRequested = true
            }
        }

        // The navigation rule (CosmoNav): the bottom bar under 600 dp, the side rail from 600 dp. Four tabs, with Releases' unread
        // count, and Search as a round button beside them (lit while Search is open, when no tab is).
        val musicRail = com.cosmotune.ui.shell.CosmoNav.usesRail(windowWidth)
        val unreadReleases = com.cosmotune.ui.listening.rememberUnreadReleases(
            java.io.File(context.filesDir, "cosmotune-listening.json"), refreshKey = selectedTab to listeningToolsOpen,
        )
        val musicTabs = listOf(
            CosmoTab(homeLabel, CosmoIcons.Home, CosmoIcons.HomeFill), CosmoTab(exploreLabel, CosmoIcons.Explore, CosmoIcons.ExploreFill),
            CosmoTab(releasesLabel, CosmoIcons.Bell, CosmoIcons.BellFill, count = unreadReleases), CosmoTab(libraryLabel, CosmoIcons.Library, CosmoIcons.LibraryFill),
        )
        // Search and Settings (and what they open) belong to no tab: none is lit under them, rather than the tab left behind.
        val musicTabIndex = if (selectedTab == TAB_SEARCH || showSettings) -1 else MUSIC_DOCK.indexOf(selectedTab)
        val musicSearch = com.cosmotune.ui.shell.CosmoNavSearch(
            label = searchLabel,
            selected = selectedTab == TAB_SEARCH && !showSettings,
            onClick = { onTabSelected(TAB_SEARCH) },
        )
        Row(Modifier.fillMaxSize()) {
            if (musicRail && commonSettings == null) {
                com.cosmotune.ui.shell.CosmoNavRail(
                    tabs = musicTabs,
                    selectedIndex = musicTabIndex,
                    onTabSelected = { index -> onTabSelected(MUSIC_DOCK[index]) },
                    modifier = Modifier.fillMaxHeight(),
                    search = musicSearch,
                    footer = {
                        com.cosmotune.ui.orbit.OrbitRoundButton(
                            CosmoIcons.Settings, stringResource(R.string.settings), Color(cosmoShell.colors.palette.textPrimary),
                            onClick = { showSettings = true }, size = 44.dp, on = showSettings, onInk = Color(cosmoShell.colors.palette.backgroundTop),
                        )
                    },
                )
            }
            // While the player covers the window, the page under it is out of the accessibility tree: a screen reader would otherwise
            // walk the hidden page behind the player.
            val pageCovered = showNowPlaying && playerSong != null
            Box(Modifier.weight(1f).fillMaxHeight().nestedScroll(headingScroll.connection).then(if (pageCovered) Modifier.clearAndSetSemantics {} else Modifier)) {
                // Another device's song for Home's top card (see elsewhereOffer above).
                androidx.compose.runtime.CompositionLocalProvider(com.cosmotune.ui.home.LocalElsewhere provides elsewhereOffer) {
                AnimatedContent(
                    targetState = when {
                        showSpotify && detail == null -> "spotify"
                        showDiscord -> "discord"
                        showHistory -> "history"
                        // `&& detail == null`: a card opened from the grid
                        // stacks a detail page over it exactly as one opened
                        // from the Library tab does â€” see
                        // [onLibraryItemClick] â€” so with both set this must
                        // give way to the `detail != null` branch below it
                        // rather than keep showing the grid underneath.
                        libraryShowAll != null && detail == null -> "library_show_all"
                        // When a sub-screen overlay is active, keep SettingsSheet
                        // mounted so its scroll position survives.  The overlay is
                        // rendered below the AnimatedContent block.
                        settingsSubScreen != null -> "settings"
                        showAccountScrobbling -> "account_scrobbling"
                        showSources -> "sources"
                        showListenTogether -> "listen_together"
                        showEqualizer -> "equalizer"
                        // Above Replay, not below it. The top bar's account
                        // button sets `showSettings` from every page including
                        // this one, so with Replay winning the tie the button
                        // was live, hit, and changed nothing on screen.
                        showSettings -> "settings"
                        showReplay -> "replay"
                        detail != null -> detail.browseId
                        else -> "$TAB_KEY$selectedTab"
                    },
                    // Tabs swap outright; everything else crossfades.
                    //
                    // A tab is not a place you travel to â€” the bar is the whole
                    // navigation and it carries its own movement â€” so a fade
                    // between two of them only ever reads as a stutter. And it
                    // cannot read as anything else: neither page paints a
                    // background, so a crossfade dissolves both through to the
                    // window and the switch dips through a dimmer frame in the
                    // middle. Pushing a page or raising Settings is a real
                    // change of context and keeps the fade.
                    //
                    // "Show all" swapping with the Library tab underneath it is
                    // the same case as a tab swap, not a pushed page: it's still
                    // that tab, just laid out as a grid instead of a row, sharing
                    // its background rather than painting its own â€” so this one
                    // pair gets the tab's no-fade swap too, in both directions, or
                    // the dip through a dim frame shows up on every hold of a
                    // card there. A card opened *from* the grid is a real page
                    // and keeps the fade, same as one opened from the row.
                    transitionSpec = {
                        val tabSwap = initialState.startsWith(TAB_KEY) && targetState.startsWith(TAB_KEY)
                        val libraryTabKey = "$TAB_KEY$TAB_LIBRARY"
                        val libraryShowAllSwap = (initialState == "library_show_all" && targetState == libraryTabKey) ||
                            (targetState == "library_show_all" && initialState == libraryTabKey)
                        if (tabSwap || libraryShowAllSwap) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            fadeIn(tween(180)) togetherWith fadeOut(tween(180))
                        }
                    },
                    modifier = Modifier.hazeSource(hazeState),
                    label = "content",
                ) { key ->
                    // Every branch below reads `key` rather than the state that
                    // produced it. The two are the same thing only for the page
                    // being entered: the one on its way out is still composed,
                    // and asking it what is selected *now* has it redraw itself
                    // as its own replacement â€” which then fades out from under
                    // the identical copy fading in behind it.
                    val live = detailStack.lastOrNull()?.takeIf {
                        it.browseId == key && key != "settings" && key != "account_scrobbling" &&
                            key != "discord" && key != "replay" && key != "history" &&
                            key != "library_show_all"
                    }
                    // Held for the same reason, one step further on: a popped
                    // page is off the stack before it has finished animating
                    // out, so `live` goes null under it and it would spend its
                    // exit drawing whatever is underneath instead of itself.
                    // Per slot, since each is remembered against its own key.
                    val held = remember(key) { mutableStateOf(live) }
                    if (live != null) held.value = live
                    val page = held.value
                    // This state belongs to this AnimatedContent slot, not to
                    // whichever detail happens to be at the top of the stack
                    // while the slot is fading out.
                    val pageDetailListState = remember(key) {
                        detailListStates.getOrPut(key) { LazyListState() }
                    }
                    if (key == "history") {
                        com.cosmotune.ui.library.HistorySwitch(
                            state = historyState,
                            listState = historyListState,
                            currentSong = player.song,
                            isPlaying = player.isPlaying,
                            onSongClick = { songs, index ->
                                playFrom(songs, index, QueueSource(historyLabel, PlaybackSourceType.HISTORY))
                            },
                            onSongLongPress = openSongMenu,
                            onSongSwipe = onSongSwipe,
                            onRetry = viewModel::loadHistory,
                            contentPadding = listPadding,
                        )
                    } else if (key == "library_show_all") {
                        libraryShowAll?.let { shelf ->
                            com.cosmotune.ui.library.LibraryGridSwitch(
                                shelf = shelf,
                                gridState = libraryShowAllGridState,
                                // Home's shelves come here too, and theirs can be songs.
                                onItemClick = { item ->
                                    shelfSong(item)?.let { playRadio(it, QueueSource(shelf.title, PlaybackSourceType.HOME)) } ?: onLibraryItemClick(item)
                                },
                                onItemLongPress = onShelfLongPress,
                                // Only the Playlists shelf can grow one â€” see
                                // [PlaylistShelf].
                                onNewPlaylist = if (shelf.title == YtMusicRepository.PLAYLISTS_SHELF) {
                                    { creatingPlaylist = true }
                                } else {
                                    null
                                },
                                contentPadding = listPadding,
                            )
                        }
                    } else if (key == "replay") {
                        ReplayScreen(
                            state = replay,
                            holder = account?.name.orEmpty(),
                            onPeriodChange = setReplayPeriod,
                            onOpenStory = { replayStory = it },
                            // A track tapped on a chart is one the user already
                            // knows they like, so it starts a station off itself
                            // rather than queueing the chart it was on â€” the
                            // same reading [playRadio] makes of a search hit.
                            onPlaySong = { song ->
                                playRadio(song, QueueSource(replayLabel, PlaybackSourceType.REPLAY))
                            },
                            onOpenArtist = { id, name ->
                                showReplay = false
                                openByName(id, name, null, BrowseType.ARTIST)
                            },
                            onOpenAlbum = { id, title, artist, art ->
                                showReplay = false
                                openByName(id, title, artist, BrowseType.ALBUM, art)
                            },
                            onShare = {
                                replaySharePage = null
                                showReplayShare = true
                            },
                            contentPadding = listPadding,
                            listState = replayListState,
                            landingPage = replayLandingPage,
                        )
                    } else if (key == "spotify") {
                        SpotifyLibraryScreen(
                            onOpenPlaylist = { playlist ->
                                viewModel.openDetail(
                                    browseId = SPOTIFY_PAGE_PREFIX + playlist.id,
                                    title = playlist.name,
                                    subtitle = playlist.owner ?: context.getString(R.string.spotify),
                                    thumbnailUrl = playlist.imageUrl,
                                    type = BrowseType.PLAYLIST,
                                )
                            },
                            onOpenLogin = { showSpotifyLogin = true },
                            onOpenTokenSetup = { showSpotifyCanvasAuth = true },
                            contentPadding = listPadding,
                        )
                    } else if (key == "discord") {
                        DiscordScreen(
                            song = player.song,
                            positionMs = player.position.positionMs,
                            durationMs = player.durationMs,
                            onOpenLogin = { showDiscordLogin = true },
                            onOpenDialog = { discordDialog = it },
                            contentPadding = listPadding,
                        )
                    } else if (key == "account_scrobbling") {
                        AccountAndScrobblingScreen(
                            signedIn = signedIn,
                            account = account,
                            channelName = selectedChannelName,
                            onSignIn = {
                                showAccountScrobbling = false
                                showSettings = false
                                webSession = WebSessionMode.SIGN_IN
                            },
                            onSwitchChannel = {
                                viewModel.loadChannels()
                                showAccountSelector = true
                            },
                            onSignOut = { viewModel.signOut() },
                            onOpenListenBrainzLogin = { showListenBrainzLogin = true },
                            onOpenLastfmLogin = { showLastfmLogin = true },
                            onOpenDiscord = { showDiscord = true },
                            onOpenSpotify = { showSpotify = true },
                            contentPadding = listPadding,
                        )
                    } else if (key == "sources") {
                        SourcesScreen(
                                onPlayProviderSongs = { songs, index -> playFrom(songs, index, QueueSource("Provider", PlaybackSourceType.BROWSE)) },
                            contentPadding = listPadding,
                            onEditSource = { editingSource = it },
                            onEditWebDav = { showWebDavEditor = true },
                            onEditSmb = { showSmbEditor = true },
                            onConfirmJioSaavn = { confirmJioSaavn = true },
                        )
                    } else if (key == "listen_together") {
                        // Rooms on Firebase. The party server's screen (ListenTogetherScreen) is no longer reached from here.
                        RoomsScreen(
                            inviteCode = activeJamInviteCode,
                            onInviteHandled = {
                                activeJamInviteCode = null
                                activeJamInviteServer = null
                            },
                            onOpenRoom = { roomLauncher?.openRoom() },
                            contentPadding = listPadding,
                        )
                    } else if (key == "equalizer") {
                        EqualizerScreen(contentPadding = listPadding)
                    } else if (key == "settings") {
                        SettingsScreen(
                            openedFrom = returnToMode,
                            initialCategory = commonSettings ?: if (modeDestination == ModeNavigationRequest.Destination.ACCOUNT) {
                                com.cosmotune.ui.settings.SettingsCategory.ACCOUNT
                            } else com.cosmotune.ui.settings.SettingsCategory.PLAYBACK,
                            windowWidth = windowWidth,
                            onPlayProviderSongs = { songs, index -> playFrom(songs, index, QueueSource("Provider", PlaybackSourceType.BROWSE)) },
                            signedIn = signedIn,
                            // YouTube's account menu can fail or still be loading; the saved profile still knows the name and picture.
                            account = account ?: signedInProfileAccount(googleAccounts, activeAccountId, activeProfileId).takeIf { signedIn },
                            onSignIn = {
                                showSettings = false
                                webSession = WebSessionMode.SIGN_IN
                            },
                            onSignOut = { viewModel.signOut() },
                            onAccountScrobbling = {
                                settingsSubScreen = "account_scrobbling"
                                showAccountScrobbling = true
                            },
                            onEqualizer = {
                                settingsSubScreen = "equalizer"
                                showEqualizer = true
                            },
                            onOpenReplay = {
                                settingsSubScreen = "replay"
                                replayLandingPage = ReplayStoryPage.INTRO
                                showReplay = true
                            },
                            onLyricsSources = { showLyricsSources = true },
                            onTranslationLanguage = { showTranslationLanguage = true },
                            onSources = {
                                settingsSubScreen = "sources"
                                showSources = true
                            },
                            onListenTogether = {
                                settingsSubScreen = "listen_together"
                                showListenTogether = true
                            },
                            onSpotifyCanvasAuth = { showSpotifyCanvasAuth = true },
                            onArtistSignatureApi = { showSignatureApi = true },
                            onWearOs = { showWearOs = true },
                            onAppLanguage = { showAppLanguage = true },
                            contentPadding = listPadding,
                            cloudStatus = AndroidCloud.status.collectAsStateWithLifecycle().value,
                            cloudEnabled = AndroidCloud.enabled.collectAsStateWithLifecycle().value,
                            onCloudTurnOn = { AndroidCloud.turnOn() },
                            // The account chooser is a sheet over this activity, so sign-in starts here with its context.
                            onCloudSignIn = {
                                scope.launch {
                                    AndroidCloud.signInWithGoogle(context)?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
                                }
                            },
                            onCloudSyncNow = { AndroidCloud.syncNow() },
                            onPairLgTv = { pairLgTv = it },
                            onManageLgTv = { manageLgTv = true },
                            onCloudSignOut = { AndroidCloud.signOut() },
                            onCloudDeleteAccount = {
                                scope.launch { Toast.makeText(context, AndroidCloud.deleteAccount(), Toast.LENGTH_SHORT).show() }
                            },
                            handleBack = !showSpotify && !showDiscord && !showAccountScrobbling && !showSources && !showListenTogether && !showEqualizer && !showReplay,
                        )
                    } else if (page != null && page.browseId.isDeviceFolder()) {
                        // Local Music and Downloads â€” both the tabbed Songs / Artists /
                        // Albums view. Two folders of tracks already on the device, so
                        // there is nothing to tell them apart on screen beyond what is
                        // in them and what to say when that is nothing.
                        //
                        // A single downloaded playlist is not one of these: it has one
                        // running order and nothing to tab through, so it falls to the
                        // release page below.
                        val localState = page.songs
                        val localSongs = (localState as? com.cosmotune.music.data.model.UiState.Success)
                            ?.data.orEmpty()
                        // Only the Downloads folder has releases behind it: Local
                        // Music is files this app never asked for, so there is
                        // nothing on record about how they were grouped. Keyed on
                        // the record as well as the list, so downloading an album
                        // while its folder is open adds the folder rather than
                        // waiting for the page to be reopened.
                        val downloadCollections = remember(localSongs, savedCollections) {
                            if (page.browseId == "local:downloads") {
                                Downloads.collectionsAmong(localSongs)
                            } else {
                                emptyList()
                            }
                        }
                        com.cosmotune.ui.library.LocalMusicSwitch(
                            songs = localSongs,
                            onFindMusic = if (page.browseId == "local:downloads") ({ viewModel.clearDetail(); selectedTab = TAB_SEARCH }) else null,
                            collections = downloadCollections,
                            isDownloads = page.browseId == "local:downloads",
                            currentSong = player.song,
                            isPlaying = player.isPlaying,
                            onDeleteDownloads = { selected ->
                                scope.launch {
                                    selected.forEach { song -> Downloads.delete(context, song.videoId) }
                                }
                            },
                            onUploadToWebDav =
                                if (com.cosmotune.music.data.webdav.WebDavConfig.isConfigured(webdavUrl)) {
                                    { selected -> uploadToWebDav(selected) }
                                } else {
                                    null
                                },
                            onSongClick = { songs, index ->
                                playFrom(
                                    songs,
                                    index,
                                    QueueSource(page.title, PlaybackSourceType.BROWSE, page.browseId),
                                )
                            },
                            onSongLongPress = openSongMenu,
                            onSongSwipe = onSongSwipe,
                            onShuffle = { songs ->
                                QueueShuffle.enableForNextQueue()
                                playFrom(
                                    songs,
                                    songs.indices.random(),
                                    QueueSource(page.title, PlaybackSourceType.BROWSE, page.browseId),
                                )
                            },
                            emptyMessage = (localState as? com.cosmotune.music.data.model.UiState.Error)
                                ?.message,
                            // An album or artist here is a grouping of rows rather than
                            // a page, so the menu is handed the rows themselves â€” there
                            // is no id anything could be fetched with.
                            onCollectionLongPress = { label, grouped ->
                                // An artist grouping is never one of these â€” only a
                                // release downloaded whole has a record to match,
                                // which is exactly the distinction `asked` draws in
                                // `albumEntries`.
                                val downloadId = downloadCollections.firstOrNull {
                                    it.title == label && it.songs == grouped
                                }?.id
                                openBrowseMenu(
                                    BrowseTarget(
                                        browseId = null,
                                        title = label,
                                        subtitle = grouped.firstOrNull()?.artist.orEmpty()
                                            .takeUnless { it == label }
                                            .orEmpty(),
                                        thumbnailUrl = grouped.firstOrNull()?.thumbnailUrl,
                                        songs = grouped,
                                        downloadId = downloadId,
                                    ),
                                )
                            },
                            contentPadding = listPadding,
                        )
                    } else if (page != null) {
                        // An album page's rows carry no album name of their own â€” the
                        // release is billed once, in the header the rows hang under â€” so
                        // the page title is stamped on as they leave for the download
                        // queue or the track menu. Without it every track saved from an
                        // album arrives in the Downloads folder with nothing to group it
                        // under, and its Albums tab stays empty however much is in it.
                        val withAlbum: (Song) -> Song = { song ->
                            if (page.type == BrowseType.ALBUM) {
                                song.copy(albumName = song.albumName ?: page.title)
                            } else {
                                song
                            }
                        }
                        // Whether this page is one of the account's own playlists, the same rule as the menu's Rename.
                        val pageOwnership by viewModel.playlistOwned.collectAsStateWithLifecycle()
                        val ownPagePlaylist = page.browseId
                            .takeIf { signedIn && page.type == BrowseType.PLAYLIST && pageOwnership[it] == true }
                            ?.let { id -> playlists.firstOrNull { it.browseId == id } }
                        // A tap on an album or playlist page: the service's bounded context
                        // when it is one of the page's own rows, from the newest snapshot of the
                        // page (one the service may have grown), else the whole list (BC-05).
                        fun playDetailSongs(songs: List<Song>, index: Int) {
                            // Do not cancel a page's fill-in merely because a listener tapped
                            // while the host owns playback.
                            if (ListenTogether.state.value.controlsLocked) {
                                refusedByHost()
                                return
                            }
                            val plan = com.cosmotune.music.playback.ReleasePagePlayback.plan(
                                page = page,
                                tapped = songs,
                                index = index,
                                casting = com.cosmotune.music.playback.cast.CastController.state.value.casting,
                                latest = viewModel::takePlaybackContext,
                                prepare = withAlbum,
                            ) ?: return
                            playFrom(
                                plan.songs,
                                plan.index,
                                QueueSource(page.title, PlaybackSourceType.BROWSE, page.browseId),
                                boundedContext = plan.bounded,
                                continuationToken = plan.continuationToken,
                            )
                        }
                        com.cosmotune.ui.pages.DetailSwitch(
                            page = page,
                            currentSong = player.song,
                            isPlaying = player.isPlaying,
                            listState = pageDetailListState,
                            activeShelf = detailActiveShelf,
                            onActiveShelfChange = { detailActiveShelf = it },
                            // Album/playlist playback hands the page snapshot to the service,
                            // which then owns continuation loading (BC-05).
                            onSongClick = ::playDetailSongs,
                            onSongLongPress = { openSongMenu(withAlbum(it)) },
                            onSongSwipe = onSongSwipe,
                            onShuffle = { songs ->
                                if (songs.isNotEmpty()) {
                                    // Shuffle goes on first so the queue is built shuffled
                                    // as it is set â€” the random pick here only decides
                                    // which track leads it.
                                    QueueShuffle.enableForNextQueue()
                                    playDetailSongs(songs, songs.indices.random())
                                }
                            },
                            onSectionItemClick = { item ->
                                // A video off an artist's feed (music videos, live performances) plays; the rest open.
                                val video = item.takeIf { it.browseId == null }?.let(shelfSong)
                                if (video != null) {
                                    playRadio(video, QueueSource(page.title, PlaybackSourceType.BROWSE, page.browseId))
                                } else item.browseId?.let { id ->
                                    viewModel.openDetail(
                                        browseId = id,
                                        title = item.title,
                                        subtitle = item.subtitle,
                                        thumbnailUrl = item.thumbnailUrl,
                                        type = BrowseType.ALBUM,
                                    )
                                }
                            },
                            onSectionItemLongPress = onBrowseLongPress,
                            // The page's own tracks, so the sheet has them already and
                            // Play, Shuffle and Open are the buttons beside the one that
                            // opened it rather than rows on it. Download is the other
                            // way round: the header no longer carries it, so the sheet
                            // is where a whole release is asked for â€” and the tracks
                            // arrive stamped with the album they came off, which is what
                            // the download record groups them under.
                            onMore = { songs ->
                                browseActions = BrowseTarget(
                                    browseId = page.browseId,
                                    title = page.title,
                                    subtitle = page.subtitle,
                                    thumbnailUrl = page.thumbnailUrl,
                                    type = page.type,
                                    songs = songs.map(withAlbum),
                                    fromCard = false,
                                    downloadId = downloadIdFor(page.browseId),
                                )
                            },
                            onArtistClick = { id, name ->
                                viewModel.openDetail(id, name, "Artist", null, BrowseType.ARTIST)
                            },
                            onAddSuggested = { song -> viewModel.addSuggestedSong(page.browseId, song) },
                            // Saving is an account action, so it isn't offered to a
                            // guest at all â€” same as the like and add-to-playlist rows
                            // in the track menu.
                            onToggleLibrary = if (signedIn || com.cosmotune.providers.ProviderBrowseKey.parse(page.browseId) != null) {
                                { viewModel.toggleLibrary(page.browseId) }
                            } else {
                                null
                            },
                            // Same rule for the artist page's subscribe circle:
                            // a channel subscription is the account's, so a
                            // guest is never shown the button.
                            onToggleSubscription = if (signedIn || com.cosmotune.providers.ProviderBrowseKey.parse(page.browseId) != null) {
                                { viewModel.toggleSubscription(page.browseId) }
                            } else {
                                null
                            },
                            releaseLibrary = releaseLibrary,
                            onLoadReleaseLibrary = viewModel::loadReleaseLibrary,
                            onToggleReleaseLibrary = if (signedIn || com.cosmotune.providers.ProviderBrowseKey.parse(page.browseId) != null) {
                                viewModel::toggleReleaseLibrary
                            } else {
                                null
                            },
                            songSort = songSort,
                            contentPadding = listPadding,
                            onPlayPause = togglePlayPause,
                            // The release card's Download: the same request the sheet's "Download all" makes, filed under the
                            // release. Nothing on this device needs fetching, so a local page has none.
                            onDownloadAll = { songs: List<Song> ->
                                startDownload(
                                    songs.map(withAlbum),
                                    page.browseId.takeIf { page.type != BrowseType.ARTIST }?.let { id ->
                                        DownloadTarget(
                                            id = id,
                                            title = page.title,
                                            subtitle = page.subtitle,
                                            thumbnailUrl = com.cosmotune.music.data.covers.PlaylistCoverRules.portable(page.thumbnailUrl),
                                            playlist = page.type == BrowseType.PLAYLIST,
                                        )
                                    },
                                )
                            }.takeIf { !page.browseId.startsWith("local:") },
                            onStartRadio = startRadio,
                            onChangeCover = ownPagePlaylist?.let { owned ->
                                {
                                    openCoverPicker(
                                        com.cosmotune.ui.covers.PlaylistCoverRequest(
                                            browseId = owned.browseId,
                                            title = page.title,
                                            songs = (page.songs as? UiState.Success)?.data.orEmpty(),
                                            automatic = page.thumbnailUrl,
                                        ),
                                    )
                                }
                            },
                        )
                    } else when (key.removePrefix(TAB_KEY).toIntOrNull() ?: selectedTab) {
                        TAB_HOME -> com.cosmotune.ui.home.HomeSwitch(
                            musicQueue = com.cosmotune.ui.home.HomeMusicQueue.from(player.queue, player.queueIndex, partyState.inParty) { index ->
                                if (controlsLocked) showHostOnlyNotice()
                                else controller?.let { QueueCoordinator.jumpToQueueItem(it, index, player.queue) }
                            },
                            previewRequested = previewRequested,
                            onPreviewHandled = { com.cosmotune.music.widget.PreviewTile.pending.value = false },
                            previewAudio = if (partyState.inParty) null else remember(context) { com.cosmotune.music.widget.PhonePreviewAudio(context) },
                            onShowAll = { shelf -> libraryShowAll = shelf },
                            continueEntries =
                                (if (com.cosmotune.design.AppModes.available(AppMode.WATCH)) {
                                    val watch = remember(context) { com.cosmotune.music.watch.AndroidWatch.repository(context) }
                                    com.cosmotune.ui.home.watchContinueEntries(watch) { cosmoShell.settings.setMode(AppMode.WATCH) }
                                } else emptyList()) +
                                (if (com.cosmotune.design.AppModes.available(AppMode.PODIO) && controller != null && !controlsLocked) {
                                    com.cosmotune.ui.home.podioContinueEntries(com.cosmotune.podio.PodioRefreshWorker.libraryFile(context),
                                        player.song?.videoId.takeIf { player.isPlaying }) { episode, position ->
                                        scope.launch {
                                            val active = controller ?: return@launch
                                            try {
                                                active.playSongs(listOf(episode.song()), 0, position)
                                                cosmoShell.settings.setMode(AppMode.PODIO)
                                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                                            catch (_: Exception) {
                                                Toast.makeText(context, "Could not resume this episode.", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                } else emptyList()) +
                                (if (com.cosmotune.design.AppModes.available(AppMode.READ)) {
                                    com.cosmotune.reading.ui.bookContinueEntries { cosmoShell.settings.setMode(AppMode.READ) }
                                } else emptyList()),
                            discoveryHistory = listeningHistory,
                            playlistShortcuts = localPlaylistItems + listeningLibraryPage?.shelves.orEmpty().flatMap { it.items },
                            onShortcutClick = onLibraryItemClick,
                            discoveryLikedIds = likeStatuses.filterValues { it == LikeStatus.LIKE }.keys + listeningLibraryPage?.likedSongs.orEmpty().map { it.videoId },
                            followedArtists = com.cosmotune.ui.home.rememberFollowedMusicArtists(java.io.File(context.filesDir, "cosmotune-listening.json"), listeningToolsOpen),
                            playlistSongs = remember(listeningLibraryPage, listeningHistory, localPlaylists, player.queue) {
                                sequenceOf(listeningLibraryPage?.likedSongs.orEmpty().asSequence(), listeningLibraryPage?.librarySongs.orEmpty().asSequence(),
                                    listeningHistory.asSequence(), localPlaylists.asSequence().flatMap { it.songs.asSequence() }, player.queue.asSequence())
                                    .flatten().distinctBy { it.videoId }.take(2_000).toList()
                            },
                            saveGeneratedPlaylist = { name, songs -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                com.cosmotune.music.data.spotify.LocalPlaylistStore.savePlaylist(name, songs)
                            }; Unit },
                            state = homeState,
                            listState = homeListState,
                            homeFocus = homeFocus,
                            currentSong = player.song,
                            isPlaying = player.isPlaying,
                            onPlayPause = togglePlayPause,
                            playbackTime = { player.position.positionMs to player.durationMs },
                            title = stringResource(R.string.listen_now),
                            browse = com.cosmotune.ui.browse.CosmoBrowse(exploreState, onOpen = { viewModel.openMoodGenre(it); selectedTab = TAB_EXPLORE }, onRetry = viewModel::loadExplore),
                            quickLinks = listOfNotNull(
                                likedLabel.takeIf { signedIn }?.let { label ->
                                    com.cosmotune.ui.home.HomeQuickLink(label, CosmoIcons.Heart) { onLibraryItemClick(ShelfItem(label, "", null, null, YtMusicRepository.LIKED_MUSIC)) }
                                },
                                downloadsLabel.let { label ->
                                    com.cosmotune.ui.home.HomeQuickLink(label, CosmoIcons.Download) { onLibraryItemClick(ShelfItem(label, "", null, null, "local:downloads")) }
                                },
                            ),
                            signedIn = signedIn,
                            onSignIn = { webSession = WebSessionMode.SIGN_IN },
                            onItemClick = { item, shelfTitle ->
                                val song = shelfSong(item)
                                // Hoisted because ShelfItem lives in :shared, and
                                // Kotlin will not smart-cast a public nullable
                                // property declared in another module.
                                val browseId = item.browseId
                                when {
                                    song != null -> playRadio(
                                        song,
                                        QueueSource(shelfTitle, PlaybackSourceType.HOME),
                                    )
                                    browseId != null -> viewModel.openDetail(
                                        browseId = browseId,
                                        title = item.title,
                                        subtitle = item.subtitle,
                                        thumbnailUrl = item.thumbnailUrl,
                                    )
                                }
                            },
                            onPlayShelf = { songs, index -> playFrom(songs, index, QueueSource("Your mix", PlaybackSourceType.HOME, com.cosmotune.music.playback.HOME_MIX_ID)) },
                            onItemLongPress = onShelfLongPress,
                            onRetry = viewModel::loadHome,
                            refreshing = MainViewModel.Feed.HOME in refreshing,
                            onRefresh = { viewModel.refresh(MainViewModel.Feed.HOME) },
                            pullState = homePull,
                            contentPadding = rootPadding,
                            onLoadMore = viewModel::loadMoreHome,
                            loadingMore = homeLoadingMore,
                            recentlyPlayedLoading = homeRecentlyPlayedLoading,
                        )
                        TAB_EXPLORE -> selectedMoodGenre?.let { category ->
                            com.cosmotune.ui.search.MoodGenreSwitch(
                                title = category.title,
                                state = moodGenreShelves,
                                listState = moodGenreListState,
                                onItemClick = { item ->
                                    item.videoId?.let { videoId ->
                                        playRadio(
                                            Song(
                                                videoId = videoId,
                                                title = item.title,
                                                artist = InnertubeParser.artistFromSubtitle(item.subtitle),
                                                thumbnailUrl = item.thumbnailUrl,
                                            ),
                                            QueueSource(
                                                category.title,
                                                PlaybackSourceType.EXPLORE,
                                                category.browseId,
                                            ),
                                        )
                                    } ?: item.browseId?.let { browseId ->
                                        viewModel.openDetail(
                                            browseId = browseId,
                                            title = item.title,
                                            subtitle = item.subtitle,
                                            thumbnailUrl = item.thumbnailUrl,
                                        )
                                    }
                                },
                                onRetry = { viewModel.openMoodGenre(category) },
                                contentPadding = listPadding,
                            )
                        } ?: run {
                            // Radio (upstream 1.10): the signed-in listener's mixes over the moods and genres; a pull reloads both.
                            var radioReloads by remember { mutableStateOf(0) }
                            var makingRadio by remember { mutableStateOf(false) }
                            val radio = com.cosmotune.ui.browse.rememberMusicRadio(radioReloads)
                            val radioFonts = com.cosmotune.ui.orbit.orbitFonts()
                            val radioLook = com.cosmotune.ui.orbit.orbitLook()
                            val radioRows: androidx.compose.foundation.lazy.LazyListScope.(androidx.compose.ui.unit.Dp) -> Unit = { side ->
                                musicRadio(radio, side, radioFonts, radioLook, onOpen = { item ->
                                    item.browseId?.let { viewModel.openDetail(browseId = it, title = item.title, subtitle = item.subtitle, thumbnailUrl = item.thumbnailUrl) }
                                }, onRetry = { radioReloads++ }, onLongPress = onShelfLongPress,
                                    onMake = { makingRadio = true },
                                    onPlayRadio = { songs, name -> playFrom(songs, 0, QueueSource(name, PlaybackSourceType.EXPLORE)) })
                            }
                            if (makingRadio) com.cosmotune.ui.browse.MakeRadioPage(
                                onBack = { makingRadio = false },
                                onStart = { songs, name -> makingRadio = false; playFrom(songs, 0, QueueSource(name, PlaybackSourceType.EXPLORE)) },
                                contentPadding = listPadding,
                            ) else androidx.compose.runtime.CompositionLocalProvider(
                                com.cosmotune.ui.browse.LocalExploreRadio provides radioRows,
                                // The charts and languages the app's own discovery has found for Home.
                                com.cosmotune.ui.search.LocalExploreShelves provides remember(homeState, player.song, player.isPlaying) {
                                    com.cosmotune.ui.search.ExploreShelves(
                                        (homeState as? UiState.Success)?.data.orEmpty(), player.song, player.isPlaying,
                                        onPlay = { songs, index, from -> playFrom(songs, index, QueueSource(from, PlaybackSourceType.EXPLORE)) },
                                        onOpen = { item, from -> shelfSong(item)?.let { playRadio(it, QueueSource(from, PlaybackSourceType.EXPLORE)) } ?: item.browseId?.let { viewModel.openDetail(browseId = it, title = item.title, subtitle = item.subtitle, thumbnailUrl = item.thumbnailUrl) } },
                                        onLongPress = onShelfLongPress,
                                    )
                                },
                            ) {
                                com.cosmotune.ui.search.ExploreSwitch(
                                    state = exploreState,
                                    listState = exploreListState,
                                    onCategoryClick = viewModel::openMoodGenre,
                                    onRetry = viewModel::loadExplore,
                                    refreshing = MainViewModel.Feed.EXPLORE in refreshing,
                                    onRefresh = { radioReloads++; viewModel.refresh(MainViewModel.Feed.EXPLORE) },
                                    pullState = explorePull,
                                    contentPadding = rootPadding,
                                )
                            }
                        }
                        TAB_RELEASES -> com.cosmotune.ui.listening.CosmoReleasesPage(
                            file = java.io.File(context.filesDir, "cosmotune-listening.json"),
                            listState = releasesListState,
                            contentPadding = rootPadding,
                            onOpenRelease = { id, title -> viewModel.openDetail(id, title) },
                            onManage = {
                                listeningToolsOpenOn = com.cosmotune.ui.listening.ListeningTab.RELEASES
                                listeningToolsOpen = true
                            },
                            refreshKey = listeningToolsOpen,
                        )
                        TAB_SEARCH -> com.cosmotune.ui.search.SearchSwitch(
                            mediaFinder = { initial, close ->
                                val saved by Downloads.saved.collectAsStateWithLifecycle()
                                val active by Downloads.active.collectAsStateWithLifecycle()
                                val local by androidx.compose.runtime.produceState(emptyList<Song>(), localMusicFolderUri) {
                                    value = if (LocalMediaRepository.hasStoragePermission(context)) LocalMediaRepository.getLocalMusic(context) else emptyList()
                                }
                                val files by androidx.compose.runtime.produceState(emptyList<Song>(), saved) {
                                    value = Downloads.getDownloadedSongs(context)
                                }
                                val watchEnabled = com.cosmotune.design.AppModes.available(AppMode.WATCH)
                                val watch = remember(context, watchEnabled) { if (watchEnabled) com.cosmotune.music.watch.AndroidWatch.repository(context) else null }
                                val watchFiles = remember(context, watchEnabled) { if (watchEnabled) com.cosmotune.music.watch.AndroidWatch.downloads(context) else null }
                                com.cosmotune.ui.search.MediaFinder(
                                    initial, close,
                                    songs = local + listeningHistory + localPlaylists.flatMap { it.songs } + listeningLibraryPage?.likedSongs.orEmpty(),
                                    downloads = files,
                                    busyIds = active.filterValues { it is com.cosmotune.music.download.DownloadState.Running || it == com.cosmotune.music.download.DownloadState.Queued }.keys,
                                    playSong = { song ->
                                        if (!controlsLocked) scope.launch { controller?.playSongs(listOf(song), 0) }
                                    },
                                    enqueueAudio = { song ->
                                        if (!AppSettings.downloadsAllowedNow) false else { startDownload(listOf(song), null); true }
                                    },
                                    podcastStorage = com.cosmotune.podio.PodioRefreshWorker.libraryFile(context)
                                        .takeIf { com.cosmotune.design.AppModes.available(AppMode.PODIO) },
                                    openPodcast = { episode, ms ->
                                        if (!controlsLocked) scope.launch {
                                            val player = controller ?: return@launch
                                            player.playSongs(listOf(episode.song()), 0, ms)
                                            cosmoShell.settings.setMode(AppMode.PODIO)
                                        }
                                    },
                                    watch = watch, watchDownloads = watchFiles, openWatch = { cosmoShell.settings.setMode(AppMode.WATCH) },
                                    books = if (com.cosmotune.design.AppModes.available(AppMode.READ))
                                        com.cosmotune.reading.ui.bookContinueEntries(includeAll = true) { cosmoShell.settings.setMode(AppMode.READ) } else emptyList(),
                                    mangaDownloads = if (com.cosmotune.design.AppModes.available(AppMode.MANGA))
                                        com.cosmotune.manga.ui.mangaTripDownloads() else emptyList(),
                                    sample = { song -> com.cosmotune.music.playback.smart.localRecordingSample(context, song) },
                                )
                            },
                            ensureRecognitionMic = { answer ->
                                scope.launch { answer(com.cosmotune.music.data.room.voice.MicPermission.ensure()) }
                            },
                            query = query,
                            onQueryChange = viewModel::onQueryChange,
                            filter = filter,
                            currentSong = player.song,
                            isPlaying = player.isPlaying,
                            onFilterChange = viewModel::onFilterChange,
                            results = results,
                            loadingMore = searchLoadingMore,
                            onLoadMore = viewModel::loadMoreSearchResults,
                            listState = searchListState,
                            scrollResetTrigger = searchScrollReset,
                            focusRequested = searchFocusRequested,
                            onFocusHandled = { searchFocusRequested = false },
                            // Search hits are alternatives to each other, not a running
                            // order â€” play the one tapped and build a station from it.
                            onSongClick = { songs, index ->
                                songs.getOrNull(index)?.let { song ->
                                    viewModel.recordEntity(SearchHistoryEntity(
                                        id = song.videoId,
                                        title = song.title,
                                        subtitle = song.artist.ifEmpty { "" },
                                        artworkUrl = song.thumbnailUrl,
                                        entityType = EntityType.TRACK,
                                    ))
                                    playRadio(song, QueueSource(searchLabel, PlaybackSourceType.SEARCH))
                                }
                            },
                            onSongLongPress = openSongMenu,
                            onSongSwipe = onSearchSwipe,
                            onTopResultPlay = { song ->
                                viewModel.recordEntity(SearchHistoryEntity(
                                    id = song.videoId,
                                    title = song.title,
                                    subtitle = song.artist.ifEmpty { "" },
                                    artworkUrl = song.thumbnailUrl,
                                    entityType = EntityType.TRACK,
                                ))
                                playRadio(song, QueueSource(searchLabel, PlaybackSourceType.SEARCH))
                            },
                            onTopResultPlaylist = { song ->
                                viewModel.recordEntity(SearchHistoryEntity(
                                    id = song.videoId,
                                    title = song.title,
                                    subtitle = song.artist.ifEmpty { "" },
                                    artworkUrl = song.thumbnailUrl,
                                    entityType = EntityType.TRACK,
                                ))
                                viewModel.loadPlaylists()
                                playlistTarget = song
                            },
                            onBrowseClick = { item ->
                                viewModel.recordEntity(SearchHistoryEntity(
                                    id = item.browseId ?: "",
                                    title = item.title,
                                    subtitle = item.subtitle.ifBlank { "" },
                                    artworkUrl = item.thumbnailUrl,
                                    entityType = when (item.type) {
                                        BrowseType.ALBUM -> EntityType.ALBUM
                                        BrowseType.ARTIST -> EntityType.ARTIST
                                        BrowseType.PLAYLIST -> EntityType.PLAYLIST
                                        else -> EntityType.TRACK
                                    },
                                ))
                                viewModel.openDetail(
                                    browseId = item.browseId,
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    thumbnailUrl = item.thumbnailUrl,
                                    type = item.type,
                                )
                            },
                            onBrowseLongPress = { item ->
                                // A search row does say what it is, so its own type is
                                // better than what the browse id can be read to mean.
                                if (item.type != BrowseType.ARTIST) {
                                    openBrowseMenu(
                                        BrowseTarget(
                                            browseId = item.browseId,
                                            title = item.title,
                                            subtitle = item.subtitle,
                                            thumbnailUrl = item.thumbnailUrl,
                                            type = item.type,
                                            downloadId = downloadIdFor(item.browseId),
                                        ),
                                    )
                                }
                            },
                            history = searchHistory,
                            suggestions = searchSuggestions,
                            typeaheadResults = viewModel.typeaheadResults.collectAsStateWithLifecycle().value,
                            // A pasted YouTube or YouTube Music link plays the song or opens the page, like a shared one.
                            onSubmit = {
                                when (val link = com.cosmotune.music.data.YouTubeLinks.parse(query)) {
                                    is com.cosmotune.music.data.YouTubeLink.Song -> MusicLink.offer(LinkRequest.Track(link.videoId))
                                    is com.cosmotune.music.data.YouTubeLink.Page -> MusicLink.offer(LinkRequest.Page(link.browseId))
                                    null -> viewModel.submitSearch()
                                }
                            },
                            // Suggestions land in search history via searchFor â†’ recordSearch.
                            // History items (onHistoryClick) navigate/play without re-logging.
                            onSuggestionClick = viewModel::searchFor,
                            onHistoryClick = { entity ->
                                // Tap a history entity: navigate to it or play it directly.
                                // Do NOT recordEntity here â€” tapping an existing history item
                                // must not update its timestamp and push it to the top.
                                when (entity.entityType) {
                                    EntityType.TRACK -> {
                                        // Play the track by its video id
                                        playRadio(
                                            com.cosmotune.music.data.model.Song(
                                                videoId = entity.id,
                                                title = entity.title,
                                                artist = entity.subtitle,
                                                thumbnailUrl = entity.artworkUrl,
                                            ),
                                            QueueSource(entity.title, PlaybackSourceType.SEARCH),
                                        )
                                    }
                                    EntityType.ALBUM, EntityType.ARTIST, EntityType.PLAYLIST -> {
                                        // Its own page, by what it is (an artist's is not an album's).
                                        viewModel.openDetail(
                                            browseId = entity.id,
                                            title = entity.title,
                                            subtitle = entity.subtitle,
                                            thumbnailUrl = entity.artworkUrl,
                                            type = when (entity.entityType) {
                                                EntityType.ALBUM -> BrowseType.ALBUM
                                                EntityType.ARTIST -> BrowseType.ARTIST
                                                else -> BrowseType.PLAYLIST
                                            },
                                        )
                                    }
                                }
                            },
                            onHistoryRemove = viewModel::removeSearch,
                            onHistoryClear = viewModel::clearSearchHistory,
                            onTypeaheadLongPress = openSongMenu,
                            contentPadding = listPadding,
                            topPadding = topBarContentPadding(),
                            // Orbit draws the big search pill on the page itself.
                            showField = true,
                            // The source chip at the end of the field: in SearchSource order, so the chosen index is the source's ordinal.
                            sources = com.cosmotune.ui.search.SearchSources(
                                options = listOf(
                                    stringResource(R.string.search_source_youtube),
                                    stringResource(R.string.library),
                                    stringResource(R.string.search_source_addons),
                                ),
                                selected = searchSource.ordinal,
                                onSelect = { index -> onSearchSourceChange(SearchSource.entries[index]) },
                            ),
                            myLibrary = com.cosmotune.ui.search.MyLibraryScope(searchInMyLibrary, { searchInMyLibrary = it }, searchMyLibrary),
                            browse = com.cosmotune.ui.browse.CosmoBrowse(exploreState, onOpen = { viewModel.openMoodGenre(it); selectedTab = TAB_EXPLORE }, onRetry = viewModel::loadExplore),
                            searchingLibrary = searchSource == SearchSource.LIBRARY,
                            libraryResults = libraryResults,
                            // The same queue opening the Local Music folder and
                            // tapping the row there would give.
                            onLibrarySongClick = { songs, index ->
                                playFrom(
                                    songs,
                                    index,
                                    QueueSource(
                                        context.getString(R.string.local_music),
                                        PlaybackSourceType.BROWSE,
                                        "local:all",
                                    ),
                                )
                            },
                            // The add-ons' combined answer, asked only on submit (see AddonSearch); a row plays the add-on's own
                            // stream, the other results queued behind it.
                            searchingAddons = searchSource == SearchSource.ADDONS,
                            addonResults = addonResults,
                            addonHistory = viewModel.addonSearchHistory.collectAsStateWithLifecycle().value,
                            onAddonHistoryClick = { term ->
                                viewModel.onQueryChange(term)
                                viewModel.submitSearch()
                            },
                            onAddonHistoryRemove = viewModel::removeAddonSearch,
                            onAddonHistoryClear = viewModel::clearAddonSearchHistory,
                            onAddonSongClick = { songs, index ->
                                playFrom(
                                    songs,
                                    index,
                                    QueueSource(
                                        context.getString(R.string.search_source_addons),
                                        PlaybackSourceType.BROWSE,
                                        "addons:search",
                                    ),
                                )
                            },
                            // "Search in": All, YouTube Music and every installed source, remembered between launches.
                            searchIn = com.cosmotune.ui.search.rememberSearchInState(
                                sources = viewModel::addonSearchSources,
                                selected = if (searchSource == SearchSource.YOUTUBE) com.cosmotune.music.data.search.AddonSearch.YOUTUBE else searchInChoice,
                                onSelect = viewModel::setSearchIn,
                                progress = addonSearchProgress,
                            ),
                        )
                        else -> com.cosmotune.ui.library.LibrarySwitch(
                            signedIn = signedIn,
                            state = libraryState,
                            listState = libraryListState,
                            onShelfItemClick = onLibraryItemClick,
                            // Every shelf here has a menu behind it now â€” the account's
                            // own playlists get rename and delete on top of what a saved
                            // album or a Liked Music card gets. Holding an artist still
                            // does nothing; see [onBrowseLongPress].
                            onShelfItemLongPress = onBrowseLongPress,
                            onNewPlaylist = { creatingPlaylist = true },
                            onImportSpotifyPlaylist = { showSpotifyImportDialog = true },
                            onShowAll = { shelf -> libraryShowAll = shelf },
                            replay = {
                                LibraryReplayEntry(
                                    cards = replayCards,
                                    loading = replay.loading,
                                    holder = account?.name.orEmpty(),
                                    memberSince = replay.memberSince,
                                    onOpenReplay = { page ->
                                        replayLandingPage = page
                                        showReplay = true
                                    },
                                )
                            },
                            onSignIn = { webSession = WebSessionMode.SIGN_IN },
                            onRetry = viewModel::loadLibrary,
                            refreshing = MainViewModel.Feed.LIBRARY in refreshing,
                            onRefresh = { viewModel.refresh(MainViewModel.Feed.LIBRARY) },
                            pullState = libraryPull,
                            contentPadding = rootPadding,
                            links = libraryLinks(),
                            deviceItems = libraryDeviceItems(downloadedReleases) + localPlaylistItems,
                            // Orbit's Songs chip and the Liked card's Play.
                            currentSong = player.song,
                            isPlaying = player.isPlaying,
                            onSongClick = { songs, index -> playFrom(songs, index, QueueSource(libraryLabel, PlaybackSourceType.BROWSE)) },
                            onSongLongPress = openSongMenu,
                            onHistory = { showHistory = true },
                        )
                    }
                }
                // A tab whose refresh failed while it kept its content: a small "Couldn't refresh" over its top.
                val failedFeed = when (selectedTab) {
                    TAB_HOME -> MainViewModel.Feed.HOME
                    TAB_EXPLORE -> MainViewModel.Feed.EXPLORE.takeIf { selectedMoodGenre == null }
                    TAB_LIBRARY -> MainViewModel.Feed.LIBRARY
                    else -> null
                }
                if (failedFeed != null && failedFeed in refreshFailed && detail == null && libraryShowAll == null && !showSettings && !showReplay &&
                    !showHistory && settingsSubScreen == null) {
                    com.cosmotune.ui.states.RefreshFailedNote(onRetry = { viewModel.refresh(failedFeed) },
                        modifier = Modifier.align(Alignment.TopCenter).padding(top = listPadding.calculateTopPadding() + 8.dp))
                }

                // ---- Settings sub-screen overlays ----
                // When a sub-screen is opened from Settings, AnimatedContent keeps
                // "settings" as target so SettingsSheet stays mounted with its scroll.
                // Each overlay is wrapped in an opaque Surface so it fully obscures
                // the preserved SettingsSheet beneath â€” without it, both screens bleed
                // through each other and text becomes unreadable.
                //
                // Composed ahead of the top bar, inside the page's own Box: out at
                // the root they were drawn over the bar and swallowed its taps, so
                // these pages had no status-bar scrim, title or back button, and
                // Discord (pushed over Account) was covered by the page it opened
                // from â€” hence skipped while it is up.
                when (settingsSubScreen.takeUnless { showDiscord || showSpotify }) {
                    "account_scrobbling" -> {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            AccountAndScrobblingScreen(
                                signedIn = signedIn,
                                account = account,
                                channelName = selectedChannelName,
                                onSignIn = {
                                    settingsSubScreen = null
                                    showSettings = false
                                    webSession = WebSessionMode.SIGN_IN
                                },
                                onSwitchChannel = {
                                    viewModel.loadChannels()
                                    showAccountSelector = true
                                },
                                onSignOut = { viewModel.signOut() },
                                onOpenListenBrainzLogin = { showListenBrainzLogin = true },
                                onOpenLastfmLogin = { showLastfmLogin = true },
                                onOpenDiscord = { showDiscord = true },
                                onOpenSpotify = { showSpotify = true },
                                contentPadding = listPadding,
                            )
                        }
                    }
                    "sources" -> {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            SourcesScreen(
                                onPlayProviderSongs = { songs, index -> playFrom(songs, index, QueueSource("Provider", PlaybackSourceType.BROWSE)) },
                                contentPadding = listPadding,
                                onEditSource = { editingSource = it },
                                onEditWebDav = { showWebDavEditor = true },
                                onEditSmb = { showSmbEditor = true },
                                onConfirmJioSaavn = { confirmJioSaavn = true },
                            )
                        }
                    }
                    "listen_together" -> {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            RoomsScreen(
                                inviteCode = activeJamInviteCode,
                                onInviteHandled = {
                                    activeJamInviteCode = null
                                    activeJamInviteServer = null
                                },
                                onOpenRoom = { roomLauncher?.openRoom() },
                                contentPadding = listPadding,
                            )
                        }
                    }
                    "equalizer" -> {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = MaterialTheme.colorScheme.background,
                        ) {
                            EqualizerScreen(contentPadding = listPadding)
                        }
                    }
                    "replay" -> {
                        if (showReplay && !showReplayShare) {
                            // On the Orbit ground (the page's own gradient), opaque over the Settings page kept under it.
                            com.cosmotune.music.ui.components.OrbitPageGround {
                                ReplayScreen(
                                    state = replay,
                                    holder = account?.name.orEmpty(),
                                    onPeriodChange = setReplayPeriod,
                                    onOpenStory = { replayStory = it },
                                    onPlaySong = { song ->
                                        playRadio(song, QueueSource(replayLabel, PlaybackSourceType.REPLAY))
                                    },
                                    onOpenArtist = { id, name ->
                                        settingsSubScreen = null
                                        showReplay = false
                                        openByName(id, name, null, BrowseType.ARTIST)
                                    },
                                    onOpenAlbum = { id, title, artist, art ->
                                        settingsSubScreen = null
                                        showReplay = false
                                        openByName(id, title, artist, BrowseType.ALBUM, art)
                                    },
                                    onShare = {
                                        replaySharePage = null
                                        showReplayShare = true
                                    },
                                    contentPadding = listPadding,
                                    listState = replayListState,
                                    landingPage = replayLandingPage,
                                )
                            }
                        }
                    }
                }

                // The top-bar footprint is transparent on every page so the
                // shared app-level gradient is continuous; its controls float
                // as separate circles in both the glass and blur materials.
                val isDetailVisible = detail != null &&
                    (detail.type == BrowseType.ALBUM ||
                        detail.type == BrowseType.PLAYLIST ||
                        detail.type == BrowseType.ARTIST) &&
                    !isLocalDetail && !showDiscord && !showHistory && !showSettings &&
                    !showAccountScrobbling && !showSources && !showListenTogether && !showEqualizer && !showReplay
                // This is the bottom floor itself turned upside down, not a
                // separately maintained approximation. Both edges therefore
                // share the same curve, height and page-aware colour â€” including
                // the white theme background in light mode.
                // On an artist page the photograph and logo run up under the status
                // bar, and a fade across them would only muddy them. It comes in as
                // the page scrolls past that header, when content starts passing
                // under the bar and needs the cover.
                val artistListState = detail
                    ?.takeIf { isDetailVisible && it.type == BrowseType.ARTIST }
                    ?.let { detailListStates.getOrPut(it.browseId) { LazyListState() } }
                val topFadeAlpha by remember(artistListState) {
                    derivedStateOf {
                        val list = artistListState ?: return@derivedStateOf 1f
                        if (list.firstVisibleItemIndex > 0) return@derivedStateOf 1f
                        val header = list.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.index == 0 }?.size?.toFloat()
                            ?: return@derivedStateOf 0f
                        ((list.firstVisibleItemScrollOffset - header * TOP_FADE_START) /
                            (header * TOP_FADE_RAMP)).coerceIn(0f, 1f)
                    }
                }
                BottomFadeScrim(
                    pageColor = Color(cosmoShell.colors.palette.backgroundTop),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .rotate(180f)
                        .graphicsLayer { alpha = topFadeAlpha },
                )

                val backDispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                com.cosmotune.ui.chrome.TopBarSwitch(
                    title = when {
                        showSpotify && detail == null -> stringResource(R.string.spotify)
                        showDiscord -> "Discord"
                        showHistory -> stringResource(R.string.history)
                        libraryShowAll != null && detail == null -> libraryShowAll?.title.orEmpty()
                        showAccountScrobbling -> stringResource(R.string.account_scrobbling)
                        showSources -> stringResource(R.string.sources)
                        showListenTogether -> stringResource(R.string.listen_together)
                        showEqualizer -> stringResource(R.string.equalizer)
                        showSettings -> stringResource(R.string.settings)
                        showReplay -> stringResource(R.string.replay)
                        detail != null && detailActiveShelf != null -> detailActiveShelf?.title.orEmpty()
                        detail != null -> detail.title
                        selectedMoodGenre != null -> selectedMoodGenre?.title.orEmpty()
                        selectedTab == TAB_RELEASES -> releasesLabel
                        else -> tabLabels[selectedTab].let {
                            if (it == "Play") stringResource(R.string.listen_now) else it
                        }
                    },
                    // Every page, in either material, uses separated floating
                    // circles over the shared gradient â€” no full-width pane.
                    transparentBackdrop = true,
                    artworkPageChrome = true,
                    backButtonHazeState = hazeState,
                    trailingTitle = if (detail != null && detailActiveShelf != null) detail.title else null,
                    // Search has no large in-list header to hand the title back to â€”
                    // the field takes that space â€” so its bar title is always up.
                    scrolled = when {
                        showAccountScrobbling || showSources || showListenTogether ||
                            showEqualizer ||
                            showDiscord || showHistory ||
                            (libraryShowAll != null && detail == null) ||
                            (detail != null && detailActiveShelf != null) -> true
                        // Their big heading owns the title until it has gone under the bar.
                        showSettings -> headingGone
                        detail == null && !showReplay && selectedMoodGenre != null -> headingGone
                        // The page leads with its own large "Replay", so the bar
                        // stays out of the way until that has been scrolled off.
                        showReplay -> replayScrolled
                        detail != null -> detailScrolled
                        // Search's own heading stands over its field and never scrolls away, so the bar does not repeat it.
                        selectedTab == TAB_SEARCH -> false
                        else -> scrolled
                    },
                    refreshing = currentFeed != null && currentFeed in refreshing,
                    pullFraction = { currentPull?.distanceFraction ?: 0f },
                    onBack = when {
                        showSpotify && detail == null -> ({ showSpotify = false })
                        showDiscord -> ({ showDiscord = false })
                        showHistory -> ({ showHistory = false })
                        libraryShowAll != null && detail == null -> ({ libraryShowAll = null })
                        showAccountScrobbling -> ({ showAccountScrobbling = false })
                        showSources -> ({ showSources = false })
                        showListenTogether -> ({ showListenTogether = false })
                        showEqualizer -> ({ showEqualizer = false })
                        settingsSubScreen != null -> ({ settingsSubScreen = null })
                        // A settings page has no back of its own: this one steps back as the system's does (the search, then the
                        // page, then Settings itself), so it is the one back button on the screen.
                        showSettings && backDispatcher != null -> ({ backDispatcher.onBackPressed() })
                        showSettings -> ({ if (commonSettings != null) closeCommonSettings() else showSettings = false })
                        showReplay -> ({ showReplay = false })
                        detailActiveShelf != null -> ({ detailActiveShelf = null })
                        detail != null -> ({ viewModel.closeDetail(); Unit })
                        selectedMoodGenre != null -> ({ viewModel.closeMoodGenre(); Unit })
                        selectedTab == TAB_SEARCH -> ({ selectedTab = searchReturnTab })
                        else -> null
                    },
                    modifier = Modifier.align(Alignment.TopCenter),
                    actions = {
                        // This is intentionally scoped to Listen together: the
                        // round-trip time is meaningful while coordinating a
                        // party, but would be noise in the rest of the app.
                        if (showListenTogether) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 8.dp),
                            ) {
                                when (val state = partyServerStatus) {
                                    is ServerConnectionState.CustomFallback -> {
                                        Icon(
                                            Icons.Rounded.CloudOff,
                                            contentDescription = stringResource(R.string.listen_together_top_bar_fallback, stringResource(R.string.listen_together_ping, state.latencyMs)),
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = stringResource(R.string.listen_together_ping, state.latencyMs),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.error,
                                            maxLines = 1,
                                        )
                                    }
                                    is ServerConnectionState.CustomOnline -> {
                                        Text(
                                            text = stringResource(R.string.listen_together_ping, state.latencyMs),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                        )
                                    }
                                    is ServerConnectionState.DefaultOnline -> {
                                        Text(
                                            text = stringResource(R.string.listen_together_ping, state.latencyMs),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                        )
                                    }
                                    ServerConnectionState.Checking -> {
                                        Text(
                                            text = stringResource(R.string.listen_together_server_checking),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                        )
                                    }
                                    ServerConnectionState.Offline -> {
                                        Text(
                                            text = stringResource(R.string.listen_together_server_offline_dash),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.error,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                        // Only worth surfacing where there's room for it and it won't
                        // be mistaken for a per-page action â€” Home, at rest.
                        if (!showSettings && !showAccountScrobbling && !showSources && !showListenTogether && !showEqualizer &&
                            detail == null && selectedTab == TAB_HOME
                        ) {
                            updateNotice?.let { update ->
                                IconButton(onClick = { showUpdateDialog = true }) {
                                    Icon(
                                        // An arrow rising out of a bar, not the
                                        // little phone-with-an-arrow: at 24dp the
                                        // handset outline is mush, and the glyph
                                        // has to read as "newer version" rather
                                        // than as "something about your device".
                                        Icons.Rounded.Upgrade,
                                        contentDescription = stringResource(R.string.update_available, update.version),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                        if (!showSettings && !showAccountScrobbling) {
                            // Left of the account photo, and only on Library itself:
                            // a history is a record of what was played, which reads
                            // as that tab's business rather than every tab's.
                            if (!showHistory && !showReplay && !showDiscord && libraryShowAll == null &&
                                detail == null && selectedTab == TAB_LIBRARY
                            ) {
                                IconButton(
                                    onClick = {
                                        showHistory = true
                                        viewModel.loadHistory()
                                    },
                                ) {
                                    Icon(
                                        Icons.Rounded.History,
                                        contentDescription = stringResource(R.string.listening_history),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            // Left of the account photo, and only on a Library
                            // "Show all" grid â€” the same control the Downloads
                            // folder offers (see `LocalSearchField`), adapted to
                            // the one thing a playlist or album card carries: a
                            // title.
                            if (libraryShowAll != null && detail == null) {
                                Box {
                                    IconButton(onClick = { librarySortMenuOpen = true }) {
                                        Icon(
                                            Icons.Rounded.Sort,
                                            contentDescription = stringResource(R.string.sort_library),
                                            tint = MaterialTheme.colorScheme.onSurface,
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = librarySortMenuOpen,
                                        onDismissRequest = { librarySortMenuOpen = false },
                                    ) {
                                        LibrarySort.entries.forEach { option ->
                                            DropdownMenuItem(
                                                text = { Text(option.localizedLabel()) },
                                                trailingIcon = if (option == librarySort) {
                                                    { Icon(Icons.Rounded.Check, contentDescription = null) }
                                                } else null,
                                                onClick = {
                                                    AppSettings.setLibrarySort(option)
                                                    librarySortMenuOpen = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                            // Left of the account photo, and only on an album or
                            // playlist page â€” an artist page has no single track
                            // list to reorder, and the device folders already
                            // carry this same control themselves (see
                            // `LocalSearchField`).
                            if (detail != null && !isLocalDetail && detail.type != BrowseType.ARTIST) {
                                // The menu itself is [FrostedSortMenu], composed
                                // with the app's other frosted overlays further
                                // down â€” in the main hierarchy, where the haze
                                // can see the content it blurs.
                                IconButton(onClick = { songSortMenuOpen = true }) {
                                    Icon(
                                        Icons.Rounded.Sort,
                                        contentDescription = stringResource(R.string.sort_songs),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            // Left of the account photo, on an artist page: iOS's
                            // share glyph, sending the artist's channel link â€” the
                            // one YouTube Music itself shares for an artist.
                            if (detail != null && !isLocalDetail && detail.type == BrowseType.ARTIST &&
                                detailActiveShelf == null && detail.browseId.startsWith("UC")
                            ) {
                                IconButton(
                                    onClick = {
                                        val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(
                                                Intent.EXTRA_TEXT,
                                                "https://music.youtube.com/channel/${detail.browseId}",
                                            )
                                        }
                                        context.startActivity(Intent.createChooser(sendIntent, detail.title))
                                    },
                                ) {
                                    Icon(
                                        Icons.Rounded.IosShare,
                                        contentDescription = stringResource(R.string.share),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            // Left of the account photo, and only there while
                            // there is a batch to report on â€” see
                            // [TopBarDownloadButton], which decides that for
                            // itself rather than being told.
                            TopBarDownloadButton(onClick = { showDownloadManager = true })
                            // A drawer entry must also leave the pages that are drawn instead of the tab (History, a Library "Show all",
                            // Discord, Spotify): the root shows one page by the order of its `when`, so without this the entry would only
                            // close the drawer.
                            val leavePages = {
                                showHistory = false
                                libraryShowAll = null
                                showDiscord = false
                                showSpotify = false
                            }
                            com.cosmotune.ui.chrome.ProfileButtonSwitch(
                                account = account,
                                onClick = {
                                    if (signedIn) {
                                        viewModel.loadChannels()
                                        showAccountSelector = true
                                    } else showSettings = true
                                },
                                onSwipeProfile = { forward -> viewModel.stepProfile(forward) },
                                // The new look's profile drawer: each entry repeats what the root already does for the same
                                // page elsewhere (Replay and Downloads from Library, Listen together from the player, the
                                // equaliser from Settings).
                                entries = listOf(
                                    com.cosmotune.ui.chrome.CosmoDrawerEntry(
                                        // Not the Library glyph: that is a mode's and the Library tab's.
                                        icon = CosmoIcons.Clock,
                                        label = "Your listening",
                                        onClick = { listeningToolsOpen = true },
                                    ),
                                    com.cosmotune.ui.chrome.CosmoDrawerEntry(
                                        icon = CosmoIcons.Replay,
                                        label = stringResource(R.string.replay),
                                        onClick = {
                                            leavePages()
                                            replayLandingPage = ReplayStoryPage.INTRO
                                            showReplay = true
                                        },
                                    ),
                                    com.cosmotune.ui.chrome.CosmoDrawerEntry(
                                        icon = CosmoIcons.Together,
                                        label = stringResource(R.string.listen_together),
                                        onClick = {
                                            leavePages()
                                            showSettings = true
                                            showListenTogether = true
                                        },
                                    ),
                                    com.cosmotune.ui.chrome.CosmoDrawerEntry(
                                        icon = CosmoIcons.Download,
                                        label = stringResource(R.string.downloads),
                                        onClick = {
                                            leavePages()
                                            onLibraryItemClick(
                                                ShelfItem(
                                                    title = context.getString(R.string.downloads),
                                                    subtitle = context.getString(R.string.downloaded_songs),
                                                    thumbnailUrl = null,
                                                    videoId = null,
                                                    browseId = "local:downloads",
                                                ),
                                            )
                                        },
                                    ),
                                    com.cosmotune.ui.chrome.CosmoDrawerEntry(
                                        icon = CosmoIcons.Equaliser,
                                        label = stringResource(R.string.equalizer),
                                        onClick = {
                                            leavePages()
                                            showSettings = true
                                            settingsSubScreen = "equalizer"
                                            showEqualizer = true
                                        },
                                    ),
                                    com.cosmotune.ui.chrome.CosmoDrawerEntry(
                                        icon = CosmoIcons.Settings,
                                        label = stringResource(R.string.settings),
                                        onClick = {
                                            leavePages()
                                            showSettings = true
                                        },
                                    ),
                                ),
                            )
                        }
                    },
                )

                // The bar reports its height here, for the guard to read at layout â€” never in composition, see the guard.
                val floatingBarsHeight = remember { mutableIntStateOf(0) }
                FloatingBarsTapGuard(
                    barsHeight = { floatingBarsHeight.intValue },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )

                // The floating chrome: under 600 dp the tab bar with the round search button beside it and the mini player above;
                // from 600 dp the tabs stand in the rail and only the mini player runs along the foot of the page.
                if (commonSettings == null) com.cosmotune.ui.shell.CosmoBottomChrome(
                    tabs = musicTabs,
                    selectedIndex = musicTabIndex,
                    onTabSelected = { index -> onTabSelected(MUSIC_DOCK[index]) },
                    song = player.song, isPlaying = player.isPlaying, isLoading = playPauseBusy,
                    position = player.position, durationMs = player.durationMs,
                    onPlayPause = { togglePlayPause() }, onNext = { controller?.seekToNextMediaItem() },
                    onExpand = { showNowPlaying = true }, controlsLocked = controlsLocked, onBlockedControl = showHostOnlyNotice,
                    hazeState = hazeState, onHeightChanged = { floatingBarsHeight.intValue = it },
                    notices = { QueueActionNoticeHost(queueNotice) },
                    showTabs = !musicRail,
                    search = musicSearch,
                    modifier = Modifier.align(Alignment.BottomCenter).widthIn(max = if (musicRail) MUSIC_RAIL_PLAYER_MAX_WIDTH else FLOATING_BAR_MAX_WIDTH).fillMaxWidth(),
                )
            }
            }

        }

        // The player: a layer over the window that grows out of the mini capsule.
        playerSong?.let { song ->
            com.cosmotune.ui.shell.CosmoPlayerOverlay(open = showNowPlaying, onDismiss = { showNowPlaying = false }, shell = cosmoShell) { _, _ -> nowPlaying(song) }
        }

        // ---- Replay stories ----
        // Mounted out here rather than inside the pane above, because a story
        // covers the window: on a tablet the page is only the left half of the
        // row, and a story laid out inside it would run alongside the player
        // instead of over it.
        replayStory?.let { start ->
            replay.summary?.takeUnless { it.isEmpty }?.let { summary ->
                ReplayStories(
                    summary = summary,
                    start = start,
                    onClose = { replayStory = null },
                    onShare = { card ->
                        replaySharePage = card
                        showReplayShare = true
                    },
                    paused = showReplayShare,
                )
            }
        }

        // ---- Share the Replay ----
        if (showReplayShare) {
            replay.summary?.takeUnless { it.isEmpty }?.let { summary ->
                // Straight to full height, on the Orbit sheet: the sheet is a picture and two buttons, and half-open it showed the
                // picture with both buttons below the fold.
                com.cosmotune.music.ui.components.OrbitSheetHost(onDismiss = { showReplayShare = false }) {
                    ReplayShareSheet(
                        summary = summary,
                        holder = account?.name.orEmpty(),
                        memberSince = replay.memberSince,
                        page = replaySharePage,
                        onDismiss = { showReplayShare = false },
                    )
                }
            }
        }

        // ---- Album / playlist detail ----
        // ---- Long-press track actions ----
        // One body for both presentations of the track menu: the sheet the â‹®
        // and the player open, and the popup a held row lifts into. Every
        // callback below is the same in either; only the frame differs.
        val songMenuBody: @Composable (Song, SongActionsPresentation) -> Unit = { song, presentation ->
            // Set by whoever opened it â€” see [menuFromPlayer]. It cannot be
            // read off the player's own visibility any more, because on a
            // tablet the player is visible whatever the menu was opened from.
            val fromPlayer = menuFromPlayer
            // Outlives the sheet, which closes as soon as Share is tapped.
            val shareScope = viewModel.viewModelScope
            val share: () -> Unit = {
                fun send(shared: String) {
                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shared)
                    }
                    context.startActivity(Intent.createChooser(sendIntent, song.title))
                }
                val plain = "${song.title} — ${song.artist}\nShared from Cosmotune"
                // A song from the listener's own Subsonic server: the server makes a public link that plays it.
                val server = com.cosmotune.music.data.sources.SourceRegistry.parseTrackKey(song.videoId)
                    ?.let { (configId, _) -> com.cosmotune.music.data.sources.SourceRegistry.instance(configId) as? com.cosmotune.music.data.sources.SubsonicSource }
                    ?.catalogue
                when {
                    server != null -> shareScope.launch {
                        runCatching { server.shareText(song) }
                            .onSuccess { send(it ?: plain) }
                            .onFailure {
                                android.widget.Toast.makeText(context, it.message ?: "Your server didn't make a link", android.widget.Toast.LENGTH_LONG).show()
                                send(plain)
                            }
                    }
                    com.cosmotune.providers.SourceLibraryStore.ownsTrack(song.videoId) || song.localUri != null || song.localPath != null -> send(plain)
                    else -> send("https://music.youtube.com/watch?v=${song.videoId}")
                }
                songActions = null
            }
            // Navigating has to take the player down with the sheet, or the
            // page it opens lands behind a still-covering player.
            // The track's cover stands in for an album's, but never for an
            // artist's picture â€” that page loads its own.
            val openPage: (String, String, String, BrowseType) -> Unit = { id, title, sub, type ->
                songActions = null
                dismissPlayer()
                val art = song.thumbnailUrl.takeUnless { type == BrowseType.ARTIST }
                viewModel.openDetail(id, title, sub, art, type)
            }
            // Video vs audio, moved here from the player's own controls: it is
            // the same kind of choice as Revert to original / Upgrade
            // quality just above it â€” which recording is playing â€” so it now
            // sits in the same list rather than as a control of its own.
            //
            // Mirrors what the pill used to compute, keyed to this sheet's
            // own [song] rather than a `nowPlaying` lambda parameter: an
            // in-flight optimistic swap is still read off [optimisticVersionSong]
            // so a menu opened mid-switch describes the version actually
            // becoming current, not the one about to be left.
            val versionEffectiveSong = optimisticVersionSong?.takeIf {
                it.videoId == convertedAudioId || it.videoId == convertedVideoId || it.videoId == keepVideoId ||
                    it.videoId == YtMusicRepository.cachedAudioVersion(song.videoId)?.videoId ||
                    it.videoId == YtMusicRepository.cachedVideoVersion(song.videoId)?.videoId
            } ?: song
            fun versionAlignmentPending(targetId: String): Boolean =
                AppSettings.smartVersionAlignment.value &&
                    VersionAudioAligner.getCachedOffsetMs(song.videoId, targetId) == null
            val menuIsAudioVersion = if (optimisticVersionSong != null) {
                !optimisticVersionSong!!.isVideo
            } else {
                !song.isVideo && convertedVideoId != song.videoId
            }
            val onToggleVersion: (() -> Unit)? = if (fromPlayer &&
                hasAlternateVersion &&
                !switchingAudioVersion &&
                controller?.currentMediaItem?.mediaId == song.videoId
            ) {
                {
                    songActions = null
                    val c = controller
                    val original = convertedFromVideo
                    val originalAudio = convertedFromAudio
                    when {
                        c == null -> Unit
                        original != null && (
                            convertedAudioId == song.videoId ||
                                convertedAudioId == versionEffectiveSong.videoId ||
                                convertedAudioId == optimisticVersionSong?.videoId
                            ) -> {
                            keepVideoId = original.videoId
                            convertedFromVideo = null
                            convertedAudioId = null
                            if (!versionAlignmentPending(original.videoId)) optimisticVersionSong = original
                            c.swapToVersion(original)
                        }
                        originalAudio != null && (
                            convertedVideoId == song.videoId ||
                                convertedVideoId == versionEffectiveSong.videoId ||
                                convertedVideoId == optimisticVersionSong?.videoId
                            ) -> {
                            convertedFromAudio = null
                            convertedVideoId = null
                            if (!versionAlignmentPending(originalAudio.videoId)) optimisticVersionSong = originalAudio
                            c.swapToVersion(originalAudio)
                        }
                        versionEffectiveSong.isVideo || song.isVideo -> {
                            val cached = YtMusicRepository.cachedAudioVersion(song.videoId)
                                ?: YtMusicRepository.cachedAudioVersion(versionEffectiveSong.videoId)
                            if (cached != null && cached.videoId != song.videoId &&
                                !versionAlignmentPending(cached.videoId)
                            ) {
                                optimisticVersionSong = cached.copy(
                                    isVideoOrigin = true,
                                    queueTier = song.queueTier,
                                    queueEntryId = song.queueEntryId,
                                    radioName = song.radioName,
                                    playbackSource = song.playbackSource,
                                    playbackSourceType = song.playbackSourceType,
                                    playbackSourceId = song.playbackSourceId,
                                )
                            }
                            scope.launch { switchToMusicOnly(song, pauseWhileResolving = false) }
                        }
                        else -> {
                            val cached = YtMusicRepository.cachedVideoVersion(song.videoId)
                                ?: YtMusicRepository.cachedVideoVersion(versionEffectiveSong.videoId)
                            if (cached != null && cached.videoId != song.videoId &&
                                !versionAlignmentPending(cached.videoId)
                            ) {
                                optimisticVersionSong = cached.copy(
                                    queueTier = song.queueTier,
                                    queueEntryId = song.queueEntryId,
                                    radioName = song.radioName,
                                    playbackSource = song.playbackSource,
                                    playbackSourceType = song.playbackSourceType,
                                    playbackSourceId = song.playbackSourceId,
                                )
                            }
                            scope.launch { switchToVideo(song, pauseWhileResolving = false) }
                        }
                    }
                }
            } else {
                null
            }
            // The library toggle needs tokens only YouTube can mint, and the
            // rating it comes back with is more authoritative than anything
            // the library feed knew â€” so the menu asks as it opens.
            LaunchedEffect(song.videoId) {
                com.cosmotune.providers.ProviderHub.remember(song)
                viewModel.loadSongMenu(song.videoId)
            }
            // "Remove from this playlist" is only a sentence on a playlist
            // page the account can actually edit, and only for a row that
            // carries the per-entry id a removal is expressed in.
            val editable = viewModel.editablePlaylist(detail?.browseId)
                ?.takeIf { !fromPlayer && song.setVideoId != null }
            SongActionsSheet(
                song = song,
                presentation = presentation,
                signedIn = signedIn,
                likeStatus = likeStatuses[song.videoId] ?: LikeStatus.INDIFFERENT,
                onPlayNext = { playNext(song); songActions = null },
                onAddToQueue = { addToQueue(song); songActions = null },
                onStartRadio = { startRadio(song); songActions = null },
                // Stays open: the row it replaces itself with is the
                // progress, and closing the sheet would hide the only
                // answer to "did that work?".
                onDownload = { downloadSong(song) },
                // The other direction: a device file going up to the
                // server. Closed first, unlike a download â€” progress and
                // the summary notice live outside the sheet.
                onUploadToWebDav =
                    if (com.cosmotune.music.data.webdav.WebDavConfig.isConfigured(webdavUrl) &&
                        com.cosmotune.music.data.webdav.WebDavUploads.isUploadable(song)
                    ) {
                        {
                            songActions = null
                            uploadToWebDav(listOf(song))
                        }
                    } else {
                        null
                    },
                // The sheet stays up for a rating: it shows the new state
                // in place, and people often thumb a song and then queue it.
                onToggleLike = { viewModel.toggleLike(song.videoId, song) },
                onToggleDislike = {
                    val previousStatus = viewModel.toggleDislike(song.videoId, song)
                    if (
                        previousStatus != null &&
                        shouldSkipAfterDislike(
                            previousStatus = previousStatus,
                            targetVideoId = song.videoId,
                            currentVideoId = player.song?.videoId,
                        )
                    ) {
                        controller?.seekToNextMediaItem()
                    }
                },
                onAddToPlaylist = {
                    songActions = null
                    viewModel.loadPlaylists()
                    playlistTarget = song
                },
                onRemoveFromPlaylist = editable?.let {
                    {
                        songActions = null
                        viewModel.removeFromPlaylist(it.browseId, song)
                    }
                } ?: detail?.browseId
                    ?.takeIf { !fromPlayer && com.cosmotune.music.data.spotify.LocalPlaylistStore.getPlaylist(it)?.songs?.any { s -> s.videoId == song.videoId } == true }
                    ?.let { id ->
                        {
                            songActions = null
                            com.cosmotune.music.data.spotify.LocalPlaylistStore.removeSong(id, song.videoId)
                            viewModel.reloadLocalDetail(id)
                        }
                    },
                onOpenAlbum = { id ->
                    openPage(
                        id,
                        song.albumName ?: song.title,
                        song.artist,
                        BrowseType.ALBUM,
                    )
                },
                onOpenArtist = { id ->
                    openPage(id, song.artist, context.getString(R.string.artist), BrowseType.ARTIST)
                },
                // Only the player's copy of a track is ever missing these
                // and backfilling â€” a row opened from a list already has
                // whatever ids it's ever going to have.
                resolvingLinks = fromPlayer && linksLoading,
                showSleepTimer = fromPlayer,
                // Offered for every playing track with a YouTube upload
                // behind it, not only for one an upgrade visibly swapped:
                // a source ranked above YouTube can be playing its own
                // idea of the song from the first second, and a wrong
                // match sounds like a wrong match whether or not anything
                // announced itself. See [Song.hasYouTubeOriginal].
                onRollbackToOriginal = if (fromPlayer &&
                    song.hasYouTubeOriginal() &&
                    // Nothing to revert *from*: the listener is hearing a
                    // file they saved, not a stream anything chose.
                    song.localUri == null &&
                    // Already there, and the menu says so with the row
                    // below instead.
                    song.videoId !in pinnedToOriginal &&
                    // And the same for a track that got back here without
                    // the listener asking: an upgrade that failed to prove
                    // itself is reverted automatically and pins nothing, so
                    // this row was being offered for a track already on
                    // YouTube's own stream, where it does nothing.
                    !playingYouTubesOwn(song.videoId, controller) &&
                    controller?.currentMediaItem?.mediaId == song.videoId
                ) {
                    {
                        controller?.revertToOriginal()
                        songActions = null
                    }
                } else {
                    null
                },
                // The way back, and for a pinned track the only one: it is
                // held off the automatic search on purpose, so nothing but
                // this will ever offer it a better copy again. Also shown
                // for a track whose upgrade failed and was reverted, which
                // is likewise sitting on YouTube's own stream with nothing
                // due to look at it again â€” [QualityUpgrade.refuseUpgrades]
                // takes a broken track off the automatic path for the rest
                // of the session, and `askByHand` is what clears that.
                onUpgradeQuality = if (fromPlayer &&
                    (
                        song.videoId in pinnedToOriginal ||
                            playingYouTubesOwn(song.videoId, controller)
                        ) &&
                    // A track playing off a file the listener saved is not
                    // playing a stream anything could upgrade â€” the pin on
                    // it is only waiting for the day it is streamed again.
                    song.localUri == null &&
                    controller?.currentMediaItem?.mediaId == song.videoId
                ) {
                    {
                        controller.upgradeQuality()
                        songActions = null
                    }
                } else {
                    null
                },
                upgradeQualityInProgress = fromPlayer && song.videoId in qualityUpgradesInFlight,
                onToggleAudioVersion = onToggleVersion,
                isAudioVersion = menuIsAudioVersion,
                // Hidden outright when there's no real YouTube id behind
                // this row to build a link from â€” SongActionsSheet already
                // drops it for a local file via `isOffline`, this catches
                // the rest.
                onShare = share.takeIf { song.videoId.isNotBlank() },
                onSongInfo = { songActions = null; com.cosmotune.ui.sheets.SongInfo.open(song) }.takeIf { song.videoId.isNotBlank() },
                onCopyLog = if (fromPlayer) {
                    {
                        songActions = null
                        scope.launch {
                            val text = TrackLog.forTrack(song, NerdStats.current.value)
                            clipboard.setText(AnnotatedString(text))
                            // The line count, not just "copied": it is the
                            // one thing the system's own paste confirmation
                            // doesn't say, and an empty log is a real
                            // outcome worth seeing rather than a silent one.
                            Toast.makeText(
                                context,
                                context.resources.getQuantityString(
                                    R.plurals.log_copied_line_count,
                                    text.lineSequence().count(),
                                    text.lineSequence().count(),
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                } else {
                    null
                },
                onLyricsOffset = if (fromPlayer) {
                    {
                        songActions = null
                        showLyricsOffset = true
                    }
                } else {
                    null
                },
            )
        }
        songActions?.takeIf { songMenuOrigin == null }?.let { song ->
            ModalBottomSheet(
                onDismissRequest = { songActions = null },
                // The sheet paints itself in the track's own colours, corners
                // and drag handle included â€” see SongActionsSheet.
                containerColor = Color.Transparent,
                dragHandle = null,
                scrimColor = com.cosmotune.ui.sheets.cosmoSheetScrim(),
            ) {
                songMenuBody(song, SongActionsPresentation.Sheet)
            }
        }
        // Drawn over everything, tab bar and mini player included, and kept
        // composed through its own exit â€” so it is not gated on songActions.
        HeldContextMenu(
            item = songActions,
            held = songMenuOrigin,
            hazeState = hazeState,
            onDismiss = { songActions = null },
            // Tapping the lifted track opens its album, as Apple Music's does.
            onPreviewClick = { song ->
                song.albumId?.let { id ->
                    songActions = null
                    viewModel.openDetail(id, song.albumName ?: song.title, song.artist, song.thumbnailUrl, BrowseType.ALBUM)
                }
            },
        ) { song ->
            songMenuBody(song, SongActionsPresentation.Menu)
        }
        // A closed menu forgets where it was held, so whatever opens it next
        // â€” the â‹®, the player â€” starts from the sheet.
        LaunchedEffect(songActions == null) {
            if (songActions == null) songMenuOrigin = null
        }

        // ---- Download manager ----
        // The batch view of what the top-bar indicator is counting. Dismissing
        // it is what marks the batch seen, and marking it on the way *out*
        // rather than on the way in is deliberate: it is the outcome the user is
        // signing off on, and while the sheet is up there may not be one yet.
        if (showDownloadManager) {
            val closeDownloadManager = {
                showDownloadManager = false
                DownloadSession.markSeen()
            }
            BackHandler(onBack = closeDownloadManager)
            com.cosmotune.music.ui.components.OrbitSheetHost(onDismiss = closeDownloadManager) {
                DownloadManagerSheet(onDismiss = closeDownloadManager)
            }
        }

        // ---- Add to playlist / new playlist ----
        // One sheet for both, because they are one decision: the list of
        // playlists with a way to make another. `creatingPlaylist` opens it
        // straight onto the form, which is what the Library tile means.
        if (playlistTarget != null || creatingPlaylist || playlistRelease != null) {
            val target = playlistTarget
            val release = playlistRelease.takeIf { target == null }
            val dismiss = {
                playlistTarget = null
                playlistRelease = null
                creatingPlaylist = false
            }
            com.cosmotune.ui.sheets.SurfaceSheetSwitch(
                onDismissRequest = dismiss,
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                PlaylistPickerSheet(
                    playlists = playlists,
                    loading = playlistsLoading,
                    song = target,
                    release = release?.first,
                    startCreating = target == null && release == null,
                    onAdd = { picked ->
                        release?.let { (_, songs) ->
                            viewModel.addAllToPlaylists(picked, songs) { added, alreadyThere, failed ->
                                showQueueNotice(
                                    when {
                                        added > 0 -> "Added to ${if (added == 1) "1 playlist" else "$added playlists"}"
                                        alreadyThere > 0 && failed == 0 -> "Already in ${if (alreadyThere == 1) "that playlist" else "those playlists"}"
                                        else -> context.getString(R.string.failed)
                                    },
                                )
                            }
                        }
                        target?.let { song ->
                            viewModel.addToPlaylists(picked, song) { added, alreadyThere, failed ->
                                // One line for the whole batch, saying the
                                // outcome that matters most: what went in, else
                                // that it was all there already, else that it
                                // didn't work.
                                showQueueNotice(
                                    when {
                                        added > 1 -> context.resources.getQuantityString(
                                            R.plurals.added_to_playlists_notice, added, added,
                                        )
                                        added == 1 -> context.getString(R.string.song_added_to_playlist)
                                        alreadyThere > 0 && failed == 0 ->
                                            context.getString(R.string.song_already_in_playlist)
                                        else -> context.getString(R.string.failed)
                                    },
                                )
                            }
                        }
                        dismiss()
                    },
                    onCreate = { title, privacy ->
                        viewModel.createPlaylist(title, privacy, target, release?.second ?: listOfNotNull(target))
                        dismiss()
                    },
                )
            }
        }

        if (manageLgTv || pairLgTv != null) {
            val resumeLg: (com.cosmotune.music.data.model.Song, Long) -> Unit = { song, position ->
                if (!refusedByHost()) {
                    playRequestGeneration++
                    activeRadioSeed = null
                    scope.launch {
                        val session = controller
                        if (session != null) session.playSongs(listOf(song), 0, position)
                        else showQueueNotice("The player is still starting. Try again shortly.")
                    }
                }
            }
            if (manageLgTv) {
                com.cosmotune.music.ui.LgConnectionDialog(lgOwner, hazeState, resumeLg) { manageLgTv = false }
            } else pairLgTv?.let { link ->
                androidx.compose.runtime.key(link, lgOwner) {
                    com.cosmotune.music.ui.LgTvLibraryDialog(
                        link, lgOwner, player.song, { player.position.positionMs to player.durationMs },
                        listeningLibraryPage?.likedSongs.orEmpty(), localPlaylists, hazeState,
                        onResume = resumeLg, onDone = { pairLgTv = null },
                    )
                }
            }
        }
        computerSignIn?.let { link ->
            com.cosmotune.music.ui.ComputerSignInDialog(link, hazeState = hazeState, onDone = { computerSignIn = null })
        }
        if (showSpotifyImportDialog || sharedPlaylistLink != null) {
            androidx.compose.runtime.key(sharedPlaylistLink) {
                SpotifyImportAlert(
                    hazeState = hazeState,
                    initialLink = sharedPlaylistLink,
                    onImported = { title, songs ->
                        val playlist = com.cosmotune.music.data.spotify.LocalPlaylistStore.savePlaylist(title, songs)
                        showQueueNotice(context.getString(R.string.spotify_import_done, playlist.title))
                        viewModel.openDetail(playlist.browseId, playlist.title, "${songs.size} songs", songs.firstOrNull()?.thumbnailUrl)
                    },
                    onDismiss = {
                        sharedPlaylistLink = null
                        showSpotifyImportDialog = false
                    },
                )
            }
        }

        // Song info, asked for from a song's menu (its credits are looked up as it opens).
        com.cosmotune.ui.sheets.SongInfoHost()

        // ---- Album / playlist actions ----
        // Opened by holding a card on any tab, or from the release page's own
        // overflow. What a track's long-press menu is to one song, this is to
        // the whole release â€” the queue rows above all.
        // One body for the sheet and the popup alike â€” see songMenuBody.
        val browseMenuBody: @Composable (BrowseTarget, SongActionsPresentation) -> Unit = { target, presentation ->
            // Every row here closes the menu first: the tracks may still have to
            // be fetched, and leaving the sheet up over a request nothing on it
            // reports on reads as a tap that didn't land.
            val act: ((List<Song>) -> Unit) -> () -> Unit = { action ->
                {
                    browseActions = null
                    withBrowseSongs(target, action)
                }
            }
            // Whose playlist this is, asked here rather than carried in by
            // whatever opened the sheet.
            //
            // Only the playlist's own page states it (see
            // InnertubeParser.parsePlaylistOwned), so a card has to send for the
            // answer and the sheet is already up by the time it lands â€” hence
            // read as state rather than settled once when the target was built.
            // Rename and Delete are absent until the answer says they apply, so
            // the sheet's worst moment is a beat without them on the user's own
            // playlist, rather than offering to delete a stranger's.
            LaunchedEffect(target.browseId) {
                viewModel.resolvePlaylistOwnership(target.browseId)
            }
            // Spelt out here rather than left to MainViewModel.editablePlaylist,
            // which is the same rule over the same two lists: that reads them as
            // plain values, which is right for a click handler and invisible to
            // Compose. Both are read from collected state so this sheet actually
            // recomposes when the answer arrives.
            val ownedPlaylists by viewModel.playlistOwned.collectAsStateWithLifecycle()
            val playlist = target.browseId
                ?.takeIf { signedIn && ownedPlaylists[it] == true }
                ?.let { id -> playlists.firstOrNull { it.browseId == id } }
            val remote = target.browseId?.startsWith("local:") == false
            // A playlist imported onto the device (Spotify while signed out, or one YouTube refused): renamed and deleted here.
            val imported = target.browseId?.let { com.cosmotune.music.data.spotify.LocalPlaylistStore.getPlaylist(it) }
            val pickedCovers = com.cosmotune.ui.covers.rememberPlaylistCovers()
            val pinnedPlaylists by AppSettings.pinnedPlaylists.collectAsStateWithLifecycle()
            val pinnableId = target.browseId?.takeIf { target.type == BrowseType.PLAYLIST }
            BrowseActionsSheet(
                // The live answer, not the one the target was built with.
                target = target.copy(playlist = playlist ?: imported?.let { com.cosmotune.music.data.model.UserPlaylist(it.id, it.title, target.subtitle, target.thumbnailUrl) }),
                presentation = presentation,
                onRenameInSheet = {
                    browseRenameInSheet = true
                    browseMenuOrigin = null
                },
                startRenaming = browseRenameInSheet,
                onPlayNext = act(playSongsNext),
                onAddToQueue = act(addSongsToQueue),
                onAddToPlaylists = act { songs ->
                    viewModel.loadPlaylists()
                    playlistRelease = com.cosmotune.music.ui.components.PickerRelease(target.title, target.subtitle, target.thumbnailUrl) to songs
                }.takeIf { signedIn && remote && (target.type == BrowseType.ALBUM || target.type == BrowseType.PLAYLIST) },
                onPlay = act { songs -> play(songs, 0) }.takeIf { target.fromCard },
                onShuffle = act { songs ->
                    // As on a release page: shuffle goes on before the queue
                    // is built, so it is built shuffled rather than played
                    // out of order.
                    QueueShuffle.enableForNextQueue()
                    play(songs, songs.indices.random())
                }.takeIf { target.fromCard },
                onOpen = target.browseId
                    ?.takeIf { target.fromCard }
                    ?.let { id ->
                        {
                            browseActions = null
                            viewModel.openDetail(
                                browseId = id,
                                title = target.title,
                                subtitle = target.subtitle,
                                thumbnailUrl = target.thumbnailUrl,
                                type = target.type,
                            )
                        }
                    },
                // The one place a whole release is asked for, from a card and
                // from the release's own page alike â€” its header spends that
                // spot on the search now. Nothing on this device needs
                // fetching to be on it, so a local page is the exception.
                // What the target carries that the tracks don't is the
                // release's own name and cover, which is exactly what the
                // record wants.
                onDownloadAll = act { songs ->
                    startDownload(
                        songs,
                        target.browseId
                            ?.takeIf { target.type != BrowseType.ARTIST }
                            ?.let { id ->
                                DownloadTarget(
                                    id = id,
                                    title = target.title,
                                    subtitle = target.subtitle,
                                    // A picked cover is a file on this device only; the download keeps YouTube Music's.
                                    thumbnailUrl = com.cosmotune.music.data.covers.PlaylistCoverRules.portable(target.thumbnailUrl),
                                    playlist = target.type == BrowseType.PLAYLIST,
                                )
                            },
                    )
                }.takeIf { remote },
                // The same link a share off YouTube Music's own overflow
                // gives â€” built from the browse id rather than fetched,
                // since nothing about it depends on the tracks or the
                // account. Left off an artist card (Share there is a
                // channel link, not a release, and nobody asked for it)
                // and off anything with no real browse id behind it.
                onShare = target.browseId
                    ?.takeIf { remote && (target.type == BrowseType.ALBUM || target.type == BrowseType.PLAYLIST) }
                    ?.let { id ->
                        {
                            fun send(text: String) {
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                context.startActivity(Intent.createChooser(sendIntent, target.title))
                            }
                            val sourcePage = com.cosmotune.providers.ProviderBrowseKey.parse(id)
                            val server = sourcePage?.let { com.cosmotune.music.data.sources.SourceRegistry.instance(it.provider) as? com.cosmotune.music.data.sources.SubsonicSource }?.catalogue
                            val plain = "${target.title}\nShared from Cosmotune"
                            when {
                                // An album on the listener's own Subsonic server: the server makes a public link that plays it.
                                sourcePage != null && server != null -> viewModel.viewModelScope.launch {
                                    runCatching { server.shareText(sourcePage, target.title) }
                                        .onSuccess { send(it ?: plain) }
                                        .onFailure {
                                            Toast.makeText(context, it.message ?: "Your server didn't make a link", Toast.LENGTH_LONG).show()
                                            send(plain)
                                        }
                                }
                                sourcePage != null -> send(plain)
                                target.type == BrowseType.PLAYLIST -> send("https://music.youtube.com/playlist?list=${id.removePrefix("VL")}")
                                else -> send("https://music.youtube.com/browse/$id")
                            }
                            browseActions = null
                        }
                    },
                isPinned = pinnableId != null && pinnableId in pinnedPlaylists,
                onTogglePin = pinnableId?.let { id ->
                    {
                        val nowPinned = AppSettings.togglePinnedPlaylist(id)
                        if (!nowPinned && id !in pinnedPlaylists) {
                            Toast.makeText(
                                context,
                                context.getString(
                                    R.string.pinned_playlist_limit,
                                    AppSettings.MAX_PINNED_PLAYLISTS,
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                        browseActions = null
                    }
                },
                onRename = playlist?.let { p ->
                    { name: String ->
                        browseActions = null
                        viewModel.renamePlaylist(p, name)
                    }
                } ?: imported?.let { lp ->
                    { name: String ->
                        browseActions = null
                        com.cosmotune.music.data.spotify.LocalPlaylistStore.renamePlaylist(lp.id, name.trim())
                        if (detail?.browseId == lp.browseId) viewModel.reloadLocalDetail(lp.browseId)
                    }
                },
                onChangeCover = playlist?.let { p ->
                    {
                        browseActions = null
                        openCoverPicker(com.cosmotune.ui.covers.PlaylistCoverRequest(p.browseId, target.title, target.songs, target.thumbnailUrl))
                    }
                },
                onUseAutomaticCover = playlist
                    ?.takeIf { com.cosmotune.music.data.covers.PlaylistCoverRules.hasCustom(pickedCovers, it.browseId) }
                    ?.let { p ->
                        {
                            browseActions = null
                            com.cosmotune.music.data.covers.PlaylistCovers.clearSoon(p.browseId)
                        }
                    },
                onReorder = playlist?.let { p ->
                    {
                        browseActions = null
                        reorderTarget = p
                        reorderEntries = UiState.Loading
                        reorderSaving = false
                        viewModel.loadPlaylistEntries(p) { result ->
                            if (reorderTarget != p) return@loadPlaylistEntries
                            reorderEntries = result.fold(
                                onSuccess = { UiState.Success(it) },
                                onFailure = { UiState.Error(context.getString(R.string.failed)) },
                            )
                        }
                    }
                },
                onDelete = playlist?.let { p ->
                    {
                        browseActions = null
                        viewModel.deletePlaylist(p)
                    }
                } ?: imported?.let { lp ->
                    {
                        browseActions = null
                        com.cosmotune.music.data.spotify.LocalPlaylistStore.deletePlaylist(lp.id)
                        if (detail?.browseId == lp.browseId) viewModel.closeDetail()
                    }
                },
                onDeleteDownload = target.downloadId?.let { id ->
                    {
                        browseActions = null
                        scope.launch { Downloads.deleteCollection(context, id) }
                    }
                },
                // A device playlist and the YouTube Music account (signed in only): save it there, or keep the two the same.
                onSaveToYouTubeMusic = imported?.takeIf { signedIn && it.link == null && it.songs.any { s -> com.cosmotune.music.data.ytsync.YtPlaylistMirrorRunner.isYouTubeIdPublic(s.videoId) } }?.let { lp ->
                    {
                        browseActions = null
                        scope.launch {
                            val saved = com.cosmotune.music.data.ytsync.YtPlaylistMirrorRunner.saveToYouTubeMusic(lp)
                            showQueueNotice(context.getString(if (saved) R.string.saved_and_kept_in_sync_youtube_music else R.string.failed))
                        }
                    }
                },
                keepInSync = imported?.link?.takeIf { signedIn }?.enabled,
                syncProblem = imported?.id?.let { it in syncFailures } == true,
                onKeepInSync = imported?.takeIf { signedIn && it.link != null }?.let { lp ->
                    { on ->
                        scope.launch { com.cosmotune.music.data.ytsync.YtPlaylistMirrorRunner.setEnabled(lp.id, on) }
                        browseActions = null
                    }
                },
            )
        }
        browseActions?.takeIf { browseMenuOrigin == null }?.let { target ->
            com.cosmotune.ui.sheets.SurfaceSheetSwitch(
                onDismissRequest = { browseActions = null },
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                browseMenuBody(target, SongActionsPresentation.Sheet)
            }
        }
        HeldContextMenu(
            item = browseActions,
            held = browseMenuOrigin,
            hazeState = hazeState,
            onDismiss = { browseActions = null },
            // Tapping the lifted card opens it, as a tap on it in the list
            // would have. Not for a Local Music grouping, which has no page.
            onPreviewClick = { target ->
                target.browseId?.let { id ->
                    browseActions = null
                    viewModel.openDetail(
                        browseId = id,
                        title = target.title,
                        subtitle = target.subtitle,
                        thumbnailUrl = target.thumbnailUrl,
                        type = target.type,
                    )
                }
            },
        ) { target ->
            browseMenuBody(target, SongActionsPresentation.Menu)
        }
        LaunchedEffect(browseActions == null) {
            if (browseActions == null) {
                browseMenuOrigin = null
                browseRenameInSheet = false
            }
        }
        // ---- The cover picker of one of the account's own playlists ----
        coverRequest?.let { request ->
            com.cosmotune.ui.covers.PlaylistCoverDialog(
                browseId = request.browseId,
                title = request.title,
                songs = request.songs,
                automatic = request.automatic,
                onDismiss = { coverRequest = null },
            )
        }

        // ---- The reorder sheet, the sign-ins, the update sheets and the alerts over everything: PhoneRootDialogs ----
        com.cosmotune.music.ui.PhoneRootDialogs(
            dialogs = rootDialogs,
            hazeState = hazeState,
            viewModel = viewModel,
            scope = scope,
            googleAccounts = googleAccounts,
            activeAccountId = activeAccountId,
            activeProfileId = activeProfileId,
            listenBrainzToken = listenBrainzToken,
            detailBrowseId = detail?.browseId,
            songSort = songSort,
            showUpdateDialog = showUpdateDialog,
            onShowUpdateDialogChange = { showUpdateDialog = it },
            updateNotice = updateNotice,
            roomLauncher = roomLauncher,
            showQueueNotice = showQueueNotice,
            onOpenLibrary = { selectedTab = 2 },
            onOpenSettings = { showSettings = true },
        )

    }
}

private fun tween(durationMillis: Int) =
    androidx.compose.animation.core.tween<Float>(durationMillis)

@Composable
private fun LibrarySort.localizedLabel(): String = when (this) {
    LibrarySort.DEFAULT -> stringResource(R.string.sort_default)
    LibrarySort.TITLE_ASC -> stringResource(R.string.sort_title_ascending)
    LibrarySort.TITLE_DESC -> stringResource(R.string.sort_title_descending)
}

/**
 * Whether this page id is one of the two device folders â€” `local:downloads` and
 * `local:all`, the tabbed Songs / Artists / Albums view.
 *
 * Asked rather than `startsWith("local:")` because that prefix now covers two
 * unlike pages: a folder, and one downloaded playlist, which is a plain track
 * listing under its own cover and wants the same chrome every other release page
 * gets. See [Downloads.PLAYLIST_PREFIX] for why they share a namespace at all.
 */
private fun String?.isDeviceFolder(): Boolean =
    this != null && startsWith("local:") && !startsWith(Downloads.PLAYLIST_PREFIX)

/**
 * Whether [videoId] is the track playing, and is known to be playing YouTube's
 * own copy â€” which decides whether the player menu leads with "Revert to
 * original" or with "Upgrade quality".
 *
 * See [QualityUpgrade.isKnownToBePlayingYouTubesOwn] for why "known" is doing
 * real work here: an unresolved track playing off the disk cache answers false,
 * and keeps the revert on offer.
 */
private fun playingYouTubesOwn(videoId: String, controller: MediaController?): Boolean {
    val item = controller?.currentMediaItem?.takeIf { it.mediaId == videoId } ?: return false
    return QualityUpgrade.isKnownToBePlayingYouTubesOwn(
        videoId,
        item.localConfiguration?.uri?.let(QualityUpgrade::cacheTag),
    )
}

/** `M:SS`/`H:MM:SS`, the same shape [String?.durationMillis] parses back. */
private fun formatDurationText(ms: Long): String {
    val totalSeconds = ms / 1000
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return "%d:%02d".format(Locale.ROOT, minutes, seconds)
}

/**
 * How far short of the end a seek is allowed to land.
 *
 * Seeking to the final millisecond is indistinguishable from the track running
 * out, so it starts the next song â€” which is not what anyone dragging to the end
 * of the bar, or tapping the last line of a lyric, is asking for. A second back
 * from the end plays the outro instead.
 */
private const val SEEK_END_GUARD_MS = 1_000L

/**
 * How far a detail page scrolls before its title moves up into the bar.
 *
 * Roughly the height of the sleeve and the credit stacked above the Play pair,
 * so the two titles hand over as the header one leaves rather than sitting on
 * screen together. The bar cross-fades over 220ms, which absorbs the difference
 * between that estimate and a particular page's real header.
 */
private val DETAIL_TITLE_DROP = 320.dp

private const val TAB_HOME = 0
private const val TAB_EXPLORE = 1
private const val TAB_LIBRARY = 2
private const val TAB_SEARCH = 3

/** Appended, so the numbers a saved state holds keep their meaning. */
private const val TAB_RELEASES = 4

/** The dock, in its order (DESIGN_SYSTEM.md 5.2). */
private val MUSIC_DOCK = listOf(TAB_HOME, TAB_EXPLORE, TAB_RELEASES, TAB_LIBRARY)

/** How wide the mini player may run along the foot of a page beside the rail. */
private val MUSIC_RAIL_PLAYER_MAX_WIDTH = 760.dp

/**
 * What a tab's key is prefixed with in the content switcher above.
 *
 * The index is read back off it there rather than off `selectedTab`, so the
 * prefix has to be the one thing both the writing and the reading agree on.
 */
private const val TAB_KEY = "tab:"

/** The active saved profile as an [com.cosmotune.music.data.model.Account], for when YouTube's account menu has not answered. */
internal fun signedInProfileAccount(
    accounts: List<com.cosmotune.music.auth.GoogleAccountSession>, accountId: String?, profileId: String?,
): com.cosmotune.music.data.model.Account? {
    val login = accounts.firstOrNull { it.accountId == accountId } ?: accounts.firstOrNull() ?: return null
    val profile = login.profiles.firstOrNull { it.profileId == (profileId ?: login.activeProfileId) } ?: login.profiles.firstOrNull()
    val name = profile?.name?.takeIf { it.isNotBlank() } ?: login.name.takeIf { it.isNotBlank() } ?: return null
    return com.cosmotune.music.data.model.Account(name, profile?.handle?.takeIf { it.isNotBlank() } ?: login.email, profile?.avatar)
}
