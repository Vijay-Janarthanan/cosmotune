package com.cosmotune.video.signed.web

import com.metrolist.innertubex.sabr.SabrChunk
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/** A made-up track: a head with an MP4 segment index, then [count] segments of [size] bytes and [segmentMs] each; every byte tells its place. */
internal class FakeTrack(val count: Int = 40, val size: Int = 1_000, val segmentMs: Long = 5_000, indexed: Boolean = true) {
    val head: ByteArray = box("ftyp", ByteArray(12)) + box("moov", ByteArray(60)) +
        (if (indexed) sidx(List(count) { size to segmentMs }) else ByteArray(0))
    val length: Long = head.size + count.toLong() * size
    val durationMs: Long = count * segmentMs
    private val whole = head + ByteArray(count * size) { ((it * 31) xor (it shr 8)).toByte() }

    fun bytes(from: Long, n: Int): ByteArray = whole.copyOfRange(from.toInt(), minOf(length, from + n).toInt())

    fun startOf(segment: Int): Long = head.size + segment.toLong() * size

    fun headChunk() = SabrChunk(head, 0, true, null, null, null)

    fun chunk(segment: Int) = SabrChunk(bytes(startOf(segment), size), startOf(segment), false, segment, segment * segmentMs, segmentMs)

    /** What YouTube sends for a start at [startMs]: the head, then the segments from the one that covers it. */
    fun from(startMs: Long): List<SabrChunk> = listOf(headChunk()) + ((startMs / segmentMs).toInt() until count).map(::chunk)
}

internal fun box(type: String, body: ByteArray): ByteArray =
    ByteBuffer.allocate(8 + body.size).putInt(8 + body.size).put(type.toByteArray(Charsets.ISO_8859_1)).put(body).array()

/** An MP4 segment index (version 0, timescale 1000) of [entries]: size in bytes to length in ms. */
internal fun sidx(entries: List<Pair<Int, Long>>): ByteArray {
    val body = ByteBuffer.allocate(24 + entries.size * 12).putInt(0).putInt(1).putInt(1_000).putInt(0).putInt(0).putShort(0).putShort(entries.size.toShort())
    for ((size, ms) in entries) body.putInt(size).putInt(ms.toInt()).putInt(0x90000000.toInt())
    return box("sidx", body.array())
}

/** A WebM head: EBML header, then a Segment of unknown size with its Info (1 ms ticks) and the Cues of [cues]: time to cluster position. */
internal fun webmHead(cues: List<Pair<Long, Long>>): ByteArray {
    fun element(id: Long, body: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        val idBytes = generateSequence(id) { it shr 8 }.takeWhile { it > 0 }.map { (it and 0xff).toByte() }.toList().reversed()
        write(idBytes.toByteArray())
        write(ByteBuffer.allocate(8).putLong(0x0100000000000000L or body.size.toLong()).array())
        write(body)
    }.toByteArray()
    fun number(value: Long) = ByteBuffer.allocate(8).putLong(value).array()
    val info = element(0x1549A966, element(0x2AD7B1, number(1_000_000)))
    val points = cues.map { (ms, at) -> element(0xBB, element(0xB3, number(ms)) + element(0xB7, element(0xF7, number(1)) + element(0xF1, number(at)))) }
    val cuesElement = element(0x1C53BB6B, points.fold(ByteArray(0)) { all, one -> all + one })
    val segment = byteArrayOf(0x18, 0x53, 0x80.toByte(), 0x67, 0x01, -1, -1, -1, -1, -1, -1, -1)
    return element(0x1A45DFA3, ByteArray(20)) + segment + info + cuesElement
}
