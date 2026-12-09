package com.cosmotune.providers

import java.security.MessageDigest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** One installed package as cloud sync carries it: the approved copy, what it may reach, its switches and any update waiting for an OK. */
data class PackageRecord(val repository: String, val name: String, val version: String, val sha256: String,
    val approved: ProviderPermissions, val enabled: Boolean, val localNetwork: Boolean, val artwork: Boolean, val waiting: ProviderHeldUpdate?,
    val settingsReach: List<String> = emptyList())

/**
 * Provider packages as cloud sync carries them (kind `providerpackages`): the repositories added, and each package installed from a
 * repository with the exact copy approved (version and fingerprint), the permissions approved with it and its switches. Packages
 * imported from a file, settings, sign-ins and cookies never sync.
 *
 * Also the rule for updating by themselves: a new copy that [asks] for nothing beyond the installed one installs with no tap.
 */
object SyncProviderPackages {
    const val KIND = "providerpackages"
    private const val MAX_HOSTS = 200
    private val NAME = Regex("[a-z0-9][a-z0-9_-]{0,99}")
    private val SHA = Regex("[a-f0-9]{64}")

    /** What [candidate] asks for beyond [installed], in plain words; empty when it asks for nothing new. */
    fun asks(installed: ProviderManifest, candidate: ProviderManifest): List<String> {
        val before = installed.permissions; val after = candidate.permissions
        val known = before.network.map { it.trim().lowercase() }.toSet()
        val out = after.network.map { it.trim().lowercase() }.distinct().filter { it.isNotEmpty() && it !in known }.map { "reach $it" }.toMutableList()
        if (after.allowHttp && !before.allowHttp) out += "use plain web connections"
        if (after.storage && !before.storage) out += "keep its own storage"
        if (after.file && !before.file) out += "keep files on this device"
        val granting = installed.settings.filter { it.grantsNetwork }.map { it.key }.toSet()
        if (candidate.settings.any { it.grantsNetwork && it.key !in granting }) out += "reach websites you type in"
        return out
    }

    /**
     * Whether [candidate] stays within permissions approved earlier (on any device): its hosts, switches and the settings that let
     * the owner type in websites ([approvedReach], their keys).
     */
    fun fits(approved: ProviderPermissions, candidate: ProviderManifest, approvedReach: Collection<String>): Boolean {
        val known = approved.network.map { it.trim().lowercase() }.toSet()
        val p = candidate.permissions
        return p.network.all { it.trim().lowercase() in known } && (!p.allowHttp || approved.allowHttp) &&
            (!p.storage || approved.storage) && (!p.file || approved.file) && settingsReach(candidate).all { it in approvedReach }
    }

    /** The keys of [manifest]'s settings that let the owner type in websites for it to reach, sorted. */
    fun settingsReach(manifest: ProviderManifest): List<String> = manifest.settings.filter { it.grantsNetwork }.map { it.key }.distinct().sorted()

    fun repositoryId(url: String): String = "repo-" + MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(10)

    fun packageId(name: String): String = "pkg-$name"

    fun snapshot(state: ProviderState): Map<String, JsonObject> {
        val out = LinkedHashMap<String, JsonObject>()
        state.repositories.filter { it.address.startsWith("https://") }.forEach { repo ->
            out[repositoryId(repo.address)] = buildJsonObject { put("kind", "repository"); put("url", repo.address) }
        }
        state.installed.forEach { item ->
            val repository = item.repositoryUrl?.takeIf { it.startsWith("https://") } ?: return@forEach
            val p = item.manifest.permissions
            out[packageId(item.manifest.name)] = buildJsonObject {
                put("kind", "package"); put("repository", repository); put("name", item.manifest.name)
                put("version", item.manifest.version); put("sha256", item.sha256.lowercase())
                put("network", hosts(p.network)); put("http", p.allowHttp); put("storage", p.storage); put("file", p.file)
                put("settingsReach", JsonArray(settingsReach(item.manifest).map(::JsonPrimitive)))
                put("enabled", item.enabled); put("localNetwork", item.allowLocalNetwork); put("artwork", item.allowArtwork)
                state.held[item.manifest.name]?.let { held ->
                    put("waiting", buildJsonObject {
                        put("version", held.version); put("sha256", held.sha256); put("asks", JsonArray(held.asks.map(::JsonPrimitive)))
                        put("network", hosts(held.network)); put("http", held.http); put("storage", held.storage); put("file", held.file)
                        put("settingsReach", JsonArray(held.settingsReach.distinct().sorted().map(::JsonPrimitive)))
                    })
                }
            }
        }
        return out
    }

    fun readRepository(id: String, data: JsonObject): String? {
        if (text(data, "kind") != "repository") return null
        val url = text(data, "url", 2048)?.takeIf { it.startsWith("https://") } ?: return null
        return url.takeIf { runCatching { java.net.URI(it).host }.getOrNull() != null && repositoryId(it) == id }
    }

    fun readPackage(id: String, data: JsonObject): PackageRecord? {
        if (text(data, "kind") != "package") return null
        val name = text(data, "name")?.takeIf { it.matches(NAME) && id == packageId(it) } ?: return null
        val repository = text(data, "repository", 2048)?.takeIf { it.startsWith("https://") } ?: return null
        val version = text(data, "version", 64) ?: return null
        val sha = text(data, "sha256")?.takeIf { it.matches(SHA) } ?: return null
        val network = list(data["network"]) ?: return null
        val waiting = (data["waiting"] as? JsonObject)?.let { w ->
            ProviderHeldUpdate(text(w, "version", 64) ?: return null, text(w, "sha256")?.takeIf { it.matches(SHA) } ?: return null,
                list(w["asks"]) ?: return null, list(w["network"]) ?: return null, flag(w, "http"), flag(w, "storage"), flag(w, "file"),
                settingsReach = (if (w["settingsReach"] == null) emptyList() else list(w["settingsReach"]) ?: return null).sorted())
        }
        val reach = if (data["settingsReach"] == null) emptyList() else list(data["settingsReach"]) ?: return null
        return PackageRecord(repository, name, version, sha, ProviderPermissions(network, storage = flag(data, "storage"),
            file = flag(data, "file"), allowHttp = flag(data, "http")), flag(data, "enabled", true), flag(data, "localNetwork"),
            flag(data, "artwork"), waiting, reach.sorted())
    }

    private fun hosts(values: List<String>) = JsonArray(values.map { it.trim().lowercase() }.distinct().sorted().map(::JsonPrimitive))
    private fun list(value: Any?): List<String>? = (value as? JsonArray)?.takeIf { it.size <= MAX_HOSTS }
        ?.map { ((it as? JsonPrimitive)?.contentOrNull ?: return null).takeIf { s -> s.length <= 253 } ?: return null }
    private fun flag(data: JsonObject, name: String, default: Boolean = false) = (data[name] as? JsonPrimitive)?.booleanOrNull ?: default
    private fun text(data: JsonObject, name: String, limit: Int = 200) =
        (data[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it.length <= limit }
}
