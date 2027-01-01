package com.cosmotune.music.desktop

import org.bytedeco.ffmpeg.avcodec.AVCodecContext
import org.bytedeco.ffmpeg.avcodec.AVPacket
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.avformat.AVInputFormat
import org.bytedeco.ffmpeg.avutil.AVChannelLayout
import org.bytedeco.ffmpeg.avutil.AVDictionary
import org.bytedeco.ffmpeg.avutil.AVFrame
import org.bytedeco.ffmpeg.global.avcodec.av_packet_alloc
import org.bytedeco.ffmpeg.global.avcodec.av_packet_free
import org.bytedeco.ffmpeg.global.avcodec.av_packet_unref
import org.bytedeco.ffmpeg.global.avcodec.avcodec_alloc_context3
import org.bytedeco.ffmpeg.global.avcodec.AVDISCARD_ALL
import org.bytedeco.ffmpeg.global.avcodec.avcodec_find_decoder
import org.bytedeco.ffmpeg.global.avcodec.avcodec_get_name
import org.bytedeco.ffmpeg.global.avcodec.avcodec_flush_buffers
import org.bytedeco.ffmpeg.global.avcodec.avcodec_free_context
import org.bytedeco.ffmpeg.global.avcodec.avcodec_open2
import org.bytedeco.ffmpeg.global.avcodec.avcodec_parameters_to_context
import org.bytedeco.ffmpeg.global.avcodec.avcodec_receive_frame
import org.bytedeco.ffmpeg.global.avcodec.avcodec_send_packet
import org.bytedeco.ffmpeg.global.avformat.AVSEEK_FLAG_BACKWARD
import org.bytedeco.ffmpeg.global.avformat.av_find_best_stream
import org.bytedeco.ffmpeg.global.avformat.av_find_input_format
import org.bytedeco.ffmpeg.global.avformat.av_read_frame
import org.bytedeco.ffmpeg.global.avformat.av_seek_frame
import org.bytedeco.ffmpeg.global.avformat.avformat_close_input
import org.bytedeco.ffmpeg.global.avformat.avformat_find_stream_info
import org.bytedeco.ffmpeg.global.avformat.avformat_network_init
import org.bytedeco.ffmpeg.global.avformat.avformat_open_input
import org.bytedeco.ffmpeg.global.avutil.AVERROR_EOF
import org.bytedeco.ffmpeg.global.avutil.AVMEDIA_TYPE_AUDIO
import org.bytedeco.ffmpeg.global.avutil.AV_LOG_ERROR
import org.bytedeco.ffmpeg.global.avutil.AV_NOPTS_VALUE
import org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_FLT
import org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_S16
import org.bytedeco.ffmpeg.global.avutil.AV_SAMPLE_FMT_S32
import org.bytedeco.ffmpeg.global.avutil.av_channel_layout_default
import org.bytedeco.ffmpeg.global.avutil.av_dict_get
import org.bytedeco.ffmpeg.global.avutil.av_dict_set
import org.bytedeco.ffmpeg.global.avutil.av_frame_alloc
import org.bytedeco.ffmpeg.global.avutil.av_get_bytes_per_sample
import org.bytedeco.ffmpeg.global.avutil.av_strerror
import org.bytedeco.ffmpeg.global.avformat.avformat_alloc_context
import org.bytedeco.ffmpeg.global.avutil.av_frame_free
import org.bytedeco.ffmpeg.global.avutil.av_log_set_level
import org.bytedeco.ffmpeg.global.swresample.swr_alloc_set_opts2
import org.bytedeco.ffmpeg.global.swresample.swr_convert
import org.bytedeco.ffmpeg.global.swresample.swr_free
import org.bytedeco.ffmpeg.global.swresample.swr_get_out_samples
import org.bytedeco.ffmpeg.global.swresample.swr_init
import org.bytedeco.ffmpeg.swresample.SwrContext
import org.bytedeco.javacpp.BytePointer
import org.bytedeco.javacpp.Loader
import org.bytedeco.javacpp.PointerPointer

