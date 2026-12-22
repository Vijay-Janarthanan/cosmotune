package com.cosmotune.video.signed.web

import com.metrolist.innertubex.sabr.SabrChunk
import com.metrolist.innertubex.sabr.SabrFailureKind
import com.metrolist.innertubex.sabr.SabrProtocolException
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach

class WebTrackTest {
    private val fake = FakeTrack()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val starts = CopyOnWriteArrayList<Long>()
    private val sent = AtomicInteger()

    @AfterTest fun stop() = scope.cancel()

    private fun track(
        ahead: Long = 5_000, behind: Long = 3_000, skip: Long = ahead, idle: Long = 60_000,
        open: (Long, Boolean) -> Flow<SabrChunk> = { startMs, _ -> fake.from(startMs).asFlow() },
    ) = WebTrack(fake.length, fake.durationMs, scope, aheadBytes = ahead, behindBytes = behind, idleMs = idle, skipBytes = skip) { startMs, otherToken, _ ->
        starts += startMs
        open(startMs, otherToken).onEach { sent.incrementAndGet() }
    }

    private fun WebTrack.take(from: Long, n: Int): ByteArray {
        val out = ByteArray(n)
        var got = 0
        while (got < n) {
            val read = read(from + got, out, got, n - got)
            if (read < 0) return out.copyOf(got)
            got += read
        }
        return out
    }

    @Test
    fun theWholeStreamReadsAsOneFile() {
        val track = track()
        assertContentEquals(fake.bytes(0, fake.length.toInt()), track.take(0, fake.length.toInt()))
        assertEquals(listOf(0L), starts.toList())
        assertEquals(-1, track.read(fake.length, ByteArray(8), 0, 8))
    }

    @Test
    fun aJumpStartsTheStreamAtThatMoment() {
        val track = track()
        track.take(0, 200)
        val at = fake.startOf(30) + 137
        assertContentEquals(fake.bytes(at, 2_500), track.take(at, 2_500))
        // One more request, for the moment the byte belongs to, and none for what lies between.
        assertEquals(2, starts.size)
        assertEquals(30L, starts[1] / fake.segmentMs)
        assertTrue(sent.get() < 25, "${sent.get()} pieces were fetched")
    }

    @Test
    fun aJumpDoesNotFetchWhatItSkips() {
        val track = track(ahead = 20_000, skip = 1_000)
        track.take(0, 100)
        while (sent.get() < 20) Thread.sleep(5)
        track.take(fake.startOf(35), 100)
        assertEquals(listOf(0L, 35L), starts.map { it / fake.segmentMs })
        // The rest of a segment that is already coming is waited for, however long the segment is.
        val within = track(ahead = 500, skip = 10)
        within.take(0, 100)
        starts.clear()
        assertContentEquals(fake.bytes(fake.startOf(0) + 900, 50), within.take(fake.startOf(0) + 900, 50))
        assertEquals(0, starts.size)
    }

    @Test
    fun aJumpBackToWhatWasDroppedIsFetchedAgain() {
        val track = track()
        track.take(0, 20_000)
        assertContentEquals(fake.bytes(fake.startOf(1), 900), track.take(fake.startOf(1), 900))
        assertEquals(listOf(0L, 1L), starts.map { it / fake.segmentMs })
    }

    @Test
    fun itFetchesOnlyALittleAheadOfThePlayer() {
        val track = track()
        track.take(0, 100)
        Thread.sleep(300)
        // The head, five segments ahead and the one that waits at the door.
        assertTrue(sent.get() in 2..9, "${sent.get()} pieces were fetched")
    }

    @Test
    fun aFirstReadInTheMiddleFindsItsWay() {
        val at = fake.startOf(20) + 5
        assertContentEquals(fake.bytes(at, 1_500), track().take(at, 1_500))
    }

    @Test
    fun aDroppedConnectionGoesOnWhereItStopped() {
        var broken = false
        val track = track { startMs, _ ->
            flow {
                for (chunk in fake.from(startMs)) {
                    if (!broken && chunk.sequenceNumber == 7) { broken = true; throw IOException("reset") }
                    emit(chunk)
                }
            }
        }
        assertContentEquals(fake.bytes(0, fake.length.toInt()), track.take(0, fake.length.toInt()))
        assertEquals(2, starts.size)
        assertEquals(7L, starts[1] / fake.segmentMs)
    }

    @Test
    fun aConnectionThatNeverDeliversGivesUp() {
        assertFailsWith<IOException> { track { _, _ -> flow { throw IOException("down") } }.take(0, 100) }
        assertEquals(3, starts.size)
    }

