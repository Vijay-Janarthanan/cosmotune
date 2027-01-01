package com.cosmotune.music.desktop

import java.util.concurrent.locks.ReentrantLock
import java.util.concurrent.TimeUnit
import kotlin.concurrent.withLock

/** What [DesktopDecodeAhead] reads from: a decoder, or a stand-in for one in tests. */
internal interface DesktopSampleSource {
    /** The next block as interleaved floats, or null at the end. The array may be reused. */
    fun readSamples(): FloatArray?

    /** How much of the array [readSamples] returned is actually this block. */
    val sampleCount: Int

    fun seek(micros: Long): Boolean

    fun close()
}

/** A bounded read ran out of time while the decoder was still live. This is distinct from EOF. */
internal class DesktopDecodePending : RuntimeException(null, null, false, false)

/**
 * Decodes a track a few seconds ahead of the speakers, on a thread of its own.
 *
 * The audio thread used to call the decoder directly, and the decoder reads straight from the
 * network: a YouTube stream stops for a whole 512 KiB range request every half-minute or so, and a
 * lossless stream waits on its socket whenever the connection hiccups. WASAPI holds only a fifth
 * of a second, so any read slower than that was heard as a gap of a few milliseconds. Here those
 * waits land on this thread while the audio thread plays what was decoded earlier.
 *
 * Only this thread touches [source] once constructed — seeks and the close are handed to it — so
 * the native decoder never sees two threads.
 */
