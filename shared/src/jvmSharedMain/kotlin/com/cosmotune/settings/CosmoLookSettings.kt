package com.cosmotune.settings

import com.cosmotune.design.AppMode
import com.cosmotune.design.Intensity
import com.cosmotune.design.VideoView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Where the look settings are kept: SharedPreferences on Android, java.util.prefs on the desktop, a map in tests. The integer
 * pair has default bodies so that a store written before the intensity setting still compiles (it keeps nothing and answers
 * the default).
 */
interface KeyValueStore {
    fun getBoolean(key: String, default: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun getInt(key: String, default: Int): Int = default
    fun putInt(key: String, value: Int) {}
    fun getString(key: String, default: String): String = default
    fun putString(key: String, value: String) {}
}

/**
 * The look's settings (spec section 7; the v2 Settings board) and the colour intensity. Main thread only. The old look and its
 * switch are gone: a `new_look` value an older build stored is never read.
 */
class CosmoLookSettings(private val store: KeyValueStore) {
    private val coverColoursFlow = MutableStateFlow(store.getBoolean(KEY_COVER_COLOURS, true))
    private val intensityFlow = MutableStateFlow(Intensity.clamp(store.getInt(KEY_INTENSITY, Intensity.DEFAULT)))
    private val modeFlow = MutableStateFlow(modeOf(store.getInt(KEY_MODE, AppMode.MUSIC.ordinal)))
    private val npControlsMinimizedFlow = MutableStateFlow(store.getBoolean(KEY_NP_CONTROLS_MINIMIZED, false))
    private val amoledFlow = MutableStateFlow(store.getBoolean(KEY_AMOLED, false))
    private val videoViewFlow = MutableStateFlow(VideoView.kept(store.getInt(KEY_VIDEO_VIEW, VideoView.WHOLE.ordinal)))
    private val fullScreenFillFlow = MutableStateFlow(store.getBoolean(KEY_FULL_SCREEN_FILL, false))
    private val musicVideoFillFlow = MutableStateFlow(store.getBoolean(KEY_MUSIC_VIDEO_FILL, false))
    private val compactRowsFlow = MutableStateFlow(store.getBoolean(KEY_COMPACT_ROWS, false))
    private val artistLoopsFlow = MutableStateFlow(store.getBoolean("artist_loops", true))
    val artistLoops: StateFlow<Boolean> = artistLoopsFlow.asStateFlow()

    fun setArtistLoops(enabled: Boolean) {
        store.putBoolean("artist_loops", enabled)
        artistLoopsFlow.value = enabled
    }
    private val npVideoOffFlow = MutableStateFlow(when (store.getInt(KEY_NP_VIDEO_OFF, -1)) { 1 -> true; 0 -> false; else -> null })
    val coverColours: StateFlow<Boolean> = coverColoursFlow.asStateFlow()

    /** How much colour the cover brings: 0 Calm, 1 Balanced (the default), 2 Rich. See [Intensity.multiplier]. */
    val intensity: StateFlow<Int> = intensityFlow.asStateFlow()

    /**
     * The mode the app opens in (the profile drawer's switch): Music until the owner chooses another. Kept as the enum's ordinal;
     * a stored number that is no mode reads as Music.
     */
    val mode: StateFlow<AppMode> = modeFlow.asStateFlow()

    /**
     * Whether Now Playing's controls are minimized to the slim bar over a video (NP-1). Kept across songs and restarts; false
     * (expanded) until the person minimizes them. It only ever shows while a video plays on the phone's portrait page.
     */
    val nowPlayingControlsMinimized: StateFlow<Boolean> = npControlsMinimizedFlow.asStateFlow()

    /**
     * Pure black behind the dark theme (for OLED panels): the page is black and the surface tiers are lifted neutral greys
     * (`CoverPaletteSpec.amoled`). Off until switched on; the light theme ignores it.
     */
    val amoled: StateFlow<Boolean> = amoledFlow.asStateFlow()

