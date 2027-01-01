package com.cosmotune.watch

import com.cosmotune.video.source.VideoSource
import com.cosmotune.watch.http.WatchHttp
import com.cosmotune.watch.meta.CinemetaMetadata
import com.cosmotune.watch.meta.MetadataProvider
import com.cosmotune.watch.meta.TmdbMetadata
import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.EpgProgramme
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.MyListEntry
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.ProviderRef
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamHint
import com.cosmotune.watch.model.Subtitle
import com.cosmotune.watch.model.SubtitleOrigin
import com.cosmotune.watch.model.Title
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProgress
import com.cosmotune.watch.model.WatchProvider
import com.cosmotune.watch.plugin.AddSourceResult
import com.cosmotune.watch.plugin.BuiltInPlugins
import com.cosmotune.watch.plugin.Capability
import com.cosmotune.watch.plugin.PluginInfo
import com.cosmotune.watch.plugin.PluginKind
import com.cosmotune.watch.plugin.UserSourceSpec
import com.cosmotune.watch.plugin.WatchPlugin
import com.cosmotune.watch.plugins.archive.InternetArchivePlugin
import com.cosmotune.watch.plugins.free.FreeLiveLists
import com.cosmotune.watch.plugins.free.FreeServices
import com.cosmotune.watch.plugins.famelack.FamelackPlugin
import com.cosmotune.watch.plugins.iptv.RegionalGuide
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.cosmotune.watch.plugins.free.YouTubeFreePlugin
import com.cosmotune.watch.plugins.iptv.GuideCache
import com.cosmotune.watch.plugins.iptv.IptvOrgPlugin
import com.cosmotune.watch.plugins.iptv.PlaylistPlugin
import com.cosmotune.watch.plugins.iptv.XtreamPlugin
import com.cosmotune.watch.plugins.local.LocalFolderPlugin
import com.cosmotune.watch.plugins.servers.JellyfinPlugin
import com.cosmotune.watch.plugins.servers.PlexPlugin
import com.cosmotune.watch.plugins.servers.ServerSession
import com.cosmotune.watch.store.ProfileSession
import com.cosmotune.watch.plugins.stremio.StremioClient
import com.cosmotune.watch.plugins.stremio.StremioManifest
import com.cosmotune.watch.plugins.nuvio.WatchScriptManager
import kotlinx.coroutines.flow.distinctUntilChanged
import com.cosmotune.watch.plugins.stremio.StremioPlugin
import com.cosmotune.watch.live.LiveChannelNow
import com.cosmotune.watch.live.LiveEventsHub
import com.cosmotune.watch.live.ScoreSource
import com.cosmotune.watch.model.LiveEvent
import com.cosmotune.watch.plugins.youtube.OfficialLivePlugin
import com.cosmotune.watch.plugins.youtube.PrasarBharatiPlugin
import com.cosmotune.watch.plugins.youtube.YouTubeLivePlugin
import com.cosmotune.watch.store.StoredSource
import com.cosmotune.watch.store.WatchState
import com.cosmotune.watch.store.allProfiles
import com.cosmotune.watch.store.selectProfile
import com.cosmotune.watch.store.WatchStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/** What the app hosts hand the repository. */
data class WatchConfig(
    val client: OkHttpClient,
    /** Where the sealed store lives (`watch.json` inside it). */
    val dataDir: File,
    /** HTTP cache: catalogues, playlists, guides. */
    val cacheDir: File?,
    /** TMDB v3 key or v4 read token; blank falls back to Cinemeta. From `TMDB_API_KEY`. */
    val tmdbKey: String? = null,
    val language: String = Locale.getDefault().toLanguageTag().ifBlank { "en-US" },
    /** ISO country, upper case; picks TMDB providers, certifications and the free live services' region. */
    val region: String = Locale.getDefault().country.ifBlank { "IN" },
    /** Video mode's source, for Free on YouTube; null leaves that plugin quiet. */
    val videoSource: () -> VideoSource? = { null },
    /** The tallest picture this device decodes, to rank copies. */
    val maxHeight: Int = 2160,
    val preferredAudio: List<String> = listOf(Locale.getDefault().language),
    val now: () -> Long = System::currentTimeMillis,
    /** Test seams: base addresses of the built-in services. */
    val endpoints: Endpoints = Endpoints(),
    /** Per-plugin answer time for sources, rows and search. */
    val timeoutMs: Long = 15_000,
    /** The viewer's country and language (Music's discovery preferences): their channels and chips come first. */
    val place: () -> WatchPlace = WatchPlace::current,
    val torrentExecutable: () -> File? = { null },
)

data class Endpoints(
    val tmdb: String = "https://api.themoviedb.org/3",
    val cinemeta: String = "https://v3-cinemeta.strem.io/manifest.json",
    val iptvOrg: String = "https://iptv-org.github.io/api",
    val freeLists: String = "https://i.mjh.nz",
    val archive: String = "https://archive.org",
    val plutoBoot: String = "https://boot.pluto.tv",
    val plutoVod: String = "https://service-vod.clusters.pluto.tv",
    val plexVod: String = "https://vod.provider.plex.tv",
    val plexTv: String = "https://plex.tv",
    val plexEpg: String = "https://epg.provider.plex.tv",
    val publicDomain: String = BuiltInPlugins.PUBLIC_DOMAIN_URL,
    val openSubtitles: String = BuiltInPlugins.OPENSUBTITLES_URL,
    val watchHub: String = BuiltInPlugins.WATCHHUB_URL,
    /** The Spotlight's keyless sources: ESPN's football boards, its cricket header and summaries, and OpenLigaDB. */
    val espnFootball: String = com.cosmotune.watch.live.EspnFootball.BASE,
    val espnCricketHeader: String = com.cosmotune.watch.live.EspnCricket.HEADER,
    val espnCricket: String = com.cosmotune.watch.live.EspnCricket.BASE,
    val openLigaDb: String = "https://api.openligadb.de",
    val freeTvPlaylist: String = "https://raw.githubusercontent.com/Free-TV/IPTV/master/playlist.m3u8",
    val famelack: String = "https://raw.githubusercontent.com/famelack/famelack-data/main",
    val regionalGuide: String = "https://epg.pw/xmltv",
)

/**
 * The real [WatchRepository]: the built-in plugins, the user's own sources, TMDB (or Cinemeta) for metadata, and the
 * sealed [WatchStore] for switches, sources, progress, My list and favourites.
 */