internal class DesktopDecodeAhead(
    private val source: DesktopSampleSource,
    val outputFormat: DesktopPcmFormat,
    val durationUs: Long?,
    val measuredFormat: DesktopStreamFormat?,
    /** How far ahead to decode, in samples across all channels. */
    private val aheadSamples: Int = outputFormat.sampleRate * outputFormat.channels * AHEAD_SECONDS,
    name: String = "Cosmotune-Decode",
) {

    private val lock = ReentrantLock()
    /** Signalled when there is something for the audio thread to take. */
    private val ready = lock.newCondition()
    /** Signalled when the worker has room, a seek, or a close to act on. */
    private val wake = lock.newCondition()

    private val queue = ArrayDeque<FloatArray>()
    private var queuedSamples = 0
    private var ended = false
    private var failed = false
    private var failure: Throwable? = null
    private var interrupted = false
    private var closed = false
    private var pendingSeekUs: Long? = null
    /** Bumped by every seek, so a block decoded before it is never played after it. */
    private var generation = 0
    /** Whether a block has been handed out since the last seek; a wait before the first is a load. */
    private var started = false

    /** How much of the array [readSamples] returned is actually this block. */
    var sampleCount: Int = 0
        private set

    val hasBufferedAudio: Boolean get() = lock.withLock { queue.isNotEmpty() }
    val bufferedFrames: Int get() = lock.withLock { queuedSamples / outputFormat.channels }

    /** Never block the audio thread for an upgrade. A miss leaves this decoder untouched. */
    fun trimForUpgrade(frames: Long): Boolean = lock.withLock {
        if (closed || failed || frames !in 0L until (queuedSamples / outputFormat.channels).toLong()) return false
        var samples = frames.toInt() * outputFormat.channels
        queuedSamples -= samples
        while (samples > 0) {
            val block = queue.removeFirst()
            if (samples < block.size) queue.addFirst(block.copyOfRange(samples, block.size))
            samples -= block.size
        }
        wake.signal()
        true
    }

    /** Snapshot the next few milliseconds for a short, click-free change of decoder. */
    fun overlap(): FloatArray = lock.withLock {
        val size = minOf(queuedSamples, outputFormat.sampleRate / 100 * outputFormat.channels)
        val samples = FloatArray(size)
        var position = 0
        for (block in queue) {
            val n = minOf(block.size, size - position)
            block.copyInto(samples, position, 0, n)
            position += n
            if (position == size) break
        }
        samples
    }

    fun blendIn(previous: FloatArray, previousRate: Int) = lock.withLock {
        val channels = outputFormat.channels
        val rate = outputFormat.sampleRate
        var frame = 0
        val total = minOf(queuedSamples / channels, (previous.size.toLong() / channels * rate / previousRate).toInt())
        if (total < 2) return@withLock
        for (block in queue) {
            for (sample in block.indices step channels) {
                if (frame == total) return@withLock
                val from = (frame.toLong() * previousRate / rate).toInt() * channels
                val mix = frame.toFloat() / (total - 1)
                for (channel in 0 until channels)
                    block[sample + channel] = previous[from + channel] * (1f - mix) + block[sample + channel] * mix
                frame++
            }
        }
    }
    val readFailed: Boolean get() = lock.withLock { failed }

    /** What the decoder threw when [readFailed]; null for a failure it did not explain. */
    val readFailure: Throwable? get() = lock.withLock { failure }

    private val worker = Thread(::decodeLoop, name).apply {
        isDaemon = true
        // Above the UI, below the audio thread itself.
        priority = Thread.NORM_PRIORITY + 1
        start()
    }

    /** The next decoded block, waiting for the decoder only if it has fallen behind. */
    fun readSamples(waitMs: Long? = null): FloatArray? = lock.withLock {
        if (queue.isEmpty() && !ended && !closed) {
            val waitedFrom = System.nanoTime()
            var remainingNanos = waitMs?.let(TimeUnit.MILLISECONDS::toNanos)
            while (queue.isEmpty() && !ended && !closed) {
                if (interrupted) {
                    interrupted = false
                    throw DesktopDecodePending()
                }
                val remaining = remainingNanos
                if (remaining == null) ready.await()
                else {
                    if (remaining <= 0) throw DesktopDecodePending()
                    remainingNanos = ready.awaitNanos(remaining)
                }
            }
            val waitedMs = (System.nanoTime() - waitedFrom) / 1_000_000
            if (started && waitedMs >= STARVED_LOG_MS) {
                DesktopTrackLog.log("decode-ahead ran dry: the audio thread waited ${waitedMs}ms for the decoder")
            }
        }
        val block = queue.removeFirstOrNull()
        if (block == null) {
            sampleCount = 0
            return null
        }
        queuedSamples -= block.size
        started = true
        wake.signal()
        sampleCount = block.size
        block
    }

    /**
     * Lets an unbounded [readSamples] wait go, as [DesktopDecodePending], so the audio thread can
     * act on a command — a stall recovery — while the decoder is still stuck in a read.
     */
    fun interruptWait() {
        lock.withLock {
            interrupted = true
            ready.signalAll()
        }
    }

    /** Moves to [micros]; whatever was decoded ahead of the old position is thrown away. */
    fun seek(micros: Long): Boolean {
        lock.withLock {
            generation++
            queue.clear()
            queuedSamples = 0
            ended = false
            failed = false
            failure = null
            started = false
            pendingSeekUs = micros
            wake.signal()
        }
        return true
    }

    /** Stops decoding; the decoder itself is closed by the worker, once any read in flight returns. */
    fun close() {
        lock.withLock {
            closed = true
            queue.clear()
            queuedSamples = 0
            wake.signal()
            ready.signalAll()
        }
    }

    private fun decodeLoop() {
        try {
            while (true) {
                var seekTo: Long? = null
                val decodingFor = lock.withLock {
                    while (!closed && pendingSeekUs == null && (ended || queuedSamples >= aheadSamples)) {
                        wake.await()
                    }
                    if (closed) return
                    seekTo = pendingSeekUs
                    pendingSeekUs = null
                    generation
                }
                val micros = seekTo
                if (micros != null) {
                    if (!source.seek(micros)) DesktopTrackLog.log("decode-ahead: seek to ${micros / 1_000}ms failed")
                    continue
                }

                var decodeFailed = false
                var thrown: Throwable? = null
                val decoded = try {
                    source.readSamples()?.copyOf(source.sampleCount)
                } catch (failure: Exception) {
                    if (failure is InterruptedException) throw failure
                    DesktopTrackLog.log("decode-ahead: decoder failed, ending the track: ${failure.message}")
                    decodeFailed = true
                    thrown = failure
                    null
                }
                lock.withLock {
                    // A seek came in while this block was being read; it belongs to the old position.
                    if (decodingFor != generation) return@withLock
                    // Close came in while this block was being read. Committing it would leave the
                    // queue non-empty after close, and the caller's very next readSamples() — which
                    // the contract says is null — would return this block instead. Seen on Windows
                    // CI, where scheduling lets the caller's close win this race consistently;
                    // Linux's timing hides it. The block dies with the closed reader.
                    if (closed) return@withLock
                    if (decoded == null) {
                        ended = true
                        failed = decodeFailed
                        failure = thrown
                    } else if (decoded.isNotEmpty()) {
                        queue.addLast(decoded)
                        queuedSamples += decoded.size
                    }
                    ready.signalAll()
                }
            }
        } catch (_: InterruptedException) {
            // Closing the app; the decoder goes with the process.
        } finally {
            lock.withLock {
                if (!closed) { ended = true; failed = true }
                ready.signalAll()
            }
            runCatching { source.close() }
        }
    }

    private companion object {
        /** Long enough to ride out a slow range request or a reconnect. */
        const val AHEAD_SECONDS = 8

        /** Waits shorter than this are ordinary scheduling, not a network stall worth logging. */
        const val STARVED_LOG_MS = 20L
    }
}
