package com.cosmotune.video.signed.web

import com.metrolist.innertubex.sabr.SabrChunk
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer

/**
 * The website streams that can be played now, each under an address of its own: `https://web-stream.cosmotune.invalid/<set>/<track>`.
 * Nothing answers there. A client that [readsWebStreams] answers such a request itself, from the [WebTrack], with byte ranges and a 403
 * once YouTube refuses the stream, so the players, downloads and song videos read it as they read any other address.
 */
object WebStreams {
    private const val HOST = "web-stream.cosmotune.invalid"
    private const val KEPT_SETS = 64
    private const val FIRST_READ = 32 * 1024

    /** What one address stands for; the track itself is made on its first read. */
    internal class Spec(
        val length: Long, val durationMs: Long, val mimeType: String, val expiresAtMs: Long?, val aheadBytes: Long, val behindBytes: Long,
        val open: (startMs: Long, otherToken: Boolean, readerMs: () -> Long) -> Flow<SabrChunk>,
    )

    private class Published(val spec: Spec) {
        private var made: WebTrack? = null
        @Synchronized fun track(): WebTrack = made
            ?: WebTrack(spec.length, spec.durationMs, scope, spec.aheadBytes, spec.behindBytes, open = spec.open).also { made = it }
        @Synchronized fun close() { made?.close() }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The sets by id, most recently read last; guarded by itself. */
    private val sets = LinkedHashMap<String, List<Published>>(16, 0.75f, true)

    /**
     * Publishes one video's tracks and returns their addresses, in order. The least recently read set makes room and is closed; a set
     * costs next to nothing until it is read and again once nobody does, so many are kept.
     */
    internal fun publish(specs: List<Spec>): List<String> {
        // Never one that was used before, in any run: song videos are kept on disk by their address.
        val id = UUID.randomUUID().toString()
        val dropped = synchronized(sets) {
            sets[id] = specs.map(::Published)
            generateSequence { if (sets.size > KEPT_SETS) sets.remove(sets.keys.first()) else null }.toList()
        }
        dropped.flatten().forEach { it.close() }
        return specs.mapIndexed { n, spec -> "https://$HOST/$id/$n?clen=${spec.length}" + (spec.expiresAtMs?.let { "&expire=${it / 1000}" } ?: "") }
    }

    fun isWebStream(url: String): Boolean = url.startsWith("https://$HOST/")

    /** Lets the client read website streams. */
    fun OkHttpClient.Builder.readsWebStreams(): OkHttpClient.Builder = apply { interceptors().add(0, interceptor) }

    private val interceptor = Interceptor { chain ->
        val request = chain.request()
        if (request.url.host != HOST) chain.proceed(request) else serve(request) { chain.call().isCanceled() }
    }

    private fun serve(request: Request, gone: () -> Boolean): Response {
        val (id, n) = request.url.pathSegments.let { it.getOrNull(0) to it.getOrNull(1)?.toIntOrNull() }
        // A set that made room is a link that stopped working: the player asks for a fresh one.
        val published = synchronized(sets) { sets[id] }?.getOrNull(n ?: -1) ?: return answer(request, 403)
        val length = published.spec.length
        val range = Regex("bytes=(\\d+)-(\\d*)").matchEntire(request.header("Range").orEmpty().trim())
        val start = range?.groupValues?.get(1)?.toLongOrNull() ?: 0
        val end = minOf(range?.groupValues?.get(2)?.toLongOrNull() ?: Long.MAX_VALUE, length - 1)
        if (start > end) return answer(request, 416).newBuilder().header("Content-Range", "bytes */$length").build()
        val track = published.track()
        // The first bytes are waited for here, so a refusal is still answered as one.
        val first = ByteArray(minOf(FIRST_READ.toLong(), end - start + 1).toInt())
        val got = try {
            track.read(start, first, 0, first.size, gone)
        } catch (_: WebStreamRefused) {
            return answer(request, 403)
        }
        val body = Body(track, start + got, end, Buffer().write(first, 0, got), gone) { synchronized(sets) { sets[id] } }.buffer()
        return answer(request, if (range == null) 200 else 206).newBuilder()
            .header("Accept-Ranges", "bytes").header("Content-Length", (end - start + 1).toString()).header("Content-Type", published.spec.mimeType)
            .apply { if (range != null) header("Content-Range", "bytes $start-$end/$length") }
            .body(body.asResponseBody(published.spec.mimeType.toMediaTypeOrNull(), end - start + 1)).build()
    }

    private fun answer(request: Request, code: Int) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code)
        .message(if (code == 403) "Refused" else "Website stream").body(ByteArray(0).toResponseBody()).build()

    /** The rest of an answer, read from the track as it is asked for. */
    private class Body(
        private val track: WebTrack, private var position: Long, private val end: Long, private val first: Buffer, private val gone: () -> Boolean,
        private val used: () -> Unit,
    ) : Source {
        private val chunk = ByteArray(64 * 1024)
        @Volatile private var closed = false

        override fun read(sink: Buffer, byteCount: Long): Long {
            if (closed) throw IOException("closed")
            if (first.size > 0) return first.read(sink, byteCount)
            if (position > end) return -1
            used()
            val n = track.read(position, chunk, 0, minOf(byteCount, chunk.size.toLong(), end - position + 1).toInt()) { closed || gone() }
            if (n < 0) return -1
            sink.write(chunk, 0, n)
            position += n
            return n.toLong()
        }

        override fun timeout(): Timeout = Timeout.NONE
        override fun close() { closed = true }
    }
}
