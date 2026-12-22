package com.cosmotune.music.ui.player

import com.cosmotune.music.wear.WearBridge
import com.cosmotune.music.playback.toMediaItem
import android.content.Context
import android.database.ContentObserver
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cosmotune.music.data.canvas.CanvasArtwork
import com.cosmotune.music.data.canvas.CanvasRepository
import com.cosmotune.music.data.listentogether.ListenTogether
import com.cosmotune.music.data.lyrics.LyricLine
import com.cosmotune.music.data.lyrics.LyricsTranslation
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.settings.AppSettings
import com.cosmotune.music.data.settings.LastPlayerScreen
import com.cosmotune.music.playback.AudioOutputStatus
import com.cosmotune.music.playback.AudioRouting
import com.cosmotune.music.playback.cast.CastController
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The phone's answers to [PlayerHost]: AppSettings, the Media3 Canvas decoder,
 * AudioRouting and the music stream's volume, the party, and the lyric
 * translation endpoint — each exactly what the player read directly before it
 * moved into the shared module.
 */
class AndroidPlayerHost(context: Context) : PlayerHost {
    override val bluetoothReconnectSupported = true
    private val app = context.applicationContext

    override fun analysisDirectory(): java.io.File = app.filesDir
    override fun karaokeDirectory() = app.cacheDir.resolve("ai-karaoke")

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    override fun karaokeSource(song: Song): com.cosmotune.audio.karaoke.KaraokeSource? {
        if (song.videoId.startsWith("podio:")) return null
        return com.cosmotune.audio.karaoke.KaraokeSource { consume ->
            val cache = com.cosmotune.music.playback.AudioCache
            // A quality switch keeps the song ID but replaces the request URI
            // and its cache key. Decode the rendition the listener actually hears.
            val uri = kotlinx.coroutines.withContext(Dispatchers.Main.immediate) {
                cache.playingUri?.invoke(song.videoId)
            } ?: requireNotNull(song.toMediaItem().localConfiguration?.uri)
            val local = uri.scheme == "content" || uri.scheme == "file"
            if (!local && !cache.isFullyCached(uri)) {
                val size = cache.contentLengthOf(uri)
                check(size in 1L..64L * 1024 * 1024)
                cache.warmRange(uri, 0L, size)
            }
            val input = if (local) null else requireNotNull(cache.mediaDataSource(uri))
            input.use {
                com.cosmotune.music.playback.smart.AudioDecoder.renderStereo(it, app, uri, consume)
            }
        }
    }

    override fun localChapters(song: Song): List<com.cosmotune.podio.PodcastChapter> =
        song.localUri?.takeIf { it.startsWith("content:") }?.let { uri ->
            runCatching { app.contentResolver.openInputStream(android.net.Uri.parse(uri))?.use(com.cosmotune.podio.Id3Chapters::readStream) }.getOrNull()
        } ?: super.localChapters(song)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = Handler(Looper.getMainLooper())

