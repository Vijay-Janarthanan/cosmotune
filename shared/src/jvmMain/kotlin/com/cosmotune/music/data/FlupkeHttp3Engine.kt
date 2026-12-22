package com.cosmotune.music.data

import tech.kwik.core.QuicClientConnection
import tech.kwik.flupke.impl.Http3ClientConnectionImpl
import java.io.IOException
import java.net.Inet6Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * The desktop's [Http3Engine], on Flupke: one open connection per host, shared by every question to it. A caller that gives up only
 * stops waiting, so it never takes the connection from the others. One that has closed (YouTube does after 30 s of silence) is
 * replaced, and a question a used connection does not answer in half its time is asked once more on a new one: the network may have
 * changed under it.
 */
class FlupkeHttp3Engine internal constructor(private val open: (URI, ExecutorService) -> Line) : Http3Engine {
    constructor() : this(::openFlupke)

    /** One open connection. */
    internal interface Line {
        val alive: Boolean
        fun send(request: HttpRequest): Http3Engine.Answer
    }

    private val executor = Executors.newCachedThreadPool { task -> Thread(task, "http3").apply { isDaemon = true } }
    private val lock = Any()
    private val lines = HashMap<String, Future<Line>>()

    override fun call(url: String, headers: List<Pair<String, String>>, body: ByteArray, timeoutMs: Long, cancelled: () -> Boolean): Http3Engine.Answer {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        val request = try {
            HttpRequest.newBuilder(URI(url)).timeout(Duration.ofMillis(timeoutMs))
                .apply { headers.forEach { (name, value) -> header(name, value) } }
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).build()
        } catch (e: Exception) {
            throw IOException("not a request HTTP/3 can send", e)
        }
        val (line, used) = lineTo(request.uri())
        try {
            return ask(line, request, if (used) until - TimeUnit.MILLISECONDS.toNanos(timeoutMs / 2) else until, cancelled)
        } catch (e: IOException) {
            if (cancelled()) throw e
            synchronized(lock) { lines.remove(request.uri().authority, line) }
            if (!used) throw e
        }
        return ask(lineTo(request.uri()).first, request, until, cancelled)
    }

    /** The connection to [to]'s host, opened or being opened, and whether it was open already. */
    private fun lineTo(to: URI): Pair<Future<Line>, Boolean> = synchronized(lock) {
        val kept = lines[to.authority]
        if (kept != null && !kept.isDone) return kept to false
        if (kept != null && runCatching { kept.get().alive }.getOrDefault(false)) return kept to true
        executor.submit(Callable { open(to, executor) }).also { lines[to.authority] = it } to false
    }

    private fun ask(line: Future<Line>, request: HttpRequest, until: Long, cancelled: () -> Boolean): Http3Engine.Answer {
        val open = await(line, until, cancelled)
        return await(executor.submit(Callable { open.send(request) }), until, cancelled)
    }

    /** Never interrupts what it waits for: that would break the connection for everyone on it. */
    private fun <T> await(task: Future<T>, until: Long, cancelled: () -> Boolean): T {
        while (true) {
            try {
                return task.get(CHECK_MS, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                if (cancelled()) throw IOException("Canceled")
                if (System.nanoTime() > until) throw SocketTimeoutException("no answer over HTTP/3")
            } catch (e: ExecutionException) {
                throw e.cause as? IOException ?: IOException(e.cause)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Interrupted", e)
            }
        }
    }

    private companion object {
        const val CONNECT_MS = 2_000L
        const val CHECK_MS = 20L
        const val HTTPS_PORT = 443

        fun openFlupke(to: URI, executor: ExecutorService): Line {
            // The links YouTube answers with can be bound to the address that asked, and OkHttp, which fetches them, takes IPv6 first.
            val ipv6 = InetAddress.getAllByName(to.host).any { it is Inet6Address }
            // Kwik wants the port spelt out.
            val address = URI(to.scheme, null, to.host, if (to.port > 0) to.port else HTTPS_PORT, null, null, null)
            val quic = QuicClientConnection.newBuilder().uri(address).applicationProtocol("h3").connectTimeout(Duration.ofMillis(CONNECT_MS))
                .maxOpenPeerInitiatedUnidirectionalStreams(PEER_STREAMS).maxOpenPeerInitiatedBidirectionalStreams(0)
                .apply { if (ipv6) preferIPv6() else preferIPv4() }.build()
            val connection = Http3ClientConnectionImpl(quic, false, executor)
            connection.connect()
            return object : Line {
                override val alive: Boolean get() = quic.isConnected

                override fun send(request: HttpRequest): Http3Engine.Answer {
                    val response = connection.send(request, HttpResponse.BodyHandlers.ofByteArray())
                    return Http3Engine.Answer(response.statusCode(), response.headers().map().flatMap { (name, values) -> values.map { name to it } }, response.body())
                }
            }
        }

        /** Its control stream and the two of header compression, and room for YouTube's own extensions. */
        const val PEER_STREAMS = 10
    }
}