/** What a buffer of decoded audio looks like on its way to the speakers. */
internal data class DesktopPcmFormat(
    val sampleRate: Int,
    val channels: Int,
    val bytesPerSample: Int,
    val isFloat: Boolean = false,
) {
    val frameBytes: Int get() = channels * bytesPerSample

    /** Bytes per second, which is what turns a buffer length into a duration. */
    val byteRate: Int get() = sampleRate * frameBytes

    fun durationUsOf(bytes: Int): Long =
        if (byteRate == 0) 0L else bytes.toLong() * 1_000_000L / byteRate
}

/** Audio decoding, by way of FFmpeg. */
/**
 * [onPcm], when given, sees every block [readSamples] returns, on the thread that decodes it:
 * samples, the count in use, the song position of the block's first frame in milliseconds (after
 * any seek trim; NaN when the stream carries no timestamp), the rate and the channel count. It
 * must be quick and must not keep the array, which is reused.
 */
internal class DesktopAudioDecoder(private val onPcm: ((FloatArray, Int, Double, Int, Int) -> Unit)? = null) : DesktopSampleSource {

    private var format: AVFormatContext? = null
    private var codec: AVCodecContext? = null
    private var resampler: SwrContext? = null
    private var packet: AVPacket? = null
    private var frame: AVFrame? = null

    private var streamIndex = -1
    private var streamTimeBase = 1.0
    private var outputBuffer: BytePointer? = null
    private var outputBufferSamples = 0
    private var outputPlanes: PointerPointer<BytePointer>? = null
    private var scratch = ByteArray(0)
    private var samples = FloatArray(0)

    /** Set once the container is exhausted, so the drain runs exactly once. */
    private var drained = false

    /** The error the container's read stopped on, when it was not the end of the file. */
    private var readError: Int? = null

    /**
     * Whether a stream that stops early throws [DesktopStreamException] from [readSamples] instead
     * of ending as though finished. The player turns it on to reconnect; the analysers, which only
     * read what they can get, leave it off.
     */
    var failOnEarlyEnd = false

    /** Live only while this decoder reads through windowed HTTP; see [open]. */
    private var rangeSource: DesktopRangeStream? = null
    private var avio: DesktopAvio.Input? = null

    /** The format samples arrive in, once [open] has succeeded. */
    var outputFormat: DesktopPcmFormat = DesktopPcmFormat(44_100, 2, 2)
        private set

    /** Total length, or null when the source will not say. */
    var durationUs: Long? = null
        private set

    /** Where the last decoded frame sat, for position reporting after a seek. */
    var positionUs: Long = 0L
        private set

    /** Song position of the first frame [read] last returned, after trimming; null without a timestamp. */
    private var blockStartUs: Long? = null

    /** The stream's first timestamp: song position 0, which an HLS or MPEG-TS stream puts well past 0. */
    private var streamStartUs = 0L

    /** After a seek, decoded audio before this song position is dropped; see [seek]. */
    private var trimBeforeUs: Long? = null
    private var seekTrimLimitUs = MAX_SEEK_TRIM_US

    /** What is actually being decoded, once [open] has succeeded. */
    var measuredFormat: DesktopStreamFormat? = null
        private set

    /** The container's genre tag, for library filters only; never used to judge quality. */
    var genre: String? = null
        private set

    /** Opens [url] and prepares to decode it as [requested]. */
    fun open(
        url: String,
        headers: Map<String, String> = emptyMap(),
        requested: DesktopPcmFormat,
        /**
         * Whether this server refuses to hand over a whole file at once and has to be asked for it
         * a window at a time — see [DesktopRangeStream].
         */
        windowed: Boolean = false,
        /** Explicit demuxer for an extensionless add-on manifest. */
        transport: String? = null,
        /** A Podio station read by the app itself ([DesktopLiveStream]), so a recording can take its bytes. */
        live: Boolean = false,
        /** Long remote MP3 narrations can be hundreds of megabytes in a single file. */
        audiobook: Boolean = false,
    ): Result<Unit> {
        // A private podcast feed's episodes: its login goes with FFmpeg's (or the app's) requests to that feed's server.
        val sent = com.cosmotune.podio.PodioFeedLogins.headersFor(url, headers)
        val ownReads = live && !windowed && transport == null && DesktopLiveStream.suits(url)
        if (!ownReads) return openWith(url, sent, requested, windowed, transport, ownReads = false, audiobook = audiobook)
        // A station the app's own reader cannot open (an old server that answers "ICY 200", a playlist served as a stream) still
        // plays, through FFmpeg's own reader, and goes there straight away next time.
        return openWith(url, sent, requested, windowed = false, transport = null, ownReads = true).recoverCatching { failure ->
            DesktopTrackLog.log("station read by FFmpeg instead: ${failure.message ?: failure.javaClass.simpleName}")
            DesktopLiveStream.refuse(url)
            openWith(url, sent, requested, windowed = false, transport = null, ownReads = false).getOrThrow()
        }
    }

