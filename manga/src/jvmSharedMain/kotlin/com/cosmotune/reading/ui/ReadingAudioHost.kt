package com.cosmotune.reading.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.cosmotune.music.data.model.Song
import com.cosmotune.reading.data.ReadingAudioMath
import com.cosmotune.reading.data.ReadingAudiobook
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** One file of an audiobook as the app's player takes it: [url] is an http(s) address, a file path or an Android document address. */
class ReadingAudioItem(val id: String, val title: String, val author: String, val url: String, val artwork: String?) {
    /** The player's song for it: played from [url] directly, named as an audiobook. */
    fun song(): Song {
        val path = url.takeIf { !it.contains("://") && !it.startsWith("content:") }
        return Song(videoId = id, title = title, artist = author, thumbnailUrl = artwork,
            localUri = if (path != null) java.io.File(path).toURI().toString() else url, localPath = path, albumName = "Read, Audiobook")
    }
}

/**
 * The app's player, lent to Read for audiobooks: they play there (in the background, on the lock screen, with Music's small
 * player), and Read follows what it plays. The host sets the fields below as the player changes and gives the ways to control it.
 */
class ReadingAudioHost(
    val play: suspend (items: List<ReadingAudioItem>, index: Int, positionMs: Long) -> Unit,
    val toggle: () -> Unit,
    val seek: (Long) -> Unit,
    val speed: (Float) -> Unit,
) {
    var nowId by mutableStateOf<String?>(null)
    var playing by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var rate by mutableFloatStateOf(1f)
    internal var failed by mutableStateOf(false)
        private set

    internal class Start(val bookId: String, val fromMs: Long, val item: String, val offset: Long, val previous: String?) {
        var sent = false
        var accepted = false
        var sample: Long? = null
        var problem by mutableStateOf<String?>(null)
    }
    internal var start by mutableStateOf<Start?>(null)
        private set
    private var waiting: Job? = null

    internal fun clearStart() {
        start = null
        waiting?.cancel()
        waiting = null
    }

    /** One deadline covers refreshing access, installing the queue and hearing progress. A retry always reloads the file. */
    internal fun listen(scope: CoroutineScope, book: ReadingAudiobook, ready: suspend (ReadingAudiobook) -> ReadingAudiobook,
        fromMs: Long? = null, timeoutMs: Long = 15_000): Job {
        val resume = positionIn(book)?.takeIf {
            fromMs == null && start == null && !book.finished && !loading && !failed && (it > 0 || book.positionMs == 0L)
        }
        val at = fromMs ?: resume ?: if (book.finished) 0L else book.positionMs
        clearStart()
        val (index, offset) = ReadingAudioMath.locate(book.tracks, at)
        val attempt = Start(book.id, at, itemId(book.id, index), offset, nowId)
        start = attempt
        return scope.launch(start = CoroutineStart.LAZY) {
            try {
                withTimeoutOrNull<Unit>(timeoutMs) {
                    val fresh = if (resume == null) ready(book) else book
                    currentCoroutineContext().ensureActive()
                    if (start !== attempt) return@withTimeoutOrNull
                    attempt.sent = true
                    if (resume == null) playBook(fresh, at) else toggle()
                    awaitCancellation()
                }
                if (start === attempt) attempt.problem = "Playback hasn’t started. Retry from your saved place."
            } catch (cancelled: CancellationException) {
                if (start === attempt && attempt.problem == null) start = null
                throw cancelled
            } catch (_: Exception) {
                if (start === attempt) attempt.problem = "This recording couldn’t open. Check your connection and access."
            }
        }.also { waiting = it; it.start() }
    }

    /** Updates the fields from the player in one go. */
    fun update(nowId: String?, playing: Boolean, loading: Boolean, positionMs: Long, durationMs: Long, rate: Float,
        failed: Boolean = false) {
        val newFailure = failed && (!this.failed || this.nowId != nowId)
        this.nowId = nowId; this.playing = playing; this.loading = loading; this.positionMs = positionMs; this.durationMs = durationMs; this.rate = rate
        this.failed = failed
        val attempt = start ?: return
        if (nowId != attempt.item) {
            // The previous queue can remain visible during preparation. A new selection supersedes the request.
            if (nowId != null && (attempt.accepted || nowId != attempt.previous)) clearStart()
            return
        }
        if (!attempt.sent) return
        attempt.accepted = true
        when {
            newFailure -> {
                attempt.problem = "The player couldn’t start this recording."
                waiting?.cancel()
            }
            loading -> attempt.sample = null
            playing && !failed -> {
                // A queue ID or the initial jump to a saved position alone does not mean audio is advancing.
                val last = attempt.sample
                if (last != null && positionMs > last && positionMs > attempt.offset) clearStart() else attempt.sample = positionMs
            }
            !failed && attempt.sample != null -> clearStart() // Paused by the listener.
        }
    }

    companion object {
        /** The player's id for [bookId]'s track [index]. */
        fun itemId(bookId: String, index: Int) = "read:audio:$bookId:$index"
        /** The book and track an id of [itemId]'s names, or null for anything else the player holds. */
        fun parse(id: String?): Pair<String, Int>? {
            if (id == null || !id.startsWith("read:audio:")) return null
            val rest = id.removePrefix("read:audio:")
            return rest.substringBeforeLast(':') to (rest.substringAfterLast(':').toIntOrNull() ?: return null)
        }
    }
}

/** The player Read can use for audiobooks, from the host; null where there is none (Read then says listening needs the app). */
val LocalReadingAudio = staticCompositionLocalOf<ReadingAudioHost?> { null }
