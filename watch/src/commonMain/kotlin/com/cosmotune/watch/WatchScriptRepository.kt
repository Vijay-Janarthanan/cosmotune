package com.cosmotune.watch

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

internal val EMPTY_SCRIPT_REPOSITORIES: StateFlow<List<WatchScriptRepository>> = MutableStateFlow(emptyList())

/** The last accepted directory, kept separately from the selected scripts and their local permissions. */
@Serializable
data class WatchScriptRepository(
    val url: String,
    val name: String,
    val version: String?,
    val entries: List<WatchScriptEntry>,
    val id: String? = null,
)

@Serializable
data class WatchScriptEntry(
    val id: String, val name: String, val url: String, val description: String = "",
    val version: String? = null, val enabled: Boolean = true,
    val supportedTypes: List<String> = emptyList(), val idTypes: List<String> = emptyList(),
    val sha256: String? = null,
)

@Serializable
data class WatchScriptRevision(val url: String, val sha256: String, val entry: WatchScriptEntry?, val name: String?)

enum class ScriptChange { ADDED, CHANGED, REMOVED, DISABLED, UNCHANGED }

data class WatchScriptChange(
    val entry: WatchScriptEntry,
    val change: ScriptChange,
    val installedId: String? = null,
    val installedName: String? = null,
    val enabled: Boolean = true,
    val pinned: Boolean = false,
    /** Older versions stored only a standalone URL. Linking it requires an explicit selection. */
    val linkExisting: Boolean = false,
    /** For repositories without file hashes, an enabled installation can be checked during an explicit review. */
    val reviewedSha256: String? = null,
    val checkFailed: Boolean = false,
) {
    val selectable: Boolean get() = change != ScriptChange.REMOVED && change != ScriptChange.DISABLED && enabled && !checkFailed
}

data class WatchRepositoryPreview internal constructor(
    val repository: WatchScriptRepository,
    val changes: List<WatchScriptChange>,
    internal val previous: WatchScriptRepository?,
)
