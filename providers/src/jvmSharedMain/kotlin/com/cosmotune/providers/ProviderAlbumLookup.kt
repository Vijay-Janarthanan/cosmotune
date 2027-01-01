package com.cosmotune.providers

import com.cosmotune.music.data.sources.TrackMatcher
import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.json.*

/** A release is a way to locate candidates, never evidence by itself that a track may replace the playing one. */
internal class ProviderAlbumLookup {
    private val releases = object : LinkedHashMap<ProviderBrowseKey, String>(32, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ProviderBrowseKey, String>) = size > 64
    }
    private val asin = Regex("B[A-Z0-9]{9}")
    private val separators = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private fun key(text: String?) = Normalizer.normalize(text.orEmpty().take(2000), Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).replace(separators, " ").trim()

    @Synchronized fun remember(id: ProviderBrowseKey, title: String) {
        if (id.provider == "amazon" && id.namespace == "provider" && id.kind == "album" && asin.matches(id.id))
            releases[id] = key(title)
    }

    @Synchronized fun clear() = releases.clear()

    @Synchronized fun known(album: String): List<ProviderBrowseKey> {
        val wanted = key(album)
        return releases.filterValues { it == wanted }.keys.toList().asReversed()
    }

    /** The single link can point to a later reissue. Resolve the release from the
     * original recording code and follow only a matching, typed album reference.
     * Both public metadata hosts are already declared by the reviewed package. */
    fun linkedAlbum(target: TrackMatcher.Target, get: (String) -> String?): ProviderBrowseKey? {
        val code = TrackMatcher.normalizeIsrc(target.recordingIsrc) ?: return null
        val album = key(target.album).takeIf { it.isNotEmpty() } ?: return null
        val info = get("https://api.deezer.com/track/isrc:$code")?.let { Json.parseToJsonElement(it) as? JsonObject } ?: return null
        fun JsonObject.text(field: String) = (this[field] as? JsonPrimitive)?.contentOrNull
        if (TrackMatcher.normalizeIsrc(info.text("isrc")) != code) return null
        val release = info["album"] as? JsonObject ?: return null
        if (key(release.text("title")) != album) return null
        val id = release.text("id")?.takeIf { it.matches(Regex("[1-9][0-9]{0,17}")) } ?: return null
        val html = get("https://album.link/d/$id") ?: return null
        val json = html.substringAfter("<script id=\"__NEXT_DATA__\" type=\"application/json\">", "")
            .substringBefore("</script>", "").takeIf { it.isNotBlank() && it.length <= 1_000_000 } ?: return null
        val root = Json.parseToJsonElement(json) as? JsonObject ?: return null
        val props = root["props"] as? JsonObject ?: return null
        val page = (props["pageProps"] as? JsonObject)?.get("pageData") as? JsonObject ?: return null
        if (page.text("entityUniqueId") != "deezer|album|$id") return null
        val links = (page["sections"] as? JsonArray).orEmpty().take(20)
            .flatMap { ((it as? JsonObject)?.get("links") as? JsonArray).orEmpty().take(100) }
        return links.mapNotNull {
            val link = it as? JsonObject ?: return@mapNotNull null
            if (link.text("platform") != "amazonMusic" || link["show"] == JsonPrimitive(false)) return@mapNotNull null
            val albumId = link.text("uniqueId")?.removePrefix("amazon|album|") ?: return@mapNotNull null
            if (!asin.matches(albumId) || link.text("uniqueId") != "amazon|album|$albumId" ||
                link.text("url") != "https://music.amazon.com/albums/$albumId") return@mapNotNull null
            ProviderBrowseKey("amazon", "album", albumId)
        }.distinct().singleOrNull()
    }

    fun keys(result: JsonElement, album: String): List<ProviderBrowseKey> {
        val root = result as? JsonObject
        val rows = result as? JsonArray ?: (root?.get("albums") ?: root?.get("items") ?: root?.get("results")) as? JsonArray
            ?: return emptyList()
        val wanted = key(album)
        return rows.take(25).mapNotNull { item ->
            val row = item as? JsonObject ?: return@mapNotNull null
            if (row["item_type"] != JsonPrimitive("album")) return@mapNotNull null
            val id = (row["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val name = ((row["name"] ?: row["title"]) as? JsonPrimitive)?.contentOrNull
            if (asin.matches(id) && key(name) == wanted) ProviderBrowseKey("amazon", "album", id) else null
        }.distinct()
    }

    fun match(page: ProviderCollection, target: TrackMatcher.Target): ProviderTrack? {
        val album = key(target.album)
        val title = key(target.title)
        val seconds = target.durationSec ?: return null
        if (target.isVideo || seconds <= 0 || album.isEmpty() || title.isEmpty() || key(page.title) != album) return null
        val matches = page.tracks.filter { row ->
            if (row.provider != page.key.provider || !asin.matches(row.id) ||
                (row.albumId != null && row.albumId != page.key.id) || key(row.album ?: page.title) != album) return@filter false
            val duration = row.durationMs ?: return@filter false
            if (kotlin.math.abs(duration - seconds * 1000L) > 2_000L || !TrackMatcher.sharesArtist(target.artist, row.artist)) return@filter false
            // Classical and soundtrack releases sometimes list only the movement after the colon.
            // Never accept a partial word, a different movement or an arbitrary substring.
            val other = key(row.title)
            if (other.isEmpty() || (title != other && key(target.title.substringAfterLast(':')) != other &&
                    key(row.title.substringAfterLast(':')) != title)) return@filter false
            TrackMatcher.score(row.song(), target) != null
        }
        val code = TrackMatcher.normalizeIsrc(target.recordingIsrc)
        return matches.singleOrNull() ?: code?.let { matches.singleOrNull { row -> row.song().recordingIsrc == it } }
    }
}
