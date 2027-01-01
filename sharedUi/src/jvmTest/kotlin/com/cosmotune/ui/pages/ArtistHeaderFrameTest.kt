package com.cosmotune.ui.pages

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArtistHeaderFrameTest {
    @Test fun squarePhotosAndVerticalVideosKeepAtLeastNineTenthsOfTheirHeightInWideBanners() {
        for (aspect in listOf(9f / 16, 1f, 4f / 3, 16f / 9)) {
            val width = artistHeaderWidth(1400f, 360f, aspect)
            val visible = 360f / (width / aspect)
            assertTrue(visible >= 0.9f)
        }
    }

    @Test fun narrowPhonesKeepTheFullWidthAndLandscapeLeavesRoomForTheTitle() {
        assertEquals(360f, artistHeaderWidth(360f, 324f, 16f / 9))
        assertTrue(artistPhotoHeight(840f, 380f, 52f) <= 220f)
        assertTrue(artistPhotoHeight(1200f, 900f, 0f) > 340f)
        assertTrue(artistPhotoHeight(360f, 800f, 60f) in 280f..330f)
    }

    @Test fun anUnknownAspectNeverCreatesAnUnboundedLayout() {
        for (aspect in listOf(Float.NaN, Float.POSITIVE_INFINITY, 0f, -1f)) {
            assertEquals(artistHeaderWidth(900f, 340f, 1f), artistHeaderWidth(900f, 340f, aspect))
        }
    }
}
