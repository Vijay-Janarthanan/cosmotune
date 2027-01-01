/*
 * Source: FORK.md companion source record TV-0036
 * Adaptations recorded in tv/UPSTREAM_IMPORT.json; authors credited in NOTICE.md.
 */
package com.cosmotune.music.ui.tv

import com.cosmotune.music.playback.rememberLivePlayhead
import androidx.activity.compose.BackHandler
import com.cosmotune.ui.settings.LocalOpenCommonSettings
import com.cosmotune.ui.settings.SettingsCategory
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.media3.session.MediaController
import com.cosmotune.music.R
import com.cosmotune.music.data.AppUpdateChecker
import com.cosmotune.music.data.model.BrowseType
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.settings.TvSettings
import com.cosmotune.music.playback.PlayerState
import com.cosmotune.music.playback.playSongs
import kotlinx.coroutines.launch
import com.cosmotune.music.ui.MainViewModel
import com.cosmotune.music.ui.tv.components.LocalTvChrome
import com.cosmotune.music.ui.tv.components.TvArtwork
import com.cosmotune.music.ui.tv.components.TvChrome
import com.cosmotune.music.ui.tv.components.TvFocusIndication
import com.cosmotune.music.ui.tv.components.tvRingHost
import com.cosmotune.music.ui.tv.components.TvTabIcon
import com.cosmotune.music.ui.tv.components.TvTabPill
import com.cosmotune.ui.components.FocusModality
import com.cosmotune.ui.components.LocalFocusModality
import com.cosmotune.ui.orbit.LocalOrbitCardLift
import com.cosmotune.ui.orbit.OrbitCardLift
import com.cosmotune.ui.orbit.OrbitRing
import com.cosmotune.ui.orbit.coverFill
import com.cosmotune.music.ui.icons.CosmotuneIcons
import com.cosmotune.music.ui.tv.theme.TvDimensions
import com.cosmotune.music.ui.tv.components.tvClick
import com.cosmotune.music.ui.tv.components.tvLift
import com.cosmotune.music.ui.tv.dialogs.TvAccountDialog
import com.cosmotune.music.ui.tv.dialogs.TvUpdateDialog
import com.cosmotune.music.ui.tv.player.TvNowPlayingScreen
import com.cosmotune.music.ui.tv.screens.TvDetailScreen
import com.cosmotune.music.ui.tv.screens.TvExploreScreen
import com.cosmotune.music.ui.tv.screens.TvHomeScreen
import com.cosmotune.music.ui.tv.screens.TvLibraryScreen
import com.cosmotune.music.ui.tv.screens.TvSearchScreen
import com.cosmotune.music.ui.tv.screens.TvSettingsScreen
import com.cosmotune.music.ui.tv.theme.TvGlass
import com.cosmotune.music.ui.tv.theme.TvThemeColors
import com.cosmotune.music.ui.tv.theme.TvType
import com.cosmotune.music.data.room.PhoneRooms
import com.cosmotune.music.watch.RoomWatch
import com.cosmotune.video.host.RoomVideo
import com.cosmotune.ui.watch.WatchNav
import com.cosmotune.ui.watch.WatchTab
import kotlinx.coroutines.delay

/** The pages the pill at the top opens ([TvTopBar]); [PODIO_TOOLS], [LIVE] and [SETTINGS] open from elsewhere. */
enum class TvDestination(val label: String) {
    HOME("Home"),
    SEARCH("Search"),
    EXPLORE("Explore"),
    LIBRARY("Library"),
    WATCH("Watch"),
    VIDEO("Video"),
    READ("Read"),
    MANGA("Manga"),
    PODIO("Podio"),
    PODIO_TOOLS("Podio tools"),
    /** "Live now", the page the Live pill of the chips row opens (it is not a chip of its own). */
    LIVE("Live now"),
    SETTINGS("Settings"),
}

typealias TvOpenDetail = (browseId: String, title: String, subtitle: String, thumbnailUrl: String?, type: BrowseType) -> Unit

