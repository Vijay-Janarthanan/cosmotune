package com.cosmotune.watch.meta

import com.cosmotune.watch.HomeRow
import com.cosmotune.watch.MetadataSource
import com.cosmotune.watch.http.WatchHttp
import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.Title
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugin.Capability
import com.cosmotune.watch.plugin.PluginKind
import com.cosmotune.watch.plugins.stremio.StremioClient
import com.cosmotune.watch.plugins.stremio.StremioPlugin
import com.cosmotune.watch.HomePage
import com.cosmotune.watch.HomePosition

/** The no-key fallback: Stremio's Cinemeta (IMDb ids). Keys are `m:imdb:tt...` / `s:imdb:tt...`. */
class CinemetaMetadata(http: WatchHttp, manifestUrl: String = "https://v3-cinemeta.strem.io/manifest.json") : MetadataProvider {
    override val source = MetadataSource.FALLBACK
    private val addon = StremioPlugin("cinemeta", "Cinemeta", "IMDB", StremioClient(http, manifestUrl),
        setOf(Capability.CATALOG, Capability.SEARCH, Capability.META), PluginKind.CINEMETA)

    override fun owns(key: WatchKey) = key.namespace == "imdb"
    override suspend fun title(key: WatchKey): Title? = addon.title(key)
    override suspend fun episodes(series: WatchKey, season: Int): List<Episode> = addon.episodes(series, season)
    override suspend fun search(query: String): List<TitleSummary> = addon.search(query, null)
    override suspend fun queryAbility(query: com.cosmotune.watch.WatchQuery, currentYear: Int) = addon.queryAbility(query, currentYear)
    override suspend fun find(query: com.cosmotune.watch.WatchQuery, currentYear: Int) = addon.find(query, currentYear)
    internal suspend fun searchFeeds(query: com.cosmotune.watch.WatchQuery, year: Int) = addon.searchFeeds(query, year)

    override fun shelves(type: TitleType?, languages: List<String>): List<HomeRow> = buildList {
        if (type != TitleType.SERIES) add(HomeRow("cinemeta:movie/top", "Popular films", emptyList(), deferred = true))
        if (type != TitleType.FILM) add(HomeRow("cinemeta:series/top", "Popular series", emptyList(), deferred = true))
    }

    override suspend fun homeBatch(rowId: String, position: HomePosition): HomePage {
        val catalog = addon.catalogs().firstOrNull { it.id == rowId.removePrefix("cinemeta:") }
            ?: return HomePage(emptyList(), 0, null)
        return addon.catalogBatch(catalog, position)
    }

    override suspend fun findByImdb(imdb: String, type: TitleType): TitleSummary? =
        addon.title(if (type == TitleType.FILM) WatchKey.film("imdb", imdb) else WatchKey.series("imdb", imdb))?.summary

    override suspend fun findByName(name: String, year: Int?, type: TitleType): TitleSummary? =
        addon.search(name, type).firstOrNull { NameMatch.same(it.name, name) && (year == null || it.year == null || kotlin.math.abs(it.year - year) <= 1) }
}
