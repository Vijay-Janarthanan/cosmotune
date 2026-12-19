package com.cosmotune.video.ui

import com.cosmotune.video.home.HomePlanner
import com.cosmotune.video.library.HistoryEntry
import com.cosmotune.video.model.Chapter
import com.cosmotune.video.model.PlaylistRef
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.ui.home.continueAfterFeatured
import com.cosmotune.video.ui.home.featuredProgress
import com.cosmotune.video.ui.home.featuredVideo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FeaturedVideoTest {
    private val item = FakeVideoSource.videos.first()
    private val entry = HistoryEntry(item, lastWatchedMs = 50, positionMs = 100_100, durationMs = 250_000, watchCount = 1)

    @Test fun aLateRecommendationKeepsOnlyAnEligibleUnfinishedLeadInPlace() {
        val other = item.copy(id = "other")
        val stream = listOf(other, item)
        assertEquals(item, featuredVideo(stream, item.id, listOf(entry), true))
        assertEquals(other, featuredVideo(stream, null, listOf(entry), true))
        assertEquals(other, featuredVideo(stream, item.id, emptyList(), true))
        assertEquals(other, featuredVideo(stream, item.id, listOf(entry.copy(positionMs = 250_000)), true))
        assertEquals(other, featuredVideo(listOf(other), item.id, listOf(entry), true))
        assertNull(featuredVideo(emptyList(), item.id, listOf(entry), true))
    }

    @Test fun progressFollowsTheFeaturedIdAndTheRecordedDuration() {
        val other = entry.copy(item = item.copy(id = "other"), positionMs = 180_000)
        val progress = assertNotNull(featuredProgress(item, listOf(other, entry), resume = true))
        assertEquals(100_100L, progress.positionMs)
        assertEquals(150L, progress.secondsLeft)
        assertEquals(0.4004f, progress.fraction, 0.00001f)
        assertNull(featuredProgress(item, listOf(other), resume = true))
        assertNull(featuredProgress(item, emptyList(), resume = true))
    }

    @Test fun onlyAValidResumeGetsAnOverlay() {
        assertNull(featuredProgress(item, listOf(entry), resume = false))
        for (ms in listOf(-1L, 0L, 225_000L, 250_000L, 300_000L)) {
            assertNull(featuredProgress(item, listOf(entry.copy(positionMs = ms)), resume = true), "position $ms")
        }
        for (card in listOf(item.copy(isLive = true), item.copy(isUpcoming = true), item.copy(isShort = true),
            item.copy(playlist = PlaylistRef("list", "Mix")))) {
            assertNull(featuredProgress(card, listOf(entry), resume = true))
        }
    }

    @Test fun aMissingRecordedDurationUsesKnownMetadataOrOmitsProgress() {
        val noLength = item.copy(durationSec = null)
        val saved = entry.copy(item = item.copy(durationSec = 400), durationMs = 0)
        assertEquals(300L, featuredProgress(noLength, listOf(saved), true)?.secondsLeft)
        val unknown = listOf(saved.copy(item = noLength))
        assertEquals(200L, featuredProgress(item.copy(durationSec = 300), unknown, true)?.secondsLeft)
        assertNull(featuredProgress(noLength, unknown, true))
    }

    @Test fun theMostRecentStartedChapterWinsEvenAtItsExactBoundary() {
        val progress = assertNotNull(featuredProgress(item, listOf(entry), true))
        val chapters = listOf(Chapter("Later", 101_000, null), Chapter("Here", 100_100, null), Chapter("Start", 0, null))
        assertEquals("Here", progress.chapterAtPosition(chapters))
        assertNull(progress.chapterAtPosition(emptyList()))
        assertNull(progress.chapterAtPosition(chapters.take(1)))
        assertNull(progress.chapterAtPosition(chapters + Chapter("   ", 100_100, null)))
    }

    @Test fun shelfSkipsTheFeaturedAndHiddenVideosBeforeTakingTen() {
        val older = (1..HomePlanner.CONTINUE_MAX).map {
            entry.copy(item = item.copy(id = "older$it"), lastWatchedMs = 50L - it)
        }
        val hidden = entry.copy(item = item.copy(id = "hidden"))
        val history = listOf(entry, hidden) + older
        assertEquals(older, continueAfterFeatured(history, item.id, setOf("hidden"), emptySet()))
        assertEquals(emptyList(), continueAfterFeatured(listOf(entry), item.id, emptySet(), emptySet()))
    }
}