    /**
     * How Now Playing shows a song's video: [VideoView.WHOLE] (its own shape, nothing cut; the default) or [VideoView.FILL]
     * (cut to fill the frame). Cinema is entered per visit and is not kept; a stored Cinema or Mini reads as Whole.
     */
    val videoView: StateFlow<VideoView> = videoViewFlow.asStateFlow()

    /**
     * The size of every list row (Look and colours, Row size): Comfortable (false, the default: 60 dp rows with a 48 dp disc) or
     * Compact (true: 52 dp rows with a 40 dp disc).
     */
    val compactRows: StateFlow<Boolean> = compactRowsFlow.asStateFlow()

    fun setCompactRows(on: Boolean) { store.putBoolean(KEY_COMPACT_ROWS, on); compactRowsFlow.value = on }

    private val scrollTitlesFlow = MutableStateFlow(store.getBoolean(KEY_SCROLL_TITLES, true))

    /** Whether a title too long for its line scrolls (Look and colours, Scroll long titles; the default), or is cut with an ellipsis. */
    val scrollTitles: StateFlow<Boolean> = scrollTitlesFlow.asStateFlow()

    fun setScrollTitles(on: Boolean) { store.putBoolean(KEY_SCROLL_TITLES, on); scrollTitlesFlow.value = on }

    private val interfaceSizeFlow = MutableStateFlow(InterfaceSize.of(store.getInt(KEY_INTERFACE_SIZE, InterfaceSize.DEFAULT.percent)))
    private val textFontFlow = MutableStateFlow(TextFont.named(store.getString(KEY_TEXT_FONT, TextFont.COSMOTUNE.name)))

    /** How large everything is drawn (Look and colours, Interface size): the whole app scales, text and controls together. */
    val interfaceSize: StateFlow<InterfaceSize> = interfaceSizeFlow.asStateFlow()

    /** The font of the app's body text (Look and colours, Text font); headings keep Cosmotune's own. */
    val textFont: StateFlow<TextFont> = textFontFlow.asStateFlow()

    fun setInterfaceSize(size: InterfaceSize) { store.putInt(KEY_INTERFACE_SIZE, size.percent); interfaceSizeFlow.value = size }
    fun setTextFont(font: TextFont) { store.putString(KEY_TEXT_FONT, font.name); textFontFlow.value = font }

    // The file format and the schedule belong to this device. Neither changes the streaming policy.
    private val aacDownloadsFlow = MutableStateFlow(store.getBoolean(KEY_AAC_DOWNLOADS, false))
    val aacDownloads: StateFlow<Boolean> = aacDownloadsFlow.asStateFlow()
    fun requireM4aDownload(export: Boolean = false): Boolean = export || aacDownloads.value

    fun setAacDownloads(on: Boolean) {
        store.putBoolean(KEY_AAC_DOWNLOADS, on)
        aacDownloadsFlow.value = on
    }

    private val playlistScheduleFlow = MutableStateFlow(
        store.getString(KEY_PLAYLIST_SCHEDULE, "").let { name -> PlaylistDownloadSchedule.entries.firstOrNull { it.name == name } }
            ?: PlaylistDownloadSchedule.DAILY,
    )
    val playlistDownloadSchedule: StateFlow<PlaylistDownloadSchedule> = playlistScheduleFlow.asStateFlow()
    fun setPlaylistDownloadSchedule(schedule: PlaylistDownloadSchedule) {
        if (!playlistScheduleFlow.value.enabled && schedule.enabled) setKeepDownloadedCheckedMs(0)
        store.putString(KEY_PLAYLIST_SCHEDULE, schedule.name)
        playlistScheduleFlow.value = schedule
    }

    private val keepDownloadedFlow = MutableStateFlow(readSet(KEY_KEEP_DOWNLOADED))

    /**
     * The playlists kept downloaded (a playlist page's "Keep downloaded" switch), by browse id: their new songs download on Wi-Fi.
     * Kept here, beside the look, because both hosts already keep this store.
     */
    val keepDownloaded: StateFlow<Set<String>> = keepDownloadedFlow.asStateFlow()

