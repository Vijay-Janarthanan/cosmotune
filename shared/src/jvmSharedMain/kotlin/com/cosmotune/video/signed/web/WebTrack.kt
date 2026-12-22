package com.cosmotune.video.signed.web

import com.metrolist.innertubex.sabr.SabrChunk
import com.metrolist.innertubex.sabr.SabrFailureKind
import com.metrolist.innertubex.sabr.findSabrProtocolException
import java.io.IOException
import java.util.TreeMap
import java.util.TreeSet
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** YouTube refused the stream itself: only a fresh answer for the video can help, as with an address that stopped working. */
internal class WebStreamRefused(message: String) : IOException(message)

/**
 * One track (a picture quality or a sound) of a website stream, readable like a file.
 *
 * The website's player is sent the track piece by piece from a moment it names; a player here reads bytes from anywhere. The pieces say
 * which bytes they are, so they are kept around the reader ([behindBytes] and [aheadBytes]) and handed out by place. A read of what is
 * neither here nor about to come starts the stream at the moment that byte belongs to ([SegmentIndex]).
 *
 * Two places are streamed at once: after a jump a player's old connection reads on for a moment, and one stream would be pulled back
 * and forth between the two. A third place takes over the one read longest ago. Of more readers than that waiting, only the newest
 * may move a stream: they are the player's last jump, and nothing says that the older ones were abandoned.
 *
 * @param open starts the stream at a moment. `otherToken` asks for the second way of proving the request, after the first was refused.
 */
