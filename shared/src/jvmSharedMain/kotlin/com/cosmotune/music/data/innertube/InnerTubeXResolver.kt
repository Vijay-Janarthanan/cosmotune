package com.cosmotune.music.data.innertube

import com.cosmotune.music.data.YouTubeHttp3.asksYouTubeOverHttp3
import com.cosmotune.music.data.MonotonicClock
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities

import com.metrolist.innertubex.extraction.PlayerConfig
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.models.YouTubeLocale
import com.metrolist.innertubex.models.response.PlayerResponse
import com.cosmotune.music.data.Http
import com.cosmotune.music.data.TrackLog
import com.cosmotune.music.data.innertube.potoken.SessionBoundTokens
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** YouTube stream extraction through InnerTubeX's live-benchmarked client catalog and cipher tiers. */
object InnerTubeXResolver {

    private const val TAG = "Cosmotune"

    /** A stream InnerTubeX found, and the identity its media fetch has to wear. */
    class Extracted(
        val videoId: String,
        val url: String,
        val kbps: Int,
        val mimeType: String,
        val loudnessDb: Double?,
        val clientName: String,
        /** InnerTubeX's catalog id for the exact client variant; what exclusions key on. */
        val profileId: String,
        val headers: Map<String, String>,
        val ipv4: Boolean = false,
    )

    /**
     * Where the remote player config is remembered between runs — the phone's
     * SharedPreferences, a properties file on the desktop.
     */
    interface ConfigStore {
        fun getString(key: String): String?
        fun getLong(key: String): Long?
        fun putString(key: String, value: String)
        fun putLong(key: String, value: Long)
    }

    /** Whether InnerTubeX's DEBUG lines reach the track log — the phone's debug builds. */
    @Volatile
    var debugLogging: Boolean = false

    /** Optional platform readiness signal for speculative work only. A play request never waits here. */
    @Volatile
    var warmupAfter: Job? = null

    private var prefs: ConfigStore? = null
    private var poTokens: TokenProvider? = null
    private var warmup: Job? = null

    /**
     * @param filesDir the app's own folder, cleared of what older versions kept there.
     * @param poTokenProvider the platform's BotGuard minter — the phone's
     *   WebView one. Null where there is none, which leaves the clients that
     *   need a PoToken out of the catalog.
     */
    fun init(filesDir: File, store: ConfigStore, poTokenProvider: TokenProvider?) {
        prefs = store
        poTokens = poTokenProvider
        scope.launch {
            // Which player script YouTube serves, so the first song after a start does not read a watch page to learn it. Nothing
            // about the account is in it, and one that has gone stale is simply read again.
            extractor.setPlayerBootstrapCache({ store.getString(BOOTSTRAP_KEY) }, { store.putString(BOOTSTRAP_KEY, it) })
            warm()
            // Solved scripts an older version of the library kept, megabytes each; nothing reads them now.
            runCatching { File(filesDir, "innertubex_players").deleteRecursively() }
        }
    }

    /**
     * Pays the cold costs before a track needs them: the player config, the
     * player script's program, and the BotGuard WebView behind WEB_REMIX's PoToken.
     */
    @Synchronized private fun warm() {
        warmup?.cancel()
        warmup = scope.launch {
            warmupAfter?.join()
            val start = MonotonicClock.nowMs()
            runCatching {
                // A restored account may still have a guest visitor. Prepare the
                // Music session in the background before warming its player.
                Innertube.ensureSessionScope()
                innerTube.cookie = Innertube.cookie
                innerTube.visitorData = Innertube.ensureVisitorData()
                innerTube.locale = YouTubeLocale(gl = Innertube.currentRegion, hl = Innertube.currentLanguage)
                extractor.prewarm()
            }.onFailure { if (it is CancellationException) throw it }
                .onFailure { TrackLog.w(TAG, "InnerTubeX warm-up failed: ${it.message}") }
                .onSuccess { TrackLog.d(TAG, "InnerTubeX warmed in ${MonotonicClock.nowMs() - start}ms") }
        }
    }

