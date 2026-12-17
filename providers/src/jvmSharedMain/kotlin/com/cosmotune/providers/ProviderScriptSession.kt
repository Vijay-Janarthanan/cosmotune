package com.cosmotune.providers

import java.io.Closeable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

interface ProviderScriptSession : Closeable {
    val methods: Set<String>
    suspend fun invoke(method: String, args: JsonArray, timeoutMs: Long = 30_000): String
}

/** Called within ProviderManager's per-package lock. Each page also passes validateResult. */
internal suspend fun ProviderScriptSession.readPlaylist(id: String): JsonObject {
    val empty = JsonArray(emptyList())
    val tracks = mutableListOf<kotlinx.serialization.json.JsonElement>()
    var bytes = 0
    var method = "__playlistStart"
    var metadata: JsonObject? = null
    try {
        while (true) {
            val args = if (metadata == null) JsonArray(listOf(JsonPrimitive(id))) else empty
            val result = invoke(method, args)
            bytes += result.toByteArray().size
            require(bytes <= 16 * 1024 * 1024) { "Playlist metadata exceeds 16 MiB" }
            val page = Json.parseToJsonElement(result) as JsonObject
            if (metadata == null) metadata = page.getValue("metadata") as JsonObject
            val rows = page.getValue("tracks") as JsonArray
            require(rows.size <= 100 && tracks.size + rows.size <= 10_000)
            tracks.addAll(rows)
            if (page["more"] != JsonPrimitive(true)) {
                return JsonObject(metadata + ("tracks" to JsonArray(tracks)))
            }
            require(rows.size == 100)
            method = "__playlistNext"
        }
    } catch (failure: Exception) {
        if (failure !is kotlinx.coroutines.CancellationException) runCatching { invoke("__playlistClose", empty) }
        throw failure
    }
}

/** Only strings cross the VM boundary; extensions never receive Java/Android objects. */
internal expect suspend fun createProviderScriptSession(code: String, config: JsonObject,
    bridge: (String, String) -> String, cancelHost: () -> Unit): ProviderScriptSession

internal object ProviderScripts {
    const val MAX_RESULT_BYTES = 2 * 1024 * 1024
    // A bounded 2 MiB response can cross as escaped text plus Base64 for fetch.arrayBuffer().
    // Keep this envelope separate from the raw network cap and guest result/argument caps.
    const val MAX_BRIDGE_BYTES = 8 * 1024 * 1024
    fun bootstrap(): String = requireNotNull(javaClass.getResourceAsStream("/providers/sflx-bootstrap.js")) {
        "Provider compatibility resource is missing"
    }.bufferedReader().use { it.readText() }

    fun start(code: String, config: JsonObject): String {
        require(code.toByteArray(Charsets.UTF_8).size <= ProviderPackages.MAX_SCRIPT_BYTES)
        return "var __cosmotuneApi = (${bootstrap()})(__cosmotuneHost.call, $config);\n$code\n" +
            "if (!__cosmotuneApi.registered()) throw new Error('Provider did not call registerExtension');\n'ok';"
    }

    fun invoke(method: String, args: JsonArray): String {
        require(method.matches(Regex("[A-Za-z_][A-Za-z0-9_]{0,99}")))
        val arguments = JsonPrimitive(args.toString()).toString()
        require(arguments.toByteArray(Charsets.UTF_8).size <= MAX_RESULT_BYTES)
        return """
            var __cosmotuneResult = undefined, __cosmotuneFailure = undefined;
            Promise.resolve().then(function() { return __cosmotuneApi.invoke(${JsonPrimitive(method)}, $arguments); })
              .then(function(result) { __cosmotuneResult = result; }, function(error) {
                __cosmotuneFailure = String(error && error.message || error).slice(0, 1000);
              });
            'ok';
        """.trimIndent()
    }

    /**
     * True once the call [invoke] started has settled, with a result or a failure. QuickJS (as quickjs-kt runs it) fails the
     * whole evaluation over any promise rejection left unhandled, even one the method created and never awaited, such as an
     * async candidate a package tries inside its own try/catch. The packages' own host app and browsers let such a stray
     * rejection go, so a call that settled keeps its own answer; one that did not still fails.
     */
    const val SETTLED = "__cosmotuneResult !== undefined || __cosmotuneFailure !== undefined"

    fun validateResult(result: String): String {
        require(result.length <= MAX_RESULT_BYTES && result.toByteArray(Charsets.UTF_8).size <= MAX_RESULT_BYTES) { "Provider result exceeds 2 MB" }
        Json.parseToJsonElement(result)
        return result
    }
}
