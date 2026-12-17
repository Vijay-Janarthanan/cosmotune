package com.cosmotune.watch

import com.cosmotune.watch.plugin.UserSourceSpec
import com.cosmotune.watch.plugins.nuvio.NuvioPackages
import com.cosmotune.watch.store.StoredSource
import com.cosmotune.watch.store.WatchState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonArray

/**
 * The user's add-ons as cloud sync carries them (kind `watchplugins`, beside playlists, likes and artists): each add-on's
 * manifest URL, name and switch. Servers, playlists, folders, sign-ins and passwords never sync; a sync never removes them.
 * The hosts' sync source calls [snapshot] and [apply] on the device's [com.cosmotune.watch.store.WatchStore].
 */
object SyncWatchPlugins {
    const val KIND = "watchplugins"
    private const val MAX = 100

    fun snapshot(state: WatchState): Map<String, JsonObject> = state.sources.mapNotNull { s ->
        s.id to when (val spec = s.spec) {
            is UserSourceSpec.StremioAddon -> buildJsonObject { put("url", spec.manifestUrl); put("name", s.name ?: spec.label); put("enabled", s.enabled) }
            is UserSourceSpec.NuvioScript -> buildJsonObject {
                put("kind", "script"); put("url", spec.scriptUrl); put("name", s.name ?: spec.label); put("enabled", s.enabled)
                put("sha256", spec.sha256); put("domains", JsonArray(spec.domains.map(::JsonPrimitive)))
                if (spec.pinned) put("pinned", true)
                val entry = spec.entry
                if (spec.repositoryUrl != null && entry != null) {
                    put("repository", spec.repositoryUrl)
                    put("entry", Json.encodeToJsonElement(WatchScriptEntry.serializer(), entry))
                    if (spec.unavailable != null) put("paused", true)
                    state.scriptRepositories.find { it.url == spec.repositoryUrl }?.let { repo ->
                        put("repositoryName", repo.name)
                        repo.id?.let { put("repositoryId", it) }
                        repo.version?.let { put("repositoryVersion", it) }
                    }
                }
            }
            else -> return@mapNotNull null
        }
    }.toMap()

    fun apply(state: WatchState, upserts: Map<String, JsonObject>, deletes: Set<String>, nowMs: Long = System.currentTimeMillis()): WatchState {
        val addOn = { id: String -> state.sources.firstOrNull { it.id == id }?.spec.let { it is UserSourceSpec.StremioAddon || it is UserSourceSpec.NuvioScript } }
        val gone = (deletes - upserts.keys).filter { addOn(it) }.toSet()
        val sources = state.sources.filterNot { it.id in gone }.map { s ->
            val data = upserts[s.id] ?: return@map s
            if (s.spec !is UserSourceSpec.StremioAddon && s.spec !is UserSourceSpec.NuvioScript) return@map s
            // A known repository can rename a file for the same entry. Local permissions and settings never change here.
            val spec = (s.spec as? UserSourceSpec.NuvioScript)?.let { script ->
                val incoming = readScript(s.id, data) ?: return@map s
                if (script.repositoryUrl != incoming.repositoryUrl || script.pinned && !incoming.pinned ||
                    (script.scriptUrl != incoming.scriptUrl && (script.entry == null || script.entry?.id != incoming.entry?.id))) return@map s
                val backup = script.previous ?: if (script.sha256 != incoming.sha256)
                    WatchScriptRevision(script.scriptUrl, script.sha256, script.entry, s.name) else null
                incoming.copy(domains = script.domains, settings = script.settings, label = script.label, previous = backup)
            } ?: s.spec
            s.copy(spec = spec, enabled = (data["enabled"] as? JsonPrimitive)?.booleanOrNull ?: s.enabled, name = text(data, "name") ?: s.name, updatedAtMs = nowMs)
        }.toMutableList()
        for ((id, data) in upserts) {
            if (sources.any { it.id == id } || sources.size >= MAX) continue
            if (text(data, "kind") == "script") {
                val spec = readScript(id, data) ?: continue
                sources += StoredSource(id, spec,
                    enabled = (data["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true, addedAtMs = nowMs, name = text(data, "name"))
                continue
            }
            if (!id.startsWith("st-")) continue
            val url = text(data, "url")?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: continue
            if (url.length > 500) continue
            sources += StoredSource(id, UserSourceSpec.StremioAddon(url, text(data, "name").orEmpty()), enabled = (data["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true,
                addedAtMs = nowMs, name = text(data, "name"))
        }
        val restored = sources.mapNotNull { source ->
            val spec = source.spec as? UserSourceSpec.NuvioScript ?: return@mapNotNull null
            val url = spec.repositoryUrl ?: return@mapNotNull null
            if (state.scriptRepositories.any { it.url == url }) return@mapNotNull null
            val data = upserts[source.id] ?: return@mapNotNull null
            WatchScriptRepository(url, text(data, "repositoryName", 160) ?: NuvioPackages.scriptUri(url).host,
                text(data, "repositoryVersion", 80), listOfNotNull(spec.entry), text(data, "repositoryId", 120))
        }.groupBy { it.url }.values.map { group -> group.first().copy(entries = group.flatMap { it.entries }.distinctBy { it.id }) }
        return state.copy(sources = sources, removed = state.removed + gone.associateWith { nowMs },
            scriptRepositories = state.scriptRepositories + restored)
    }

    private fun readScript(id: String, data: JsonObject): UserSourceSpec.NuvioScript? = runCatching {
        require(text(data, "kind") == "script" && id.matches(Regex("js-[a-f0-9]{10}")))
        val address = NuvioPackages.scriptUri(requireNotNull(text(data, "url", 2048)))
        val digest = requireNotNull(text(data, "sha256")?.takeIf { it.matches(Regex("[a-f0-9]{64}")) })
        val domains = (data["domains"] as JsonArray).map { requireNotNull((it as JsonPrimitive).contentOrNull) }
        val allowed = NuvioPackages.validate(domains, JsonObject(emptyMap()))
        val repository = if ("repository" in data) NuvioPackages.scriptUri(requireNotNull(text(data, "repository", 2048))) else null
        val entry = repository?.let { origin ->
            require(address.host.equals(origin.host, true) && address.port == origin.port && address.path.endsWith(".js"))
            Json.decodeFromJsonElement(WatchScriptEntry.serializer(), data.getValue("entry")).also {
                require(it.id.matches(Regex("[A-Za-z0-9_.-]{1,100}")) && it.url == address.toString())
                require(it.sha256 == null || it.sha256 == digest)
                require(it.name.length <= 160 && it.description.length <= 500 && (it.version?.length ?: 0) <= 80)
                require(it.supportedTypes.size <= 32 && it.idTypes.size <= 32 && (it.supportedTypes + it.idTypes).all { t -> t.length in 1..40 })
            }
        }
        UserSourceSpec.NuvioScript(address.toString(), allowed, if (entry == null) text(data, "name").orEmpty() else "", digest,
            repositoryUrl = repository?.toString(), entry = entry, pinned = (data["pinned"] as? JsonPrimitive)?.booleanOrNull == true,
            unavailable = if ((data["paused"] as? JsonPrimitive)?.booleanOrNull == true) "Paused by repository" else null)
    }.getOrNull()

    private fun text(data: JsonObject, name: String, limit: Int = 200) = (data[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it.length <= limit }
}
