package com.cosmotune.music.data.innertube

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject

/**
 * A Music browse response can expand to tens of thousands of objects. Admit the
 * request before Ktor buffers the body and keep the slot through projection to
 * app models. Interactive search, playback and account operations never wait on this lock.
 * A projection must finish synchronously. Request the next page after it returns.
 */
internal object MusicBrowseRequests {
    private val slot = Mutex()

    suspend fun <T> read(request: suspend () -> JsonObject, project: (JsonObject) -> T): T = background {
        val page = request()
        currentCoroutineContext().ensureActive()
        project(page)
    }

    /** For Home's automatic search and radio requests only. Browse already acquires the slot. */
    suspend fun <T> background(fetch: suspend () -> T): T = slot.withLock {
        currentCoroutineContext().ensureActive()
        fetch()
    }
}
