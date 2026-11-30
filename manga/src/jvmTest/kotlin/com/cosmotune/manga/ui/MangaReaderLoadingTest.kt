package com.cosmotune.manga.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class MangaReaderLoadingTest {
    @Test fun nextPageFirstThenTheOneBehindThenTheRestAhead() {
        assertEquals(listOf(5, 3, 6), mangaPrefetchOrder(page = 4, count = 20, ahead = 2))
        assertEquals(listOf(5, 3, 6, 7), mangaPrefetchOrder(page = 4, count = 20, ahead = 3))
    }

    @Test fun neverTheOpeningPageItselfNorOutsideTheChapter() {
        assertEquals(listOf(1, 2), mangaPrefetchOrder(page = 0, count = 3, ahead = 5))
        assertEquals(listOf(8), mangaPrefetchOrder(page = 9, count = 10, ahead = 2))
        assertEquals(emptyList(), mangaPrefetchOrder(page = 0, count = 1, ahead = 4))
    }

    @Test fun fetchingAheadOffMeansNothingIsFetched() {
        assertEquals(emptyList(), mangaPrefetchOrder(page = 4, count = 20, ahead = 0))
    }

    @Test fun controlsOpacityStaysReadable() {
        assertEquals(1f, readerControlsAlpha(1f))
        assertEquals(MANGA_CONTROLS_MIN_OPACITY, readerControlsAlpha(0f))
        assertEquals(1f, readerControlsAlpha(7f))
        assertEquals(1f, readerControlsAlpha(Float.NaN))
        assertEquals(0.7f, readerControlsAlpha(0.7f))
    }
}
