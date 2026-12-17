package com.cosmotune.music.desktop

import com.cosmotune.music.data.model.Song
import com.cosmotune.ui.home.PREVIEW_DURATION_MS
import com.cosmotune.ui.home.PreviewAudio
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** A separate short-lived line keeps the paused deck and its queue intact. */
internal class DesktopPreviewAudio(private val gain: () -> Float) : PreviewAudio {
    override suspend fun play(song: Song, paused: () -> Boolean, onPosition: (Long) -> Unit) {
        val stream = DesktopStreamClient.resolve(song, maxKbps = 160).getOrThrow()
        withContext(Dispatchers.IO) {
            val decoder = DesktopAudioDecoder()
            val format = AudioFormat(RATE.toFloat(), 16, 2, true, false)
            val mixer = DesktopAudioDevices.mixerFor(DesktopAudioDevices.selected.value)
            val line = if (mixer != null) AudioSystem.getSourceDataLine(format, mixer.mixerInfo)
                else AudioSystem.getSourceDataLine(format)
            try {
                decoder.open(stream.url, stream.headers, DesktopPcmFormat(RATE, 2, 4, isFloat = true),
                    windowed = stream.windowedReads, transport = stream.transport).getOrThrow()
                ensureActive()
                line.open(format, RATE / 10 * 4)
                val limit = PREVIEW_DURATION_MS * RATE / 1000L
                var written = 0L
                var bytes = ByteArray(0)
                while (written < limit) {
                    ensureActive()
                    ready(line, paused)
                    val block = decoder.readSamples() ?: break
                    ensureActive()
                    val samples = minOf(decoder.sampleCount, ((limit - written) * 2).toInt())
                    if (bytes.size < samples * 2) bytes = ByteArray(samples * 2)
                    val volume = gain().coerceIn(0f, 1f)
                    for (i in 0 until samples) {
                        val value = (block[i] * volume * 32767f).roundToInt().coerceIn(-32768, 32767)
                        bytes[2 * i] = value.toByte()
                        bytes[2 * i + 1] = (value shr 8).toByte()
                    }
                    written += line.write(bytes, 0, samples * 2) / 4
                    onPosition(line.longFramePosition * 1000L / RATE)
                }
                check(written > 0)
                line.drain()
            } finally {
                try {
                    if (line.isOpen) {
                        line.stop()
                        line.flush()
                        line.close()
                    }
                } finally {
                    decoder.close()
                }
            }
        }
    }

    private suspend fun ready(line: SourceDataLine, paused: () -> Boolean) {
        if (paused()) {
            line.stop()
            while (paused()) delay(60)
        }
        if (!line.isRunning) line.start()
    }

    private companion object {
        const val RATE = 44_100
    }
}