    fun setKeepDownloaded(playlistId: String, on: Boolean) {
        val next = if (on) keepDownloadedFlow.value + playlistId else keepDownloadedFlow.value - playlistId
        writeSet(KEY_KEEP_DOWNLOADED, next)
        keepDownloadedFlow.value = next
    }

    /** The songs "Keep downloaded" has already fetched for [playlistId]: one removed from the device later is not fetched again. */
    fun keptSongs(playlistId: String): Set<String> = readSet(KEY_KEPT_PREFIX + playlistId)

    fun addKeptSongs(playlistId: String, ids: Collection<String>) {
        if (ids.isEmpty()) return
        writeSet(KEY_KEPT_PREFIX + playlistId, keptSongs(playlistId) + ids)
    }

    /** When "Keep downloaded" last went over the kept playlists away from their pages (ms since the epoch; 0 for never). */
    fun keepDownloadedCheckedMs(): Long = store.getString(KEY_KEEP_CHECKED, "").toLongOrNull() ?: 0L

    fun setKeepDownloadedCheckedMs(ms: Long) = store.putString(KEY_KEEP_CHECKED, ms.toString())

    private val smartDownloadsFlow = MutableStateFlow(store.getInt(KEY_SMART_DOWNLOADS, 0).coerceAtLeast(0))

    /**
     * Smart downloads: how many of the listener's most played songs are kept downloaded (0 for off; 25, 50 or 100). The songs
     * download on Wi-Fi once a day, and a song this fetched is removed again once it falls well out of the most played.
     */
    val smartDownloads: StateFlow<Int> = smartDownloadsFlow.asStateFlow()

    fun setSmartDownloads(count: Int) {
        val kept = count.coerceAtLeast(0)
        store.putInt(KEY_SMART_DOWNLOADS, kept)
        smartDownloadsFlow.value = kept
    }

    /** The songs Smart downloads fetched itself: the only ones it ever removes. */
    fun smartKept(): Set<String> = readSet(KEY_SMART_KEPT)

    fun setSmartKept(ids: Set<String>) = writeSet(KEY_SMART_KEPT, ids)

    private val localRulesFlow = MutableStateFlow(
        com.cosmotune.listening.LocalLibraryRules(store.getInt(KEY_LOCAL_MIN_SECONDS, 0).coerceAtLeast(0), readFolders()),
    )

    /** The rules for the songs on the device: the shortest song shown, and the folders hidden (Local music settings). */
    val localRules: StateFlow<com.cosmotune.listening.LocalLibraryRules> = localRulesFlow.asStateFlow()

    /** Shelf titles as they are written now: up to 1.0.42 their parts were joined with a dot, and what was hidden then stays hidden. */
    private fun readShelfTitles(key: String): List<String> = readLines(key).map { it.replace(" \u00b7 ", ", ") }.distinct()

    private fun readLines(key: String): List<String> = store.getString(key, "").split('\n').filter { it.isNotBlank() }

    private val autoBackupFlow = MutableStateFlow(store.getInt(KEY_AUTO_BACKUP_DAYS, 0).coerceAtLeast(0))
    private val autoBackupFolderFlow = MutableStateFlow(store.getString(KEY_AUTO_BACKUP_FOLDER, ""))

    /** Days between automatic backups (0 off, 1 daily, 7 weekly), see [com.cosmotune.listening.AutoBackup]. */
    val autoBackupDays: StateFlow<Int> = autoBackupFlow.asStateFlow()

    /** Where automatic backups go: a folder path on the desktop, a document tree address on the phone; empty until chosen. */
    val autoBackupFolder: StateFlow<String> = autoBackupFolderFlow.asStateFlow()

    fun setAutoBackupDays(days: Int) {
        store.putInt(KEY_AUTO_BACKUP_DAYS, days.coerceAtLeast(0))
        autoBackupFlow.value = days.coerceAtLeast(0)
    }