class DefaultWatchRepository(
    private val config: WatchConfig,
    val store: WatchStore = WatchStore(File(config.dataDir, "watch.json")),
    /** Tests replace the built-in plugins. */
    builtIns: ((WatchHttp, WatchState) -> List<WatchPlugin>)? = null,
    /** How Watch scripts are downloaded; tests answer it without the network. */
    private val scriptFetch: suspend (String) -> String = { com.cosmotune.watch.plugins.nuvio.NuvioPackages.fetch(it) },
) : WatchRepository, ProgressiveWatchHome {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val http = WatchHttp(config.client, config.cacheDir, config.now)
    private val torrentSettingsState = MutableStateFlow(torrentSettingsOf(store.state.value))
    override val torrentSettings: StateFlow<com.cosmotune.watch.torrent.TorrentSettings> = torrentSettingsState.asStateFlow()
    /** The bundled engine beyond streaming: file lists, downloads, sharing. Torrents come only from what the listener opens. */
    val torrents = com.cosmotune.watch.torrent.TorrentEngine(config.torrentExecutable) { torrentSettingsState.value }
    private val torrentPlayback = com.cosmotune.watch.plugins.stremio.BundledTorrentPlayback(config.torrentExecutable, torrents)
    /** What each torrent opened in this run holds and the trackers its link named, for the queue and Downloads. */
    private val torrentListings = ConcurrentHashMap<String, Pair<com.cosmotune.watch.torrent.TorrentListing, List<String>>>()
    override val canOpenTorrents: Boolean get() = config.torrentExecutable()?.isFile == true

    private fun torrentSettingsOf(state: WatchState) = state.settings[TORRENT_SETTINGS]?.let {
        runCatching { kotlinx.serialization.json.Json.decodeFromString(com.cosmotune.watch.torrent.TorrentSettings.serializer(), it) }.getOrNull()
    } ?: com.cosmotune.watch.torrent.TorrentSettings()

    override suspend fun setTorrentSettings(settings: com.cosmotune.watch.torrent.TorrentSettings) {
        val clean = settings.copy(seedMinutes = settings.seedMinutes.coerceIn(0, 7 * 24 * 60), bindInterface = settings.bindInterface?.trim()?.take(64)?.takeIf { it.isNotEmpty() })
        update { it.copy(settings = it.settings + (TORRENT_SETTINGS to kotlinx.serialization.json.Json.encodeToString(com.cosmotune.watch.torrent.TorrentSettings.serializer(), clean))) }
        torrentSettingsState.value = clean
    }

    override fun torrentConnections(): List<String> = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && it.inetAddresses.toList().any { a -> a is java.net.Inet4Address } }
            .map { it.name }.distinct().sorted()
    }.getOrDefault(emptyList())

    override suspend fun openTorrent(text: String?, file: ByteArray?): com.cosmotune.watch.torrent.TorrentListing? {
        val link = text?.let(com.cosmotune.watch.torrent.TorrentLinks::parse)
        if (link == null && file == null) return null
        if (file != null) require(com.cosmotune.watch.torrent.TorrentLinks.looksLikeTorrentFile(file)) { "That file is not a .torrent file." }
        check(torrentsEnabled()) { "Turn on Torrent playback in Plugins to open torrents." }
        check(canOpenTorrents) { "The torrent engine is missing from this Cosmotune build." }
        val listing = torrents.files(link, file)
        torrentListings[listing.hash] = listing to link?.trackers.orEmpty()
        return listing
    }

    override suspend fun queueNext(target: PlayTarget): Pair<PlayTarget, Stream>? {
        val (hash, index) = com.cosmotune.watch.torrent.TorrentItems.parts(target) ?: return null
        val (listing, trackers) = torrentListings[hash] ?: return null
        val videos = listing.videos
        val next = videos.getOrNull(videos.indexOfFirst { it.index == index } + 1)?.takeIf { videos.any { it.index == index } } ?: return null
        return com.cosmotune.watch.torrent.TorrentItems.target(listing, next) to com.cosmotune.watch.torrent.TorrentItems.stream(listing, next, trackers)
    }

    /** The listing [openTorrent] read for [hash] in this run, with its link's trackers. */
    fun torrentListing(hash: String) = torrentListings[hash]

    private fun torrentsEnabled() = store.state.value.builtIn[BuiltInPlugins.TORRENT_PLAYBACK]
        ?: BuiltInPlugins.def(BuiltInPlugins.TORRENT_PLAYBACK)?.defaultEnabled ?: false

    override suspend fun openPlayback(stream: Stream): WatchPlaybackLease {
        if (!stream.isTorrent) return super.openPlayback(stream)
        check(torrentsEnabled()) { com.cosmotune.watch.plugins.stremio.BundledTorrentPlayback.DISABLED }
        preferences.value.debrid?.let { service ->
            store.state.value.settings["watch.key.${service.key}"]?.takeIf { it.isNotBlank() }?.let { token ->
                val url = com.cosmotune.watch.debrid.WatchDebridClient(config.client).resolve(service, token, stream)
                return WatchPlaybackLease(url) {}.apply { resolvedBy = service.label }
            }
        }
        return torrentPlayback.open(stream)
    }
    override suspend fun openLiveRewind(stream: Stream): WatchPlaybackLease? {
        if (!preferences.value.localLiveRewind || stream.protocol != com.cosmotune.watch.model.StreamProtocol.HLS) return null
        return LocalLiveRewind.open(config.client, File(config.cacheDir ?: config.dataDir, "live-rewind"), stream)
    }
    private val guideCache = GuideCache(http, config.now)
    private val metadata: MetadataProvider = config.tmdbKey?.trim()?.takeIf { it.isNotEmpty() }
        ?.let { TmdbMetadata(http, it, config.language, config.region.uppercase(), config.endpoints.tmdb) }
        ?: CinemetaMetadata(http, config.endpoints.cinemeta)
    override val metadataSource: StateFlow<MetadataSource> = MutableStateFlow(metadata.source)

    private val builtInPlugins: List<WatchPlugin> = builtIns?.invoke(http, store.state.value) ?: defaultBuiltIns()
    /** Built plugins, with the spec each was built from: a changed spec (a script update, a cloud restore) rebuilds it. */
    private val userPlugins = ConcurrentHashMap<String, Pair<Triple<UserSourceSpec, ServerSession?, StremioManifest?>, WatchPlugin>>()
    private val scripts = WatchScriptManager(store, config.dataDir, scriptFetch, config.now, ::update)
    private val scriptRepositoryState = MutableStateFlow(store.state.value.scriptRepositories)
    override val scriptRepositories = scriptRepositoryState.asStateFlow()
    private val status = MutableStateFlow<Map<String, Pair<String?, Boolean>>>(emptyMap())
    private data class TitleEntry(val title: Title, val fetched: Long)
    private val titles = java.util.Collections.synchronizedMap(object : LinkedHashMap<WatchKey, TitleEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WatchKey, TitleEntry>?) = size > 128
    })
    @Volatile private var titleGeneration = Any()
    private data class SeasonKey(val series: WatchKey, val season: Int, val routes: List<ProviderRef>)
    private data class SeasonEntry(val episodes: List<Episode>, val fetched: Long)
    private val seasonLocks = Array(16) { Mutex() }
    private var premiereAlarm: kotlinx.coroutines.Job? = null
    private var premiereAt = Long.MAX_VALUE
    private val seasons = object : LinkedHashMap<SeasonKey, SeasonEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SeasonKey, SeasonEntry>?) = size > 64
    }
    private val recentCards = object : LinkedHashMap<WatchKey, TitleSummary>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WatchKey, TitleSummary>?) = size > 1024
    }

    /** Preserve the routes of the latest visible cards for key-only links and player requests. */
    internal fun rememberCards(items: List<TitleSummary>) = synchronized(titles) {
        for (item in items) {
            val aliases = item.aliasKeys()
            val linked = aliases.mapNotNull(recentCards::get).distinct().fold(item) { a, b -> a.linked(b) }
            for (alias in linked.aliasKeys()) recentCards[alias] = linked
        }
    }

    private fun knownCard(key: WatchKey): TitleSummary? {
        val recent = synchronized(titles) { recentCards[key] }
        return if (recent != null) library.linked(recent) else library.card(key)
    }

    private fun resolvedCard(summary: TitleSummary): TitleSummary =
        library.linked(summary.linked(cachedTitle(summary.key)?.summary ?: knownCard(summary.key)))
    private var titleSources = store.state.value.let { Triple(it.activeProfile, it.sources, it.builtIn) }
    private val sessionChanges = MutableStateFlow(0L)
    override val sessionRevision: StateFlow<Long> = sessionChanges.asStateFlow()
    @Volatile private var pageScope = cacheScope(store.state.value)
    override val homeCacheScope: String get() = pageScope

    /** Stable across a restart of this installation. Only the digest leaves the repository. */
    private fun cacheScope(state: WatchState): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun part(value: String) {
            digest.update(value.toByteArray())
            digest.update(0.toByte())
        }
        part(state.deviceId)
        part(state.activeProfile)
        part(metadata.source.name)
        part(config.language)
        part(config.region)
        part(preferencesOf(state).homeLanguages.joinToString(","))
        part(state.builtIn.toSortedMap().toString())
        state.sources.forEach { part(kotlinx.serialization.json.Json.encodeToString(StoredSource.serializer(), it)) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun forgetTitles() = synchronized(titles) {
        titleGeneration = Any()
        titles.clear()
        recentCards.clear()
        seasons.clear()
        premiereAlarm?.cancel()
        premiereAt = Long.MAX_VALUE
        animeSeasons.clear()
    }

    private fun cachedTitle(key: WatchKey) =
        titles[key]?.takeIf { config.now() - it.fetched in 0L until WatchHttp.DEFAULT_TTL }?.title
    private val channelLock = Mutex()
    @Volatile private var channelCache: Pair<Long, Map<WatchKey, List<Channel>>>? = null
    @Volatile private var channelRefreshing = false
    /** Whether a live source failed (or ran out of time) while [channelCache] was made, so its channels are missing from it. */
    @Volatile private var missingLiveIds: Set<String> = emptySet()
    private val channelMissing get() = missingLiveIds.isNotEmpty()
    /** The merged, name-joined list of every channel, kept for the [channelCache] map it was made from. */
    @Volatile private var directoryCache: ChannelDirectory? = null
    private val directoryLock = Mutex()
    private val guideLock = Mutex()
    private val liveHealth = LivePlaybackHealth()
    @Volatile private var channelSources: List<String> = emptyList()

    private fun defaultBuiltIns(): List<WatchPlugin> {
        val e = config.endpoints
        val regions = { store.state.value.settings["regions"]?.split(',')?.map { it.trim().lowercase() }?.filter { it.isNotEmpty() } ?: listOf(config.region.lowercase().let { if (it == "uk") "gb" else it }) }
        val lists = FreeLiveLists(e.freeLists, regions)
        val device = store.state.value.deviceId
        val freeTv = BuiltInPlugins.def(BuiltInPlugins.FREE_TV)!!
        return listOf(
            IptvOrgPlugin(http, e.iptvOrg, { guideUrls() }, guideCache,
                regional = RegionalGuide(http, e.regionalGuide, {
                    if (liveGuideSettings().regional) config.place().country.ifBlank { config.region } else ""
                }, config.now)),
            PlaylistPlugin(freeTv.id, freeTv.name, freeTv.badge, freeTv.kind, http, { listOf(e.freeTvPlaylist) },
                guideCache = guideCache, directStreamsOnly = true, includePlaylistGuides = false),
            FreeServices.pluto(http, lists, device, com.cosmotune.watch.plugins.free.PlutoVod(http, BuiltInPlugins.PLUTO, device, e.plutoBoot, e.plutoVod, config.now)),
            FreeServices.samsung(http, lists),
            PrasarBharatiPlugin(config.videoSource, config.now),
            YouTubeLivePlugin(config.videoSource, config.now),
            FreeServices.plex(http, lists, device, e.plexVod, e.plexTv, e.plexEpg),
            FamelackPlugin(http, e.famelack, webcams = false, now = config.now),
            FamelackPlugin(http, e.famelack, webcams = true, now = config.now),
            InternetArchivePlugin(http, e.archive),
            YouTubeFreePlugin(config.videoSource),
            stremio(BuiltInPlugins.PUBLIC_DOMAIN, e.publicDomain),
            stremio(BuiltInPlugins.OPENSUBTITLES, e.openSubtitles, subtitles = SubtitleOrigin.OPENSUBTITLES),
            stremio(BuiltInPlugins.WATCHHUB, e.watchHub, whereToWatch = true),
        )
    }

    private fun stremio(id: String, url: String, whereToWatch: Boolean = false, subtitles: SubtitleOrigin = SubtitleOrigin.ADDON): WatchPlugin {
        val def = BuiltInPlugins.def(id)!!
        return StremioPlugin(id, def.name, def.badge, StremioClient(http, url), def.capabilities, whereToWatchOnly = whereToWatch,
            subtitleOrigin = subtitles, torrentsEnabled = ::torrentsEnabled)
    }

    private fun guideUrls(): List<String> = store.state.value.settings["iptv.guides"]?.lines()?.map { it.trim() }?.filter { it.startsWith("http") }.orEmpty()

    override fun liveGuideSettings() = LiveGuideSettings(store.state.value.settings["iptv.regional"] != "off", guideUrls())

    override suspend fun saveLiveGuideSettings(value: LiveGuideSettings): String? {
        val feeds = value.xmltv.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (feeds.size > 5) return "You can add up to five XMLTV guides."
        for (feed in feeds) {
            val url = feed.takeIf { it.length <= 2048 && it.none(Char::isISOControl) }?.toHttpUrlOrNull()
            if (url == null || !url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                com.cosmotune.music.data.NetworkPolicy.isLocalHost(url.host)) return "Enter a public HTTPS guide address without a sign-in."
        }
        update { state ->
            val settings = state.settings.toMutableMap()
            if (feeds.isEmpty()) settings.remove("iptv.guides") else settings["iptv.guides"] = feeds.joinToString("\n")
            if (value.regional) settings.remove("iptv.regional") else settings["iptv.regional"] = "off"
            state.copy(settings = settings)
        }
        channelCache = null
        return null
    }

    // ── Plugins ──────────────────────────────────────────────────────────

    private val pluginsState = MutableStateFlow(infos(store.state.value, emptyMap()))
    override val plugins: StateFlow<List<PluginInfo>> = pluginsState.asStateFlow()

    private fun infos(state: WatchState, health: Map<String, Pair<String?, Boolean>>): List<PluginInfo> {
        val built = BuiltInPlugins.all.map { def ->
            BuiltInPlugins.info(def, state.builtIn[def.id] ?: def.defaultEnabled, health[def.id]?.first).copy(error = health[def.id]?.second == true)
        }
        val mine = state.sources.map { s ->
            val plugin = pluginFor(s)
            val script = s.spec as? UserSourceSpec.NuvioScript
            val description = s.manifest?.let { m -> (listOfNotNull(m.version?.let { "v$it" }) + m.offers).joinToString(" · ") }
                ?.takeIf { it.isNotBlank() } ?: describe(s.spec)
            PluginInfo(s.id, plugin?.kind ?: kindOf(s.spec), s.name ?: s.spec.label.ifBlank { describe(s.spec) }, description, plugin?.badge ?: "ADD",
                builtIn = false, enabled = s.enabled, defaultEnabled = true, capabilities = plugin?.capabilities.orEmpty(),
                repositoryUrl = script?.repositoryUrl, previousScriptVersion = script?.previous?.let { it.entry?.version ?: it.sha256.take(12) },
                status = health[s.id]?.first, error = health[s.id]?.second == true,
                profileSignIn = s.profileSessions[state.activeProfile]?.let { "Signed in as ${it.user} for this profile" },
                perProfileSignIn = s.spec is UserSourceSpec.Jellyfin || s.spec is UserSourceSpec.Emby)
        }
        return built + mine
    }

    private fun kindOf(spec: UserSourceSpec) = when (spec) {
        is UserSourceSpec.NuvioScript -> PluginKind.NUVIO_SCRIPT
        is UserSourceSpec.StremioAddon -> PluginKind.STREMIO_ADDON; is UserSourceSpec.Jellyfin -> PluginKind.JELLYFIN
        is UserSourceSpec.Emby -> PluginKind.EMBY; is UserSourceSpec.Plex -> PluginKind.PLEX_SERVER; is UserSourceSpec.M3u -> PluginKind.M3U
        is UserSourceSpec.Xtream -> PluginKind.XTREAM; is UserSourceSpec.LocalFolder -> PluginKind.LOCAL_FOLDER
    }

    private fun describe(spec: UserSourceSpec): String = when (spec) {
        is UserSourceSpec.NuvioScript -> listOfNotNull(spec.unavailable, spec.entry?.version?.let { "v$it" },
            if (spec.pinned) "Pinned" else null, "Streams", host(spec.scriptUrl)).joinToString(" · ")
        is UserSourceSpec.StremioAddon -> "Add-on, ${host(spec.manifestUrl)}"
        is UserSourceSpec.Jellyfin -> "Jellyfin, ${host(spec.server)}"
        is UserSourceSpec.Emby -> "Emby, ${host(spec.server)}"
        is UserSourceSpec.Plex -> "Plex, ${host(spec.server)}"
        is UserSourceSpec.M3u -> "M3U playlist${if (spec.epgUrl != null) ", guide" else ""}"
        is UserSourceSpec.Xtream -> "Xtream, ${host(spec.server)}"
        is UserSourceSpec.LocalFolder -> "Folder, ${File(spec.path).name}"
    }

    private fun host(url: String) = runCatching { java.net.URI(if ("://" in url) url else "http://$url").host }.getOrNull() ?: url

    /** Builds (once) the plugin of a stored source. */
    private fun pluginFor(s: StoredSource): WatchPlugin? = Triple(s.spec, sessionOf(s), s.manifest).let { built ->
        userPlugins[s.id]?.takeIf { it.first == built }?.second ?: runCatching { build(s, built.second) }.getOrNull()?.also { userPlugins[s.id] = built to it }
    }

    /** The sign-in a server is used with: the profile in use's own, else the one it was added with. */
    private fun sessionOf(s: StoredSource): ServerSession? = s.profileSessions[store.state.value.activeProfile]?.session ?: s.session

    private fun build(s: StoredSource, session: ServerSession?): WatchPlugin = when (val spec = s.spec) {
        is UserSourceSpec.NuvioScript -> scripts.plugin(s)
        is UserSourceSpec.StremioAddon -> {
            val name = s.name ?: spec.label.ifBlank { "Add-on" }
            StremioPlugin(s.id, name, badgeOf(name), StremioClient(http, spec.manifestUrl), s.manifest?.capabilities.orEmpty(),
                torrentsEnabled = ::torrentsEnabled, initialManifest = s.manifest, onManifest = { fresh ->
                    problemOf(fresh)?.let { error(it) }
                    require(s.manifest == null || s.manifest.id == fresh.id) { "The add-on identity changed. Review the link again." }
                    update { state ->
                        state.copy(sources = state.sources.map { current ->
                            if (current.id != s.id || current.spec != spec || current.manifest != s.manifest) current
                            else current.copy(manifest = fresh, name = spec.label.ifBlank { fresh.name })
                        })
                    }
                })
        }
        is UserSourceSpec.Jellyfin -> JellyfinPlugin(s.id, s.name ?: spec.label.ifBlank { "Jellyfin" }, http, spec.server, requireNotNull(session))
        is UserSourceSpec.Emby -> JellyfinPlugin(s.id, s.name ?: spec.label.ifBlank { "Emby" }, http, spec.server, requireNotNull(session), emby = true)
        is UserSourceSpec.Plex -> PlexPlugin(s.id, s.name ?: spec.label.ifBlank { "Plex" }, "PLEX", PluginKind.PLEX_SERVER, http,
            JellyfinPlugin.normalise(spec.server), { spec.token }, store.state.value.deviceId, free = false)
        is UserSourceSpec.M3u -> PlaylistPlugin(s.id, s.name ?: spec.label.ifBlank { "Playlist" }, "M3U", PluginKind.M3U, http, { listOf(spec.url) },
            { listOfNotNull(spec.epgUrl) }, guideCache)
        is UserSourceSpec.Xtream -> XtreamPlugin(s.id, s.name ?: spec.label.ifBlank { "Xtream" }, http, spec.server, spec.user, spec.password, guideCache)
        is UserSourceSpec.LocalFolder -> LocalFolderPlugin(s.id, s.name ?: spec.label.ifBlank { File(spec.path).name }, File(spec.path))
    }

    private fun badgeOf(name: String) = name.filter { it.isLetterOrDigit() }.take(4).uppercase().ifBlank { "ADD" }
    override suspend fun scriptRepository(url: String): List<WatchScriptEntry> =
        scripts.preview(url, checkBytes = false).repository.entries.filter { it.enabled }
    override suspend fun previewScriptRepository(url: String) = scripts.preview(url)
    override suspend fun applyScriptRepository(
        preview: WatchRepositoryPreview, selected: Set<String>, domains: List<String>, settings: kotlinx.serialization.json.JsonObject,
    ) {
        scripts.apply(preview, selected, domains, settings)
    }
    override suspend fun rollbackScript(id: String) = scripts.rollback(id)
    override suspend fun forgetScriptRepository(url: String) {
        update { state ->
            if (state.sources.any { (it.spec as? UserSourceSpec.NuvioScript)?.repositoryUrl == url }) state
            else state.copy(scriptRepositories = state.scriptRepositories.filterNot { it.url == url })
        }
    }
    override suspend fun checkScriptUpdate(id: String) = scripts.check(id)
    override suspend fun applyScriptUpdate(id: String, sha256: String) = scripts.accept(id, sha256)
    suspend fun updateScripts(log: (String) -> Unit = {}): Int = scripts.updateAll(log)

    /** Plugins that are switched on, in rank order: built-ins in page order, then the user's sources. */
    fun activePlugins(): List<WatchPlugin> {
        val state = store.state.value
        val built = builtInPlugins.filter { p -> state.builtIn[p.id] ?: (BuiltInPlugins.def(p.id)?.defaultEnabled ?: true) }
        val mine = state.sources.filter { it.enabled }.mapNotNull(::pluginFor)
        return mine.filter { it.kind in SERVER_KINDS } + built + mine.filter { it.kind !in SERVER_KINDS }
    }

    /** Below 100: the user's servers and folders; then everything else in page order. */
    private fun rankOf(pluginId: String): Int {
        val active = activePlugins()
        val i = active.indexOfFirst { it.id == pluginId }
        if (i < 0) return 10_000
        return if (active[i].kind in SERVER_KINDS) i else 100 + i
    }

    private fun ranker() = StreamRanker(config.maxHeight, config.preferredAudio, ::rankOf)

    private suspend fun <T> each(plugins: List<WatchPlugin>, block: suspend (WatchPlugin) -> T): List<Pair<WatchPlugin, T?>> = coroutineScope {
        plugins.map { p ->
            async {
                p to runCatching { withTimeoutOrNull(config.timeoutMs) { block(p) } }
                    .onFailure { report(p.id, it) }
                    .onSuccess { if (it != null) answered(p.id) }
                    .getOrNull()
            }
        }.awaitAll()
    }

    private fun report(id: String, error: Throwable) {
        if (error is kotlinx.coroutines.CancellationException) return
        status.value = status.value + (id to ((error.message ?: "Not responding") to true))
    }

    /** A plugin that answered is no longer shown as failing on the Plugins and Live pages. */
    private fun answered(id: String) {
        if (status.value[id]?.second == true) status.value = status.value - id
    }

    override suspend fun retryPlugin(id: String) {
        val plugin = activePlugins().firstOrNull { it.id == id } ?: return
        status.value = status.value - id
        if (Capability.LIVE in plugin.capabilities) channelCache = null
        // health() is null when the plugin answers; a plugin that takes longer than any other call may is not responding.
        val problem = try { withTimeout(config.timeoutMs) { plugin.health() } }
            catch (_: kotlinx.coroutines.TimeoutCancellationException) { "Not responding" }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { e.message ?: "Not responding" }
        status.value = if (problem == null) status.value - id else status.value + (id to (problem to true))
        refresh()
    }

    override suspend fun setPluginEnabled(id: String, enabled: Boolean) {
        update { s ->
            if (BuiltInPlugins.def(id) != null) s.copy(builtIn = s.builtIn + (id to enabled))
            else s.copy(sources = s.sources.map { if (it.id == id) it.copy(enabled = enabled, updatedAtMs = config.now()) else it })
        }
        channelCache = null
    }

    /** Sets a plugin setting: `iptv.guides` (XMLTV addresses, one per line) or `regions` ("in,us"). */
    suspend fun setSetting(key: String, value: String?) {
        update { s -> s.copy(settings = if (value.isNullOrBlank()) s.settings - key else s.settings + (key to value)) }
        channelCache = null
    }

    override suspend fun addUserSource(spec: UserSourceSpec): AddSourceResult = try {
        val now = config.now()
        val stored: StoredSource = when (spec) {
            is UserSourceSpec.NuvioScript -> scripts.install(spec)
            is UserSourceSpec.StremioAddon -> {
                val url = InstallLinks.manifestUrl(spec.manifestUrl) ?: error("This is not an add-on link")
                val manifest = StremioClient(http, url).manifest(ttlMs = 0)
                problemOf(manifest)?.let { error(it) }
                StoredSource("st-" + hash(url), spec.copy(manifestUrl = url), addedAtMs = now,
                    name = spec.label.ifBlank { manifest.name }, manifest = manifest)
            }
            is UserSourceSpec.Jellyfin, is UserSourceSpec.Emby -> {
                val emby = spec is UserSourceSpec.Emby
                val (server, user, password) = if (spec is UserSourceSpec.Jellyfin) Triple(spec.server, spec.user, spec.password) else (spec as UserSourceSpec.Emby).let { Triple(it.server, it.user, it.password) }
                val session = JellyfinPlugin.signIn(http, server, user, password, emby, store.state.value.deviceId)
                val kept: UserSourceSpec = if (spec is UserSourceSpec.Jellyfin) spec.copy(server = JellyfinPlugin.normalise(server), password = "")
                    else (spec as UserSourceSpec.Emby).copy(server = JellyfinPlugin.normalise(server), password = "")
                StoredSource((if (emby) "em-" else "jf-") + hash("$server|$user"), kept, session, addedAtMs = now,
                    name = spec.label.ifBlank { session.serverName ?: if (emby) "Emby" else "Jellyfin" })
            }
            is UserSourceSpec.Plex -> {
                val probe = PlexPlugin("probe", "", "", PluginKind.PLEX_SERVER, http, JellyfinPlugin.normalise(spec.server), { spec.token }, store.state.value.deviceId, false)
                probe.health()?.let { error(it) }
                StoredSource("px-" + hash(spec.server), spec.copy(server = JellyfinPlugin.normalise(spec.server)), addedAtMs = now, name = spec.label.ifBlank { "Plex" })
            }
            is UserSourceSpec.M3u -> {
                val probe = PlaylistPlugin("probe", "", "", PluginKind.M3U, http, { listOf(spec.url) })
                require(probe.channelCount() > 0) { "No channels in this playlist" }
                StoredSource("m3u-" + hash(spec.url), spec, addedAtMs = now, name = spec.label.ifBlank { "Playlist" })
            }
            is UserSourceSpec.Xtream -> {
                XtreamPlugin("probe", "", http, spec.server, spec.user, spec.password).account()
                StoredSource("xt-" + hash("${spec.server}|${spec.user}"), spec, addedAtMs = now, name = spec.label.ifBlank { host(spec.server) })
            }
            is UserSourceSpec.LocalFolder -> {
                require(File(spec.path).isDirectory) { "That folder cannot be opened" }
                StoredSource("dir-" + hash(spec.path), spec, addedAtMs = now, name = spec.label.ifBlank { File(spec.path).name })
            }
        }
        require(store.state.value.sources.none { it.id == stored.id }) { "This is already added" }
        userPlugins.remove(stored.id)
        update { s ->
            require(s.sources.none { it.id == stored.id }) { "This is already added" }
            s.copy(sources = s.sources + stored, removed = s.removed - stored.id)
        }
        channelCache = null
        AddSourceResult.Added(plugins.value.first { it.id == stored.id })
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
        AddSourceResult.Failed(e.message ?: "That could not be added")
    }

    private fun problemOf(m: com.cosmotune.watch.plugins.stremio.StremioManifest): String? = when {
        m.p2p -> "Peer-to-peer add-ons are not supported"
        m.adult -> "Adult add-ons are not supported"
        m.configurationRequired -> "This add-on must be configured on its own page first; paste the configured link"
        m.capabilities.isEmpty() -> "This add-on offers nothing Watch can use"
        else -> null
    }

    override suspend fun signInForProfile(id: String, user: String, password: String): String? = try {
        val initial = store.state.value
        val profile = initial.activeProfile
        val source = initial.sources.firstOrNull { it.id == id } ?: error("This server is no longer added")
        val (server, emby) = when (val spec = source.spec) {
            is UserSourceSpec.Jellyfin -> spec.server to false
            is UserSourceSpec.Emby -> spec.server to true
            else -> error("This source has no sign-in")
        }
        val session = JellyfinPlugin.signIn(http, server, user.trim(), password, emby, store.state.value.deviceId,
            expectedServerId = source.session?.serverId ?: source.profileSessions.values.firstNotNullOfOrNull { it.session.serverId })
        update { state ->
            check(state.activeProfile == profile && state.sources.any { it == source }) { "The viewer or server changed. Sign in again." }
            state.copy(sources = state.sources.map {
                if (it.id == id) it.copy(profileSessions = it.profileSessions + (profile to ProfileSession(user.trim(), session)), updatedAtMs = config.now()) else it
            })
        }
        source.profileSessions[profile]?.let { old ->
            val others = listOfNotNull(source.session, session) + source.profileSessions.filterKeys { it != profile }.values.map { it.session }
            JellyfinPlugin.sessionsToEnd(listOf(old.session), kept = others).forEach { signOutQuietly(source, it) }
        }
        userPlugins.remove(id); channelCache = null
        null
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
        e.message ?: "That sign-in did not work"
    }

    override suspend fun useSharedSignIn(id: String) {
        val profile = store.state.value.activeProfile
        store.state.value.sources.firstOrNull { it.id == id }?.let { source ->
            source.profileSessions[profile]?.let { mine ->
                val others = listOfNotNull(source.session) + source.profileSessions.filterKeys { it != profile }.values.map { it.session }
                JellyfinPlugin.sessionsToEnd(listOf(mine.session), kept = others).forEach { signOutQuietly(source, it) }
            }
        }
        update { s -> s.copy(sources = s.sources.map { if (it.id == id) it.copy(profileSessions = it.profileSessions - profile, updatedAtMs = config.now()) else it }) }
        userPlugins.remove(id); channelCache = null
    }

    override suspend fun removeUserSource(id: String) {
        val script = store.state.value.sources.firstOrNull { it.id == id && it.spec is UserSourceSpec.NuvioScript }
        // A Jellyfin or Emby server forgets this app's sign-ins too, so the tokens stop working there.
        store.state.value.sources.firstOrNull { it.id == id }?.let { source ->
            JellyfinPlugin.sessionsToEnd(listOfNotNull(source.session) + source.profileSessions.values.map { it.session }, kept = emptyList())
                .forEach { signOutQuietly(source, it) }
        }
        update { s -> s.copy(sources = s.sources.filterNot { it.id == id }, removed = s.removed + (id to config.now())) }
        script?.let { scripts.forget(it) }
        userPlugins.remove(id); channelCache = null
    }

    private suspend fun signOutQuietly(source: StoredSource, session: ServerSession) {
        val server = when (val spec = source.spec) {
            is UserSourceSpec.Jellyfin -> spec.server
            is UserSourceSpec.Emby -> spec.server
            else -> return
        }
        runCatching { kotlinx.coroutines.withTimeout(5_000L) { JellyfinPlugin.signOut(http, server, session) } }
    }

    override suspend fun moveUserSource(id: String, toIndex: Int) {
        update { s ->
            val item = s.sources.firstOrNull { it.id == id } ?: return@update s
            val rest = s.sources - item
            s.copy(sources = rest.toMutableList().apply { add(toIndex.coerceIn(0, rest.size), item) })
        }
    }

    override suspend fun previewInstallLink(link: String): InstallPreview {
        val url = InstallLinks.manifestUrl(link) ?: return InstallPreview(link, "Unknown", null, problem = "This is not an add-on link")
        return try {
            val m = StremioClient(http, url).manifest(ttlMs = 0)
            InstallPreview(url, m.name, m.description, m.logo, m.version, m.offers,
                alreadyInstalled = store.state.value.sources.any { (it.spec as? UserSourceSpec.StremioAddon)?.manifestUrl == url }, problem = problemOf(m),
                activity = m.activityNotice)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            InstallPreview(url, host(url), null, problem = "The add-on did not answer (${e.message})")
        }
    }

    override suspend fun installFromLink(link: String): AddSourceResult {
        val url = InstallLinks.manifestUrl(link) ?: return AddSourceResult.Failed("This is not an add-on link")
        return addUserSource(UserSourceSpec.StremioAddon(url))
    }

    private fun backupOf(state: WatchState): WatchBackup {
        val profile = state.allProfiles()[state.activeProfile]
        return WatchBackup(profile = profile?.name.orEmpty(), myList = state.myList, progress = state.progress.values.toList(),
            playlists = profile?.playlists.orEmpty(), favourites = state.favourites, preferences = preferences.value)
    }

    override suspend fun exportBackup(): String {
        val pack = exportPluginPack().takeIf { runCatching { readPluginPack(it) }.getOrDefault(emptyList()).isNotEmpty() }
        return WatchBackup.encode(backupOf(store.state.value).copy(savedAtMs = config.now(), addons = pack))
    }

    override suspend fun readBackup(text: String): String {
        val backup = WatchBackup.decode(text)
        val addons = backup.addons?.let { runCatching { readPluginPack(it).count { !it.alreadyInstalled } }.getOrDefault(0) } ?: 0
        return backup.summary(addons)
    }

    override suspend fun restoreBackup(text: String): String {
        val incoming = WatchBackup.decode(text)
        val merged = WatchBackup.merge(backupOf(store.state.value), incoming)
        update { state ->
            val all = state.allProfiles()
            val profile = all.getValue(state.activeProfile)
            val progress = merged.progress.associateBy { it.key.value }
            state.copy(myList = merged.myList, progress = progress, favourites = merged.favourites,
                profiles = all + (profile.id to profile.copy(myList = merged.myList, progress = progress, playlists = merged.playlists)))
        }
        merged.preferences?.let { setPreferences(it) }
        val added = incoming.addons?.let { runCatching { importPluginPack(it).added.size }.getOrDefault(0) } ?: 0
        WatchSyncSignals.checkpoint()
        return "Restored " + incoming.copy(addons = null).summary(added) + "."
    }

    override suspend fun exportPluginPack(): String = PluginPack.encode(store.state.value.sources.mapNotNull { s ->
        (s.spec as? UserSourceSpec.StremioAddon)?.let { PluginPack.Item(it.manifestUrl, s.name.orEmpty()) }
    })

    override suspend fun readPluginPack(payload: String): List<PluginPackItem> {
        val installed = store.state.value.sources.mapNotNull { (it.spec as? UserSourceSpec.StremioAddon)?.manifestUrl }.toSet()
        return PluginPack.decode(payload).map { PluginPackItem(it.u, it.n.ifBlank { host(it.u) }, it.u in installed) }
    }

    override suspend fun importPluginPack(payload: String, only: Set<String>?): ImportPackResult {
        val items = readPluginPack(payload).filter { only == null || it.manifestUrl in only }
        val added = mutableListOf<PluginInfo>(); val failed = mutableMapOf<String, String>(); var skipped = 0
        for (item in items) {
            if (item.alreadyInstalled) { skipped++; continue }
            when (val r = addUserSource(UserSourceSpec.StremioAddon(item.manifestUrl, item.name))) {
                is AddSourceResult.Added -> added += r.plugin
                is AddSourceResult.Failed -> failed[item.manifestUrl] = r.message
            }
        }
        return ImportPackResult(added, skipped, failed)
    }

    /** Checks every switched-on plugin and fills the Plugins page's status line. */
    suspend fun refreshHealth() {
        val results = each(activePlugins()) { it.health() }
        status.value = status.value + results.associate { (p, msg) -> p.id to (msg to (msg != null)) }
        refresh()
    }

    // ── Home ─────────────────────────────────────────────────────────────

    override suspend fun home(filter: HomeFilter): WatchHome = homeUpdates(filter).last()

    override fun homeUpdates(filter: HomeFilter, previous: WatchHome?): Flow<WatchHome> =
        loadHome(filter, previous, metadata, config.timeoutMs) { rows ->
            val free = rows.filter { it.pluginId != null }
            val films = popularFilms(rows)
            val probed = if (filter == HomeFilter.SERIES) emptyMap() else probeFree(films)
            (featuredPopular(films, free, probed) ?: bestFree(free, rows, ::playable))
                ?.let { (summary, badge) -> Featured(summary, listOfNotNull(badge), store.state.value.progress[summary.key.value]) }
        }

    /** The trending and popular films of the metadata rows, in their order, with a picture for the featured card. */
    private fun popularFilms(meta: List<HomeRow>): List<TitleSummary> =
        meta.filter { it.id.startsWith("tmdb:trending:film") || it.id.startsWith("tmdb:popular:film") || it.id == "cinemeta:movie/top" }
            .flatMap { it.items }.filter { it.type == TitleType.FILM && (it.backdropUrl != null || it.posterUrl != null) }.distinctBy { it.key }

    /**
     * Which of the first few [films] a free plugin (Pluto TV, Plex, YouTube's free films, the Archive, Public Domain Movies)
     * can play, with the badge of the copy found. Bounded in time: the home never waits long for it.
     */
    private suspend fun probeFree(films: List<TitleSummary>): Map<WatchKey, String> = coroutineScope {
        val plugins = activePlugins().filter { it.id in FREE_FILM_PLUGINS && Capability.STREAMS in it.capabilities }
        if (plugins.isEmpty() || films.isEmpty()) return@coroutineScope emptyMap()
        withTimeoutOrNull(FEATURED_PROBE_MS) {
            films.take(4).map { film ->
                async {
                    val target = targetOf(film)
                    val found = plugins.map { p -> async { runCatching { p.streams(target) }.getOrNull().orEmpty().firstOrNull { it.isPlayable } } }.awaitAll().filterNotNull().firstOrNull()
                    found?.let { film.key to "FREE · " + it.source.pluginName.removePrefix("Free on ").uppercase() }
                }
            }.awaitAll().filterNotNull().toMap()
        }.orEmpty()
    }

    /** The first popular film a free plugin has: listed in a free plugin's row by name, or found by [probeFree]. */
    private fun featuredPopular(films: List<TitleSummary>, free: List<HomeRow>, probed: Map<WatchKey, String>): Pair<TitleSummary, String?>? {
        val freeItems = free.filter { it.pluginId in FREE_FILM_PLUGINS }.flatMap { it.items }
        for (film in films.take(12)) {
            probed[film.key]?.let { return film to it }
            freeItems.firstOrNull { com.cosmotune.watch.meta.NameMatch.same(it.name, film.name) && (film.year == null || it.year == null || kotlin.math.abs(it.year - film.year) <= 1) }
                ?.let { return film to it.badge }
        }
        return null
    }

    /** The best free title when no popular film is free: a free service's film with a wide picture first, then the first of the rows. */
    private suspend fun bestFree(free: List<HomeRow>, rows: List<HomeRow>, playable: suspend (HomeRow, TitleSummary) -> Boolean?): Pair<TitleSummary, String?>? {
        // A free row's item is played by the plugin that lists it, which can hold an item with no film in it (an Archive item
        // whose files were taken down): the first few with a picture are asked, and one that plainly has nothing is passed over.
        val pictured = (free.filter { it.pluginId != BuiltInPlugins.ARCHIVE } + free.filter { it.pluginId == BuiltInPlugins.ARCHIVE })
            .flatMap { row -> row.items.filter { it.backdropUrl != null }.map { row to it } }.distinctBy { it.second.key }
        val checked = withTimeoutOrNull(FEATURED_PROBE_MS) {
            pictured.take(4).firstOrNull { (row, item) -> playable(row, item) != false }?.second
        }
        val pick = checked
            ?: pictured.firstOrNull()?.second
            ?: free.firstOrNull { it.items.isNotEmpty() }?.items?.first()
            ?: rows.firstOrNull()?.items?.firstOrNull()
        return pick?.let { it to it.badge }
    }

    /** Whether the plugin that lists [item] in [row] has a copy it can play: false only when it answered with none. */
    private suspend fun playable(row: HomeRow, item: TitleSummary): Boolean? {
        val plugin = activePlugins().firstOrNull { it.id == row.pluginId && Capability.STREAMS in it.capabilities } ?: return null
        return runCatching { plugin.streams(targetOf(item)).any { it.isPlayable } }.getOrNull()
    }

    private val homeRequests = kotlinx.coroutines.sync.Semaphore(3)

    override suspend fun homePage(row: HomeRow, filter: HomeFilter, position: HomePosition, revision: Long): HomePage =
        homeRequests.withPermit {
            checkSession(revision)
            val batch = try {
                withTimeoutOrNull(config.timeoutMs) {
                    if (row.pluginId == null) metadata.homeBatch(row.id, position)
                    else {
                        val plugin = activePlugins().firstOrNull { it.id == row.pluginId } ?: error("Source unavailable")
                        val catalog = row.catalog ?: plugin.catalogs().first { "plugin:${plugin.id}:${it.id}" == row.id }
                        plugin.catalogBatch(catalog, position)
                    }
                } ?: HomePage.failed(position, "Source timed out")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                HomePage.failed(position, "Couldn't load titles")
            }
            synchronized(titles) {
                checkSession(revision)
                if (batch.items.isNotEmpty()) rememberCards(batch.items)
            }
            batch
        }

    override suspend fun rowPage(rowId: String, skip: Int): List<TitleSummary> {
        val plugin = if (rowId.startsWith("plugin:")) rowId.substringAfter(':').substringBefore(':') else null
        val row = HomeRow(rowId, "", emptyList(), pluginId = plugin)
        val position = HomePosition(skip, if (rowId.startsWith("tmdb:")) 1 + (skip + 19) / 20 else 1)
        return homePage(row, HomeFilter.ALL, position, sessionRevision.value).items
    }

    override suspend fun discoverShelves(pluginId: String, filter: HomeFilter, revision: Long): List<HomeRow> {
        checkSession(revision)
        val plugin = activePlugins().first { it.id == pluginId }
        val type = filter.titleType
        val catalogs = withTimeoutOrNull(config.timeoutMs) { plugin.catalogs() } ?: error("Source timed out")
        checkSession(revision)
        return catalogs.filter { it.home && (type != null || !it.tabOnly) && (type == null || !it.anyKind && (it.type == null || it.type == type)) }
            .distinctBy { it.id }.map { catalog ->
                HomeRow("plugin:${plugin.id}:${catalog.id}", catalog.name, emptyList(), plugin.displayName,
                    plugin.id, deferred = true, catalog = catalog)
            }
    }

    // A cold movie screen must not fetch the worldwide channel lists, webcams, and all
    // their logos just to fill one strip. Reuse a matching directory after Live has run.
    // Until then only check the top local broadcasters from the built-in definitions.
    internal suspend fun homeLivePreview(): List<LiveNowItem> {
        val enabled = activePlugins().filter { Capability.LIVE in it.capabilities }
        val cached = directoryCache?.takeIf {
            it.raw === channelCache?.second && channelSources == enabled.map { plugin -> plugin.id }
        }
        val preview = cached ?: run {
            val broadcasters = enabled.filterIsInstance<OfficialLivePlugin>()
            if (broadcasters.isEmpty()) return emptyList()
            val rows = broadcasters.flatMap { p -> p.channelList.map(p::channelOf) }
            ChannelDirectory(rows.groupBy { it.key }, broadcasters)
        }
        return livePage(preview, 12, 1)
    }

    override suspend fun liveNow(limit: Int): List<LiveNowItem> = livePage(directory(), limit, LIVE_NOW_PAGES)

    private suspend fun livePage(listings: ChannelDirectory, limit: Int, pages: Int): List<LiveNowItem> {
        if (limit <= 0) return emptyList()
        val t = config.now()
        val state = store.state.value
        val ranked = kotlinx.coroutines.withContext(Dispatchers.Default) {
            listings.browse(ChannelFilter(), state.favourites, config.place(), liveHealth.results(state.activeProfile, t), t, false).first
        }
        // A channel played from a YouTube live (DD, Live on YouTube) is only "live now" while it has something live; the row
        // looks a little further down the ranking (a few pages at most) to stay full.
        val out = mutableListOf<LiveNowItem>()
        for (page in ranked.asSequence().chunked(limit).take(pages)) {
            val window = guideFrom(listings, page, t - 6 * WatchHttp.HOUR, t + 12 * WatchHttp.HOUR)
            out += window.rows.map { row ->
                val i = row.programmes.indexOfFirst { it.isOnAt(t) }
                LiveNowItem(row.channel, row.programmes.getOrNull(i), if (i >= 0) row.programmes.getOrNull(i + 1) else row.programmes.firstOrNull { it.startMs > t })
            }.filter { it.now != null || it.channel.pluginId !in LIVE_ON_YOUTUBE }
            if (out.size >= limit) break
        }
        return out.take(limit)
    }

    // ── Live events ──────────────────────────────────────────────────────

    /** The Spotlight's score sources, keyless: ESPN's football (OpenLigaDB standing in for its Bundesliga) and cricket. */
    private val football = com.cosmotune.watch.live.EspnFootball(http, config.endpoints.espnFootball,
        openLigaDb = com.cosmotune.watch.live.OpenLigaDb(http, config.endpoints.openLigaDb))
    private val cricket = com.cosmotune.watch.live.EspnCricket(http, config.endpoints.espnCricketHeader, config.endpoints.espnCricket)

    private fun scoreSources(): List<ScoreSource> = listOf(football, cricket)

    /** The DD and YouTube channels whose live videos can be a special or carry a match, of the plugins that are on. */
    private suspend fun eventChannels(): List<LiveChannelNow> = coroutineScope {
        activePlugins().filterIsInstance<OfficialLivePlugin>().flatMap { p -> p.channelList.filter { it.slug in EVENT_CHANNELS }.map { p to it } }.map { (p, def) ->
            async {
                runCatching { p.liveOf(def) }.getOrNull()?.let { LiveChannelNow(p.channelOf(def), p.badge, def.allDay, it.lives, it.upcoming) }
            }
        }.awaitAll().filterNotNull()
    }

    private val spotlight = com.cosmotune.watch.live.SpotlightSources(http)
    // News and coming events only in the real app: tests that bring their own plugins never reach the open web.
    private val liveEventsHub = LiveEventsHub(::scoreSources, ::eventChannels, config.place, config.now, config.timeoutMs,
        news = { place, now -> if (builtIns == null) spotlight.news(place, now) else emptyList() },
        events = { now -> if (builtIns == null) spotlight.majorEvents(now) else emptyList() })

    override fun liveEvents(): Flow<List<LiveEvent>> = liveEventsHub.flow()

    override fun liveEvents(interest: com.cosmotune.watch.model.LiveInterest): Flow<List<LiveEvent>> = liveEventsHub.flow(interest)

    /** The events once, without polling (tests). */
    suspend fun liveEventsNow(): List<LiveEvent> = liveEventsHub.current()

    override suspend fun matchDetail(event: LiveEvent): com.cosmotune.watch.model.MatchDetail? = runCatching {
        val t = config.now()
        when {
            event.id.startsWith("football:espn:") -> football.detail(event, t)?.let { com.cosmotune.watch.model.MatchDetail(event.id, football = it, updatedAtMs = t) }
            event.id.startsWith("cricket:espn:") -> cricket.detail(event)?.let { com.cosmotune.watch.model.MatchDetail(event.id, cricket = it, updatedAtMs = t) }
            else -> null
        }
    }.getOrNull()

    // ── Pages ────────────────────────────────────────────────────────────

    override suspend fun title(key: WatchKey): Title? = loadTitle(key, knownCard(key))
    override suspend fun title(summary: TitleSummary): Title? = loadTitle(summary.key, summary.linked(knownCard(summary.key)))

    private val offers = SavedOffers(config.now)

    override suspend fun savedAvailability(summary: TitleSummary): String? {
        val revision = sessionRevision.value
        val card = resolvedCard(summary)
        return offers.lookup(card, revision) {
            val enabled = activePlugins()
            val refs = card.routes().map { it.pluginId } + card.origin
            val catalogue = enabled.filter { it.id in refs && Capability.STREAMS in it.capabilities }
            val listings = enabled.filter { Capability.WHERE_TO_WATCH in it.capabilities }
            val cached = card.aliasKeys().firstNotNullOfOrNull(::cachedTitle)
            val external = cached?.whereToWatch.orEmpty().map { it.name }
            when {
                catalogue.isNotEmpty() -> offerLine("From", catalogue.map { it.displayName })
                external.isNotEmpty() -> offerLine("Listed on", external)
                else -> {
                    val names = mutableListOf<String>()
                    if (metadata is TmdbMetadata && cached == null) {
                        metadataKey(card.key, card)?.let { key ->
                            runCatching { metadata.title(key)?.whereToWatch }.getOrNull()?.mapTo(names) { it.name }
                            currentCoroutineContext().ensureActive()
                        }
                    }
                    if (names.isEmpty() && listings.isNotEmpty() && card.type == TitleType.FILM) {
                        val film = PlayTarget.Film(card.key, card.ids, card.name, card.year, card.runtimeMin, card.providerRefs)
                        for (p in listings) {
                            runCatching { p.whereToWatch(film.forProvider(p.id)) }.getOrNull()?.mapTo(names) { it.name }
                            currentCoroutineContext().ensureActive()
                        }
                    }
                    offerLine("Listed on", names) ?: if (card.type == TitleType.FILM) {
                        // Same bounded public lookup as Home, never search private add-ons or open a player here.
                        probeFree(listOf(card))[card.key]
                    } else null
                }
            }
        }.takeIf { revision == sessionRevision.value }
    }

    private suspend fun <T> readPage(load: suspend () -> T): T? = try {
        withTimeoutOrNull(config.timeoutMs) { load() }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) { null }

    private fun metadataKey(key: WatchKey, card: TitleSummary?): WatchKey? =
        (listOfNotNull(card?.key, key) + card?.aliasKeys().orEmpty()).firstOrNull(metadata::owns)

    /** Each provider is asked with its own key. Keep public artwork and text when only seasons were missing. */
    private suspend fun fetchTitle(key: WatchKey, card: TitleSummary?): Title? {
        val public = metadataKey(key, card)?.let { readPage { metadata.title(it) } }
        if (public != null && (public.type != TitleType.SERIES || public.seasons.isNotEmpty())) return public
        val providers = activePlugins().associateBy { it.id }
        val type = card?.type ?: if (key.kind == WatchKey.Kind.SERIES) TitleType.SERIES else TitleType.FILM
        for (ref in card?.routes().orEmpty()) {
            val plugin = providers[ref.pluginId] ?: continue
            val native = readPage { plugin.title(type.keyFor(ref.pluginId, ref.id), ref) } ?: continue
            if (public == null) return native
            if (native.type == public.type && native.seasons.isNotEmpty()) return public.copy(
                seasons = native.seasons, summary = public.summary.linked(native.summary))
        }
        if (public != null) return public
        if (card?.routes()?.any { it.pluginId == key.namespace } == true) return null
        return (providers[key.namespace] ?: builtInPlugins.firstOrNull { it.id == key.namespace })?.let { readPage { it.title(key) } }
    }

    private suspend fun loadTitle(key: WatchKey, card: TitleSummary?): Title? {
        val generation = titleGeneration
        val cached = cachedTitle(key) ?: card?.aliasKeys()?.firstNotNullOfOrNull(::cachedTitle)
        if (cached != null && (card == null || cached.summary.linked(card) == cached.summary)) return cached
        val result = cached?.takeIf { it.type == TitleType.FILM || it.seasons.isNotEmpty() } ?: fetchTitle(key, card) ?: return null
        // A TMDB /find response confirms the requested IMDb alias even when the detail response omits it.
        val given = key.externalIds()
        val raw = result.summary
        val linked = if (given.isEmpty || raw.ids.conflicts(given)) raw else raw.copy(ids = raw.ids.merge(given))
        val summary = library.linked(linked.linked(card))
        val base = result.copy(summary = summary, seasons = result.seasons.map { it.copy(seriesKey = summary.key) })
        val ids = base.summary.ids
        val mdb = store.state.value.settings["watch.key.mdblist"]?.let { apiKey ->
            runCatching { com.cosmotune.watch.meta.MdbListRatings.fetch(http, ids.imdb, ids.tmdb, base.summary.type == TitleType.SERIES, apiKey) }.getOrNull()
        }.orEmpty()
        val ratings = mdb + store.state.value.settings["watch.key.omdb"]?.let { apiKey ->
            ids.imdb?.let { imdb -> runCatching { com.cosmotune.watch.meta.OmdbRatings.fetch(http, imdb, apiKey) }.getOrNull() }
        }.orEmpty()
        val rated = if (ratings.isEmpty()) base else base.copy(ratings = (base.ratings + ratings).distinctBy { it.source })
        val enriched = simklPicks(rated) ?: rated
        synchronized(titles) {
            if (generation !== titleGeneration) return null
            val entry = TitleEntry(enriched, config.now())
            for (alias in summary.aliasKeys() + key) titles[alias] = entry
        }
        linkSavedAliases(summary, generation)
        return enriched
    }

    /** Persist newly learned links only for titles already saved in this viewer's library. */
    private suspend fun linkSavedAliases(card: TitleSummary, generation: Any) {
        val aliases = card.aliasKeys()
        if (aliases.size < 2 || aliases.none { library.card(it) != null }) return
        fun updated(summary: TitleSummary): TitleSummary = if (summary.sameTitleAs(card)) summary.linked(card) else summary
        if (aliases.all { alias -> library.card(alias)?.let { updated(it) == it } == true }) return
        update { state ->
            if (generation !== titleGeneration || state.activeProfile != activeProfile.value) return@update state
            val list = state.myList.map { item ->
                val saved = updated(item.summary)
                if (saved == item.summary) item else item.copy(key = saved.key, summary = saved)
            }.distinctBy { it.key }
            val progress = state.progress.values.map { p ->
                val parent = p.key.seriesKey ?: p.key
                if (parent !in aliases) p else p.copy(key = p.key.under(card.key), summary = p.summary?.let(::updated) ?: card)
            }.sortedBy { it.updatedAtMs }.associateBy { it.key.value }
            state.copy(myList = list, progress = progress)
        }
    }

    /** The title with Simkl's More like this, when the listener chose it and Simkl is connected; null to keep TMDB's. */
    private suspend fun simklPicks(title: Title): Title? {
        if (!preferences.value.simklPicks) return null
        val client = tracking.clientIdOf(WatchTracker.SIMKL) ?: return null
        val picks = runCatching {
            com.cosmotune.watch.meta.SimklPicks(http, client).picks(title.summary.ids, title.summary.type) { name, year, type ->
                metadata.search(name).firstOrNull { it.type == type && com.cosmotune.watch.meta.NameMatch.same(it.name, name) && (year == null || it.year == null || kotlin.math.abs(it.year - year) <= 1) }
            }
        }.getOrNull()
        return picks?.takeIf { it.isNotEmpty() }?.let { title.copy(moreLikeThis = it) }
    }

    override suspend fun episodes(series: WatchKey, season: Int): List<Episode> {
        val generation = titleGeneration
        val card = cachedTitle(series)?.summary ?: knownCard(series)
        val key = SeasonKey(card?.key ?: series, season, card?.routes().orEmpty())
        return seasonLocks[key.hashCode() and 15].withLock {
            if (generation !== titleGeneration) return@withLock emptyList()
            synchronized(titles) { seasons[key] }?.takeIf { config.now() - it.fetched in 0L until WatchHttp.DEFAULT_TTL }
                ?.let { return@withLock it.episodes }
            val result = loadSeason(series, season, card, generation)
            synchronized(titles) {
                if (generation !== titleGeneration) return@withLock emptyList()
                if (result.isNotEmpty()) {
                    seasons[key] = SeasonEntry(result, config.now())
                    schedulePremiere(result.asSequence())
                }
            }
            result
        }
    }

    /** Called under the titles lock. One timer invalidates all open episode views and the player's next-up decision. */
    private fun schedulePremiere(rows: Sequence<Episode>) {
        val now = config.now()
        val next = rows.mapNotNull { it.premiereMs }.filter { it > now && it < premiereAt }.minOrNull() ?: return
        premiereAlarm?.cancel()
        premiereAt = next
        premiereAlarm = scope.launch {
            kotlinx.coroutines.delay(next - now)
            synchronized(titles) {
                if (premiereAt != next) return@synchronized
                premiereAt = Long.MAX_VALUE
                premiereAlarm = null
                progressVersion.value++
                schedulePremiere(seasons.values.asSequence().flatMap { it.episodes.asSequence() })
            }
        }
    }

    private suspend fun loadSeason(series: WatchKey, season: Int, card: TitleSummary?, generation: Any): List<Episode> {
        val external = metadataKey(series, card)
        var rows = external?.let { readPage { metadata.episodes(it, season) } }.orEmpty()
        if (rows.isEmpty()) {
            val providers = activePlugins().associateBy { it.id }
            val routes = card?.routes().orEmpty()
            for (ref in routes) {
                val plugin = providers[ref.pluginId] ?: continue
                rows = readPage { plugin.episodes(WatchKey.series(ref.pluginId, ref.id), season, ref) }.orEmpty()
                if (rows.isNotEmpty()) break
            }
            if (rows.isEmpty() && routes.none { it.pluginId == series.namespace }) {
                val own = providers[series.namespace] ?: builtInPlugins.firstOrNull { it.id == series.namespace }
                rows = own?.let { readPage { it.episodes(series, season) } }.orEmpty()
            }
        }
        if (generation !== titleGeneration) return emptyList()
        val parent = card?.key ?: rows.firstOrNull()?.seriesKey ?: series
        val listed = rows.filter { it.season == season }.distinctBy { it.number }.sortedBy { it.number }.map { e ->
            e.copy(key = WatchKey.episode(parent.namespace, parent.id, season, e.number), seriesKey = parent,
                providerRefs = e.routesWith(card?.routes().orEmpty()))
        }
        if (listed.isEmpty()) return listed
        // Anime: MyAnimeList's filler and recap marks, when the season is found there.
        val anime = runCatching { animeSeason(series, season) }.getOrNull() ?: return listed
        val kinds = runCatching { com.cosmotune.watch.meta.AnimeMatch.kinds(http, anime.malId) }.getOrDefault(emptyMap())
        if (kinds.isEmpty()) return listed
        return listed.map { e -> kinds[e.number + anime.offset]?.let { e.copy(kind = it) } ?: e }
    }

    private val animeSeasons = ConcurrentHashMap<String, Optional<com.cosmotune.watch.meta.AnimeSeason>>()

    /**
     * The MyAnimeList entry of [series]' [season]: the listener's own match ("Match anime season"), else one looked up on
     * MyAnimeList by name and the season's year, for a Japanese animated series only. Kept for the process.
     */
    internal suspend fun animeSeason(series: WatchKey, season: Int): com.cosmotune.watch.meta.AnimeSeason? {
        if (season < 1) return null
        store.state.value.settings["watch.mal.${series.value}.$season"]?.toIntOrNull()?.let { return com.cosmotune.watch.meta.AnimeSeason(it) }
        val key = "${series.value}:$season"
        animeSeasons[key]?.let { return it.orElse(null) }
        val title = title(series) ?: return null
        val anime = title.summary.genres.any { it.equals("Animation", true) } && (title.originalLanguage == "ja" || "JP" in title.countries)
        val found = if (!anime) null else {
            title.summary.ids.mal?.takeIf { season == 1 }?.let { com.cosmotune.watch.meta.AnimeSeason(it) } ?: run {
                val numbered = title.seasons.filter { it.number > 0 }.sortedBy { it.number }
                fun year(s: com.cosmotune.watch.model.Season?) = s?.airDate?.take(4)?.toIntOrNull()
                val earlier = numbered.filter { it.number < season }.sumOf { it.episodeCount }
                com.cosmotune.watch.meta.AnimeMatch.season(http, title.summary.name, season,
                    year(numbered.firstOrNull { it.number == season }), earlier, year(numbered.firstOrNull()) ?: title.firstYear)
            }
        }
        animeSeasons[key] = Optional.ofNullable(found)
        return found
    }

    override suspend fun nextUp(series: WatchKey): NextUp? = resolveNext(series, title(series))
    override suspend fun nextUp(summary: TitleSummary): NextUp? = resolveNext(summary.key, title(summary))

    override suspend fun nextEpisode(episode: WatchKey): Episode? {
        val series = episode.seriesKey ?: return null
        return resolveNext(series, title(series), episode)?.episode
    }

    private suspend fun resolveNext(series: WatchKey, page: Title?, after: WatchKey? = null): NextUp? {
        val aliases = page?.summary?.aliasKeys().orEmpty() + series
        val marks = library.positions.values.filter { it.key.seriesKey in aliases }
        return resolveSeriesPlayback(page?.seasons.orEmpty(), marks, today(), after, config.now()) { episodes(page?.key ?: series, it) }
    }

    override fun targetOf(summary: TitleSummary): PlayTarget {
        val card = resolvedCard(summary)
        return when (card.type) {
            TitleType.FILM -> PlayTarget.Film(card.key, card.ids, card.name, card.year, card.runtimeMin, card.routes())
            // Catalogue availability probes only. Actual series playback always resolves a specific episode with nextUp.
            TitleType.SERIES -> PlayTarget.EpisodeOf(WatchKey.episode(card.key.namespace, card.key.id, 1, 1), card.ids, card.name, 1, 1,
                year = card.year, providerRefs = card.routes())
        }
    }

    override fun targetOf(series: Title, episode: Episode): PlayTarget {
        val card = resolvedCard(series.summary)
        val key = if (episode.seriesKey in card.aliasKeys()) episode.key.under(card.key) else episode.key
        return PlayTarget.EpisodeOf(key, card.ids, card.name, episode.season, episode.number, episode.ids, episode.name, card.year,
            PlayTarget.absoluteOf(series.seasons, episode.season, episode.number), episode.routesWith(card.routes()))
    }

    /** Fills ids a plugin will need (IMDb for add-ons) from the metadata page. */
    private suspend fun enrich(target: PlayTarget): PlayTarget = when (target) {
        is PlayTarget.Film -> if (target.ids.imdb != null && target.year != null) target else title(target.key)?.summary?.let {
            target.copy(ids = target.ids.merge(it.ids), year = target.year ?: it.year, runtimeMin = target.runtimeMin ?: it.runtimeMin,
                providerRefs = (target.providerRefs + it.routes()).distinct())
        } ?: target
        is PlayTarget.EpisodeOf -> {
            val series = if (target.seriesIds.imdb != null && target.season <= 1) null else target.key.seriesKey?.let { title(it) }
            if (series == null) target else target.copy(seriesIds = target.seriesIds.merge(series.summary.ids), year = target.year ?: series.summary.year,
                absoluteEpisode = target.absoluteEpisode ?: PlayTarget.absoluteOf(series.seasons, target.season, target.episode),
                providerRefs = (target.providerRefs + series.summary.routes()).distinctBy { Triple(it.pluginId, it.id, it.type) })
        }
        else -> target
    }

    // ── Sources ──────────────────────────────────────────────────────────

    override fun sources(target: PlayTarget, hint: StreamHint?): Flow<SourcesState> =
        resolveSources(target, hint)

    override fun retrySources(previous: SourcesState, ids: Set<String>): Flow<SourcesState> =
        if (ids.isEmpty()) sources(previous.target) else resolveSources(previous.target, null, previous, ids)

    private fun resolveSources(
        target: PlayTarget, hint: StreamHint?, previous: SourcesState? = null, only: Set<String>? = null,
    ): Flow<SourcesState> = channelFlow {
        val revision = sessionRevision.value
        val full = previous?.target ?: enrich(target)
        val live = (full as? PlayTarget.Live)?.channel
        val owners = live?.let { directoryCache?.owners(it) ?: (listOf(it) + it.also) }.orEmpty().groupBy { it.pluginId }
        val cooling = live?.let {
            liveHealth.failedUrls(store.state.value.activeProfile, directoryCache?.get(it.key)?.key ?: it.key, config.now())
        }.orEmpty()
        val candidates = activePlugins()
        val enabled = candidates.mapTo(mutableSetOf()) { it.id }
        val incompatible = mutableSetOf<String>()
        val plugins = candidates.filter { p ->
            if (live != null) Capability.LIVE in p.capabilities && p.id in owners
            else if (p.supportsStreams(full.forProvider(p.id)) || Capability.WHERE_TO_WATCH in p.capabilities) true
            else { if (Capability.STREAMS in p.capabilities) incompatible += p.id; false }
        }
        val requested = plugins.filter { only == null || it.id in only }
        val names = plugins.associate { it.id to it.displayName }
        val lock = Mutex()
        val streams = previous?.streams.orEmpty().filter { it.source.pluginId in enabled }.toMutableList()
        val pending = requested.map { it.id }.toMutableSet()
        val errors = previous?.errors.orEmpty().filterKeys { it in enabled && it !in pending }.toMutableMap()
        val timedOut = previous?.timedOut.orEmpty().filter { it in enabled && it !in pending }.toMutableSet()
        val where = previous?.whereToWatch.orEmpty().toMutableList()
        if (full !is PlayTarget.Live) cachedTitle(full.key.seriesKey ?: full.key)?.whereToWatch?.let(where::addAll)
        val ranker = ranker()
        suspend fun emitNow() {
            val base = ranker.rank(streams, hint)
            val ranked = if (live == null) preferences.value.sources.prioritize(base) else base
            val ordered = if (cooling.isEmpty()) ranked else ranked.sortedBy { channelUrlHash(it.url) in cooling }
            val update = SourcesState(full, ordered, pending.toSet(), errors.toMap(), where.distinctBy { it.name }, timedOut.toSet(), names, incompatible)
            if (live == null && revision == sessionRevision.value) offers.record(update, revision)
            send(update)
        }
        lock.withLock { emitNow() }
        coroutineScope {
            for (p in requested) launch {
                // A channel several sources list is asked of each as that source lists it, so its copies are one channel's sources.
                val result = runCatching {
                    withTimeoutOrNull(config.timeoutMs) {
                        if (live != null) {
                            // Xtream variants can share the canonical IPTV key but have separate provider stream numbers.
                            val copies = owners.getValue(p.id).distinctBy { Triple(it.key, it.tvgId, it.epgId) }
                            val answers = copies.map { copy -> runCatching { p.streams(PlayTarget.Live(copy)) } }
                            val streams = answers.flatMap { it.getOrNull().orEmpty() }
                            if (streams.isEmpty()) answers.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
                            Pair(streams, emptyList<WatchProvider>())
                        } else if (Capability.WHERE_TO_WATCH in p.capabilities && !p.supportsStreams(full.forProvider(p.id))) Pair(emptyList(), p.whereToWatch(full.forProvider(p.id)))
                        else Pair(p.streams(full.forProvider(p.id)), emptyList<WatchProvider>())
                    }
                }
                // A plug-in can cancel its own child job. Never strand that plug-in in "checking",
                // but do propagate cancellation when the viewer has left this request.
                currentCoroutineContext().ensureActive()
                lock.withLock {
                    pending -= p.id
                    result.onSuccess { answer ->
                        if (answer == null) timedOut += p.id
                        else { streams += answer.first; where += answer.second }
                    }.onFailure { errors[p.id] = if (it is kotlinx.coroutines.CancellationException) "Request interrupted" else it.message ?: "Not responding" }
                    emitNow()
                }
            }
        }
    }

    override suspend fun sourcesNow(target: PlayTarget, hint: StreamHint?): SourcesState = sources(target, hint).last()

    override suspend fun subtitles(target: PlayTarget, stream: Stream?, languages: List<String>): List<Subtitle> {
        val full = enrich(target)
        val extra = store.state.value.settings["watch.key.subdl"]?.let { apiKey ->
            runCatching { com.cosmotune.watch.plugins.subtitles.SubDl.search(http, full, languages, apiKey) }.getOrNull()
        }.orEmpty()
        val found = each(activePlugins().filter { Capability.SUBTITLES in it.capabilities }) { it.subtitles(full.forProvider(it.id), stream) }.flatMap { it.second.orEmpty() } + extra
        val all = (stream?.subtitles.orEmpty() + found).distinctBy { it.url ?: it.id }
        if (languages.isEmpty()) return all
        return all.sortedBy { s -> languages.indexOfFirst { LanguageCodes.same(it, s.language) }.let { if (it < 0) languages.size else it } }
    }

    // ── Live TV ──────────────────────────────────────────────────────────

    /**
     * Every channel of the switched-on live plugins, by key; a key listed by two plugins keeps both. A list older than half an
     * hour still answers at once, and a fresh one is fetched behind it, so a search never waits for every live source again.
     * A list that a source failed to answer is kept only [MISSING_SOURCE_MS]: the next ask after that waits for the sources again,
     * so the failed one's channels (iptv-org's, after a connection reset) come back instead of staying away for half an hour.
     */
    private suspend fun channelsByKey(): Map<WatchKey, List<Channel>> {
        val liveIds = activePlugins().filter { Capability.LIVE in it.capabilities }.map { it.id }
        val cached = channelCache?.takeIf { channelSources == liveIds } ?: return loadChannels()
        if (channelMissing && config.now() - cached.first >= MISSING_SOURCE_MS) return loadChannels()
        if (config.now() - cached.first >= 30 * 60_000L && !channelRefreshing) {
            channelRefreshing = true
            scope.launch { try { loadChannels() } finally { channelRefreshing = false } }
        }
        return cached.second
    }

    private suspend fun loadChannels(): Map<WatchKey, List<Channel>> = channelLock.withLock {
        val revision = sessionRevision.value
        val live = activePlugins().filter { Capability.LIVE in it.capabilities }
        // Kept half an hour, for the same live sources: an add-on that arrived by cloud sync (not through addUserSource, which
        // drops the copy) is asked at once too. A caller that waited for the lock finds the list the one before it fetched.
        val liveIds = live.map { it.id }
        val keep = if (channelMissing) MISSING_SOURCE_MS else 30 * 60_000L
        channelCache?.takeIf { config.now() - it.first < keep && channelSources == liveIds }?.let { return it.second }
        val lists = each(live) { it.channels() }
        val byKey = LinkedHashMap<WatchKey, MutableList<Channel>>()
        for ((_, list) in lists) for (c in list.orEmpty()) byKey.getOrPut(c.key) { mutableListOf() } += c
        val result: Map<WatchKey, List<Channel>> = byKey
        // Nothing from any plugin (offline, or each one still loading past its time) is not kept, so the next ask tries again.
        synchronized(this) {
            checkSession(revision)
            missingLiveIds = lists.mapNotNull { (plugin, rows) -> plugin.id.takeIf { rows == null } }.toSet()
            if (result.isNotEmpty()) { channelCache = config.now() to result; channelSources = liveIds }
        }
        result
    }

    private suspend fun directory(): ChannelDirectory {
        val revision = sessionRevision.value
        val raw = kotlinx.coroutines.withContext(Dispatchers.IO) { channelsByKey() }
        directoryCache?.takeIf { it.raw === raw }?.let { return it }
        return directoryLock.withLock {
            directoryCache?.takeIf { it.raw === raw }
                ?: kotlinx.coroutines.withContext(Dispatchers.Default) { ChannelDirectory(raw, activePlugins()) }.also {
                    synchronized(this) {
                        checkSession(revision)
                        directoryCache = it
                        favouritesState.value = it.favouriteKeys(store.state.value.favourites)
                    }
                }
        }
    }

    private suspend fun browse(filter: ChannelFilter, counts: Boolean): Pair<List<Channel>, ChannelFacets> =
        kotlinx.coroutines.withContext(Dispatchers.Default) {
            val directory = directory()
            val now = config.now()
            // The guide filter uses bulk schedules only. Never probe each channel, video or stream.
            if (filter.guideOnly && now >= directory.guideIndexUntil) guideLock.withLock {
                if (now >= directory.guideIndexUntil) {
                    val sources = activePlugins().filter { it is ChannelGuideIndex }
                    val ids = each(sources) { (it as ChannelGuideIndex).guideIds(now, now + 12 * WatchHttp.HOUR) }
                    val ttl = if (ids.any { it.second == null }) MISSING_SOURCE_MS else 10 * 60_000L
                    directory.indexGuides(ids.associate { it.first.id to it.second.orEmpty() }, now + ttl)
                }
            }
            val state = store.state.value
            directory.browse(filter, state.favourites, config.place(), liveHealth.results(state.activeProfile, now), now, counts)
        }

    override suspend fun channels(filter: ChannelFilter): List<Channel> = browse(filter, counts = false).first

    override fun missingLiveSources(): Set<String> = missingLiveIds

    override suspend fun refreshChannels(filter: ChannelFilter): List<Channel> {
        // A plugin keeps its successful feeds. Rebuild just the aggregate, including any timed-out sources.
        channelCache = null
        return channels(filter)
    }

    override suspend fun channel(key: WatchKey): Channel? = directory()[key]

    override suspend fun channelFacets(): ChannelFacets = channelFacets(ChannelFilter())

    override suspend fun channelFacets(filter: ChannelFilter): ChannelFacets = browse(filter, counts = true).second

    private fun recentLiveKey(profile: String, webcams: Boolean) = "watch.live.recent.$profile.$webcams"

    override fun livePlayback(channel: Channel, stream: Stream, working: Boolean) {
        val profile = store.state.value.activeProfile
        val key = directoryCache?.get(channel.key)?.key ?: channel.key
        liveHealth.record(profile, key, stream, working, config.now())
        // A channel joins Recents only after the decoder starts, never on selection or failed resolution.
        if (!working || key.value.contains("://") || key.value.any { it.isISOControl() }) return
        val setting = recentLiveKey(profile, channel.pluginId == BuiltInPlugins.WEBCAMS)
        scope.launch {
            update { state ->
                val previous = state.settings[setting]?.lines().orEmpty()
                if (state.activeProfile != profile || previous.firstOrNull() == key.value) state else {
                    val recent = (listOf(key.value) + previous).distinct().take(24).joinToString("\n")
                    state.copy(settings = state.settings + (setting to recent))
                }
            }
        }
    }

    override suspend fun recentChannels(webcams: Boolean): List<Channel> {
        val state = store.state.value
        val ids = state.settings[recentLiveKey(state.activeProfile, webcams)]?.lines() ?: return emptyList()
        val directory = directory()
        val health = liveHealth.results(state.activeProfile, config.now())
        return ids.mapNotNull { directory[WatchKey(it)] }.distinctBy { it.key }
            .filter { (it.pluginId == BuiltInPlugins.WEBCAMS) == webcams }
            .map { it.copy(working = health[it.key] ?: it.working) }
    }

    override suspend fun guide(channels: List<Channel>, fromMs: Long, toMs: Long): GuideWindow {
        if (channels.isEmpty()) return GuideWindow(fromMs, toMs, emptyList())
        return guideFrom(directory(), channels, fromMs, toMs)
    }

    private suspend fun guideFrom(directory: ChannelDirectory, channels: List<Channel>, fromMs: Long, toMs: Long): GuideWindow {
        val owners = channels.flatMap(directory::owners).groupBy { it.pluginId }
        val plugins = activePlugins().filter { it.id in owners && Capability.EPG in it.capabilities }
        val programmes = each(plugins) { p ->
            val listings = owners.getValue(p.id)
            val minShift = listings.minOf { it.epgShiftMinutes } * 60_000L
            val maxShift = listings.maxOf { it.epgShiftMinutes } * 60_000L
            p.guide(listings, fromMs - maxShift, toMs - minShift)
        }
        val byEpg = HashMap<Pair<String, String>, MutableList<EpgProgramme>>()
        for ((p, list) in programmes) for (prog in list.orEmpty()) byEpg.getOrPut(p.id to prog.epgId) { mutableListOf() } += prog
        return GuideWindow(fromMs, toMs, channels.map { c ->
            // Prefer an actual programme schedule over an approximate YouTube live interval.
            val timeline = mutableListOf<EpgProgramme>()
            for (own in directory.owners(c).sortedBy { it.pluginId in LIVE_ON_YOUTUBE }) {
                val shift = own.epgShiftMinutes * 60_000L
                for (id in listOfNotNull(own.epgId, own.tvgId).distinct()) {
                    for (entry in byEpg[own.pluginId to id].orEmpty()) {
                        val start = entry.startMs + shift
                        val stop = entry.stopMs + shift
                        if (stop <= fromMs || start >= toMs || stop <= start) continue
                        if (timeline.none { it.startMs < stop && it.stopMs > start })
                            timeline += if (shift == 0L) entry else entry.copy(startMs = start, stopMs = stop)
                    }
                }
            }
            timeline.sortBy { it.startMs }
            timeline.lastOrNull()?.let { directory.noteGuide(c, it.stopMs) }
            GuideRow(c, timeline)
        })
    }

    private val cacheLimitState = MutableStateFlow(store.state.value.settings[CACHE_LIMIT]?.toIntOrNull()?.coerceIn(50, 4000) ?: 250)
    override val cacheLimitMb: StateFlow<Int> = cacheLimitState.asStateFlow()
    override suspend fun cacheBytes(): Long = kotlinx.coroutines.withContext(Dispatchers.IO) { WatchCacheFiles.size(config.cacheDir) }
    override suspend fun setCacheLimitMb(megabytes: Int) {
        val limit = megabytes.coerceIn(50, 4000)
        update { it.copy(settings = it.settings + (CACHE_LIMIT to limit.toString())) }
        cacheLimitState.value = limit
        kotlinx.coroutines.withContext(Dispatchers.IO) { WatchCacheFiles.trim(config.cacheDir, limit * 1_000_000L) }
    }
    override suspend fun clearCache() = kotlinx.coroutines.withContext(Dispatchers.IO) {
        forgetTitles()
        http.clearMemory()
        WatchCacheFiles.trim(config.cacheDir, 0)
    }

    override suspend fun importSubtitleFont(name: String, bytes: ByteArray): String = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val ext = SubtitleFonts.extensionOf(bytes) ?: error("That file is not a TrueType or OpenType font.")
        require(bytes.size <= 20 shl 20) { "That font is larger than 20 MB." }
        val folder = File(config.dataDir, "fonts").apply { mkdirs() }
        val file = File(folder, MessageDigest.getInstance("SHA-256").digest(bytes).take(8).joinToString("") { "%02x".format(it) } + ".$ext")
        if (!file.isFile) file.writeBytes(bytes)
        file.absolutePath
    }

    override suspend fun catchup(channel: Channel, programme: EpgProgramme): Pair<PlayTarget, Stream>? {
        val owner = (listOf(channel) + channel.also).firstOrNull { it.catchup != null } ?: return null
        val archive = owner.catchup ?: return null
        val now = config.now()
        if (programme.startMs >= now || programme.startMs < now - archive.days.coerceIn(1, 30) * 86_400_000L) return null
        val live = sourcesNow(PlayTarget.Live(owner)).streams.firstOrNull { it.isPlayable && it.source.pluginId == owner.pluginId } ?: return null
        val stop = minOf(programme.stopMs, now)
        val url = com.cosmotune.watch.plugins.iptv.CatchupUrls.build(live.url, archive, programme.startMs, stop, now) ?: return null
        val id = "${owner.key.id}:${programme.startMs / 1000}"
        val target = PlayTarget.Item(WatchKey.item(CATCHUP, id), CATCHUP, id, programme.title.substringAfter(": ").take(200))
        return target to live.copy(url = url, isLive = false, label = "Catch-up", description = owner.name, durationMs = stop - programme.startMs)
    }

    override suspend fun nowNext(channel: Channel): LiveNowItem {
        val t = config.now()
        val list = guide(listOf(channel), t - 6 * WatchHttp.HOUR, t + 12 * WatchHttp.HOUR).rows.first().programmes
        val i = list.indexOfFirst { it.isOnAt(t) }
        return LiveNowItem(channel, list.getOrNull(i), if (i >= 0) list.getOrNull(i + 1) else list.firstOrNull { it.startMs > t })
    }

    override suspend fun setFavouriteChannel(key: WatchKey, favourite: Boolean) {
        val merged = directoryCache?.get(key)
        val aliases = merged?.also.orEmpty().map { it.key.value } + (merged?.key ?: key).value
        update { s -> s.copy(favourites = if (favourite) s.favourites + key.value else s.favourites - aliases.toSet()) }
    }

    // ── Search ───────────────────────────────────────────────────────────

    override suspend fun search(query: String): SearchResults = coroutineScope {
        val q = query.trim()
        if (q.length < 2) return@coroutineScope SearchResults(query, emptyList(), emptyList(), emptyList())
        val meta = async { runCatching { withTimeoutOrNull(config.timeoutMs) { metadata.search(q) } }.getOrNull().orEmpty() }
        val fromPlugins = async { each(activePlugins().filter { Capability.SEARCH in it.capabilities || Capability.CATALOG in it.capabilities }) { it.search(q, null) }.flatMap { it.second.orEmpty() } }
        val channels = async { runCatching { channels(ChannelFilter(query = q)) }.getOrDefault(emptyList()) }
        val all = (meta.await() + fromPlugins.await()).distinctBy { it.key }
        SearchResults(query, all.filter { it.type == TitleType.FILM }, all.filter { it.type == TitleType.SERIES }, channels.await())
    }

    /** The channels of [query], from the list in memory: the search page shows them before the online sources answer. */
    override suspend fun findChannels(query: WatchQuery): List<Channel> {
        val q = query.trimmed
        val wantChannels = query.kind == WatchKind.LIVE || (!query.browsing && query.kind == WatchKind.ALL)
        if (!wantChannels || (!query.browsing && q.length < 2)) return emptyList()
        val filter = ChannelFilter(query = q.ifEmpty { null }, language = query.language?.code)
        val tv = if (query.sources == setOf(BuiltInPlugins.WEBCAMS)) emptyList() else channels(filter)
        val cameras = if (BuiltInPlugins.WEBCAMS in query.sources) channels(filter.copy(webcams = true)) else emptyList()
        return WatchSearchRules.channelsFor(query, tv + cameras)
    }

    override fun searchSources(): List<SearchSource> =
        listOf(SearchSource(WatchQuery.META_SOURCE, if (metadata.source == MetadataSource.TMDB) "TMDB" else "Cinemeta")) +
            activePlugins().filter { p -> p.kind != PluginKind.YOUTUBE_FREE && (Capability.CATALOG in p.capabilities || Capability.SEARCH in p.capabilities || Capability.LIVE in p.capabilities) }
                .map { SearchSource(it.id, it.displayName) }

    override suspend fun find(query: WatchQuery, currentYear: Int): WatchFound = findAsAnswered(query, currentYear).last()

    private suspend fun searchPlan(id: String, query: WatchQuery, year: Int): SearchPlan {
        val plugin = if (id == WatchQuery.META_SOURCE) null else {
            activePlugins().firstOrNull { it.id == id } ?: return SearchPlan(QueryAbility.SILENT, emptyList())
        }
        val ability = plugin?.queryAbility(query, year) ?: metadata.queryAbility(query, year)
        if (!ability.answers || query.filters.any { ability.support(it) == FilterSupport.NONE }) return SearchPlan(ability, emptyList())
        val feeds = when (val source = plugin ?: metadata) {
            is TmdbMetadata -> source.searchFeeds(query, year)
            is CinemetaMetadata -> source.searchFeeds(query, year)
            is StremioPlugin -> source.searchFeeds(query, year)
            else -> listOf(SearchFeed("titles", "") { SearchPage(plugin?.find(query, year) ?: metadata.find(query, year)) })
        }
        return SearchPlan(ability, feeds)
    }

    private suspend fun searchPages(
        source: SearchSource, query: WatchQuery, year: Int, permits: kotlinx.coroutines.sync.Semaphore,
        retry: SearchCatalogue? = null, onPlan: suspend (QueryAbility) -> Unit = {},
        onPage: suspend (SearchCatalogue) -> Unit,
    ) {
        val failed = retry ?: SearchCatalogue(source.id, "", source.name, next = 0)
        fun reportError(error: Throwable) {
            if (source.id != WatchQuery.META_SOURCE) report(source.id, error)
        }
        val plan = try {
            withTimeoutOrNull(config.timeoutMs) { searchPlan(source.id, query, year) }
                ?: return onPage(failed.copy(problem = "Timed out"))
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (e: Exception) {
            reportError(e)
            return onPage(failed.copy(problem = "Couldn’t connect"))
        }
        onPlan(plan.ability)
        val feeds = plan.feeds.filter { retry == null || retry.id.isEmpty() || it.id == retry.id }
        if (retry != null && feeds.isEmpty()) return onPage(retry.copy(next = null, problem = null))
        coroutineScope {
            for (feed in feeds) launch {
                val previous = retry?.takeIf { it.id == feed.id } ?: SearchCatalogue(source.id, feed.id,
                    listOf(source.name, feed.name).filter { it.isNotBlank() }.joinToString(" · "), next = feed.first)
                val page = permits.withPermit {
                    loadSearchPage(previous, feed, query, year, plan.ability, config.timeoutMs, ::reportError)
                }
                if (page.problem == null) answered(source.id)
                onPage(page)
            }
        }
    }

    /** A slow manifest only delays its own source. The final emission includes legitimate empty replies. */
    override fun findAsAnswered(query: WatchQuery, currentYear: Int): Flow<WatchFound> = channelFlow {
        val revision = sessionRevision.value
        var current = WatchFound(query, emptyList(), revision = revision)
        if (!query.browsing && query.trimmed.length < 2) { send(current); return@channelFlow }
        val lock = Mutex()
        val abilities = mutableMapOf<String, QueryAbility>()
        val eligible = searchSources().filter { query.kind != WatchKind.LIVE && query.asks(it.id) }
        val pages = eligible.associate { it.id to mutableListOf<SearchCatalogue>() }
        val permits = kotlinx.coroutines.sync.Semaphore(6)
        suspend fun publish() {
            if (sessionRevision.value == revision) {
                rememberCards(current.titles)
                send(current)
            }
        }
        coroutineScope {
            if (query.kind == WatchKind.LIVE || query.kind == WatchKind.ALL && !query.browsing) launch {
                val found = try { findChannels(query) }
                catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                catch (_: Exception) { null }
                lock.withLock {
                    current = current.copy(channels = found.orEmpty())
                    if (found == null || query.kind == WatchKind.LIVE && found.isEmpty() && missingLiveSources().any(query::asks)) {
                        current = current.copy(failed = current.failed + 1)
                    }
                    if (!found.isNullOrEmpty()) publish()
                }
            }
            for (source in eligible) launch {
                searchPages(source, query, currentYear, permits, onPlan = { ability ->
                    lock.withLock {
                        abilities[source.id] = ability
                        current = current.copy(leftOut = WatchSearchRules.plan(query, abilities).second)
                    }
                }) { page ->
                    lock.withLock {
                        pages.getValue(source.id).add(page)
                        current = current.withCatalogues(pages.values.flatten())
                        if (!current.isEmpty) publish()
                    }
                }
            }
        }
        if (sessionRevision.value == revision) publish() else send(WatchFound(query, emptyList(), failed = 1))
    }

    override suspend fun moreSearch(previous: WatchFound, catalogue: SearchCatalogue, currentYear: Int): WatchFound {
        require(previous.revision == sessionRevision.value && catalogue in previous.catalogues && previous.query.asks(catalogue.source))
        if (catalogue.next == null) return previous
        val source = searchSources().firstOrNull { it.id == catalogue.source } ?: return previous
        val loaded = mutableListOf<SearchCatalogue>()
        val lock = Mutex()
        searchPages(source, previous.query, currentYear, kotlinx.coroutines.sync.Semaphore(4), catalogue) {
            lock.withLock { loaded.add(it) }
        }
        check(previous.revision == sessionRevision.value)
        val answer = previous.withCatalogues(previous.catalogues.flatMap { if (it == catalogue) loaded else listOf(it) })
        rememberCards(answer.titles)
        return answer
    }
    private fun recentKey(state: WatchState) = "watch.search.recent.${state.activeProfile}"
    private fun recentOf(state: WatchState) = state.settings[recentKey(state)]?.lines()?.filter { it.isNotBlank() }.orEmpty()
    private val recentState = MutableStateFlow(recentOf(store.state.value))
    /** A device setting per viewer (never synced): what was searched is not sent anywhere. */
    override val recentSearches: StateFlow<List<String>> = recentState.asStateFlow()
    override suspend fun setRecentSearches(searches: List<String>) {
        val list = searches.map { it.replace('\n', ' ').trim().take(100) }.filter { it.isNotEmpty() }.distinct().take(8)
        update { s -> if (list.isEmpty()) s.copy(settings = s.settings - recentKey(s)) else s.copy(settings = s.settings + (recentKey(s) to list.joinToString("\n"))) }
    }

    // ── My list and progress ─────────────────────────────────────────────

    @Volatile private var library = store.state.value.let { WatchLibrary(it.myList, it.progress) }
    private val myListState = MutableStateFlow(library.list)
    private val progressVersion = MutableStateFlow(0L)
    override val progressRevision: StateFlow<Long> = progressVersion.asStateFlow()
    override fun today(): String = java.time.Instant.ofEpochMilli(config.now()).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
    override fun nowMs(): Long = config.now()
    private val playlistsState = MutableStateFlow(store.state.value.allProfiles()[store.state.value.activeProfile]?.playlists.orEmpty())
    override val playlists: StateFlow<List<com.cosmotune.watch.model.WatchPlaylist>> = playlistsState.asStateFlow()
    private suspend fun editPlaylists(change: (List<com.cosmotune.watch.model.WatchPlaylist>) -> List<com.cosmotune.watch.model.WatchPlaylist>) {
        update { state ->
            val all = state.allProfiles()
            val profile = all.getValue(state.activeProfile)
            state.copy(profiles = all + (profile.id to profile.copy(playlists = change(profile.playlists))))
        }
    }
    override suspend fun createPlaylist(name: String): String? {
        val label = name.trim().take(100).takeIf { it.isNotBlank() } ?: return null
        val id = java.util.UUID.randomUUID().toString()
        editPlaylists { it + com.cosmotune.watch.model.WatchPlaylist(id, label, updatedAtMs = config.now()) }
        return id
    }
    override suspend fun renamePlaylist(id: String, name: String) {
        val label = name.trim().take(100).takeIf { it.isNotBlank() } ?: return
        editPlaylists { list -> list.map { if (it.id == id) it.copy(name = label, updatedAtMs = config.now()) else it } }
    }
    override suspend fun deletePlaylist(id: String) { editPlaylists { list -> list.filterNot { it.id == id } } }
    private fun noteKey(key: WatchKey) = "note.${store.state.value.activeProfile}.${key.value}"
    override suspend fun note(key: WatchKey): String? = store.state.value.settings[noteKey(key)]
    override suspend fun setNote(key: WatchKey, text: String) {
        val kept = text.trim().take(2_000)
        val at = noteKey(key)
        update { s -> s.copy(settings = if (kept.isEmpty()) s.settings - at else s.settings + (at to kept)) }
    }
    override suspend fun movePlaylistItem(id: String, from: Int, to: Int) {
        editPlaylists { list -> list.map { if (it.id == id) it.copy(items = com.cosmotune.watch.model.WatchPlaylist.moved(it.items, from, to), updatedAtMs = config.now()) else it } }
    }
    override suspend fun movePlaylist(id: String, to: Int) {
        editPlaylists { list -> com.cosmotune.watch.model.WatchPlaylist.moved(list, list.indexOfFirst { it.id == id }, to) }
    }
    override suspend fun setPlaylistPoster(id: String, url: String?): Boolean {
        val poster = url?.let { com.cosmotune.watch.model.WatchPlaylist.posterOf(it) ?: return false }
        editPlaylists { list -> list.map { if (it.id == id) it.copy(posterUrl = poster, updatedAtMs = config.now()) else it } }
        return true
    }
    override suspend fun setPlaylistItem(id: String, title: TitleSummary, included: Boolean) {
        editPlaylists { list -> list.map { playlist ->
            if (playlist.id != id) playlist else playlist.copy(items = (playlist.items.filterNot { it.sameTitleAs(title) } + if (included) listOf(title) else emptyList()), updatedAtMs = config.now())
        } }
    }
    private val configuredServicesState = MutableStateFlow(store.state.value.settings.keys.filter { it.startsWith("watch.key.") }.map { it.removePrefix("watch.key.") }.toSet())
    override val configuredServices: StateFlow<Set<String>> = configuredServicesState.asStateFlow()
    override suspend fun setServiceKey(service: String, key: String) {
        require(service in setOf("omdb", "mdblist", "subdl", "realdebrid", "alldebrid", "torbox"))
        require(key.length <= 200 && key.all { it.isLetterOrDigit() || it in "_-" })
        update { state -> state.copy(settings = if (key.isBlank()) state.settings - "watch.key.$service" else state.settings + ("watch.key.$service" to key)) }
        forgetTitles()
    }
    override val animeTracking: com.cosmotune.watch.tracking.AnimeTrackingService by lazy {
        com.cosmotune.watch.tracking.AnimeTrackingService(config.client, store, scope, config.now)
    }
    private val animePushed = ConcurrentHashMap.newKeySet<String>()

    /** A finished anime episode moves the viewer's AniList and MyAnimeList on (once per episode and run). */
    private fun pushAnime(progress: WatchProgress) {
        if (!progress.completed || progress.key.kind != WatchKey.Kind.EPISODE) return
        val series = progress.key.seriesKey ?: return
        val season = progress.key.season ?: return
        val episode = progress.key.episode ?: return
        if (store.state.value.settings.keys.none { it.startsWith("anime.${store.state.value.activeProfile}.") }) return
        if (!animePushed.add("${store.state.value.activeProfile}:${progress.key.value}")) return
        scope.launch {
            val anime = runCatching { animeSeason(series, season) }.getOrNull() ?: return@launch
            runCatching { animeTracking.push(anime.malId, episode + anime.offset) }
        }
    }
    override val tracking: WatchTracking by lazy { com.cosmotune.watch.tracking.WatchTrackingService(config.client, store, scope, config.now) }
    override suspend fun setAnimeMapping(series: WatchKey, season: Int, malId: Int?) {
        require(series.kind == WatchKey.Kind.SERIES && season in 1..100 && (malId == null || malId in 1..1_000_000))
        val key = "watch.mal.${series.value}.$season"
        update { it.copy(settings = if (malId == null) it.settings - key else it.settings + (key to malId.toString())) }
        animeSeasons.remove("${series.value}:$season")
    }
    override suspend fun skipIntervals(target: PlayTarget, durationMs: Long): List<com.cosmotune.watch.model.WatchSkip> {
        if (!preferences.value.animeSkips || durationMs <= 0) return emptyList()
        val anime = (target as? PlayTarget.EpisodeOf)?.let { episode ->
            val series = episode.key.seriesKey ?: return@let emptyList()
            val season = runCatching { animeSeason(series, episode.season) }.getOrNull()
                ?: episode.seriesIds.mal?.takeIf { episode.season == 1 }?.let { com.cosmotune.watch.meta.AnimeSeason(it) } ?: return@let emptyList()
            runCatching { com.cosmotune.watch.meta.AniSkip.fetch(http, season.malId, episode.episode + season.offset, durationMs) }.getOrDefault(emptyList())
        }.orEmpty()
        val database = when (target) {
            is PlayTarget.EpisodeOf -> com.cosmotune.watch.meta.IntroSkips.fetch(http, target.seriesIds.tmdb, target.seriesIds.imdb, target.season, target.episode, durationMs)
            is PlayTarget.Film -> com.cosmotune.watch.meta.IntroSkips.fetch(http, target.ids.tmdb, target.ids.imdb, null, null, durationMs)
            else -> emptyList()
        }
        return com.cosmotune.watch.meta.IntroSkips.merge(anime, database)
    }
    override suspend fun playbackStopped(stream: Stream, positionMs: Long) {
        if (stream.serverItemId == null) return
        activePlugins().firstOrNull { it.id == stream.source.pluginId }?.let { p -> runCatching { p.playbackStopped(stream, positionMs) } }
    }
    override suspend fun playbackExtras(target: PlayTarget, stream: Stream?, durationMs: Long): com.cosmotune.watch.model.PlaybackExtras {
        val server = stream?.takeIf { it.serverItemId != null }?.let { s ->
            activePlugins().firstOrNull { it.id == s.source.pluginId }?.let { p -> runCatching { p.playbackExtras(s, durationMs) }.getOrNull() }
        } ?: com.cosmotune.watch.model.PlaybackExtras()
        val skips = if (!preferences.value.animeSkips) emptyList() else com.cosmotune.watch.meta.IntroSkips.merge(server.skips, skipIntervals(target, durationMs))
        return com.cosmotune.watch.model.PlaybackExtras(skips, server.chapters, server.previews)
    }
    private val profilesState = MutableStateFlow(store.state.value.allProfiles().values.toList())
    override val profiles: StateFlow<List<com.cosmotune.watch.model.WatchProfile>> = profilesState.asStateFlow()
    private val activeProfileState = MutableStateFlow(store.state.value.activeProfile)
    override val activeProfile: StateFlow<String> = activeProfileState.asStateFlow()
    private var unlockedProfileId: String? = null
    private val unlockedState = MutableStateFlow(store.state.value.settings["profile.pin.${store.state.value.activeProfile}"] == null)
    override val profileUnlocked: StateFlow<Boolean> = unlockedState.asStateFlow()
    override suspend fun addProfile(name: String): String? {
        val label = name.trim().take(40).takeIf { it.isNotBlank() } ?: return null
        val id = java.util.UUID.randomUUID().toString()
        var added = false
        update { state ->
            if (state.profiles.size >= 8) state else {
                added = true
                state.copy(profiles = state.allProfiles() + (id to com.cosmotune.watch.model.WatchProfile(id, label)))
            }
        }
        return id.takeIf { added }
    }
    override suspend fun selectProfile(id: String, pin: String?): Boolean {
        val state = store.state.value
        if (id == state.activeProfile && unlockedState.value) return true
        if (id !in state.profiles || !kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                com.cosmotune.watch.store.ProfilePins.verify(pin, state.settings["profile.pin.$id"])
            }) return false
        unlockedProfileId = id
        update { it.selectProfile(id) }
        // A server this profile signs in to as itself lists its own channels.
        channelCache = null
        return true
    }
    override suspend fun setProfilePin(pin: String?) {
        val id = store.state.value.activeProfile
        require(unlockedState.value) { "Unlock this profile first" }
        unlockedProfileId = id
        val encoded = pin?.let { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { com.cosmotune.watch.store.ProfilePins.encode(it) } }
        update { it.copy(settings = if (encoded == null) it.settings - "profile.pin.$id" else it.settings + ("profile.pin.$id" to encoded)) }
    }
    override suspend fun removeProfile(id: String) {
        if (id == "default") return
        update { state ->
            val selected = if (state.activeProfile == id) state.selectProfile("default") else state
            require(state.activeProfile != id || state.settings["profile.pin.default"] == null) { "Switch to Everyone before removing this profile" }
            selected.copy(profiles = selected.allProfiles() - id, settings = selected.settings - "profile.pin.$id")
        }
    }
    /** A device setting, not synced: each phone or computer offers the guide until it is put away there. */
    private val guideDismissedState = MutableStateFlow(store.state.value.settings[GUIDE_DISMISSED] == "1")
    override val setupGuideDismissed: StateFlow<Boolean> = guideDismissedState.asStateFlow()
    override suspend fun dismissSetupGuide() { update { it.copy(settings = it.settings + (GUIDE_DISMISSED to "1")) } }
    private val preferencesState = MutableStateFlow(preferencesOf(store.state.value))
    override val preferences: StateFlow<WatchPreferences> = preferencesState.asStateFlow()
    override suspend fun setPreferences(preferences: WatchPreferences) {
        update { state ->
            val all = state.allProfiles()
            val profile = all.getValue(state.activeProfile)
            state.copy(profiles = all + (profile.id to profile.copy(preferences = preferences)))
        }
    }
    override suspend fun setSourcePreferences(sources: WatchSourcePreferences, revision: Long) {
        val viewer = activeProfile.value
        update { state ->
            checkSession(revision)
            check(viewer == state.activeProfile)
            val profiles = state.allProfiles()
            val profile = profiles.getValue(viewer)
            val changed = preferencesOf(state).copy(sources = sources)
            state.copy(profiles = profiles + (viewer to profile.copy(preferences = changed)))
        }
    }
    override suspend fun setShelfLayout(filter: HomeFilter, layout: ShelfLayout, revision: Long) {
        val viewer = activeProfile.value
        update { state ->
            checkSession(revision)
            check(viewer == state.activeProfile)
            val profiles = state.allProfiles()
            val profile = profiles.getValue(viewer)
            val preferences = preferencesOf(state)
            val changed = preferences.copy(shelves = preferences.shelves + (filter to layout))
            state.copy(profiles = profiles + (viewer to profile.copy(preferences = changed)))
        }
    }
    private fun preferencesOf(state: WatchState) = state.allProfiles()[state.activeProfile]?.preferences ?: if (state.activeProfile != "default") WatchPreferences() else WatchPreferences(
        density = WatchDensity.entries.firstOrNull { it.name == state.settings["watch.density"] } ?: WatchDensity.BALANCED,
        animeSkips = state.settings["watch.aniskip"]?.toBooleanStrictOrNull() ?: true,
    )
    override val myList: StateFlow<List<MyListEntry>> = myListState.asStateFlow()
    private val favouritesState = MutableStateFlow(store.state.value.favourites.map(::WatchKey).toSet())
    override val favouriteChannels: StateFlow<Set<WatchKey>> = favouritesState.asStateFlow()
    private val continueState = MutableStateFlow(continueOf(store.state.value))
    override val continueWatching: StateFlow<List<ContinueItem>> = continueState.asStateFlow()

    /** Brings the derived flows up to date with the store at once (and again when a sync changes the store underneath). */
    @Synchronized private fun refresh(state: WatchState = store.state.value) {
        // The store collector and direct edits can race. Never restore a superseded snapshot.
        if (state !== store.state.value) return
        val scopeKey = Triple(state.activeProfile, state.sources, state.builtIn)
        val nextPreferences = preferencesOf(state)
        val changed = scopeKey != titleSources || nextPreferences.homeLanguages != preferencesState.value.homeLanguages
        if (changed) {
            pageScope = cacheScope(state)
            channelCache = null
            directoryCache = null
            synchronized(titles) {
                if (scopeKey != titleSources) {
                    titleSources = scopeKey
                    forgetTitles()
                }
                sessionChanges.value++
            }
        }
        configuredServicesState.value = state.settings.keys.filter { it.startsWith("watch.key.") }.map { it.removePrefix("watch.key.") }.toSet()
        profilesState.value = state.allProfiles().values.map { it.copy(progress = emptyMap(), myList = emptyList(), locked = state.settings["profile.pin.${it.id}"] != null) }
        activeProfileState.value = state.activeProfile
        playlistsState.value = state.allProfiles()[state.activeProfile]?.playlists.orEmpty()
        unlockedState.value = state.settings["profile.pin.${state.activeProfile}"] == null || unlockedProfileId == state.activeProfile
        preferencesState.value = nextPreferences
        recentState.value = recentOf(state)
        guideDismissedState.value = state.settings[GUIDE_DISMISSED] == "1"
        torrentSettingsState.value = torrentSettingsOf(state)
        pluginsState.value = infos(state, status.value)
        scriptRepositoryState.value = state.scriptRepositories
        if (library.stored !== state.progress || library.entries !== state.myList) {
            val changed = library.stored != state.progress
            library = WatchLibrary(state.myList, state.progress)
            if (changed) progressVersion.value++
        }
        myListState.value = library.list
        favouritesState.value = directoryCache?.favouriteKeys(state.favourites) ?: state.favourites.map(::WatchKey).toSet()
        continueState.value = continueOf(state)
    }

    init {
        // The client ids saved in Watch settings also serve Manga's AniList and MyAnimeList sign-in (one registered app).
        com.cosmotune.watch.tracking.ListSignIn.useSavedClientIds { store }
        scope.launch { combine(store.state, status) { state, _ -> state }.collect { refresh(it) } }
        // Devices upgraded from a URL-only install and cloud restores learn each add-on independently.
        scope.launch {
            var previous = emptySet<String>()
            store.state.map { state ->
                state.sources.filter { it.enabled && it.spec is UserSourceSpec.StremioAddon && it.manifest == null }.map { it.id }.toSet()
            }.distinctUntilChanged().collect { missing ->
                (missing - previous).forEach { id -> launch { retryPlugin(id) } }
                previous = missing
            }
        }
        // The cache is brought under its limit once a run, oldest files first.
        scope.launch { runCatching { WatchCacheFiles.trim(config.cacheDir, cacheLimitState.value * 1_000_000L) } }
    }

    private suspend fun update(change: (WatchState) -> WatchState) { refresh(store.update(change)) }

    private fun continueOf(state: WatchState): List<ContinueItem> {
        // One card per series: its latest episode.
        val latest = library.positions.values.sortedByDescending { it.updatedAtMs }
            .distinctBy { (it.key.seriesKey ?: it.key) to (it.key.season == 0) }
        return WatchContinueCutoff.keep(latest, config.now(), preferencesOf(state).continueDays).filter {
            !it.completed && it.positionMs >= minOf(30_000L, (it.durationMs / 10).coerceAtLeast(5_000L)) && it.summary != null
        }.take(30).map { p ->
            val ep = p.key.seriesKey?.let { s -> Episode(p.key, s, p.key.season ?: 1, p.key.episode ?: 1, p.episodeName ?: "Episode ${p.key.episode}", providerRefs = p.videoRefs) }
            ContinueItem(p, p.summary!!, ep)
        }
    }

    override suspend fun setInMyList(summary: TitleSummary, inList: Boolean) {
        val card = resolvedCard(summary)
        update { s ->
            val rest = s.myList.filterNot { it.summary.sameTitleAs(card) }
            s.copy(myList = if (inList) listOf(MyListEntry(card.key, config.now(), card)) + rest else rest)
        }
    }

    override fun isInMyList(key: WatchKey): Boolean {
        val title = cachedTitle(key)?.summary ?: knownCard(key)
        return if (title == null) super.isInMyList(key) else myList.value.any { it.summary.sameTitleAs(title) }
    }

    private fun aliasesFor(key: WatchKey, card: TitleSummary? = null): Set<WatchKey> {
        val title = key.seriesKey ?: key
        val summary = card ?: cachedTitle(title)?.summary ?: knownCard(title)
        return summary?.aliasKeys()?.mapTo(mutableSetOf(key)) { key.under(it) } ?: setOf(key)
    }

    override suspend fun progress(key: WatchKey): WatchProgress? =
        library.progress(key) ?: aliasesFor(key).firstNotNullOfOrNull(library::progress)

    override suspend fun saveProgress(progress: WatchProgress) {
        // A trailer, or a video another device sent here (the sender keeps its own place), is not kept.
        if (progress.key.kind == WatchKey.Kind.CHANNEL || progress.key.namespace == "trailer" || progress.key.namespace == "received") return
        val key = progress.key
        val parent = key.seriesKey ?: key
        val details = cachedTitle(parent)?.summary ?: knownCard(parent)
        val card = (progress.summary?.linked(details) ?: details ?: library.card(key))?.let(library::linked)
        val saved = if (card == null) progress else progress.copy(key = key.under(card.key), summary = card)
        val aliases = aliasesFor(key, card).map { it.value }
        update { s -> s.copy(progress = (s.progress - aliases) + (saved.key.value to saved)) }
        pushAnime(saved)
    }

    override suspend fun clearProgress(key: WatchKey) {
        val aliases = aliasesFor(key).map { it.value }
        update { s -> s.copy(progress = s.progress - aliases) }
    }
    override suspend fun history(): List<WatchProgress> = library.positions.values.filter { it.summary != null }.sortedByDescending { it.updatedAtMs }

    fun close() { scope.coroutineContext[kotlinx.coroutines.Job]?.cancel() }

    companion object {
        private val SERVER_KINDS = setOf(PluginKind.JELLYFIN, PluginKind.EMBY, PluginKind.PLEX_SERVER, PluginKind.LOCAL_FOLDER)
        /** The built-in plugins that play films for free, asked for the featured card. */
        private val FREE_FILM_PLUGINS = setOf(BuiltInPlugins.PLUTO, BuiltInPlugins.PLEX, BuiltInPlugins.YOUTUBE, BuiltInPlugins.ARCHIVE, BuiltInPlugins.PUBLIC_DOMAIN)
        private const val GUIDE_DISMISSED = "watch.guide.dismissed"
        /** How long a channel list that a live source failed to answer is kept before the sources are asked again. */
        internal const val MISSING_SOURCE_MS = 2 * 60_000L
        /** A device setting: the most Watch's cache may hold, in megabytes. */
        private const val CACHE_LIMIT = "watch.cache.limit"
        /** The source of catch-up items: a channel's past programmes, played from its archive. */
        private const val CATCHUP = "catchup"
        /** A device setting, not synced: the torrent engine's sharing and connection choices. */
        private const val TORRENT_SETTINGS = "watch.torrent.settings"
        private const val FEATURED_PROBE_MS = 6_000L
        /** The plugins whose channels play a YouTube live, so have nothing to play when nothing is live. */
        private val LIVE_ON_YOUTUBE = setOf(BuiltInPlugins.PRASAR_BHARATI, BuiltInPlugins.YOUTUBE_LIVE)
        private const val LIVE_NOW_PAGES = 3
        /** The DD channels whose live videos are events or carry matches: DD National's and DD Sports' lives, DD News' and DD India's specials. */
        private val EVENT_CHANNELS = setOf("DDNational", PrasarBharatiPlugin.DD_SPORTS, "DDNews", "DDIndia")
        fun hash(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.trim().lowercase().toByteArray()).take(5).joinToString("") { "%02x".format(it) }
    }
}
