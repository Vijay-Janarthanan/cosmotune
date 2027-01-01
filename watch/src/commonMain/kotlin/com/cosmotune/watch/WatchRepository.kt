package com.cosmotune.watch

import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.EpgProgramme
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.LiveEvent
import com.cosmotune.watch.model.LiveInterest
import com.cosmotune.watch.model.MyListEntry
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamHint
import com.cosmotune.watch.model.Subtitle
import com.cosmotune.watch.model.Title
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProgress
import com.cosmotune.watch.model.WatchProvider
import com.cosmotune.watch.plugin.AddSourceResult
import com.cosmotune.watch.plugin.Capability
import com.cosmotune.watch.plugin.PluginInfo
import com.cosmotune.watch.plugin.UserSourceSpec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.Serializable

/** The chips at the top of Watch home. */
enum class HomeFilter { ALL, FILMS, SERIES, LIVE }

/** Where titles and pages come from now: TMDB with a key, otherwise Cinemeta and the plugins' own metadata. */
enum class MetadataSource { TMDB, FALLBACK }

/** One horizontal row of Watch home ("Free films", "Trending this week", "Drama"). */
@Serializable
data class HomeRow(
    val id: String,
    val title: String,
    val items: List<TitleSummary>,
    val subtitle: String? = null,
    /** The plugin the row comes from, or null for TMDB rows. */
    val pluginId: String? = null,
    /** Posters (false) or wide stills (true). */
    val wide: Boolean = false,
    /** False for fixed lists such as daily top tens. */
    val pageable: Boolean = true,
    /** The UI owns the first request when this row scrolls into view. */
    val deferred: Boolean = false,
    val next: HomePosition? = if (deferred) HomePosition() else null,
    val consumed: Int = 0,
    val error: String? = null,
    val pending: Boolean = false,
    /** Retry replaces the first page after a refresh failed. Appends retain their position. */
    val retryRefresh: Boolean = false,
    val ranked: Boolean = false,
    val catalog: com.cosmotune.watch.plugin.CatalogDef? = null,
)

/** A Continue watching card: "Harbour Town · S2 E4 · 24 min left". */
@Serializable
data class ContinueItem(
    val progress: WatchProgress,
    val summary: TitleSummary,
    /** The episode to resume, for a series. */
    val episode: Episode? = null,
) {
    val key: WatchKey get() = progress.key
    /** "S2 E4" for an episode, null for a film. */
    val episodeLabel: String? get() = episode?.let { "S${it.season} E${it.number}" }
    val remainingMin: Int get() = ((progress.remainingMs + 59_999) / 60_000).toInt()
}

/** A channel with what is on now and next (Live now row, channel list). */
@Serializable
data class LiveNowItem(val channel: Channel, val now: EpgProgramme? = null, val next: EpgProgramme? = null)

/** The featured card of Watch home. */
@Serializable
data class Featured(val summary: TitleSummary, val badges: List<String> = emptyList(), val progress: WatchProgress? = null)

@Serializable
data class WatchHome(
    val featured: Featured?,
    val continueWatching: List<ContinueItem>,
    val liveNow: List<LiveNowItem>,
    val rows: List<HomeRow>,
    /** Shown on first run when nothing could load (every plugin off or offline). */
    val empty: Boolean = false,
    /** Prevent handing a saved snapshot from another viewer or tab to a live refresh. */
    val cacheScope: String? = null,
    val filter: HomeFilter? = null,
)

/** An episode on the Calendar: its series, the episode, its date, and whether it is out and not watched yet. */
data class CalendarEntry(val summary: TitleSummary, val episode: Episode, val date: String, val isNew: Boolean)

/** Dates of the Calendar, as ISO strings (they sort as they read). */
object WatchCalendar {
    /** [date] moved by [days]. */
    fun shift(date: String, days: Int): String {
        val (y, m, d) = date.split('-').map { it.toInt() }
        val epoch = epochDay(y, m, d) + days
        return fromEpochDay(epoch)
    }

    private fun epochDay(year: Int, month: Int, day: Int): Long {
        val y = if (month <= 2) year - 1 else year
        val era = (if (y >= 0) y else y - 399) / 400
        val yoe = y - era * 400
        val mp = (month + 9) % 12
        val doy = (153 * mp + 2) / 5 + day - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era * 146097L + doe - 719468
    }

