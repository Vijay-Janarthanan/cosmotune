package com.cosmotune.watch

import com.cosmotune.watch.http.WatchHttp
import com.cosmotune.watch.http.WatchHttpException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import okhttp3.mockwebserver.MockResponse

class WatchHttpRetryTest {
    @Test fun offlineFallbackDoesNotMakeExpiredMetadataFreshAgain() = runBlocking<Unit> {
        TestServer().use { s ->
            var now = 0L
            val http = WatchHttp(s.http().client, now = { now })
            s.on("/titles") { when (s.requests.size) {
                1 -> MockResponse().setBody("old")
                2 -> MockResponse().setResponseCode(503)
                else -> MockResponse().setBody("new")
            } }
            assertEquals("old", http.getText(s.url("/titles"), ttlMs = 100))
            now = 200
            assertEquals("old", http.getText(s.url("/titles"), ttlMs = 100))
            assertEquals("new", http.getText(s.url("/titles"), ttlMs = 100))
        }
    }

    @Test fun aRefusedRequestIsAskedOnceMoreAsAnotherBrowser() = runBlocking<Unit> {
        TestServer().use { s ->
            s.on("/page") { r ->
                if (r.getHeader("User-Agent") == WatchHttp.USER_AGENT) MockResponse().setResponseCode(403) else MockResponse().setBody("ok")
            }
            assertEquals("ok", s.http().getText(s.url("/page"), ttlMs = 0))
            assertEquals(2, s.requests.size)
        }
    }

    @Test fun aBrowserNameTheCallerChoseIsKeptAndNotRetried() = runBlocking<Unit> {
        TestServer().use { s ->
            s.on("/page") { MockResponse().setResponseCode(403) }
            assertFailsWith<WatchHttpException> { s.http().getText(s.url("/page"), mapOf("User-Agent" to "Mine"), ttlMs = 0) }
            assertEquals(1, s.requests.size)
        }
    }

    @Test fun otherFailuresAreNotRetried() = runBlocking<Unit> {
        TestServer().use { s ->
            s.on("/page") { MockResponse().setResponseCode(404) }
            assertFailsWith<WatchHttpException> { s.http().getText(s.url("/page"), ttlMs = 0) }
            assertEquals(1, s.requests.size)
        }
    }
}
