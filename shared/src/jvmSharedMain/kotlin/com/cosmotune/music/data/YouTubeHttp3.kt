package com.cosmotune.music.data

import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/** Sends one POST over HTTP/3 and reads its whole answer. Blocking; an [IOException] when it could not, for whatever reason. */
interface Http3Engine {
    /**
     * Ends within [timeoutMs], with a [java.net.SocketTimeoutException] when that ran out. [cancelled] turns true when nobody waits for
     * the answer any more: the call then ends with an [IOException] soon after.
     */
    fun call(url: String, headers: List<Pair<String, String>>, body: ByteArray, timeoutMs: Long, cancelled: () -> Boolean): Answer

    class Answer(val status: Int, val headers: List<Pair<String, String>>, val body: ByteArray)
}

/**
 * Asks YouTube for a video (`player`, and the `visitor_id` it is asked with) over HTTP/3, as browsers do.
 *
 * On some networks YouTube refuses the very same question over the older connection ("Sign in to confirm you're not a bot") and
 * answers it over HTTP/3. The streams themselves play over either, so only the question goes this way; a client opts in with
 * [asksYouTubeOverHttp3]. The ordinary connection answers instead when:
 *
 *  - the platform has no [engine];
 *  - a proxy (which Tor is, too) or private DNS is set: HTTP/3 would go around them;
 *  - HTTP/3 gives a redirect or a server error, or fails. When it fails and the ordinary connection answers, it is left alone for [PAUSE_MS]: at the first failure where it has not worked yet, so
 *    a network that blocks it costs one wait and not one on every video, and after [FAILURES] in a row where it has.
 */
object YouTubeHttp3 {
    internal const val PAUSE_MS = 5 * 60_000L
    internal const val ATTEMPT_MS = 3_000L
    private const val FAILURES = 2
    private const val TAG = "YouTubeHttp3"
    private val HOSTS = setOf("www.youtube.com", "music.youtube.com", "youtubei.googleapis.com")
    private val QUESTIONS = setOf("/youtubei/v1/player", "/youtubei/v1/visitor_id")

    /** Set once by each app at start; null where there is none. */
    @Volatile var engine: Http3Engine? = null
    internal var clock: () -> Long = System::currentTimeMillis

    private val lock = Any()
    private var worked = false
    private var failures = 0
    private var pausedUntil = 0L

    /** [proxy] is the client's own proxy selector; the process's default one is always asked too. */
    fun OkHttpClient.Builder.asksYouTubeOverHttp3(proxy: ProxySelector? = null): OkHttpClient.Builder = addInterceptor(Interceptor { chain ->
        val request = chain.request()
        val engine = engine
        if (engine == null || !isQuestion(request) || !isDirect(request.url, proxy) || paused()) return@Interceptor chain.proceed(request)
        // Half of a hurried caller's time at most: the ordinary connection must still get its turn.
        val limit = TimeUnit.NANOSECONDS.toMillis(chain.call().timeout().timeoutNanos())
        val attempt = if (limit > 0) minOf(ATTEMPT_MS, limit / 2) else ATTEMPT_MS
        val began = System.nanoTime()
        val answer = try {
            engine.call(request.url.toString(), headersOf(request), bytesOf(request), attempt) { chain.call().isCanceled() }
        } catch (e: Exception) {
            if (chain.call().isCanceled()) throw e as? IOException ?: IOException(e)
            // Counted only once the ordinary connection has answered: with no network at all, HTTP/3 is not what is wrong.
            return@Interceptor chain.proceed(request).also { failed(e, hurried = attempt < ATTEMPT_MS && e is SocketTimeoutException) }
        }
        if (answer.status >= 500 || answer.status in 300..399) return@Interceptor chain.proceed(request)
        synchronized(lock) { worked = true; failures = 0 }
        TrackLog.d(TAG, "${request.url.encodedPath.substringAfterLast('/')} answered ${answer.status} over HTTP/3 in ${TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began)}ms")
        responseOf(request, answer)
    })

    private fun isQuestion(request: Request): Boolean =
        request.isHttps && request.method == "POST" && request.url.host in HOSTS && request.url.encodedPath in QUESTIONS

    private fun isDirect(url: HttpUrl, own: ProxySelector?): Boolean {
        if (PrivateDnsResolver.choice != PrivateDns.OFF) return false
        val uri = url.toUri()
        return listOfNotNull(own, ProxySelector.getDefault()).all { selector ->
            runCatching { selector.select(uri).all { it.type() == Proxy.Type.DIRECT } }.getOrDefault(false)
        }
    }

    private fun paused(): Boolean = synchronized(lock) { clock() < pausedUntil }

    private fun failed(e: Exception, hurried: Boolean) {
        val pausing = synchronized(lock) {
            if (++failures < if (worked || hurried) FAILURES else 1) false else {
                worked = false
                failures = 0
                pausedUntil = clock() + PAUSE_MS
                true
            }
        }
        TrackLog.w(TAG, "HTTP/3 failed (${e.javaClass.simpleName})" + if (pausing) "; not tried for ${PAUSE_MS / 60_000} minutes" else "")
    }

    /** What OkHttp would have sent, less what the connection writes for itself. */
    private fun headersOf(request: Request): List<Pair<String, String>> = buildList {
        request.headers.forEach { (name, value) -> if (name.lowercase() !in CONNECTION_HEADERS) add(name to value) }
        if (request.header("Content-Type") == null) request.body?.contentType()?.let { add("Content-Type" to it.toString()) }
        if (request.header("User-Agent") == null) add("User-Agent" to "okhttp/${okhttp3.OkHttp.VERSION}")
    }

    private val CONNECTION_HEADERS = setOf("host", "connection", "content-length", "transfer-encoding", "expect", "upgrade", "accept-encoding")

    private fun bytesOf(request: Request): ByteArray = Buffer().also { request.body?.writeTo(it) }.readByteArray()

    private fun responseOf(request: Request, answer: Http3Engine.Answer): Response {
        val headers = Headers.Builder().apply {
            answer.headers.forEach { (name, value) -> if (!name.startsWith(":") && !name.equals("content-length", true)) addUnsafeNonAscii(name, value) }
        }.build()
        return Response.Builder().request(request).protocol(Protocol.HTTP_3).code(answer.status).message("").headers(headers)
            .body(answer.body.toResponseBody(headers["Content-Type"]?.toMediaTypeOrNull())).build()
    }

    internal fun reset() {
        engine = null
        clock = System::currentTimeMillis
        synchronized(lock) { worked = false; failures = 0; pausedUntil = 0 }
    }
}