@Composable
fun TvApp(
    viewModel: MainViewModel,
    mediaController: MediaController?,
    playerState: PlayerState,
    modifier: Modifier = Modifier,
) {
    val setupVersionCompleted by TvSettings.tvSetupVersionCompleted.collectAsState()
    var isRunningSetup by remember(setupVersionCompleted) { mutableStateOf(setupVersionCompleted == 0) }
    var isNowPlayingOpen by remember { mutableStateOf(false) }
    val googleAccounts by viewModel.googleAccounts.collectAsState()
    val activeAccountId by viewModel.activeAccountId.collectAsState()
    val activeProfileId by viewModel.activeProfileId.collectAsState()

    val profileAccess = remember { com.cosmotune.tv.TvProfileAccess() }
    val verifiedProfileId by profileAccess.verifiedProfileId.collectAsState()
    var showAccountDialog by remember { mutableStateOf(false) }

    val currentActiveProfileId = remember(googleAccounts, activeAccountId, activeProfileId) {
        if (activeProfileId != null) {
            activeProfileId
        } else {
            val account = googleAccounts.firstOrNull { it.accountId == activeAccountId }
                ?: googleAccounts.firstOrNull()
            if (account != null) {
                if (account.profiles.isNotEmpty()) {
                    account.profiles.firstOrNull { !it.isBrandAccount }?.profileId
                        ?: account.profiles.firstOrNull()?.profileId
                } else {
                    "default:${account.accountId}"
                }
            } else {
                null
            }
        }
    }
    val isCurrentProfileLocked = currentActiveProfileId != null && TvSettings.isProfileLocked(currentActiveProfileId)
    val profileNeedsUnlock = !profileAccess.allows(currentActiveProfileId, isCurrentProfileLocked, verifiedProfileId)

    // A seat follows the TV profile that joined it. Opening the account picker
    // clears its PIN proof, and rotation recreates the UI. Neither switches users.
    val roomCode by PhoneRooms.code.collectAsState()
    // Use the selected IDs, never the display fallback inferred from a partly loaded list.
    val profile = activeAccountId to activeProfileId
    val owner = remember(roomCode) { profile }
    val lockedWhenJoined = remember(roomCode) { isCurrentProfileLocked }
    val signedOut = activeAccountId == null && activeProfileId == null && googleAccounts.isEmpty()
    val changedProfile = profile != owner && (activeAccountId != null || signedOut)
    val retiringRoom = roomCode != null && (changedProfile || (isCurrentProfileLocked && !lockedWhenJoined))
    LaunchedEffect(profile, isCurrentProfileLocked, signedOut) {
        if (retiringRoom) {
            val roomToLeave = roomCode ?: return@LaunchedEffect
            // Account and profile arrive on separate flows. Only act once settled.
            delay(300)
            if (PhoneRooms.code.value != roomToLeave) return@LaunchedEffect
            RoomVideo.opening.value = null
            RoomWatch.opening.value = null
            RoomVideo.playback?.stop()
            try {
                PhoneRooms.leave()
            } finally {
                // Leaving normally resumes the queue the previous listener was playing.
                mediaController?.pause()
            }
        }
    }
    val videoSignIn by com.cosmotune.music.auth.SignInRequest.pending.collectAsState()
    val signInFromVideo = videoSignIn && !profileNeedsUnlock && !isRunningSetup
    val accountShowing = showAccountDialog || signInFromVideo
    val remoteAllowed = !isRunningSetup && !profileNeedsUnlock && !accountShowing && !retiringRoom
    val phoneRemote = com.cosmotune.tv.rememberTvPhoneRemote(viewModel, mediaController, playerState,
        activeAccountId, currentActiveProfileId, remoteAllowed, profileAccess)
    var showRemoteDialog by remember { mutableStateOf(false) }
    LaunchedEffect(remoteAllowed, activeAccountId, currentActiveProfileId) { if (!remoteAllowed) showRemoteDialog = false }

    LaunchedEffect(profileNeedsUnlock, showAccountDialog) {
        if (profileNeedsUnlock) {
            mediaController?.pause()
            if (!showAccountDialog) showAccountDialog = true
        }
    }

    // Automatic checks and manual requests share one dialog, including any download in progress.
    val update by viewModel.updateAvailable.collectAsState()
    val requested by AppUpdateChecker.manualOffer.collectAsState()
    var updateDismissed by remember(update?.version) { mutableStateOf(false) }
    LaunchedEffect(requested, update) {
        if (requested && update != null) {
            updateDismissed = false
            AppUpdateChecker.offerShown()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .tvCanvas(playerState.song?.thumbnailUrl.takeUnless { profileNeedsUnlock }),
    ) {
        AnimatedContent(
            targetState = isRunningSetup,
            transitionSpec = { fadeIn(tween(220)).togetherWith(fadeOut(tween(160))) },
            label = "tvAppView",
            modifier = Modifier.fillMaxSize(),
        ) { setup ->
            if (setup) {
                com.cosmotune.music.ui.tv.onboarding.TvSetupScreen(
                    viewModel = viewModel,
                    onComplete = { isRunningSetup = false },
                )
            } else if (profileNeedsUnlock || retiringRoom) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { TvAppMark(size = 96.dp) }
            } else {
                TvRoomRoot(onPodcastControls = { isNowPlayingOpen = true }) {
                    // The pages stay alive under the player, so closing it comes
                    // back to the same tab, scroll position and focused card.
                    TvMainShell(
                        viewModel = viewModel,
                        mediaController = mediaController,
                        playerState = playerState,
                        covered = isNowPlayingOpen,
                        onOpenNowPlaying = { isNowPlayingOpen = true },
                        onDismissPlayer = { isNowPlayingOpen = false },
                        onOpenAccount = {
                            profileAccess.openAccountPicker()
                            showAccountDialog = true
                        },
                        onRunSetupAgain = { isRunningSetup = true },
                        onOpenRemote = { showRemoteDialog = true },
                    )
                    AnimatedVisibility(
                        visible = isNowPlayingOpen,
                        enter = scaleIn(initialScale = 0.94f, animationSpec = tween(260)) + fadeIn(tween(220)),
                        exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.97f, animationSpec = tween(180)),
                    ) {
                        // The player places its own focus (scrubber or stage).
                        Box(modifier = Modifier.fillMaxSize().focusGroup()) {
                            TvNowPlayingScreen(
                                viewModel = viewModel,
                                mediaController = mediaController,
                                playerState = playerState,
                                onBack = { isNowPlayingOpen = false },
                            )
                        }
                    }
                }
            }
        }

        if (accountShowing && !isRunningSetup) {
            TvAccountDialog(
                viewModel = viewModel,
                onProfileUnlocked = profileAccess::verifiedSelection,
                accountCard = !signInFromVideo,
                directSignIn = signInFromVideo,
                onDismiss = {
                    if (signInFromVideo) com.cosmotune.music.auth.SignInRequest.handled()
                    showAccountDialog = false
                },
            )
        }

        val pendingUpdate = update
        if (showRemoteDialog && remoteAllowed) com.cosmotune.tv.TvPhoneRemoteDialog(phoneRemote) { showRemoteDialog = false }
        if (pendingUpdate != null && !updateDismissed && !isRunningSetup && !accountShowing) {
            TvUpdateDialog(update = pendingUpdate, onDismiss = { updateDismissed = true })
        }
        // The first launch after an update says what is new in it; an offered update comes first.
        val whatsNewWelcome by AppUpdateChecker.welcome.collectAsState()
        val welcomeContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
        if (pendingUpdate == null && !isRunningSetup && !accountShowing) {
            whatsNewWelcome?.let { welcome ->
                com.cosmotune.music.ui.tv.dialogs.TvWhatsNewDialog(welcome) { AppUpdateChecker.welcomeSeen(welcomeContext) }
            }
        }
    }
}

