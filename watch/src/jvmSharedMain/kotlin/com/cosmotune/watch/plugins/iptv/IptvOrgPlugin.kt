package com.cosmotune.watch.plugins.iptv

import com.cosmotune.watch.ChannelGuideIndex
import com.cosmotune.watch.ChannelIdentities
import com.cosmotune.watch.channelUrlHash

import com.cosmotune.watch.http.WatchHttp
import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.EpgProgramme
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.Stream
import com.cosmotune.watch.model.StreamSource
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.plugin.BuiltInPlugins
import com.cosmotune.watch.plugin.Capability
import com.cosmotune.watch.plugin.PluginKind
import com.cosmotune.watch.plugin.WatchPlugin
import com.cosmotune.watch.plugins.StreamGuess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeToSequence

/**
 * iptv-org's public channel lists (Unlicense) through its JSON API: channels with country and categories, feeds with
 * languages, logos and streams. NSFW and closed channels are left out. iptv-org hosts no guide; guides come from the XMLTV
 * addresses in [guides] (settable on the Plugins page) wherever their channel ids are iptv-org ids.
 */
class IptvOrgPlugin(
    private val http: WatchHttp,
    private val apiBase: String = "https://iptv-org.github.io/api",
    private val guides: () -> List<String> = { emptyList() },
    private val guideCache: GuideCache = GuideCache(http),
    private val regional: RegionalGuide? = null,
) : WatchPlugin, ChannelIdentities, ChannelGuideIndex {
    override val urlHashes: Map<WatchKey, Set<Long>> get() = snapshot?.hashes.orEmpty()
    override val id = BuiltInPlugins.IPTV_ORG
    override val kind = PluginKind.IPTV_ORG
    override val displayName = "iptv-org free channels"
    override val badge = "IPTV"
    override val capabilities = setOf(Capability.LIVE, Capability.EPG, Capability.SEARCH)

    private class Row(val url: String, val quality: String?, val userAgent: String?, val referrer: String?, val labels: List<String>)

    /** Only an id with a playable URL needs an entry in the join. All four input records are short-lived. */
    private class Candidate(var title: String?) {
        val streams = ArrayList<Row>(1)
        var metadata: ApiChannel? = null
        var languages: List<String>? = null
        var logo: String? = null
    }

    private class Snapshot(
        val loadedAt: Long, val channels: List<Channel>, val streams: Map<WatchKey, List<Row>>, val hashes: Map<WatchKey, Set<Long>>,
    )
    private val lock = Mutex()
    @Volatile private var snapshot: Snapshot? = null

    private suspend fun load(): Snapshot = lock.withLock {
        snapshot?.takeIf { System.currentTimeMillis() - it.loadedAt < 6 * WatchHttp.HOUR }?.let { return it }

        // A stream decoder for a List still retains every object. Iterate one record at a time, beginning with the
        // playable ids, so the entire worldwide metadata, feeds and logos never coexist on a small Android heap.
        val candidates = HashMap<String, Candidate>()
        scan("streams", 6 * WatchHttp.HOUR, ApiStream.serializer()) { stream ->
            val url = stream.url?.takeIf(StreamGuess::playableScheme) ?: return@scan
            if (stream.channel == null && stream.title == null) return@scan
            val channel = stream.channel ?: "x-" + Integer.toHexString(url.hashCode())
            val candidate = candidates.getOrPut(channel) { Candidate(stream.title) }
            if (stream.channel == null) candidate.title = stream.title
            candidate.streams.add(Row(url, stream.quality, stream.userAgent, stream.referrer, stream.labels.ifEmpty { emptyList() }))
        }

        // The map is now read-only. Each reader owns one distinct field, and completes before any entry is published.
        // If an optional response is interrupted, discard its partial data and use the channel's own metadata.
        val (haveFeeds, haveLogos) = coroutineScope {
            val feeds = async {
                optional("feeds", ApiFeed.serializer()) { feed ->
                    val candidate = candidates[feed.channel] ?: return@optional
                    val previous = candidate.languages
                    candidate.languages = if (previous == null && feed.languages.size <= 1) feed.languages
                        else (previous.orEmpty() + feed.languages).distinct()
                }
            }
            val logos = async {
                optional("logos", ApiLogo.serializer()) { logo ->
                    val candidate = candidates[logo.channel] ?: return@optional
                    if (logo.url != null && (logo.feed == null || candidate.logo == null)) candidate.logo = logo.url
                }
            }
            scan("channels", WatchHttp.DAY, ApiChannel.serializer()) { channel ->
                candidates[channel.id]?.metadata = channel
            }
            feeds.await() to logos.await()
        }

        val streams = HashMap<WatchKey, List<Row>>()
        val channels = ArrayList<Channel>(candidates.size)
        val iterator = candidates.entries.iterator()
        val context = currentCoroutineContext()
        while (iterator.hasNext()) {
            context.ensureActive()
            val (ch, candidate) = iterator.next()
            iterator.remove() // Release the input metadata as its final channel takes its place.
            val c = candidate.metadata
            if (c?.isNsfw == true || c?.closed != null) continue
            val key = WatchKey.channel("iptv", ch)
            val existing = streams[key]
            if (existing != null) {
                // Very long ids can share a room key. Keep every playable URL for that key.
                streams[key] = existing + candidate.streams
                continue
            }
            val rows = candidate.streams
            streams[key] = rows
            val languages = candidate.languages.takeIf { haveFeeds } ?: c?.languages.orEmpty()
            channels.add(Channel(key, id, c?.name ?: candidate.title ?: ch, logoUrl = candidate.logo.takeIf { haveLogos } ?: c?.logo,
                categories = c?.categories?.map { it.replaceFirstChar(Char::titlecase) }?.ifEmpty { null } ?: GENERAL,
                countries = listOfNotNull(c?.country?.lowercase()),
                languages = if (languages.isEmpty()) emptyList() else languages.map { it.lowercase() },
                epgId = ch.takeIf { c != null }, tvgId = ch.takeIf { c != null },
                labels = if (rows.all { it.labels.isEmpty() }) emptyList() else rows.flatMap { it.labels }.distinct(),
                maxHeight = rows.maxOf { it.quality?.let { label -> StreamGuess.height(label) } ?: 0 }))
        }
        channels.sortWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        val hashes = streams.mapValues { (_, copies) ->
            if (copies.size == 1) setOf(channelUrlHash(copies.first().url)) else copies.mapTo(mutableSetOf()) { channelUrlHash(it.url) }
        }
        context.ensureActive()
        Snapshot(System.currentTimeMillis(), channels, streams, hashes).also { snapshot = it }
    }

    @OptIn(ExperimentalSerializationApi::class)
    private suspend fun <T> scan(name: String, ttlMs: Long, item: KSerializer<T>, accept: (T) -> Unit) {
        val context = currentCoroutineContext()
        http.stream("$apiBase/$name.json", mapOf("Accept" to "application/json"), ttlMs = ttlMs) { input ->
            for (record in http.json.decodeToSequence(input, item)) {
                context.ensureActive()
                accept(record)
            }
        }
    }

    private suspend fun <T> optional(name: String, item: KSerializer<T>, accept: (T) -> Unit): Boolean = try {
        scan(name, WatchHttp.DAY, item, accept)
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) { false }

    override suspend fun channels(): List<Channel> = load().channels

    override suspend fun streams(target: PlayTarget): List<Stream> {
        if (target !is PlayTarget.Live) return emptyList()
        return load().streams[target.channel.key].orEmpty().map { r ->
            val headers = buildMap { r.userAgent?.let { put("User-Agent", it) }; r.referrer?.let { put("Referer", it) } }
            Stream(StreamSource(id, displayName, badge), r.quality ?: "Live", r.labels.joinToString(" · ").ifBlank { null }, r.url,
                StreamGuess.protocol(r.url), StreamGuess.container(r.url), headers, height = r.quality?.let { StreamGuess.height(it) },
                isLive = true, isPublic = StreamGuess.isHttps(r.url) && headers.isEmpty())
        }
    }

    override suspend fun guide(channels: List<Channel>, fromMs: Long, toMs: Long): List<EpgProgramme> {
        val urls = guides()
        if (urls.isEmpty()) return regional?.programmes(channels, fromMs, toMs).orEmpty()
        val ids = channels.mapNotNull { it.epgId }.toSet()
        if (ids.isEmpty()) return emptyList()
        return urls.flatMap { url ->
            val byChannel = runCatching { guideCache.programmes(url) }.getOrNull() ?: return@flatMap emptyList()
            ids.flatMap { byChannel[it].orEmpty() }.filter { it.stopMs > fromMs && it.startMs < toMs }
        }
    }

    override suspend fun guideIds(fromMs: Long, toMs: Long): Set<String> =
        guide(load().channels, fromMs, toMs).mapTo(mutableSetOf()) { it.epgId }

    override suspend fun health(): String? = runCatching { load(); null }.getOrElse { it.message ?: "iptv-org is unreachable" }

    private companion object { val GENERAL = listOf("General") }

    // The fields of the API's lists that are read; everything else in them is skipped while decoding.
    @Serializable private class ApiChannel(
        val id: String? = null, val name: String? = null, val country: String? = null, val categories: List<String> = emptyList(),
        val languages: List<String> = emptyList(), @SerialName("is_nsfw") val isNsfw: Boolean? = null, val closed: String? = null,
        val logo: String? = null,
    )
    @Serializable private class ApiStream(
        val channel: String? = null, val title: String? = null, val url: String? = null, val quality: String? = null,
        val labels: List<String> = emptyList(), @SerialName("user_agent") val userAgent: String? = null, val referrer: String? = null,
    )
    @Serializable private class ApiFeed(val channel: String? = null, val languages: List<String> = emptyList())
    @Serializable private class ApiLogo(val channel: String? = null, val feed: String? = null, val url: String? = null)
}
