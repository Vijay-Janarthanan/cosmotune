package com.cosmotune.video.source.newpipe

import com.cosmotune.video.account.YoutubeFeedParser
import com.cosmotune.video.account.obj
import com.cosmotune.video.account.str
import kotlinx.serialization.json.*

/** Bridge the new Shorts counter to the field read by stable NewPipeExtractor 0.27.1.
 * Remove once the extractor release contains TeamNewPipe/NewPipeExtractor@f2db882f. */
internal object ShortsOverlay {
    fun legacy(body: String): String {
        if ("shortsLockupViewModel" !in body || "\"secondRow\"" !in body || body.length > 4_194_304) return body
        return try {
            val root = Json.parseToJsonElement(body)
            val patched = adapt(root, 0)
            if (patched === root) body else patched.toString()
        } catch (_: IllegalArgumentException) {
            body
        }
    }

    private fun adapt(value: JsonElement, depth: Int): JsonElement {
        if (depth > 64) return value
        return when (value) {
            is JsonObject -> {
                val row = value.obj("shortsLockupViewModel")
                val overlay = row.obj("overlayMetadata")
                val count = YoutubeFeedParser.shortViews(overlay)
                if (row != null && overlay != null && !count.isNullOrBlank() && count != overlay.obj("secondaryText").str("content")) {
                    val secondary = buildJsonObject { put("content", count) }
                    val updated = JsonObject(row + ("overlayMetadata" to JsonObject(overlay + ("secondaryText" to secondary))))
                    return JsonObject(value + ("shortsLockupViewModel" to updated))
                }
                var copy: MutableMap<String, JsonElement>? = null
                for ((key, child) in value) {
                    val patched = adapt(child, depth + 1)
                    if (patched !== child) {
                        if (copy == null) copy = value.toMutableMap()
                        copy[key] = patched
                    }
                }
                copy?.let(::JsonObject) ?: value
            }
            is JsonArray -> {
                var copy: MutableList<JsonElement>? = null
                for (index in value.indices) {
                    val patched = adapt(value[index], depth + 1)
                    if (patched !== value[index]) {
                        if (copy == null) copy = value.toMutableList()
                        copy[index] = patched
                    }
                }
                copy?.let(::JsonArray) ?: value
            }
            else -> value
        }
    }
}
