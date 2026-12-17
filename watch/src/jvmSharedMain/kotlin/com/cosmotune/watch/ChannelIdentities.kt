package com.cosmotune.watch

import com.cosmotune.watch.model.WatchKey
import java.security.MessageDigest

/** Only exact public addresses already in the directory. Never fetch a stream just to identify it. */
interface ChannelIdentities {
    val urlHashes: Map<WatchKey, Set<Long>>
}

private val channelDigest = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }

fun channelUrlHash(url: String): Long {
    val hash = channelDigest.get().digest(url.toByteArray())
    var result = 0L
    for (i in 0..7) result = (result shl 8) or (hash[i].toLong() and 255)
    return result
}

/** A bulk schedule, used only for the "with guide" filter. Per-channel lookups must never be fanned out. */
interface ChannelGuideIndex {
    suspend fun guideIds(fromMs: Long, toMs: Long): Set<String>
}
