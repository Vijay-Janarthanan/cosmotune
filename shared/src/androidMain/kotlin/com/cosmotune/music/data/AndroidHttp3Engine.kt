package com.cosmotune.music.data

import android.annotation.TargetApi
import android.content.Context
import android.net.http.HttpEngine
import android.net.http.HttpException
import android.net.http.UploadDataProvider
import android.net.http.UploadDataSink
import android.net.http.UrlRequest
import android.net.http.UrlResponseInfo
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * The phone's and the TV's [Http3Engine], on the HTTP stack Android has carried since version 14; older ones have none and keep the
 * ordinary connection. It keeps no cookies and no cache of its own.
 */
@TargetApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class AndroidHttp3Engine private constructor(context: Context) : Http3Engine {
    private val executor = Executors.newCachedThreadPool { task -> Thread(task, "http3").apply { isDaemon = true } }
    private val engine by lazy {
        HttpEngine.Builder(context.applicationContext).setEnableQuic(true).setEnableHttp2(true).setEnableBrotli(false)
            .setEnableHttpCache(HttpEngine.Builder.HTTP_CACHE_DISABLED, 0)
            .apply { HOSTS.forEach { addQuicHint(it, 443, 443) } }.build()
    }

    override fun call(url: String, headers: List<Pair<String, String>>, body: ByteArray, timeoutMs: Long, cancelled: () -> Boolean): Http3Engine.Answer {
        val until = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        // The stack may answer the first question over the older connection while HTTP/3 is still being opened; the next one gets it.
        return ask(url, headers, body, until, cancelled) ?: ask(url, headers, body, until, cancelled) ?: throw IOException("answered, but not over HTTP/3")
    }

    /** Null when the answer did not come over HTTP/3. */
    private fun ask(url: String, headers: List<Pair<String, String>>, body: ByteArray, until: Long, cancelled: () -> Boolean): Http3Engine.Answer? {
        val done = CompletableFuture<Http3Engine.Answer?>()
        val request = try {
            engine.newUrlRequestBuilder(url, executor, Reader(done)).setHttpMethod("POST")
                .apply { headers.forEach { (name, value) -> addHeader(name, value) } }
                .setUploadDataProvider(Upload(body), executor).build().also { it.start() }
        } catch (e: RuntimeException) {
            throw IOException("not a request HTTP/3 can send", e)
        }
        while (true) {
            try {
                return done.get(CHECK_MS, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                val gone = cancelled()
                if (gone || System.nanoTime() > until) {
                    request.cancel()
                    throw if (gone) IOException("Canceled") else SocketTimeoutException("no answer over HTTP/3")
                }
            } catch (e: ExecutionException) {
                throw e.cause as? IOException ?: IOException(e.cause)
            } catch (e: InterruptedException) {
                request.cancel()
                Thread.currentThread().interrupt()
                throw IOException("Interrupted", e)
            }
        }
    }

    private class Reader(private val done: CompletableFuture<Http3Engine.Answer?>) : UrlRequest.Callback {
        private val bytes = ByteArrayOutputStream()

        override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) = request.cancel()

        override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) = request.read(ByteBuffer.allocateDirect(64 * 1024))

        override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, byteBuffer: ByteBuffer) {
            byteBuffer.flip()
            ByteArray(byteBuffer.remaining()).also { byteBuffer.get(it); bytes.write(it) }
            byteBuffer.clear()
            request.read(byteBuffer)
        }

        // The stack has already unpacked the body, so its encoding is not passed on.
        override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
            if (!info.negotiatedProtocol.startsWith("h3")) {
                done.complete(null)
                return
            }
            done.complete(Http3Engine.Answer(info.httpStatusCode, info.headers.asList.map { it.key to it.value }.filterNot { it.first.equals("content-encoding", true) }, bytes.toByteArray()))
        }

        override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: HttpException) {
            done.completeExceptionally(error)
        }

        override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
            done.completeExceptionally(IOException("Canceled"))
        }
    }

    private class Upload(private val body: ByteArray) : UploadDataProvider() {
        private var at = 0

        override fun getLength(): Long = body.size.toLong()

        override fun read(sink: UploadDataSink, byteBuffer: ByteBuffer) {
            val count = minOf(byteBuffer.remaining(), body.size - at)
            byteBuffer.put(body, at, count)
            at += count
            sink.onReadSucceeded(false)
        }

        override fun rewind(sink: UploadDataSink) {
            at = 0
            sink.onRewindSucceeded()
        }
    }

    companion object {
        private const val CHECK_MS = 50L
        private val HOSTS = listOf("www.youtube.com", "music.youtube.com", "youtubei.googleapis.com")

        /** The engine of this device, or null before Android 14. */
        fun orNull(context: Context): Http3Engine? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) AndroidHttp3Engine(context) else null
    }
}
