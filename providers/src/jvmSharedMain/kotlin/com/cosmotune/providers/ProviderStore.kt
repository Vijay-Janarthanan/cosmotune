package com.cosmotune.providers

import java.io.File
import java.lang.ref.WeakReference
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@Serializable data class ProviderInstall(val manifest: ProviderManifest, val sha256: String, val enabled: Boolean = true,
    val repositoryUrl: String? = null, val installedAtMs: Long = System.currentTimeMillis(), val allowLocalNetwork: Boolean = false,
    val allowArtwork: Boolean = false, val showOnHome: Boolean = true)
@Serializable data class ProviderRepositoryConfig(val address: String, val title: String, val index: ProviderRepositoryIndex? = null,
    val refreshedAtMs: Long = 0)
@Serializable data class ProviderState(val version: Int = 1, val installed: List<ProviderInstall> = emptyList(),
    val repositories: List<ProviderRepositoryConfig> = emptyList(), val settings: Map<String, JsonObject> = emptyMap(),
    val storage: Map<String, JsonObject> = emptyMap(), val credentials: Map<String, JsonObject> = emptyMap(),
    val auth: Map<String, JsonObject> = emptyMap(), val cookies: Map<String, List<StoredProviderCookie>> = emptyMap(),
    /** Updates found that ask for more than the installed copy, by package name; they wait for the owner's OK. */
    val held: Map<String, ProviderHeldUpdate> = emptyMap(),
    /** This device's "Update automatically" switch. */
    val autoUpdate: Boolean = true,
    val updateStatus: Map<String, ProviderUpdateStatus> = emptyMap(),
    /** Fingerprints of held updates this device has already announced, so each is announced once. */
    val noticed: Set<String> = emptySet(),
    /** Package records from cloud sync that could not be applied yet (repository down, say), by record id; retried by the update check. */
    val syncPending: Map<String, JsonObject> = emptyMap(),
    /** Host-owned, platform-sealed device verification. Never included in package sync. */
    internal val deviceVerification: String? = null)

/** A copy of a package that asks for more than the installed one: what it asks for, in plain words, and its permissions. */
@Serializable data class ProviderHeldUpdate(val version: String, val sha256: String, val asks: List<String>,
    val network: List<String>, val http: Boolean = false, val storage: Boolean = false, val file: Boolean = false, val heldAtMs: Long = 0,
    /** Keys of its settings that let the owner type in websites for it to reach. */
    val settingsReach: List<String> = emptyList())

/** When this device last checked a package for updates, when it last updated it and why the last check failed. */
@Serializable data class ProviderUpdateStatus(val checkedAtMs: Long = 0, val updatedAtMs: Long = 0, val updatedTo: String? = null,
    val failure: String? = null)