    fun setAutoBackupFolder(folder: String) {
        store.putString(KEY_AUTO_BACKUP_FOLDER, folder)
        autoBackupFolderFlow.value = folder
    }

    /** When the last automatic backup was written (epoch ms), 0 for never. */
    fun autoBackupLast(): Long = store.getString(KEY_AUTO_BACKUP_LAST, "").toLongOrNull() ?: 0L

    fun setAutoBackupLast(ms: Long) = store.putString(KEY_AUTO_BACKUP_LAST, ms.toString())

    private val blockedArtistsFlow = MutableStateFlow(readLines(KEY_BLOCKED_ARTISTS).toSet())
    private val hideExplicitFlow = MutableStateFlow(store.getBoolean(KEY_HIDE_EXPLICIT, false))

    /** The artists the listener blocked (a song menu's "Don't play this artist"), as they were named. */
    val blockedArtists: StateFlow<Set<String>> = blockedArtistsFlow.asStateFlow()

    /** Whether explicit songs are kept out of AutoPlay, radio and Home. */
    val hideExplicit: StateFlow<Boolean> = hideExplicitFlow.asStateFlow()

    // Declared before the init block below, which may use it.
    private val aiScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val hideAiArtistsFlow = MutableStateFlow(store.getBoolean(KEY_HIDE_AI_ARTISTS, false))

    /** Whether artists a community list marks as AI-made are kept out of AutoPlay, radio and Home (off by default). */
    val hideAiArtists: StateFlow<Boolean> = hideAiArtistsFlow.asStateFlow()

    init {
        publishBlocks()
        if (hideAiArtistsFlow.value) loadAiArtists(true)
    }

    fun setHideAiArtists(hide: Boolean) {
        store.putBoolean(KEY_HIDE_AI_ARTISTS, hide)
        hideAiArtistsFlow.value = hide
        loadAiArtists(hide)
    }

    private fun loadAiArtists(on: Boolean) {
        aiScope.launch {
            com.cosmotune.music.data.recommendations.AiArtists.enable(on, java.io.File(System.getProperty("java.io.tmpdir") ?: "."))
        }
    }


    fun setArtistBlocked(name: String, blocked: Boolean) {
        val clean = name.replace('\n', ' ').trim().ifEmpty { return }
        val key = com.cosmotune.music.data.recommendations.MusicBlocks.key(clean)
        val without = blockedArtistsFlow.value.filterNot { com.cosmotune.music.data.recommendations.MusicBlocks.key(it) == key }.toSet()
        val next = if (blocked) without + clean else without
        store.putString(KEY_BLOCKED_ARTISTS, next.joinToString("\n"))
        blockedArtistsFlow.value = next
        publishBlocks()
    }

    fun setHideExplicit(hide: Boolean) {
        store.putBoolean(KEY_HIDE_EXPLICIT, hide)
        hideExplicitFlow.value = hide
        publishBlocks()
    }

    private fun publishBlocks() =
        com.cosmotune.music.data.recommendations.MusicBlocks.update(blockedArtistsFlow.value, hideExplicitFlow.value)

    private val hiddenHomeFlow = MutableStateFlow(readShelfTitles(KEY_HOME_HIDDEN).toSet())

    /**
     * What Home leaves out. Stable section IDs survive a provider changing its label.
     * [HOME_PICK_UP] (the top card) and [HOME_CHIPS] (the quick links and moods).
     */
    val hiddenHome: StateFlow<Set<String>> = hiddenHomeFlow.asStateFlow()

    fun setHomeSectionHidden(section: String, hidden: Boolean) {
        val next = if (hidden) hiddenHomeFlow.value + section else hiddenHomeFlow.value - section
        store.putString(KEY_HOME_HIDDEN, next.joinToString("\n"))
        hiddenHomeFlow.value = next
    }

    data class HomeOrder(val pinned: List<String>, val ordered: List<String>) {
        fun <T> sorted(items: List<T>, key: (T) -> String): List<T> {
            if (pinned.isEmpty() && ordered.isEmpty()) return items
            val positions = (pinned + ordered).distinct().withIndex().associate { it.value to it.index }
            return items.sortedBy { positions[key(it)] ?: Int.MAX_VALUE }
        }
    }