    private fun fromEpochDay(days: Long): String {
        val z = days + 719468
        val era = (if (z >= 0) z else z - 146096) / 146097
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        val y = yoe + era * 400 + if (m <= 2) 1 else 0
        return "${y.toString().padStart(4, '0')}-${m.toString().padStart(2, '0')}-${d.toString().padStart(2, '0')}"
    }
}

/** Upcoming and replay are display decisions. Neither can advance the player automatically. */
data class NextUp(
    val episode: Episode, val progress: WatchProgress?, val resume: Boolean,
    val upcoming: Boolean = false, val watchAgain: Boolean = false,
) {
    val label: String get() = when {
        upcoming -> "S${episode.season} E${episode.number} airs ${episode.localAirDate}"
        watchAgain -> "Watch again"
        resume -> "Resume S${episode.season} E${episode.number}"
        else -> "Play S${episode.season} E${episode.number}"
    }
}

/**
 * The "Play from" list as it fills in: plugins answer one by one. [streams] is ranked best first and the first is what
 * Play uses. [pending] are plugins still answering; [errors] plugin id to message ("Add-on not responding").
 */
data class SourcesState(
    val target: PlayTarget,
    val streams: List<Stream>,
    val pending: Set<String>,
    val errors: Map<String, String> = emptyMap(),
    /** Where the title streams elsewhere (TMDB providers, WatchHub). Not playable here. */
    val whereToWatch: List<WatchProvider> = emptyList(),
    val timedOut: Set<String> = emptySet(),
    val sourceNames: Map<String, String> = emptyMap(),
    val incompatible: Set<String> = emptySet(),
) {
    val best: Stream? get() = streams.firstOrNull { it.isPlayable }
    val done: Boolean get() = pending.isEmpty()
    /** Nothing playable once every plugin answered: the page shows "Not on your sources". */
    val notFound: Boolean get() = done && best == null
}

/** A chip of Live TV; [yours] marks the viewer's own country or language (listed first). */
@Serializable
data class Facet(val id: String, val name: String, val count: Int, val yours: Boolean = false)

/** The chips of Live TV. Countries are ISO codes ("in"), languages ISO 639-3 ("tam"), categories as sources name them. */
@Serializable
data class ChannelFacets(
    val countries: List<Facet>, val languages: List<Facet>, val categories: List<Facet>, val total: Int,
    val providers: List<Facet> = emptyList(),
)

data class LiveGuideSettings(val regional: Boolean = true, val xmltv: List<String> = emptyList())

data class ChannelFilter(
    val country: String? = null,
    val language: String? = null,
    val category: String? = null,
    val favouritesOnly: Boolean = false,
    val query: String? = null,
    /** Only channels of one plugin (a user's playlist). */
    val pluginId: String? = null,
    /** Match any selected language, including the legacy [language] selection. */
    val languages: Set<String> = emptySet(),
    val minHeight: Int = 0,
    val workingOnly: Boolean = false,
    val guideOnly: Boolean = false,
    val webcams: Boolean = false,
)

@Serializable
data class GuideRow(val channel: Channel, val programmes: List<EpgProgramme>)

/** The guide grid between [fromMs] and [toMs]: channels down, time across. A channel with no guide has no programmes. */
@Serializable
data class GuideWindow(val fromMs: Long, val toMs: Long, val rows: List<GuideRow>)

data class SearchResults(
    val query: String,
    val films: List<TitleSummary>,
    val series: List<TitleSummary>,
    val channels: List<Channel>,
) {
    val isEmpty: Boolean get() = films.isEmpty() && series.isEmpty() && channels.isEmpty()
}

/** The Install sheet of a one-tap install link. [manifestUrl] is normalised (stremio:// becomes https://). */
data class InstallPreview(
    val manifestUrl: String,
    val name: String,
    val description: String?,
    val logoUrl: String? = null,
    val version: String? = null,
    /** "Films", "Series", "Live TV", "Subtitles", "Catalogues". */
    val offers: List<String> = emptyList(),
    val alreadyInstalled: Boolean = false,
    /** Set when the add-on cannot be installed (unreachable, not an add-on, needs configuring first, or peer-to-peer). */
    val problem: String? = null,
    /** What the add-on will learn of what you watch, shown before installing it; null when it learns nothing. */
    val activity: String? = null,
) {
    val installable: Boolean get() = problem == null && !alreadyInstalled
}

