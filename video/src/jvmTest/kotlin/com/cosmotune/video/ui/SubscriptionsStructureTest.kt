package com.cosmotune.video.ui

import com.cosmotune.video.feed.FakeSubscriptionFeed
import com.cosmotune.video.feed.FeedGroup
import com.cosmotune.video.library.HistoryEntry
import com.cosmotune.video.library.Subscription
import com.cosmotune.video.model.VideoItem
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.ui.subscriptions.SubscriptionsFeedPlan
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Subscriptions tab (plan task Y-21, step 2): what no render can show is read from the source (the refresh on open and on pull,
 * the keys of every lazy item, the branch line, the calls the brief names, where the colours come from), and the decisions the page
 * makes about the feed are run (the channel filter, the Shorts shelf, the order of the strip, the day groups, the quiet refresh).
 */
class SubscriptionsStructureTest {

    // ---- The decisions, run -----------------------------------------------------------------------------------------------

    private fun video(id: String, channel: String?, at: Long?, short: Boolean = false, upcoming: Boolean = false) = VideoItem(
        id = id, title = id, channelId = channel, channelName = channel, channelAvatarUrl = null, thumbnailUrl = null, durationSec = null, viewCount = null,
        uploadedAtMs = at, uploadedText = null, isUpcoming = upcoming, isShort = short,
    )

    private fun sub(id: String, name: String = id, last: Long? = null) = Subscription(id, name, null, 0L, last)

    private val now = FakeVideoSource.NOW_MS

    @Test fun aPickedChannelLeavesItsVideosAndTheListHasEachVideoOnce() {
        val items = listOf(video("a1", "A", 3), video("b1", "B", 2), video("a2", "A", 1), video("a1", "A", 3), video("n1", null, 0))
        assertEquals(listOf("a1", "b1", "a2", "n1"), SubscriptionsFeedPlan.forChannel(items, null).map { it.id }, "all: each video once, the feed's order")
        assertEquals(listOf("a1", "a2"), SubscriptionsFeedPlan.forChannel(items, "A").map { it.id })
        assertEquals(emptyList(), SubscriptionsFeedPlan.forChannel(items, "C"))
        assertEquals(emptyList(), SubscriptionsFeedPlan.forChannel(emptyList(), null))
    }

    @Test fun newVideosAreTheLastThreeDaysUploadsYouHaveNotOpened() {
        val hour = 60 * 60 * 1000L
        val fresh = video("fresh", "A", now - hour)
        val edge = video("edge", "B", now - SubscriptionsFeedPlan.NEW_FOR_MS)
        val old = video("old", "B", now - SubscriptionsFeedPlan.NEW_FOR_MS - 1)
        val short = video("short", "A", now - hour, short = true)
        val premiere = video("premiere", "A", now + hour, upcoming = true)
        val undated = video("undated", "C", null)
        val all = listOf(fresh, edge, old, short, premiere, undated)
        assertEquals(listOf("fresh", "edge"), SubscriptionsFeedPlan.newVideos(all, emptyMap(), now).map { it.id })
        val opened = HistoryEntry(fresh, now, 0L, 0L, 1)
        assertEquals(listOf("edge"), SubscriptionsFeedPlan.newVideos(all, mapOf("fresh" to opened), now).map { it.id }, "an opened video is not new")
    }

    @Test fun theShelfShowsFromThreeShortsNewestFirstAndNotWithHideShorts() {
        assertEquals(3, SubscriptionsFeedPlan.SHELF_MIN_SHORTS)
        val s1 = video("s1", "A", 10, short = true)
        val s2 = video("s2", "A", 30, short = true)
        val s3 = video("s3", "B", 20, short = true)
        val s4 = video("s4", "B", null, short = true)
        val v = video("v1", "A", 40)
        assertEquals(emptyList(), SubscriptionsFeedPlan.shelf(listOf(s1, s2, v), hideShorts = false), "two Shorts are no shelf")
        assertEquals(listOf("s2", "s3", "s1"), SubscriptionsFeedPlan.shelf(listOf(s1, v, s2, s3), hideShorts = false).map { it.id }, "newest first, videos left out")
        assertEquals(listOf("s2", "s3", "s1", "s4"), SubscriptionsFeedPlan.shelf(listOf(s4, s1, s2, s3), hideShorts = false).map { it.id }, "no time: last")
        assertEquals(emptyList(), SubscriptionsFeedPlan.shelf(listOf(s1, s2, s3), hideShorts = true), "Hide Shorts hides it")
        assertEquals(emptyList(), SubscriptionsFeedPlan.shelf(listOf(v), hideShorts = false))
    }

