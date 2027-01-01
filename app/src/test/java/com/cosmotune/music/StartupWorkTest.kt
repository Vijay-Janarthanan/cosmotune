package com.cosmotune.music

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupWorkTest {
    @Test fun storeOpensOnAnotherThreadAndPublishesTheSameResult() {
        val owner = Thread.currentThread()
        val task = StartupWork("test-open") { Thread.currentThread() to Any() }
        val result = task.join()
        assertNotSame(owner, result.first)
        assertSame(result, task.join())
    }

    @Test fun failedStoreIsNeverHandedToAConsumer() {
        val failure = IllegalStateException("store failed")
        val task = StartupWork<Unit>("test-failure") { throw failure }
        assertSame(failure, runCatching { task.join() }.exceptionOrNull())
    }

    @Test fun firstTraversalUnblocksOneBindingWhichIsReleasedOnDisposal() = runBlocking {
        val frame = Job()
        val events = mutableListOf<String>()
        val binding = launch(start = CoroutineStart.UNDISPATCHED) {
            holdPlaybackBinding(frame, { events.add("bind"); "controller" }, { events.add("release $it") })
        }
        assertTrue(events.isEmpty())
        frame.complete()
        yield()
        assertEquals(listOf("bind"), events)
        binding.cancelAndJoin()
        assertEquals(listOf("bind", "release controller"), events)
    }

    @Test fun abandonedWindowNeverBindsOrCancelsAnotherWindowsSignal() = runBlocking {
        val frame = Job()
        val binding = launch(start = CoroutineStart.UNDISPATCHED) {
            holdPlaybackBinding<Unit>(frame, { error("disposed window bound") }, { error("unexpected release") })
        }
        binding.cancelAndJoin()
        assertTrue(frame.complete())
        yield()
    }

    @Test fun standaloneControlConnectsWithoutALauncherWindow() = runBlocking {
        val controller = Any()
        var active: Any? = null
        val binding = launch(start = CoroutineStart.UNDISPATCHED) {
            holdPlaybackBinding(null, { controller.also { active = it } }, {
                assertSame(controller, it)
                active = null
            })
        }
        assertSame(controller, active)
        binding.cancelAndJoin()
        assertNull(active)
    }
}