    /** Whether the stream is read by the app itself ([DesktopLiveStream]) rather than by FFmpeg. */
    val readsItself: Boolean get() = liveSource != null

    private fun openWith(
        url: String,
        headers: Map<String, String>,
        requested: DesktopPcmFormat,
        windowed: Boolean,
        transport: String?,
        ownReads: Boolean,
        audiobook: Boolean = false,
    ): Result<Unit> = runCatching {
        ensureNetwork()

        val options = AVDictionary(null)
        configureNativeNetwork(options, url)
        // FFmpeg otherwise builds an MP3 frame index by reading from the start, even on a range-capable server.
        // Set this before opening the file so the demuxer can retain its Xing table when available.
        val remoteNarration = audiobook && transport == null && (url.startsWith("https://") || url.startsWith("http://")) &&
            url.substringBefore('?').substringBefore('#').endsWith(".mp3", ignoreCase = true)
        if (remoteNarration) av_dict_set(options, "fflags", "+fastseek", 0)
        if (headers.isNotEmpty()) {
            // FFmpeg wants one blob with CRLF between fields, not a dictionary.
            val block = headers.entries.joinToString("") { (name, value) -> "$name: $value\r\n" }
            av_dict_set(options, "headers", block, 0)
            headers["User-Agent"]?.let { av_dict_set(options, "user_agent", it, 0) }
        }
        // A stream that stalls mid-track should be retried rather than ending the song, which is
        // what a bare read error would look like upstream.
        av_dict_set(options, "reconnect", "1", 0)
        av_dict_set(options, "reconnect_streamed", "1", 0)
        av_dict_set(options, "reconnect_on_network_error", "1", 0)
        av_dict_set(options, "reconnect_delay_max", "5", 0)
        av_dict_set(options, "rw_timeout", "15000000", 0)

        val opened = when {
            windowed -> windowedContext(url, headers)
            ownReads -> liveContext(url, headers)
            else -> AVFormatContext(null)
        }
        // The code matters.
        val inputFormat: AVInputFormat? = when (transport?.lowercase()) {
            DesktopAddonStream.HLS -> av_find_input_format("hls")
            DesktopAddonStream.DASH -> av_find_input_format("dash")
            else -> null
        }
        val status = avformat_open_input(opened, if (windowed || ownReads) null as String? else url, inputFormat, options)
        if (status < 0) {
            // Typed, so the player can tell a connection that is down, or a link that has expired,
            // from a stream nothing can read.
            val described = describe(status)
            val fetched = rangeSource?.failure as? DesktopStreamException
            val parsed = DesktopStreamFailures.fromFfmpeg(described)
            throw DesktopStreamException(
                "could not open stream ($described)",
                httpStatus = fetched?.httpStatus ?: parsed.httpStatus,
                network = fetched?.network ?: parsed.network,
                cause = fetched,
            )
        }
        format = opened
        check(avformat_find_stream_info(opened, null as AVDictionary?) >= 0) { "no stream info" }

        streamIndex = bestRendition(opened)
            ?: av_find_best_stream(opened, AVMEDIA_TYPE_AUDIO, -1, -1, null as org.bytedeco.ffmpeg.avcodec.AVCodec?, 0)
        check(streamIndex >= 0) { "no audio stream" }
        // The rest of a manifest's renditions are not fetched: FFmpeg's DASH and HLS demuxers
        // only download segments for streams that are not discarded.
        for (i in 0 until opened.nb_streams()) {
            if (i != streamIndex) opened.streams(i).discard(AVDISCARD_ALL)
        }

        val stream = opened.streams(streamIndex)
        val timeBase = stream.time_base()
        streamTimeBase = timeBase.num().toDouble() / timeBase.den().toDouble()
        streamStartUs = stream.start_time()
            .takeIf { it != AV_NOPTS_VALUE }
            ?.let { (it * streamTimeBase * 1_000_000L).toLong() }
            ?: 0L

        val parameters = stream.codecpar()
        val decoder = avcodec_find_decoder(parameters.codec_id()) ?: error("no decoder for stream")
        val context = avcodec_alloc_context3(decoder)
        check(avcodec_parameters_to_context(context, parameters) >= 0) { "bad codec parameters" }
        // Lets the decoder keep frame timestamps right when it trims priming samples (Opus's
        // pre-skip, an MP3's encoder delay), which the seek trim in [convert] reads.
        context.pkt_timebase(timeBase)
        check(avcodec_open2(context, decoder, null as AVDictionary?) >= 0) { "decoder refused to open" }
        codec = context

        durationUs = when {
            opened.duration() != AV_NOPTS_VALUE && opened.duration() > 0 -> opened.duration()
            stream.duration() > 0 -> (stream.duration() * streamTimeBase * 1_000_000L).toLong()
            else -> null
        }
        // There are 100 Xing entries. One interval can exceed the normal 30 s trim budget on a long book.
        seekTrimLimitUs = if (remoteNarration) maxOf(MAX_SEEK_TRIM_US, (durationUs ?: 0L) / 100 + 1_000_000L)
            else MAX_SEEK_TRIM_US

        outputFormat = requested.copy(sampleRate = context.sample_rate())
        measuredFormat = measure(decoder.name()?.string, context, opened)
        genre = (av_dict_get(opened.metadata(), "genre", null, 0) ?: av_dict_get(stream.metadata(), "genre", null, 0))
            ?.value()?.string?.trim()?.take(80)?.takeIf { it.isNotEmpty() }
        resampler = buildResampler(context, outputFormat)
        packet = av_packet_alloc()
        frame = av_frame_alloc()
        drained = false
    }.onFailure { close() }

