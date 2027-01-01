package com.cosmotune.music.data.sources

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** A provider-supplied quiet period. No endpoint, response body or credentials. */
interface SourceRetry { val retryAtMs: Long? }

/** In-memory, bounded diagnostics. Never contains stream URLs, headers, credentials or raw exceptions. */
object AudioSourceComparisons {
    @Volatile var originalPinned: (String) -> Boolean = { false }
    enum class Status(val label: String) {
        SEARCHING("Checking recording and stream"), AVAILABLE("Stream offer resolved"), NO_MATCH("No compatible recording returned"),
        RECORDING_MISMATCH("The returned versions did not match this recording."),
        ACCESS_REQUIRED("Sign-in, verification or provider access required"),
        UNSUPPORTED("Required provider feature is not available"), QUALITY_LIMIT("No stream within the requested quality limit"),
        REQUEST_FAILED("Provider request failed"), UNAVAILABLE("Could not obtain a playable stream"), TIMEOUT("Lookup timed out"),
        PLAYBACK_FAILED("Stream could not play"),
        RATE_LIMITED("Provider asked us to slow down"), SERVICE_UNAVAILABLE("Provider service is unavailable"), CANCELLED("Lookup stopped"),
    }
    enum class Decision(val label: String) {
        QUALITY("The offer did not meet the threshold for switching quality."),
        LENGTH("The decoded duration differs from this recording."),
        DECODER("The replacement could not be opened or buffered."),
        POLICY("Automatic switching is turned off."),
        LATE("Too close to the end to switch safely."),
        VERIFYING("Checking that the replacement can play before switching."),
        RETAINED("The current stream was kept after the playback position or selection changed."),
        READY("The replacement passed verification. Waiting for the active decoder."),
    }
    data class Offer(val id: String, val name: String, val status: Status, val formats: List<StreamFormat> = emptyList(),
        val httpStatus: Int? = null, val retryAtMs: Long? = null, val decision: Decision? = null,
        val selectedByUser: Boolean = false)

    /** Record the outcome of a real selection check without exposing URLs or script messages. */
    fun explain(target: TrackMatcher.Target, id: String?, decision: Decision, expected: StreamFormat? = null,
        ticket: Ticket? = null) = synchronized(lock) {
        if (id == null) return@synchronized
        val key = ticket?.key ?: key(target)
        if (ticket != null && !isCurrent(ticket, id)) return@synchronized
        val report = reports.value[key] ?: return@synchronized
        reports.value = reports.value + (key to report.copy(offers = report.offers.map {
            if (it.id == id && it.status == Status.AVAILABLE && (expected == null || expected in it.formats))
                it.copy(decision = decision) else it
        }))
    }

    fun explanation(offer: Offer, current: Offer?, pinned: Boolean, now: Long): String = when {
        offer == current -> if (pinned || offer.selectedByUser) "Your selected original is playing." else "This source supplies the active decoder."
        (offer.status == Status.RATE_LIMITED || offer.status == Status.SERVICE_UNAVAILABLE) && offer.retryAtMs != null -> {
            val remaining = offer.retryAtMs - now
            if (remaining > 0) "Provider busy · retry in ${(remaining - 1) / 1000 + 1}s" else "Cooldown ended · ready for the next request."
        }
        offer.status != Status.AVAILABLE -> offer.status.label
        pinned -> "Your manual choice takes priority over automatic upgrades."
        offer.decision != null -> offer.decision.label
        current != null -> "The active decoder kept the current source."
        else -> "Offer available · this copy has not been confirmed by the active decoder."
    }
    data class Report(val offers: List<Offer> = emptyList())
    class Ticket internal constructor(val key: String, val sourceId: String, val generation: Long) {
        @Volatile var sawCandidates = false
    }
    private val lock = Any()
    private var generation = 0L
    private val tickets = mutableMapOf<Pair<String, String>, Long>()
    private val reports = MutableStateFlow<Map<String, Report>>(emptyMap())
    val state = reports.asStateFlow()

    internal fun upgradeWaitMs(target: TrackMatcher.Target, source: String, now: Long): Long {
        val previous = state.value[key(target)]?.offers?.firstOrNull { it.id == source } ?: return 0L
        if (previous.status != Status.SERVICE_UNAVAILABLE || previous.httpStatus != 503) return 0L
        return ((previous.retryAtMs ?: return 0L) - now).coerceAtLeast(0L)
    }

