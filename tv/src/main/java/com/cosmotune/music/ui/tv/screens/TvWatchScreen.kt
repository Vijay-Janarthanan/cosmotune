package com.cosmotune.music.ui.tv.screens

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.cosmotune.music.ui.tv.components.LocalTvChrome
import com.cosmotune.music.ui.tv.components.ProvideTvComfortScrolling
import com.cosmotune.music.ui.tv.components.TvFocusIndication
import com.cosmotune.music.ui.tv.components.tvRingHost
import com.cosmotune.music.ui.tv.player.TvWatchPlayer
import com.cosmotune.music.ui.tv.theme.TvDimensions
import com.cosmotune.music.ui.tv.theme.TvThemeColors
import com.cosmotune.music.watch.AndroidWatch
import com.cosmotune.ui.components.FocusModality
import com.cosmotune.ui.components.LocalFocusModality
import com.cosmotune.ui.theme.CosmoLookTheme
import com.cosmotune.ui.watch.LocalWatchTv
import com.cosmotune.ui.watch.ProvideWatch
import com.cosmotune.ui.watch.WatchApp
import com.cosmotune.ui.watch.WatchBackend
import com.cosmotune.ui.watch.WatchNav
import com.cosmotune.ui.watch.WatchPlayback
import com.cosmotune.ui.watch.WatchRoute
import com.cosmotune.ui.watch.WatchSurfaceScale
import com.cosmotune.video.graph.androidVideoGraph
import com.cosmotune.video.player.VideoScale
import com.cosmotune.video.ui.player.EmbeddedYoutubePlayer
import kotlinx.coroutines.delay

/**
 * Hosts the shared pages at the TV's own display scale, with a single focus ring and a full-screen Media3 player.
 * The page underneath keeps its scroll position, filters and season while playback owns the remote.
 */
@Composable
fun TvWatchScreen(modifier: Modifier = Modifier) {
    val stack by WatchNav.stack.collectAsState()
    val tab by WatchNav.tab.collectAsState()
    val top = stack.lastOrNull()
    val context = LocalContext.current
    val repository = remember(context) { AndroidWatch.repository(context).also(WatchBackend::install) }
    val unlocked by repository.profileUnlocked.collectAsState()
    val playing = unlocked && top is WatchRoute.Play
    val hasPage = stack.any { it !is WatchRoute.Play }
    val downloads = remember(context) { AndroidWatch.downloads(context) }
    val playback = rememberTvWatchPlayback(context, wanted = unlocked && stack.any { it is WatchRoute.Play })
    val chrome = LocalTvChrome.current
    val pageFocus = remember { FocusRequester() }
    val lift = remember { com.cosmotune.ui.orbit.OrbitCardLift() }
    var screenHasFocus by remember { mutableStateOf(false) }
    var scrolled by remember { mutableStateOf(false) }

    BackHandler(enabled = stack.isNotEmpty()) { WatchNav.back() }
    LaunchedEffect(scrolled, chrome.epoch) { chrome.contentScrolled = scrolled }
    var restore by remember { mutableStateOf(false) }
    LaunchedEffect(playing) {
        if (playing) restore = runCatching { pageFocus.saveFocusedChild() }.getOrDefault(false)
        else if (restore) {
            restore = false
            runCatching { pageFocus.restoreFocusedChild() }
        }
    }
    // Opening or closing a page can take its focused card away. Supply a fallback only if no control reclaimed focus.
    var gainedWith by remember { mutableStateOf<List<WatchRoute>?>(null) }
    var reclaim by remember { mutableStateOf(false) }
    LaunchedEffect(tab, stack, reclaim, unlocked) {
        delay(120)
        val wanted = !screenHasFocus && (reclaim || chrome.pageFocused || stack.isNotEmpty())
        reclaim = false
        if (!playing && wanted) runCatching { pageFocus.requestFocus() }
    }

    CosmoLookTheme(dark = true, legacy = { content -> content() }) {
        // TvFocusIndication stays for the pieces in popups (menus); under the ring host it draws nothing.
        CompositionLocalProvider(LocalIndication provides TvFocusIndication, LocalWatchTv provides true) {
            ProvideWatch(repository = repository, playback = playback, downloads = downloads,
                qrCode = { payload, size -> com.cosmotune.music.ui.components.QrCode(payload, size = size) }) {
                Box(modifier.fillMaxSize().onFocusChanged { screenHasFocus = it.hasFocus }.focusGroup()) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            // Not drawn under the player, whose picture is behind the window (the player keeps the remote to itself).
                            .graphicsLayer { alpha = if (playing) 0f else 1f }
                            .focusRequester(pageFocus)
                            .focusProperties { onEnter = { if (playing) cancelFocusChange() } }
                            .onFocusChanged {
                                if (it.hasFocus) gainedWith = WatchNav.stack.value
                                else if (gainedWith != null && gainedWith != WatchNav.stack.value) reclaim = true
                                if (!it.hasFocus) gainedWith = null
                            }
                            .tvRingHost(cornerCap = 20.dp, lift = lift, ringColor = Color(0xFFFFE3CE), gapColor = Color(0xFF141012))
                            .focusGroup(),
                    ) {
                        ProvideTvComfortScrolling(top = 48.dp, bottom = 36.dp) {
                            CompositionLocalProvider(LocalFocusModality provides remember { FocusModality() }, com.cosmotune.ui.orbit.LocalOrbitCardLift provides lift) {
                                WatchApp(
                                    contentPadding = PaddingValues(top = if (hasPage) 8.dp else 56.dp, bottom = 36.dp),
                                    showNavigation = false,
                                    wideLayout = true,
                                    side = TvDimensions.SafeMarginHorizontal,
                                    pageUnderPlayer = true,
                                    onScrolled = { scrolled = it },
                                )
                            }
                        }
                        // Keep the fade inside the scroll margin so it never obscures the focused row.
                        if (scrolled && !playing) {
                            val ground = TvThemeColors.current.ground
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(44.dp)
                                    .background(Brush.verticalGradient(0f to ground, 0.55f to ground.copy(alpha = 0.85f), 1f to Color.Transparent)),
                            )
                        }
                    }
                    if (unlocked && top is WatchRoute.Play) TvWatchPlayer(top, playback, Modifier.fillMaxSize())
                }
            }
        }
    }
}

/**
 * Watch's player on the TV, as the phone builds it: [AndroidWatch.player] on Video mode's Media3 engine, built the first time Play
 * is pressed, its picture the engine's own surface (whole or cut to fill). Audio focus keeps Music and Watch from playing over each
 * other, as it does for Video.
 */
@Composable
private fun rememberTvWatchPlayback(context: Context, wanted: Boolean): WatchPlayback? {
    val player = remember(context, wanted) {
        if (wanted || AndroidWatch.playerBuilt) runCatching { AndroidWatch.player(context) }.getOrNull() else null
    }
    return remember(player) {
        player?.let { p ->
            val graph = androidVideoGraph(context.applicationContext)
            WatchPlayback(p,
                roomHolds = { key -> com.cosmotune.music.watch.RoomWatch.holds(key.value) },
                embedded = { modifier -> EmbeddedYoutubePlayer(graph.playback, modifier) },
            ) { scale, surfaceModifier ->
                graph.surface?.Surface(
                    surfaceModifier,
                    if (scale == WatchSurfaceScale.CROP) VideoScale.FILL else VideoScale.FIT,
                )
            }
        }
    }
}
