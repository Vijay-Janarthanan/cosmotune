package com.cosmotune.music.data.innertube

import com.cosmotune.music.data.Http
import com.cosmotune.music.data.MonotonicClock
import com.cosmotune.music.data.NetworkPolicy
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/** Keep a successful playback route only on the network that served audio. No addresses are persisted. */
internal class PlaybackRouteMemory(private val clock: () -> Long = { MonotonicClock.nowMs() }) {
    private var preferred: Long? = null
    private var validUntil = 0L
    private var attempted: Long? = null
    private var retryAfter = 0L

    @Synchronized fun hasPreference() = preferred != null && clock() < validUntil

    @Synchronized fun prefersIpv4(network: Long?) =
        network != null && preferred == network && clock() < validUntil

    @Synchronized fun begin(network: Long?): Boolean {
        val now = clock()
        if (network == null || (network == attempted && now < retryAfter)) return false
        attempted = network
        retryAfter = now + 90_000L
        return true
    }

    @Synchronized fun finish(network: Long?, played: Boolean) {
        if (network == null) return
        if (played) {
            preferred = network
            validUntil = clock() + 15 * 60_000L
        } else if (preferred == network) {
            preferred = null
        }
    }
}

/** Use a separate pool so a retry cannot reuse the IPv6 connection that issued a mismatched media URL. */
object PlaybackRoutes {
    @Volatile var networkId: () -> Long? = {
        runCatching {
            NetworkInterface.getNetworkInterfaces()?.asSequence()
                ?.filter { it.isUp && !it.isLoopback }
                ?.flatMap { it.inetAddresses.asSequence() }
                ?.map { it.hashCode() }?.sorted()?.toList()?.takeIf { it.isNotEmpty() }?.hashCode()?.toLong()
        }.getOrNull()
    }

    internal val memory = PlaybackRouteMemory()

    internal fun activeNetwork(): Long? =
        if (NetworkPolicy.offline || NetworkPolicy.proxy != null) null else runCatching { networkId() }.getOrNull()

    internal fun isVideoHost(host: String): Boolean =
        host == "googlevideo.com" || host.endsWith(".googlevideo.com")

    internal fun ipv4First(host: String, addresses: List<InetAddress>): List<InetAddress> {
        if (!isVideoHost(host) && host != "youtube.com" && !host.endsWith(".youtube.com") &&
            host != "youtubei.googleapis.com") return addresses
        return addresses.filterIsInstance<Inet4Address>().ifEmpty { addresses }
    }

    internal val ipv4 by lazy {
        val base = Http.transportClient
        base.newBuilder()
            .connectionPool(ConnectionPool())
            .dns(object : Dns {
                override fun lookup(hostname: String) = ipv4First(hostname, base.dns.lookup(hostname))
            })
            .build()
    }

    internal fun mayRetry(url: String): Boolean {
        val address = url.toHttpUrlOrNull() ?: return false
        return address.isHttps && isVideoHost(address.host) &&
            address.queryParameter("ip")?.contains(':') == true
    }

    /** The resolver records the exact URL. Never send another provider through a playback trial. */
    fun clientFor(url: String): OkHttpClient =
        if (NetworkPolicy.proxy == null && url.toHttpUrlOrNull()?.host?.let(::isVideoHost) == true &&
            InnerTubeXResolver.usedIpv4(url)) ipv4 else Http.client

    val calls = object : okhttp3.Call.Factory {
        override fun newCall(request: okhttp3.Request) = clientFor(request.url.toString()).newCall(request)
    }
}
