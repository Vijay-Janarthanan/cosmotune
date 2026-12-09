package com.cosmotune.music.desktop

import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.sources.RecordingFingerprint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal suspend fun localRecordingSample(song: Song): RecordingFingerprint.Sample? = withContext(Dispatchers.IO) {
    val file = song.localPath?.let(::File)
        ?: song.localUri?.takeIf { it.startsWith("file:") }?.let { File(URI(it)) } ?: return@withContext null
    if (!file.isFile) return@withContext null
    val rate = 8_000
    val samples = FloatArray(rate * RecordingFingerprint.SECONDS)
    val decoder = DesktopAudioDecoder()
    try {
        decoder.open(file.absolutePath, requested = DesktopPcmFormat(rate, 1, 2)).getOrThrow()
        var filled = 0
        while (filled < samples.size) {
            currentCoroutineContext().ensureActive()
            val block = decoder.read() ?: break
            val words = ByteBuffer.wrap(block).order(ByteOrder.nativeOrder()).asShortBuffer()
            repeat(minOf(samples.size - filled, words.remaining())) { samples[filled++] = words.get() / 32768f }
        }
        RecordingFingerprint.Sample(samples.copyOf(filled), rate)
    } finally {
        decoder.close()
    }
}