/**
 * The page wears the cover (Orbit rule 10): the flat ground, washed from the top
 * in the playing cover's own colour, strong at the top and gone by four fifths
 * down (board `.wash`). Nothing playing, or the Pure Black theme: the ground alone.
 */
@Composable
private fun Modifier.tvCanvas(artworkUrl: String?): Modifier {
    val palette = TvThemeColors.current
    val url = artworkUrl.takeIf { palette.tintsCanvas }
    val (fill, _) = coverFill(url, "canvas")
    val tint = animateColorAsState(if (url == null) Color.Transparent else fill, tween(900), label = "canvasTint")
    val ground = palette.ground
    return drawBehind {
        drawRect(ground)
        val t = tint.value
        if (t.alpha > 0f) {
            drawRect(Brush.verticalGradient(0f to t.copy(alpha = 0.6f * t.alpha), 0.4f to t.copy(alpha = 0.2f * t.alpha), 0.8f to Color.Transparent))
        }
    }
}

@androidx.compose.runtime.Composable
private fun TvRoomRoot(onPodcastControls: () -> Unit, content: @androidx.compose.runtime.Composable () -> Unit) {
    val invite: @androidx.compose.runtime.Composable (String) -> Unit = { code ->
        com.cosmotune.music.ui.tv.auth.TvQrCodeView(
            content = com.cosmotune.music.data.listentogether.JamInvite.url(code),
            size = 144.dp,
        )
    }
    androidx.compose.runtime.CompositionLocalProvider(com.cosmotune.ui.room.LocalRoomInviteCode provides invite) {
        com.cosmotune.music.ui.room.PhoneRoomRoot(
            video = RoomVideo, television = true, onPodcastControls = onPodcastControls, content = content,
        )
    }
}