    @Test fun theSampleFeedOfTheFakesGivesAShelfAndAFullPage() {
        val feed = FakeSubscriptionFeed.SAMPLE
        assertEquals(4, SubscriptionsFeedPlan.shelf(feed.items, hideShorts = false).size)
        assertEquals(feed.items.size, SubscriptionsFeedPlan.forChannel(feed.items, null).size)
        val groups = SubscriptionsFeedPlan.groups(feed.items, now, ZoneOffset.UTC)
        assertEquals(feed.items.size, groups.sumOf { it.second.size }, "no item is lost under the overlines, Shorts included")
        assertTrue(groups.first().first == FeedGroup.TODAY || groups.first().first == FeedGroup.YESTERDAY)
    }

    @Test fun theStripPutsTheNewestUploadFirstFromTheFeedAndTheRecordedTime() {
        val items = listOf(video("c1", "C", 300), video("a1", "A", 100), video("b1", "B", 200), video("b0", "B", 50))
        val channels = listOf(sub("A"), sub("B"), sub("C"), sub("D", "dee"), sub("E", "Eve"))
        assertEquals(listOf("C", "B", "A", "D", "E"), SubscriptionsFeedPlan.stripOrder(channels, items).map { it.channelId }, "newest first; none known: by name")
        // a recorded time counts when it is later than the feed's, and alone when the feed has nothing
        val recorded = listOf(sub("A", last = 500), sub("B"), sub("D", "dee", last = 250))
        assertEquals(listOf("A", "D", "B"), SubscriptionsFeedPlan.stripOrder(recorded, items.filter { it.channelId != "C" }).map { it.channelId })
        // a premiere still to come does not make a channel the newest
        val premiere = listOf(video("p1", "A", 10_000, upcoming = true), video("b1", "B", 200), video("a1", "A", 100))
        assertEquals(listOf("B", "A"), SubscriptionsFeedPlan.stripOrder(listOf(sub("A"), sub("B")), premiere).map { it.channelId })
        assertEquals(emptyList(), SubscriptionsFeedPlan.stripOrder(emptyList(), items))
        // ties and unknowns keep a stable order by name, case ignored
        assertEquals(listOf("x", "Y", "z"), SubscriptionsFeedPlan.stripOrder(listOf(sub("2", "z"), sub("1", "Y"), sub("3", "x")), emptyList()).map { it.name })
    }

    @Test fun theDayGroupsAreTheFeedsFromTheLocalMidnight() {
        val midnight = now - now % 86_400_000L   // the fakes' clock is noon UTC on the day
        val day = 86_400_000L
        val items = listOf(
            video("t", "A", midnight + 1_000), video("y", "A", midnight - 1_000), video("w", "A", midnight - 3 * day),
            video("m", "A", midnight - 20 * day), video("o", "A", midnight - 90 * day), video("n", "A", null),
        )
        val groups = SubscriptionsFeedPlan.groups(items, now, ZoneOffset.UTC)
        assertEquals(listOf(FeedGroup.TODAY, FeedGroup.YESTERDAY, FeedGroup.THIS_WEEK, FeedGroup.THIS_MONTH, FeedGroup.OLDER), groups.map { it.first })
        assertEquals(listOf("o", "n"), groups.last().second.map { it.id }, "older holds the old and the undated, in feed order")
        assertEquals(emptyList(), SubscriptionsFeedPlan.groups(emptyList(), now, ZoneOffset.UTC))
    }

    @Test fun theFeedKeepsItsOrderWhenNothingIsFiltered() {
        val items = FakeSubscriptionFeed.SAMPLE.items
        assertEquals(items, SubscriptionsFeedPlan.forChannel(items, null))
    }
}