    /** The installed PoToken provider, or one that can mint nothing when there is not one. */
    private val tokenProvider = object : TokenProvider {
        override val capabilities: TokenProviderCapabilities
            get() = poTokens?.capabilities ?: TokenProviderCapabilities(providers = emptySet(), usesWebView = false)

        override suspend fun getPoToken(videoId: String, visitorData: String, cookie: String?): PoTokenResult? =
            poTokens?.getPoToken(videoId, visitorData, cookie)

        override suspend fun close() {
            poTokens?.close()
        }
    }

    private val http = playerHttp(Http.client)
    /** [http3] not on the IPv4 route: HTTP/3 looks its addresses up itself and could go out over IPv6. */
    private fun playerHttp(base: okhttp3.OkHttpClient, http3: Boolean = true) = HttpClient(OkHttp) {
        engine {
            preconfigured = base.newBuilder().addInterceptor(YouTubeRequestPolicy)
                .apply { if (http3) asksYouTubeOverHttp3(base.proxySelector) }.build()
        }
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 20_000
        }
        expectSuccess = false
    }

    private val logger = InnerTubeLogger { event ->
        if (event.level == InnerTubeLogLevel.DEBUG && !debugLogging) return@InnerTubeLogger
        val details = if (event.details.isEmpty()) "" else event.details.entries.joinToString(prefix = " [", postfix = "]") { "${it.key}=${it.value}" }
        val line = "ITX ${event.tag}: ${event.message}$details"
        if (event.level == InnerTubeLogLevel.INFO || event.level == InnerTubeLogLevel.DEBUG) TrackLog.d(TAG, line) else TrackLog.w(TAG, line)
    }

    private val repository = object : PlayerConfigRepository {
        override val enabled: Boolean get() = prefs != null
        override val sourceUrl: String = PLAYER_CONFIG_URL
        override val defaultSourceUrl: String = PLAYER_CONFIG_URL
        override var cachedJson: String
            get() = prefs?.getString("json").orEmpty()
            set(value) { prefs?.putString("json", value) }
        override var cachedAtMs: Long
            get() = prefs?.getLong("cached_at_ms") ?: 0L
            set(value) { prefs?.putLong("cached_at_ms", value) }
        override var cachedSourceUrl: String
            get() = prefs?.getString("source_url").orEmpty()
            set(value) { prefs?.putString("source_url", value) }
        override var cachedEtag: String
            get() = prefs?.getString("etag").orEmpty()
            set(value) { prefs?.putString("etag", value) }
    }

    private val innerTube = InnerTube(http, logger = logger)
    private val remoteStore = RemotePlayerConfigStore(http, repository, logger)
    private val cipherService = YouTubeCipherService(http, remoteStore, logger)
    private val configParser = YtConfigParserImpl(http, innerTube, remoteStore, logger)
    private val extractor = extractorFor(innerTube)
    private val alternate by lazy {
        val tube = InnerTube(playerHttp(PlaybackRoutes.ipv4, http3 = false), logger = logger)
        tube to extractorFor(tube)
    }
    private fun extractorFor(tube: InnerTube) = InnerTubeExtractor(
        configParser = configParser,
        cipherService = cipherService,
        innerTube = tube,
        tokenProvider = tokenProvider,
        logger = logger,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** What each minted URL was, so its fetch can be dressed and its refusal attributed. */
    private val minted = ConcurrentHashMap<String, Extracted>()

    /** Clients refused a track mid-playback, by videoId, and until when. */
    private val excluded = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()

    /**
     * InnerTubeX picks one format per ask and has no bitrate ceiling of its own:
     * [maxKbps] only chooses between its smallest and best rungs, and
     * [requireM4a] asks for its best AAC-in-MP4.
     *
     * @return a stream for [videoId], or null when every client InnerTubeX would
     *   try is refused or [skipClients] has ruled it out.
     * @throws com.metrolist.innertubex.extraction.StreamResolveException with a
     *   reason when InnerTubeX exhausted its catalog.
     */
    suspend fun extract(
        videoId: String,
        maxKbps: Int,
        skipClients: Set<String> = emptySet(),
        requireM4a: Boolean = false,
        uploaded: Boolean = false,
        premium: Boolean = false,
        ipv4: Boolean = false,
        musicAccountOnly: Boolean = false,
    ): Extracted? {
        val excludedClients = excludedFor(videoId) + skipClients
        if (musicAccountOnly && (Innertube.cookie.isNullOrBlank() ||
                excludedClients.any { it == MUSIC_ACCOUNT || it.startsWith(MUSIC_ACCOUNT + "__") })) return null
        val tube = if (ipv4) alternate.first else innerTube
        tube.cookie = Innertube.cookie
        tube.visitorData = Innertube.ensureVisitorData()
        tube.locale = YouTubeLocale(gl = Innertube.currentRegion, hl = Innertube.currentLanguage)
        // [premium]: the account has YouTube Premium. An Opus ask then goes the signed-in way, where Premium's ~256 kbps Opus
        // (itag 774) is offered; the anonymous ask tops out at 251. A ceiling under 256 kbps could not keep it, and AUTO's scoring
        // would settle for 251, so the ask is HIGH. Signed out, InnerTubeX ignores it. From upstream 1.10 (GPL-3.0).
        val premiumOpus = premium && !requireM4a && maxKbps >= PREMIUM_OPUS_KBPS && !Innertube.cookie.isNullOrBlank()
        val stream = (if (ipv4) alternate.second else extractor).extract(
            videoId = videoId,
            hints = ContentHints(isUploaded = true.takeIf { uploaded && !Innertube.cookie.isNullOrBlank() })
                .withPremium(premiumOpus)
                .withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true)
                .let { if (musicAccountOnly) it.copy(playbackClientOverrideId = MUSIC_ACCOUNT) else it },
            excludedClients = excludedClients,
            audioQuality = when {
                requireM4a -> AudioQuality.MP4
                maxKbps <= LOW_KBPS -> AudioQuality.LOW
                premiumOpus -> AudioQuality.HIGH
                else -> AudioQuality.AUTO
            },
            clientPlaybackNonce = generateClientPlaybackNonce(),
        ) ?: return null
        check(stream.sabrBootstrap == null) { "SABR is not supported by this playback engine" }
        val mime = stream.mimeType.orEmpty()
        val extracted = Extracted(
            videoId = videoId,
            url = stream.audioUrl,
            kbps = (stream.bitrate ?: 0) / 1000,
            mimeType = if (stream.codecs.isNullOrBlank()) mime else "$mime; codecs=\"${stream.codecs}\"",
            loudnessDb = stream.loudnessDb.takeUnless { YouTubeRequestPolicy.isDrcUrl(stream.audioUrl) },
            clientName = stream.clientName,
            profileId = stream.profileId,
            headers = stream.headers,
            ipv4 = ipv4,
        )
        if (minted.size >= MAX_REMEMBERED) minted.clear()
        minted[extracted.url] = extracted
        return extracted
    }

    // ---- What Video's signed clients borrow: the same player script, cipher service and BotGuard page Music uses.

    @Volatile
    private var playerConfig: Pair<Long, PlayerConfig>? = null

    /** The current player script's config, read from a watch page at most once per [PLAYER_CONFIG_TTL_MS]. */
    private suspend fun currentPlayerConfig(videoId: String): PlayerConfig {
        val now = MonotonicClock.nowMs()
        playerConfig?.takeIf { now - it.first < PLAYER_CONFIG_TTL_MS }?.let { return it.second }
        return configParser.fetchConfig(videoId, false).also { playerConfig = now to it }
    }

    /** The address of the player script a ciphered client's links are solved with. */
    suspend fun playerUrl(videoId: String): String? = currentPlayerConfig(videoId).playerUrl

    /** The `signatureTimestamp` a player request sends so its ciphered links can be solved with that script. */
    suspend fun signatureTimestamp(videoId: String): Int? = currentPlayerConfig(videoId).signatureTimestamp

    /** The address a format's `signatureCipher` stands for, or null when it cannot be solved. */
    suspend fun decipher(playerUrl: String, signatureCipher: String): String? =
        cipherService.deobfuscateSignatureCipher(playerUrl, signatureCipher)

    /** [url] with its throttling parameter solved, or null when it cannot be solved. */
    suspend fun unthrottle(playerUrl: String, url: String): String? = cipherService.processNParameter(playerUrl, url)

    /**
     * The playable addresses of one player answer's links (each a `url`, a `signatureCipher`, or both), solved as one batch: the cipher
     * service answers every signature and throttling challenge of the batch in one go, where one call per link pays the solver's start
     * each time (a TV answer's 25 links took 20 s that way). Null for a link that could not be solved; in the order given.
     */
    suspend fun solveAll(playerUrl: String, links: List<Pair<String?, String?>>): List<String?> {
        if (links.isEmpty()) return emptyList()
        // The itag carries each link's place in the batch, so the answer is matched back whatever the service leaves out or reorders.
        val formats = links.mapIndexed { index, (url, signatureCipher) ->
            PlayerResponse.StreamingData.Format(itag = index, url = url, signatureCipher = signatureCipher)
        }
        val solved = cipherService.processFormats(playerUrl, formats)
        val byPlace = arrayOfNulls<String>(links.size)
        for (format in solved) {
            val place = format.itag
            if (place !in links.indices) continue
            val address = format.url ?: continue
            val (url, signatureCipher) = links[place]
            // A link whose challenge the batch could not answer comes back as it went in: no signature, or the same throttled `n`.
            if (signatureCipher != null && address == url) continue
            val before = nOf(url ?: urlOfCipher(signatureCipher))
            if (before != null && nOf(address) == before) continue
            byPlace[place] = address
        }
        return byPlace.toList()
    }

    private fun nOf(url: String?): String? =
        url?.substringAfter('?', "")?.split('&')?.firstOrNull { it.startsWith("n=") }?.substringAfter("n=")

    private fun urlOfCipher(signatureCipher: String?): String? = signatureCipher?.split('&')
        ?.firstOrNull { it.startsWith("url=") }?.substringAfter("url=")?.let { java.net.URLDecoder.decode(it, "UTF-8") }

    /** The PoTokens of a signed-in Video request; null where the platform has no minter (see [SessionBoundTokens]). */
    suspend fun sessionBoundTokens(videoId: String, identity: String): SessionBoundTokens.Tokens? =
        (poTokens as? SessionBoundTokens)?.sessionBound(videoId, identity)

    /** Headers the media fetch for [url] must carry, when InnerTubeX minted it. */
    fun headersFor(url: String): Map<String, String>? = minted[url]?.headers

    fun usedIpv4(url: String): Boolean = minted[url]?.ipv4 == true

    /**
     * Records that googlevideo refused [url] mid-playback.
     *
     * @return the videoId it was minted for, or null when InnerTubeX did not mint it.
     */
    fun onRefused(url: String): String? {
        val refused = minted.remove(url) ?: return null
        exclude(refused.videoId, refused.profileId)
        // A refused ciphered URL is the signal the remote cipher config may be stale; it has its own cooldown.
        scope.launch { runCatching { cipherService.refreshAfterStreamRejection() } }
        return refused.videoId
    }

    fun exclude(videoId: String, profileId: String) {
        TrackLog.w(TAG, "InnerTubeX: $profileId refused $videoId; skipping it for this track", about = videoId)
        excluded.getOrPut(videoId) { ConcurrentHashMap() }[profileId] = MonotonicClock.nowMs() + EXCLUDE_MS
    }

    fun onSessionChanged() {
        excluded.clear()
        minted.clear()
        // A new cookie or visitor means a new player config and PoToken binding.
        if (prefs != null) warm()
    }

    private fun excludedFor(videoId: String): Set<String> {
        val entries = excluded[videoId] ?: return emptySet()
        val now = MonotonicClock.nowMs()
        entries.entries.removeAll { it.value <= now }
        return entries.keys.toSet()
    }

    private const val PLAYER_CONFIG_TTL_MS = 60 * 60 * 1000L
    private const val PLAYER_CONFIG_URL =
        "https://raw.githubusercontent.com/ZemerTeam/zemer-cipher/master/library/src/main/assets/player_configs.json"
    private const val LOW_KBPS = 64
    /** Itag 774, YouTube Premium's Opus rung. */
    private const val PREMIUM_OPUS_KBPS = 256
    private const val EXCLUDE_MS = 10 * 60 * 1000L
    private const val MAX_REMEMBERED = 64
    internal const val MUSIC_ACCOUNT = "WEB_REMIX"
    private const val BOOTSTRAP_KEY = "player_bootstrap"
}
