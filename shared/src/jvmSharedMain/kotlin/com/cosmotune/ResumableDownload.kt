package com.cosmotune

import java.io.File
import java.io.FileOutputStream
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * An update file fetched into `<target>.part` and renamed to [target] once whole. A part left by a dropped connection or a
 * cancel is continued with a `Range` request next time; a server that answers the whole file instead starts the part over.
 */
object ResumableDownload {
    /**
     * Fetches [url] into [target], reporting the share done (0 to 1) through [progress] when the size is known. Returns [target]
     * when the file is whole, or null when [cancelled] said to stop (the part is kept). Throws on an HTTP or I/O failure.
     */
    fun fetch(http: OkHttpClient, url: String, target: File, progress: (Float) -> Unit, cancelled: () -> Boolean): File? {
        val part = File(target.parentFile, target.name + ".part")
        val have = part.takeIf { it.isFile }?.length() ?: 0L
        val request = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        http.newCall(request).execute().use { response ->
            if (response.code == 416 && have > 0) {
                // Nothing is left past the part: it is the whole file, saved before the app could rename it. The caller's
                // digest check still judges it; a wrong one is deleted there and fetched again from the start.
                check(part.renameTo(target)) { "Download failed: could not finish the file" }
                return target
            }
            check(response.isSuccessful) { "Download failed: HTTP ${response.code}" }
            val resuming = response.code == 206 && have > 0
            val body = response.body ?: error("Empty download body")
            val total = body.contentLength().takeIf { it > 0 }?.let { if (resuming) it + have else it }
            var done = if (resuming) have else 0L
            body.byteStream().use { input ->
                FileOutputStream(part, resuming).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled()) return null
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        done += read
                        total?.let { progress((done.toFloat() / it).coerceIn(0f, 1f)) }
                    }
                }
            }
        }
        target.delete()
        check(part.renameTo(target)) { "Download failed: could not finish the file" }
        return target
    }
}
