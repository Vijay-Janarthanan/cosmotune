package com.cosmotune.audio.karaoke

import com.cosmotune.music.data.Http
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Request

/** No automatic downloads. Verify the exact UVR release both when installing and before loading. */
internal object VocalModel {
    private const val SIZE = 29_704_436L
    private const val SHA256 = "f4f365207c56deb115bceedff3ad8fe98a751c745f9e370cecec6226b8b47184"
    private const val URL = "https://github.com/impin2rex/Laya/releases/download/models-v1/UVR_MDXNET_9482.onnx"

    fun verified(file: File): Boolean {
        if (file.length() != SIZE) return false
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val bytes = ByteArray(65536)
            while (true) {
                val count = input.read(bytes)
                if (count < 0) break
                digest.update(bytes, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == SHA256
    }

    suspend fun obtain(folder: File, status: (String) -> Unit): File {
        val model = File(folder, "UVR_MDXNET_9482.onnx")
        if (verified(model)) return model
        val context = currentCoroutineContext()
        status("Downloading model…")
        val part = File.createTempFile("model-", ".part", folder)
        try {
            Http.client.newCall(Request.Builder().url(URL).build()).execute().use { response ->
                check(response.isSuccessful && response.request.url.isHttps)
                requireNotNull(response.body).byteStream().use { input ->
                    part.outputStream().buffered().use { output ->
                        val bytes = ByteArray(65536)
                        var count = 0L
                        while (true) {
                            context.ensureActive()
                            val n = input.read(bytes)
                            if (n < 0) break
                            count += n
                            check(count <= SIZE)
                            output.write(bytes, 0, n)
                            status("Downloading model · ${count * 100 / SIZE}%")
                        }
                    }
                }
            }
            check(verified(part))
            context.ensureActive()
            check(part.renameTo(model) || (model.delete() && part.renameTo(model)))
            return model
        } finally {
            part.delete()
        }
    }
}

/** Hosts decode on an IO worker. Feed only the valid portion of each stereo buffer. */
fun interface KaraokeSource {
    suspend fun decode(consume: (samples: FloatArray, count: Int, rate: Int) -> Unit)
}

private const val RATE = 44_100
private const val CHUNK = 261_120
private const val MAX_SECONDS = 600

/** One bounded working set, including for long songs. Remove the vocal only from the valid centre
 * of each window, retaining context for both sides of every interior boundary. */
internal class InstrumentalWriter(
    private val model: MdxModel,
    private val separator: ChunkSeparator,
    private val output: RandomAccessFile,
    private val checkActive: () -> Unit,
    private val progress: (Int) -> Unit,
) {
    private val left = FloatArray(CHUNK)
    private val right = FloatArray(CHUNK)
    private val voiceL = FloatArray(CHUNK)
    private val voiceR = FloatArray(CHUNK)
    private val bytes = ByteBuffer.allocate(CHUNK * 4).order(ByteOrder.LITTLE_ENDIAN)
    private var used = model.trim
    private var frames = 0
    private var phase = 0L
    private var previousL = 0f
    private var previousR = 0f
    private var first = true

    init {
        output.setLength(0)
        output.seek(44)
    }

    fun append(samples: FloatArray, count: Int, rate: Int) {
        require(rate in 8_000..384_000 && count in 0..samples.size && count % 2 == 0)
        checkActive()
        var i = 0
        while (i < count) {
            val l = samples[i++]
            val r = samples[i++]
            if (first) {
                first = false
                place(l, r)
                phase = rate.toLong()
            } else {
                while (phase <= RATE) {
                    val t = phase.toFloat() / RATE
                    place(previousL + (l - previousL) * t, previousR + (r - previousR) * t)
                    phase += rate
                }
                phase -= RATE
            }
            previousL = l
            previousR = r
        }
    }

    private fun place(l: Float, r: Float) {
        left[used] = l
        right[used++] = r
        if (used == CHUNK) {
            render(CHUNK - model.trim * 2)
            left.copyInto(left, 0, CHUNK - model.trim * 2)
            right.copyInto(right, 0, CHUNK - model.trim * 2)
            used = model.trim * 2
        }
    }

    private fun render(valid: Int) {
        checkActive()
        check(frames + valid <= RATE * MAX_SECONDS)
        separator.separate(left, right, voiceL, voiceR)
        checkActive()
        bytes.clear()
        for (i in model.trim until model.trim + valid) {
            bytes.putShort(pcm(left[i] - voiceL[i] * model.compensate))
            bytes.putShort(pcm(right[i] - voiceR[i] * model.compensate))
        }
        output.write(bytes.array(), 0, valid * 4)
        frames += valid
        progress(frames / RATE)
    }

    private fun pcm(sample: Float): Short = (sample.coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()

    fun finish() {
        check(!first)
        left.fill(0f, used)
        right.fill(0f, used)
        render(used - model.trim)
        val size = frames * 4
        bytes.clear()
        bytes.put("RIFF".toByteArray()).putInt(size + 36).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(2).putInt(RATE).putInt(RATE * 4)
            .putShort(4).putShort(16).put("data".toByteArray()).putInt(size)
        output.seek(0)
        output.write(bytes.array(), 0, 44)
    }
}

/** The caller runs this on IO. A partial track never appears in the player. */
suspend fun prepareInstrumental(folder: File, source: KaraokeSource, status: (String) -> Unit): File {
    check(folder.isDirectory || folder.mkdirs())
    val context = currentCoroutineContext()
    val model = VocalModel.obtain(folder, status)
    status("Loading model…")
    context.ensureActive()
    val temp = File.createTempFile("instrumental-", ".part", folder)
    try {
        MdxSeparator(model.path, minOf(3, Runtime.getRuntime().availableProcessors()), MdxModel.MDX_9482).use { engine ->
            RandomAccessFile(temp, "rw").use { output ->
                val writer = InstrumentalWriter(engine.model, engine, output, { context.ensureActive() }) {
                    status("Instrumental · ${it / 60}:${(it % 60).toString().padStart(2, '0')} prepared")
                }
                status("Reading song…")
                source.decode(writer::append)
                context.ensureActive()
                writer.finish()
            }
        }
        context.ensureActive()
        val result = File(folder, temp.nameWithoutExtension + ".wav")
        check(temp.renameTo(result))
        folder.listFiles { file -> file.name.startsWith("instrumental-") && file.extension == "wav" && file != result }
            ?.sortedByDescending { it.lastModified() }?.drop(1)?.forEach { it.delete() }
        return result
    } finally {
        temp.delete()
    }
}
