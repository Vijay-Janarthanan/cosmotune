package com.cosmotune.music.data.innertube

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class MusicBrowseRequestsTest {
    private val page = JsonObject(emptyMap())

    @Test fun queuedLoadsDoNotFetchOrDecodeUntilThePreviousPageBecomesModels() = runBlocking {
        val events = mutableListOf<String>()
        val release = CompletableDeferred<Unit>()
        val first = async(start = CoroutineStart.UNDISPATCHED) {
            MusicBrowseRequests.read({ events += "home"; release.await(); page }) { events += "project" }
        }
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) {
            MusicBrowseRequests.background { events += "hidden"; error("cancelled") }
        }
        val next = async(start = CoroutineStart.UNDISPATCHED) {
            MusicBrowseRequests.read({ events += "library"; page }) { it.size }
        }
        assertEquals(listOf("home"), events)
        cancelled.cancelAndJoin()
        release.complete(Unit)
        withTimeout(5_000) { first.await(); assertEquals(0, next.await()) }
        assertEquals(listOf("home", "project", "library"), events)
    }

    @Test fun cancellationAndParserFailuresReleaseTheSlotForTheNextVisit() = runBlocking {
        val active = launch(start = CoroutineStart.UNDISPATCHED) {
            MusicBrowseRequests.read({ awaitCancellation() }) { error("cancelled") }
        }
        active.cancelAndJoin()
        withTimeout(5_000) {
            assertFailsWith<IllegalStateException> {
                MusicBrowseRequests.read({ page }) { error("invalid page") }
            }
            assertFalse(MusicBrowseRequests.read({ page }) { it.isNotEmpty() })
        }
    }
}
