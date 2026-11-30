package com.cosmotune.music.data.radio

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * The radios the listener kept from "Make a radio", newest first, in one file in the app's own files. Radio lists them as
 * stations; a tap builds the queue again from the same picks.
 */
object SavedRadios {
    private const val MAX = 40
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(SavedRadio.serializer())
    @Volatile private var file: File? = null
    private val state = MutableStateFlow<List<SavedRadio>>(emptyList())

    val radios: StateFlow<List<SavedRadio>> get() = state.asStateFlow()

    /** Gives the list its file and reads it; called once at start-up. */
    fun configure(file: File) {
        this.file = file
        state.value = runCatching { file.takeIf(File::isFile)?.readText()?.let { json.decodeFromString(serializer, it) } }
            .getOrNull().orEmpty().take(MAX)
    }

    /** Forgets everything in memory (tests). */
    internal fun reset(file: File? = null) {
        this.file = file
        state.value = emptyList()
    }

    /** Keeps a radio of [picks] at [variety] (the name made from the picks unless given); one with the same picks is replaced, not repeated. */
    fun save(picks: List<RadioPick>, variety: Float, name: String? = null, nowMs: Long = System.currentTimeMillis()): SavedRadio? {
        if (picks.isEmpty()) return null
        val keys = picks.map { it.key }.toSet()
        val old = state.value.firstOrNull { radio -> radio.picks.map { it.key }.toSet() == keys }
        val radio = SavedRadio(old?.id ?: UUID.randomUUID().toString(), name?.takeIf { it.isNotBlank() } ?: RadioBuilder.name(picks),
            picks, variety.coerceIn(0f, 1f), nowMs)
        put(radio)
        return radio
    }

    /** Puts [radio] back (Undo of a removal) or in first place. */
    fun put(radio: SavedRadio) {
        state.update { list -> (listOf(radio) + list.filterNot { it.id == radio.id }).take(MAX) }
        write()
    }

    fun remove(id: String) {
        state.update { list -> list.filterNot { it.id == id } }
        write()
    }

    private fun write() {
        val target = file ?: return
        runCatching {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, target.name + ".tmp")
            temp.writeText(json.encodeToString(serializer, state.value))
            if (!temp.renameTo(target)) { target.delete(); temp.renameTo(target) }
        }
    }
}
