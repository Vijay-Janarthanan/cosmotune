package com.cosmotune.watch.plugin

import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.EpgProgramme
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.ProviderRef
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.Subtitle
import com.cosmotune.watch.model.Title
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProvider
import kotlinx.serialization.Serializable

/** What a plugin can answer. The repository only asks a plugin for what it declares. */
enum class Capability { CATALOG, SEARCH, META, STREAMS, SUBTITLES, LIVE, EPG, WHERE_TO_WATCH }

/** The protocol a plugin speaks; built-in plugins have their own kind, user sources the protocol's. */
enum class PluginKind {
    IPTV_ORG, PLUTO_TV, SAMSUNG_TV_PLUS, PRASAR_BHARATI, YOUTUBE_LIVE, PLEX_FREE, INTERNET_ARCHIVE, YOUTUBE_FREE, FAMELACK,
    STREMIO_ADDON, NUVIO_SCRIPT, JELLYFIN, EMBY, PLEX_SERVER, M3U, XTREAM, LOCAL_FOLDER, TMDB, CINEMETA,
}

/** A row the plugin offers for Home or the Films/Series/Live pages. [type] null means mixed. */
@Serializable
data class CatalogDef(
    val pluginId: String, val id: String, val name: String, val type: TitleType?, val pageSize: Int = 20, val home: Boolean = true,
    /**
     * A list of no stated kind (a Stremio add-on's "other" or "anime" catalogue): films and series mixed, and which one a title is
     * shows only on its page. It is a row of Home, not of the Films or Series tabs.
     */
    val anyKind: Boolean = false,
    /** A folder of a source (an IPTV provider's "Action", "Kids"): a row of the Films or Series tab, never of Home. */
    val tabOnly: Boolean = false,
    /** Only add-on options explicitly offered by this catalogue can be set in its grid. */
    val options: Map<String, List<String>> = emptyMap(),
    val extras: Map<String, String> = emptyMap(),
)

/**
 * One source of things to watch. Built-in plugins ship inside the app and are switched on or off; user sources
 * (Stremio-protocol add-ons by manifest URL, Jellyfin/Emby/Plex servers, M3U and Xtream playlists, local folders) are
 * plugins too. Every method has an empty default, so a plugin implements only what its [capabilities] say.
 *
 * Plugins speak read-only HTTP JSON, M3U or XMLTV. Torrent offers require the optional local playback bridge.
 */
interface WatchPlugin {
    /** Stable per configured instance, never holding a colon: `pluto`, `iptv`, `st-<hash>`, `jf-<hash>`. Used in keys. */
    val id: String
    val kind: PluginKind
    val displayName: String
    /** The short badge text ("PLUTO", "IPTV", "JF"). */
    val badge: String
    val capabilities: Set<Capability>

    suspend fun catalogs(): List<CatalogDef> = emptyList()
    suspend fun catalogPage(catalog: CatalogDef, skip: Int = 0): List<TitleSummary> = emptyList()
    /** Providers that discard records while parsing must supply the raw count themselves. */
    suspend fun catalogBatch(catalog: CatalogDef, position: com.cosmotune.watch.HomePosition): com.cosmotune.watch.HomePage =
        com.cosmotune.watch.HomePage.offset(catalogPage(catalog, position.offset), position)
    suspend fun search(query: String, type: TitleType? = null): List<TitleSummary> = emptyList()

    /**
     * What this plugin can do with Watch search's [query]: whether it has anything to search (or browse, with a blank box) and
     * which filters it applies itself or gives the fields for. By default a catalogue plugin searches by text, its years are
     * checked on its results, and it cannot filter by genre, language or anime, so a search with those leaves it out.
     */
    suspend fun queryAbility(query: com.cosmotune.watch.WatchQuery, currentYear: Int): com.cosmotune.watch.QueryAbility =
        if (query.browsing || query.kind == com.cosmotune.watch.WatchKind.LIVE || Capability.CATALOG !in capabilities) com.cosmotune.watch.QueryAbility.SILENT
        else com.cosmotune.watch.QueryAbility(answers = true)

    /** The titles for [query], with what [queryAbility] said it applies already applied. */
    suspend fun find(query: com.cosmotune.watch.WatchQuery, currentYear: Int): List<TitleSummary> =
        if (query.browsing) emptyList() else search(query.trimmed, query.kind.titleType)

