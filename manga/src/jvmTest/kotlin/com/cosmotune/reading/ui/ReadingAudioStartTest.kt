package com.cosmotune.reading.ui

import com.cosmotune.reading.data.ReadingAudioTrack
import com.cosmotune.reading.data.ReadingAudiobook
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlin.test.*

class ReadingAudioStartTest {
    private val book = ReadingAudiobook("archiveaudio:first", "Moon Stories", positionMs = 32_000_000,
        tracks = listOf(ReadingAudioTrack("first", durationMs = 72_000_000)))
    private val item = ReadingAudioHost.itemId(book.id, 0)
    private val plays = mutableListOf<Pair<String, Long>>()
    private val host = ReadingAudioHost({ queue, index, ms -> plays += queue[index].id to ms }, {}, {}, {})

    @Test fun aStalledResumeKeepsThePlaceAndRetryReopensTheSameTrack() = runBlocking<Unit> {
        var checks = 0
        val first = host.listen(this, book, { checks++; it }, timeoutMs = 40)
        yield()
        host.update(item, false, true, 0, 0, 1f)
        assertNull(host.positionToSave(book))
        host.update(item, true, false, 0, book.durationMs, 1f)
        host.update(item, true, false, book.positionMs, book.durationMs, 1f)
        first.join()
        val stalled = assertNotNull(host.start)
        assertNotNull(stalled.problem)
        assertNull(host.positionToSave(book))
        assertEquals(listOf(item to book.positionMs), plays)
        val retry = host.listen(this, book, { checks++; it }, fromMs = stalled.fromMs)
        yield()
        host.update(item, true, false, book.positionMs, book.durationMs, 1f)
        host.update(item, true, false, book.positionMs + 500, book.durationMs, 1f)
        retry.join()
        assertNull(host.start)
        assertEquals(2, checks)
        assertEquals(listOf(item to book.positionMs, item to book.positionMs), plays)
        assertEquals(book.positionMs + 500, host.positionToSave(book))
    }

    @Test fun blockedAccessAndNoPlayerResponseBothExpireWithoutLooping() = runBlocking<Unit> {
        host.listen(this, book, { awaitCancellation() }, timeoutMs = 20).join()
        assertNotNull(host.start?.problem)
        assertTrue(plays.isEmpty())
        host.listen(this, book, { it }, timeoutMs = 20).join()
        assertNotNull(host.start?.problem)
        assertEquals(1, plays.size)
    }

    @Test fun aNewSelectionCancelsAnOldCheckAndAnUnrelatedPlayerCancelsItsTimer() = runBlocking<Unit> {
        val check = CompletableDeferred<Unit>()
        val first = host.listen(this, book, { check.await(); it })
        yield()
        val next = book.copy(id = "archiveaudio:second", positionMs = 25_000)
        val second = host.listen(this, next, { it })
        check.complete(Unit)
        first.join()
        yield()
        assertTrue(first.isCancelled)
        assertEquals(listOf(ReadingAudioHost.itemId(next.id, 0) to next.positionMs), plays)
        host.update("music:other", true, false, 300, 5000, 1f)
        second.join()
        assertTrue(second.isCancelled)
        assertNull(host.start)
        assertNull(host.positionToSave(next))
    }

    @Test fun anExplicitFailureOffersRecoveryAndLatePlaybackClearsIt() = runBlocking<Unit> {
        val job = host.listen(this, book, { it })
        yield()
        host.update(item, false, false, 0, 0, 1f, failed = true)
        job.join()
        assertNotNull(host.start?.problem)
        assertNull(host.positionToSave(book))
        host.update(item, true, false, book.positionMs, book.durationMs, 1f)
        host.update(item, true, false, book.positionMs + 300, book.durationMs, 1f)
        assertNull(host.start)
        host.update(ReadingAudioHost.itemId(book.id, 9), true, false, 1, 2, 1f)
        assertNull(host.positionToSave(book))
    }
}