/** One add-on in a shared pack. */
data class PluginPackItem(val manifestUrl: String, val name: String, val alreadyInstalled: Boolean = false)

data class ImportPackResult(val added: List<PluginInfo>, val skipped: Int, val failed: Map<String, String>)

/** An entry of "Find plugins". */
data class DirectoryLink(val title: String, val description: String, val url: String) {
    companion object {
        val ALL = listOf(
            DirectoryLink("Stremio community add-ons", "A directory of add-ons people have made; check each before installing", "https://stremio-addons.net"),
            DirectoryLink("Nuvio project", "Docs on Nuvio-protocol plugins", "https://github.com/tapframe/NuvioStreaming"),
            DirectoryLink("iptv-org playlists", "Free public channel playlists by country, language and category", "https://github.com/iptv-org/iptv"),
            DirectoryLink("Free-TV/IPTV", "Free channels by country", "https://github.com/Free-TV/IPTV"),
            DirectoryLink("Jellyfin", "Your own media server, free and self-hosted", "https://jellyfin.org/downloads/server"),
        )
    }
}

/**
 * Everything Watch's screens ask for. One instance per app; every call is safe from the main thread (work moves to IO
 * inside). Plugins that are off are never asked. A plugin that fails is left out of the answer, never fails the call.
 * See WATCH_INTERFACES.md at the module root.
 */
class WatchPlaybackLease(val url: String, val close: () -> Unit) {
    var resolvedBy: String? = null
    var buffered: Boolean = false
}

