package com.cosmotune

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The comparison both update checkers use; 1.0.0 is the first release after the alpha and beta builds. */
class ReleaseVersionTest {

    @Test fun aCheckRequiresAPublishedNumericTagOnOurRepository() {
        val url = "${CosmoConfig.PROJECT_URL}/releases/tag/"
        kotlin.test.assertEquals("1.0.57", ReleaseVersion.publishedVersion("v1.0.57", url + "v1.0.57"))
        for (tag in listOf("", "latest", "v1.2", "v1.0.b", "v1.0.1-beta")) {
            kotlin.test.assertFailsWith<IllegalArgumentException> { ReleaseVersion.publishedVersion(tag, url + tag) }
        }
        kotlin.test.assertFailsWith<IllegalArgumentException> { ReleaseVersion.publishedVersion("v1.0.57", url + "v1.0.56") }
    }

    @Test
    fun theReleaseIsNewerThanTheBuildsThatLedToIt() {
        assertTrue(ReleaseVersion.isNewer("1.0.0", "1.0.0-beta2"))
        assertTrue(ReleaseVersion.isNewer("1.0.0", "1.0.0-beta1"))
        assertTrue(ReleaseVersion.isNewer("1.0.0", "1.0.0-alpha1"))
    }

    @Test
    fun theReleaseIsNotOfferedToItselfOrToALaterBuild() {
        assertFalse(ReleaseVersion.isNewer("1.0.0", "1.0.0"))
        assertFalse(ReleaseVersion.isNewer("1.0.0-beta2", "1.0.0"))
        assertFalse(ReleaseVersion.isNewer("1.0.0", "1.0.1"))
    }

    @Test
    fun numbersCompareAsNumbers() {
        assertTrue(ReleaseVersion.isNewer("1.10.0", "1.9.0"))
        assertTrue(ReleaseVersion.isNewer("1.0.1", "1.0.0"))
        assertTrue(ReleaseVersion.isNewer("1.0.1-beta1", "1.0.0"))
        assertFalse(ReleaseVersion.isNewer("1.0", "1.0.0"))
    }

    @Test
    fun release104IsOfferedOverEveryEarlierBuild() {
        for (older in listOf("1.0.3", "1.0.3-beta1", "1.0.4-beta1", "1.0.4-beta2", "1.0.4-alpha1", "1.0.2", "1.0.0")) {
            assertTrue(ReleaseVersion.isNewer("1.0.4", older), "1.0.4 over $older")
        }
        assertFalse(ReleaseVersion.isNewer("1.0.4", "1.0.4"))
        assertFalse(ReleaseVersion.isNewer("1.0.3", "1.0.4"))
        assertFalse(ReleaseVersion.isNewer("1.0.4-beta3", "1.0.4"))
    }
}