    /** Only the background upgrade pass calls this. Try other providers immediately.
     * If none succeeds, spend one existing retry after the service's quiet period
     * instead of using every retry while the package is still held. */
    suspend fun <S, R : Any> upgradeWhenAvailable(
        target: TrackMatcher.Target,
        candidates: List<S>,
        sourceId: (S) -> String,
        lookup: suspend (List<S>) -> R?,
    ): R? {
        val now = System.currentTimeMillis()
        val (ready, deferred) = candidates.partition { upgradeWaitMs(target, sourceId(it), now) == 0L }
        if (ready.isNotEmpty()) lookup(ready)?.let { return it }
        if (deferred.isEmpty()) return null
        val afterLookup = System.currentTimeMillis()
        val wait = deferred.minOf { upgradeWaitMs(target, sourceId(it), afterLookup) }
        if (wait > 60_000L) return null
        if (wait > 0) kotlinx.coroutines.delay(wait + 50)
        val resume = System.currentTimeMillis()
        val eligible = deferred.filter { upgradeWaitMs(target, sourceId(it), resume) == 0L }
        return if (eligible.isEmpty()) null else lookup(eligible)
    }
    private fun isCurrent(ticket: Ticket, id: String) =
        ticket.sourceId == id && tickets[ticket.key to id] == ticket.generation

    /** Native YouTube and a YouTube provider package can share a display name but are different sources. */
    fun playingOffer(report: Report?, sourceId: String?, sourceName: String?): Offer? {
        val offers = report?.offers.orEmpty()
        if (!sourceId.isNullOrBlank()) return offers.firstOrNull { it.id == sourceId }
        return offers.filter { it.id == sourceName || it.name == sourceName }.singleOrNull()
    }

    fun key(target: TrackMatcher.Target): String = listOf(target.title, target.artist, target.album.orEmpty(),
        target.isExplicit?.toString().orEmpty(), target.isVideo.toString(), TrackMatcher.normalizeIsrc(target.recordingIsrc).orEmpty()).joinToString("\u001f") {
        it.trim().lowercase(Locale.ROOT).take(2_000)
    }

    fun start(target: TrackMatcher.Target, sourceId: String, sourceName: String, selectedByUser: Boolean = false): Ticket = synchronized(lock) {
        val key = key(target)
        val ticket = Ticket(key, sourceId.take(200), ++generation)
        tickets[key to ticket.sourceId] = ticket.generation
        val previous = reports.value[key]?.offers.orEmpty().filterNot { it.id == ticket.sourceId }
        val label = sourceName.takeUnless { sensitive.containsMatchIn(it) }?.take(200) ?: "Configured source"
        val report = Report((previous + Offer(ticket.sourceId, label, Status.SEARCHING, selectedByUser = selectedByUser)).takeLast(100))
        val next = reports.value.toMutableMap().apply { remove(key); put(key, report) }.entries.toList().takeLast(12).associate { it.toPair() }
        reports.value = next
        tickets.keys.removeAll { it.first !in next || it.first == key && report.offers.none { offer -> offer.id == it.second } }
        ticket
    }

    fun failed(ticket: Ticket, error: Throwable) {
        val message = error.message.orEmpty().lowercase(Locale.ROOT)
        val httpStatus = Regex("\\bhttp\\s+(\\d{3})\\b").find(message)?.groupValues?.get(1)?.toIntOrNull()
            ?.takeIf { it in 400..599 }
        val status = when {
            httpStatus == 429 -> Status.RATE_LIMITED
            httpStatus == 408 || httpStatus == 504 || error is java.net.SocketTimeoutException -> Status.TIMEOUT
            httpStatus != null && httpStatus >= 500 || httpStatus == 400 && "(upstream_failure)" in message -> Status.SERVICE_UNAVAILABLE
            error is SourceRetry && error.retryAtMs != null -> Status.SERVICE_UNAVAILABLE
            Regex("sign.?in|auth|verif|\\b40[13]\\b|token|session").containsMatchIn(message) -> Status.ACCESS_REQUIRED
            Regex("manifest-aware|ffmpeg|runtime features|native_processing_required|unsupported|not supported|does not expose").containsMatchIn(message) -> Status.UNSUPPORTED
            Regex("bitrate limit|requested bitrate|quality within|capped audio").containsMatchIn(message) -> Status.QUALITY_LIMIT
            else -> Status.REQUEST_FAILED
        }
        finish(ticket, status, httpStatus = httpStatus, retryAtMs = (error as? SourceRetry)?.retryAtMs)
    }