interface WatchRepository {
    suspend fun scriptRepository(url: String): List<WatchScriptEntry> = emptyList()
    val scriptRepositories: StateFlow<List<WatchScriptRepository>> get() = EMPTY_SCRIPT_REPOSITORIES
    suspend fun previewScriptRepository(url: String): WatchRepositoryPreview = error("Repositories are unavailable")
    /** Selected entries are installed or updated. Unselected installations keep their code and local choices. */
    suspend fun applyScriptRepository(
        preview: WatchRepositoryPreview, selected: Set<String>, domains: List<String> = emptyList(),
        settings: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap()),
    ) {}
    suspend fun rollbackScript(id: String): Boolean = false
    suspend fun forgetScriptRepository(url: String) {}
    /**
     * Downloads an installed Watch script's current source and compares it with the pinned one,
     * without changing anything. Null for anything that is not an installed script.
     */
    suspend fun checkScriptUpdate(id: String): WatchScriptUpdate? = null
    /**
     * Installs the version [checkScriptUpdate] downloaded, and only if its fingerprint is still
     * [sha256]: what is installed is exactly what was offered, never a later upstream change.
     */
    suspend fun applyScriptUpdate(id: String, sha256: String): Boolean = false
    val playlists: StateFlow<List<com.cosmotune.watch.model.WatchPlaylist>> get() = DEFAULT_WATCH_PLAYLISTS
    suspend fun createPlaylist(name: String): String? = null
    suspend fun renamePlaylist(id: String, name: String) {}
    suspend fun deletePlaylist(id: String) {}
    suspend fun setPlaylistItem(id: String, title: TitleSummary, included: Boolean) {}
    /** Moves the title at [from] in playlist [id] to [to]. */
    suspend fun movePlaylistItem(id: String, from: Int, to: Int) {}
    /** The profile in use's own note on [key] (a title), or null. */
    suspend fun note(key: WatchKey): String? = null
    /** Keeps [text] as the profile in use's note on [key]; blank removes it. At most 2,000 characters. */
    suspend fun setNote(key: WatchKey, text: String) {}
    /** Moves playlist [id] to [to] in the list of playlists. */
    suspend fun movePlaylist(id: String, to: Int) {}
    /** Sets playlist [id]'s cover to the picture at [url], or back to its first title's poster for null. False when [url] is not a picture address. */
    suspend fun setPlaylistPoster(id: String, url: String?): Boolean = false
    suspend fun setAnimeMapping(series: WatchKey, season: Int, malId: Int?) {}
    suspend fun skipIntervals(target: PlayTarget, durationMs: Long): List<com.cosmotune.watch.model.WatchSkip> = emptyList()
    /** The skips and chapters of [stream]: the server's own markers first, then [skipIntervals]' databases where they do not overlap. */
    suspend fun playbackExtras(target: PlayTarget, stream: Stream?, durationMs: Long): com.cosmotune.watch.model.PlaybackExtras =
        com.cosmotune.watch.model.PlaybackExtras(skipIntervals(target, durationMs))
    /** Tells the server a copy came from ([Stream.serverItemId]) that it stopped at [positionMs]; nothing for other sources. */
    suspend fun playbackStopped(stream: Stream, positionMs: Long) {}
    val configuredServices: StateFlow<Set<String>> get() = DEFAULT_WATCH_SERVICES
    suspend fun setServiceKey(service: String, key: String) {}
    val tracking: WatchTracking? get() = null
    /** AniList and MyAnimeList, for anime; null where they are not offered. */
    val animeTracking: AnimeTracking? get() = null
    val profiles: StateFlow<List<com.cosmotune.watch.model.WatchProfile>> get() = DEFAULT_WATCH_PROFILES
    val activeProfile: StateFlow<String> get() = DEFAULT_WATCH_PROFILE
    /** Changes even if a viewer signs in to a different account on an already enabled server. */
    val sessionRevision: StateFlow<Long> get() = DEFAULT_WATCH_REVISION
    /** An opaque, stable namespace for persisted pages. No account names or tokens. */
    val homeCacheScope: String? get() = null
    val profileUnlocked: StateFlow<Boolean> get() = DEFAULT_WATCH_UNLOCKED
    suspend fun addProfile(name: String): String? = null
    suspend fun selectProfile(id: String, pin: String? = null): Boolean = false
    suspend fun setProfilePin(pin: String?) {}
    suspend fun removeProfile(id: String) {}
    val preferences: StateFlow<WatchPreferences> get() = DEFAULT_WATCH_PREFERENCES
    /** Whether Home's first-use guide was put away on this device. A repository without one never shows it. */
    val setupGuideDismissed: StateFlow<Boolean> get() = DEFAULT_WATCH_UNLOCKED
    suspend fun dismissSetupGuide() {}
    suspend fun setPreferences(preferences: WatchPreferences) {}
    suspend fun setSourcePreferences(sources: WatchSourcePreferences, revision: Long) {
        checkSession(revision)
        setPreferences(preferences.value.copy(sources = sources))
    }
    suspend fun setShelfLayout(filter: HomeFilter, layout: ShelfLayout, revision: Long) {
        checkSession(revision)
        val current = preferences.value
        setPreferences(current.copy(shelves = current.shelves + (filter to layout)))
    }
    /** Opens a playback-only address and owns any resources it needs until the player closes it. */
    suspend fun openPlayback(stream: Stream): WatchPlaybackLease = WatchPlaybackLease(stream.url) {}
    suspend fun openLiveRewind(stream: Stream): WatchPlaybackLease? = null

    /** Every plugin, built in first (in the Plugins page order), then the user's own. */
    val plugins: StateFlow<List<PluginInfo>>
    val myList: StateFlow<List<MyListEntry>>
    /** Invalidate episode decisions when even a completed or manually cleared entry changes. */
    val progressRevision: StateFlow<Long> get() = DEFAULT_PROGRESS_REVISION
    fun today(): String = kotlin.time.Clock.System.now().toString().take(10)
    fun nowMs(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
    /** Newest first; completed items drop out (a finished episode is replaced by the next one). */
    val continueWatching: StateFlow<List<ContinueItem>>
    val favouriteChannels: StateFlow<Set<WatchKey>>
    val metadataSource: StateFlow<MetadataSource>

    // Home and browsing
    suspend fun home(filter: HomeFilter = HomeFilter.ALL): WatchHome
    /** Compatibility for clients that already have the raw provider offset. */
    suspend fun rowPage(rowId: String, skip: Int): List<TitleSummary>
    suspend fun homePage(row: HomeRow, filter: HomeFilter, position: HomePosition, revision: Long): HomePage =
        HomePage.offset(rowPage(row.id, position.offset), position)
    suspend fun liveNow(limit: Int = 12): List<LiveNowItem>

    // Pages
    /** The film or series page; null when nothing knows the key. */
    suspend fun title(key: WatchKey): Title?
    suspend fun title(summary: TitleSummary): Title? = title(summary.key)
    /** A display-only hint for a visible saved card. This must never start a stream or a playback session. */
    suspend fun savedAvailability(summary: TitleSummary): String? = null
    suspend fun episodes(series: WatchKey, season: Int): List<Episode>
    suspend fun nextUp(series: WatchKey): NextUp?
    suspend fun nextUp(summary: TitleSummary): NextUp? = nextUp(summary.key)
    /** The target Play uses for a card, a page or an episode row. */
    fun targetOf(summary: TitleSummary): PlayTarget
    fun targetOf(series: Title, episode: Episode): PlayTarget
    fun targetOf(channel: Channel): PlayTarget = PlayTarget.Live(channel)

    // Sources and subtitles
    /**
     * The copies of [target] the enabled plugins can play, best first, filling in as plugins answer. [hint] (the last
     * release played, or the room's) ranks the matching copy first.
     */
    fun sources(target: PlayTarget, hint: StreamHint? = null): Flow<SourcesState>
    /** The whole list once every plugin answered (or timed out). */
    suspend fun sourcesNow(target: PlayTarget, hint: StreamHint? = null): SourcesState
    /** Retry a failed provider without dropping working copies or re-querying the rest. */
    fun retrySources(previous: SourcesState, ids: Set<String>): Flow<SourcesState> = sources(previous.target)
    /** External subtitles (OpenSubtitles and other subtitle plugins), [languages] first. */
    suspend fun subtitles(target: PlayTarget, stream: Stream?, languages: List<String> = emptyList()): List<Subtitle>

    /**
     * Asks plugin [id] again after it failed (a connection reset, a timeout): its error is cleared, a live plugin's channels are
     * fetched afresh on the next ask, and [plugins] shows the new answer.
     */
    suspend fun retryPlugin(id: String) {}

    // Live TV
    suspend fun channels(filter: ChannelFilter = ChannelFilter()): List<Channel>
    /** Includes sources whose catalogue timed out, even if another request to that source succeeded. */
    fun missingLiveSources(): Set<String> = emptySet()
    suspend fun refreshChannels(filter: ChannelFilter): List<Channel> = channels(filter)
    suspend fun channel(key: WatchKey): Channel?
    suspend fun channelFacets(): ChannelFacets
    /** Each option reflects the other filters. Total is the actual number of merged rows. */
    suspend fun channelFacets(filter: ChannelFilter): ChannelFacets = channelFacets()
    suspend fun recentChannels(webcams: Boolean = false): List<Channel> = emptyList()
    /** Called by the engine when a live copy starts playing or fails. Never a network probe. */
    fun livePlayback(channel: Channel, stream: Stream, working: Boolean) {}
    suspend fun guide(channels: List<Channel>, fromMs: Long, toMs: Long): GuideWindow
    suspend fun nowNext(channel: Channel): LiveNowItem
    suspend fun setFavouriteChannel(key: WatchKey, favourite: Boolean)
    /**
     * A past [programme] of [channel] from the channel's catch-up archive (a playlist or Xtream account that keeps one), as an item
     * that plays and seeks like a film; null when the channel keeps none for that time.
     */
    suspend fun catchup(channel: Channel, programme: EpgProgramme): Pair<PlayTarget, Stream>? = null

    // Spotlight: matches, live specials, news and coming events
    /**
     * The Spotlight's events: football and cricket matches in play, coming up (the next week) or finished in the last day, big live
     * shows on DD or an official YouTube channel, the world's news ranked by how many outlets carry a story, the viewer's own
     * country's news, and elections and summits of the next 60 days. Emits what is cached at once, then again after each read for as
     * long as it is collected (`SpotlightSchedule`: quickly while a match is live, every ten minutes and at the next kick-off
     * otherwise). Matches come first (live, coming, finished; the big ones and the viewer's country first), then the news, then the
     * events. A source that does not answer is left out, never fails the flow.
     */
    fun liveEvents(): Flow<List<LiveEvent>> = flowOf(emptyList())

    /** [liveEvents] for what [interest] follows and how closely it looks (see [LiveInterest]). */
    fun liveEvents(interest: LiveInterest): Flow<List<LiveEvent>> = liveEvents()

    /** A match's detail (the timeline, stats and line-ups of football; cricket's scorecard), read now; null when there is none. */
    suspend fun matchDetail(event: LiveEvent): com.cosmotune.watch.model.MatchDetail? = null

    // Search
    suspend fun search(query: String): SearchResults

    /**
     * The channels [find] will return for [query], when they can be had from memory without asking any source; the search page
     * shows them while the online sources still answer. Empty where there is no such quick answer (the full answer still has them).
     */
    suspend fun findChannels(query: WatchQuery): List<Channel> = emptyList()

    /**
     * Watch search with its chips: every source that can apply the filters is asked with them (a blank box browses popular titles
     * that match), the rest are left out and counted, and the answers are checked here too, merged and sorted. The default
     * searches by text alone and checks every filter on what comes back.
     */
    suspend fun find(query: WatchQuery, currentYear: Int): WatchFound {
        if (query.browsing && query.kind != WatchKind.LIVE) return WatchFound(query, emptyList())
        val found = if (query.browsing) SearchResults("", emptyList(), emptyList(), channels(ChannelFilter())) else search(query.trimmed)
        val checked = QueryAbility(true, genre = FilterSupport.CHECKED, language = FilterSupport.CHECKED, anime = FilterSupport.CHECKED)
        val titles = if (query.kind == WatchKind.LIVE) emptyList()
            else WatchSearchRules.sort((found.films + found.series).filter { WatchSearchRules.keeps(it, query, checked, currentYear) }, query.sort, query.trimmed)
        return WatchFound(query, titles, WatchSearchRules.channelsFor(query, found.channels), answered = 1)
    }

    /**
     * [find] as it fills in: the answer so far each time a source answers, the last one complete, so a page can show what has
     * come without waiting for the slowest source. The default answers once, with [find].
     */
    fun findAsAnswered(query: WatchQuery, currentYear: Int): Flow<WatchFound> = kotlinx.coroutines.flow.flow { emit(find(query, currentYear)) }

    /** Append or retry only the selected catalogue, keeping all successful answers. */
    suspend fun moreSearch(previous: WatchFound, catalogue: SearchCatalogue, currentYear: Int): WatchFound = previous

    /** The sources Watch search asks (the Source chip, "7 sources on"): the metadata source, then every plugin that is on with titles or channels. */
    fun searchSources(): List<SearchSource> = plugins.value
        .filter { it.enabled && (Capability.CATALOG in it.capabilities || Capability.LIVE in it.capabilities) }.map { SearchSource(it.id, it.name) }

    /** This viewer's recent searches on this device, newest first. */
    val recentSearches: StateFlow<List<String>> get() = DEFAULT_RECENT_SEARCHES
    suspend fun setRecentSearches(searches: List<String>) {}

    /**
     * Keeps a font file the viewer picked for subtitles (TrueType, OpenType or a collection, at most 20 MB) on this device and
     * gives its path; fails with a message the screens show when it is not a font.
     */
    suspend fun importSubtitleFont(name: String, bytes: ByteArray): String = error("Fonts cannot be imported here.")

    // Storage
    /** Bytes Watch's cache holds on this device (catalogues, guides, add-on answers); 0 where there is none. */
    suspend fun cacheBytes(): Long = 0
    /** The most the cache may hold, in megabytes (the oldest files go first above it). */
    val cacheLimitMb: StateFlow<Int> get() = DEFAULT_CACHE_LIMIT
    suspend fun setCacheLimitMb(megabytes: Int) {}
    /** Empties the cache; everything is fetched again when next needed. */
    suspend fun clearCache() {}
    /** This viewer's library as a backup file's text ([WatchBackup]). */
    suspend fun exportBackup(): String = error("Backups are not offered here.")
    /** What restoring [text] would bring, in the listener's words; fails for a file that is not a Watch backup. */
    suspend fun readBackup(text: String): String = error("Backups are not offered here.")
    /** Adds the backup in [text] to this viewer's library (nothing is removed) and says what came back. */
    suspend fun restoreBackup(text: String): String = error("Backups are not offered here.")

    // Calendar
    /**
     * The episodes of the series this viewer follows (in My list or Continue watching) that came out in the [pastDays] before
     * [today] or come out in the [days] after it (ISO dates, "2026-11-23"), soonest first; the latest two seasons of each are read.
     */
    suspend fun calendar(today: String, pastDays: Int = 7, days: Int = 60): List<CalendarEntry> {
        val from = WatchCalendar.shift(today, -pastDays)
        val to = WatchCalendar.shift(today, days)
        return followedSeries().flatMap { series ->
            val page = runCatching { title(series) }.getOrNull() ?: return@flatMap emptyList()
            page.seasons.filter { it.number > 0 }.sortedByDescending { it.number }.take(2).flatMap { season ->
                runCatching { episodes(page.key, season.number) }.getOrDefault(emptyList())
            }.mapNotNull { e ->
                val date = e.localAirDate?.take(10)?.takeIf { it.length == 10 && it in from..to } ?: return@mapNotNull null
                CalendarEntry(page.summary, e, date, isNew = e.isReleased(today, nowMs()) && progress(e.key)?.completed != true)
            }
        }.distinctBy { it.episode.key }.sortedWith(compareBy({ it.date }, { it.summary.name }, { it.episode.season }, { it.episode.number }))
    }

    // Torrents the listener opens themselves (never searched for)
    /** Whether this device has the built-in torrent engine. */
    val canOpenTorrents: Boolean get() = false
    /** The engine's settings on this device: sharing after a download, and the network connection it must use. */
    val torrentSettings: StateFlow<com.cosmotune.watch.torrent.TorrentSettings> get() = DEFAULT_TORRENT_SETTINGS
    suspend fun setTorrentSettings(settings: com.cosmotune.watch.torrent.TorrentSettings) {}
    /** The network connections up on this device that torrents can be kept on (a VPN's among them), by name. */
    fun torrentConnections(): List<String> = emptyList()
    /**
     * What a magnet link or info hash the listener pasted (or a .torrent [file] they opened) holds: its name and files. Null when
     * [text] is not a torrent; fails with a message the screens show when the engine cannot read it.
     */
    suspend fun openTorrent(text: String?, file: ByteArray? = null): com.cosmotune.watch.torrent.TorrentListing? = null
    /** What plays after [target] in its queue: the next video of the same torrent, in name order; null at the end. */
    suspend fun queueNext(target: PlayTarget): Pair<PlayTarget, Stream>? = null

    // Plugins
    suspend fun setPluginEnabled(id: String, enabled: Boolean)
    fun liveGuideSettings(): LiveGuideSettings = LiveGuideSettings()
    /** Null on success, otherwise a safe error for the settings dialog. */
    suspend fun saveLiveGuideSettings(value: LiveGuideSettings): String? = "This device cannot change guide settings."
    /** Checks the source (manifest, sign-in, playlist) before adding it; nothing is stored when it fails. */
    suspend fun addUserSource(spec: UserSourceSpec): AddSourceResult
    suspend fun removeUserSource(id: String)
    /** Signs the profile in use in to the server [id] as [user]; from then on that profile sees the server as that user. Null when done, else why not. */
    suspend fun signInForProfile(id: String, user: String, password: String): String? = "This source has no sign-in"
    /** Forgets the profile in use's own sign-in to [id]; it uses the one the server was added with again. */
    suspend fun useSharedSignIn(id: String) {}
    /** Moves a user source up or down the Plugins page; the order is the order its streams rank in. */
    suspend fun moveUserSource(id: String, toIndex: Int) {}

    /**
     * Reads an install link (`stremio://host/path/manifest.json`, an https manifest URL, or a `cosmotune://watch/addon?url=`
     * deep link) without installing it: the add-on's name, description and what it offers, for the Install sheet.
     */
    suspend fun previewInstallLink(link: String): InstallPreview
    /** Installs the add-on of [link] (after [previewInstallLink]); the same checks as [addUserSource]. */
    suspend fun installFromLink(link: String): AddSourceResult
    /**
     * The user's add-ons as a short shareable payload (a `cosmotune://watch/pack?d=...` link, also fit for a QR code):
     * manifest URLs and names only, never servers, playlists with passwords or any credential.
     */
    suspend fun exportPluginPack(): String
    /** What a pack link holds, before importing it (the import sheet lists them with switches). */
    suspend fun readPluginPack(payload: String): List<PluginPackItem>
    /** Installs the chosen items of a pack (all when [only] is null); items already installed are skipped. */
    suspend fun importPluginPack(payload: String, only: Set<String>? = null): ImportPackResult
    /** "Find plugins": directories to browse in the web browser. Links only; nothing is fetched from them. */
    val pluginDirectories: List<DirectoryLink> get() = DirectoryLink.ALL

    // My list and progress
    suspend fun setInMyList(summary: TitleSummary, inList: Boolean)
    fun isInMyList(key: WatchKey): Boolean = myList.value.any { key in it.summary.aliasKeys() }
    suspend fun progress(key: WatchKey): WatchProgress?
    /** Called by the player every few seconds and on stop. */
    suspend fun saveProgress(progress: WatchProgress)
    suspend fun clearProgress(key: WatchKey)
    /** Everything this profile has played, with where it got to (the History page). */
    suspend fun history(): List<WatchProgress> = emptyList()
    /**
     * Marks [key] (a film or an episode) as watched to the end at [atMs], or as not watched (its progress cleared): it leaves
     * Continue watching, the episode rows show it, and Trakt or Simkl, when connected, are told it was watched.
     */
    suspend fun setWatched(key: WatchKey, summary: TitleSummary?, watched: Boolean, atMs: Long, episodeName: String? = null) {
        if (!watched) { clearProgress(key); return }
        val old = progress(key)
        val duration = old?.durationMs?.takeIf { it > 0 } ?: 0L
        val done = WatchProgress(key, duration, duration, atMs, summary ?: old?.summary, episodeName ?: old?.episodeName, old?.lastHint,
            watched = true, videoRefs = old?.videoRefs.orEmpty())
        saveProgress(done)
        runCatching { tracking?.report(done, "stop") }
    }
    /** The next episode after [episode], across seasons; null at the end of the series. */
    suspend fun nextEpisode(episode: WatchKey): Episode?
}

