package com.cosmotune.music.playback.smart

import android.content.Context
import android.media.MediaDataSource
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.sources.RecordingFingerprint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

@OptIn(UnstableApi::class)
internal suspend fun localRecordingSample(context: Context, song: Song): RecordingFingerprint.Sample? = withContext(Dispatchers.IO) {
    val uri = song.localUri?.let(Uri::parse) ?: song.localPath?.let { Uri.fromFile(File(it)) } ?: return@withContext null
    if (uri.scheme !in setOf("file", "content")) return@withContext null
    val active = currentCoroutineContext()
    val descriptor = context.contentResolver.openFileDescriptor(uri, "r") ?: return@withContext null
    ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { stream ->
        val channel = stream.channel
        val source = object : MediaDataSource() {
            override fun getSize(): Long = channel.size()
            override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
                channel.read(ByteBuffer.wrap(buffer, offset, size), position)
            override fun close() = Unit
        }
        val decoded = AudioDecoder.decodeRegion(source, 0.0, RecordingFingerprint.SECONDS.toDouble()) { !active.isActive }
        decoded?.first?.let { RecordingFingerprint.Sample(it.samples, it.sampleRate.toInt()) }
    }
}