@Composable
private fun TvMainShell(
    viewModel: MainViewModel,
    mediaController: MediaController?,
    playerState: PlayerState,
    covered: Boolean,
    onOpenNowPlaying: () -> Unit,
    onDismissPlayer: () -> Unit,
    onOpenAccount: () -> Unit,
    onRunSetupAgain: () -> Unit,
    onOpenRemote: () -> Unit,
) {
    val chrome = remember { TvChrome() }
    val navigation = remember { TvNavigation<FocusRequester>() }
    // What had focus when the player opened over this shell; it gets it back on close.
    var focusBeforePlayer by remember { mutableStateOf<FocusRequester?>(null) }
    val openNowPlaying: () -> Unit = {
        navigation.changed()
        focusBeforePlayer = chrome.lastFocused
        onOpenNowPlaying()
    }
    val stateHolder = rememberSaveableStateHolder()
    val destination = navigation.destination
    var settingsCategory by remember { mutableStateOf<SettingsCategory?>(null) }
    val settingsFocus = remember { FocusRequester() }
    val detailStack by viewModel.detailStack.collectAsState()
    val tabFocus = remember { FocusRequester() }
    var barHasFocus by remember { mutableStateOf(false) }
    var pendingReturn by remember { mutableStateOf<FocusRequester?>(null) }
    var wasCovered by remember { mutableStateOf(false) }
    val select: (TvDestination) -> Unit = { next ->
        settingsCategory = null
        pendingReturn = null
        chrome.contentScrolled = false
        navigation.select(next, viewModel::clearDetail)
    }
    val external: (TvDestination) -> Unit = { next ->
        focusBeforePlayer = null
        wasCovered = false
        onDismissPlayer()
        select(next)
    }
    val signedIn by viewModel.signedIn.collectAsState()
    val activeProfileId by viewModel.activeProfileId.collectAsState()
    LaunchedEffect(signedIn, activeProfileId) {
        select(if (signedIn) destination else TvDestination.HOME)
    }
    val openDetail: TvOpenDetail = { browseId, title, subtitle, thumb, type ->
        if (viewModel.detailStack.value.lastOrNull()?.browseId != browseId) {
            pendingReturn = null
            navigation.pushed(chrome.lastFocused)
            viewModel.openDetail(browseId, title, subtitle, thumb, type)
        }
    }
    TvMusicLinks(viewModel, mediaController, navigation, external, openDetail, openNowPlaying)
    // A Watch install or pack link opened from another app ([com.cosmotune.music.watch.AndroidWatch.consume]) opens Watch, where its
    // sheet waits ([com.cosmotune.ui.watch.WatchApp] draws it).
    val watchLink by com.cosmotune.watch.WatchLinks.pending.collectAsState()
    LaunchedEffect(watchLink) { if (watchLink != null) external(TvDestination.WATCH) }
    // RoomVideo opens the same Video graph used by the TV tab. Only the
    // uncovered page consumes the navigation request; the room can attach the
    // picture first without a second player or a second playback command.
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { RoomVideo.televisionTab(null) }
    }
    androidx.compose.runtime.SideEffect { RoomVideo.televisionTab(destination == TvDestination.VIDEO) }
    val roomVideo = RoomVideo.opening.collectAsState()
    LaunchedEffect(roomVideo.value) {
        if (roomVideo.value != null) {
            external(TvDestination.VIDEO)
        }
    }
    val roomWatch by RoomWatch.opening.collectAsState()
    LaunchedEffect(roomWatch) {
        val (target, summary) = roomWatch ?: return@LaunchedEffect
        WatchNav.showPlaying(target, summary)
        external(TvDestination.WATCH)
        RoomWatch.opening.value = null
    }
    // A video sent from a phone or computer opens Watch's player.
    TvWatchReceiver { external(TvDestination.WATCH) }
    // Continue watching on the launcher's Play next row, and a card pressed there.
    TvWatchNextHost {
        external(TvDestination.WATCH)
        navigation.current()
    }
    // Live now: the pill in the chips row while something followed is live, its page, and the reminders. Watch plays in Watch's player.
    val liveContext = androidx.compose.ui.platform.LocalContext.current
    val liveSettings = com.cosmotune.ui.live.rememberLiveNowSettings()
    val live = remember(liveSettings, liveContext) {
        com.cosmotune.ui.live.LiveNowHost(
            events = { interest -> com.cosmotune.music.watch.AndroidWatch.repository(liveContext).liveEvents(interest) },
            settings = liveSettings,
            play = { event, option ->
                com.cosmotune.ui.watch.WatchNav.go(com.cosmotune.ui.watch.WatchTab.LIVE)
                com.cosmotune.ui.watch.WatchNav.open(com.cosmotune.ui.live.liveRoute(event, option))
                select(TvDestination.WATCH)
            },
            detail = { event -> com.cosmotune.music.watch.AndroidWatch.repository(liveContext).matchDetail(event) },
        )
    }
    com.cosmotune.ui.live.LiveNowReminders(live)
    val activeDetail = detailStack.lastOrNull()
    val contentFocus = remember { FocusRequester() }
    val detailFocus = remember { FocusRequester() }
    // Native document views draw edge to edge. The floating tabs would obscure the first lines and
    // intercept D-pad navigation. Restore focus only when returning to the same book or series page.
    var reading by remember(destination) { mutableStateOf(false) }
    var returningFromReader by remember(destination) { mutableStateOf(false) }
    LaunchedEffect(reading) {
        if (reading) {
            returningFromReader = true
        } else if (returningFromReader) {
            returningFromReader = false
            if (!covered && settingsCategory == null) runCatching { contentFocus.requestFocus() }
        }
    }
    val popDetail: () -> Unit = {
        if (viewModel.closeDetail()) {
            pendingReturn = navigation.popped() ?: if (viewModel.detailStack.value.isEmpty()) contentFocus else detailFocus
            chrome.epoch++
        }
    }
    // A new tab or overlay supersedes a pending focus restoration.
    LaunchedEffect(activeDetail?.browseId, covered, settingsCategory, destination) {
        if (covered || settingsCategory != null) return@LaunchedEffect
        if (activeDetail == null && pendingReturn == null) return@LaunchedEffect
        val current = navigation.current()
        androidx.compose.runtime.withFrameNanos { }
        if (!current()) return@LaunchedEffect
        val back = pendingReturn
        pendingReturn = null
        if (back == null || !runCatching { back.requestFocus() }.getOrDefault(false)) {
            runCatching { (if (activeDetail != null) detailFocus else contentFocus).requestFocus() }
        }
    }

    // tvOS Back: pop a pushed page; otherwise go back up to the tab bar; from
    // there, back to Home; from Home's tab, leave the app.
    BackHandler(enabled = !covered && (settingsCategory != null || activeDetail != null || !barHasFocus || destination != TvDestination.HOME)) {
        when {
            settingsCategory != null -> {
                settingsCategory = null
                runCatching { tabFocus.requestFocus() }
            }
            activeDetail != null -> popDetail()
            !barHasFocus -> {
                chrome.scrollToTopRequests++
                runCatching { tabFocus.requestFocus() }
            }
            destination == TvDestination.PODIO_TOOLS -> select(TvDestination.PODIO)
            else -> select(TvDestination.HOME)
        }
    }

    // Watch has a separate navigation row. Hand off focus when it replaces the app tabs and on return.
    val inWatch = destination == TvDestination.WATCH
    LaunchedEffect(inWatch, settingsCategory != null, destination == TvDestination.SEARCH) {
        if (settingsCategory != null || covered || destination == TvDestination.SEARCH || activeDetail != null) return@LaunchedEffect
        val current = navigation.current()
        delay(60)
        if (!current()) return@LaunchedEffect
        if (inWatch && WatchNav.stack.value.isNotEmpty()) return@LaunchedEffect
        if (!inWatch || !runCatching { contentFocus.requestFocus() }.getOrDefault(false)) {
            runCatching { tabFocus.requestFocus() }
        }
    }
    // The tab bar only ever sits over a page at its top: taking focus sends the
    // page home, rather than leaving the bar floating over scrolled content.
    LaunchedEffect(barHasFocus) {
        if (barHasFocus) chrome.scrollToTopRequests++
        chrome.pageFocused = !barHasFocus
    }
    LaunchedEffect(covered) {
        if (covered) {
            navigation.changed()
            wasCovered = true
        } else if (wasCovered) {
            wasCovered = false
            val current = navigation.current()
            delay(40)
            if (!current()) return@LaunchedEffect
            val back = focusBeforePlayer
            focusBeforePlayer = null
            if (back == null || !runCatching { back.requestFocus() }.getOrDefault(false)) {
                runCatching { tabFocus.requestFocus() }
            }
        }
    }

    // The bar floats over pushed pages too, stepping aside as they scroll.
    val barVisible = settingsCategory != null || !chrome.contentScrolled || barHasFocus
    val scope = rememberCoroutineScope()
    val barProgress by animateFloatAsState(if (barVisible) 1f else 0f, tween(260), label = "barProgress")

    CompositionLocalProvider(
        LocalTvChrome provides chrome,
        com.cosmotune.ui.kit.LocalHostSwitchesModes provides true,
        com.cosmotune.ui.live.LocalLiveNow provides live,
        LocalOpenCommonSettings provides { category -> navigation.changed(); settingsCategory = category },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = if (covered) 0f else 1f }
                .onPreviewKeyEvent { event ->
                    val key = event.nativeKeyEvent
                    if (covered || key.keyCode != android.view.KeyEvent.KEYCODE_SEARCH) false
                    else {
                        if (key.action == android.view.KeyEvent.ACTION_DOWN && key.repeatCount == 0) {
                            if (inWatch && settingsCategory == null) {
                                navigation.changed()
                                WatchNav.tapSearch()
                            } else select(TvDestination.SEARCH)
                        }
                        true
                    }
                }
                .focusProperties { onEnter = { if (covered) cancelFocusChange() } }
                .focusGroup(),
        ) {
            // The tab's page stays composed under a pushed page — not drawn, and
            // fenced off from focus — so Back lands on the card that pushed it.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = if (activeDetail == null && settingsCategory == null) 1f else 0f }
                    .focusProperties { onEnter = { if (detailStack.isNotEmpty() || settingsCategory != null) cancelFocusChange() } }
                    .focusGroup(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        // Down from the tab bar enters the page at its top, never at
                        // a row remembered from further down.
                        .focusRequester(contentFocus)
                        .focusGroup(),
                ) {
                    stateHolder.SaveableStateProvider(destination.name) {
                        when (destination) {
                            TvDestination.PODIO -> com.cosmotune.music.ui.tv.screens.TvPodioScreen(
                                mediaController, playerState, openNowPlaying, onTools = { select(TvDestination.PODIO_TOOLS) },
                            )
                            TvDestination.PODIO_TOOLS -> TvSharedMode {
                                Box(Modifier.padding(top = TvDimensions.ContentTop)) {
                                    com.cosmotune.podio.PhonePodioPage(remoteGlobeControls = true, onMusic = { select(TvDestination.PODIO) })
                                }
                            }
                            TvDestination.VIDEO -> TvSharedMode {
                                BoxWithConstraints(Modifier.fillMaxSize().padding(top = TvDimensions.ContentTop)) {
                                    val links = remember(mediaController) {
                                        com.cosmotune.video.ui.VideoHostLinks(
                                            switchToMusic = { select(TvDestination.HOME) },
                                            playAsSong = { id, title, artist, artwork ->
                                                scope.launch {
                                                    mediaController?.playSongs(listOf(Song(videoId = id, title = title, artist = artist, thumbnailUrl = artwork)), 0)
                                                }
                                                select(TvDestination.HOME)
                                            },
                                            pauseMusic = {
                                                // The service already parks its player when a room starts a video.
                                                if (!com.cosmotune.music.data.listentogether.ListenTogether.state.value.inParty) {
                                                    mediaController?.pause()
                                                }
                                            },
                                            pendingVideo = { roomVideo.value },
                                            onPendingHandled = { RoomVideo.opening.value = null },
                                        )
                                    }
                                    RoomVideo.Attach(links)
                                    if (!RoomVideo.covered) {
                                        val transport = remember(mediaController) {
                                            mediaController?.let { controller ->
                                                com.cosmotune.ui.modes.SongVideoTransport(
                                                    currentId = { controller.currentMediaItem?.mediaId },
                                                    pause = controller::pause,
                                                    resume = { ms, play ->
                                                        controller.seekTo(ms)
                                                        select(TvDestination.HOME)
                                                        onOpenNowPlaying()
                                                        if (play) controller.play()
                                                    },
                                                )
                                            }
                                        }
                                        androidx.compose.runtime.CompositionLocalProvider(com.cosmotune.ui.modes.LocalSongVideoTransport provides transport) {
                                            TvVideoLinks { com.cosmotune.video.ui.CosmoVideoApp(maxWidth, maxHeight, links) }
                                        }
                                    }
                                }
                            }
                            TvDestination.READ -> TvSharedMode(reading) {
                                com.cosmotune.reading.ui.ReadApp(contentPadding = PaddingValues(top = TvDimensions.ContentTop),
                                    showAccount = false, onReaderVisibility = { reading = it })
                            }
                            TvDestination.MANGA -> TvSharedMode(reading) {
                                com.cosmotune.manga.ui.MangaApp(contentPadding = PaddingValues(top = TvDimensions.ContentTop),
                                    showHeader = false, onReaderVisibility = { reading = it })
                            }
                            TvDestination.WATCH -> if (!RoomVideo.covered) com.cosmotune.music.ui.tv.screens.TvWatchScreen() else Unit
                            TvDestination.LIVE -> com.cosmotune.music.ui.tv.screens.TvLiveScreen()
                            TvDestination.HOME -> TvHomeScreen(
                                viewModel = viewModel,
                                mediaController = mediaController,
                                playerState = playerState,
                                onNavigateToDetail = openDetail,
                                onNavigateToNowPlaying = openNowPlaying,
                            )
                            TvDestination.EXPLORE -> TvExploreScreen(
                                viewModel = viewModel,
                                mediaController = mediaController,
                                playerState = playerState,
                                onNavigateToDetail = openDetail,
                                onNavigateToNowPlaying = openNowPlaying,
                            )
                            TvDestination.LIBRARY -> TvLibraryScreen(
                                viewModel = viewModel,
                                mediaController = mediaController,
                                playerState = playerState,
                                onNavigateToDetail = openDetail,
                                onNavigateToNowPlaying = openNowPlaying,
                                onOpenAccount = onOpenAccount,
                            )
                            TvDestination.SEARCH -> TvSearchScreen(
                                viewModel = viewModel,
                                mediaController = mediaController,
                                searchRequest = navigation.searchRequest,
                                onNavigateToDetail = openDetail,
                                onNavigateToNowPlaying = openNowPlaying,
                            )
                            TvDestination.SETTINGS -> TvSettingsScreen(
                                viewModel = viewModel,
                                onOpenAccount = onOpenAccount,
                                onRunSetupAgain = onRunSetupAgain,
                                onOpenRemote = onOpenRemote,
                            )
                        }
                    }
                }
            }

            if (activeDetail != null && settingsCategory == null) {
                // Register after the underlying screen so Back cannot close an invisible mood or feed.
                BackHandler(enabled = !covered, onBack = popDetail)
                androidx.compose.runtime.key(activeDetail.browseId) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .focusRequester(detailFocus)
                            .focusGroup(),
                    ) {
                    TvDetailScreen(
                        page = activeDetail,
                        viewModel = viewModel,
                        mediaController = mediaController,
                        playerState = playerState,
                        onNavigateToDetail = openDetail,
                        onNavigateToNowPlaying = openNowPlaying,
                    )
                    }
                }
            }

            settingsCategory?.let { category ->
                Box(Modifier.fillMaxSize().focusGroup()) {
                    BackHandler(enabled = !covered) {
                        settingsCategory = null
                        runCatching { tabFocus.requestFocus() }
                    }
                    com.cosmotune.music.ui.tv.screens.TvCommonSettingsScreen(
                        category, { settingsCategory = it }, settingsFocus, viewModel, onOpenAccount, onRunSetupAgain, onOpenRemote,
                    )
                }
            }
            val settingsShowing = settingsCategory != null
            LaunchedEffect(settingsShowing) {
                if (settingsShowing) runCatching { settingsFocus.requestFocus() }
            }

            if (!reading || settingsShowing) TvTopBar(
                destination = if (settingsShowing) TvDestination.SETTINGS else destination,
                navigation = navigation,
                viewModel = viewModel,
                playerState = playerState,
                tabFocus = tabFocus,
                // Down from the bar goes into whatever page is on top.
                contentFocus = if (settingsShowing) settingsFocus else if (activeDetail != null) detailFocus else contentFocus,
                onSelect = { next ->
                    if (next == TvDestination.SETTINGS) navigation.changed()
                    if (next == TvDestination.SETTINGS) settingsCategory = when (destination) {
                        TvDestination.VIDEO -> SettingsCategory.VIDEO
                        TvDestination.WATCH -> SettingsCategory.WATCH
                        TvDestination.PODIO, TvDestination.PODIO_TOOLS -> SettingsCategory.PODIO
                        TvDestination.READ -> SettingsCategory.READ
                        TvDestination.MANGA -> SettingsCategory.MANGA
                        else -> SettingsCategory.ALL
                    } else select(next)
                },
                onOpenNowPlaying = openNowPlaying,
                onOpenAccount = onOpenAccount,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(10f)
                    .graphicsLayer {
                        alpha = barProgress
                        translationY = -(1f - barProgress) * 72.dp.toPx()
                    }
                    .onFocusChanged { barHasFocus = it.hasFocus },
            )
        }
    }
}

