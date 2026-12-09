package com.cosmotune.desktop

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cosmotune.desktopapp.generated.resources.Res
import cosmotune.desktopapp.generated.resources.logo_mark
import com.cosmotune.design.ShellMetrics
import com.cosmotune.ui.chrome.CosmoDrawerEntry
import com.cosmotune.ui.chrome.CosmoProfileButton
import com.cosmotune.ui.components.CosmoIconButton
import com.cosmotune.ui.components.CosmoIconButtonStyle
import com.cosmotune.ui.components.CosmoIcons
import com.cosmotune.ui.theme.LocalReducedMotion
import com.cosmotune.music.desktop.DesktopPlatform
import com.cosmotune.music.desktop.DesktopStrings
import com.cosmotune.music.desktop.DesktopTitleBarDragArea
import com.cosmotune.music.desktop.DesktopTitleBarSetting
import com.cosmotune.music.desktop.DesktopWindowButtons
import com.cosmotune.music.desktop.desktopCaptionClearance
import org.jetbrains.compose.resources.painterResource

/**
 * The desktop's top bar in the new look (`V2.desktop`, `.d2-top`): 56 dp high and see-through, so the ambient ground shows
 * behind it; the old bar's transport, now-playing cell and volume are in the floating player bar. From the left: the logo
 * mark (28 x 18 dp, untinted: apricot on the dark theme, the brand's ink on the light one), the one way back (a 40 dp tonal button), then the profile button
 * at the right edge: the account's picture, which opens the profile drawer with its mode switch and its [entries]. The drawer's
 * head shows [accountName] (a blank one reads "Accounts"), and a tap on it calls [onOpenAccounts], the account switcher.
 *
 * The strip moves the window and maximises it on a double click, like the old bar. A [compact] window has no sidebar to carry the
 * window's own buttons, so, when the application draws its own window frame and there is no separate title bar, they lead
 * this bar instead (the rule of `DesktopTopBar`).
 *
 * While the mode is Video ([com.cosmotune.video.host.desktopVideoShown]) the bar is the same, but the back button follows Video's
 * pages (`VideoDesktopBack`) instead of [canGoBack] and [onBack], and the drawer lists Video's entries instead of [entries].
 *
 * While a room is joined the room's icon stands before the profile button, in every mode, from the window's
 * [com.cosmotune.ui.room.LocalRoomLauncher].
 */
@Composable
internal fun CosmoDesktopTopBar(
    compact: Boolean,
    canGoBack: Boolean,
    onBack: () -> Unit,
    accountAvatar: String?,
    onOpenAccounts: () -> Unit,
    accountName: String? = null,
    entries: List<CosmoDrawerEntry> = emptyList(),
    onSearch: (() -> Unit)? = null,
    settingsOpen: Boolean = false,
) {
    val titleBarEnabled by DesktopTitleBarSetting.enabled.collectAsState()
    // The traffic lights start the bar on macOS; Windows' caption buttons stand over the bar's end ([desktopCaptionClearance]).
    val inlineCaption = compact && DesktopPlatform.isMac && DesktopPlatform.drawsOwnWindowFrame && !titleBarEnabled
    val video = com.cosmotune.video.host.desktopVideoShown()
    val backEnabled = if (video && !settingsOpen) com.cosmotune.video.ui.desktop.VideoDesktopBack.canGoBack else canGoBack
    val back: () -> Unit = if (video && !settingsOpen) ({ com.cosmotune.video.ui.desktop.VideoDesktopBack.goBack() }) else onBack
    DesktopTitleBarDragArea(Modifier.fillMaxWidth().height(TOP_BAR_HEIGHT)) {
        Row(Modifier.fillMaxSize().desktopCaptionClearance(), verticalAlignment = Alignment.CenterVertically) {
            if (inlineCaption) {
                Box(Modifier.fillMaxHeight().padding(start = if (DesktopPlatform.isMac) 16.dp else 10.dp), contentAlignment = Alignment.CenterStart) {
                    DesktopWindowButtons()
                }
            }
            Row(
                Modifier.weight(1f).fillMaxHeight().padding(start = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(Res.drawable.logo_mark),
                    contentDescription = "Cosmotune",
                    modifier = Modifier.size(width = 28.dp, height = 18.dp),
                    // Apricot as drawn on the dark theme; on the light one the brand's ink, as the phone's mark is (apricot on the pale
                    // ground was nearly invisible).
                    colorFilter = if (com.cosmotune.ui.theme.LocalCosmoColors.current.dark) null
                    else androidx.compose.ui.graphics.ColorFilter.tint(androidx.compose.ui.graphics.Color(com.cosmotune.CosmoBrand.INK)),
                )
                Spacer(Modifier.width(14.dp))
                CosmoIconButton(
                    CosmoIcons.ChevronLeft, DesktopStrings["back", "Back"], back,
                    style = CosmoIconButtonStyle.TONAL, size = 40.dp, enabled = backEnabled,
                    shortcut = if (DesktopPlatform.isMac) "⌥←" else "Alt+Left",
                )
                Spacer(Modifier.weight(1f))
                if (compact && !video && onSearch != null) {
                    CosmoIconButton(CosmoIcons.Search, DesktopStrings["search", "Search"], onSearch, style = CosmoIconButtonStyle.TONAL, size = 40.dp, shortcut = if (DesktopPlatform.isMac) "⌘F" else "Ctrl+K")
                    Spacer(Modifier.width(8.dp))
                }
                // Live now, in every mode: the pill of the match or live show followed, which opens its panel; nothing when none is live.
                DesktopLiveNowPill()
                // An update put off with Later, in every mode: one click opens its card again. It draws nothing otherwise.
                com.cosmotune.desktop.update.DesktopUpdatePill(Modifier.padding(end = 8.dp))
                // The room, on every page and in every mode (the bar is the one piece of chrome they all keep): one click opens it.
                // It draws nothing outside a room.
                com.cosmotune.ui.room.LocalRoomLauncher.current?.takeIf { it.inRoom }?.let { launcher ->
                    com.cosmotune.ui.room.RoomEntryButton(launcher, compact = compact)
                    Spacer(Modifier.width(8.dp))
                }
                CosmoProfileButton(
                    avatarUrl = accountAvatar,
                    name = accountName?.takeIf { it.isNotBlank() } ?: DesktopStrings["accounts", "Accounts"],
                    subtitle = null,
                    entries = if (video) com.cosmotune.video.ui.desktop.videoDesktopDrawerEntries() else entries,
                    onAccount = onOpenAccounts,
                    size = AVATAR_SIZE,
                )
            }
        }
    }
}

