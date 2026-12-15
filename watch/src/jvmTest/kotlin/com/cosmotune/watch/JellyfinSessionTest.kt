package com.cosmotune.watch

import com.cosmotune.watch.plugins.servers.JellyfinPlugin
import com.cosmotune.watch.plugins.servers.ServerSession
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class JellyfinSessionTest {
    @Test fun signInKeepsTheServersOwnId() = runBlocking<Unit> {
        TestServer().use { s ->
            s.json("/System/Info/Public", """{"ServerName":"Home","Id":"abc123"}""")
            s.json("/Users/AuthenticateByName", """{"AccessToken":"tok","User":{"Id":"u1"}}""")
            val session = JellyfinPlugin.signIn(s.http(), s.base, "me", "secret", emby = false, deviceId = "dev")
            assertEquals("abc123", session.serverId)
            assertEquals("/System/Info/Public", s.paths().first(), "the server is identified before the password is sent")
        }
    }

    @Test fun aPasswordIsNeverSentToADifferentServerAtTheSameAddress() = runBlocking<Unit> {
        TestServer().use { s ->
            s.json("/System/Info/Public", """{"ServerName":"Elsewhere","Id":"zzz"}""")
            s.json("/Users/AuthenticateByName", """{"AccessToken":"tok","User":{"Id":"u1"}}""")
            assertFailsWith<IllegalStateException> {
                JellyfinPlugin.signIn(s.http(), s.base, "me", "secret", emby = false, deviceId = "dev", expectedServerId = "abc123")
            }
            assertTrue(s.paths().none { it.startsWith("/Users/AuthenticateByName") })
        }
    }

    @Test fun signingOutEndsTheSessionOnTheServer() = runBlocking<Unit> {
        TestServer().use { s ->
            s.on("/Sessions/Logout") { okhttp3.mockwebserver.MockResponse().setResponseCode(204) }
            JellyfinPlugin.signOut(s.http(), s.base, ServerSession("tok", "u1"))
            val request = s.requests.single()
            assertEquals("POST", request.method)
            assertEquals("/Sessions/Logout", request.path)
            assertEquals("tok", request.getHeader("X-Emby-Token"))
        }
    }

    @Test fun anUnreachableServerIsNotCalledADifferentOne() = runBlocking<Unit> {
        TestServer().use { s ->
            s.on("/System/Info/Public") { okhttp3.mockwebserver.MockResponse().setResponseCode(503) }
            s.json("/Users/AuthenticateByName", """{"AccessToken":"tok","User":{"Id":"u1"}}""")
            val error = assertFailsWith<IllegalStateException> {
                JellyfinPlugin.signIn(s.http(), s.base, "me", "secret", emby = false, deviceId = "dev", expectedServerId = "abc123")
            }
            assertTrue("reach" in error.message.orEmpty(), error.message)
            assertTrue(s.paths().none { it.startsWith("/Users/AuthenticateByName") })
        }
    }

    @Test fun aTokenStillInUseIsNeverSignedOut() {
        // Jellyfin hands the same token back to a sign-in from the same device, and two profiles can share one account.
        val old = ServerSession("same", "u1")
        val again = ServerSession("same", "u1")
        assertEquals(emptyList<ServerSession>(), JellyfinPlugin.sessionsToEnd(listOf(old), kept = listOf(again)))
        val other = ServerSession("gone", "u2")
        assertEquals(listOf(other), JellyfinPlugin.sessionsToEnd(listOf(old, other, ServerSession("gone", "u2")), kept = listOf(again)))
    }
}
