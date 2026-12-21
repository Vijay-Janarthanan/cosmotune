package com.cosmotune.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI

/**
 * One-time transfer or an explicitly remembered nearby TV. The scanner accepts a dedicated library
 * code only. The network destination and key use the same restrictions as phone sign-in.
 * No account session, provider URL or local path is part of this protocol.
 */
object TvLibrarySync {
    private const val PREFIX = "cosmotune://tv-sync?"
    private val publicId = Regex("[A-Za-z0-9_-]{11}")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    class Pairing internal constructor(internal val endpoint: PhoneSignIn.Link, val automatic: Boolean) {
        val check: String get() = endpoint.code.takeLast(6)
        val host: String get() = endpoint.computer
    }
    fun parse(value: String): Pairing? {
        if (!value.startsWith(PREFIX) || value.length > 256 || '#' in value) return null
        val link = PhoneSignIn.Link.parse("cosmotune://signin?" + value.removePrefix(PREFIX)) ?: return null
        if (link.code.length != 24 || link.key.length != 43 || !link.origin.matches(Regex("""http://[0-9.]+:[0-9]+"""))) return null
        if (runCatching { PhoneSignIn.keyOf(link.key).encoded.size }.getOrNull() != 32) return null
        return Pairing(link, value.substringAfter('?').split('&').count { it == "auto=1" } == 1)
    }

    /** Stored in the Android encrypted preferences only. This cannot be scanned as a pairing code. */
    class Device internal constructor(internal val origin: String, internal val key: String) {
        fun pack() = "$origin#$key"
    }

    fun restore(value: String): Device? {
        if (value.length > 150) return null
        val origin = value.substringBefore('#')
        val secret = value.substringAfter('#', "")
        if (!origin.matches(Regex("""http://[0-9.]+:[0-9]+""")) || !secret.matches(Regex("[A-Za-z0-9_-]{43}"))) return null
        val link = parse("${PREFIX}to=$origin&c=${"a".repeat(24)}&k=$secret") ?: return null
        return Device(link.endpoint.origin, secret)
    }

    @Serializable data class Video(
        val id: String, val title: String, val subtitle: String = "",
        val position: Int = 0, val total: Int = 0, val saved: Boolean = false,
    )
    @Serializable data class Shelf(val name: String, val videos: List<Video>)
    @Serializable private data class Packet(
        val type: String, val code: String, val library: Shelf? = null,
        val deviceKey: String? = null, val challenge: String? = null,
    )

    private fun Shelf.checked(): Shelf {
        require(name.length <= 70 && videos.size <= 120)
        for (video in videos) {
            require(video.id.matches(publicId) && video.title.isNotBlank() && video.title.length <= 150 && video.subtitle.length <= 100)
            require(video.position in 0..604800 && video.total in 0..604800)
        }
        return copy(videos = videos.distinctBy { it.id })
    }

    suspend fun exchange(pair: Pairing, toTv: Shelf): Shelf = withContext(Dispatchers.IO) {
        val link = pair.endpoint
        val reply = post(link.origin, link.code, link.key, Packet("phone-library-v1", link.code, toTv.checked()), "tv-library-v1")
        checkNotNull(reply.library).checked()
    }

    suspend fun connect(pair: Pairing, toTv: Shelf): Pair<Shelf, Device> = withContext(Dispatchers.IO) {
        require(pair.automatic)
        val link = pair.endpoint
        val reply = post(link.origin, link.code, link.key, Packet("phone-link-v1", link.code, toTv.checked()), "tv-link-v1")
        val device = checkNotNull(restore("${link.origin}#${reply.deviceKey}"))
        check(device.key != link.key)
        checkNotNull(reply.library).checked() to device
    }

    suspend fun sync(device: Device, toTv: Shelf): Shelf = withContext(Dispatchers.IO) {
        // Authenticate the TV at the remembered address before sharing any library data.
        val nonce = PhoneSignIn.textOf(PhoneSignIn.newKey()).take(24)
        val hello = post(device.origin, "sync", device.key, Packet("phone-hello-v1", nonce), "tv-hello-v1")
        ensureActive()
        val challenge = checkNotNull(hello.challenge)
        check(challenge.matches(Regex("[A-Za-z0-9_-]{24}")))
        val update = Packet("phone-sync-v1", challenge, toTv.checked())
        checkNotNull(post(device.origin, "sync", device.key, update, "tv-sync-v1").library).checked()
    }

    private fun post(origin: String, route: String, secret: String, packet: Packet, expected: String): Packet {
        val key = PhoneSignIn.keyOf(secret)
        val payload = PhoneSignIn.seal(key, json.encodeToString(Packet.serializer(), packet)).toByteArray(Charsets.US_ASCII)
        require(payload.size <= 196608)
        val http = URI("$origin/library/$route").toURL().openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection
        try {
            http.instanceFollowRedirects = false
            http.connectTimeout = 6000
            http.readTimeout = 8000
            http.useCaches = false
            http.requestMethod = "POST"
            http.doOutput = true
            http.setRequestProperty("Content-Type", "text/plain")
            http.setFixedLengthStreamingMode(payload.size)
            http.outputStream.use { it.write(payload) }
            check(http.responseCode == 200)
            val reply = ByteArrayOutputStream()
            http.inputStream.use { source ->
                val bytes = ByteArray(4096)
                while (true) {
                    val count = source.read(bytes)
                    if (count < 0) break
                    require(count + reply.size() <= 196608)
                    reply.write(bytes, 0, count)
                }
            }
            val plain = checkNotNull(PhoneSignIn.open(key, reply.toString("US-ASCII")))
            val response = json.decodeFromString(Packet.serializer(), plain)
            check(response.type == expected && response.code == packet.code)
            return response
        } finally {
            http.disconnect()
        }
    }
}