private val DEFAULT_TORRENT_SETTINGS: StateFlow<com.cosmotune.watch.torrent.TorrentSettings> = kotlinx.coroutines.flow.MutableStateFlow(com.cosmotune.watch.torrent.TorrentSettings())
private val DEFAULT_PROGRESS_REVISION: StateFlow<Long> = kotlinx.coroutines.flow.MutableStateFlow(0L)
private val DEFAULT_CACHE_LIMIT: StateFlow<Int> = kotlinx.coroutines.flow.MutableStateFlow(250)
private val DEFAULT_RECENT_SEARCHES: StateFlow<List<String>> = kotlinx.coroutines.flow.MutableStateFlow(emptyList())
private val DEFAULT_WATCH_PREFERENCES: StateFlow<WatchPreferences> = kotlinx.coroutines.flow.MutableStateFlow(WatchPreferences())
private val DEFAULT_WATCH_PROFILES: StateFlow<List<com.cosmotune.watch.model.WatchProfile>> = kotlinx.coroutines.flow.MutableStateFlow(listOf(com.cosmotune.watch.model.WatchProfile("default", "Everyone")))
private val DEFAULT_WATCH_PROFILE: StateFlow<String> = kotlinx.coroutines.flow.MutableStateFlow("default")
private val DEFAULT_WATCH_REVISION: StateFlow<Long> = kotlinx.coroutines.flow.MutableStateFlow(0L)
private val DEFAULT_WATCH_SERVICES: StateFlow<Set<String>> = kotlinx.coroutines.flow.MutableStateFlow(emptySet())
private val DEFAULT_WATCH_UNLOCKED: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(true)
private val DEFAULT_WATCH_PLAYLISTS: StateFlow<List<com.cosmotune.watch.model.WatchPlaylist>> = kotlinx.coroutines.flow.MutableStateFlow(emptyList())

/** An installed script's pinned fingerprint against the one its address serves now. */
data class WatchScriptUpdate(val id: String, val name: String, val url: String, val installedSha256: String, val availableSha256: String, val sizeBytes: Int) {
    val available: Boolean get() = installedSha256 != availableSha256
}
