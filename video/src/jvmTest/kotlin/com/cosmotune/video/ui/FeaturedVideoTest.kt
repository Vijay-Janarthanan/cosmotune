package com.cosmotune.video.ui

import com.cosmotune.video.home.HomePlanner
import com.cosmotune.video.library.HistoryEntry
import com.cosmotune.video.model.Chapter
import com.cosmotune.video.model.PlaylistRef
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.feed.FeedChannelGroup
import com.cosmotune.video.ui.home.featuredProgress
import com.cosmotune.video.ui.home.homeSections
import com.cosmotune.video.ui.home.returnRow
import com.cosmotune.video.ui.home.upNextCount
import com.cosmotune.video.ui.watch.chapterList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FeaturedVideoTest {
    private val item = FakeVideoSource.videos.first()
    private val entry = HistoryEntry(item, lastWatchedMs = 50, positionMs = 100_100, durationMs = 250_000, watchCount = 1)

    @Test fun theNextShelfKeepsItsOwnFocusRowAndLeavesPlaylistsInTheFeed() {
        val second = item.copy(id = "second")
        val playlist = item.copy(id = "mix", playlist = PlaylistRef("list", "Mix"))
        val last = item.copy(id = "last")
        val page = homeSections(listOf(item, second, playlist, last))
        assertEquals(1, page.upNextCount)
        assertEquals(listOf(second, playlist, last), page.more)
        assertEquals(1, page.returnRow(second.id, wide = true, groups = false))
        assertEquals(4, page.returnRow(second.id, wide = false, groups = false))
        assertEquals(3, page.returnRow(playlist.id, wide = true, groups = false))
        assertEquals(7, page.returnRow(last.id, wide = false, groups = false))
    }

    @Test fun chapterRowsAreOrderedAndSeekableForKnownAndUnknownLengths() {
        val start = Chapter("Opening", 0L, null)
        val next = Chapter("Track", 50_000L, null)
        val outside = Chapter("End", 60_000L, null)
        val incoming = listOf(outside, next, Chapter("Invalid", -1, null), start)
        assertEquals(listOf(start, next), chapterList(incoming, 60_000))
        assertEquals(listOf(start, next, outside), chapterList(incoming, 0))
    }

    @Test fun theNewestEligibleWatchLeadsEvenWithNoProviderResponse() {
        val other = item.copy(id = "other")
        val stream = listOf(other, item)
        assertEquals(item, homeSections(stream, listOf(entry)).hero)
        assertEquals(other, homeSections(stream, listOf(entry), resume = false).hero)
        assertEquals(other, homeSections(stream).hero)
        assertEquals(other, homeSections(stream, listOf(entry.copy(positionMs = 250_000))).hero)
        assertEquals(item, homeSections(listOf(other), listOf(entry)).hero)
        val newest = entry.copy(item = other, lastWatchedMs = 95, positionMs = 8_000)
        val live = entry.copy(item = item.copy(id = "live", isLive = true), lastWatchedMs = 99)
        val complete = entry.copy(item = item.copy(id = "done"), lastWatchedMs = 98, positionMs = 250_000)
        val offline = homeSections(emptyList(), listOf(entry, live, newest, complete))
        assertEquals(other, offline.hero)
        assertEquals(listOf(item), offline.continuing)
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

    @Test fun shelfSkipsTheFeaturedBeforeTakingTen() {
        val older = (1..HomePlanner.CONTINUE_MAX).map {
            entry.copy(item = item.copy(id = "older$it"), lastWatchedMs = 50L - it)
        }
        assertEquals(older.map { it.item }, homeSections(emptyList(), listOf(entry) + older).continuing)
        assertEquals(emptyList(), homeSections(emptyList(), listOf(entry)).continuing)
    }

    @Test fun oneChannelFillsTheShelfAndFeedWithoutRepeatingSavesOrShorts() {
        val items = (1..18).map { item.copy(id = "new$it", channelId = "channel", uploadedAtMs = 20L - it) }
        val other = item.copy(id = "other", channelId = "other")
        val short = item.copy(id = "clip", isShort = true)
        val group = FeedChannelGroup("one", "One channel", setOf("channel"))
        val mixed = listOf(item, other, short) + items
        val page = homeSections(mixed, listOf(entry, entry.copy(item = items[0], lastWatchedMs = 40)),
            subscriptions = mixed + items, group = group, watchLater = listOf(item, short) + items.take(3), shorts = listOf(short))
        assertEquals(listOf(items[0]), page.continuing)
        assertEquals(items.subList(1, 3), page.saved)
        assertEquals(items.subList(3, 13), page.subscriptions)
        assertEquals(listOf(other) + items.drop(13), page.more)
        val all = listOfNotNull(page.hero) + page.continuing + page.saved + page.subscriptions + page.shorts + page.more
        assertEquals(mixed.size, all.size)
        assertEquals(mixed.map { it.id }.toSet(), all.map { it.id }.toSet())
        assertEquals(listOf(short), page.shorts)
        assertEquals(0, page.returnRow(item.id, wide = true, groups = true))
        assertEquals(3, page.returnRow(item.id, wide = false, groups = true))
        assertEquals(5, page.returnRow(items[3].id, wide = false, groups = true))
        assertEquals(3, page.returnRow(items[1].id, wide = true, groups = true))
        assertNull(page.returnRow("gone", wide = true, groups = true))
        assertEquals(listOf(other), homeSections(mixed, subscriptions = mixed, group = group.copy(channelIds = setOf("other"))).subscriptions)
        assertEquals(items.take(3), homeSections(emptyList(), watchLater = items.take(3)).saved)
    }
}