/**
 * The Spotlight strip of the top bar ([com.cosmotune.ui.live.LiveNowTopBarPill]) on the desktop's Watch repository: a free stream plays
 * in Watch's player (Watch becomes the mode), a match opens its detail, and a reminder or a followed match's goal is told through the
 * tray when there is one. It takes 8 dp after it only
 * when it shows.
 */
@Composable
private fun DesktopLiveNowPill() {
    // Video's new-video alerts for belled channels, told through the tray (started once per process).
    androidx.compose.runtime.LaunchedEffect(Unit) {
        com.cosmotune.video.graph.watchNewUploads { title, text -> com.cosmotune.music.desktop.DesktopAwtTray.notify(title, text) }
    }
    val settings = com.cosmotune.ui.live.rememberLiveNowSettings()
    val look = com.cosmotune.ui.theme.LocalCosmoShell.current?.settings
    val host = androidx.compose.runtime.remember(settings, look) {
        com.cosmotune.ui.live.LiveNowHost(
            events = { interest -> DesktopWatch.repository.liveEvents(interest) },
            settings = settings,
            play = com.cosmotune.ui.live.watchModePlay(look),
            notify = { title, text -> com.cosmotune.music.desktop.DesktopAwtTray.notify(title, text) },
            // Put away in the tray the window still composes: the pill stops asking until it is back.
            shown = com.cosmotune.music.desktop.DesktopWindowVisibility.visible,
            detail = { event -> DesktopWatch.repository.matchDetail(event) },
            following = {
                com.cosmotune.ui.live.spotlightFollowing(desktopListeningFile(), com.cosmotune.podio.PodioLibrary.desktopFile(),
                    DesktopWatch.repository, look)
            },
        )
    }
    com.cosmotune.ui.live.LiveNowReminders(host)
    androidx.compose.runtime.CompositionLocalProvider(com.cosmotune.ui.live.LocalLiveNow provides host) {
        com.cosmotune.ui.live.LiveNowTopBarPill(Modifier.padding(end = 8.dp))
    }
}

/**
 * Where the floating player bar goes. [content] gets the modifier that places it: it sits 14 dp above the bottom of the window,
 * clear of the sidebar (220 dp and a 16 dp margin) and, while [panelOpen] (the lyrics or queue column, 360 dp), of the column
 * (and a 16 dp margin); the margin follows the column as it slides, over the same 260 ms. In a window narrower than 980 dp
 * (compact) the sidebar is gone and the phone's chrome is the bottom bar, so this draws nothing. It draws nothing either while the
 * mode is Watch, or Video while its own player has something on ([com.cosmotune.video.host.desktopVideoPlaying]): the music player bar
 * stands aside there, and music that plays on under Video's pages keeps its control. Read and Manga keep it under their pages (music plays on under them), except while their reader is open.
 */
@Composable
internal fun CosmoDesktopPlayerBarHost(panelOpen: Boolean, content: @Composable (Modifier) -> Unit) {
    val reading = com.cosmotune.video.host.desktopMangaShown() && com.cosmotune.video.host.DesktopModeHost.readerOpen
    if (com.cosmotune.video.host.desktopVideoShown() && com.cosmotune.video.host.desktopVideoPlaying() || reading || com.cosmotune.video.host.desktopWatchShown()) return
    val reduced = LocalReducedMotion.current
    val end by animateDpAsState(
        if (panelOpen) (ShellMetrics.DESKTOP_SIDE_PANEL_DP + SIDE_MARGIN).dp else SIDE_MARGIN.dp,
        animationSpec = if (reduced) snap() else tween(PANEL_SLIDE_MS, easing = FastOutSlowInEasing),
        label = "player-bar-end",
    )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth < ShellMetrics.DESKTOP_COMPACT_DP.dp) return@BoxWithConstraints
        content(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = (ShellMetrics.DESKTOP_SIDEBAR_DP + SIDE_MARGIN).dp, end = end, bottom = ShellMetrics.DESKTOP_BAR_MARGIN_DP.dp),
        )
    }
}

private val TOP_BAR_HEIGHT: Dp = 56.dp
private val AVATAR_SIZE: Dp = 36.dp
private const val SIDE_MARGIN = 16f
private const val PANEL_SLIDE_MS = 260   // DesktopSidePanelColumn's own SLIDE_MS
