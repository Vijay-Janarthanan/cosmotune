package com.cosmotune.watch.plugins.iptv

import com.cosmotune.watch.http.WatchHttp
import com.cosmotune.watch.model.Channel
import com.cosmotune.watch.model.EpgProgramme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Public XMLTV listings for the viewer's region. A playlist's own XMLTV or configured guide takes precedence.
 * epg.pw uses opaque numeric ids, so match exact, unambiguous display names within the country, never substrings.
 * Do not turn a missing listing or an offline guide into a channel outage.
 */
class RegionalGuide(
    private val http: WatchHttp,
    private val base: String,
    private val region: () -> String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private class Index(val country: String, val expires: Long, val byName: Map<String, List<EpgProgramme>>)
    private var cached: Index? = null

    suspend fun programmes(channels: List<Channel>, fromMs: Long, toMs: Long): List<EpgProgramme> {
        val country = region().lowercase().let { if (it == "uk") "gb" else it }
        if (base.isBlank() || country !in available) return emptyList()
        val local = channels.filter { it.epgId != null && it.countries.any { id -> id == country || (country == "gb" && id == "uk") } }
        if (local.isEmpty()) return emptyList()
        val index = index(country)
        return local.flatMap { c ->
            val key = nameKey(c.name)
            val guide = index.byName[key] ?: index.byName[key.removeSuffix("hd")]
            guide.orEmpty().filter { it.startMs < toMs && it.stopMs > fromMs }.map { it.copy(epgId = requireNotNull(c.epgId)) }
        }
    }

    private suspend fun index(country: String): Index = lock.withLock {
        val t = now()
        val previous = cached?.takeIf { it.country == country }
        previous?.takeIf { it.expires > t }?.let { return it }
        val next = try {
            val url = base.trimEnd('/') + "/epg_" + country.uppercase() + ".xml.gz"
            val rows = http.stream(url, ttlMs = TTL, maxBytes = 16L shl 20) { input ->
                XmltvParser.parse(BoundedXml(input), t - 2 * WatchHttp.HOUR, t + 10 * WatchHttp.HOUR, maxProgrammes = 35_000)
            }
            val programmes = rows.programmes.filter { it.stopMs > it.startMs }.groupBy { it.epgId }
            val names = rows.channels.flatMap { c -> c.names.map { nameKey(it) to c.id } }
                .filter { it.first.isNotEmpty() && it.second in programmes }.distinct()
            val byName = names.groupBy({ it.first }, { it.second }).mapNotNull { (name, ids) ->
                val id = ids.singleOrNull() ?: return@mapNotNull null
                name to programmes.getValue(id).sortedBy { it.startMs }
            }.toMap()
            Index(country, t + TTL, byName)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Index(country, t + 10 * 60_000L, previous?.byName.orEmpty())
        }
        cached = next
        next
    }

    private class BoundedXml(input: InputStream) : FilterInputStream(input) {
        private var left = 64L shl 20
        private fun count(n: Int) {
            if (n > 0 && (left - n) < 0L) throw IOException("Regional guide too large")
            if (n > 0) left -= n
        }
        override fun read() = super.read().also { if (it >= 0) count(1) }
        override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, len).also(::count)
    }

    private companion object {
        const val TTL = 3 * WatchHttp.HOUR
        val available = setOf("au", "br", "ca", "cn", "de", "fr", "gb", "hk", "id", "in", "jp", "my", "nz",
            "ph", "ru", "sg", "tw", "us")
        fun nameKey(s: String) = com.cosmotune.watch.ChannelMerge.nameKey(s)
    }
}
