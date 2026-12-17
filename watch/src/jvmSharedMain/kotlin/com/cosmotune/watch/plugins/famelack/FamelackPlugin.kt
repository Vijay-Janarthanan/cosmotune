package com.cosmotune.watch.plugins.famelack

import com.cosmotune.music.data.NetworkPolicy
import com.cosmotune.watch.ChannelIdentities
import com.cosmotune.watch.channelUrlHash
import com.cosmotune.watch.http.WatchHttp
import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamProtocol
import com.cosmotune.watch.model.StreamSource
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugin.BuiltInPlugins
import com.cosmotune.watch.plugin.WatchPlugin
import com.cosmotune.watch.plugins.StreamGuess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeToSequence
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.util.zip.GZIPInputStream

/** TV and cameras have separate namespaces, switches and caches. Only the selected listing resolves to media. */
internal class FamelackPlugin(
    private val http: WatchHttp,
    base: String,
    private val webcams: Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) : WatchPlugin, ChannelIdentities {
    override val id = if (webcams) BuiltInPlugins.WEBCAMS else BuiltInPlugins.FAMELACK
    private val descriptor = requireNotNull(BuiltInPlugins.def(id))
    override val kind = descriptor.kind
    override val displayName = descriptor.name
    override val badge = descriptor.badge
    override val capabilities = descriptor.capabilities
    private val source = StreamSource(id, displayName, badge)
    private val address = base.trimEnd('/') + (if (webcams) "/webcams" else "/tv") + "/categories/all.json"
    private val lock = Mutex()
    @Volatile private var snapshot: Snapshot? = null
    override val urlHashes: Map<WatchKey, Set<Long>> get() = snapshot?.hashes.orEmpty()

    @Serializable private class Sources(val streams: List<String> = emptyList(), val youtube: List<String> = emptyList())
    @Serializable private class Entry(
        val nanoid: String = "", val name: String = "", val country: String = "",
        val languages: List<String> = emptyList(), val sources: Sources = Sources(),
        val isGeoBlocked: Boolean = false, val isNsfw: Boolean = false,
    )
    private class Snapshot(
        val at: Long,
        val channels: List<Channel>,
        val urls: Map<WatchKey, List<String>>,
        val hashes: Map<WatchKey, Set<Long>>,
    )

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun load(): Snapshot = lock.withLock {
        val lifetime = if (webcams) WatchHttp.HOUR else 6 * WatchHttp.HOUR
        snapshot?.takeIf { now() - it.at in 0 until lifetime }?.let { return it }
        try {
            http.stream(address, ttlMs = lifetime, maxBytes = 8L shl 20) { input ->
                val channels = ArrayList<Channel>()
                val urls = HashMap<WatchKey, List<String>>()
                val hashes = HashMap<WatchKey, Set<Long>>()
                for (entry in http.json.decodeToSequence(input, Entry.serializer())) {
                    val code = entry.nanoid
                    val name = entry.name.trim()
                    if (!ID.matches(code) || name.isBlank() || name.length > 240 || entry.isNsfw) continue
                    val key = WatchKey.channel(id, code)
                    if (key in urls) continue
                    val direct = entry.sources.streams.mapNotNull(::directUrl)
                    val videos = entry.sources.youtube.mapNotNull(::videoId)
                    val targets = (direct + videos.map { "https://www.youtube.com/watch?v=$it" }).distinct().take(16)
                    if (targets.isEmpty()) continue
                    val country = entry.country.lowercase().let { if (it == "uk") "gb" else it }.takeIf(COUNTRY::matches)
                    val categories = genres[code] ?: listOf(if (webcams) "Webcams" else "General")
                    val thumb = videos.firstOrNull()?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
                    val labels = buildList {
                        if (entry.isGeoBlocked) add("Geo-blocked")
                        if (direct.isEmpty()) add("YouTube")
                    }
                    channels += Channel(key, id, name, logoUrl = thumb, categories = categories,
                        countries = listOfNotNull(country), languages = entry.languages.map { it.lowercase() }.filter(LANGUAGE::matches).distinct(),
                        labels = labels, maxHeight = if ("HD" in name || "4K" in name) StreamGuess.height(name) ?: 0 else 0)
                    urls[key] = targets
                    if (!webcams) {
                        val keys = targets.mapTo(mutableSetOf(), ::channelUrlHash)
                        if (videos.isNotEmpty()) publishers[code]?.let { keys.add(channelUrlHash("https://www.youtube.com/channel/$it")) }
                        hashes[key] = keys
                    }
                }
                if (channels.isEmpty()) throw IOException("No usable listings in $displayName")
                Snapshot(now(), channels, urls, hashes)
            }.also { snapshot = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            snapshot ?: throw e
        }
    }

    override suspend fun channels(): List<Channel> = load().channels

    override suspend fun streams(target: PlayTarget): List<Stream> {
        val channel = (target as? PlayTarget.Live)?.channel?.takeIf { it.pluginId == id } ?: return emptyList()
        return load().urls[channel.key].orEmpty().map { url ->
            val youtube = url.startsWith("https://www.youtube.com/watch?v=")
            Stream(source, if (youtube) "Live on YouTube" else "Live", channel.name, url,
                if (youtube) StreamProtocol.YOUTUBE else StreamGuess.protocol(url),
                audioLanguages = channel.languages, isLive = true,
                isPublic = youtube || (StreamGuess.isHttps(url) && '?' !in url && "Geo-blocked" !in channel.labels))
        }
    }

    override suspend fun health(): String? = try {
        load()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        "Cannot load $displayName"
    }

    private companion object {
        val ID = Regex("[a-zA-Z0-9_-]{8,40}")
        val COUNTRY = Regex("[a-z]{2}")
        val LANGUAGE = Regex("[a-z]{2,3}")
        val VIDEO = Regex("[A-Za-z0-9_-]{11}")
        val YOUTUBE = setOf("www.youtube-nocookie.com", "youtube-nocookie.com", "www.youtube.com", "youtube.com", "m.youtube.com")
        fun videoId(raw: String): String? {
            val url = raw.toHttpUrlOrNull() ?: return null
            if (url.host !in YOUTUBE || !url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
            val path = url.pathSegments
            val id = when {
                path.size == 2 && path.first() in setOf("embed", "live") -> path.last()
                url.encodedPath == "/watch" -> url.queryParameter("v")
                else -> null
            }
            return id?.takeIf(VIDEO::matches)
        }
        fun directUrl(raw: String): String? {
            if (raw.length > 4096) return null
            val address = raw.toHttpUrlOrNull() ?: return null
            if (NetworkPolicy.isLocalHost(address.host) || address.username.isNotEmpty() || address.password.isNotEmpty()) return null
            return raw.takeIf { StreamGuess.protocol(it) in setOf(StreamProtocol.HLS, StreamProtocol.DASH) }
        }

        // The public all.json has no genres. One compact bundled index avoids fetching 51 extra files on every device.
        val genres: Map<String, List<String>> by lazy {
            val packed = FamelackPlugin::class.java.getResourceAsStream("/famelack/categories.tsv.gz") ?: return@lazy emptyMap()
            val shared = HashMap<String, List<String>>()
            GZIPInputStream(packed).bufferedReader().useLines { lines ->
                lines.associate { line ->
                    line.substringBefore('\t') to shared.getOrPut(line.substringAfter('\t')) {
                        line.substringAfter('\t').split(',').map { category ->
                            category.split('-').joinToString(" ") { it.replaceFirstChar(Char::titlecase) }
                        }
                    }
                }
            }
        }

        // Verified broadcaster channel IDs, independent of the title and the rotating YouTube live video.
        val publishers = mapOf(
            "8AXm6Uithii9dP" to "UC_2irx_BQR7RsBKmUV9fePQ",
            "o8qSomL2FFW7J9" to "UCcVF2Fth-qEA4T1Lhn3CgKg",
            "ycIORsCl0Fwyqe" to "UCmyKnNRH0wH-r8I-ceP-dsg",
            "SLTmlDseYEDaNA" to "UCwqusr8YDwM-3mEYTDeJHzw",
            "Uqba1IIHfRAtlg" to "UC2ziCMHFPWkFHjocUMXT__Q",
            "7K0SuDXkfmxhgh" to "UCYlh4lH762HvHt6mmiecyWQ",
            "ls3mchTODzg7Ru" to "UCPXTXMecYqnRKNdqdVOGSFg",
            "GWG3bQZ3lQJTwJ" to "UCDCMjD1XIAsCZsYHNMGVcog",
        )
    }
}
