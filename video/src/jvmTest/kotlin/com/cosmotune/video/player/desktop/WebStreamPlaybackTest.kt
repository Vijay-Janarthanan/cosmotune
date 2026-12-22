@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package com.cosmotune.video.player.desktop

import com.cosmotune.video.model.AudioCodec
import com.cosmotune.video.model.AudioStream
import com.cosmotune.video.model.AudioTrackKind
import com.cosmotune.video.model.Delivery
import com.cosmotune.video.model.VideoCodec
import com.cosmotune.video.model.VideoStream
import com.cosmotune.video.player.MediaInput
import com.cosmotune.video.player.PlaybackRequest
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.signed.web.SegmentIndex
import com.cosmotune.video.signed.web.WebStreams
import com.metrolist.innertubex.sabr.SabrChunk
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import org.junit.Assume.assumeTrue

/**
 * The real player over a website stream: a picture and a sound that arrive as timed pieces, as YouTube's site is sent them, must start,
 * play and jump like any file. Run with COSMOTUNE_WEB_STREAM_SAMPLES naming a folder with v.mp4, a.mp4, v.webm and a.webm (split tracks
 * whose index is in front); skipped without it.
 */
class WebStreamPlaybackTest {
    private val folder = System.getenv("COSMOTUNE_WEB_STREAM_SAMPLES")?.let(::File)

    @Test fun mp4PlaysAndJumps() = plays("v.mp4", "a.mp4")

    @Test fun webmPlaysAndJumps() = plays("v.webm", "a.webm")

    private val sent = CopyOnWriteArrayList<String>()
    private val created = System.currentTimeMillis()

    /** [name] as a website stream: its head, then its segments from the one that covers the asked moment, one every [pieceMs]. */
    private fun spec(name: String, pieceMs: Long = if (name.startsWith("v")) 400 else 60): WebStreams.Spec {
        val bytes = File(folder, name).readBytes()
        val index = SegmentIndex.of(bytes)!!
        val starts = ArrayList<SegmentIndex.Segment>()
        var at = generateSequence(0L) { it + 1 }.first { index.at(it) != null }
        val head = at.toInt()
        while (at < bytes.size) {
            val segment = index.at(at)!!
            starts += segment
            at = (at..bytes.size.toLong()).first { it == bytes.size.toLong() || index.at(it)!!.startByte != segment.startByte }
        }
        return (if (name.startsWith("v")) 8L shl 20 to (4L shl 20) else 1L shl 20 to (1L shl 20)).let { (ahead, behind) -> WebStreams.Spec(bytes.size.toLong(), 120_000, "video/mp4", null, ahead, behind) { startMs, _, _ ->
            flow {
                sent += "$name from ${startMs / 1000}s (${System.currentTimeMillis() - created} ms)"
                emit(SabrChunk(bytes.copyOf(head), 0, true, null, null, null))
                val first = starts.indexOfLast { it.startMs <= startMs }.coerceAtLeast(0)
                for (i in first until starts.size) {
                    delay(pieceMs)
                    val end = starts.getOrNull(i + 1)?.startByte ?: bytes.size.toLong()
                    emit(SabrChunk(bytes.copyOfRange(starts[i].startByte.toInt(), end.toInt()), starts[i].startByte, false, i, starts[i].startMs, 5_000))
                }
            }
        } }
    }

    private fun plays(picture: String, sound: String) {
        val mpv = testMpv()
        assumeTrue("libmpv and the samples are on this machine", mpv != null && folder != null && File(folder, picture).isFile)
        val (video, audio) = WebStreams.publish(listOf(spec(picture), spec(sound)))
        val engine = DesktopVideoEngine({ mpv }, null, mapOf("ao" to "null"))
        try {
            val began = System.currentTimeMillis()
            engine.load(PlaybackRequest(
                videoId = "sample", input = MediaInput.Progressive(pictureOf(video, picture), soundOf(audio, sound)), subtitles = emptyList(), headers = emptyMap(),
                startMs = 0, live = false, title = "Sample", channel = null, thumbnailUrl = null,
            ))
            engine.play()
            await(engine, "start") { engine.positionMs() > 1_500 }
            println("$picture: 1.5 s played after ${System.currentTimeMillis() - began} ms")
            for (target in listOf(90_000L, 10_000L, 61_000L)) {
                val asked = System.currentTimeMillis()
                engine.seekTo(target)
                Thread.sleep(400)
                await(engine, "jump to $target") { engine.snapshot.value.status == PlayerStatus.READY && engine.positionMs() in target + 800..target + 6_000 }
                println("$picture: at ${engine.positionMs()} for $target after ${System.currentTimeMillis() - asked} ms")
            }
            println("$picture: $sent")
            assertTrue(sent.size <= 8, "too many streams were started: $sent")
        } finally {
            engine.release()
            assertTrue(engine.awaitRelease(10_000))
        }
    }

    private fun pictureOf(url: String, name: String) = name.endsWith("webm").let { webm ->
        VideoStream(
            url = url, itag = 136, mimeType = if (webm) "video/webm" else "video/mp4", codec = if (webm) VideoCodec.VP9 else VideoCodec.H264,
            codecs = if (webm) "vp9" else "avc1.4d401f", width = 1280, height = 720, fps = 30, bitrate = 3_000_000, hdr = false,
            contentLength = File(folder, name).length(), init = null, index = null, delivery = Delivery.PROGRESSIVE, hasAudio = false,
        )
    }

    private fun soundOf(url: String, name: String) = name.endsWith("webm").let { webm ->
        AudioStream(
            url = url, itag = 140, mimeType = if (webm) "audio/webm" else "audio/mp4", codec = if (webm) AudioCodec.OPUS else AudioCodec.AAC,
            codecs = if (webm) "opus" else "mp4a.40.2", bitrate = 128_000, sampleRate = null, channels = null, contentLength = File(folder, name).length(),
            init = null, index = null, delivery = Delivery.PROGRESSIVE, trackId = null, trackName = null, language = null, trackKind = AudioTrackKind.UNKNOWN,
        )
    }

    private fun await(engine: DesktopVideoEngine, what: String, condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 15_000
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "$what timed out at ${engine.positionMs()}: ${engine.snapshot.value}; $sent" }
            Thread.sleep(20)
        }
    }
}