    @Test
    fun aRefusedTokenIsReplacedOnce() {
        val tokens = CopyOnWriteArrayList<Boolean>()
        val track = track { startMs, other ->
            tokens += other
            if (other) fake.from(startMs).asFlow() else flow { throw SabrProtocolException("needs a token", SabrFailureKind.ATTESTATION_REQUIRED) }
        }
        assertContentEquals(fake.bytes(0, 3_000), track.take(0, 3_000))
        track.take(fake.startOf(30), 10)
        // What worked is kept for the next start.
        assertEquals(listOf(false, true, true), tokens.toList())
    }

    @Test
    fun aRefusalReachesThePlayerAsOne() {
        val track = track { _, _ -> flow { throw SabrProtocolException("needs a token", SabrFailureKind.ATTESTATION_REQUIRED) } }
        assertFailsWith<WebStreamRefused> { track.take(0, 100) }
        assertFailsWith<WebStreamRefused> { track.take(0, 100) }
        assertEquals(2, starts.size)
        assertFailsWith<WebStreamRefused> { track { _, _ -> flow { throw SabrProtocolException("reload", SabrFailureKind.RELOAD_PLAYER) } }.take(0, 100) }
    }

    @Test
    fun twoPlacesAreServedWithoutPullingTheStreamBackAndForth() {
        // After a jump a player's old connection reads on for a moment, next to the new one.
        val track = track()
        for (step in 0 until 6) {
            assertContentEquals(fake.bytes(fake.startOf(step), 1_000), track.take(fake.startOf(step), 1_000))
            assertContentEquals(fake.bytes(fake.startOf(30 + step), 1_000), track.take(fake.startOf(30 + step), 1_000))
        }
        assertEquals(listOf(0L, 30L), starts.map { it / fake.segmentMs })
        // A third place takes over the one read longest ago.
        track.take(fake.startOf(18), 10)
        track.take(fake.startOf(36), 10)
        assertEquals(listOf(0L, 30L, 18L), starts.map { it / fake.segmentMs })
    }

    @Test
    fun quickJumpsBeforeAnythingArrivesDoNotStarveEachOther() {
        // Three connections wait at three places: two are abandoned, and nothing tells the track which.
        val track = track(skip = 500) { startMs, _ -> flow { delay(400); for (chunk in fake.from(startMs)) emit(chunk) } }
        track.take(0, 100)
        val got = CopyOnWriteArrayList<Int>()
        val readers = listOf(10, 20, 30).map { segment ->
            Thread {
                runCatching { assertContentEquals(fake.bytes(fake.startOf(segment), 100), track.take(fake.startOf(segment), 100)); got += segment }
            }.apply { isDaemon = true; start(); Thread.sleep(60) }
        }
        readers.forEach { it.join(5_000) }
        assertEquals(setOf(10, 20, 30), got.toSet())
        assertTrue(30 in got.take(2), "the last jump waited for the abandoned ones: $got")
        assertTrue(starts.size <= 5, "started at ${starts.map { it / fake.segmentMs }}")
    }

    @Test
    fun bothPlacesLosingTheFirstTokenIsNotARefusal() {
        val track = track { startMs, other ->
            if (other) fake.from(startMs).asFlow()
            else flow { for (chunk in fake.from(startMs).take(3)) emit(chunk); delay(200); throw SabrProtocolException("needs a token", SabrFailureKind.ATTESTATION_REQUIRED) }
        }
        track.take(0, 100)
        track.take(fake.startOf(30), 100)
        Thread.sleep(500)
        assertContentEquals(fake.bytes(fake.startOf(10), 100), track.take(fake.startOf(10), 100))
    }

    @Test
    fun aJumpWithoutAnIndexIsCaughtUpWith() {
        val plain = FakeTrack(indexed = false)
        val track = track(ahead = 8_000, skip = 500) { startMs, _ -> flow { for (chunk in plain.from(startMs)) { delay(40); emit(chunk) } } }
        track.take(0, 100)
        assertContentEquals(plain.bytes(plain.startOf(30), 500), track.take(plain.startOf(30), 500))
        assertEquals(2, starts.size, "started at ${starts.map { it / plain.segmentMs }}")
    }

    @Test
    fun aTrackNobodyReadsKeepsNothing() {
        val track = track(idle = 100)
        track.take(0, 100)
        Thread.sleep(400)
        assertEquals(0L, track.keptBytes)
        assertContentEquals(fake.bytes(fake.startOf(2), 100), track.take(fake.startOf(2), 100))
        // One that arrived to its end, too.
        val short = track(ahead = 100_000, idle = 100)
        short.take(0, 100)
        Thread.sleep(400)
        assertEquals(0L, short.keptBytes)
    }

    @Test
    fun aClosedTrackLetsItsReadersGo() {
        val track = track { _, _ -> flow { kotlinx.coroutines.awaitCancellation() } }
        val waiting = Thread { runCatching { track.take(0, 10) } }.apply { start() }
        Thread.sleep(100)
        track.close()
        waiting.join(2_000)
        assertTrue(!waiting.isAlive)
    }
}