/** Draw focus outside clipped shared controls, as Watch does. A native reader owns its full-screen surface. */
@Composable
private fun TvSharedMode(reading: Boolean = false, content: @Composable () -> Unit) {
    val lift = remember { OrbitCardLift() }
    com.cosmotune.ui.theme.CosmoLookTheme(dark = true, legacy = { it() }) {
        CompositionLocalProvider(
            LocalIndication provides TvFocusIndication,
            LocalFocusModality provides remember { FocusModality() },
            LocalOrbitCardLift provides lift,
        ) {
            Box(Modifier.fillMaxSize().tvRingHost(cornerCap = 20.dp, lift = lift, enabled = !reading).focusGroup()) {
                content()
            }
        }
    }
}

/**
 * The pill at the top: the mark, Search, Home, Music, Watch, Live TV, Video,
 * Podio, Read and Manga, the chosen one peach; at the far end the live chip, Now
 * Playing (the playing cover as a small disc with its orbit), Settings and the
 * account. Search, Watch, Live TV, Video, Read and Manga open on Select.
 * In Watch, [TvWatchBar] replaces the app tabs until the viewer returns home.
 *
 * Left and Right walk the chips and stop at the ends. Down enters the page on top ([contentFocus]).
 * Up returns to the selected chip ([tabFocus], by [focusRestorer]).
 */
