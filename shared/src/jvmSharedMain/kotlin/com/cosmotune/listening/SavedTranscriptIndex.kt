package com.cosmotune.listening

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
data class TranscriptExcerpt(val positionMs: Long, val text: String, val endMs: Long = positionMs, val marked: Boolean = false)

@Serializable
data class IndexedTranscript(val key: String, val title: String, val excerpts: List<TranscriptExcerpt>)

/** Only transcripts the listener opened are indexed. No audio, credentials or stream URLs are kept here. */
object SavedTranscriptIndex {
    private val gate = Mutex()
    private val data = MutableStateFlow<List<IndexedTranscript>>(emptyList())
    val state = data.asStateFlow()
    private var file: File? = null

    fun configure(path: File) {
        file = path
        data.value = runCatching {
            path.takeIf { it.length() in 1..8_000_000L }
                ?.let { Json.decodeFromString<List<IndexedTranscript>>(it.readText()) }
        }.getOrNull().orEmpty()
    }

    fun cached(key: String): List<TranscriptExcerpt>? = data.value.firstOrNull { it.key == key }?.excerpts

    suspend fun save(key: String, title: String, lines: List<TranscriptExcerpt>) = edit { entries ->
        val previous = entries.firstOrNull { it.key == key }?.excerpts.orEmpty()
        val marks = previous.filter { it.marked }.associateBy { it.positionMs to it.text }
        val excerpts = lines.asSequence().filter { it.text.isNotBlank() }.take(2_000)
            .map { line ->
                val text = line.text.take(300)
                line.copy(text = text, marked = (line.positionMs to text) in marks)
            }.toList()
        if (excerpts.isEmpty()) entries else {
            val ids = excerpts.mapTo(HashSet()) { it.positionMs to it.text }
            val kept = marks.filterKeys { it !in ids }.values + excerpts
            (listOf(IndexedTranscript(key, title.take(240), kept.take(2_000))) + entries.filterNot { it.key == key })
                .sortedByDescending { doc -> doc.excerpts.any { it.marked } }.take(12)
        }
    }

    suspend fun clear() = edit { emptyList() }

    suspend fun toggleMark(key: String, positionMs: Long, text: String) = edit { entries ->
        entries.map { item ->
            if (item.key != key) item else item.copy(excerpts = item.excerpts.map { line ->
                if (line.positionMs == positionMs && line.text == text.take(300)) line.copy(marked = !line.marked) else line
            })
        }
    }

    private suspend fun edit(change: (List<IndexedTranscript>) -> List<IndexedTranscript>) = withContext(Dispatchers.IO) {
        gate.withLock {
            val next = change(data.value)
            data.value = next
            val target = file ?: return@withLock
            runCatching {
                target.parentFile?.mkdirs()
                val temporary = File(target.parentFile, "${target.name}.tmp")
                temporary.writeText(Json.encodeToString(next))
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            Unit
        }
    }
}
