/*
 * Source: FORK.md companion source record TV-0033
 * Adaptations recorded in tv/UPSTREAM_IMPORT.json; authors credited in NOTICE.md.
 */
package com.cosmotune.music.ui.tv.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.cosmotune.music.BuildConfig
import com.cosmotune.music.data.AppUpdateChecker
import com.cosmotune.music.data.settings.AppSettings
import com.cosmotune.music.data.settings.TvSettings
import com.cosmotune.music.ui.MainViewModel
import com.cosmotune.music.ui.tv.TvAppMark
import com.cosmotune.music.ui.tv.components.TvChromePinned
import com.cosmotune.music.ui.tv.components.TvListHeader
import com.cosmotune.music.ui.tv.components.TvListRow
import com.cosmotune.music.ui.tv.components.TvTabPill
import com.cosmotune.music.ui.tv.dialogs.TvAboutDialog
import com.cosmotune.music.ui.tv.dialogs.TvEqualizerDialog
import com.cosmotune.music.ui.tv.dialogs.TvLyricsSourcesDialog
import com.cosmotune.music.ui.tv.dialogs.TvRefreshRateDialog
import com.cosmotune.music.ui.tv.dialogs.TvScrobbleDialog
import com.cosmotune.music.ui.tv.dialogs.TvThemeDialog
import com.cosmotune.music.ui.tv.display.TvRefreshRateController
import com.cosmotune.music.ui.tv.personalization.AppThemeOption
import com.cosmotune.music.ui.tv.theme.TvDimensions
import com.cosmotune.music.ui.tv.theme.TvGlass
import com.cosmotune.music.ui.tv.theme.TvType
import com.cosmotune.ui.settings.SETTINGS_MODE_PAGES
import com.cosmotune.ui.settings.SettingsCategory
import com.cosmotune.ui.settings.title
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Discord Rich Presence is hidden on TV for now; TvDiscordDialog is kept for when it returns.
private enum class SettingsSheet { Providers, HomeSections, AudioModels, ListeningDevice, Theme, RefreshRate, Equalizer, Scrobbling, LyricsSources, About }

private enum class UpdateCheck { Idle, Checking, Checked, Failed }

private const val DefaultBlurb = "Playback, sound and display preferences for Cosmotune on this TV."

