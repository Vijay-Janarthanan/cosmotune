package com.cosmotune.providers

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Keep source-qualified IDs in the library. The reviewed download functions expect native IDs. */
internal object ProviderTrackRequest {
    private val decimal = Regex("[1-9][0-9]{0,18}")
    private fun prefix(name: String) = when (name) {
        "qobuz-web" -> "qobuz"
        "tidal-web" -> "tidal"
        else -> name
    }

    fun nativeId(name: String, id: String): String {
        if (name != "qobuz-web" && name != "tidal-web" && name != "deezer") return id
        return id.removePrefix(prefix(name) + ":").takeIf(decimal::matches) ?: id
    }

    /** The same reviewed package can return a bare availability ID and a qualified
     * library ID. Count failures once per recording. Custom packages own their ID rules. */
    fun retryId(packageKey: String, id: String): String {
        val name = packageKey.substringBefore('@')
        val release = MornyeCatalogue.reviewed[name] ?: return id
        return if (release.sha256 == packageKey.substringAfter('@', "")) nativeId(name, id) else id
    }

    /** An ISRC reply can be bare while getTrack returns a prefixed ID. Require the
     * provider and its own native field to confirm the same recording. */
    fun sameId(name: String, id: String, row: ProviderTrack): Boolean {
        val key = prefix(name)
        return row.provider == name && row.id == "$key:$id" &&
            row.raw["provider_id"] == JsonPrimitive(name) &&
            (row.raw[key + "_id"] as? JsonPrimitive)?.contentOrNull == id
    }

    fun quality(name: String, requested: String, options: List<ProviderQuality>, context: JsonObject?): String {
        // Tidal already consults its own raw media tags. Qobuz needs the host to
        // skip a high-resolution request on an explicitly CD-only recording.
        if (name != "qobuz-web" || requested != "HI_RES_LOSSLESS" || context == null) return requested
        val details = (context["web_metadata"] ?: context["host_track"]) as? JsonObject ?: return requested
        return if (ProviderAudioQuality.depth(ProviderCatalogue.qualityLabel(details)) == 16 &&
            options.any { it.id == "LOSSLESS" }) "LOSSLESS" else requested
    }
}
