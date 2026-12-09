package com.cosmotune.providers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The app-wide update check: provider packages ([ProviderAutoUpdater]), then Watch scripts, then one notice for each update newly
 * held for the owner's OK. The desktop runs it on [startTimer]; Android runs [runOnce] from WorkManager.
 */
object ProviderAutoUpdates {
    @Volatile private var logger: (String) -> Unit = {}
    val updater = ProviderAutoUpdater({ logger(it) })
    val sync = ProviderPackageSync.forHub(updater) { logger(it) }

    fun configureLog(log: (String) -> Unit) { logger = log }

    /** The app's providers once they have loaded, or null after 20 s. */
    suspend fun hubManager(): ProviderManager? = withTimeoutOrNull(20_000) { ProviderHub.state.first { !it.loading } }?.manager

    /** One check of everything; a failing part is logged and the rest still run. */
    suspend fun runOnce(manager: ProviderManager, updater: ProviderAutoUpdater = this.updater, scripts: suspend () -> Unit,
        notify: (title: String, text: String) -> Unit) {
        guarded("sync records") { ProviderPackageSync({ manager }, updater) { logger(it) }.retryPending() }
        guarded("packages") { updater.check(manager) }
        if (manager.store.state.value.autoUpdate) guarded("watch scripts") { scripts() }
        guarded("notice") { announce(manager, notify) }
    }

    /** Each held update is announced once on this device; the Provider packages page keeps showing it until it is approved. */
    suspend fun announce(manager: ProviderManager, notify: (title: String, text: String) -> Unit) {
        val state = manager.store.state.value
        val fresh = state.held.filterValues { it.sha256 !in state.noticed }
        if (fresh.isEmpty()) return
        fresh.forEach { (name, held) ->
            val title = state.installed.find { it.manifest.name == name }?.manifest?.title ?: name
            notify("Provider update waiting for your OK",
                "$title ${held.version} wants to ${held.asks.joinToString(", ")}. Open Sources > Provider packages to review it.")
        }
        manager.store.update { old ->
            old.copy(noticed = (old.noticed + fresh.values.map { it.sha256 }).filter { sha -> old.held.values.any { it.sha256 == sha } }.toSet())
        }
    }

    /** The desktop's timer: a first check [firstDelayMs] after start, then every [everyMs]. */
    fun startTimer(scope: CoroutineScope, scripts: suspend () -> Unit, notify: (String, String) -> Unit,
        firstDelayMs: Long = 2 * 60_000L, everyMs: Long = 6 * 60 * 60_000L): Job = scope.launch {
        delay(firstDelayMs)
        while (true) {
            hubManager()?.let { runOnce(it, scripts = scripts, notify = notify) }
            delay(everyMs)
        }
    }

    private suspend fun guarded(part: String, block: suspend () -> Unit) {
        try { block() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { logger("provider update: $part failed (${error.javaClass.simpleName})") }
    }
}