    /**
     * The rendition to play when a container offers more than one audio stream — lossless first,
     * then the highest bitrate — or null when there is nothing to choose between.
     *
     * A Tidal DASH manifest, which addons pass straight through, lists HE-AAC (~97kbps), AAC-LC
     * (~320kbps) and FLAC as separate streams, and `av_find_best_stream` has no notion of
     * lossless: it chose AAC-LC, so a track the addon served as FLAC played at 320kbps. The phone
     * never had this problem because Media3 makes the choice itself.
     */
    private fun bestRendition(container: AVFormatContext): Int? {
        val audio = (0 until container.nb_streams()).filter { i ->
            val parameters = container.streams(i).codecpar()
            parameters.codec_type() == AVMEDIA_TYPE_AUDIO && avcodec_find_decoder(parameters.codec_id()) != null
        }
        if (audio.size < 2) return null
        return audio.maxWithOrNull(
            compareBy<Int> { i ->
                val name = avcodec_get_name(container.streams(i).codecpar().codec_id())?.string
                DesktopStreamFormat(codec = name).isLossless
            }.thenBy { i -> renditionBitrate(container, i) },
        )
    }

    /** A stream's bitrate, from its parameters or, in a manifest, the bandwidth it advertises. */
    private fun renditionBitrate(container: AVFormatContext, index: Int): Long {
        val stream = container.streams(index)
        stream.codecpar().bit_rate().takeIf { it > 0 }?.let { return it }
        return av_dict_get(stream.metadata(), "variant_bitrate", null, 0)
            ?.value()?.string?.toLongOrNull() ?: 0L
    }

    /** The decoded stream's own figures. */
    private fun measure(
        codecName: String?,
        context: AVCodecContext,
        container: AVFormatContext,
    ): DesktopStreamFormat {
        val channels = context.ch_layout().nb_channels().takeIf { it > 0 }
        val lossless = DesktopStreamFormat(codec = codecName).isLossless
        val depth = context.bits_per_raw_sample()
            .takeIf { it > 0 }
            ?: av_get_bytes_per_sample(context.sample_fmt()).takeIf { it > 0 }?.times(8)
        val bits = context.bit_rate().takeIf { it > 0 } ?: container.bit_rate().takeIf { it > 0 }
        return DesktopStreamFormat(
            codec = observedCodecName(codecName, org.bytedeco.ffmpeg.global.avcodec.avcodec_profile_name(context.codec_id(), context.profile())?.string),
            kbps = bits?.let { (it / 1_000).toInt() }?.takeIf { it > 0 },
            sampleRateHz = context.sample_rate().takeIf { it > 0 },
            bitDepth = depth?.takeIf { lossless },
            channels = channels,
        )
    }