/** Provider tokens and settings stay in protected app data and outside portable configuration exports. */
class ProviderStore(val root: File, internal val protection: ProviderFileProtection = providerFileProtection()) {
    internal val cookieJars = java.util.concurrent.ConcurrentHashMap<String, ProviderCookieJar>()
    internal val signedSessionLocks: ConcurrentHashMap<String, Any> get() = diskGroup.signedSessionLocks
    private val platformSessionCallback by lazy { providerSessionCallback() }
    @Volatile private var configuredSessionCallback: String? = null
    internal var defaultSessionCallback: String
        get() = configuredSessionCallback ?: platformSessionCallback
        set(value) { configuredSessionCallback = value }
    private val file = File(root.apply { check(isDirectory || mkdirs()); ownerOnly() }, "providers.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Mutex()
    private val diskGroup = diskGroups.computeIfAbsent(file.canonicalPath) { DiskGroup() }
    private val diskLock = diskGroup.lock
    var recoveryMessage: String? = null
        private set
    private val mutable = MutableStateFlow(load())
    val state = mutable.asStateFlow()

    init {
        synchronized(diskLock) {
            // Register and load under one lock: a late write from the manager being
            // replaced must reach the new manager before or after its registration.
            val current = load()
            mutable.value = current
            if (recoveryMessage == null) {
                diskGroup.stores.removeAll { it.get() == null }
                diskGroup.stores.add(WeakReference(this))
            }
        }
    }

    internal fun cookieGeneration(name: String): AtomicLong = diskGroup.cookieGenerations.computeIfAbsent(name) { AtomicLong() }
    internal fun cookieSnapshot(name: String): Triple<List<StoredProviderCookie>, AtomicLong, Long> = synchronized(diskLock) {
        val generation = cookieGeneration(name)
        Triple(mutable.value.cookies[name].orEmpty(), generation, generation.get())
    }

    private fun publish(next: ProviderState) {
        val peers = diskGroup.stores.iterator()
        while (peers.hasNext()) {
            val peer = peers.next().get()
            if (peer == null) peers.remove()
            else if (peer.recoveryMessage == null) peer.mutable.value = next
        }
    }

    private fun load(): ProviderState = synchronized(diskLock) {
        if (!file.exists()) return@synchronized ProviderState()
        try {
            require(file.length() <= MAX_BYTES + 64 * 1024)
            val bytes = protection.open(file.readBytes())
            require(bytes.size <= MAX_BYTES)
            json.decodeFromString<ProviderState>(ProviderPackages.utf8(bytes)).also { validate(it) }
        } catch (_: Exception) {
            recoveryMessage = "Provider settings could not be opened. Their original file was left untouched."
            ProviderState()
        }
    }

    suspend fun update(change: (ProviderState) -> ProviderState) = lock.withLock { withContext(Dispatchers.IO) {
        synchronized(diskLock) {
            check(recoveryMessage == null) { recoveryMessage.orEmpty() }
            // Retry/reconfiguration can briefly overlap two managers. A cookie or settings
            // write from the older instance must not overwrite a newer token or enable choice.
            val current = load()
            check(recoveryMessage == null) { recoveryMessage.orEmpty() }
            val next = change(current).also { validate(it) }
            if (next == current) { publish(current); return@synchronized }
            val bytes = json.encodeToString(next).toByteArray(Charsets.UTF_8)
            require(bytes.size <= MAX_BYTES) { "Provider settings exceed the 4 MB storage limit" }
            val temporary = File.createTempFile("providers-", ".part", root)
            try {
                temporary.ownerOnly()
                temporary.outputStream().use { it.write(protection.seal(bytes)); it.fd.sync() }
                move(temporary, file)
                publish(next)
            } finally { temporary.delete() }
        }
    } }

    private fun validate(state: ProviderState) {
        require(state.version == 1 && state.installed.size <= 100 && state.repositories.size <= 30 && state.held.size <= 100 && state.noticed.size <= 500 && state.syncPending.size <= 200)
        require(state.installed.map { it.manifest.name }.distinct().size == state.installed.size)
        require(state.cookies.size <= 100 && state.cookies.values.all { values -> values.size <= 512 &&
            values.sumOf { it.origin.length.toLong() + it.value.length } <= 512 * 1024 && values.all { it.origin.length <= 512 && it.value.length <= 8_192 } })
        state.installed.forEach { item ->
            item.manifest.validate()
            require(item.sha256.matches(Regex("[a-f0-9]{64}")))
        }
    }

    internal companion object {
        const val MAX_BYTES = 4L * 1024 * 1024
        private class DiskGroup {
            val lock = Any()
            val stores = ArrayList<WeakReference<ProviderStore>>()
            val cookieGenerations = ConcurrentHashMap<String, AtomicLong>()
            val signedSessionLocks = ConcurrentHashMap<String, Any>()
        }
        private val diskGroups = ConcurrentHashMap<String, DiskGroup>()
        fun move(source: File, target: File) {
            try { Files.move(source.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            catch (_: java.nio.file.AtomicMoveNotSupportedException) { Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING) }
        }
    }
}