    override val settings: PlayerSettingsSource = object : PlayerSettingsSource {
        override val animatedCanvas get() = AppSettings.animatedCanvas
        override val audioQualityCellular get() = AppSettings.audioQualityCellular
        override val audioQualityWifi get() = AppSettings.audioQualityWifi
        override val canvasOverCellular get() = AppSettings.canvasOverCellular
        override val fullBleedArtwork get() = AppSettings.fullBleedArtwork
        override val hideSongStatus get() = AppSettings.hideSongStatus
        override val showQueueHistory get() = AppSettings.showQueueHistory
        override val hideVolumeBar get() = AppSettings.hideVolumeBar
        override val hideStatusBar get() = AppSettings.hideStatusBarInPlayer
        override val lastPlayerScreen get() = AppSettings.lastPlayerScreen
        override val legacyMeshGradient get() = AppSettings.legacyMeshGradient
        override val lyricsBlur get() = AppSettings.lyricsBlur
        override val lyricsOffsetMs get() = AppSettings.lyricsOffsetMs
        override val lyricsSourceOrder get() = AppSettings.lyricsSourceOrder
        override val meteredConnection get() = AppSettings.meteredConnection
        override val openCanvasEnabled get() = AppSettings.openCanvasEnabled
        override val openCanvasResolution get() = AppSettings.openCanvasResolution
        override val preferUsbDac get() = AppSettings.preferUsbDac
        override val prioritizeSpotifyCanvas get() = AppSettings.prioritizeSpotifyCanvas
        override val reduceAnimation get() = AppSettings.reduceAnimation
        override val reduceDynamicBlur get() = AppSettings.reduceDynamicBlur
        override val showNerdStats get() = AppSettings.showNerdStats
        override val smartAnalysis get() = AppSettings.smartAnalysis
        override val smartFadeEnabled = combine(AppSettings.smartFadeEnabled, AppSettings.pureAudioActive) { on, pure ->
            on && !pure
        }.stateIn(scope, SharingStarted.Eagerly, AppSettings.smartFadeEnabled.value && !AppSettings.pureAudioActive.value)
        override val smartMixInProgress get() = AppSettings.smartMixInProgress
        override val smartMixBlend get() = AppSettings.smartMixBlend
        override val smartTransitionWindow get() = AppSettings.smartTransitionWindow
        override val spotifyCanvasAutoHide get() = AppSettings.spotifyCanvasAutoHide
        override val syncedLyrics get() = AppSettings.syncedLyrics
        override val translationLanguage get() = AppSettings.translationLanguage
        override val versionAlignmentInProgress get() = AppSettings.versionAlignmentInProgress

        override fun setLastPlayerScreen(value: LastPlayerScreen) = AppSettings.setLastPlayerScreen(value)
        override fun setLyricsOffsetMs(value: Int) = AppSettings.setLyricsOffsetMs(value)
    }

    override fun cachedCanvas(song: Song): CanvasArtwork? = CanvasRepository.cached(song)

    override suspend fun canvasFor(song: Song): CanvasArtwork? = CanvasRepository.canvasFor(song)

    override suspend fun canvasFor(song: Song, provisional: (CanvasArtwork) -> Unit): CanvasArtwork? =
        CanvasRepository.canvasFor(song, provisional)

    // The queue's next song: its music-video search yields to the playing song's.
    override suspend fun prefetchCanvas(song: Song) {
        CanvasRepository.canvasFor(song, background = true)
    }

    // A pick is rare; the remembered answers of the other songs are found again in OpenCanvas's own store at once.
    override fun forgetCanvas(song: Song) = CanvasRepository.forgetSong(song.videoId)

    @Composable
    override fun CanvasVideo(spec: CanvasVideoSpec, modifier: Modifier) = AndroidCanvasVideo(spec, modifier)

    @Composable
    override fun rememberRemoteArtworkUrl(song: Song?): String? =
        com.cosmotune.music.ui.components.rememberRemoteArtworkUrl(song)

    // Lazy, all three: the player is not the first thing the process does, and
    // none of these objects should be woken for a launch that never opens it.
    override val volume: SystemVolume by lazy { CastAwareVolume(MusicStreamVolume(app), scope) }

    @Composable
    override fun rememberAudioOutputs(): List<AudioOutputDevice> {
        val outputs = rememberAndroidAudioOutputs()
        val cast by CastController.state.collectAsStateWithLifecycle()
        val watch by WearBridge.watchOutput.collectAsStateWithLifecycle()
        // While a receiver is the speaker no output of this phone is the one
        // playing, so none of them is lit; the Cast or watch row is.
        return if (cast.casting || watch.active) outputs.map { it.copy(isActive = false) } else outputs
    }

    @Composable
    override fun ListeningDeviceEntry() = AndroidListeningDeviceEntry()

    @Composable
    override fun rememberOutputPicker(onOpen: () -> Unit): () -> Unit = rememberAndroidOutputPicker(onOpen)

    override fun selectAudioOutput(id: Int?) {
        // Picking an output of this phone is picking this phone: the receiver
        // is let go of, and the music carries on here if it was playing.
        if (CastController.state.value.casting) CastController.disconnect(resumeHere = true)
        AudioRouting.select(id)
        WearBridge.leaveWatchOutput()
    }

    override val watchOutput: StateFlow<WatchOutputUi> by lazy {
        WearBridge.watchOutput
            .map { WatchOutputUi(available = it.available, name = it.name, active = it.active) }
            .stateIn(scope, SharingStarted.Eagerly, WatchOutputUi())
    }