    private val orderFlow = MutableStateFlow(HomeOrder(readLines(KEY_HOME_PINNED), readLines(KEY_HOME_ORDER)))
    val homeOrder = orderFlow.asStateFlow()
    private val labelsFlow = MutableStateFlow(readLines(KEY_HOME_LABELS).filter { '\t' in it }
        .associate { it.substringBefore('\t') to it.substringAfter('\t') })
    val homeLabels = labelsFlow.asStateFlow()

    /** Keep sections from unavailable sources when another source responds first. */
    fun rememberFeed(rows: List<com.cosmotune.music.data.model.HomeShelf>) {
        if (rows.isEmpty()) return
        val labels = rows.filter { it.items.isNotEmpty() && it.preferenceKey != it.title }
            .associate { it.preferenceKey to it.title.replace(Regex("[\\r\\n\\t]"), " ").take(160) }
        val old = hiddenHomeFlow.value
        val migrated = (old - labels.values.toSet()) + labels.filterValues { it in old }.keys
        if (migrated != old) {
            store.putString(KEY_HOME_HIDDEN, migrated.joinToString("\n"))
            hiddenHomeFlow.value = migrated
        }
        val remembered = homeShelvesFlow.value.filterNot { it in labels.values }
        val keys = rows.filter { it.items.isNotEmpty() }.map { it.preferenceKey }
        val next = (orderFlow.value.pinned + keys + remembered).map { it.replace('\n', ' ').trim() }
            .filter { it.isNotEmpty() }.distinct().take(MAX_HOME_SHELVES)
        val names = (labelsFlow.value + labels).filterKeys { it in next }
        if (names != labelsFlow.value) {
            store.putString(KEY_HOME_LABELS, names.entries.joinToString("\n") { (k, v) -> "$k\t$v" })
            labelsFlow.value = names
        }
        if (next != homeShelvesFlow.value) {
            store.putString(KEY_HOME_SEEN, next.joinToString("\n"))
            homeShelvesFlow.value = next
        }
    }

    fun pinHomeShelf(key: String) {
        if (key !in homeShelvesFlow.value) return
        val old = orderFlow.value
        val pinned = if (key in old.pinned) old.pinned - key else old.pinned + key
        store.putString(KEY_HOME_PINNED, pinned.joinToString("\n"))
        orderFlow.value = old.copy(pinned = pinned)
    }

    fun moveHomeShelf(key: String, change: Int) {
        val old = orderFlow.value
        val pinned = key in old.pinned
        val group = old.sorted(homeShelvesFlow.value) { it }.filter { (it in old.pinned) == pinned }.toMutableList()
        val from = group.indexOf(key)
        if (from < 0 || change !in listOf(-1, 1) || from + change !in group.indices) return
        group.add(from + change, group.removeAt(from))
        if (pinned) {
            store.putString(KEY_HOME_PINNED, group.joinToString("\n"))
            orderFlow.value = old.copy(pinned = group)
        } else {
            val order = (group + old.ordered).distinct().take(MAX_HOME_SHELVES)
            store.putString(KEY_HOME_ORDER, order.joinToString("\n"))
            orderFlow.value = old.copy(ordered = order)
        }
    }

    private val homeShelvesFlow = MutableStateFlow(readShelfTitles(KEY_HOME_SEEN))

    /** The shelf titles Home last showed, in their order: the list the Home sections setting offers. */
    val homeShelves: StateFlow<List<String>> = homeShelvesFlow.asStateFlow()

    fun rememberHomeShelves(titles: List<String>) {
        val next = (titles + homeShelvesFlow.value).map { it.replace('\n', ' ').trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_HOME_SHELVES)
        if (next == homeShelvesFlow.value) return
        store.putString(KEY_HOME_SEEN, next.joinToString("\n"))
        homeShelvesFlow.value = next
    }

