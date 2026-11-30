package com.cosmotune

import java.io.File
import java.security.MessageDigest

/**
 * The check both updaters make before installing: GitHub's release assets carry a `digest` ("sha256:" and 64 hex digits), and the
 * downloaded file must hash to it. A release without a usable digest installs as before.
 */
object UpdateDigest {

    const val MISMATCH_MESSAGE = "The download didn't match, so it wasn't installed. Try again."

    private val sha256Hex = Regex("[0-9a-f]{64}")

    /** The 64-digit lowercase SHA-256 inside a release asset's [digest], or null when there is none to check against. */
    fun expected(digest: String?): String? {
        val text = digest?.trim()?.lowercase() ?: return null
        if (!text.startsWith("sha256:")) return null
        return text.removePrefix("sha256:").takeIf { sha256Hex.matches(it) }
    }

    /** The SHA-256 of [file] as 64 lowercase hex digits. */
    fun sha256Of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                md.update(buffer, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** False only when the release gives a SHA-256 [digest] and [file] does not hash to it. */
    fun matches(file: File, digest: String?): Boolean {
        val want = expected(digest) ?: return true
        return sha256Of(file) == want
    }
}