    override fun refreshWatchOutput() = WearBridge.refreshWatchOutput(app)

    override fun selectWatchOutput() {
        // One speaker at a time: a receiver lets go first, quietly, and the
        // watch picks the queue up from where the phone's player is.
        if (CastController.state.value.casting) {
            CastController.disconnect(resumeHere = false) { stopped -> if (stopped) WearBridge.selectWatchOutput() }
        } else WearBridge.selectWatchOutput()
    }

    override val outputFormat: StateFlow<OutputFormatUi> by lazy {
        combine(
            AudioOutputStatus.current,
            combine(AppSettings.equalizerEnabled, AppSettings.spatialAudio, AppSettings.loudnessNormalization, ::Triple),
            com.cosmotune.music.data.NerdStats.current,
            AppSettings.pureAudioActive,
            combine(com.cosmotune.settings.Extras.settings.maxVolumePercent, AppSettings.volumeBelowFull, ::Pair),
        ) { status, (eq, spatial, loudness), stats, pure, (cap, reduced) ->
            // What changes the samples on the way out, the same facts the full pipeline's verdict reads.
            val facts = com.cosmotune.music.ui.components.bitExactFacts(
                dsd = stats?.mimeType?.startsWith("audio/dsd") == true,
                outputExact = status.outputExact,
                outputExactDetail = status.outputExactDetail,
                loudnessActive = loudness && status.loudnessGainDb != null,
                eqActive = eq,
                spatialActive = spatial,
                bitPerfectConfirmed = status.bitPerfect.confirmed,
                directActual = status.directPlaybackActual,
                pureAudio = pure,
                volumeCapped = cap < 100,
                volumeBelowFull = reduced,
            )
            status.toOutputFormat().copy(fidelity = facts.takeIf { status.actualSampleRateHz != null })
        }.stateIn(scope, SharingStarted.Eagerly, AudioOutputStatus.current.value.toOutputFormat())
    }

    override val party: StateFlow<PartyUi> by lazy {
        ListenTogether.state
            .map { it.toPartyUi() }
            .stateIn(scope, SharingStarted.Eagerly, ListenTogether.state.value.toPartyUi())
    }

    override suspend fun translateLyrics(
        trackId: String,
        lines: List<LyricLine>,
        targetLanguageTag: String,
    ): LyricsTranslationResult =
        when (val result = LyricsTranslation.translate(trackId, lines, targetLanguageTag)) {
            is LyricsTranslation.Result.Translated -> LyricsTranslationResult.Translated(result.lines)
            is LyricsTranslation.Result.SameLanguage -> LyricsTranslationResult.SameLanguage(result.language)
            LyricsTranslation.Result.Unavailable -> LyricsTranslationResult.Unavailable
        }

    override suspend fun romanizeLyrics(
        trackId: String,
        lines: List<LyricLine>,
        targetLanguageTag: String,
    ): LyricsRomanizationResult =
        when (val result = LyricsTranslation.romanize(trackId, lines, targetLanguageTag)) {
            is LyricsTranslation.RomanizationResult.Romanized -> LyricsRomanizationResult.Romanized(result.lines)
            LyricsTranslation.RomanizationResult.AlreadyRomanized -> LyricsRomanizationResult.AlreadyRomanized
            LyricsTranslation.RomanizationResult.Unavailable -> LyricsRomanizationResult.Unavailable
        }

    override fun showMessage(message: String) {
        main.post { Toast.makeText(app, message, Toast.LENGTH_SHORT).show() }
    }

    override val activeFeatures: StateFlow<ActiveFeaturesUi> by lazy {
        combine(AppSettings.crossfadeSeconds, AppSettings.equalizerEnabled, CastController.state,
            AppSettings.pureAudioActive, WearBridge.watchOutput) { crossfade, eq, cast, pure, watch ->
            ActiveFeaturesUi(crossfade = crossfade > 0 && !pure, equaliser = eq && !pure, castingTo = cast.connectedName,
                pureAudio = pure && !cast.casting && !watch.active)
        }.stateIn(scope, SharingStarted.Eagerly, ActiveFeaturesUi())
    }

    override val castState: StateFlow<CastUi> by lazy {
        CastController.ensureStarted(app)
        CastController.state
            .map { CastUi(supported = it.supported, connectedName = it.connectedName, connecting = it.connecting) }
            .stateIn(scope, SharingStarted.Eagerly, CastUi())
    }

