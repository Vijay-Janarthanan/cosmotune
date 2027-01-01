package com.cosmotune.providers

import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.*

/** Pinned package lifecycle and provider metadata, independent of platform UI and audio decoders. */
class ProviderManager(val store: ProviderStore, private val artwork: CatalogueArtwork? = null,
    private val httpClient: okhttp3.OkHttpClient = com.cosmotune.music.data.Http.client,
    private val remember: (com.cosmotune.music.data.model.Song) -> Unit = {},
    repositoryClient: okhttp3.OkHttpClient? = null) : AutoCloseable {
    val packages = ProviderPackages(File(store.root, "staging"))
    val repositories = repositoryClient?.let { ProviderRepositories(packages, it) } ?: ProviderRepositories(packages)
    val serviceHealth = ProviderServiceHealth(httpClient)
    private val archiveRoot = File(store.root, "packages").apply { check(isDirectory || mkdirs()); ownerOnly() }
    private val installation = Mutex()
    private val providerLocks = ConcurrentHashMap<String, Mutex>()
    private val capacity = Semaphore(MAX_RUNTIMES)
    private val cacheLock = Any()
    private data class Runtime(val key: String, val session: ProviderScriptSession, val host: ProviderMetadataHost, var busy: Boolean = false)
    private val runtimes = LinkedHashMap<String, Runtime>(4, .75f, true)
    private var creating = 0
    private class EnableIntent(val enabled: Boolean)
    private val enableIntents = ConcurrentHashMap<String, EnableIntent>()
    private val revokedNames = ConcurrentHashMap.newKeySet<String>()
    private val startingHosts = ConcurrentHashMap<String, ProviderMetadataHost>()
    @Volatile private var closed = false
    private val mutableErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val errors = mutableErrors.asStateFlow()
    private val recovery = ProviderRecovery()
    private val streamRest = ProviderStreamRest()
    private val albumLookup = ProviderAlbumLookup()
    private data class AccessHold(val packageHash: String, val authVersion: Int, val sinceNs: Long)
    private val accessHolds = ConcurrentHashMap<String, AccessHold>()
    private data class RefusedStream(val atNs: Long, val authVersion: Int, val type: String?, val status: Int) {
        // Keep the same per-recording deadline on repeated checks. This is
        // independent of an explicit Retry-After applying to the whole service.
        val retryAtMs = if (status == 503) System.currentTimeMillis() + HOLD_MS else null
        fun active() = System.nanoTime() - atNs < HOLD_MS * 1_000_000L
        private companion object { const val HOLD_MS = 30_000L }
    }
    private val refusedStreams = object : LinkedHashMap<Pair<String, String>, RefusedStream>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, String>, RefusedStream>) = size > 64
    }

    private fun packageKey(name: String) =
        name + "@" + store.state.value.installed.find { it.manifest.name == name }?.sha256

    private fun clearHolds(name: String) {
        accessHolds.remove(name)
        synchronized(refusedStreams) { refusedStreams.keys.removeAll { it.first.startsWith("$name@") } }
    }

    /** A second quality pass cannot solve a human challenge. Manual verification and
     * catalogue browsing stay available, and a changed session takes effect at once. */
    fun checkAutomaticAccess(name: String, trackId: String? = null) {
        if (trackId != null) synchronized(refusedStreams) {
            val version = packageKey(name)
            val key = version to ProviderTrackRequest.retryId(version, trackId)
            refusedStreams[key]?.let { failure ->
                if (failure.active() && store.state.value.auth[name].hashCode() == failure.authVersion)
                    throw ProviderResolutionException(failure.type, failure.status).also { it.retryAtMs = failure.retryAtMs }
                refusedStreams.remove(key)
            }
        }
        val held = accessHolds[name] ?: return
        val state = store.state.value
        val pkg = state.installed.firstOrNull { it.manifest.name == name }
        val auth = state.auth[name]
        if (pkg != null && pkg.sha256 == held.packageHash && auth.hashCode() == held.authVersion &&
            (providerAccessState(pkg, auth) == ProviderAccessState.VERIFICATION_REQUIRED ||
                System.nanoTime() - held.sinceNs < 90_000_000_000L)) throw ProviderAccessRequiredException()
        accessHolds.remove(name, held)
    }
    private val recoveryJob = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
    init {
        recoveryJob.launch {
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                kotlinx.coroutines.delay(10 * 60_000L)
                refreshSignedSessions()
            }
        }
        recoveryJob.launch {
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                kotlinx.coroutines.delay(30_000)
                for (name in recovery.due()) {
                    try { retryProvider(name, resetBackoff = false) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { /* failure reason remains observable through errors */ }
                }
            }
        }
    }

    /** Manual recovery and network-return recovery re-initialize only failed enabled packages. */
    suspend fun retryProvider(name: String, resetBackoff: Boolean = true) {
        if (resetBackoff) { recovery.clear(name); streamRest.clear(); clearHolds(name) }
        operation(name) { Unit }
    }

    fun networkRestored() {
        streamRest.clear()
        recoveryJob.launch {
            for (name in recovery.due()) {
                try { retryProvider(name, resetBackoff = false) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { }
            }
        }
    }

    private fun recordFailure(name: String, error: Exception, startup: Boolean = false) {
        if (error is ProviderBackoffException || error is ProviderSearchUnsupportedException) return
        if (error.needsProviderAccess()) {
            val state = store.state.value
            state.installed.firstOrNull { it.manifest.name == name }?.let { pkg ->
                accessHolds[name] = AccessHold(pkg.sha256, state.auth[name].hashCode(), System.nanoTime())
            }
        }
        if (!error.needsProviderAccess() && (startup || error is java.io.IOException ||
            SESSION_FAILURE.containsMatchIn(error.message.orEmpty()) || error is ProviderResolutionException &&
            (error.retryAfterMs > 0 || error.httpStatus in setOf(408, 429, 500, 502, 503, 504) ||
                error.errorType in setOf("api_error", "network_error", "timeout", "rate_limit", "rate_limited", "service_unavailable")))) {
            recovery.failed(name, rateLimited = error is ProviderResolutionException &&
                (error.httpStatus == 429 || error.errorType in setOf("rate_limit", "rate_limited")),
                retryAfterMs = (error as? ProviderResolutionException)?.retryAfterMs ?: 0L)
        }
        val message = when (error) {
            is ProviderAccessRequiredException -> "Provider sign-in or verification required"
            is ProviderResolutionException -> when {
                error.httpStatus == 429 || error.errorType == "server_busy" -> "The provider is busy"
                error.httpStatus == 503 || error.errorType == "provider_unavailable" -> "The provider is temporarily unavailable"
                error.errorType == "upstream_failure" -> "The provider's upstream service failed"
                else -> "This recording could not be resolved"
            } +
                (error.httpStatus?.let { " (HTTP $it)" } ?: "") + ". The provider remains enabled."
            // A package may fail before it can search. Only expose a bounded status, never the raw script error.
            else -> SESSION_FAILURE.find(error.message.orEmpty())?.groupValues?.get(1)?.let { status ->
                "The provider could not start a session (HTTP $status). Check for package updates or try again later."
            } ?: "Provider request failed. Its saved connection has been retained. Try again or wait for reconnect."
        }
        mutableErrors.update { if (name in revokedNames) it - name else it + (name to message) }
    }
    private val mutableProgress = MutableStateFlow<Map<String, ProviderWorkProgress>>(emptyMap())
    val progress = mutableProgress.asStateFlow()
    private data class HomeCache(val sections: List<ProviderHomeSection>, val fetchedAt: Long, val bytes: Int)
    private val homes = LinkedHashMap<String, HomeCache>(16, .75f, true)
    private val mediaDelegate = lazy { ProviderMediaProxy() }
    private val media by mediaDelegate
    private val browserCallbacks = ProviderLoopbackAuth()
    @Volatile private var nativeCallbackAdmission: (String) -> Boolean = { false }
    fun configureNativeAuthentication(admitted: (String) -> Boolean, defaultCallback: String? = null) {
        nativeCallbackAdmission = admitted
        if (defaultCallback != null) {
            require(admitted(defaultCallback)) { "The host must register its default provider callback" }
            store.defaultSessionCallback = defaultCallback
        }
    }

    suspend fun inspect(open: () -> InputStream) = packages.inspect(open)

    fun discard(review: ProviderPackageReview) {
        val staging = File(store.root, "staging").canonicalFile
        if (review.file.canonicalFile.parentFile == staging && review.file.name.startsWith("review-") && review.file.extension == "sflx") review.file.delete()
    }

    /** The UI must show identity/hash/network permissions and obtain the user's trust before calling this. */
    /**
     * With [expectedSha], installs only while that copy is still the one installed (an automatic update decided against it); a
     * package removed or changed meanwhile is left as it is and the reviewed file is discarded.
     */
    suspend fun trust(review: ProviderPackageReview, repositoryUrl: String? = null, allowArtwork: Boolean? = null,
        expectedSha: String? = null): ProviderInstall = installation.withLock {
        withContext(Dispatchers.IO) {
            if (expectedSha != null && store.state.value.installed.find { it.manifest.name == review.manifest.name }?.sha256 != expectedSha) {
                discard(review)
                throw IllegalStateException("The package changed while its update was being checked")
            }
            val verified = packages.verify(review)
            check(!closed) { "Provider manager is closed" }
            providerLocks.computeIfAbsent(verified.manifest.name) { Mutex() }.withLock {
            val previous = store.state.value.installed.find { it.manifest.name == verified.manifest.name }
            require(previous == null || compareVersions(verified.manifest.version, previous.manifest.version) >= 0) { "A newer provider version is installed" }
            val target = archive(verified.sha256)
            val created = !target.exists()
            if (target.exists()) require(ProviderPackages.digest(target) == verified.sha256) { "Installed package is damaged" }
            else {
                val temporary = File.createTempFile("package-", ".part", archiveRoot)
                try {
                    temporary.ownerOnly()
                    verified.file.copyTo(temporary, overwrite = true)
                    require(ProviderPackages.digest(temporary) == verified.sha256) { "The reviewed provider package changed; import it again" }
                    ProviderStore.move(temporary, target)
                } finally { temporary.delete() }
            }
            check(target.setReadOnly()) { "Cannot protect installed provider code" }
            val installed = ProviderInstall(verified.manifest, verified.sha256, previous?.enabled ?: true, repositoryUrl,
                previous?.installedAtMs ?: System.currentTimeMillis(), previous?.allowLocalNetwork ?: false,
                allowArtwork ?: previous?.allowArtwork ?: false)
            var accepted = installed
            try { store.update { old ->
                val latest = old.installed.find { it.manifest.name == installed.manifest.name }
                accepted = installed.copy(
                    enabled = (latest?.enabled ?: installed.enabled) && installed.manifest.name !in revokedNames,
                    showOnHome = latest?.showOnHome ?: true,
                )
                // A held update is settled once this copy is at least as new as it.
                val held = old.held[installed.manifest.name]?.takeIf { compareVersions(installed.manifest.version, it.version) < 0 }
                old.copy(installed = old.installed.filterNot { it.manifest.name == installed.manifest.name } + accepted,
                    held = if (held == null) old.held - installed.manifest.name else old.held)
            } }
            catch (error: Throwable) { if (created) removeUnusedArchive(verified.sha256); throw error }
            verified.file.takeIf { it != target }?.delete()
            browserCallbacks.stop(installed.manifest.name)
            retire(installed.manifest.name)
            previous?.sha256?.takeIf { it != installed.sha256 }?.let { removeUnusedArchive(it) }
            accepted
            }
        }
    }

    suspend fun setShowOnHome(name: String, visible: Boolean) {
        store.update { state ->
            state.copy(installed = state.installed.map {
                if (it.manifest.name == name) it.copy(showOnHome = visible) else it
            })
        }
    }

    suspend fun setEnabled(name: String, enabled: Boolean) {
        check(!closed) { "Provider manager is closed" }
        val intent = EnableIntent(enabled)
        synchronized(cacheLock) {
            enableIntents[name] = intent
            if (!enabled) revokedNames.add(name)
        }
        if (!enabled) {
            recovery.clear(name)
            browserCallbacks.stop(name)
            retire(name, onlyIf = intent)
            // Revoke first: waiting for a long provider call would leave its sockets and writes live.
            store.update { old -> if (enableIntents[name] !== intent) old else old.copy(
                installed = old.installed.map { if (it.manifest.name == name) it.copy(enabled = false) else it }) }
            return
        }
        providerLocks.computeIfAbsent(name) { Mutex() }.withLock {
            store.update { old -> if (enableIntents[name] !== intent) old else old.copy(
                installed = old.installed.map { if (it.manifest.name == name) it.copy(enabled = true) else it }) }
            synchronized(cacheLock) { if (enableIntents[name] === intent) revokedNames.remove(name) }
            retire(name, onlyIf = intent)
        }
    }

    /** The switches that travel with cloud sync: on/off, local network and artwork. Settings and sign-ins stay as they are. */
    suspend fun saveSwitches(name: String, enabled: Boolean, localNetwork: Boolean, artwork: Boolean) {
        val installed = store.state.value.installed.find { it.manifest.name == name } ?: return
        if (installed.allowLocalNetwork != localNetwork || installed.allowArtwork != artwork)
            saveSettings(name, store.state.value.settings[name] ?: JsonObject(emptyMap()), localNetwork, artwork)
        if (installed.enabled != enabled) setEnabled(name, enabled)
    }

    suspend fun saveSettings(name: String, values: JsonObject, allowLocal: Boolean? = null, allowArtwork: Boolean? = null) {
        providerLocks.computeIfAbsent(name) { Mutex() }.withLock {
            browserCallbacks.stop(name)
            val installed = requireNotNull(store.state.value.installed.find { it.manifest.name == name })
            val effective = installed.manifest.effectiveSettings(values)
            val storeSettingsBeforeSave = store.state.value.settings[name].orEmpty()
            store.update { old -> old.copy(settings = old.settings + (name to effective),
                installed = old.installed.map { if (it.manifest.name == name) it.copy(
                    allowLocalNetwork = allowLocal ?: it.allowLocalNetwork, allowArtwork = allowArtwork ?: it.allowArtwork) else it }) }
            if (effective != installed.manifest.effectiveSettings(storeSettingsBeforeSave) || allowLocal != null && allowLocal != installed.allowLocalNetwork) retire(name)
            else synchronized(cacheLock) { homes.keys.filter { it.startsWith("$name|") }.forEach { homes.remove(it) } }
            artwork?.cancel("provider:$name")
        }
    }

    suspend fun remove(name: String, forgetConnection: Boolean = true) = installation.withLock {
        providerLocks.computeIfAbsent(name) { Mutex() }.withLock {
            browserCallbacks.stop(name)
            val installed = store.state.value.installed.find { it.manifest.name == name } ?: return@withLock
            retire(name)
            if (forgetConnection) ProviderCookieJar.clear(store, name)
            store.update { old -> old.copy(installed = old.installed.filterNot { it.manifest.name == name },
                settings = old.settings - name, storage = old.storage - name,
                held = old.held - name, updateStatus = old.updateStatus - name,
                credentials = if (forgetConnection) old.credentials - name else old.credentials,
                deviceVerification = old.deviceVerification?.takeUnless {
                    forgetConnection && old.installed.none { other ->
                        other.manifest.name != name && MornyeCatalogue.reviewed[other.manifest.name]?.sha256 == other.sha256 &&
                            other.manifest.signedSession?.get("sharedDeviceVerification") == JsonPrimitive(true)
                    }
                },
                auth = if (forgetConnection) old.auth - name else old.auth) }
            revokedNames.remove(name); enableIntents.remove(name)
            withContext(Dispatchers.IO) { removeUnusedArchive(installed.sha256); removeWorkspace(name) }
        }
    }

    suspend fun refreshRepository(address: String): ProviderRepositoryIndex {
        val index = repositories.fetch(address)
        store.update { old ->
            val title = index.name.ifBlank { java.net.URI(address).host.orEmpty() }
            old.copy(repositories = old.repositories.filterNot { it.address == address } + ProviderRepositoryConfig(address, title, index, System.currentTimeMillis()))
        }
        return index
    }

    fun authenticationUrl(name: String): String? {
        val installed = store.state.value.installed.find { it.manifest.name == name && it.enabled && name !in revokedNames } ?: return null
        val pending = store.state.value.auth[name]?.get("pending") as? JsonObject ?: return null
        val url = (pending["url"] as? JsonPrimitive)?.contentOrNull ?: return null
        val network = ProviderNetwork(installed.manifest.permissions, installed.allowLocalNetwork)
        return network.address(url).takeIf { it.isHttps }?.toString()
    }

    fun verificationTarget(name: String): ProviderVerificationTarget {
        val snapshot = store.state.value
        val installed = requireNotNull(snapshot.installed.find { it.manifest.name == name && it.enabled && name !in revokedNames })
        val pending = requireNotNull(snapshot.auth[name]?.get("pending") as? JsonObject)
        require(pending["completed"] != JsonPrimitive(true))
        val signed = pending["kind"] == JsonPrimitive("signed-grant")
        val expiry = requireNotNull((pending["createdAt"] as? JsonPrimitive)?.longOrNull) + if (signed) 180_000L else 600_000L
        require(System.currentTimeMillis() < expiry)
        return ProviderVerificationTarget(requireNotNull(authenticationUrl(name)), pending.getValue("callback").jsonPrimitive.content,
            pending.getValue("state").jsonPrimitive.content, installed.manifest.title, installed.manifest.permissions.network, expiry, signed, installed.sha256)
    }

    /** Opened only from a native user action; unsupported/busy redirects retain manual recovery. */
    suspend fun prepareBrowserAuthentication(name: String): ProviderBrowserAuthentication {
        var lease: ProviderBrowserAuthentication? = null
        try {
            return withContext(Dispatchers.IO) {
                check(!closed) { "Provider manager is closed" }
                val installed = requireNotNull(store.state.value.installed.find { it.manifest.name == name && it.enabled && name !in revokedNames })
                require(installed.manifest.permissions.storage) { "Provider credential storage permission denied" }
                val auth = requireNotNull(store.state.value.auth[name])
                val pending = requireNotNull(auth["pending"] as? JsonObject)
                require((pending["completed"] as? JsonPrimitive)?.booleanOrNull != true)
                val created = requireNotNull((pending["createdAt"] as? JsonPrimitive)?.longOrNull)
                val elapsed = System.currentTimeMillis() - created
                val lifetime = if (pending["kind"] == JsonPrimitive("signed-grant")) 180_000L else 600_000L
                require(elapsed in 0 until lifetime) { "Provider sign-in expired; cancel it and start again" }
                val address = requireNotNull(authenticationUrl(name))
                val epoch = auth["_epoch"]
                fun current(): Boolean {
                    val fresh = store.state.value
                    val selected = fresh.installed.find { it.manifest.name == name && it.enabled && name !in revokedNames }
                    val credentials = fresh.auth[name]
                    return !closed && selected != null && selected.sha256 == installed.sha256 && selected.manifest.permissions.storage &&
                        credentials?.get("_epoch") == epoch && credentials?.get("pending") == pending
                }
                val proof = pending["state"]?.jsonPrimitive?.content.orEmpty()
                val redirect = pending["callback"]?.jsonPrimitive?.content.orEmpty()
                val automatic = (pending["pkce"] == JsonPrimitive(true) || pending["kind"] == JsonPrimitive("signed-grant")) &&
                    (nativeCallbackAdmission(redirect) || browserCallbacks.prepare(name, redirect,
                        proof, lifetime - elapsed, ::current) { callback ->
                        check(current()) { "Provider sign-in changed" }
                        completeAuthentication(name, callback)
                    })
                ProviderBrowserAuthentication(address, automatic) { browserCallbacks.stop(name, proof) }.also { lease = it }
            }
        } catch (cancelled: CancellationException) { lease?.close(); throw cancelled }
    }

    /** Route an OS callback by one unpredictable pending state, then apply the full address/proof check. */
    suspend fun completeRoutedAuthentication(input: String): String? = withContext(Dispatchers.IO) {
        if (!nativeCallbackAdmission(input)) return@withContext null
        val proof = ProviderAuth.callbackState(input) ?: return@withContext null
        val current = store.state.value
        val candidates = current.installed.asSequence().filter { it.enabled && it.manifest.permissions.storage && it.manifest.name !in revokedNames }.filter { installed ->
            val pending = current.auth[installed.manifest.name]?.get("pending") as? JsonObject
            pending != null && pending["state"] == JsonPrimitive(proof) &&
                (pending["pkce"] == JsonPrimitive(true) || pending["kind"] == JsonPrimitive("signed-grant")) &&
                pending["completed"] != JsonPrimitive(true)
        }.take(2).toList()
        if (candidates.size != 1) return@withContext null
        val name = candidates.single().manifest.name
        try { completeAuthentication(name, input); name }
        catch (_: IllegalArgumentException) { null }
        catch (_: IllegalStateException) { null }
    }

    suspend fun completeAuthentication(name: String, callback: String, expected: ProviderVerificationTarget? = null) = withContext(Dispatchers.IO) {
        providerLocks.computeIfAbsent(name) { Mutex() }.withLock {
            check(!closed) { "Provider manager is closed" }
            val installed = requireNotNull(store.state.value.installed.find { it.manifest.name == name && it.enabled && name !in revokedNames }) { "Enable this provider first" }
            if (expected != null) {
                val pending = store.state.value.auth[name]?.get("pending") as? JsonObject
                require(installed.sha256 == expected.packageHash && System.currentTimeMillis() < expected.expiresAt &&
                    pending?.get("state") == JsonPrimitive(expected.state) && pending["url"] == JsonPrimitive(expected.url) &&
                    pending["completed"] != JsonPrimitive(true)) { "Provider verification changed" }
            }
            val network = ProviderNetwork(installed.manifest.permissions, installed.allowLocalNetwork, httpClient)
            try { providerRuntimeWork(network::cancel) {
                if (installed.manifest.signedSession != null && callback.trim().startsWith("grant=")) {
                    ProviderSignedSession(installed, store, network).completeUserGrant(callback)
                } else if ((store.state.value.auth[name]?.get("pending") as? JsonObject)?.get("kind") == JsonPrimitive("signed-grant")) {
                    val session = ProviderSignedSession(installed, store, network)
                    session.completeCallback(callback)
                    session.call("completeGrant", JsonArray(emptyList()))
                } else ProviderAuth(installed, store, network).completeCallback(callback)
            } }
            finally { network.cancel(); retire(name) }
        }
    }

    /** User-initiated entry/recovery for signed providers with no extension-specific settings button. */
    suspend fun verifyProviderAccess(name: String): Boolean = withContext(Dispatchers.IO) {
        providerLocks.computeIfAbsent(name) { Mutex() }.withLock {
            check(!closed) { "Provider manager is closed" }
            val installed = requireNotNull(store.state.value.installed.find { it.manifest.name == name && it.enabled && name !in revokedNames })
            require(installed.manifest.signedSession != null && installed.manifest.permissions.storage)
            val network = ProviderNetwork(installed.manifest.permissions, installed.allowLocalNetwork, httpClient)
            try { providerRuntimeWork(network::cancel) {
                ProviderSignedSession(installed, store, network).verifyInteractively()
            } } finally { network.cancel(); retire(name) }
        }
    }
    /**
     * Renews, without any window, every enabled signed-session provider whose saved session is still usable but expires within
     * the hour. A provider whose renewal fails keeps its current session; nothing is opened here.
     * Returns the providers whose session was renewed.
     */
    suspend fun refreshSignedSessions(only: String? = null): List<String> = withContext(Dispatchers.IO) {
        store.state.value.installed.filter {
            (only == null || it.manifest.name == only) && it.enabled && it.manifest.signedSession != null &&
                it.manifest.permissions.storage && it.manifest.name !in revokedNames
        }
            .mapNotNull { installed ->
                val name = installed.manifest.name
                if (closed) return@mapNotNull null
                providerLocks.computeIfAbsent(name) { Mutex() }.withLock {
                    val current = store.state.value.installed.find { it.manifest.name == name && it.enabled && name !in revokedNames }
                        ?.takeIf { it.sha256 == installed.sha256 } ?: return@withLock null
                    val network = ProviderNetwork(current.manifest.permissions, current.allowLocalNetwork, httpClient)
                    try {
                        val renewed = runCatching { providerRuntimeWork(network::cancel) { ProviderSignedSession(current, store, network).refreshIfDue() } }
                            .getOrElse { if (it is CancellationException) throw it; false }
                        if (renewed) { retire(name, clearHome = false); name } else null
                    } finally { network.cancel() }
                }
            }
    }

    suspend fun clearAuthentication(name: String) = withContext(Dispatchers.IO) {
        requireNotNull(store.state.value.installed.find { it.manifest.name == name })
        browserCallbacks.stop(name)
        // This is the native user's disconnect action, including after a package drops its storage grant.
        store.update { old -> old.copy(auth = old.auth + (name to buildJsonObject {
            put("_epoch", java.util.UUID.randomUUID().toString())
            if (old.installed.any { it.manifest.name == name &&
                    it.manifest.signedSession?.get("sharedDeviceVerification") == JsonPrimitive(true) }) {
                put("deviceDisconnected", true)
            }
        })) }
        ProviderCookieJar.clear(store, name)
        retire(name)
    }

    /**
     * [onStarted] is told when this request has its runtime slot (at most [MAX_RUNTIMES] run at once), so a caller's own time
     * budget can start then rather than while the request is still queued behind other providers.
     */
    suspend fun search(name: String, query: String, limit: Int = 25, interactive: Boolean = false, onStarted: () -> Unit = {}): List<ProviderTrack> {
        val result = reportingAccess(name, interactive) { operation(name, started = onStarted) { runtime ->
            val method = when {
                "searchTracks" in runtime.session.methods -> "searchTracks"
                "customSearch" in runtime.session.methods -> "customSearch"
                "search" in runtime.session.methods -> "search"
                else -> throw ProviderSearchUnsupportedException()
            }
            val args = buildJsonArray {
                add(query.take(500))
                if (method == "customSearch") add(buildJsonObject { put("limit", limit.coerceIn(1, 100)); put("filter", store.state.value.installed.first { it.manifest.name == name }.manifest.trackSearchFilter) })
                else add(limit.coerceIn(1, 100))
            }
            val answer = Json.parseToJsonElement(runtime.session.invoke(method, args))
            (answer as? JsonObject)?.let { requireProviderSuccess(it, runtime.host.lastUnavailableStatus) }
            ProviderCatalogue.tracks(name, answer).also { tracks ->
                if (tracks.isEmpty() && runtime.host.verificationRequested) throw ProviderAccessRequiredException()
            }
        } }
        return result.take(limit.coerceIn(1, 100)).map { artwork?.decorate("provider:$name", it) ?: it }
            .also { tracks -> tracks.forEach {
                if (name == "amazon" && !it.album.isNullOrBlank() && !it.albumId.isNullOrBlank())
                    albumLookup.remember(ProviderBrowseKey(name, "album", it.albumId), it.album)
                rememberCatalogueTrack(it)
            } }
    }

    /**
     * The enabled catalogue providers as sources of the Search tab's Add-ons source (BC-31). Each is asked through [search], so
     * the package's reviewed permissions, settings, sessions and network scope apply as to its other requests; a disabled or
     * revoked package is never asked.
     *
     * Audio (`download_provider`) packages are included as well as metadata ones: automatic matching already searches them, and
     * one that turns out to have no search method reports [com.cosmotune.music.data.search.AddonSearchUnsupported] rather than
     * failing. Lyrics-only packages are left out. A package needing sign-in or verification reports
     * [com.cosmotune.music.data.search.AddonSearchAccessRequired]. The search UI shows "Verify to search" and opens
     * the provider's page on a tap. Packages share [MAX_RUNTIMES] runtimes, so each one's time
     * budget starts when it gets one.
     */
    fun addonSearchSources(): List<com.cosmotune.music.data.search.AddonSearchSource> =
        store.state.value.installed
            .filter { it.enabled && it.manifest.searchable && it.manifest.name !in revokedNames }
            .map { installed ->
                val name = installed.manifest.name
                com.cosmotune.music.data.search.AddonSearchSource(installed.manifest.title, id = "sflx-$name",
                    queueTimeoutMs = SEARCH_QUEUE_TIMEOUT_MS) { query, limit ->
                    val started = com.cosmotune.music.data.search.addonSearchStarted()
                    try { search(name, query, limit, onStarted = started).map { it.song() } }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: ProviderSearchUnsupportedException) { throw com.cosmotune.music.data.search.AddonSearchUnsupported() }
                    catch (failure: Exception) {
                        if (failure.needsProviderAccess()) throw com.cosmotune.music.data.search.AddonSearchAccessRequired()
                        throw IllegalStateException(when (failure) {
                            is ProviderResolutionException -> "Provider search failed" + (failure.httpStatus?.let { " (HTTP $it)" } ?: "")
                            is ProviderBackoffException -> "Provider resting. Try again in ${(failure.retryAfterMs + 999) / 1000} s."
                            else -> SESSION_FAILURE.find(failure.message.orEmpty())?.groupValues?.get(1)?.let {
                                "Provider session unavailable (HTTP $it)"
                            } ?: "Provider search failed"
                        })
                    }
                }
            }

    /** Matching, fan-out search, queue preparation and automatic upgrades report access without interrupting playback. */
    private suspend fun <T> reportingAccess(name: String, interactive: Boolean = false, block: suspend () -> T): T = try { block() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            if (failure.needsProviderAccess()) ProviderAutoVerification.accessRequired(name, interactive)
            throw failure
        }

    /** Resolve sparse search metadata before an automatic recording substitution. Never trust a different returned ID. */
    suspend fun track(name: String, id: String): ProviderTrack? =
        readTrack(name, id)?.takeIf { it.id == id }?.let(::rememberTrack)

    private suspend fun readTrack(name: String, id: String): ProviderTrack? {
        val raw = operation(name) { runtime ->
            if ("getTrack" !in runtime.session.methods) return@operation null
            val result = Json.parseToJsonElement(runtime.session.invoke("getTrack", buildJsonArray { add(id) })) as? JsonObject ?: return@operation null
            requireProviderSuccess(result, runtime.host.lastUnavailableStatus)
            (result["track"] as? JsonObject) ?: result
        } ?: return null
        val track = ProviderCatalogue.track(name, raw) ?: return null
        // Availability can use a bare ID while getTrack qualifies it (e.g. Deezer).
        // Require both explicit identity fields before normalising. Preserve the lookup
        // ID so the prepared context and any subsequent request still share a key.
        return if (ProviderTrackRequest.sameId(name, id, track)) track.copy(id = id) else track
    }

    private fun rememberTrack(track: ProviderTrack): ProviderTrack =
        (artwork?.decorate("provider:${track.provider}", track) ?: track).also(::rememberCatalogueTrack)

    private fun rememberCatalogueTrack(track: ProviderTrack) {
        if (track.provider == "qobuz-web" &&
            ProviderTrackRequest.sameId(track.provider, ProviderTrackRequest.nativeId(track.provider, track.id), track)) {
            // Reuse the package's own formatted row rather than looking up the same track again.
            rememberPrepared(track.provider, track.id, buildJsonObject { put("host_track", track.raw) })
        }
        remember(track.song())
    }

    /** Whether [name] can be asked for one recording by its ISRC ([byIsrc]). */
    suspend fun looksUpByIsrc(name: String): Boolean =
        store.state.value.installed.any { it.manifest.name == name && it.enabled && name !in revokedNames } &&
            operation(name) { runtime -> "checkAvailability" in runtime.session.methods }

    /**
     * The recording with [isrc] in [name]'s catalogue, asked for by its code rather than searched for: some catalogues refuse
     * every search from some regions but still answer this ([RecordingCodes]). Null when the package has no such lookup or
     * does not hold the recording. Its details are read when the package gives them, and a recording whose own ISRC differs
     * is never taken; [title] and [artist] are passed along only because the packages' lookup asks for them.
     */
    suspend fun byIsrc(name: String, isrc: String, title: String, artist: String, durationMs: Long? = null,
        album: String? = null): ProviderTrack? {
        val code = com.cosmotune.music.data.sources.TrackMatcher.normalizeIsrc(isrc) ?: return null
        if (store.state.value.installed.none { it.manifest.name == name && it.enabled && name !in revokedNames }) return null
        // As the packages' own host app asks: the song's details ride along, so a package need not look them up itself.
        val host = buildJsonObject {
            put("name", title.take(2_000)); put("artists", artist.take(2_000)); put("isrc", code)
            album?.takeIf { it.isNotBlank() }?.let { put("album_name", it.take(2_000)) }
            durationMs?.takeIf { it > 0 }?.let { put("duration_ms", it) }
        }
        val answer = reportingAccess(name) { operation(name) { runtime ->
            if ("checkAvailability" !in runtime.session.methods) return@operation null
            val result = Json.parseToJsonElement(runtime.session.invoke("checkAvailability", buildJsonArray {
                add(code); add(title.take(2_000)); add(artist.take(2_000))
                addJsonObject {
                    put("spotify_id", ""); put("deezer_id", ""); put("tidal_id", ""); put("qobuz_id", "")
                    put("duration_ms", durationMs?.takeIf { it > 0 } ?: 0L); put("track", host)
                }
            })) as? JsonObject
            if (result == null || (result["available"] as? JsonPrimitive)?.booleanOrNull != true) {
                if (runtime.host.verificationRequested) throw ProviderAccessRequiredException()
                // A plain availability miss must still allow the package's text search.
                if (result != null) requireProviderAccess(result)
                return@operation null
            }
            val id = ((result["track_id"] ?: result["id"]) as? JsonPrimitive)?.contentOrNull?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= 8_192 } ?: return@operation null
            id to (result["prepared_context"] as? JsonObject)
        } } ?: return null
        val (id, prepared) = answer
        val row = try { readTrack(name, id) } catch (cancelled: CancellationException) { throw cancelled }
            catch (e: Exception) { if (e.needsProviderAccess()) throw e else null }
        // Missing optional details and a contradictory identity are different outcomes.
        if (row != null && (row.id != id || row.song().recordingIsrc?.let { it != code } == true)) return null
        val details = row?.let(::rememberTrack)
        // What the download is handed, as the host app does: the package's own answer, the recording's details when they
        // were read (so the package need not read them again), and the host's copy of the track.
        rememberPrepared(name, id, JsonObject((prepared ?: JsonObject(emptyMap())) +
            (details?.raw?.let { mapOf("web_metadata" to it) } ?: emptyMap()) +
            ("host_track" to JsonObject(host + ("id" to JsonPrimitive(id)) + ("provider_id" to JsonPrimitive(name))))))
        return details ?: ProviderTrack(name, id, title, artist, listOf(com.cosmotune.music.data.model.ArtistRef(artist)), album, null, null,
            durationMs?.takeIf { it > 0 }, null, buildJsonObject { put("isrc", code) })
    }

    /** `prepared_context` answers by package and track, handed to that track's `download` ([preparedStream]). */
    private val preparedContexts = object : LinkedHashMap<String, JsonObject>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, JsonObject>) = size > 200
    }
    private fun rememberPrepared(name: String, id: String, context: JsonObject) {
        if (context.toString().length > 256 * 1024) return
        synchronized(preparedContexts) { preparedContexts["$name\u0000$id"] = context }
    }
    private fun preparedFor(name: String, id: String): JsonObject? = synchronized(preparedContexts) { preparedContexts["$name\u0000$id"] }

    /** A stream can be requested speculatively. Never start a verification window or hold the source race waiting for it. */
    suspend fun stream(name: String, trackId: String, maxKbps: Int? = null, lossless: Boolean = false, forDownload: Boolean = false,
        providerQualityId: String? = null): ProviderAudioStream {
        // By its package too: an update may be what makes it work again.
        val key = packageKey(name)
        val recording = key to ProviderTrackRequest.retryId(key, trackId)
        val resting = streamRest.remainingMs(key)
        if (resting > 0 && !forDownload) throw ProviderBackoffException(resting)
        return try {
            reportingAccess(name) { streamUnreported(name, trackId, maxKbps, lossless, forDownload, providerQualityId) }
                .also {
                    streamRest.worked(key)
                    accessHolds.remove(name)
                    synchronized(refusedStreams) { refusedStreams.remove(recording) }
                }
        }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: ProviderResolutionException) {
            // The upgrade loop must not resubmit the same rejected request on each pass.
            // Other tracks and deliberate retries still go through.
            val status = failure.httpStatus
            if (!forDownload && status != null && status in setOf(400, 401, 403, 503) && failure.retryAfterMs == 0L) {
                val held = RefusedStream(System.nanoTime(), store.state.value.auth[name].hashCode(), failure.errorType, status)
                failure.retryAtMs = held.retryAtMs
                synchronized(refusedStreams) { refusedStreams[recording] = held }
            }
            // A recording the provider does not have says nothing about the next one.
            if (failure.retryAfterMs == 0L && failure.errorType != "not_found" && failure.errorType != "duration_mismatch")
                streamRest.failed(key, trackId)
            throw failure
        }
    }

    private suspend fun streamUnreported(name: String, trackId: String, maxKbps: Int?, lossless: Boolean, forDownload: Boolean, providerQualityId: String?): ProviderAudioStream = operation(name) { runtime ->
        require(trackId.isNotBlank() && trackId.length <= 8_192)
        val install = requireNotNull(store.state.value.installed.find { it.manifest.name == name && it.enabled && name !in revokedNames })
        require(providerQualityId == null || forDownload) { "A manifest quality override is only supported for downloads" }
        val quality = providerQualityId?.let { requested ->
            require(install.manifest.qualityOptions.any { it.id == requested }) { "The provider no longer offers this download quality" }
            requested
        } ?: ProviderAudioQuality.choose(install.manifest.qualityOptions, maxKbps, lossless).let { requested ->
            if (forDownload || !lossless || maxKbps != null || name != "qobuz-web" ||
                MornyeCatalogue.reviewed[name]?.sha256 != install.sha256) requested
            else ProviderTrackRequest.quality(name, requested, install.manifest.qualityOptions, preparedFor(name, trackId))
        }
        if ("download_provider" in install.manifest.type && "getDownloadUrl" !in runtime.session.methods &&
            "download" in runtime.session.methods && install.manifest.permissions.file) {
            return@operation preparedStream(name, install, runtime, trackId, quality, maxKbps, lossless, forDownload)
        }
        require("download_provider" in install.manifest.type && "getDownloadUrl" in runtime.session.methods) {
            "This provider does not expose a direct audio stream"
        }
        val direct = Json.parseToJsonElement(runtime.session.invoke("getDownloadUrl", buildJsonArray {
            add(trackId); add(quality); addJsonObject { put("purpose", if (forDownload) "download" else "playback") }
        })) as? JsonObject
        direct?.let { requireProviderSuccess(it, runtime.host.lastUnavailableStatus) }
        val directUrl = (direct?.get("url") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        // Some real packages advertise a null getDownloadUrl stub and implement only download.
        if (directUrl == null && "download" in runtime.session.methods && install.manifest.permissions.file) {
            return@operation preparedStream(name, install, runtime, trackId, quality, maxKbps, lossless, forDownload)
        }
        val raw = direct ?: error("Provider returned no direct audio stream")
        val url = directUrl ?: error("Provider returned no direct audio stream")
        if (needsAudioProcessing(raw) || ProviderManifestMedia.isManifest(raw)) {
            if (!install.manifest.permissions.file || !runtime.host.mediaProcessing.available) throw ProviderResolutionException("native_processing_required", null)
            return@operation preparedStream(name, install, runtime, trackId, quality, maxKbps, lossless, forDownload, raw)
        }
        val headers = raw["headers"] as? JsonObject ?: JsonObject(emptyMap())
        require(headers.size <= 100 && headers.values.all { it is JsonPrimitive && it.isString && it.content.length <= 8_192 })
        val codec = ((raw["audio_codec"] ?: raw["codec"] ?: raw["format"]) as? JsonPrimitive)?.contentOrNull
            ?.lowercase(java.util.Locale.ROOT)?.takeIf { it.matches(Regex("[a-z0-9_-]{1,40}")) }
        val kbps = (raw["quality"] as? JsonPrimitive)?.contentOrNull?.let(ProviderAudioQuality::bitrate)
        val container = ((raw["actual_extension"] ?: raw["format"]) as? JsonPrimitive)?.contentOrNull
            ?.lowercase(java.util.Locale.ROOT)?.takeIf { it in setOf("m4a", "mp4", "aac", "flac", "mp3", "ogg", "opus", "wav", "aiff", "dsf", "dff") }
        require(maxKbps == null || kbps != null && kbps <= maxKbps) { "Provider stream does not confirm the requested bitrate limit" }
        val network = runtime.host.network.fork()
        val local = try { synchronized(cacheLock) {
            check(!closed && name !in revokedNames && store.state.value.installed.any { it.manifest.name == name && it.enabled && it.sha256 == install.sha256 }) {
                "Provider media access changed"
            }
            media.register(name, url, headers, network)
        } } catch (error: Throwable) { network.cancel(); throw error }
        ProviderAudioStream(local, install.manifest.title, codec, kbps,
            (raw["track"] as? JsonObject)?.get("duration_ms")?.let { (it as? JsonPrimitive)?.longOrNull?.takeIf { duration -> duration in 1..86_400_000 } }, container,
            ((raw["sample_rate"] ?: raw["sampleRate"]) as? JsonPrimitive)?.intOrNull?.takeIf { it in 8_000..768_000 },
            ((raw["bit_depth"] ?: raw["bitDepth"]) as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..64 }, onDemand = true)
    }

    /**
     * A file-only package may use the read-only range view for playback after the
     * reviewed script has accepted the recording. Downloads, segmented media and
     * conversions still run through the full workspace validation and preparation.
     */
    private suspend fun preparedStream(name: String, install: ProviderInstall, runtime: Runtime, trackId: String, quality: String,
                               maxKbps: Int?, lossless: Boolean, forDownload: Boolean, direct: JsonObject? = null): ProviderAudioStream {
        val prepared = ProviderPreparedMedia.create(runtime.host.files)
        try {
            runtime.host.allowPreparedMedia()
            if (direct == null && !forDownload && maxKbps == null &&
                name in setOf("amazon", "apple-music", "beatport", "qobuz-web", "tidal-web") &&
                MornyeCatalogue.reviewed[name]?.sha256 == install.sha256) {
                // The Apple lossless endpoint prepares a whole ALAC file and ignores Range.
                runtime.host.files.allowPlaybackM4a = (name == "apple-music" && !lossless) || name == "beatport"
                runtime.host.files.playbackDirectory = prepared.directory
            }
            val requested = prepared.outputPath + if (lossless) ".flac" else ".m4a"
            val raw = if (direct != null) {
                val downloaded = if (ProviderManifestMedia.isManifest(direct)) {
                    val file = kotlinx.coroutines.coroutineScope {
                        val network = runtime.host.network.fork()
                        val cancellation = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                            try { kotlinx.coroutines.awaitCancellation() } finally { network.cancel() }
                        }
                        try { kotlinx.coroutines.runInterruptible {
                            ProviderManifestMedia(network, minOf(512L * 1024 * 1024, runtime.host.files.remainingBytes())).download(
                                direct.getValue("url").jsonPrimitive.content, java.io.File(prepared.outputPath),
                                direct["headers"] as? JsonObject ?: JsonObject(emptyMap()), needsAudioProcessing(direct))
                        } } finally { cancellation.cancel(); cancellation.join() }
                    }
                    buildJsonObject { put("success", true); put("file_path", file.absolutePath) }
                } else runtime.host.files.call("download", buildJsonArray {
                    add(direct.getValue("url")); add(requested)
                    addJsonObject { put("headers", direct["headers"] ?: JsonObject(emptyMap())) }
                }).jsonObject
                JsonObject(direct + downloaded)
            } else Json.parseToJsonElement(runtime.session.invoke("download", buildJsonArray {
                // The compatibility bootstrap inserts the progress callback before these options.
                val nativeId = if (MornyeCatalogue.reviewed[name]?.sha256 == install.sha256)
                    ProviderTrackRequest.nativeId(name, trackId) else trackId
                add(nativeId); add(quality); add(requested)
                addJsonObject {
                    put("purpose", if (forDownload) "download" else "playback"); put("resolutionTimeoutMs", 120_000)
                    preparedFor(name, trackId)?.let { put("preparedContext", it) }
                }
            }, timeoutMs = 120_000)) as? JsonObject ?: error("Provider returned no media file")
            try { requireProviderSuccess(raw, runtime.host.lastUnavailableStatus) } catch (error: ProviderResolutionException) {
                if (runtime.host.lastFailureKind == "SocketTimeoutException" && error.errorType in setOf(null, "network", "download_error")) {
                    throw java.net.SocketTimeoutException("Provider audio transfer timed out")
                }
                throw ProviderResolutionException(error.errorType, error.httpStatus, runtime.host.lastFailedApi,
                    runtime.host.lastFailureKind, maxOf(error.retryAfterMs / 1000L, runtime.host.retrySeconds))
            }
            val returned = ((raw["file_path"] ?: raw["path"]) as? JsonPrimitive)?.contentOrNull ?: requested
            val expectedDuration = ((raw["track"] as? JsonObject)?.get("duration_ms") ?: raw["duration_ms"])?.let { (it as? JsonPrimitive)?.longOrNull?.takeIf { duration -> duration in 1..86_400_000 } }
            val streaming = if (runtime.host.files.playbackDirectory != null && !returned.startsWith("file:", true))
                runtime.host.files.streaming(runtime.host.files.path(returned)) else null
            if (streaming != null) {
                val conversion = (raw["requires_container_conversion"] ?: raw["requiresContainerConversion"]) == JsonPrimitive(true)
                if (!needsAudioProcessing(raw) && !conversion) {
                    val info = streaming.info
                    if (expectedDuration != null && kotlin.math.abs(expectedDuration - info.durationMs) > 12_000)
                        throw ProviderResolutionException("duration_mismatch", null)
                    val transport = runtime.host.network.fork()
                    val local = try {
                        synchronized(cacheLock) {
                            check(!closed && name !in revokedNames && store.state.value.installed.any {
                                it.manifest.name == name && it.enabled && it.sha256 == install.sha256
                            }) { "Provider media access changed" }
                            media.registerPlayback(name, streaming, transport)
                        }
                    } catch (error: Throwable) { transport.cancel(); throw error }
                    prepared.close()
                    return ProviderAudioStream(local, install.manifest.title, info.codec, (info.bitrate / 1000).toInt(),
                        info.durationMs, if (info.format == "mp4") "m4a" else info.format,
                        info.sampleRate, info.bitDepth.takeIf { it > 0 }, onDemand = true)
                }
                runtime.host.files.playbackDirectory = null
                kotlinx.coroutines.runInterruptible { streaming.materialize(runtime.host.network) { _, _ -> } }
            }
            val accepted = prepared.accept(returned) { runtime.host.network.isCancelled }
            val preparation = if (direct != null && ProviderManifestMedia.isManifest(direct)) {
                val extension = raw["output_extension"] ?: JsonPrimitive(if ((raw["audio_codec"] ?: raw["codec"]) == JsonPrimitive("flac")) ".flac" else ".m4a")
                JsonObject(raw + ("requires_container_conversion" to JsonPrimitive(true)) + ("output_extension" to extension))
            } else raw
            val file = kotlinx.coroutines.runInterruptible { runtime.host.mediaProcessing.prepare(preparation, accepted.absolutePath, prepared.outputPath) }
            // The bytes decide the container; a provider may leave a `.flac` suffix on MP4 audio.
            val container = ProviderPreparedMedia.container(file)
            val delivered = com.cosmotune.audio.DeliveredAudio.inspect(file)
            val measured = if (runtime.host.mediaProcessing.available) kotlinx.coroutines.runInterruptible { runtime.host.mediaProcessing.probe(file.absolutePath) } else null
            if (expectedDuration != null && measured != null && measured.durationMs > 0 && kotlin.math.abs(expectedDuration - measured.durationMs) > 12_000)
                throw ProviderResolutionException("duration_mismatch", null)
            val declared = ((raw["audio_codec"] ?: raw["codec"]) as? JsonPrimitive)?.contentOrNull
                ?.lowercase(java.util.Locale.ROOT)?.takeIf { it.matches(Regex("[a-z0-9_-]{1,40}")) }
            val codec = measured?.codec ?: when (container) { "flac" -> "flac"; "mp3" -> "mp3"; "opus" -> "opus"; "webm" -> declared ?: "opus"; "wav" -> "pcm"; "aac" -> "aac"; else -> declared }
            val kbps = measured?.bitrate?.takeIf { it in 1..Int.MAX_VALUE }?.let { (it / 1000).toInt() }
                ?: (raw["quality"] as? JsonPrimitive)?.contentOrNull?.let(ProviderAudioQuality::bitrate)
            require(maxKbps == null || kbps != null && kbps <= maxKbps) { "Provider stream does not confirm the requested bitrate limit" }
            val local = synchronized(cacheLock) {
                check(!closed && name !in revokedNames && store.state.value.installed.any { it.manifest.name == name && it.enabled && it.sha256 == install.sha256 }) {
                    "Provider media access changed"
                }
                media.registerFile(name, file, prepared)
            }
            return ProviderAudioStream(local, install.manifest.title, codec, kbps,
                measured?.durationMs?.takeIf { it > 0 } ?: expectedDuration,
                if (container == "mp4") "m4a" else container, measured?.sampleRate?.takeIf { it > 0 } ?: delivered?.sampleRate,
                measured?.bitDepth?.takeIf { it > 0 } ?: delivered?.bitsPerSample)
        } catch (error: Throwable) { prepared.close(); throw error }
        finally { runtime.host.files.playbackDirectory = null }
    }

    private fun requireProviderAccess(raw: JsonObject) {
        val type = ((raw["error_type"] ?: raw["errorType"]) as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase(java.util.Locale.ROOT)
        val code = ((raw["error_code"] ?: raw["error"] ?: raw["code"]) as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase(java.util.Locale.ROOT)
        val access = setOf("verification_required", "verify_required", "auth_required", "not_authenticated", "access_required", "authentication_error")
        if (type in access || code in access || raw["needsVerification"] == JsonPrimitive(true) ||
            raw["requires_verification"] == JsonPrimitive(true) || raw["verification_required"] == JsonPrimitive(true)) {
            throw ProviderAccessRequiredException()
        }
    }

    private fun requireProviderSuccess(raw: JsonObject, unavailableStatus: Int?) {
        requireProviderAccess(raw)
        if (raw["success"] == JsonPrimitive(false)) {
            val type = ((raw["error_type"] ?: raw["errorType"]) as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase(java.util.Locale.ROOT)
            val safeType = type.takeIf { it in setOf("api_error", "download_error", "not_found", "timeout", "rate_limited",
                "invalid_input", "authentication_error", "cancelled", "runtime_error", "duration_mismatch",
                "quality_unavailable", "provider_unavailable", "server_busy", "network", "expired_stream", "rate_limit") }
            val status = Regex("\\bHTTP\\s+([45][0-9]{2})\\b", RegexOption.IGNORE_CASE)
                .find((raw["error_message"] as? JsonPrimitive)?.contentOrNull.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
                ?: unavailableStatus?.takeIf { safeType in setOf(null, "api_error", "runtime_error", "provider_unavailable", "server_busy", "network", "rate_limited", "rate_limit") }
            if (unavailableStatus == 400 && (status == null || status == 400) &&
                safeType in setOf(null, "api_error", "runtime_error", "network")) {
                throw ProviderResolutionException("upstream_failure", 400)
            }
            val retrySeconds = ((raw["retry_after_seconds"] ?: raw["retryAfterSeconds"]) as? JsonPrimitive)?.longOrNull ?: 0L
            throw ProviderResolutionException(safeType, status, retrySeconds = retrySeconds)
        }
    }

    private fun needsAudioProcessing(raw: JsonObject): Boolean {
        val transformation = raw["decryption"]
        return transformation != null && transformation != JsonNull ||
            (raw["decryption_key"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true
    }

    suspend fun settingAction(name: String, key: String) {
        val installed = requireNotNull(store.state.value.installed.find { it.manifest.name == name })
        val field = installed.manifest.settings.firstOrNull { it.key == key && it.type == "button" } ?: error("Unknown provider action")
        val method = requireNotNull(field.action) { "Provider action is unavailable" }
        operation(name) { runtime ->
            require(method in runtime.session.methods) { "Provider action is unavailable" }
            runtime.session.invoke(method, JsonArray(emptyList()))
            retire(name)
        }
    }

    /** A failed album index is optional. A blocked provider must stop here, before song search. */
    suspend fun recording(name: String, target: com.cosmotune.music.data.sources.TrackMatcher.Target): ProviderTrack? {
        (target.recordingIsrc ?: ProviderHub.knownRecordingCode(this, name, target))?.let { code ->
            byIsrc(name, code, target.title, target.artist, target.durationSec?.times(1000L), target.album)?.let { return it }
        }
        return try { albumRecording(name, target) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) {
            if (failure.needsProviderAccess() || failure is ProviderBackoffException ||
                failure is ProviderResolutionException && failure.httpStatus == 429) throw failure
            null
        }
    }

    private suspend fun linkedRelease(target: com.cosmotune.music.data.sources.TrackMatcher.Target): ProviderBrowseKey? {
        if (target.recordingIsrc == null) return null
        val install = store.state.value.installed.firstOrNull {
            it.manifest.name == "amazon" && it.enabled && it.manifest.name !in revokedNames &&
                it.sha256 == MornyeCatalogue.reviewed["amazon"]?.sha256
        } ?: return null
        // No provider cookies, signed headers or user identifiers go to the index.
        val network = ProviderNetwork(install.manifest.permissions, false, httpClient)
        return try {
            kotlinx.coroutines.withTimeoutOrNull(6_500L) {
                providerRuntimeWork(network::cancel) {
                    albumLookup.linkedAlbum(target) { url ->
                        val reply = network.request(url, JsonObject(emptyMap()), followRedirects = false, responseTimeoutSeconds = 4)
                        (reply["body"] as? JsonPrimitive)?.contentOrNull?.takeIf { reply["ok"] == JsonPrimitive(true) }
                    }
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { null }
        finally { network.cancel() }
    }

    /** Amazon's songs index can omit a recording listed on the release. Stay inside the
     * installed package, and re-read even a previously seen release through its current session. */
    private suspend fun albumRecording(name: String, target: com.cosmotune.music.data.sources.TrackMatcher.Target): ProviderTrack? {
        val album = target.album?.trim()?.takeIf { it.length in 2..500 } ?: return null
        if (name != "amazon" || target.isVideo || target.title.isBlank() || target.artist.isBlank() ||
            (target.durationSec ?: 0) <= 0) return null
        checkAutomaticAccess(name)
        val known = albumLookup.known(album).ifEmpty { listOfNotNull(linkedRelease(target)) }
        val keys = known.ifEmpty {
            reportingAccess(name) { operation(name) { runtime ->
                if ("customSearch" !in runtime.session.methods || "getAlbum" !in runtime.session.methods)
                    return@operation emptyList()
                val result = Json.parseToJsonElement(runtime.session.invoke("customSearch", buildJsonArray {
                    add(album)
                    addJsonObject { put("limit", 25); put("filter", "albums") }
                }))
                (result as? JsonObject)?.let { requireProviderSuccess(it, runtime.host.lastUnavailableStatus) }
                albumLookup.keys(result, album).also {
                    if (it.isEmpty() && runtime.host.verificationRequested) throw ProviderAccessRequiredException()
                }
            } }
        }
        return keys.take(2).mapNotNull { key ->
            val page = reportingAccess(name) { catalogue(key) }
            albumLookup.match(page, target)
        }.distinctBy { it.id }.singleOrNull()
    }

    suspend fun catalogue(key: ProviderBrowseKey): ProviderCollection {
        require(key.namespace == "provider") { "This catalogue belongs to an HTTP add-on" }
        val result = operation(key.provider) { runtime ->
            val method = when (key.kind) { "artist" -> "getArtist"; "playlist" -> if ("getPlaylist" in runtime.session.methods) "getPlaylist" else "getAlbum"; else -> "getAlbum" }
            require(method in runtime.session.methods) { "This provider does not offer this catalogue page" }
            if (key.kind == "playlist") runtime.session.readPlaylist(key.id)
            else Json.parseToJsonElement(runtime.session.invoke(method, buildJsonArray { add(key.id) }))
        }
        val raw = (result as? JsonObject)?.let { (it[key.kind] as? JsonObject) ?: it } ?: error("Provider returned no catalogue page")
        val page = ProviderCatalogue.collection(key.provider, key.kind, raw, key.id) ?: error("Provider catalogue page is incomplete")
        albumLookup.remember(page.key, page.title)
        return (artwork?.decorate("provider:${key.provider}", page) ?: page).also { it.tracks.forEach(::rememberCatalogueTrack) }
    }

    suspend fun home(name: String, region: String, language: String, force: Boolean = false,
        sectionToken: String? = null, includeMoods: Boolean = false): List<ProviderHomeSection> {
        val installed = requireNotNull(store.state.value.installed.find { it.manifest.name == name && it.enabled && name !in revokedNames }) { "Enable this provider first" }
        require(installed.manifest.homeFeed) { "This provider does not offer a home feed" }
        val overrides = buildJsonObject {
            val setting = (installed.manifest.capabilities["homeFeedRegionSetting"] as? JsonPrimitive)?.contentOrNull
            if (setting != null) put(setting, region.uppercase(java.util.Locale.ROOT))
            installed.manifest.settings.firstOrNull { it.key in setOf("lang", "language", "locale") }?.let { put(it.key, language) }
        }
        val moods = name == "ytmusic-spotiflac" && includeMoods && sectionToken == null
        val key = cacheKey(installed, overrides) + buildJsonArray {
            add(region); add(language); add(sectionToken.orEmpty()); add(moods)
        }.toString()
        val cached = synchronized(cacheLock) { homes[key] }
        if (!force && cached != null && System.nanoTime() / 1_000_000 - cached.fetchedAt < HOME_TTL_MS) return cached.sections
        return try {
            val raw = operation(name, overrides) { runtime ->
                require("getHomeFeed" in runtime.session.methods) { "Provider advertises a home feed without its implementation" }
                runtime.session.invoke("getHomeFeed", buildJsonArray {
                    if (sectionToken != null) add(buildJsonObject { put("section", sectionToken) })
                    else if (moods) add(buildJsonObject { put("layouts", buildJsonArray { add("moods") }) })
                })
            }
            val sections = ProviderCatalogue.home(name, Json.parseToJsonElement(raw)).map { section -> section.copy(
                tracks = section.tracks.map { artwork?.decorate("provider:$name", it) ?: it },
                collections = section.collections.map { artwork?.decorate("provider:$name", it) ?: it }) }
                .also { pages -> pages.forEach { page ->
                    page.collections.forEach { albumLookup.remember(it.key, it.title) }
                    page.tracks.forEach(::rememberCatalogueTrack)
                } }
            synchronized(cacheLock) {
                homes[key] = HomeCache(sections, System.nanoTime() / 1_000_000, raw.toByteArray().size)
                while (homes.size > 16 || homes.values.sumOf { it.bytes } > 4 * 1024 * 1024) homes.remove(homes.keys.first())
            }
            sections
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { cached?.sections ?: throw error }
    }

    private suspend fun <T> operation(name: String, overrides: JsonObject = JsonObject(emptyMap()), started: () -> Unit = {},
        block: suspend (Runtime) -> T): T =
        withContext(Dispatchers.IO) { providerLocks.computeIfAbsent(name) { Mutex() }.withLock {
            capacity.withPermit {
                started()
                val installed = requireNotNull(store.state.value.installed.find { it.manifest.name == name && it.enabled && name !in revokedNames }) { "Enable this provider first" }
                check(!closed) { "Provider manager is closed" }
                val remaining = recovery.remainingMs(name)
                if (remaining > 0) throw ProviderBackoffException(remaining)
                val runtime = try { acquire(installed, overrides) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { recordFailure(name, error, startup = true); throw error }
                kotlinx.coroutines.coroutineScope {
                    var observer: kotlinx.coroutines.Job? = null
                    try {
                        runtime.host.beginOperation()
                        observer = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
                            runtime.host.progress.collect { value -> mutableProgress.update { old ->
                                if (value == null) old - name else old + (name to value)
                            } }
                        }
                        block(runtime).also {
                            synchronized(cacheLock) {
                                // A script can return a value as its host is being cancelled.
                                if (closed || name in revokedNames) throw CancellationException("Provider access changed")
                                recovery.clear(name)
                                mutableErrors.update { it - name }
                            }
                        }
                    } catch (cancelled: CancellationException) { retire(name, clearHome = false); throw cancelled }
                    catch (error: Exception) {
                        // QuickJS closes its host on any script exception, including a rejected
                        // challenge. Check actual cancellation and revocation independently.
                        val challenged = runtime.host.verificationRequested && isActive && synchronized(cacheLock) {
                            !closed && name !in revokedNames && runtimes[name] === runtime
                        }
                        // A package can also throw a generic script error after a failed signed fetch.
                        // Keep the bounded status, never a remote message, and preserve explicit access errors.
                        val status = runtime.host.lastUnavailableStatus
                        val failure = when {
                            challenged -> ProviderAccessRequiredException()
                            status != null && error is IllegalStateException && !error.needsProviderAccess() ->
                                ProviderResolutionException(if (status == 400) "upstream_failure" else "api_error", status,
                                    retrySeconds = runtime.host.retrySeconds)
                            else -> error
                        }
                        recordFailure(name, failure)
                        retire(name, clearHome = false)
                        throw failure
                    } finally {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { observer?.cancel(); observer?.join() }
                        mutableProgress.update { it - name }
                        synchronized(cacheLock) { runtime.busy = false }
                    }
                }
            }
        } }

    private suspend fun acquire(installed: ProviderInstall, overrides: JsonObject): Runtime {
        val name = installed.manifest.name
        val key = cacheKey(installed, overrides)
        val evicted = ArrayList<Runtime>()
        synchronized(cacheLock) {
            check(name !in revokedNames && store.state.value.installed.find { it.manifest.name == name } == installed) { "Provider access changed" }
            runtimes[name]?.takeIf { it.key == key }?.let { it.busy = true; return it }
            runtimes.remove(name)?.let { evicted += it }
            while (runtimes.size + creating >= MAX_RUNTIMES) {
                val victim = runtimes.entries.firstOrNull { !it.value.busy } ?: error("Provider runtime capacity is busy")
                evicted += victim.value; runtimes.remove(victim.key)
            }
            creating++
        }
        evicted.forEach { it.session.close() }
        var session: ProviderScriptSession? = null
        var starting: ProviderMetadataHost? = null
        try {
            val unsupported = installed.manifest.requiredRuntimeFeatures.filter { it !in METADATA_FEATURES }
            require(unsupported.isEmpty()) { "Provider requires additional runtime features: ${unsupported.joinToString()}" }
            val archive = archive(installed.sha256)
            require(ProviderPackages.digest(archive) == installed.sha256) { "Installed provider package changed" }
            val code = ZipFile(archive).use { zip -> ProviderPackages.utf8(zip.getInputStream(zip.getEntry("index.js")).use { it.readBytes() }) }
            val host = ProviderMetadataHost(installed, store, ProviderNetwork(installed.manifest.permissions,
                installed.allowLocalNetwork, httpClient, cookieJar = ProviderCookieJar.forProvider(installed, store),
                configuredOrigins = installed.manifest.networkGrants(store.state.value.settings[name].orEmpty())))
            starting = host
            synchronized(cacheLock) {
                check(!closed && name !in revokedNames && store.state.value.installed.find { it.manifest.name == name } == installed) { "Provider access changed" }
                startingHosts[name] = host
            }
            val settings = installed.manifest.effectiveSettings(store.state.value.settings[name].orEmpty() + overrides)
            val config = buildJsonObject {
                putJsonObject("permissions") {
                    putJsonArray("network") { installed.manifest.permissions.network.forEach { add(it) } }
                    put("storage", installed.manifest.permissions.storage)
                    put("file", installed.manifest.permissions.file)
                }
                put("settings", settings)
                put("signedSession", installed.manifest.signedSession != null)
                put("rawFfmpeg", false)
            }
            session = createProviderScriptSession(code, config, host::bridge, host::cancel)
            if ("initialize" in session.methods) {
                val initialized = Json.parseToJsonElement(session.invoke("initialize", buildJsonArray { add(settings) }))
                require(initialized != JsonPrimitive(false) && (initialized as? JsonObject)?.get("success") != JsonPrimitive(false)) {
                    "Provider could not initialize; review its settings"
                }
            }
            return Runtime(key, session, host, true).also { synchronized(cacheLock) {
                check(!closed && name !in revokedNames && store.state.value.installed.find { it.manifest.name == name } == installed) { "Provider access changed" }
                runtimes[name] = it
            } }
        } catch (error: Throwable) { starting?.cancel(); session?.close(); throw error }
        finally { synchronized(cacheLock) { starting?.let { startingHosts.remove(name, it) }; creating-- } }
    }

    private fun cacheKey(install: ProviderInstall, overrides: JsonObject): String {
        val settings = install.manifest.effectiveSettings(store.state.value.settings[install.manifest.name].orEmpty() + overrides)
        return install.manifest.name + "|" + install.sha256 + "|" + install.allowLocalNetwork + "|" + settings.toString()
    }
    private fun archive(hash: String): File {
        require(hash.matches(Regex("[a-f0-9]{64}")))
        return File(archiveRoot, "$hash.sflx")
    }
    private fun removeUnusedArchive(hash: String) {
        if (store.state.value.installed.none { it.sha256 == hash }) archive(hash).takeIf { it.canonicalFile.parentFile == archiveRoot.canonicalFile }?.let {
            it.setWritable(true, true); it.delete()
        }
    }
    private fun removeWorkspace(name: String) {
        require(name.matches(Regex("[a-z0-9][a-z0-9_-]{0,99}")))
        val parent = File(store.root, "workspaces").absoluteFile.toPath().normalize()
        require(!java.nio.file.Files.isSymbolicLink(parent)) { "Provider workspace root cannot be a link" }
        val target = parent.resolve(name).normalize()
        require(target.parent == parent && parent.startsWith(store.root.absoluteFile.toPath().normalize()))
        if (!java.nio.file.Files.exists(target, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
        // Files.walk does not follow links. Deleting a link inside this owned tree never touches its target.
        java.nio.file.Files.walk(target).use { paths -> paths.sorted(java.util.Comparator.reverseOrder()).forEach { item ->
            require(item.startsWith(target)) { "Provider workspace cleanup escaped its root" }
            java.nio.file.Files.deleteIfExists(item)
        } }
    }
    private fun retire(name: String, clearHome: Boolean = true, onlyIf: EnableIntent? = null) {
        if (clearHome) artwork?.cancel("provider:$name")
        val old = synchronized(cacheLock) {
            if (onlyIf != null && enableIntents[name] !== onlyIf) return
            if (clearHome) clearHolds(name)
            if (clearHome) synchronized(preparedContexts) { preparedContexts.keys.removeAll { it.startsWith("$name\u0000") } }
            if (clearHome && name == "amazon") albumLookup.clear()
            if (clearHome && mediaDelegate.isInitialized()) media.revoke(name)
            if (clearHome) homes.keys.filter { it.startsWith("$name|") }.forEach { homes.remove(it) }
            runtimes.remove(name) to startingHosts.remove(name)
        }
        old.second?.cancel()
        old.first?.session?.close()
    }
    override fun close() {
        recoveryJob.cancel()
        serviceHealth.close()
        val old = synchronized(cacheLock) {
            closed = true
            (runtimes.values.toList() to startingHosts.values.toList()).also { runtimes.clear(); startingHosts.clear(); homes.clear() }
        }
        browserCallbacks.close()
        if (mediaDelegate.isInitialized()) media.close()
        old.second.forEach { it.cancel() }
        old.first.forEach { it.session.close() }
    }
    internal companion object {
        // Download-only packages fetch a whole lossless file before it plays, which can take a minute; with two slots, two
        // of those left every other package's search waiting. Four keeps the slow ones from starving the rest.
        const val MAX_RUNTIMES = 4
        /** How long a provider's search may wait for one of the [MAX_RUNTIMES] runtimes before it is left out. */
        const val SEARCH_QUEUE_TIMEOUT_MS = 60_000L
        const val HOME_TTL_MS = 5 * 60 * 1000L
        // Prepared context is passed between media-resolution methods; it has no metadata host API.
        // Metadata compatibility here does not enable the package's media/download capabilities.
        // deferredPreview@1: search rows carry a placeholder sample link for the host to resolve; rows are never played from
        // their sample here (the whole recording is streamed), so the placeholder is simply not read.
        private val SESSION_FAILURE = Regex("""Failed to get (?:access|client) token:\s*HTTP\s+([45]\d{2})\b""", RegexOption.IGNORE_CASE)
        private val METADATA_FEATURES = setOf("deferredPreview@1", "preparedContext@1", "signedSession@1", "signedSession@2", "signedSession@3", "sessionGrant@1", "patternedFileTransform@1", "downloadSegments@1")
        fun compareVersions(left: String, right: String): Int {
            fun core(value: String) = value.substringBefore('+').substringBefore('-').split('.').map { it.toBigIntegerOrNull() ?: java.math.BigInteger.ZERO }
            val a = core(left); val b = core(right)
            for (i in 0 until maxOf(a.size, b.size)) {
                val comparison = (a.getOrNull(i) ?: java.math.BigInteger.ZERO).compareTo(b.getOrNull(i) ?: java.math.BigInteger.ZERO)
                if (comparison != 0) return comparison
            }
            fun suffix(value: String) = value.substringBefore('+').takeIf { '-' in it }?.substringAfter('-')?.split('.')
            val x = suffix(left); val y = suffix(right)
            if (x == null || y == null) return when { x == null && y != null -> 1; x != null && y == null -> -1; else -> 0 }
            for (i in 0 until maxOf(x.size, y.size)) {
                val first = x.getOrNull(i) ?: return -1
                val second = y.getOrNull(i) ?: return 1
                val numericFirst = first.toBigIntegerOrNull(); val numericSecond = second.toBigIntegerOrNull()
                val comparison = when {
                    numericFirst != null && numericSecond != null -> numericFirst.compareTo(numericSecond)
                    numericFirst != null -> -1
                    numericSecond != null -> 1
                    else -> first.compareTo(second)
                }
                if (comparison != 0) return comparison
            }
            return 0
        }
    }
}
