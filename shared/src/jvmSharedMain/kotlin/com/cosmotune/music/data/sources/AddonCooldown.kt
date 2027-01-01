package com.cosmotune.music.data.sources

import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Rebuilding a client or clearing its search cache must not shorten a server's requested quiet period. */
class AddonCooldown private constructor(private val endpoint: String?, private val now: () -> Long) {
    constructor(now: () -> Long = System::currentTimeMillis) : this(null, now)

    companion object {
        // Only keep active deadlines. A configured URL can contain a token, so don't retain it here.
        private val active = mutableMapOf<String, Long>()
        fun forEndpoint(normalizedBase: String): AddonCooldown {
            val key = java.security.MessageDigest.getInstance("SHA-256").digest(normalizedBase.toByteArray())
                .toString(Charsets.ISO_8859_1)
            return AddonCooldown(key, System::currentTimeMillis)
        }
    }
    private var localDeadline = 0L
    private var deadline: Long
        get() = if (endpoint == null) localDeadline else active[endpoint] ?: 0L
        set(value) {
            if (endpoint == null) localDeadline = value
            else if (value == 0L) active.remove(endpoint)
            else active[endpoint] = value
        }

    fun checkReady() = synchronized(active) {
        val until = deadline
        if (until > now()) throw AddonRateLimited(until)
        if (until != 0L) deadline = 0L
    }

    /** Only an explicit Retry-After of zero allows one immediate retry. */
    fun refused(header: String?, alreadyRetried: Boolean): Unit = synchronized(active) {
        val time = now()
        if (endpoint != null) active.entries.removeAll { it.value <= time }
        val value = header?.trim()
        val seconds = value?.toLongOrNull()?.takeIf { it >= 0 }
        if (seconds == 0L && !alreadyRetried && deadline <= time) return@synchronized
        val until = if (seconds != null) time + seconds.coerceAtMost((Long.MAX_VALUE - time) / 1000L) * 1000L
        else value?.let { runCatching {
            ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        }.getOrNull() }
        deadline = maxOf(deadline, until?.takeIf { it > time } ?: (time + 30_000))
        throw AddonRateLimited(deadline)
    }

    fun clear() = synchronized(active) { deadline = 0L }
}

class AddonRateLimited(override val retryAtMs: Long) : java.io.IOException("HTTP 429 · Provider is temporarily busy"), SourceRetry