    /**
     * A format context reading through [DesktopRangeStream] rather than through FFmpeg's own HTTP
     * client.
     */
    private var liveSource: DesktopLiveStream? = null

    /** A station read by the app ([DesktopLiveStream]) through DesktopAvio's callbacks, as [windowedContext] does for files. */
    private fun liveContext(url: String, headers: Map<String, String>): AVFormatContext {
        val source = DesktopLiveStream(url, headers).also { it.open() }
        val io = DesktopAvio.open(
            object : DesktopAvioSource {
                override fun read(into: ByteArray, count: Int): Int = source.read(into, count)
                override fun seek(position: Long) = source.seek(position)
                override fun position(): Long = source.position()
                override fun length(): Long = -1
            },
            IO_BUFFER_BYTES,
        )
        avio = io
        liveSource = source
        val context = avformat_alloc_context()
        context.pb(io.context)
        return context
    }

    private fun windowedContext(url: String, headers: Map<String, String>): AVFormatContext {
        val source = DesktopRangeStream(url, headers)
        // Through DesktopAvio's callbacks, so neither a failing fetch nor anything else the stream
        // throws can reach FFmpeg (and take the JVM with it).
        val io = DesktopAvio.open(
            object : DesktopAvioSource {
                override fun read(into: ByteArray, count: Int): Int = source.read(into, count)
                override fun seek(position: Long) = source.seek(position)
                override fun position(): Long = source.position()
                override fun length(): Long = source.length
            },
            IO_BUFFER_BYTES,
        )
        avio = io
        val context = avformat_alloc_context()
        // avformat_open_input sets AVFMT_FLAG_CUSTOM_IO itself when it finds a context that already
        // has a pb, so there is no flag to set here.
        context.pb(io.context)
        rangeSource = source
        return context
    }

    /**
     * Why the stream ended early, or null when it simply ended. A windowed read's own account comes
     * first: FFmpeg was only told "end of file" or "I/O error" by the callback that fetched it.
     */
    private fun endFailure(): DesktopStreamException? {
        rangeSource?.failure?.let { return it as? DesktopStreamException ?: DesktopStreamException(it.message ?: "read failed", cause = it) }
        avio?.failure?.let { thrown ->
            return DesktopStreamException(
                "stream read failed: ${thrown.message ?: thrown.javaClass.simpleName}",
                network = com.cosmotune.music.playback.recovery.PlaybackFailures.isNetworkException(thrown),
                cause = thrown,
            )
        }
        val status = readError ?: return null
        return DesktopStreamFailures.fromFfmpeg(describe(status))
    }

    /** FFmpeg's own words for an AVERROR, so a failure says what it was. */
    private fun describe(status: Int): String {
        val text = ByteArray(256)
        av_strerror(status, text, text.size.toLong())
        val message = String(text, Charsets.UTF_8).substringBefore('\u0000').trim()
        return message.ifBlank { "error $status" }
    }

    private fun buildResampler(context: AVCodecContext, target: DesktopPcmFormat): SwrContext {
        val outLayout = AVChannelLayout()
        av_channel_layout_default(outLayout, target.channels)
        val swr = SwrContext(null)
        val status = swr_alloc_set_opts2(
            swr,
            outLayout,
            target.sampleFormat(),
            target.sampleRate,
            context.ch_layout(),
            context.sample_fmt(),
            context.sample_rate(),
            0,
            null,
        )
        check(status >= 0) { "could not configure resampler" }
        check(swr_init(swr) >= 0) { "resampler refused these formats" }
        return swr
    }

