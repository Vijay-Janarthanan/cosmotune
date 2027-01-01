package com.cosmotune.podio

import java.io.FilterInputStream
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.*
import okhttp3.*

/** A name can describe different regional broadcasts. Collapse shared stream addresses only,
 * keeping the original station id (including existing Radio Browser favourites) and fallback streams. */
internal fun mergeStations(browser: List<RadioStation>, added: List<RadioStation>): List<RadioStation> {
    if (added.isEmpty()) return browser
    val result = ArrayList<RadioStation>(browser.size + added.size)
    val byUrl = HashMap<String, Int>()
    val ids = HashSet<String>()
    for (station in browser.asSequence() + added.asSequence()) {
        if (!ids.add(station.id)) continue
        val urls = listOf(station.url) + station.alternateUrls
        val index = urls.firstNotNullOfOrNull { byUrl[it.trimEnd('/')] } ?: result.size
        if (index == result.size) result.add(station) else {
            val old = result[index]
            val alternatives = (listOf(old.url) + old.alternateUrls + urls).distinctBy { it.trimEnd('/') }.drop(1).take(7)
            result[index] = old.copy(language = old.language.ifBlank { station.language },
                countryCode = old.countryCode.ifBlank { station.countryCode },
                country = old.country.ifBlank { station.country.takeIf { old.countryCode.isBlank() || old.countryCode.equals(station.countryCode, true) }.orEmpty() },
                tags = old.tags.ifBlank { station.tags }, alternateUrls = alternatives)
        }
        urls.forEach { byUrl.putIfAbsent(it.trimEnd('/'), index) }
    }
    return result
}

/** Shared by Podio's Orbit and TV pickers. A blank directory searches both. */
object RadioDirectories {
    const val BROWSER = "browser"
    const val FAMELACK = "famelack"
    const val PREFIX = "famelack-"
    val choices = listOf("" to "All directories", BROWSER to "Radio Browser", FAMELACK to "Famelack")
    val genres = listOf(
        "news", "talk", "pop", "rock", "jazz", "classical", "hits", "oldies", "country", "hip hop", "electronic",
        "indie", "folk", "sports", "reggae", "latin", "metal", "70s", "80s", "90s", "blues", "chill", "christmas",
        "easy listening", "lgbtq", "politics", "religious", "schlager", "soul",
    )
    val tags = listOf("" to "Every genre") + (genres + listOf("dance", "devotional", "bollywood", "tamil", "kids", "lofi", "ambient"))
        .map { it to when (it) {
            "lgbtq" -> "LGBTQ"
            "lofi" -> "Lo-fi"
            else -> it.replaceFirstChar(Char::uppercase)
        } }
}

/** The public data repository stores genres as separate lists. Fetch just the requested list,
 * never every genre on launch. The worldwide list also serves name, language and country searches.
 */
internal class FamelackRadio(private val client: OkHttpClient, private val base: String) {
    private data class Page(val loaded: Long, val stations: List<RadioStation>)
    private val pages = LinkedHashMap<String, Page>(4, 0.75f, true)
    private val lock = Mutex()

    suspend fun search(query: String = "", country: String = "", language: String = "", tag: String = ""): List<RadioStation> {
        val genre = tag.trim().lowercase(Locale.ROOT).replace('-', ' ')
        val code = country.trim().lowercase(Locale.ROOT)
        val category = genre.takeIf { it in RadioDirectories.genres }
        val list = lock.withLock {
            val path = when {
                category != null -> "categories/" + category.replace(' ', '-')
                code == "gb" && ALL !in pages -> "countries/uk"
                code.matches(COUNTRY) && ALL !in pages -> "countries/$code"
                else -> ALL
            }
            val previous = pages[path]
            if (previous != null && System.nanoTime() - previous.loaded < TTL) return@withLock previous.stations
            try {
                val stations = load(base.trimEnd('/') + "/$path.json", category.orEmpty())
                check(stations.isNotEmpty() || path.startsWith("countries/")) { "Empty Famelack directory" }
                pages[path] = Page(System.nanoTime(), stations)
                if (pages.size > 4) pages.remove(pages.keys.first { it != ALL })
                stations
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                previous?.stations ?: throw e
            }
        }
        val name = query.trim()
        val spoken = language.trim()
        return list.filter { station ->
            (code.isEmpty() || station.countryCode.equals(code, true)) &&
                (name.isEmpty() || station.name.contains(name, true)) &&
                (spoken.isEmpty() || station.language.split(", ").any { it.equals(spoken, true) }) &&
                (category != null || genre.isEmpty() || station.name.contains(genre, true) || station.language.contains(genre, true))
        }
    }