    /** Folder paths can hold commas, so they are kept a line each. */
    private fun readFolders(): Set<String> = store.getString(KEY_LOCAL_HIDDEN_FOLDERS, "").split('\n').filter { it.isNotBlank() }.toSet()

    fun setLocalMinSeconds(seconds: Int) {
        store.putInt(KEY_LOCAL_MIN_SECONDS, seconds.coerceAtLeast(0))
        localRulesFlow.value = localRulesFlow.value.copy(minSeconds = seconds.coerceAtLeast(0))
    }

    fun setLocalFolderHidden(folder: String, hidden: Boolean) {
        val next = if (hidden) localRulesFlow.value.hiddenFolders + folder else localRulesFlow.value.hiddenFolders - folder
        store.putString(KEY_LOCAL_HIDDEN_FOLDERS, next.joinToString("\n"))
        localRulesFlow.value = localRulesFlow.value.copy(hiddenFolders = next)
    }

    private fun readSet(key: String): Set<String> = store.getString(key, "").split(SET_SEPARATOR).filter { it.isNotBlank() }.toSet()

    /** At most the last [MAX_SET] entries: a preferences value has a length limit on the desktop (8 KiB). */
    private fun writeSet(key: String, value: Set<String>) = store.putString(key, value.toList().takeLast(MAX_SET).joinToString(SET_SEPARATOR))

    /**
     * Whether Now Playing's video was turned off (its menu's Off) or back on, kept across restarts; null until the person
     * chooses, when the video follows reduced motion.
     */
    val nowPlayingVideoOff: StateFlow<Boolean?> = npVideoOffFlow.asStateFlow()

    fun setNowPlayingVideoOff(off: Boolean) { store.putInt(KEY_NP_VIDEO_OFF, if (off) 1 else 0); npVideoOffFlow.value = off }

    fun setVideoView(view: VideoView) {
        val kept = VideoView.kept(view.ordinal)
        store.putInt(KEY_VIDEO_VIEW, kept.ordinal)
        videoViewFlow.value = kept
    }

    /**
     * Whether the full-screen player (Now Playing's Cinema, Video's and Watch's full screen) fills the screen, cutting the top and
     * bottom (a pinch out), or shows the picture at its own shape (a pinch in; the default). One choice for all three.
     */
    val fullScreenFill: StateFlow<Boolean> = fullScreenFillFlow.asStateFlow()
    val musicVideoFill: StateFlow<Boolean> = musicVideoFillFlow.asStateFlow()

    fun setMusicVideoFill(fill: Boolean) {
        store.putBoolean(KEY_MUSIC_VIDEO_FILL, fill)
        musicVideoFillFlow.value = fill
    }

    fun setFullScreenFill(fill: Boolean) {
        store.putBoolean(KEY_FULL_SCREEN_FILL, fill)
        fullScreenFillFlow.value = fill
    }

    fun setAmoled(on: Boolean) { store.putBoolean(KEY_AMOLED, on); amoledFlow.value = on }

    fun setCoverColours(on: Boolean) { store.putBoolean(KEY_COVER_COLOURS, on); coverColoursFlow.value = on }

    /** [index] is held to 0..2 before it is kept. */
    fun setIntensity(index: Int) {
        val kept = Intensity.clamp(index)
        store.putInt(KEY_INTENSITY, kept)
        intensityFlow.value = kept
    }

    fun setNowPlayingControlsMinimized(minimized: Boolean) {
        store.putBoolean(KEY_NP_CONTROLS_MINIMIZED, minimized)
        npControlsMinimizedFlow.value = minimized
    }

    fun setMode(mode: AppMode) {
        store.putInt(KEY_MODE, mode.ordinal)
        modeFlow.value = mode
    }