@Composable
internal fun TvCommonSettingsScreen(
    category: SettingsCategory,
    onSelect: (SettingsCategory) -> Unit,
    sectionFocus: FocusRequester,
    viewModel: MainViewModel,
    onOpenAccount: () -> Unit,
    onRunSetupAgain: () -> Unit,
    onOpenRemote: () -> Unit,
) {
    TvChromePinned()
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().padding(top = TvDimensions.ContentTop)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup()
                .padding(horizontal = TvDimensions.SafeMarginHorizontal, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            (listOf(SettingsCategory.ALL) + SETTINGS_MODE_PAGES).forEach { page ->
                val label = if (page == SettingsCategory.ALL) "General & Music" else page.title()
                TvTabPill(label, selected = page == category, onClick = { onSelect(page) },
                    modifier = Modifier.then(if (page == category) Modifier.focusRequester(sectionFocus) else Modifier)
                        .semantics { role = Role.Tab; selected = page == category })
            }
        }
        when (category) {
            SettingsCategory.ALL, SettingsCategory.PLAYBACK ->
                TvSettingsScreen(viewModel, onOpenAccount, onRunSetupAgain, onOpenRemote, topPadding = 0.dp)
            else -> com.cosmotune.ui.theme.CosmoLookTheme(dark = true, legacy = { it() }) {
                androidx.compose.runtime.key(category) {
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                        .padding(horizontal = TvDimensions.SafeMarginHorizontal, vertical = 10.dp)) {
                        when (category) {
                            SettingsCategory.VIDEO -> {
                                val graph = remember(context.applicationContext) {
                                    com.cosmotune.video.graph.androidVideoGraph(context.applicationContext)
                                }
                                var query by remember { mutableStateOf("") }
                                var previous by remember { mutableStateOf("") }
                                var result by remember { mutableStateOf<String?>(null) }
                                val highlight = remember { com.cosmotune.ui.settings.SettingsHighlight() }
                                androidx.activity.compose.BackHandler(query.isNotBlank() || previous.isNotBlank()) {
                                    query = previous
                                    previous = ""
                                }
                                com.cosmotune.ui.settings.SettingsSearchPill(query, {
                                    query = it
                                    previous = ""
                                    result = null
                                }, "Search Video settings")
                                if (query.isNotBlank()) {
                                    val index = com.cosmotune.video.ui.settings.videoSettingsItems()
                                    com.cosmotune.ui.settings.SettingsSearchResults(
                                        com.cosmotune.ui.settings.SettingsIndex.search(index, query), query,
                                        onPick = { item ->
                                            previous = query
                                            result = item.id
                                            query = ""
                                            highlight.flash(item.title)
                                        }, restoreFocusId = result,
                                    )
                                } else androidx.compose.runtime.CompositionLocalProvider(com.cosmotune.ui.settings.LocalSettingsHighlight provides highlight) {
                                    com.cosmotune.video.ui.settings.VideoCommonSettings(graph, wide = true)
                                }
                            }
                            SettingsCategory.WATCH -> {
                                val repository = remember(context) { com.cosmotune.music.watch.AndroidWatch.repository(context) }
                                val downloads = remember(context) { com.cosmotune.music.watch.AndroidWatch.downloads(context) }
                                com.cosmotune.ui.watch.ProvideWatch(repository = repository, downloads = downloads,
                                    qrCode = { payload, size -> com.cosmotune.music.ui.components.QrCode(payload, size = size) }) {
                                    com.cosmotune.ui.watch.WatchCommonSettings()
                                }
                            }
                            SettingsCategory.PODIO -> com.cosmotune.podio.PhonePodioSettings()
                            SettingsCategory.READ -> com.cosmotune.reading.ui.ReadSettingsSection()
                            SettingsCategory.MANGA -> com.cosmotune.manga.ui.MangaSettingsSection()
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}

/**
 * Settings, as tvOS lays it out: the app on the left with a plain description of
 * whatever row has focus, the grouped rows on the right. Values are written out
 * ("On", "6 s") and change in place on select; rows that need a choice open one.
 */
@Composable
fun TvSettingsScreen(
    viewModel: MainViewModel,
    onOpenAccount: () -> Unit,
    onRunSetupAgain: () -> Unit,
    onOpenRemote: () -> Unit,
    modifier: Modifier = Modifier,
    topPadding: Dp = TvDimensions.ContentTop,
) {
    TvChromePinned()
    val signedIn by viewModel.signedIn.collectAsState()
    val account by viewModel.account.collectAsState()

    val extras = com.cosmotune.settings.Extras.settings
    val pureAudio by extras.pureAudio.collectAsState()
    val automix by AppSettings.smartFadeEnabled.collectAsState()
    val crossfade by AppSettings.crossfadeSeconds.collectAsState()
    val autoplay by AppSettings.autoplay.collectAsState()
    val skipSilence by AppSettings.skipSilence.collectAsState()
    val receiver by TvSettings.tvWatchReceiver.collectAsState()
    val rooms = com.cosmotune.ui.room.LocalRoomLauncher.current
    val eqEnabled by AppSettings.equalizerEnabled.collectAsState()
    val spatial by TvSettings.spatialAudioEnabled.collectAsState()
    val loudness by AppSettings.loudnessNormalization.collectAsState()
    val usbDac by AppSettings.preferUsbDac.collectAsState()
    val syncedLyrics by AppSettings.syncedLyrics.collectAsState()
    val lyricsSources by AppSettings.lyricsSources.collectAsState()
    val canvas by AppSettings.animatedCanvas.collectAsState()
    val lyricsCanvas by TvSettings.tvLyricsCanvasEnabled.collectAsState()
    val nerdStats by AppSettings.showNerdStats.collectAsState()
    val themeId by TvSettings.tvTheme.collectAsState()
    val uiScale by TvSettings.tvUiScale.collectAsState()
    val refreshRate by TvRefreshRateController.preference.collectAsState()
    val reduceMotion by AppSettings.reduceAnimation.collectAsState()
    val reduceTransparency by AppSettings.reduceDynamicBlur.collectAsState()
    val downloadSettings = com.cosmotune.ui.settings.rememberCosmoLookSettings()
    val playlistSchedule by downloadSettings.playlistDownloadSchedule.collectAsState()
    val aacDownloads by downloadSettings.aacDownloads.collectAsState()
    val exportDownloads by AppSettings.exportDownloads.collectAsState()

    var blurb by remember { mutableStateOf(DefaultBlurb) }
    var sheet by remember { mutableStateOf<SettingsSheet?>(null) }
    val update by AppUpdateChecker.available.collectAsState()
    var check by remember { mutableStateOf(UpdateCheck.Idle) }
    val scope = rememberCoroutineScope()

    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(top = topPadding),
    ) {
        Column(
            modifier = Modifier
                .weight(0.42f)
                .fillMaxHeight()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            TvAppMark(size = 120.dp)
            Spacer(modifier = Modifier.height(22.dp))
            AnimatedContent(
                targetState = blurb,
                transitionSpec = { fadeIn().togetherWith(fadeOut()) },
                label = "settingsBlurb",
            ) { text ->
                Text(
                    text = text,
                    style = TvType.Callout,
                    color = TvGlass.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 272.dp),
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(0.58f)
                .fillMaxHeight(),
            // Room round each row for the focus ring (its gap, its width and the lift), so a focused row never rings into the next.
            contentPadding = PaddingValues(start = 10.dp, end = TvDimensions.SafeMarginHorizontal, top = 10.dp, bottom = 38.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { TvListHeader("Account") }
            item {
                TvListRow(
                    title = "YouTube Music",
                    value = if (signedIn) account?.name ?: "Signed in" else "Sign in",
                    onFocused = { blurb = "Your library, playlists and recommendations come from this account." },
                    onClick = onOpenAccount,
                )
            }

            item { TvListHeader("Connections") }
            item {
                TvListRow(
                    title = "Provider packages", value = "Manage",
                    onFocused = { blurb = "Review music providers, check updates and manage access on this TV." },
                    onClick = { sheet = SettingsSheet.Providers },
                )
            }
            if (rooms != null) item {
                TvListRow(title = "Listen Together", value = if (rooms.inRoom) "Open room" else "Create or join",
                    onFocused = { blurb = "Play music together. Join with a code or invite others from the People tab." },
                    onClick = rooms::openRoom)
            }
            item {
                TvListRow(title = "Phone remote", value = "Pair browser",
                    onFocused = { blurb = "Pair a phone on your local network for playback, volume and music search. Changing profiles disconnects clients." },
                    onClick = onOpenRemote)
            }
            item {
                TvListRow(title = "Play from your phone", value = onOff(receiver),
                    onFocused = { blurb = "Videos sent with Play on a TV from Cosmotune on a phone or computer, or any DLNA app on the same Wi-Fi, play in Watch here. The sender's play, pause, seek and volume work too." },
                    onClick = { TvSettings.setTvWatchReceiver(!receiver) })
            }
            item { TvListHeader("Playback") }
            item {
                TvListRow(
                    title = com.cosmotune.ui.settings.SoundExtrasText.PURE_AUDIO,
                    value = onOff(pureAudio),
                    onFocused = { blurb = com.cosmotune.ui.settings.SoundExtrasText.PURE_AUDIO_LINE },
                    onClick = { extras.setPureAudio(!pureAudio) },
                )
            }
            item {
                TvListRow(
                    title = "Automix",
                    value = if (pureAudio) "Paused" else onOff(automix),
                    onFocused = { blurb = "Blends one song into the next, matched to their tempo." },
                    onClick = { AppSettings.setSmartFadeEnabled(!automix) },
                )
            }
            item {
                TvListRow(
                    title = "Audio models",
                    value = "Manage",
                    onFocused = { blurb = "Download or remove beat and vocal detection." },
                    onClick = { sheet = SettingsSheet.AudioModels },
                )
            }
            item {
                TvListRow(
                    title = "Listening device",
                    value = "Profile",
                    onFocused = { blurb = "Check your output and compare headphone tuning." },
                    onClick = { sheet = SettingsSheet.ListeningDevice },
                )
            }
            item {
                TvListRow(
                    title = "Crossfade",
                    value = if (pureAudio) "Paused" else if (crossfade > 0) "$crossfade s" else "Off",
                    onFocused = { blurb = "Fades each song out as the next one fades in. Select to change the length." },
                    onClick = {
                        AppSettings.setCrossfadeSeconds(
                            when (crossfade) {
                                0 -> 3
                                3 -> 6
                                6 -> 10
                                else -> 0
                            },
                        )
                    },
                )
            }
            item {
                TvListRow(
                    title = "Autoplay",
                    value = onOff(autoplay),
                    onFocused = { blurb = "When the queue ends, keeps playing music similar to what you were listening to." },
                    onClick = { AppSettings.setAutoplay(!autoplay) },
                )
            }
            item {
                TvListRow(
                    title = "Skip silence",
                    value = if (pureAudio) "Paused" else onOff(skipSilence),
                    onFocused = { blurb = "Skips over silent stretches at the start and end of songs." },
                    onClick = { AppSettings.setSkipSilence(!skipSilence) },
                )
            }

            item { TvListHeader("Sound") }
            item {
                TvListRow(
                    title = "Equaliser",
                    value = if (pureAudio) "Paused" else onOff(eqEnabled),
                    onFocused = { blurb = "Shape the sound with presets or seven bands of your own." },
                    onClick = { sheet = SettingsSheet.Equalizer },
                )
            }
            item {
                TvListRow(
                    title = "Spatial audio",
                    value = if (pureAudio) "Paused" else onOff(spatial),
                    onFocused = { blurb = "Widens stereo music using the TV's audio virtualizer, where it has one." },
                    onClick = {
                        TvSettings.setSpatialAudioEnabled(!spatial)
                    },
                )
            }
            item {
                TvListRow(
                    title = "Sound check",
                    value = if (pureAudio) "Paused" else onOff(loudness),
                    onFocused = { blurb = "Plays every song at the same perceived loudness." },
                    onClick = { AppSettings.setLoudnessNormalization(!loudness) },
                )
            }
            item {
                TvListRow(
                    title = "USB DAC",
                    value = onOff(usbDac),
                    onFocused = { blurb = "Prefers a connected USB DAC. The output format depends on Android and the DAC." },
                    onClick = { AppSettings.setPreferUsbDac(!usbDac) },
                )
            }

            item { TvListHeader("Music downloads") }
            item {
                TvListRow(
                    title = "Playlist schedule",
                    value = playlistSchedule.label,
                    onFocused = { blurb = "Turn on Keep downloaded on a YouTube Music playlist. Select here to change how often this TV checks on an unmetered network." },
                    onClick = {
                        val options = com.cosmotune.settings.PlaylistDownloadSchedule.entries
                        downloadSettings.setPlaylistDownloadSchedule(options[(playlistSchedule.ordinal + 1) % options.size])
                    },
                )
            }
            item {
                TvListRow(
                    title = "YouTube downloads",
                    value = if (exportDownloads || aacDownloads) "AAC / M4A" else "Opus / WebM",
                    enabled = !exportDownloads,
                    subtitle = if (exportDownloads) "Music folder exports require AAC" else null,
                    onFocused = { blurb = "Choose the format for new YouTube downloads. Streaming and other sources keep their settings. An unavailable format shows a download error." },
                    onClick = { downloadSettings.setAacDownloads(!aacDownloads) },
                )
            }
            item { TvListHeader("Now playing") }
            item {
                TvListRow(
                    title = "Synced lyrics",
                    value = onOff(syncedLyrics),
                    onFocused = { blurb = "Lyrics that follow along with the song, line by line." },
                    onClick = { AppSettings.setSyncedLyrics(!syncedLyrics) },
                )
            }
            item {
                TvListRow(
                    title = "Lyrics sources",
                    value = "${lyricsSources.size} On",
                    onFocused = { blurb = "Choose which lyric databases to ask, and in what order." },
                    onClick = { sheet = SettingsSheet.LyricsSources },
                )
            }
            item {
                TvListRow(
                    title = "Motion artwork",
                    value = onOff(canvas),
                    onFocused = { blurb = "Plays a song's looping video artwork behind the player, when it has one." },
                    onClick = { AppSettings.setAnimatedCanvas(!canvas) },
                )
            }
            item {
                TvListRow(
                    title = "Motion artwork in lyrics",
                    value = onOff(lyricsCanvas),
                    onFocused = { blurb = "Keeps the video artwork playing behind full-screen lyrics." },
                    onClick = { TvSettings.setTvLyricsCanvasEnabled(!lyricsCanvas) },
                )
            }
            item {
                TvListRow(
                    title = "Stats for nerds",
                    value = onOff(nerdStats),
                    onFocused = { blurb = "Shows the codec, bitrate and sample rate of what's playing." },
                    onClick = { AppSettings.setShowNerdStats(!nerdStats) },
                )
            }

            item { TvListHeader("Display") }
            item {
                TvListRow(
                    title = "Home sections",
                    value = "Arrange",
                    onFocused = { blurb = "Show, pin and reorder music shelves." },
                    onClick = { sheet = SettingsSheet.HomeSections },
                )
            }
            item {
                TvListRow(
                    title = "Appearance",
                    value = AppThemeOption.fromId(themeId).title,
                    onFocused = { blurb = "The background behind Cosmotune's pages." },
                    onClick = { sheet = SettingsSheet.Theme },
                )
            }
            item {
                TvListRow(
                    title = "Interface size",
                    value = "${(uiScale * 100).toInt()}%",
                    onFocused = { blurb = "Makes everything larger or smaller. Select to step through sizes." },
                    onClick = {
                        val steps = listOf(0.8f, 0.9f, 1f, 1.1f, 1.2f, 1.3f)
                        val next = steps.firstOrNull { it > uiScale + 0.01f } ?: steps.first()
                        TvSettings.setTvUiScale(next)
                    },
                )
            }
            item {
                TvListRow(
                    title = "Refresh rate",
                    value = refreshRate.label.substringBefore(" ("),
                    onFocused = { blurb = "How often the screen redraws while you browse." },
                    onClick = { sheet = SettingsSheet.RefreshRate },
                )
            }
            item {
                TvListRow(
                    title = "Reduce motion",
                    value = onOff(reduceMotion),
                    onFocused = { blurb = "Calms the moving background and other decorative animation." },
                    onClick = { AppSettings.setReduceAnimation(!reduceMotion) },
                )
            }
            item {
                TvListRow(
                    title = "Reduce transparency",
                    value = onOff(reduceTransparency),
                    onFocused = { blurb = "Replaces blurred backgrounds with solid ones. Helps on slower TVs." },
                    onClick = { AppSettings.setReduceDynamicBlur(!reduceTransparency) },
                )
            }

            item { TvListHeader("Connections") }
            item {
                TvListRow(
                    title = "Scrobbling",
                    onFocused = { blurb = "Last.fm and ListenBrainz." },
                    onClick = { sheet = SettingsSheet.Scrobbling },
                )
            }

            item { TvListHeader("General") }
            item(key = "check-for-updates") {
                TvListRow(
                    title = "Check for updates",
                    subtitle = when (check) {
                        UpdateCheck.Idle -> "Installed version ${BuildConfig.VERSION_NAME}"
                        UpdateCheck.Checking -> "Checking for updates…"
                        UpdateCheck.Checked -> update?.let { "Version ${it.version} available" } ?: "Cosmotune TV is up to date"
                        UpdateCheck.Failed -> "Couldn’t check for updates. Check your connection and try again."
                    },
                    modifier = Modifier.testTag("tv:check-for-updates").semantics { liveRegion = LiveRegionMode.Polite },
                    onFocused = { blurb = "Check for the latest Cosmotune release for this TV." },
                    onClick = {
                        // Keep the row focused during the request. A second press must not start a second check.
                        if (check != UpdateCheck.Checking) {
                            check = UpdateCheck.Checking
                            scope.launch {
                                val success = try {
                                    AppUpdateChecker.checkManually()
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    false
                                }
                                check = if (success) UpdateCheck.Checked else UpdateCheck.Failed
                                if (success && sheet == null) AppUpdateChecker.requestOffer()
                            }
                        }
                    },
                )
            }
            if (update != null) {
                item(key = "software-update") {
                    TvListRow(
                        title = "Software update",
                        value = "${update?.version.orEmpty()} available",
                        onFocused = { blurb = "Download and install the new version of Cosmotune for TV." },
                        onClick = AppUpdateChecker::requestOffer,
                    )
                }
            }
            item {
                TvListRow(
                    title = "Set up again",
                    onFocused = { blurb = "Go through the first-time setup again." },
                    onClick = onRunSetupAgain,
                )
            }
            item {
                TvListRow(
                    title = "About",
                    value = BuildConfig.VERSION_NAME,
                    onFocused = { blurb = DefaultBlurb },
                    onClick = { sheet = SettingsSheet.About },
                )
            }
        }
    }

    when (sheet) {
        SettingsSheet.Providers -> com.cosmotune.ui.theme.CosmoLookTheme(dark = true, legacy = { it() }) {
            com.cosmotune.ui.providers.ProviderPackagesDialog(onDismiss = { sheet = null })
        }
        SettingsSheet.HomeSections -> androidx.compose.ui.window.Dialog(onDismissRequest = { sheet = null }) {
            com.cosmotune.ui.theme.CosmoLookTheme(dark = true, legacy = { it() }) {
                androidx.compose.material3.Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)) {
                    com.cosmotune.ui.settings.HomeSectionsSetting(Modifier.verticalScroll(rememberScrollState()).padding(16.dp))
                }
            }
        }
        SettingsSheet.AudioModels -> com.cosmotune.music.ui.player.AndroidAudioModels { sheet = null }
        SettingsSheet.ListeningDevice -> com.cosmotune.music.ui.player.AndroidListeningDeviceDialog { sheet = null }
        SettingsSheet.Theme -> TvThemeDialog(onDismiss = { sheet = null })
        SettingsSheet.RefreshRate -> TvRefreshRateDialog(onDismiss = { sheet = null })
        SettingsSheet.Equalizer -> TvEqualizerDialog(onDismiss = { sheet = null })
        SettingsSheet.Scrobbling -> TvScrobbleDialog(onDismiss = { sheet = null })
        SettingsSheet.LyricsSources -> TvLyricsSourcesDialog(onDismiss = { sheet = null })
        SettingsSheet.About -> TvAboutDialog(onDismiss = { sheet = null })
        null -> Unit
    }
}

private fun onOff(value: Boolean) = if (value) "On" else "Off"