internal class WebTrack(
    val length: Long,
    private val durationMs: Long,
    private val scope: CoroutineScope,
    private val aheadBytes: Long,
    private val behindBytes: Long,
    private val idleMs: Long = 60_000,
    private val skipBytes: Long = aheadBytes / 8,
    private val open: (startMs: Long, otherToken: Boolean, readerMs: () -> Long) -> Flow<SabrChunk>,
) {
    /**
     * One started stream and what it brought: [target] is the byte it was started for, [next] the first byte it has not delivered yet,
     * [cursor] where it is read. Everything but [cursor] is guarded by [lock].
     */
    private class Run(val target: Long, val startMs: Long, val otherToken: Boolean, var next: Long, var lastRead: Long) {
        val pieces = TreeMap<Long, ByteArray>()
        val cursor = MutableStateFlow(target)
        var job: Job? = null
        var delivered = false
        var running = true
    }

    /** The memory its pieces take. */
    val keptBytes: Long get() = lock.withLock { runs.sumOf { run -> run.pieces.values.sumOf { it.size.toLong() } } }

    private val lock = ReentrantLock()
    private val moved = lock.newCondition()

    // Everything below is guarded by [lock].
    private val runs = ArrayList<Run>()
    private var reads = 0L
    private val waiting = TreeSet<Long>()
    private var arrivals = 0L
    private var head: ByteArray? = null
    private var index: SegmentIndex? = null
    private var otherToken = false
    private var failures = 0
    private var failure: Throwable? = null
    private var refused = false
    private var closed = false

    /**
     * Reads up to [count] bytes at [position], waiting for the first of them; -1 at the end of the track. Throws [WebStreamRefused] when
     * YouTube refuses the stream, another [IOException] when it cannot be reached, is closed or [gone] says that nobody waits any more.
     */
    fun read(position: Long, into: ByteArray, offset: Int, count: Int, gone: () -> Boolean = { false }): Int {
        if (position >= length) return -1
        if (count == 0) return 0
        lock.withLock {
            val arrival = ++arrivals
            try {
                while (true) {
                    if (closed) throw IOException("the stream was closed")
                    val n = copy(position, into, offset, count)
                    if (n > 0) {
                        failures = 0
                        return n
                    }
                    if (refused) throw WebStreamRefused("YouTube refused the stream")
                    if (gone()) throw IOException("the reader left")
                    waiting += arrival
                    if (waiting.tailSet(arrival, false).size < PLACES) want(position)
                    moved.await(WAIT_STEP_MS, TimeUnit.MILLISECONDS)
                }
            } finally {
                // An older reader may be next now.
                if (waiting.remove(arrival)) moved.signalAll()
            }
        }
    }

    private fun copy(position: Long, into: ByteArray, offset: Int, count: Int): Int {
        fun from(start: Long, bytes: ByteArray): Int {
            val skip = position - start
            if (skip >= bytes.size) return 0
            val n = minOf(count.toLong(), bytes.size - skip).toInt()
            System.arraycopy(bytes, skip.toInt(), into, offset, n)
            return n
        }
        head?.let { from(0, it) }?.takeIf { it > 0 }?.let { return it }
        for (run in runs) {
            val piece = run.pieces.floorEntry(position) ?: continue
            val n = from(piece.key, piece.value)
            if (n > 0) {
                run.readAt(position + n)
                return n
            }
        }
        return 0
    }

    private fun Run.readAt(position: Long) {
        lastRead = ++reads
        cursor.value = position
    }

    /** Sees to it that [position] is on its way. */
    private fun want(position: Long) {
        // Without the head nothing says where a byte is: it comes first, whatever was asked for.
        if (head == null && runs.any { it.running }) return
        // A little further on is waited for, and so is the rest of a segment that is coming; a longer jump starts at its own moment
        // instead of fetching all that lies between.
        val segment = index?.at(position)
        val coming = runs.firstOrNull { run ->
            run.running && when {
                position < run.next -> !run.delivered && position >= run.target
                // Started for about here and still on its way: where an index is missing, a stream starts well before its target.
                run.next <= run.target && position >= run.target && position - run.target <= skipBytes -> true
                else -> position - run.next <= skipBytes || segment != null && segment.startByte <= run.next
            }
        }
        if (coming != null) return coming.readAt(position)
        if (failures >= ATTEMPTS) {
            failures = 0
            if (failure?.findSabrProtocolException() != null) {
                refused = true
                throw WebStreamRefused("the stream could not be read: ${failure?.message}")
            }
            throw IOException("the stream does not arrive", failure)
        }
        val startMs = when {
            head == null || position < head!!.size -> 0L
            // The middle of the segment: rounding at either end cannot ask for its neighbour.
            segment != null -> (segment.startMs + segment.endMs) / 2
            else -> (durationMs * position / length - GUESS_BACK_MS).coerceAtLeast(0)
        }
        while (runs.size >= PLACES) runs.remove(runs.minBy { it.lastRead }.also { it.job?.cancel() })
        start(position, startMs)
    }

    private fun start(target: Long, startMs: Long) {
        val fresh = Run(target, startMs, otherToken, target, ++reads)
        runs += fresh
        val pause = failures * RETRY_MS
        fresh.job = scope.launch {
            try {
                delay(pause)
                open(startMs, fresh.otherToken) { lock.withLock { index?.at(fresh.cursor.value)?.startMs } ?: startMs }.collect { chunk -> take(fresh, chunk) }
                ended(fresh, null)
                forgetWhenUnread(fresh)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                ended(fresh, e)
                forgetWhenUnread(fresh)
            }
        }
    }

    /** What a finished stream brought stays for as long as it is read. */
    private suspend fun forgetWhenUnread(run: Run) {
        var seen = run.cursor.value
        while (true) seen = withTimeoutOrNull(idleMs) { run.cursor.first { it != seen } } ?: break
        lock.withLock { runs.remove(run) }
    }

    private suspend fun take(run: Run, chunk: SabrChunk) {
        lock.withLock {
            if (run !in runs || closed) throw CancellationException("another stream took over")
            if (chunk.isInitialization) {
                if (head == null && chunk.startRange == 0L) {
                    head = chunk.data
                    index = SegmentIndex.of(chunk.data)
                }
                if (!run.delivered) run.next = maxOf(run.next, chunk.endRangeExclusive)
            } else {
                if (!run.delivered && chunk.startRange > run.target && run.target >= (head?.size ?: 0) && run.startMs > 0) {
                    // Started too late (a guess, or an index that rounds differently): once more, from further back.
                    val back = maxOf(GUESS_BACK_MS, 2 * ((chunk.startMs ?: run.startMs) - run.startMs))
                    runs.remove(run)
                    start(run.target, (run.startMs - back).coerceAtLeast(0))
                    throw CancellationException("started too late")
                }
                run.delivered = true
                run.pieces[chunk.startRange] = chunk.data
                run.next = chunk.endRangeExclusive
                run.pieces.headMap(run.cursor.value).entries.removeIf { (at, bytes) -> at + bytes.size < run.cursor.value - behindBytes }
            }
            moved.signalAll()
        }
        while (run.next - run.cursor.value > aheadBytes) {
            // A player that stopped reading (paused, another quality, another video) keeps neither a connection nor the memory.
            if (withTimeoutOrNull(idleMs) { run.cursor.first { run.next - it <= aheadBytes } } == null) {
                lock.withLock { runs.remove(run) }
                throw CancellationException("nobody reads")
            }
        }
    }

    private fun ended(run: Run, error: Throwable?) = lock.withLock {
        if (run !in runs) return@withLock
        run.running = false
        val protocol = error?.findSabrProtocolException()
        when {
            protocol?.kind == SabrFailureKind.ATTESTATION_REQUIRED && !run.otherToken -> otherToken = true
            protocol?.kind == SabrFailureKind.ATTESTATION_REQUIRED || protocol?.kind == SabrFailureKind.RELOAD_PLAYER -> refused = true
            protocol?.httpStatusCode in REFUSALS -> refused = true
            else -> { failures++; failure = error }
        }
        moved.signalAll()
    }

    fun close() = lock.withLock {
        closed = true
        runs.forEach { it.job?.cancel() }
        runs.clear()
        moved.signalAll()
    }

    private companion object {
        const val PLACES = 2
        const val WAIT_STEP_MS = 250L
        const val ATTEMPTS = 3
        const val RETRY_MS = 300L
        const val GUESS_BACK_MS = 10_000L
        val REFUSALS = setOf(401, 403, 404, 410)
    }
}
