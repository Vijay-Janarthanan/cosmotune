package com.cosmotune

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * GitHub gives every release asset a `digest` ("sha256:" and 64 hex digits). Before an update installs, the downloaded file is
 * hashed and compared with it: a mismatch is refused, a release that gives no (or an unreadable) digest installs as before.
 */
class UpdateDigestTest {

    private val abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test fun readsGitHubsSha256Digest() {
        assertEquals(abc, UpdateDigest.expected("sha256:$abc"))
        assertEquals(abc, UpdateDigest.expected("  SHA256:${abc.uppercase()} "))
    }

    @Test fun missingOrOtherDigestsAreNotChecked() {
        assertNull(UpdateDigest.expected(null))
        assertNull(UpdateDigest.expected(""))
        assertNull(UpdateDigest.expected("sha512:$abc"))
        assertNull(UpdateDigest.expected("sha256:abc123"))
        assertNull(UpdateDigest.expected("sha256:" + "z".repeat(64)))
    }

    @Test fun hashesAFileTheWayGitHubDoes() {
        val file = File.createTempFile("digest", ".bin").apply { writeText("abc"); deleteOnExit() }
        assertEquals(abc, UpdateDigest.sha256Of(file))
    }

    @Test fun matchChecksTheFileAgainstTheDigest() {
        val file = File.createTempFile("digest", ".bin").apply { writeText("abc"); deleteOnExit() }
        assertTrue(UpdateDigest.matches(file, "sha256:$abc"))
        assertFalse(UpdateDigest.matches(file, "sha256:" + "0".repeat(64)))
        // No digest to check against: nothing to refuse.
        assertTrue(UpdateDigest.matches(file, null))
        assertTrue(UpdateDigest.matches(file, "md5:whatever"))
    }

    @Test fun theMismatchSentenceIsPlain() {
        assertEquals("The download didn't match, so it wasn't installed. Try again.", UpdateDigest.MISMATCH_MESSAGE)
    }
}
