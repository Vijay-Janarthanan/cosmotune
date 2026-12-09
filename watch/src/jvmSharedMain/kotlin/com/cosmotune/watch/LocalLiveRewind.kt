package com.cosmotune.watch

import com.cosmotune.watch.model.Stream
import kotlinx.coroutines.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.buffer
import okio.source
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

/**
 * A local HLS sliding window for public, clear MPEG-TS. Each segment is fetched once and played
 * from the same bounded cache. The loopback endpoint only serves segments received in this session.
 */
internal class LocalLiveRewind private constructor(
    private val client: OkHttpClient,
    private val upstream: HttpUrl,
    private val directory: File,
    private val initial: Playlist,
) {
    internal data class Segment(val sequence: Long, val seconds: Double, val url: HttpUrl)
    internal data class Playlist(val target: Long, val segments: List<Segment>)
    private data class Saved(val segment: Segment, val file: File, val size: Long)

    private val token = UUID.randomUUID().toString()
    private val socket = ServerSocket().apply { bind(InetSocketAddress("127.0.0.1", 0), 8) }
    private val workers = ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS, ArrayBlockingQueue(8)) { task ->
        Thread(task, "Live rewind response").apply { isDaemon = true }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val segments = ArrayDeque<Saved>()
    private var savedBytes = 0L
    private var savedSeconds = 0.0
    private var closed = false
    @Volatile private var targetSeconds = initial.target
    private val playlistRoute = "/$token/index.m3u8"
    private var activeRequest: okhttp3.Call? = null

    fun lease(): WatchPlaybackLease {
        scope.launch {
            var playlist = initial
            var misses = 0
            while (isActive) {
                targetSeconds = maxOf(targetSeconds, playlist.target)
                for (segment in playlist.segments) {
                    ensureActive()
                    if (!stash(segment)) break
                }
                delay((playlist.target * 500).coerceIn(1_000L, 8_000L))
                val next = runCatching { request(upstream) { body, url -> readPlaylist(body, url) } }.getOrNull()
                if (next != null) { playlist = next; misses = 0 }
                else if (++misses == 4) {
                    // A channel that changes to a different playlist format must reconnect direct.
                    socket.close()
                    break
                }
            }
        }
        scope.launch {
            while (isActive) {
                val connected = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching { workers.execute { connected.use { serve(it) } } }.onFailure { connected.close() }
            }
        }
        return WatchPlaybackLease("http://127.0.0.1:${socket.localPort}$playlistRoute", ::close).apply { buffered = true }
    }

    private fun stash(segment: Segment): Boolean {
        synchronized(lock) {
            if (closed || (segments.lastOrNull()?.segment?.sequence ?: Long.MIN_VALUE) >= segment.sequence) return !closed
        }
        val file = File(directory, "${segment.sequence}.ts")
        val size = runCatching {
            request(segment.url) { input, _ ->
                val first = input.read()
                require(first == 0x47) { "Only clear transport-stream segments can be buffered" }
                file.outputStream().buffered().use { output ->
                    output.write(first)
                    val buffer = ByteArray(32 * 1024)
                    var total = 1L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        require(total <= MAX_SEGMENT)
                        output.write(buffer, 0, read)
                    }
                    total
                }
            }
        }.getOrElse { file.delete(); return false }
        synchronized(lock) {
            if (closed) { file.delete(); return false }
            val last = segments.lastOrNull()?.segment?.sequence
            if (last != null && segment.sequence != last + 1) while (segments.isNotEmpty()) removeFirst()
            segments.addLast(Saved(segment, file, size))
            savedBytes += size
            savedSeconds += segment.seconds
            while (segments.size > 1 && (savedBytes > MAX_BYTES - MAX_SEGMENT || savedSeconds > MAX_SECONDS || segments.size > 180)) removeFirst()
        }
        return true
    }

    private fun removeFirst() {
        val old = segments.removeFirst()
        savedBytes -= old.size
        savedSeconds -= old.segment.seconds
        old.file.delete()
    }

    private fun <T> request(url: HttpUrl, read: (java.io.InputStream, HttpUrl) -> T): T {
        val call = client.newCall(Request.Builder().url(url).build())
        synchronized(lock) { check(!closed); activeRequest = call }
        try {
            return call.execute().use { response ->
                check(response.isSuccessful)
                read(checkNotNull(response.body).byteStream(), response.request.url)
            }
        } finally { synchronized(lock) { if (activeRequest == call) activeRequest = null } }
    }

    private fun serve(connection: java.net.Socket) {
        runCatching {
            connection.soTimeout = 4_000
            val input = connection.getInputStream().buffered()
            val request = buildString {
                repeat(1_024) {
                    val char = input.read()
                    if (char < 0 || char == '\n'.code) return@buildString
                    if (char != '\r'.code) append(char.toChar())
                }
            }.split(' ')
            val method = request.getOrNull(0)
            val route = request.getOrNull(1)
            if (method != "GET" && method != "HEAD") return
            var headerBytes = 0
            var nonEmptyLine = false
            while (headerBytes++ < 8_192) {
                when (input.read()) {
                    -1 -> return
                    '\n'.code -> { if (!nonEmptyLine) break; nonEmptyLine = false }
                    '\r'.code -> Unit
                    else -> nonEmptyLine = true
                }
            }
            if (headerBytes > 8_192) return
            val output = connection.getOutputStream()
            fun headers(status: String, type: String, length: Long) {
                output.write("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: $length\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
            }
            if (route == playlistRoute) {
                val playlist = synchronized(lock) {
                    val first = segments.firstOrNull()?.segment?.sequence ?: return@synchronized null
                    buildString {
                        append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:$targetSeconds\n#EXT-X-MEDIA-SEQUENCE:$first\n")
                        segments.forEach { entry -> append("#EXTINF:${entry.segment.seconds},\n${entry.segment.sequence}.ts\n") }
                    }.toByteArray(Charsets.UTF_8)
                }
                if (playlist == null) headers("503 Service Unavailable", "text/plain", 0L) else {
                    headers("200 OK", "application/vnd.apple.mpegurl", playlist.size.toLong())
                    if (method == "GET") output.write(playlist)
                }
            } else {
                val number = route?.takeIf { it.startsWith("/$token/") && it.endsWith(".ts") }
                    ?.removePrefix("/$token/")?.removeSuffix(".ts")?.toLongOrNull()
                val saved = synchronized(lock) {
                    segments.firstOrNull { it.segment.sequence == number }?.let { saved ->
                        runCatching { if (method == "GET") saved.file.readBytes() else ByteArray(0) }.getOrNull()?.let { it to saved.size }
                    }
                }
                if (saved == null) headers("404 Not Found", "text/plain", 0L) else {
                    headers("200 OK", "video/mp2t", saved.second)
                    if (method == "GET") output.write(saved.first)
                }
            }
            output.flush()
        }
    }

    private fun close() {
        synchronized(lock) { closed = true; activeRequest?.cancel() }
        scope.cancel()
        runCatching { socket.close() }
        // Let accepted connections close their own sockets.
        workers.shutdown()
        synchronized(lock) {
            while (segments.isNotEmpty()) removeFirst()
            if (!directory.delete()) directory.deleteOnExit()
        }
    }

    companion object {
        private const val MAX_BYTES = 96L * 1024 * 1024
        private const val MAX_SEGMENT = 8L * 1024 * 1024
        private const val MAX_SECONDS = 12 * 60

        suspend fun open(client: OkHttpClient, folder: File, stream: Stream): WatchPlaybackLease? = withContext(Dispatchers.IO) {
            if (!stream.isPublic || stream.headers.isNotEmpty()) return@withContext null
            val url = stream.url.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() } ?: return@withContext null
            val quick = client.newBuilder().followSslRedirects(false).callTimeout(5, TimeUnit.SECONDS).build()
            val response = runCatching {
                quick.newCall(Request.Builder().url(url).build()).execute().use {
                    if (!it.isSuccessful) null else {
                        val text = it.body?.byteStream()?.let(::readText) ?: return@use null
                        parse(text, it.request.url)?.let { playlist -> it.request.url to playlist }
                            ?: mediaVariant(text, it.request.url)?.let { variant ->
                                quick.newCall(Request.Builder().url(variant).build()).execute().use { selected ->
                                    if (!selected.isSuccessful) null else selected.body?.byteStream()?.let { body ->
                                        readPlaylist(body, selected.request.url)?.let { playlist -> selected.request.url to playlist }
                                    }
                                }
                            }
                    }
                }
            }.getOrNull() ?: return@withContext null
            val (mediaUrl, playlist) = response
            if (playlist.segments.size < 2) return@withContext null
            var session: LocalLiveRewind? = null
            var directory: File? = null
            try {
                check(folder.isDirectory || folder.mkdirs())
                val expiry = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
                folder.listFiles().orEmpty().filter { it.name.startsWith("session-") && it.lastModified() < expiry }
                    .forEach { old ->
                        old.listFiles().orEmpty().filter { it.name.matches(Regex("[0-9]+\\.ts")) }.forEach(File::delete)
                        old.delete()
                    }
                directory = Files.createTempDirectory(folder.toPath(), "session-").toFile()
                // Start with the penultimate segment so the first live edge loads without a large startup download.
                session = LocalLiveRewind(quick, mediaUrl, directory, playlist.copy(segments = playlist.segments.takeLast(2)))
                if (session.stash(playlist.segments[playlist.segments.lastIndex - 1])) {
                    coroutineContext.ensureActive()
                    session.lease()
                } else {
                    session.close()
                    null
                }
            } catch (cancelled: CancellationException) {
                session?.close()
                throw cancelled
            } catch (_: Exception) {
                session?.close()
                directory?.delete()
                null
            }
        }

        private fun readPlaylist(body: java.io.InputStream, url: HttpUrl): Playlist? = readText(body)?.let { parse(it, url) }

        private fun readText(body: java.io.InputStream): String? =
            body.source().use { source ->
                val buffered = source.buffer()
                if (buffered.request(256 * 1024L + 1)) return null
                buffered.readByteArray().decodeToString()
            }

        internal fun mediaVariant(text: String, url: HttpUrl): HttpUrl? {
            val lines = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
            if (lines.firstOrNull() != "#EXTM3U" || lines.any { it.startsWith("#EXT-X-SESSION-KEY:") }) return null
            val bandwidth = Regex("(?:[:,])BANDWIDTH=(\\d+)")
            return lines.zipWithNext().mapNotNull { (metadata, address) ->
                if (!metadata.startsWith("#EXT-X-STREAM-INF:") || address.startsWith('#') ||
                    metadata.contains(",AUDIO=") || metadata.contains(",VIDEO=")) return@mapNotNull null
                val rate = bandwidth.find(metadata)?.groupValues?.get(1)?.toLongOrNull()
                    ?.takeIf { it in 1..100_000_000L } ?: return@mapNotNull null
                val media = url.resolve(address)?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
                    ?: return@mapNotNull null
                media to rate
            }.minByOrNull { (_, rate) -> kotlin.math.abs(rate - 2_000_000L) }?.first
        }

        internal fun parse(text: String, url: HttpUrl): Playlist? {
            val lines = text.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
            if (lines.firstOrNull() != "#EXTM3U") return null
            val sequence = lines.firstOrNull { it.startsWith("#EXT-X-MEDIA-SEQUENCE:") }
                ?.substringAfter(':')?.toLongOrNull()?.takeIf { it in 0L..Long.MAX_VALUE - 512 } ?: return null
            val target = lines.firstOrNull { it.startsWith("#EXT-X-TARGETDURATION:") }
                ?.substringAfter(':')?.toLongOrNull()?.takeIf { it in 1..30 } ?: return null
            val segments = mutableListOf<Segment>()
            var duration: Double? = null
            for (line in lines.drop(1)) when {
                line.startsWith("#EXTINF:") -> duration = line.substringAfter(':').substringBefore(',').toDoubleOrNull()
                line.startsWith("#EXT-X-KEY:") -> if (line != "#EXT-X-KEY:METHOD=NONE") return null
                line.startsWith("#EXT-X-") -> if (line.substringBefore(':') !in supportedTags) return null
                !line.startsWith('#') -> {
                    val seconds = duration?.takeIf { it > 0 && ceil(it) <= target + 1 } ?: return null
                    val address = url.resolve(line)?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() } ?: return null
                    if (segments.size >= 250) return null
                    segments += Segment(sequence + segments.size, seconds, address)
                    duration = null
                }
            }
            return Playlist(target, segments)
        }

        private val supportedTags = setOf("#EXT-X-MEDIA-SEQUENCE", "#EXT-X-TARGETDURATION", "#EXT-X-VERSION",
            "#EXT-X-PROGRAM-DATE-TIME", "#EXT-X-INDEPENDENT-SEGMENTS", "#EXT-X-START")
    }
}