@Composable
private fun TvTopBar(
    destination: TvDestination,
    navigation: TvNavigation<*>,
    viewModel: MainViewModel,
    playerState: PlayerState,
    tabFocus: FocusRequester,
    contentFocus: FocusRequester,
    onSelect: (TvDestination) -> Unit,
    onOpenNowPlaying: () -> Unit,
    onOpenAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val googleAccounts by viewModel.googleAccounts.collectAsState()
    val activeAccountId by viewModel.activeAccountId.collectAsState()
    val activeProfileId by viewModel.activeProfileId.collectAsState()
    val account by viewModel.account.collectAsState()
    val signedIn by viewModel.signedIn.collectAsState()

    val avatarUrl = remember(googleAccounts, activeAccountId, activeProfileId, account) {
        googleAccounts.firstOrNull { it.accountId == activeAccountId }
            ?.profiles?.firstOrNull { it.profileId == activeProfileId }
            ?.avatar
            ?: account?.thumbnailUrl
    }

    // Pages fill the screen from its top edge so they can scroll under the chips,
    // which puts them outside a plain "below" search from a chip. Point Down at them.
    val downToContent = Modifier.focusProperties { down = contentFocus }
    if (destination == TvDestination.WATCH) {
        val stack by WatchNav.stack.collectAsState()
        // Pushed pages carry their own Back control. Keep the app bar out of their focus search.
        if (stack.isEmpty()) {
            TvWatchBar(
                tabFocus = tabFocus, contentFocus = contentFocus, modifier = modifier,
                onHome = { onSelect(TvDestination.HOME) }, onSettings = { onSelect(TvDestination.SETTINGS) },
                live = { TvLiveChip(false, { onSelect(TvDestination.LIVE) }, downToContent) },
                account = {
                    if (playerState.song != null) TvNowPlayingChip(playerState, onOpenNowPlaying, downToContent)
                    TvAvatarButton(if (signedIn) avatarUrl else null, onOpenAccount, downToContent)
                },
            )
        }
        return
    }
    val inMusic = destination == TvDestination.EXPLORE || destination == TvDestination.LIBRARY
    fun page(label: String, to: TvDestination, onFocus: Boolean) =
        TvNavChip(label, destination == to || (to == TvDestination.PODIO && destination == TvDestination.PODIO_TOOLS), onFocus) { onSelect(to) }
    // Only Select enters Watch, so walking across the app's tabs never replaces the row underneath the remote.
    fun watch(label: String, tab: WatchTab) = TvNavChip(label, selected = false, onFocus = false) {
        WatchNav.go(tab)
        onSelect(TvDestination.WATCH)
    }
    val chips = buildList {
        add(page("Search", TvDestination.SEARCH, onFocus = false))
        add(page("Home", TvDestination.HOME, onFocus = true))
        add(page("Music", TvDestination.EXPLORE, onFocus = true))
        if (inMusic) add(page("Library", TvDestination.LIBRARY, onFocus = true))
        add(watch("Watch", WatchTab.HOME))
        add(watch("Live TV", WatchTab.LIVE))
        add(page("Video", TvDestination.VIDEO, onFocus = false))
        add(page("Podio", TvDestination.PODIO, onFocus = true))
        add(page("Read", TvDestination.READ, onFocus = false))
        add(page("Manga", TvDestination.MANGA, onFocus = false))
    }
    val ground = TvThemeColors.current.ground

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 20.dp, start = TvDimensions.SafeMarginHorizontal, end = TvDimensions.SafeMarginHorizontal)
            .focusRestorer(tabFocus)
            .focusGroup(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            val showName = maxWidth >= 800.dp
            // Keep the final mode visible alongside Live and the account controls at 960 dp.
            // Larger type can still scroll the whole row with the remote.
            val tabPadding = when {
                maxWidth >= 720.dp -> 12.dp
                inMusic -> 6.dp
                else -> 8.dp
            }
            Row(
                Modifier
                    .height(NavPillHeight)
                    .clip(CircleShape)
                    .background(ground.copy(alpha = 0.88f))
                    .background(TvGlass.Row)
                    .border(1.dp, TvGlass.Hairline, CircleShape)
                    .padding(start = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_logo), contentDescription = if (showName) null else "Cosmotune",
                    tint = TvGlass.Peach, modifier = Modifier.size(22.dp))
                if (showName) Text("Cosmotune", style = TvType.Section.copy(fontSize = 15.sp), color = TvGlass.Ink,
                    maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp))
                val chipScroll = rememberScrollState()
                Row(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .chipEdgeFade(chipScroll)
                        .horizontalScroll(chipScroll)
                        // Room for the focus ring above and below: the fade draws the row in a layer of its own, which would cut it.
                        .padding(horizontal = ChipRowBleed, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    chips.forEach { chip ->
                        androidx.compose.runtime.key(chip.label) {
                            val interaction = remember { MutableInteractionSource() }
                            val focused by interaction.collectIsFocusedAsState()
                            val open by androidx.compose.runtime.rememberUpdatedState(chip.open)
                            if (chip.onFocus && destination != TvDestination.SETTINGS) {
                                LaunchedEffect(focused) {
                                    if (focused && !chip.selected) {
                                        val current = navigation.current()
                                        delay(TabSwitchDelayMs)
                                        if (current()) open()
                                    }
                                }
                            }
                            TvTabPill(
                                label = chip.label,
                                selected = chip.selected,
                                interactionSource = interaction,
                                bare = true,
                                barePadding = tabPadding,
                                onClick = { open() },
                                modifier = downToContent.then(if (chip.selected) Modifier.focusRequester(tabFocus) else Modifier),
                            )
                        }
                    }
                }
            }
        }
        // The live chip beside the pill, while something followed is live: it opens the Live now page.
        TvLiveChip(
            selected = destination == TvDestination.LIVE,
            onClick = { onSelect(TvDestination.LIVE) },
            modifier = downToContent.then(if (destination == TvDestination.LIVE) Modifier.focusRequester(tabFocus) else Modifier),
        )
        TvNowPlayingChip(
            playerState = playerState,
            onClick = onOpenNowPlaying,
            modifier = downToContent,
        )
        TvTabIcon(
            icon = Icons.Rounded.Settings,
            contentDescription = "Settings",
            selected = destination == TvDestination.SETTINGS,
            onClick = { onSelect(TvDestination.SETTINGS) },
            modifier = downToContent.then(if (destination == TvDestination.SETTINGS) Modifier.focusRequester(tabFocus) else Modifier),
        )
        TvAvatarButton(
            imageUrl = if (signedIn) avatarUrl else null,
            onClick = onOpenAccount,
            modifier = downToContent,
        )
    }
}

