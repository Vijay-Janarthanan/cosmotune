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
import kotlinx.coroutines.withTimeoutOrNull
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
) : WatchRepository {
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
    private val userPlugins = ConcurrentHashMap<String, Pair<Pair<UserSourceSpec, ServerSession?>, WatchPlugin>>()
    /** What [checkScriptUpdate] downloaded, held so [applyScriptUpdate] installs exactly those bytes. */
    private val offeredScripts = ConcurrentHashMap<String, Pair<String, String>>()
    private val status = MutableStateFlow<Map<String, Pair<String?, Boolean>>>(emptyMap())
    private data class TitleEntry(val title: Title, val fetched: Long)
    private val titles = java.util.Collections.synchronizedMap(object : LinkedHashMap<WatchKey, TitleEntry>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WatchKey, TitleEntry>?) = size > 128
    })
    @Volatile private var titleGeneration = Any()
    private var titleSources = store.state.value.let { Triple(it.activeProfile, it.sources, it.builtIn) }

    private fun forgetTitles() = synchronized(titles) {
        titleGeneration = Any()
        titles.clear()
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
            PluginInfo(s.id, plugin?.kind ?: kindOf(s.spec), s.name ?: s.spec.label.ifBlank { describe(s.spec) }, describe(s.spec), plugin?.badge ?: "ADD",
                builtIn = false, enabled = s.enabled, defaultEnabled = true, capabilities = plugin?.capabilities.orEmpty(),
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
        is UserSourceSpec.NuvioScript -> "Watch script, ${host(spec.scriptUrl)}"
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
    private fun pluginFor(s: StoredSource): WatchPlugin? = (s.spec to sessionOf(s)).let { built ->
        userPlugins[s.id]?.takeIf { it.first == built }?.second ?: runCatching { build(s) }.getOrNull()?.also { userPlugins[s.id] = built to it }
    }

    /** The sign-in a server is used with: the profile in use's own, else the one it was added with. */
    private fun sessionOf(s: StoredSource): ServerSession? = s.profileSessions[store.state.value.activeProfile]?.session ?: s.session

    private fun build(s: StoredSource): WatchPlugin = when (val spec = s.spec) {
        is UserSourceSpec.NuvioScript -> com.cosmotune.watch.plugins.nuvio.NuvioScriptPlugin(s.id, s.name ?: spec.label.ifBlank { "Watch script" },
            { com.cosmotune.watch.plugins.nuvio.NuvioPackages.load(File(config.dataDir, "scripts/${s.id}.js"), spec.scriptUrl, spec.sha256, scriptFetch) }, spec.domains, File(config.dataDir, "script-data/${s.id}"), spec.settings)
        is UserSourceSpec.StremioAddon -> {
            val name = s.name ?: spec.label.ifBlank { "Add-on" }
            StremioPlugin(s.id, name, badgeOf(name), StremioClient(http, spec.manifestUrl),
                setOf(Capability.CATALOG, Capability.SEARCH, Capability.META, Capability.STREAMS, Capability.SUBTITLES, Capability.LIVE, Capability.EPG),
                torrentsEnabled = ::torrentsEnabled)
        }
        is UserSourceSpec.Jellyfin -> JellyfinPlugin(s.id, s.name ?: spec.label.ifBlank { "Jellyfin" }, http, spec.server, requireNotNull(sessionOf(s)))
        is UserSourceSpec.Emby -> JellyfinPlugin(s.id, s.name ?: spec.label.ifBlank { "Emby" }, http, spec.server, requireNotNull(sessionOf(s)), emby = true)
        is UserSourceSpec.Plex -> PlexPlugin(s.id, s.name ?: spec.label.ifBlank { "Plex" }, "PLEX", PluginKind.PLEX_SERVER, http,
            JellyfinPlugin.normalise(spec.server), { spec.token }, store.state.value.deviceId, free = false)
        is UserSourceSpec.M3u -> PlaylistPlugin(s.id, s.name ?: spec.label.ifBlank { "Playlist" }, "M3U", PluginKind.M3U, http, { listOf(spec.url) },
            { listOfNotNull(spec.epgUrl) }, guideCache)
        is UserSourceSpec.Xtream -> XtreamPlugin(s.id, s.name ?: spec.label.ifBlank { "Xtream" }, http, spec.server, spec.user, spec.password, guideCache)
        is UserSourceSpec.LocalFolder -> LocalFolderPlugin(s.id, s.name ?: spec.label.ifBlank { File(spec.path).name }, File(spec.path))
    }

    private fun badgeOf(name: String) = name.filter { it.isLetterOrDigit() }.take(4).uppercase().ifBlank { "ADD" }
    override suspend fun scriptRepository(url: String): List<WatchScriptEntry> = com.cosmotune.watch.plugins.nuvio.NuvioPackages.repository(url)

    override suspend fun checkScriptUpdate(id: String): WatchScriptUpdate? {
        val stored = store.state.value.sources.firstOrNull { it.id == id } ?: return null
        val spec = stored.spec as? UserSourceSpec.NuvioScript ?: return null
        val code = com.cosmotune.watch.plugins.nuvio.NuvioPackages.download(spec.scriptUrl, scriptFetch)
        val sha = com.cosmotune.watch.plugins.nuvio.NuvioPackages.sha256(code)
        if (sha != spec.sha256) offeredScripts[id] = sha to code else offeredScripts.remove(id)
        return WatchScriptUpdate(id, stored.name ?: spec.label.ifBlank { "Watch script" }, spec.scriptUrl, spec.sha256, sha, code.toByteArray().size)
    }

    override suspend fun applyScriptUpdate(id: String, sha256: String): Boolean {
        val (sha, code) = offeredScripts[id]?.takeIf { it.first == sha256 } ?: return false
        val stored = store.state.value.sources.firstOrNull { it.id == id } ?: return false
        val spec = stored.spec as? UserSourceSpec.NuvioScript ?: return false
        com.cosmotune.watch.plugins.nuvio.NuvioPackages.store(File(config.dataDir, "scripts/$id.js"), code)
        update { s -> s.copy(sources = s.sources.map { if (it.id == id) it.copy(spec = spec.copy(sha256 = sha), updatedAtMs = config.now()) else it }) }
        offeredScripts.remove(id)
        userPlugins.remove(id)
        return true
    }

    /**
     * Takes each Watch script author's current copy, by itself: a script only ever reaches the websites it was added with, so a
     * new copy cannot ask for more. The new pin travels to the account's other devices through `watchplugins` sync. Returns how
     * many scripts changed; one that cannot be read is logged and left as it is.
     */
    suspend fun updateScripts(log: (String) -> Unit = {}): Int {
        var changed = 0
        for (source in store.state.value.sources.filter { it.spec is UserSourceSpec.NuvioScript }) {
            try {
                val offer = checkScriptUpdate(source.id) ?: continue
                if (offer.available && applyScriptUpdate(source.id, offer.availableSha256)) {
                    changed++
                    log("watch script update: ${source.id} took its author's new copy")
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { log("watch script update: ${source.id} failed (${error.javaClass.simpleName})") }
        }
        return changed
    }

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
            is UserSourceSpec.NuvioScript -> {
                val uri = com.cosmotune.watch.plugins.nuvio.NuvioPackages.scriptUri(spec.scriptUrl)
                val id = "js-" + hash(uri.toString())
                require(store.state.value.sources.none { it.id == id }) { "This script is already installed" }
                val domains = spec.domains.map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
                require(spec.settings.size <= 100 && spec.settings.toString().length <= 16_384 && spec.settings.values.all { it is kotlinx.serialization.json.JsonPrimitive })
                val permissions = com.cosmotune.providers.ProviderPermissions(network = domains)
                com.cosmotune.providers.ProviderManifest("watch-script", "1.0.0", type = listOf("metadata_provider"), permissions = permissions).validate()
                // The same download, size limit and address rule as an update or a cloud restore.
                val code = com.cosmotune.watch.plugins.nuvio.NuvioPackages.download(uri.toString(), scriptFetch)
                com.cosmotune.watch.plugins.nuvio.NuvioPackages.store(File(config.dataDir, "scripts/$id.js"), code)
                StoredSource(id, spec.copy(scriptUrl = uri.toString(), domains = domains, sha256 = com.cosmotune.watch.plugins.nuvio.NuvioPackages.sha256(code)), addedAtMs = now, name = spec.label.ifBlank { "Watch script" })
            }
            is UserSourceSpec.StremioAddon -> {
                val url = InstallLinks.manifestUrl(spec.manifestUrl) ?: error("This is not an add-on link")
                val manifest = StremioClient(http, url).manifest(ttlMs = 0)
                problemOf(manifest)?.let { error(it) }
                StoredSource("st-" + hash(url), spec.copy(manifestUrl = url), addedAtMs = now, name = spec.label.ifBlank { manifest.name })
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
        update { s -> s.copy(sources = s.sources + stored, removed = s.removed - stored.id) }
        channelCache = null
        AddSourceResult.Added(plugins.value.first { it.id == stored.id })
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
        AddSourceResult.Failed(e.message ?: "That could not be added")
    }

    private fun problemOf(m: com.cosmotune.watch.plugins.stremio.StremioManifest): String? = when {
        m.p2p -> "Peer-to-peer add-ons are not supported"
        m.adult -> "Adult add-ons are not supported"
        m.configurationRequired -> "This add-on must be configured on its own page first; paste the configured link"
        m.resources.none { it.name in setOf("stream", "subtitles", "catalog", "meta") } -> "This add-on offers nothing Watch can use"
        else -> null
    }

    override suspend fun signInForProfile(id: String, user: String, password: String): String? = try {
        val source = store.state.value.sources.firstOrNull { it.id == id } ?: error("This server is no longer added")
        val (server, emby) = when (val spec = source.spec) {
            is UserSourceSpec.Jellyfin -> spec.server to false
            is UserSourceSpec.Emby -> spec.server to true
            else -> error("This source has no sign-in")
        }
        val session = JellyfinPlugin.signIn(http, server, user.trim(), password, emby, store.state.value.deviceId,
            expectedServerId = source.session?.serverId ?: source.profileSessions.values.firstNotNullOfOrNull { it.session.serverId })
        val profile = store.state.value.activeProfile
        source.profileSessions[profile]?.let { old ->
            val others = listOfNotNull(source.session, session) + source.profileSessions.filterKeys { it != profile }.values.map { it.session }
            JellyfinPlugin.sessionsToEnd(listOf(old.session), kept = others).forEach { signOutQuietly(source, it) }
        }
        update { s -> s.copy(sources = s.sources.map { if (it.id == id) it.copy(profileSessions = it.profileSessions + (profile to ProfileSession(user.trim(), session)), updatedAtMs = config.now()) else it }) }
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
        // A Jellyfin or Emby server forgets this app's sign-ins too, so the tokens stop working there.
        store.state.value.sources.firstOrNull { it.id == id }?.let { source ->
            JellyfinPlugin.sessionsToEnd(listOfNotNull(source.session) + source.profileSessions.values.map { it.session }, kept = emptyList())
                .forEach { signOutQuietly(source, it) }
        }
        update { s -> s.copy(sources = s.sources.filterNot { it.id == id }, removed = s.removed + (id to config.now())) }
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

    override suspend fun home(filter: HomeFilter): WatchHome = coroutineScope {
        val type = when (filter) { HomeFilter.FILMS -> TitleType.FILM; HomeFilter.SERIES -> TitleType.SERIES; else -> null }
        val live = async { if (filter == HomeFilter.FILMS || filter == HomeFilter.SERIES) emptyList() else runCatching { liveNow(if (filter == HomeFilter.LIVE) 30 else 12) }.getOrDefault(emptyList()) }
        if (filter == HomeFilter.LIVE) return@coroutineScope WatchHome(null, emptyList(), live.await(), emptyList(), empty = live.await().isEmpty())
        val pluginRows = async { pluginRows(type) }
        val metaRows = async { runCatching { withTimeoutOrNull(config.timeoutMs) { metadata.rows(type, preferences.value.homeLanguages) } }.getOrNull().orEmpty() }
        // While the plugins' rows load, the free plugins are asked whether they can play the most popular films.
        val probed = async { if (type == TitleType.SERIES) emptyMap() else probeFree(popularFilms(metaRows.await())) }
        val free = pluginRows.await()
        val rows = (free + metaRows.await()).distinctBy { it.id }.map { row -> row.copy(items = row.items.distinctBy { it.key }) }
        val cw = continueWatching.value.filter { type == null || it.summary.type == type }
        val featured = (featuredPopular(popularFilms(metaRows.await()), free, probed.await()) ?: bestFree(free, rows, ::playable))
            ?.let { (s, badge) -> Featured(s, listOfNotNull(badge), store.state.value.progress[s.key.value]) }
        val state = store.state.value
        val picks = WatchDiscovery.picks(rows, state.progress.values, state.myList, featured?.summary)
        WatchHome(featured, cw, live.await(), listOfNotNull(picks) + rows, empty = rows.none { it.items.isNotEmpty() } && live.await().isEmpty() && cw.isEmpty())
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

    /**
     * A row for every home catalogue of every switched-on plugin, in plugin order. The first [FIRST_ROWS_PER_PLUGIN] of each are
     * loaded with the home; the others are [HomeRow.deferred], loaded by the page when it is scrolled to them, so an add-on with a
     * dozen catalogues shows all of them without the home waiting for every one.
     */
    private suspend fun pluginRows(type: TitleType?): List<HomeRow> {
        val catalogs = each(activePlugins().filter { Capability.CATALOG in it.capabilities }) { p -> p.catalogs().filter { it.home && (type != null || !it.tabOnly) && (type == null || !it.anyKind && (it.type == null || it.type == type)) } }
        val defs = catalogs.flatMap { (p, list) -> list.orEmpty().mapIndexed { i, c -> Triple(p, c, i < FIRST_ROWS_PER_PLUGIN) } }
        return coroutineScope {
            defs.map { (p, c, first) ->
                async {
                    val id = "plugin:${p.id}:${c.id}"
                    if (!first) return@async HomeRow(id, c.name, emptyList(), p.displayName, p.id, deferred = true)
                    runCatching { withTimeoutOrNull(config.timeoutMs) { p.catalogPage(c, 0) } }.getOrNull()?.filter { type == null || it.type == type }
                        ?.takeIf { it.isNotEmpty() }?.let { HomeRow(id, c.name, it, p.displayName, p.id) }
                }
            }.awaitAll().filterNotNull()
        }
    }

    override suspend fun rowPage(rowId: String, skip: Int): List<TitleSummary> {
        if (rowId.startsWith("plugin:")) {
            val parts = rowId.split(':', limit = 3)
            val plugin = activePlugins().firstOrNull { it.id == parts.getOrNull(1) } ?: return emptyList()
            val catalog = plugin.catalogs().firstOrNull { it.id == parts.getOrNull(2) } ?: return emptyList()
            return plugin.catalogPage(catalog, skip)
        }
        return metadata.rowPage(rowId, skip)
    }

    override suspend fun liveNow(limit: Int): List<LiveNowItem> {
        val ranked = channels()
        val t = config.now()
        // A channel played from a YouTube live (DD, Live on YouTube) is only "live now" while it has something live; the row
        // looks a little further down the ranking (a few pages at most) to stay full.
        val out = mutableListOf<LiveNowItem>()
        for (page in ranked.chunked(limit.coerceAtLeast(1)).take(LIVE_NOW_PAGES)) {
            val window = guide(page, t - 6 * WatchHttp.HOUR, t + 12 * WatchHttp.HOUR)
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

    override suspend fun title(key: WatchKey): Title? {
        val generation = titleGeneration
        cachedTitle(key)?.let { return it }
        val base = when {
            metadata.owns(key) -> runCatching { metadata.title(key) }.getOrNull()
            else -> activePlugins().firstOrNull { it.id == key.namespace }?.let { runCatching { it.title(key) }.getOrNull() }
                ?: builtInPlugins.firstOrNull { it.id == key.namespace }?.let { runCatching { it.title(key) }.getOrNull() }
        } ?: return null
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
            if (generation === titleGeneration) {
                val entry = TitleEntry(enriched, config.now())
                titles[key] = entry
                titles[base.key] = entry
            }
        }
        return enriched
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
        val listed = when {
            metadata.owns(series) -> metadata.episodes(series, season)
            else -> (activePlugins() + builtInPlugins).firstOrNull { it.id == series.namespace }?.episodes(series, season).orEmpty()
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

    override suspend fun nextUp(series: WatchKey): NextUp? {
        val inSeries = store.state.value.progress.values.filter { it.key.seriesKey == series }.sortedByDescending { it.updatedAtMs }
        val last = inSeries.firstOrNull()
        if (last != null && !last.completed) {
            val ep = episodes(series, last.key.season ?: 1).firstOrNull { it.key == last.key }
            if (ep != null) return NextUp(ep, last, resume = true)
        }
        if (last != null) nextEpisode(last.key)?.let { return NextUp(it, store.state.value.progress[it.key.value], resume = false) }
        val title = title(series) ?: return null
        val first = title.seasons.firstOrNull { it.number > 0 }?.number ?: title.seasons.firstOrNull()?.number ?: 1
        return episodes(series, first).firstOrNull()?.let { NextUp(it, null, resume = false) }
    }

    override suspend fun nextEpisode(episode: WatchKey): Episode? {
        val series = episode.seriesKey ?: return null
        val season = episode.season ?: return null
        val number = episode.episode ?: return null
        episodes(series, season).firstOrNull { it.number > number }?.let { return it }
        val seasons = title(series)?.seasons?.map { it.number }?.filter { it > season }?.sorted().orEmpty()
        for (s in seasons) episodes(series, s).firstOrNull()?.let { return it }
        return null
    }

    override fun targetOf(summary: TitleSummary): PlayTarget = when (summary.type) {
        TitleType.FILM -> PlayTarget.Film(summary.key, summary.ids, summary.name, summary.year, summary.runtimeMin)
        TitleType.SERIES -> PlayTarget.EpisodeOf(WatchKey.episode(summary.key.namespace, summary.key.id, 1, 1), summary.ids, summary.name, 1, 1, year = summary.year)
    }

    override fun targetOf(series: Title, episode: Episode): PlayTarget =
        PlayTarget.EpisodeOf(episode.key, series.summary.ids, series.summary.name, episode.season, episode.number, episode.ids, episode.name, series.summary.year)

    /** Fills ids a plugin will need (IMDb for add-ons) from the metadata page. */
    private suspend fun enrich(target: PlayTarget): PlayTarget = when (target) {
        is PlayTarget.Film -> if (target.ids.imdb != null && target.year != null) target else title(target.key)?.summary?.let {
            target.copy(ids = target.ids.merge(it.ids), year = target.year ?: it.year, runtimeMin = target.runtimeMin ?: it.runtimeMin)
        } ?: target
        is PlayTarget.EpisodeOf -> {
            val series = if (target.seriesIds.imdb != null && target.season <= 1) null else target.key.seriesKey?.let { title(it) }
            if (series == null) target else target.copy(seriesIds = target.seriesIds.merge(series.summary.ids), year = target.year ?: series.summary.year,
                absoluteEpisode = target.absoluteEpisode ?: PlayTarget.absoluteOf(series.seasons, target.season, target.episode))
        }
        else -> target
    }

    // ── Sources ──────────────────────────────────────────────────────────

    override fun sources(target: PlayTarget, hint: StreamHint?): Flow<SourcesState> = channelFlow {
        val full = enrich(target)
        val live = (full as? PlayTarget.Live)?.channel
        val owners = live?.let { directoryCache?.owners(it) ?: (listOf(it) + it.also) }.orEmpty().groupBy { it.pluginId }
        val cooling = live?.let {
            liveHealth.failedUrls(store.state.value.activeProfile, directoryCache?.get(it.key)?.key ?: it.key, config.now())
        }.orEmpty()
        val plugins = activePlugins().filter { p ->
            if (live != null) Capability.LIVE in p.capabilities && p.id in owners
            else Capability.STREAMS in p.capabilities || Capability.WHERE_TO_WATCH in p.capabilities
        }
        val lock = Mutex()
        val streams = mutableListOf<Stream>()
        val pending = plugins.map { it.id }.toMutableSet()
        val errors = mutableMapOf<String, String>()
        val timedOut = mutableSetOf<String>()
        val where = mutableListOf<WatchProvider>()
        if (full !is PlayTarget.Live) cachedTitle(full.key.seriesKey ?: full.key)?.whereToWatch?.let(where::addAll)
        val ranker = ranker()
        suspend fun emitNow() {
            val ranked = ranker.rank(streams, hint)
            val ordered = if (cooling.isEmpty()) ranked else ranked.sortedBy { channelUrlHash(it.url) in cooling }
            send(SourcesState(full, ordered, pending.toSet(), errors.toMap(), where.distinctBy { it.name }, timedOut.toSet()))
        }
        lock.withLock { emitNow() }
        coroutineScope {
            for (p in plugins) launch {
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
                        } else if (Capability.WHERE_TO_WATCH in p.capabilities && Capability.STREAMS !in p.capabilities) Pair(emptyList(), p.whereToWatch(full))
                        else Pair(p.streams(full), emptyList<WatchProvider>())
                    }
                }
                lock.withLock {
                    pending -= p.id
                    result.onSuccess { answer ->
                        if (answer == null) timedOut += p.id
                        else { streams += answer.first; where += answer.second }
                    }.onFailure { if (it !is kotlinx.coroutines.CancellationException) errors[p.id] = it.message ?: "Not responding" }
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
        val found = each(activePlugins().filter { Capability.SUBTITLES in it.capabilities }) { it.subtitles(full, stream) }.flatMap { it.second.orEmpty() } + extra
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
        missingLiveIds = lists.mapNotNull { (plugin, rows) -> plugin.id.takeIf { rows == null } }.toSet()
        if (result.isNotEmpty()) { channelCache = config.now() to result; channelSources = liveIds }
        result
    }

    private suspend fun directory(): ChannelDirectory {
        val raw = kotlinx.coroutines.withContext(Dispatchers.IO) { channelsByKey() }
        directoryCache?.takeIf { it.raw === raw }?.let { return it }
        return directoryLock.withLock {
            directoryCache?.takeIf { it.raw === raw }
                ?: kotlinx.coroutines.withContext(Dispatchers.Default) { ChannelDirectory(raw, activePlugins()) }.also {
                    directoryCache = it
                    favouritesState.value = it.favouriteKeys(store.state.value.favourites)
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
        val directory = directory()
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
            activePlugins().filter { p -> p.kind != PluginKind.YOUTUBE_FREE && (Capability.CATALOG in p.capabilities || Capability.LIVE in p.capabilities) }
                .map { SearchSource(it.id, it.displayName) }

    override suspend fun find(query: WatchQuery, currentYear: Int): WatchFound = findAsAnswered(query, currentYear).last()

    /**
     * The search as it fills in: the channels from the list in memory first, then the answer so far each time one source answers
     * (each has up to [WatchConfig.timeoutMs]), so the page never waits for the slowest add-on. The last one is complete.
     */
    override fun findAsAnswered(query: WatchQuery, currentYear: Int): Flow<WatchFound> = channelFlow {
        val q = query.trimmed
        if (!query.browsing && q.length < 2) { send(WatchFound(query, emptyList())); return@channelFlow }
        val lock = Mutex()
        var channels = emptyList<Channel>()
        var leftOut = emptyMap<WatchFilter, Int>()
        // In the planned order, so merging keeps the same source first as before; null until that source answers.
        val lists = LinkedHashMap<String, List<TitleSummary>?>()
        var answered = 0
        var failed = 0
        suspend fun publish() = lock.withLock {
            send(WatchFound(query, WatchSearchRules.sort(WatchSearchRules.merge(lists.values.map { it.orEmpty() }), query.sort, q),
                channels, answered, failed, leftOut))
        }
        val channelsJob = launch {
            val found = runCatching { findChannels(query) }.getOrDefault(emptyList())
            lock.withLock { channels = found }
            if (found.isNotEmpty()) publish()
        }
        val plugins = activePlugins().filter { query.asks(it.id) }
        val metaAbility = async {
            if (!query.asks(WatchQuery.META_SOURCE)) QueryAbility.SILENT
            else runCatching { withTimeoutOrNull(config.timeoutMs) { metadata.queryAbility(query, currentYear) } }.getOrNull() ?: QueryAbility.SILENT
        }
        val abilities = LinkedHashMap<String, QueryAbility>()
        abilities[WatchQuery.META_SOURCE] = metaAbility.await()
        each(plugins) { it.queryAbility(query, currentYear) }.forEach { (p, a) -> abilities[p.id] = a ?: QueryAbility.SILENT }
        val (asked, out) = WatchSearchRules.plan(query, abilities)
        lock.withLock { leftOut = out; asked.forEach { lists[it] = null } }
        asked.map { id ->
            launch {
                val list = runCatching {
                    withTimeoutOrNull(config.timeoutMs) {
                        if (id == WatchQuery.META_SOURCE) metadata.find(query, currentYear) else plugins.first { it.id == id }.find(query, currentYear)
                    }
                }.onFailure { e -> if (e is kotlinx.coroutines.CancellationException) throw e; if (id != WatchQuery.META_SOURCE) report(id, e) }.getOrNull()
                lock.withLock {
                    if (list == null) failed++ else answered++
                    lists[id] = list?.filter { WatchSearchRules.keeps(it, query, abilities.getValue(id), currentYear) }
                }
                publish()
            }
        }.forEach { it.join() }
        channelsJob.join()
        publish()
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

    private val myListState = MutableStateFlow(store.state.value.myList)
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
            if (playlist.id != id) playlist else playlist.copy(items = (playlist.items.filterNot { it.key == title.key } + if (included) listOf(title) else emptyList()), updatedAtMs = config.now())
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
    private fun refresh(state: WatchState = store.state.value) {
        val scopeKey = Triple(state.activeProfile, state.sources, state.builtIn)
        synchronized(titles) {
            if (scopeKey != titleSources) {
                titleSources = scopeKey
                forgetTitles()
            }
        }
        configuredServicesState.value = state.settings.keys.filter { it.startsWith("watch.key.") }.map { it.removePrefix("watch.key.") }.toSet()
        profilesState.value = state.allProfiles().values.map { it.copy(progress = emptyMap(), myList = emptyList(), locked = state.settings["profile.pin.${it.id}"] != null) }
        activeProfileState.value = state.activeProfile
        playlistsState.value = state.allProfiles()[state.activeProfile]?.playlists.orEmpty()
        unlockedState.value = state.settings["profile.pin.${state.activeProfile}"] == null || unlockedProfileId == state.activeProfile
        preferencesState.value = preferencesOf(state)
        recentState.value = recentOf(state)
        guideDismissedState.value = state.settings[GUIDE_DISMISSED] == "1"
        torrentSettingsState.value = torrentSettingsOf(state)
        pluginsState.value = infos(state, status.value)
        myListState.value = state.myList
        favouritesState.value = directoryCache?.favouriteKeys(state.favourites) ?: state.favourites.map(::WatchKey).toSet()
        continueState.value = continueOf(state)
    }

    init {
        // The client ids saved in Watch settings also serve Manga's AniList and MyAnimeList sign-in (one registered app).
        com.cosmotune.watch.tracking.ListSignIn.useSavedClientIds { store }
        scope.launch { combine(store.state, status) { state, _ -> state }.collect { refresh(it) } }
        // The cache is brought under its limit once a run, oldest files first.
        scope.launch { runCatching { WatchCacheFiles.trim(config.cacheDir, cacheLimitState.value * 1_000_000L) } }
    }

    private suspend fun update(change: (WatchState) -> WatchState) { refresh(store.update(change)) }

    private fun continueOf(state: WatchState): List<ContinueItem> {
        // One card per series: its latest episode.
        val latest = state.progress.values.sortedByDescending { it.updatedAtMs }.distinctBy { it.key.seriesKey ?: it.key }
        return WatchContinueCutoff.keep(latest, config.now(), preferencesOf(state).continueDays).filter { !it.completed && it.positionMs > 30_000 && it.summary != null }.take(30).map { p ->
            val ep = p.key.seriesKey?.let { s -> Episode(p.key, s, p.key.season ?: 1, p.key.episode ?: 1, p.episodeName ?: "Episode ${p.key.episode}") }
            ContinueItem(p, p.summary!!, ep)
        }
    }

    override suspend fun setInMyList(summary: TitleSummary, inList: Boolean) {
        update { s ->
            val rest = s.myList.filterNot { it.key == summary.key }
            s.copy(myList = if (inList) listOf(MyListEntry(summary.key, config.now(), summary)) + rest else rest)
        }
    }

    override suspend fun progress(key: WatchKey): WatchProgress? = store.state.value.progress[key.value]

    override suspend fun saveProgress(progress: WatchProgress) {
        // A trailer, or a video another device sent here (the sender keeps its own place), is not kept.
        if (progress.key.kind == WatchKey.Kind.CHANNEL || progress.key.namespace == "trailer" || progress.key.namespace == "received") return
        update { s -> s.copy(progress = s.progress + (progress.key.value to progress)) }
        pushAnime(progress)
    }

    override suspend fun clearProgress(key: WatchKey) { update { s -> s.copy(progress = s.progress - key.value) } }
    override suspend fun history(): List<WatchProgress> = store.state.value.progress.values.filter { it.summary != null }.sortedByDescending { it.updatedAtMs }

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
        /** Catalogues of each plugin loaded with the home; the rest load as the page is scrolled to them. */
        private const val FIRST_ROWS_PER_PLUGIN = 4
        /** The plugins whose channels play a YouTube live, so have nothing to play when nothing is live. */
        private val LIVE_ON_YOUTUBE = setOf(BuiltInPlugins.PRASAR_BHARATI, BuiltInPlugins.YOUTUBE_LIVE)
        private const val LIVE_NOW_PAGES = 3
        /** The DD channels whose live videos are events or carry matches: DD National's and DD Sports' lives, DD News' and DD India's specials. */
        private val EVENT_CHANNELS = setOf("DDNational", PrasarBharatiPlugin.DD_SPORTS, "DDNews", "DDIndia")
        fun hash(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.trim().lowercase().toByteArray()).take(5).joinToString("") { "%02x".format(it) }
    }
}