    /** The page for [key], when this plugin is a metadata authority for it (TMDB, Cinemeta, a server's own items). */
    suspend fun title(key: WatchKey): Title? = null
    suspend fun episodes(series: WatchKey, season: Int): List<Episode> = emptyList()
    /** A catalogue may name types and videos differently from its public metadata service. */
    suspend fun title(key: WatchKey, ref: ProviderRef): Title? = title(key)
    suspend fun episodes(series: WatchKey, season: Int, ref: ProviderRef): List<Episode> = episodes(series, season)

    /** Can a request be routed for this target before contacting the source? */
    fun supportsStreams(target: PlayTarget): Boolean = Capability.STREAMS in capabilities

    /** Every copy this plugin can play of [target]. Torrents and usenet never appear. */
    suspend fun streams(target: PlayTarget): List<Stream> = emptyList()
    suspend fun subtitles(target: PlayTarget, stream: Stream?): List<Subtitle> = emptyList()
    suspend fun whereToWatch(target: PlayTarget): List<WatchProvider> = emptyList()
    /** A server's own intro, recap and credits markers and chapters for one of its copies ([Stream.serverItemId]). */
    suspend fun playbackExtras(stream: Stream, durationMs: Long): com.cosmotune.watch.model.PlaybackExtras = com.cosmotune.watch.model.PlaybackExtras()

    /** Tells a server that [stream] stopped playing at [positionMs] (finished, closed, or moved on to the next item), so its watched state stays right. */
    suspend fun playbackStopped(stream: Stream, positionMs: Long) {}

    suspend fun channels(): List<Channel> = emptyList()
    /** The guide of [channels] between [fromMs] and [toMs], keyed by [Channel.epgId]. */
    suspend fun guide(channels: List<Channel>, fromMs: Long, toMs: Long): List<EpgProgramme> = emptyList()

    /** Checks the plugin can be reached (and is signed in); a message for the Plugins page, or null when healthy. */
    suspend fun health(): String? = null
}

/** A plugin as the Plugins page shows it. */
@Serializable
data class PluginInfo(
    val id: String,
    val kind: PluginKind,
    val name: String,
    /** "Live TV · 2,000+ channels · guide". */
    val description: String,
    val badge: String,
    val builtIn: Boolean,
    val enabled: Boolean,
    val defaultEnabled: Boolean,
    val capabilities: Set<Capability>,
    /** "signed in", "340 channels", or the last error. */
    val status: String? = null,
    val error: Boolean = false,
    /** A Jellyfin or Emby server: who this profile is signed in as ("Signed in as Mia for this profile"), or null for the shared sign-in. */
    val profileSignIn: String? = null,
    /** Whether this source takes a sign-in of each profile's own (Jellyfin, Emby). */
    val perProfileSignIn: Boolean = false,
    val repositoryUrl: String? = null,
    val previousScriptVersion: String? = null,
)

/** What the user adds on the Plugins page ("Yours"). Secrets are sealed by the store, never kept in plain settings. */
@Serializable
sealed interface UserSourceSpec {
    val label: String

    /** Any Stremio- or Nuvio-protocol add-on by its manifest URL (`https://.../manifest.json` or `stremio://...`). */
    @Serializable data class StremioAddon(val manifestUrl: String, override val label: String = "") : UserSourceSpec
    @Serializable data class NuvioScript(
        val scriptUrl: String, val domains: List<String>, override val label: String = "", val sha256: String = "",
        val settings: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap()),
        val repositoryUrl: String? = null,
        val entry: com.cosmotune.watch.WatchScriptEntry? = null,
        val previous: com.cosmotune.watch.WatchScriptRevision? = null,
        /** A rollback stays pinned until the viewer explicitly installs another version. */
        val pinned: Boolean = false,
        val unavailable: String? = null,
    ) : UserSourceSpec
    @Serializable data class Jellyfin(val server: String, val user: String, val password: String, override val label: String = "") : UserSourceSpec
    @Serializable data class Emby(val server: String, val user: String, val password: String, override val label: String = "") : UserSourceSpec
    /** A Plex Media Server; [token] from plex.tv sign-in (PIN link) or pasted. */
    @Serializable data class Plex(val server: String, val token: String, override val label: String = "") : UserSourceSpec
    @Serializable data class M3u(val url: String, val epgUrl: String? = null, override val label: String = "") : UserSourceSpec
    @Serializable data class Xtream(val server: String, val user: String, val password: String, override val label: String = "") : UserSourceSpec
    @Serializable data class LocalFolder(val path: String, override val label: String = "") : UserSourceSpec
}

sealed interface AddSourceResult {
    data class Added(val plugin: PluginInfo) : AddSourceResult
    data class Failed(val message: String) : AddSourceResult
}
