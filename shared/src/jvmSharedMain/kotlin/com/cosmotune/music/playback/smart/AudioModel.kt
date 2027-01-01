package com.cosmotune.music.playback.smart

import java.io.File
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Only the fixed data files used by this release. Never accept a URL or a digest from a server. */
enum class AudioModel(val label: String, val asset: String, val bytes: Long, private val digest: String) {
    BEATS("Beat grid", "beat_this_int8.onnx", 4_533_348, "bdcaf35b25582c6d6430e5b9d05e0a87cd3b0785ca9a3a53b40d329dff35d009"),
    VOCALS("Vocal detection", "vocals_umxhq_int8.onnx", 9_054_206, "a2be987b55a29bc149d3a6ae99b08175d81f85ee292a8ea21f96c3a473bc94cb");

    companion object {
        // Isolated from account cookies, application API keys and media caches.
        private val downloads by lazy {
            OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
                .connectTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS)
                .callTimeout(2, TimeUnit.MINUTES).build()
        }
    }

    internal class Unavailable : IllegalStateException("Optional Automix model unavailable")

    private fun removed(home: File) = File(home, ".$asset.removed")

    fun verified(home: File): Boolean {
        val target = File(home, asset)
        if (!target.isFile || target.length() != bytes || removed(home).exists()) return false
        val hash = MessageDigest.getInstance("SHA-256")
        target.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        return hash.hex() == digest
    }

    /** Existing v1.0.59 extractions survive an update after verification. Never downloads on playback. */
    @Synchronized
    fun path(home: File, bundled: (() -> InputStream?)? = null): String {
        val target = File(home, asset)
        if (verified(home)) return target.absolutePath
        if (!removed(home).exists()) {
            bundled?.invoke()?.use { install(home, it) }
        }
        if (!verified(home)) throw Unavailable()
        return target.absolutePath
    }

    /** A bundled build can re-enable a removed copy without contacting GitHub. */
    @Synchronized
    fun restore(home: File, bundled: () -> InputStream?) {
        val input = bundled() ?: error("The bundled model is unavailable.")
        input.use { install(home, it) }
    }

    @Synchronized
    fun remove(home: File) {
        Files.deleteIfExists(File(home, asset).toPath())
        removed(home).writeText("disabled")
    }

    suspend fun download(home: File, allowed: () -> Boolean, progress: (Long) -> Unit) =
        downloadWith(downloads, home, allowed, progress)

    internal suspend fun downloadWith(client: Call.Factory, home: File, allowed: () -> Boolean, progress: (Long) -> Unit) =
        withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            fun checkAccess() {
                context.ensureActive()
                check(allowed()) { "Connect to Wi-Fi or allow mobile data and try again." }
            }
            checkAccess()
            val request = Request.Builder()
                .url("https://raw.githubusercontent.com/Vijay-Janarthanan/cosmotune/v1.0.59/app/src/main/assets/$asset")
                .header("Accept-Encoding", "identity").build()
            val call = client.newCall(request)
            // The IO worker owns the response until the verified file is published or discarded.
            // Cancelling the dialog closes the socket even during a blocking response read.
            suspendCancellableCoroutine<Unit> { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                continuation.resumeWith(runCatching {
                    call.execute().use { response ->
                        val length = response.body.contentLength()
                        check(response.code == 200 && (length < 0 || length == bytes)) {
                            "The model package was unavailable or the wrong size."
                        }
                        response.body.byteStream().use { input ->
                            install(home, input) { done -> checkAccess(); progress(done) }
                        }
                    }
                })
            }
        }

    /** The only path from network bytes to a model. Never overwrite a valid package on failure. */
    internal fun install(home: File, input: InputStream, progress: (Long) -> Unit = {}) {
        check(home.isDirectory || home.mkdirs())
        val partial = Files.createTempFile(home.toPath(), asset, ".partial")
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            var total = 0L
            Files.newOutputStream(partial).use { out ->
                val block = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(block)
                    if (read < 0) break
                    total += read
                    check(total <= bytes) { "Model exceeds the expected size." }
                    hash.update(block, 0, read)
                    out.write(block, 0, read)
                    progress(total)
                }
            }
            check(total == bytes && hash.hex() == digest) { "Model verification failed. Try again." }
            val destination = File(home, asset).toPath()
            synchronized(this) {
                progress(total)
                try {
                    Files.move(partial, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(partial, destination, StandardCopyOption.REPLACE_EXISTING)
                }
                Files.deleteIfExists(removed(home).toPath())
            }
        } finally { Files.deleteIfExists(partial) }
    }

    private fun MessageDigest.hex() = digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}