    @Composable
    override fun CastDialog(hazeState: HazeState, onDismiss: () -> Unit) =
        com.cosmotune.music.ui.components.CastDialog(hazeState = hazeState, onDismiss = onDismiss)

    @Composable
    override fun AudioPipelineDialog(hazeState: HazeState, isPlaying: Boolean, onDismiss: () -> Unit) =
        com.cosmotune.music.ui.components.AudioPipelineDialog(
            hazeState = hazeState,
            onDismiss = onDismiss,
            isPlaying = isPlaying,
        )

    // The phone is the platform that can turn picked lyrics into a picture: a
    // bitmap, a canvas, the gallery and the chooser are all Android's here. The
    // desktop has no answer to it, so it never sees the pick mode at all.
    override val lyricsShareAvailable: Boolean get() = true

    @Composable
    override fun LyricsShareSheet(
        hazeState: HazeState,
        request: LyricsShareRequest,
        onDismiss: () -> Unit,
    ) = AndroidLyricsShareSheet(hazeState = hazeState, request = request, onDismiss = onDismiss)

    // The phone is the platform with mobile data; the desktop keeps the default, which draws nothing.
    @Composable
    override fun CanvasMobileDataHint(modifier: Modifier) = AndroidCanvasMobileDataHint(modifier)
}

private fun AudioOutputStatus.Snapshot.toOutputFormat(): OutputFormatUi {
    val encoding = AudioOutputStatus.encodingLabel(this)
    val rate = actualSampleRateHz?.takeIf { it > 0 }
    val summary = if (rate == null) {
        encoding
    } else {
        "$encoding · ${"%.1f".format(Locale.ROOT, rate / 1000f).removeSuffix(".0")} kHz"
    }
    // What the route is *capable* of, read off the negotiated AudioTrack.
    val carriesHiRes = when (actualEncoding) {
        AudioFormat.ENCODING_PCM_24BIT_PACKED,
        AudioFormat.ENCODING_PCM_32BIT,
        AudioFormat.ENCODING_PCM_FLOAT,
        -> true
        else -> (actualSampleRateHz ?: 0) > 48_000
    }
    return OutputFormatUi(summary = summary, carriesHiRes = carriesHiRes, sampleRateHz = rate)
}

private fun ListenTogether.State.toPartyUi() = PartyUi(
    inParty = inParty,
    controlsLocked = controlsLocked,
    members = members,
    you = you,
    code = code,
)

/**
 * The volume bar's level: the receiver's while the music is on one, the music
 * stream's otherwise. The two are different numbers on different devices, and
 * the bar must never show one while moving the other.
 */
private class CastAwareVolume(
    private val system: SystemVolume,
    scope: CoroutineScope,
) : SystemVolume {
    override val level: StateFlow<Float> = combine(
        system.level,
        CastController.volume,
        CastController.state.map { it.casting },
        WearBridge.watchOutput,
    ) { phone, receiver, casting, watch ->
        when {
            casting -> receiver
            watch.active -> watch.volume
            else -> phone
        }
    }
        .stateIn(scope, SharingStarted.Eagerly, system.level.value)

    override fun set(level: Float) {
        when {
            CastController.state.value.casting -> CastController.setVolume(level)
            WearBridge.watchOutput.value.active -> WearBridge.setWatchVolume(level)
            else -> system.set(level)
        }
    }

    override fun refresh() = system.refresh()
}

/**
 * The music stream's volume. Hardware keys and the system panel change it
 * behind the app's back, so Settings is watched and the level follows.
 */
private class MusicStreamVolume(private val context: Context) : SystemVolume {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val _level = MutableStateFlow(read())
    override val level: StateFlow<Float> = _level.asStateFlow()

    init {
        context.contentResolver.registerContentObserver(
            Settings.System.CONTENT_URI,
            true,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = refresh()
            },
        )
    }

    private fun max(): Int = manager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15

    private fun read(): Float =
        (manager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0).toFloat() / max()

    override fun set(level: Float) {
        manager?.setStreamVolume(AudioManager.STREAM_MUSIC, (level * max()).roundToInt(), 0)
    }

    override fun refresh() {
        _level.value = read()
    }
}
