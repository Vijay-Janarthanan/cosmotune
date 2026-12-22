package com.cosmotune.music.data

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.http.HttpRequest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** How questions share a connection, without a network. */
class FlupkeHttp3EngineTest {
    private class FakeLine(@Volatile override var alive: Boolean = true, val answer: () -> Http3Engine.Answer = { ok() }) : FlupkeHttp3Engine.Line {
        override fun send(request: HttpRequest) = answer()
    }

    private fun FlupkeHttp3Engine.ask(timeoutMs: Long = 2_000, cancelled: () -> Boolean = { false }) =
        call("https://www.youtube.com/youtubei/v1/player", listOf("Content-Type" to "application/json"), ByteArray(0), timeoutMs, cancelled)

    @Test fun `questions share one connection while it is open`() {
        val opened = AtomicInteger()
        val line = FakeLine()
        val engine = FlupkeHttp3Engine { _, _ -> opened.incrementAndGet(); line }
        repeat(3) { assertEquals(200, engine.ask().status) }
        assertEquals(1, opened.get())
        line.alive = false
        engine.ask()
        assertEquals(2, opened.get())
    }

    @Test fun `giving up while it opens leaves it to the others`() {
        val opened = AtomicInteger()
        val go = CountDownLatch(1)
        val engine = FlupkeHttp3Engine { _, _ -> opened.incrementAndGet(); go.await(); FakeLine() }
        val others = Executors.newSingleThreadExecutor()
        try {
            assertFailsWith<IOException> { engine.ask { true } }
            val other = others.submit<Int> { engine.ask().status }
            Thread.sleep(100)
            go.countDown()
            assertEquals(200, other.get(2, TimeUnit.SECONDS))
            assertEquals(1, opened.get())
        } finally {
            others.shutdownNow()
        }
    }

    @Test fun `a used connection that fails or goes silent is replaced once`() {
        for (broken in listOf<() -> Http3Engine.Answer>({ throw IOException("closed") }, { Thread.sleep(5_000); ok() })) {
            val opened = AtomicInteger()
            var working = true
            val engine = FlupkeHttp3Engine { _, _ -> if (opened.incrementAndGet() == 1) FakeLine { if (working) ok() else broken() } else FakeLine() }
            engine.ask()
            working = false
            assertEquals(200, engine.ask(timeoutMs = 600).status)
            assertEquals(2, opened.get())
        }
    }

    @Test fun `a new connection that fails is not tried again, and the next question opens another`() {
        val opened = AtomicInteger()
        val engine = FlupkeHttp3Engine { _, _ -> if (opened.incrementAndGet() == 1) throw IOException("blocked") else FakeLine() }
        assertFailsWith<IOException> { engine.ask() }
        assertEquals(1, opened.get())
        assertEquals(200, engine.ask().status)
    }

    @Test fun `it stops waiting when its time is up`() {
        val engine = FlupkeHttp3Engine { _, _ -> Thread.sleep(5_000); FakeLine() }
        assertFailsWith<SocketTimeoutException> { engine.ask(timeoutMs = 200) }
    }

    @Test fun `an address without a port can be opened`() {
        // Nothing listens there: it runs out of time, where a connection that could not even be made would say why at once.
        assertFailsWith<SocketTimeoutException> {
            FlupkeHttp3Engine().call("https://127.0.0.1/youtubei/v1/player", emptyList(), ByteArray(0), 300) { false }
        }
    }

    private companion object {
        fun ok() = Http3Engine.Answer(200, emptyList(), ByteArray(0))
    }
}
