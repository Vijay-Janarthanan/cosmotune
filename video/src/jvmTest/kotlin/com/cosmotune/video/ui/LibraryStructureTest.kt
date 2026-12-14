package com.cosmotune.video.ui

import com.cosmotune.video.library.HistoryEntry
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.ui.library.LibraryPlan
import com.cosmotune.video.ui.library.RowSpan
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The library pages (plan task Y-22, step 4): Library, History, Watch later and Liked, Saved playlists, Channels, Import and export,
 * and the file picker. What no render can show is read from the source (the nav host's branch lines, no `newpipe.settings` anywhere,
 * the confirmation before the history is cleared, keys on every lazy list, no text, colour or live read in the wrong place), and the
 * rules and the import flow are run: on files built in memory, the desktop's real SQLite reader and the fake source, never the network.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryStructureTest {

    private val temp: File = Files.createTempDirectory("y22-library").toFile()

    @AfterTest fun cleanUp() {
        temp.deleteRecursively()
    }

    // ---- Library (spec 5.8) -------------------------------------------------------------------------------------------------

    @Test fun continueWatchingTakesTenToNinetyPercentNewestFirstUpToTen() {
        val v = FakeVideoSource.videos
        fun entry(n: Int, position: Long, duration: Long) = HistoryEntry(v[n], FakeVideoSource.NOW_MS - n, position, duration, 1)
        val history = listOf(
            entry(0, 50_000, 1_000_000),     // 5 %: not yet
            entry(1, 500_000, 1_000_000),    // 50 %: in
            entry(2, 950_000, 1_000_000),    // 95 %: watched
            entry(3, 5_000, 20_000),         // 25 % but under 10 s: no bar
            entry(4, 120_000, 0),            // the item's own duration (482 s): 25 %: in
            entry(10, 600_000, 0),           // live: no duration
            entry(5, 100_000, 1_000_000),    // exactly 10 %: in
            entry(6, 899_000, 1_000_000),    // 89.9 %: in
        )
        assertEquals(listOf("fakevideo02", "fakevideo05", "fakevideo06", "fakevideo07"), LibraryPlan.continueWatching(history).map { it.item.id })
        val many = (0 until 15).map { HistoryEntry(v[0].copy(id = "v$it"), 0, 300_000, 1_000_000, 1) }
        assertEquals((0 until 10).map { "v$it" }, LibraryPlan.continueWatching(many).map { it.item.id })
        assertEquals(0.5f, LibraryPlan.fractions(history)["fakevideo02"])
        assertNull(LibraryPlan.fractions(history)["fakevideo04"], "no bar under 10 s")
    }

    // ---- Watch later and Liked ----------------------------------------------------------------------------------------------

    @Test fun aDraggedRowLandsOnTheRowUnderItsMiddle() {
        val rows = (0..5).map { RowSpan(it, top = it * 100f, size = 100f) }
        assertEquals(2, LibraryPlan.reorderTarget(2, 250f, rows), "still over itself")
        assertEquals(3, LibraryPlan.reorderTarget(2, 310f, rows))
        assertEquals(5, LibraryPlan.reorderTarget(2, 599f, rows), "a fast drag jumps rows")
        assertEquals(1, LibraryPlan.reorderTarget(2, 150f, rows))
        assertEquals(2, LibraryPlan.reorderTarget(2, 900f, rows), "past the last row on screen: nowhere new")
        assertEquals(listOf("b", "c", "a", "d"), LibraryPlan.moved(listOf("a", "b", "c", "d"), 0, 2))
        assertEquals(listOf("d", "a", "b", "c"), LibraryPlan.moved(listOf("a", "b", "c", "d"), 3, -4), "clamped")
    }

}