    /** The next block of PCM, or null at the end of the stream. */
    fun read(): ByteArray? {
        val context = codec ?: return null
        val container = format ?: return null
        val pkt = packet ?: return null
        val decoded = frame ?: return null

        while (true) {
            // Whatever the decoder is already holding, before asking for more.
            val received = avcodec_receive_frame(context, decoded)
            if (received == 0) {
                val block = convert(decoded) ?: return null
                // Empty when the whole frame fell before a seek target; on to the next one.
                if (block.isNotEmpty()) return block
                continue
            }
            if (received == AVERROR_EOF) return null
            // Every other negative means "not enough input yet".
            if (!pump(container, pkt, context)) return null
        }
    }

    /** The next block as interleaved floats, or null at the end of the stream. */
    override fun readSamples(): FloatArray? {
        val block = read() ?: run {
            if (failOnEarlyEnd) endFailure()?.let { throw it }
            return null
        }
        val count = block.size / 4
        if (samples.size < count) samples = FloatArray(count)
        for (index in 0 until count) {
            val at = index * 4
            samples[index] = Float.fromBits(
                (block[at].toInt() and 0xFF) or
                    ((block[at + 1].toInt() and 0xFF) shl 8) or
                    ((block[at + 2].toInt() and 0xFF) shl 16) or
                    (block[at + 3].toInt() shl 24),
            )
        }
        sampleCount = count
        onPcm?.invoke(samples, count, blockStartUs?.div(1000.0) ?: Double.NaN, outputFormat.sampleRate, outputFormat.channels)
        return samples
    }

    /** How much of the array [readSamples] returned is actually this block. */
    override var sampleCount: Int = 0
        private set

    /** Feeds the decoder one more packet. */
    private fun pump(container: AVFormatContext, pkt: AVPacket, context: AVCodecContext): Boolean {
        if (drained) return false
        val read = av_read_frame(container, pkt)
        if (read < 0) {
            // Drained either way, so what was already decoded still plays; the error is raised once
            // it has (see [readSamples]).
            if (read != AVERROR_EOF) readError = read
            avcodec_send_packet(context, null as AVPacket?)
            drained = true
            return true
        }
        if (pkt.stream_index() == streamIndex) avcodec_send_packet(context, pkt)
        av_packet_unref(pkt)
        return true
    }

    private fun convert(decoded: AVFrame): ByteArray? {
        val swr = resampler ?: return null
        val target = outputFormat
        val capacity = swr_get_out_samples(swr, decoded.nb_samples()).coerceAtLeast(decoded.nb_samples())
        ensureOutputCapacity(capacity, target)
        val planes = outputPlanes ?: return null

        val produced = swr_convert(swr, planes, capacity, decoded.data(), decoded.nb_samples())
        if (produced <= 0) return ByteArray(0)

        val stamp = decoded.best_effort_timestamp().takeIf { it != AV_NOPTS_VALUE } ?: decoded.pts()
        val frameUs = if (stamp != AV_NOPTS_VALUE) {
            (stamp * streamTimeBase * 1_000_000L).toLong() - streamStartUs
        } else {
            null
        }
        if (frameUs != null) positionUs = frameUs

        // Frames before a seek target: the demuxer landed on the index point before it.
        var skip = 0
        val trimTo = trimBeforeUs
        if (trimTo != null) {
            if (frameUs == null || trimTo - frameUs > seekTrimLimitUs) {
                // No timestamp to trim against — or one so far short of the target that it is on
                // another clock than the seek was — so play from wherever the seek landed.
                trimBeforeUs = null
            } else {
                skip = ((trimTo - frameUs) * target.sampleRate / 1_000_000L)
                    .coerceIn(0L, produced.toLong())
                    .toInt()
                if (skip < produced) trimBeforeUs = null
            }
        }
        if (skip >= produced) return ByteArray(0)
        // Where the first frame handed on sits: the frame's own stamp moved past what the trim
        // dropped, not the stamp of a frame that partly fell before the seek target.
        blockStartUs = frameUs?.plus(skip * 1_000_000L / target.sampleRate)

        val bytes = (produced - skip) * target.frameBytes
        if (scratch.size < bytes) scratch = ByteArray(bytes)
        val buffer = outputBuffer ?: return null
        buffer.position(skip.toLong() * target.frameBytes)
        buffer.limit(produced.toLong() * target.frameBytes)
        buffer.get(scratch, 0, bytes)
        return scratch.copyOf(bytes)
    }

