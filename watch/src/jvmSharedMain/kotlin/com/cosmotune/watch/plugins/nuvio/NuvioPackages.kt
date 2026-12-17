package com.cosmotune.watch.plugins.nuvio

import com.cosmotune.providers.*
import com.cosmotune.music.data.NetworkPolicy
import com.cosmotune.watch.WatchScriptEntry
import com.cosmotune.watch.WatchScriptRepository
import java.io.File
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

object NuvioPackages {
    suspend fun repository(url: String): List<WatchScriptEntry> = directory(url, ::fetch).entries.filter { it.enabled }

    suspend fun directory(url: String, reader: suspend (String) -> String): WatchScriptRepository {
        val origin = scriptUri(url)
        val body = reader(origin.toString())
        require(body.toByteArray().size in 1..512_000) { "Watch repository exceeds the size limit" }
        val data = Json.parseToJsonElement(body).jsonObject
        fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
        fun JsonObject.types(vararg names: String): List<String> {
            val field = names.firstOrNull { it in this } ?: return emptyList()
            val values = when (val value = this[field]) {
                is JsonArray -> value.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                is JsonPrimitive -> value.contentOrNull?.split(',').orEmpty()
                else -> emptyList()
            }
            return values.map { it.trim().lowercase() }.filter { it.length in 1..40 }.distinct().take(32)
        }
        val scrapers = requireNotNull(data["scrapers"] as? JsonArray) { "This is not a Nuvio repository" }
        require(scrapers.size <= 300) { "This repository lists over 300 scripts" }
        val entries = scrapers.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.text("id")?.takeIf { it.matches(Regex("[A-Za-z0-9_.-]{1,100}")) } ?: return@mapNotNull null
            val enabled = item.text("enabled")?.lowercase() !in setOf("false", "0") && item.text("status")?.lowercase() != "disabled"
            val address = item.text("filename")?.let { name ->
                runCatching { scriptUri(origin.resolve(name).toString()) }.getOrNull()?.takeIf {
                    it.host.equals(origin.host, true) && it.port == origin.port && it.path.endsWith(".js") && it.toString().length <= 2048
                }
            }
            if (enabled && address == null) return@mapNotNull null
            val hashes = listOf("sha256", "sha256Hash", "fileHash", "hash", "sha-256").filter { it in item && item[it] != JsonNull }.map {
                item.text(it).orEmpty().lowercase().removePrefix("sha256:").removePrefix("sha256-").trim()
            }.distinct()
            require(hashes.size <= 1 && hashes.all { it.matches(Regex("[0-9a-f]{64}")) }) { "Invalid SHA-256 for $id" }
            WatchScriptEntry(id, item.text("name")?.take(160) ?: id, address?.toString().orEmpty(),
                description = item.text("description")?.take(500).orEmpty(), version = item.text("version")?.take(80), enabled = enabled,
                supportedTypes = item.types("supportedTypes", "types", "mediaTypes"),
                idTypes = item.types("supportedIdTypes", "supportedIDTypes", "supportedIdPrefixes", "idTypes", "idPrefixes", "idType"), sha256 = hashes.singleOrNull())
        }
        require(entries.distinctBy { it.id }.size == entries.size) { "Duplicate script IDs in this repository" }
        require(scrapers.isEmpty() || entries.isNotEmpty()) { "This repository has no valid script entries" }
        return WatchScriptRepository(origin.toString(), data.text("name")?.take(160) ?: origin.host,
            data.text("version")?.take(80), entries, data.text("id")?.take(120))
    }
    fun sha256(code: String) = MessageDigest.getInstance("SHA-256").digest(code.toByteArray()).joinToString("") { "%02x".format(it) }

    /**
     * The one rule for a script's address, shared by install, update, fetch and cloud restore:
     * public HTTPS with a host, and no credentials, query or fragment. A query could carry a token
     * into the synced descriptor, and would let two addresses differing only in it pin as one.
     */
    fun scriptUri(url: String): URI {
        val text = url.trim()
        val uri = runCatching { URI(text) }.getOrNull()
        require(uri != null && uri.scheme == "https" && !uri.host.isNullOrBlank() && !NetworkPolicy.isLocalHost(uri.host) && uri.rawUserInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null && '?' !in text && '#' !in text) {
            "Use a public HTTPS script address without a query"
        }
        return uri
    }

    /**
     * Downloads a script and checks it is one Watch can run, without installing anything. [reader]
     * is the network read (tests answer it themselves); the address rule and limits apply either way.
     */
    suspend fun download(url: String, reader: (suspend (String) -> String)? = null): String {
        scriptUri(url)
        return (if (reader != null) reader(url) else fetch(url)).also {
            require(it.toByteArray().size in 1..512_000) { "Watch source exceeds the size limit" }
            require("getStreams" in it) { "This source does not export a supported Watch getStreams script" }
        }
    }

    fun verify(code: String, expected: String?): String = sha256(code).also {
        require(expected == null || it.equals(expected, true)) { "The downloaded script failed its SHA-256 check. The installed version was kept." }
    }

    fun validate(domains: List<String>, settings: JsonObject): List<String> {
        val allowed = domains.map { it.trim().lowercase() }.filter(String::isNotBlank).distinct()
        require(settings.size <= 100 && settings.toString().length <= 16_384 && settings.values.all { it is JsonPrimitive }) {
            "Use a small JSON object with simple values for settings"
        }
        val permissions = ProviderPermissions(network = allowed)
        ProviderManifest("watch-script", "1.0.0", type = listOf("metadata_provider"), permissions = permissions).validate()
        return allowed
    }

    /** Writes [code] to [file] in one step, so a reader never sees half a script. */
    suspend fun store(file: File, code: String) = withContext(Dispatchers.IO) {
        check(file.parentFile.isDirectory || file.parentFile.mkdirs())
        val part = File.createTempFile("watch-js-", ".part", file.parentFile)
        try {
            part.writeText(code)
            java.nio.file.Files.move(part.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } finally { part.delete() }
    }

    suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
        val uri = scriptUri(url)
        val network = ProviderNetwork(ProviderPermissions(network = listOf(uri.host)))
        try {
            val result = network.request(url, JsonObject(emptyMap()))
            require(result["ok"]?.jsonPrimitive?.booleanOrNull == true) { "The Watch source could not be downloaded" }
            result["body"]?.jsonPrimitive?.content.orEmpty().also {
                require(it.toByteArray().size in 1..512_000) { "Watch source exceeds the size limit" }
            }
        } finally { network.cancel() }
    }
    suspend fun load(file: File, url: String, expected: String, reader: (suspend (String) -> String)? = null): String = withContext(Dispatchers.IO) {
        require(expected.matches(Regex("[a-f0-9]{64}"))) { "Reinstall this Watch script to verify its source" }
        val cached = file.takeIf { it.isFile && it.length() <= 512_000 }?.readText()
        if (cached != null && sha256(cached) == expected) return@withContext cached
        val code = download(url, reader)
        require(sha256(code) == expected) { "This Watch script changed upstream. Check for its update on the Plugins page." }
        store(file, code)
        code
    }
}