    // A worldwide page has tens of thousands of entries. Decode one station at a time off the UI thread.
    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun load(url: String, tag: String): List<RadioStation> = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(Request.Builder().url(url).header("User-Agent", "Cosmotune-Podio/1").build())
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val stations = response.use {
                        // Country choices cover both directories. Some have no Famelack station file.
                        if (it.code == 404 && it.request.url.encodedPath.contains("/countries/")) return@use emptyList<RadioStation>()
                        check(it.isSuccessful) { "Famelack radio returned HTTP " + it.code }
                        val input = object : FilterInputStream(requireNotNull(it.body).byteStream()) {
                            var remaining = 24 * 1024 * 1024
                            override fun read(b: ByteArray, off: Int, len: Int): Int {
                                check(remaining > 0)
                                return super.read(b, off, minOf(len, remaining)).also { n -> if (n > 0) remaining -= n }
                            }
                            override fun read(): Int { check(remaining-- > 0); return super.read() }
                        }
                        Json.decodeToSequence<JsonElement>(input, DecodeSequenceMode.ARRAY_WRAPPED)
                            .take(60_000).mapNotNull { entry -> station(entry as? JsonObject ?: return@mapNotNull null, tag) }
                            .distinctBy { entry -> entry.id }.toList()
                    }
                    if (continuation.isActive) continuation.resume(stations)
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        })
    }

    private companion object {
        const val TTL = 6L * 60 * 60 * 1_000_000_000
        const val ALL = "categories/all"
        val ID = Regex("[a-zA-Z0-9_-]{1,64}")
        val COUNTRY = Regex("[a-z]{2}")
        val languages by lazy {
            buildMap {
                for (code in Locale.getISOLanguages()) {
                    val locale = Locale.forLanguageTag(code)
                    val display = locale.getDisplayLanguage(Locale.ENGLISH)
                    put(code, display)
                    runCatching { locale.getISO3Language() }.getOrNull()?.let { put(it, display) }
                }
            }
        }
        val countries by lazy { Locale.getISOCountries().associateWith { Locale.forLanguageTag("und-$it").getDisplayCountry(Locale.ENGLISH) } }
        fun JsonElement?.text() = (this as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

        fun station(row: JsonObject, tag: String): RadioStation? {
            val id = row["nanoid"].text().takeIf { it.matches(ID) } ?: return null
            val name = row["name"].text().take(300).takeIf { it.isNotEmpty() } ?: return null
            val streams = (row["sources"] as? JsonObject)?.get("streams") as? JsonArray ?: return null
            val urls = streams.asSequence().mapNotNull { PodioCatalogue.httpUrl(it.text()) }.distinct().take(8).toList()
            val stream = urls.firstOrNull() ?: return null
            val country = row["country"].text().lowercase(Locale.ROOT).takeIf { it.matches(COUNTRY) }.orEmpty().uppercase(Locale.ROOT)
                .let { if (it == "UK") "GB" else it }
            val spoken = (row["languages"] as? JsonArray).orEmpty().take(20).map { it.text().lowercase(Locale.ROOT) }
                .filter { it.isNotBlank() && it != "und" }.map { languages[it] ?: it }.distinct().joinToString(", ")
            return RadioStation(RadioDirectories.PREFIX + id, name, stream, countries[country].orEmpty(), country,
                spoken, tag, alternateUrls = urls.drop(1), geoRestricted = row["isGeoBlocked"].text() == "true")
        }
    }
}
