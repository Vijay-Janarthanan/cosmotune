package com.cosmotune.music.desktop

import com.cosmotune.music.playback.smart.TransitionAudition
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Render a bounded audition with two independent decoders. No media session, tracker callbacks,
 * deck mutation, effects writes or queue edits. Only the audio thread writes to the real sink.
 */
internal object DesktopTransitionPreview {
    suspend fun render(edit: TransitionAudition.Edit, outgoing: DesktopStream, incoming: DesktopStream,
                       durationMs: Long, format: DesktopPcmFormat): FloatArray {
        val lead = TransitionAudition.LEAD_MS
        val span = lead + edit.choice.fadeMs
        require(format.channels in 1..2 && format.sampleRate in 8_000..192_000 && durationMs >= 3 * edit.choice.fadeMs)
        val outputFrames = ((span + lead) * format.sampleRate / 1000).toInt()
        val result = FloatArray(outputFrames * format.channels)
        val decoderFormat = format.copy(bytesPerSample = 4, isFloat = true)
        suspend fun add(stream: DesktopStream, first: Boolean) {
            val decoder = DesktopAudioDecoder()
            try {
                decoder.open(stream.url, stream.headers, decoderFormat, stream.windowedReads, stream.transport).getOrThrow()
                if (first) check(decoder.seek((durationMs - span) * 1_000))
                val source = decoder.outputFormat
                require(source.sampleRate in 8000..384000 && source.channels == format.channels)
                val input = FloatArray((span * source.sampleRate / 1000).toInt() * format.channels)
                var total = 0
                while (total < input.size) {
                    currentCoroutineContext().ensureActive()
                    val block = decoder.readSamples() ?: break
                    val size = minOf(decoder.sampleCount, input.size - total)
                    block.copyInto(input, total, 0, size)
                    total += size
                }
                check(total >= input.size - source.sampleRate * format.channels / 10)
                val offset = if (first) 0 else (lead * format.sampleRate / 1000).toInt()
                val frames = (span * format.sampleRate / 1000).toInt()
                for (frame in 0 until frames) {
                    val index = frame + offset
                    val ms = index * 1000L / format.sampleRate
                    val gain = (if (first) edit.outgoingGain(ms) else edit.incomingGain(ms)) * 0.70f
                    val position = frame.toDouble() * source.sampleRate / format.sampleRate
                    val base = position.toInt()
                    val fraction = (position - base).toFloat()
                    for (channel in 0 until format.channels) {
                        val at = base * format.channels + channel
                        val a = input[at]
                        val b = input.getOrElse(at + format.channels) { a }
                        result[index * format.channels + channel] += (a + (b - a) * fraction) * gain
                    }
                }
            } finally { decoder.close() }
        }
        add(outgoing, true)
        add(incoming, false)
        return result
    }
}