    companion object {
        const val KEY_MODE = "app_mode"
        const val KEY_COVER_COLOURS = "cover_colours"
        const val KEY_INTENSITY = "intensity"
        const val KEY_NP_CONTROLS_MINIMIZED = "np_controls_minimized"
        const val KEY_AMOLED = "amoled"
        const val KEY_VIDEO_VIEW = "np_video_view"
        const val KEY_NP_VIDEO_OFF = "np_video_off"
        const val KEY_FULL_SCREEN_FILL = "full_screen_fill"
        const val KEY_MUSIC_VIDEO_FILL = "music_video_fill"
        const val KEY_COMPACT_ROWS = "compact_rows"
        const val KEY_SCROLL_TITLES = "scroll_titles"
        const val KEY_INTERFACE_SIZE = "interface_size_percent"
        const val KEY_TEXT_FONT = "text_font"
        const val KEY_KEEP_DOWNLOADED = "keep_downloaded"
        const val KEY_PLAYLIST_SCHEDULE = "playlist_download_schedule"
        const val KEY_AAC_DOWNLOADS = "youtube_aac_downloads"
        const val KEY_SMART_DOWNLOADS = "smart_downloads"
        const val KEY_HOME_HIDDEN = "home_hidden_sections"
        const val KEY_BLOCKED_ARTISTS = "blocked_artists"
        const val KEY_AUTO_BACKUP_DAYS = "auto_backup_days"
        const val KEY_AUTO_BACKUP_FOLDER = "auto_backup_folder"
        const val KEY_AUTO_BACKUP_LAST = "auto_backup_last"
        const val KEY_HIDE_EXPLICIT = "hide_explicit"
        const val KEY_HIDE_AI_ARTISTS = "hide_ai_artists"
        const val KEY_HOME_SEEN = "home_seen_shelves"
        const val HOME_PICK_UP = "@pick-up"
        const val HOME_CHIPS = "@chips"
        const val MAX_HOME_SHELVES = 200
        private const val KEY_HOME_PINNED = "home_pinned_ids"
        private const val KEY_HOME_ORDER = "home_arranged_ids"
        private const val KEY_HOME_LABELS = "home_section_labels"
        const val KEY_LOCAL_MIN_SECONDS = "local_min_seconds"
        const val KEY_LOCAL_HIDDEN_FOLDERS = "local_hidden_folders"
        const val KEY_SMART_KEPT = "smart_downloads_kept"
        const val KEY_KEPT_PREFIX = "kept_songs:"
        const val KEY_KEEP_CHECKED = "keep_downloaded_checked"
        private const val SET_SEPARATOR = ","
        private const val MAX_SET = 600

        private fun modeOf(stored: Int): AppMode = AppMode.entries.getOrNull(stored) ?: AppMode.MUSIC
    }
}

/** Only playlists with Keep downloaded on participate. Daily preserves the cadence of existing subscriptions. */
enum class PlaylistDownloadSchedule(val hours: Long, val label: String) {
    PAUSED(0, "Paused"),
    SIX_HOURS(6, "Every 6 hours"),
    TWELVE_HOURS(12, "Every 12 hours"),
    DAILY(24, "Daily"),
    WEEKLY(168, "Weekly");

    val enabled: Boolean get() = this != PAUSED
    val intervalMs: Long get() = hours * 3_600_000L
}

/** Interface size presets: the scale the whole app is drawn at, in percent of the device's own. */
enum class InterfaceSize(val percent: Int, val label: String) {
    COMPACT(90, "Compact"),
    DEFAULT(100, "Default"),
    LARGE(112, "Large"),
    LARGER(125, "Larger"),
    ;

    val scale: Float get() = percent / 100f

    companion object {
        fun of(percent: Int): InterfaceSize = entries.firstOrNull { it.percent == percent } ?: DEFAULT
    }
}

/** The body text's font: Cosmotune's own (Hanken Grotesk), the device's, or a serif. */
enum class TextFont(val label: String) {
    COSMOTUNE("Cosmotune"),
    SYSTEM("System"),
    SERIF("Serif"),
    ;

    companion object {
        fun named(name: String?): TextFont = entries.firstOrNull { it.name == name } ?: COSMOTUNE
    }
}