/** The Live pill in the TV's look: the shared pill ([com.cosmotune.ui.live.LiveNowPillButton]) on the dark Orbit look, the TV's ring for focus. */
@Composable
private fun TvLiveChip(selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    com.cosmotune.ui.theme.CosmoLookTheme(dark = true, legacy = { content -> content() }) {
        com.cosmotune.ui.live.LiveNowPillButton(
            onOpen = onClick,
            interactionSource = interaction,
            modifier = modifier.tvLift(interaction, CircleShape, focusedScale = 1f, ringGap = if (selected) 5.dp else 3.dp),
        )
    }
}

/**
 * How long a chip that switches on focus waits for focus to stay before it switches: long enough that walking along the chips
 * at a normal pace does not open (and load) every page passed on the way, which on a TV also piled up the feeds' memory.
 */
private const val TabSwitchDelayMs = 350L

/** The chips fade out at an edge they carry on past, rather than being cut there. */
private fun Modifier.chipEdgeFade(scroll: androidx.compose.foundation.ScrollState): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val fade = (10.dp.toPx() / size.width).coerceAtMost(0.45f)
        val start = if (scroll.value > 0) 0f else 1f
        val end = if (scroll.value < scroll.maxValue) 0f else 1f
        drawRect(
            Brush.horizontalGradient(
                0f to Color.Black.copy(alpha = start),
                fade to Color.Black,
                1f - fade to Color.Black,
                1f to Color.Black.copy(alpha = end),
            ),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }

/** Room round the chips inside the pill for the focus ring. */
private val ChipRowBleed = 8.dp

private val NavPillHeight = 48.dp

/** A chip of the pill at the top: whether focus resting on it is enough to [open] it, as TV tabs do, or it waits for select. */
private class TvNavChip(val label: String, val selected: Boolean, val onFocus: Boolean, val open: () -> Unit)

/**
 * Now Playing at the end of the chips: the playing cover as a small disc with
 * its orbit (rule 2), or a plain round chip with the note while nothing plays.
 */
@Composable
private fun TvNowPlayingChip(playerState: PlayerState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val song = playerState.song
    if (song == null) {
        TvTabIcon(icon = CosmotuneIcons.MusicNote, contentDescription = "Now playing", selected = false, onClick = onClick, modifier = modifier)
        return
    }
    val interaction = remember { MutableInteractionSource() }
    val duration = playerState.durationMs
    val head = rememberLivePlayhead(playerState.position, playerState.isPlaying)
    Box(modifier = Modifier.size(40.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = modifier
                .size(30.dp)
                .tvLift(interaction, CircleShape, focusedScale = 1f, ringGap = 8.dp)
                .semantics { contentDescription = "Now playing, ${song.title}, ${song.artist}" }
                .tvClick(interaction, onClick = onClick),
        ) {
            TvArtwork(url = song.thumbnailUrl, px = 120, shape = CircleShape, modifier = Modifier.fillMaxSize())
        }
        OrbitRing(
            40.dp, TvGlass.Peach,
            progress = { if (duration > 0) head.fraction(duration) else null },
            spinning = playerState.isPlaying,
            stroke = 1.5.dp,
            moon = 3.dp,
        )
    }
}

/** The account's picture at the end of the chips; opens Account. */
@Composable
private fun TvAvatarButton(
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(40.dp)
            .tvLift(interaction, CircleShape, focusedScale = 1f, ringGap = 3.dp)
            .tvClick(interaction, onClick = onClick)
            .background(TvGlass.Fill),
        contentAlignment = Alignment.Center,
    ) {
        if (imageUrl.isNullOrBlank()) {
            Icon(
                imageVector = Icons.Rounded.Person,
                contentDescription = "Account",
                tint = TvGlass.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        } else {
            TvArtwork(url = imageUrl, px = 256, shape = CircleShape, modifier = Modifier.fillMaxSize())
        }
    }
}

/** The Cosmotune mark, for the few places that show the app itself. */
@Composable
fun TvAppMark(modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 96.dp) {
    Box(
        modifier = modifier
            .size(size)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(size * 0.225f))
            .background(TvGlass.Fill)
            .border(1.dp, TvGlass.Hairline, androidx.compose.foundation.shape.RoundedCornerShape(size * 0.225f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_logo),
            contentDescription = "Cosmotune",
            tint = TvGlass.Peach,
            modifier = Modifier.size(size * 0.52f),
        )
    }
}
