package com.cosmotune.watch

import com.cosmotune.watch.http.WatchHttp
import com.cosmotune.watch.http.WatchHttpException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import okhttp3.mockwebserver.MockResponse

class WatchHttpRetryTest {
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