    private fun ensureOutputCapacity(samples: Int, target: DesktopPcmFormat) {
        if (outputBuffer != null && samples <= outputBufferSamples) return
        outputBuffer?.deallocate()
        val bytes = samples.toLong() * target.frameBytes
        val buffer = BytePointer(bytes)
        outputBuffer = buffer
        outputBufferSamples = samples
        outputPlanes = PointerPointer<BytePointer>(1L).apply { put(0L, buffer) }
    }

    /**
     * Jumps to exactly [micros], leaving the decoder with nothing stale in it.
     *
     * A backward seek lands on the index point at or before the target: a WebM cue, an fMP4/DASH
     * fragment, an HLS segment, a FLAC seek point — seconds early, routinely. The engine counts
     * the position from the target it asked for, so audio from the landing point played under a
     * position (and lyrics) that far ahead of it, for the rest of the track. Decoding from the
     * landing point and dropping everything before the target is what Media3 does on the phone.
     */
    override fun seek(micros: Long): Boolean {
        val container = format ?: return false
        val context = codec ?: return false
        val target = ((micros + streamStartUs) / 1_000_000.0 / streamTimeBase).toLong()
        if (av_seek_frame(container, streamIndex, target, AVSEEK_FLAG_BACKWARD) < 0) return false
        avcodec_flush_buffers(context)
        drained = false
        readError = null
        positionUs = micros
        trimBeforeUs = micros.takeIf { it > 0 }
        return true
    }

    override fun close() {
        frame?.let { av_frame_free(it) }
        packet?.let { av_packet_free(it) }
        resampler?.let { swr_free(it) }
        codec?.let { avcodec_free_context(it) }
        format?.let { avformat_close_input(it) }
        outputBuffer?.deallocate()
        frame = null
        packet = null
        resampler = null
        codec = null
        format = null
        outputBuffer = null
        outputPlanes = null
        outputBufferSamples = 0
        measuredFormat = null
        // Custom I/O is not freed by avformat_close_input.
        avio?.close()
        avio = null
        rangeSource = null
        liveSource?.close()
        liveSource = null
    }

    internal companion object {
        // Loading the native libraries can take seconds on a cold Windows start.
        // Do this while the first screen is loading, without opening a network
        // connection or claiming the output device. Playback can still retry.
        fun warmUp() {
            kotlin.concurrent.thread(name = "Cosmotune-FFmpeg", isDaemon = true) {
                runCatching { ensureNetworkReady() }.onFailure {
                    DesktopTrackLog.log("FFmpeg initialization failed: ${it.javaClass.simpleName}")
                }
            }
        }

        /** Shared with the canvas decoder, which needs the same one-time init. */
        fun ensureNetworkReady() = ensureNetwork()

        /** How much FFmpeg buffers between calls into [DesktopRangeStream]. */
        const val IO_BUFFER_BYTES = 64 * 1024

        /** Further apart than any index point, cue or segment lands before its target. */
        const val MAX_SEEK_TRIM_US = 30_000_000L

        private var networkReady = false

        @Synchronized
        private fun ensureNetwork() {
            if (networkReady) return
            // Windows runtime DLLs are in JavaCPP's own package. Let its loader
            // find and cache them there first, so the FFmpeg presets don't walk
            // the full classpath for each DLL under the wrong package.
            if (DesktopPlatform.isWindows) {
                runCatching { Loader.load(Loader::class.java) }.onFailure {
                    DesktopTrackLog.log("Using FFmpeg's default runtime lookup after ${it.javaClass.simpleName}")
                }
            }
            av_log_set_level(AV_LOG_ERROR)
            check(avformat_network_init() >= 0) { "FFmpeg network initialization failed" }
            networkReady = true
        }
    }
}

/** How this format is spelled in FFmpeg's own vocabulary. */
internal fun DesktopPcmFormat.sampleFormat(): Int = when {
    isFloat -> AV_SAMPLE_FMT_FLT
    bytesPerSample >= 4 -> AV_SAMPLE_FMT_S32
    else -> AV_SAMPLE_FMT_S16
}