    fun playbackFailed(target: TrackMatcher.Target, sourceId: String, ticket: Ticket? = null) = synchronized(lock) {
        val key = ticket?.key ?: key(target)
        if (ticket != null && !isCurrent(ticket, sourceId)) return@synchronized
        val report = reports.value[key] ?: return@synchronized
        if (report.offers.none { it.id == sourceId && it.status == Status.AVAILABLE }) return@synchronized
        reports.value = reports.value + (key to report.copy(offers = report.offers.map {
            if (it.id == sourceId) it.copy(status = Status.PLAYBACK_FAILED, decision = null) else it
        }))
    }

    fun finish(ticket: Ticket, status: Status, formats: List<StreamFormat> = emptyList(), httpStatus: Int? = null, retryAtMs: Long? = null) = synchronized(lock) {
        if (tickets[ticket.key to ticket.sourceId] != ticket.generation) return@synchronized
        val report = reports.value[ticket.key] ?: return@synchronized
        reports.value = reports.value + (ticket.key to report.copy(offers = report.offers.map {
            if (it.id != ticket.sourceId) it else it.copy(
                status = when {
                    status in setOf(Status.UNAVAILABLE, Status.NO_MATCH) && it.status in diagnosed -> it.status
                    status == Status.NO_MATCH && ticket.sawCandidates -> Status.RECORDING_MISMATCH
                    else -> status
                },
                decision = null,
                httpStatus = if (status == Status.AVAILABLE) null else httpStatus ?: it.httpStatus,
                retryAtMs = if (status == Status.AVAILABLE) null else retryAtMs ?: it.retryAtMs,
                formats = formats.distinct().take(4).map { format -> format.copy(
                    codec = format.codec?.takeIf { name -> name.matches(Regex("[A-Za-z0-9_./-]{1,60}")) },
                    kbps = format.kbps?.takeIf { rate -> rate in 1..100_000 },
                    sampleRateHz = format.sampleRateHz?.takeIf { rate -> rate in 1..25_000_000 },
                    bitDepth = format.bitDepth?.takeIf { depth -> depth in 1..64 }) })
        }))
    }

    private val sensitive = Regex("""(?i)://|bearer\s|(?:token|cookie|session|secret|signature|key|auth)\s*[:=]""")
    private val diagnosed = setOf(Status.ACCESS_REQUIRED, Status.UNSUPPORTED, Status.QUALITY_LIMIT, Status.REQUEST_FAILED,
        Status.TIMEOUT, Status.RATE_LIMITED, Status.SERVICE_UNAVAILABLE)
}

/** Technical offer ordering, never a claim that bitrate ranks different lossy codecs or masters. */
object StreamQualityPolicy {
    fun better(candidate: StreamFormat, current: StreamFormat?, preferAtmos: Boolean = false): Boolean {
        current ?: return true
        if (preferAtmos && candidate.isDolbyAtmos != current.isDolbyAtmos) return candidate.isDolbyAtmos
        if (candidate.isLossless != current.isLossless) return candidate.isLossless == true
        if (candidate.isLossless == true) {
            if (candidate.bitDepth != current.bitDepth) return (candidate.bitDepth ?: 0) > (current.bitDepth ?: 0)
            return (candidate.sampleRateHz ?: 0) > (current.sampleRateHz ?: 0)
        }
        // An immersive mix is different from stereo, not an automatic fidelity upgrade.
        if (family(candidate.codec) != family(current.codec)) return false
        return (candidate.kbps ?: 0) > (current.kbps ?: 0)
    }
    private fun family(codec: String?): String? = when (val name = codec?.lowercase(Locale.ROOT)?.substringAfterLast('/')) {
        "mp4", "m4a", "aac", "mp4a", "mp4a-latm" -> "aac"
        "mp3", "mpeg" -> "mp3"
        else -> name
    }
}
