package com.cosmotune.ui.recap

import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProgress
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class WatchYearRecapTest {
    private val zone = ZoneOffset.UTC
    private fun at(day: String) = LocalDate.parse(day).atStartOfDay(zone).toInstant().toEpochMilli() + 60_000L
    private val series = TitleSummary(WatchKey("t:series"), TitleType.SERIES, "A series")
    private val film = TitleSummary(WatchKey("t:film"), TitleType.FILM, "A film")

    @Test fun theYearsTitlesByDayAndWhatWasWatchedMost() {
        val items = listOf(
            WatchProgress(WatchKey("e:1"), 1, 10, at("2026-04-01"), summary = series),
            WatchProgress(WatchKey("e:2"), 1, 10, at("2026-04-01"), summary = series),
            WatchProgress(WatchKey("t:film"), 1, 10, at("2026-04-02"), summary = film),
            WatchProgress(WatchKey("e:0"), 1, 10, at("2025-04-02"), summary = series),
        )
        val recap = watchYearRecap(items, 2026, zone)
        assertEquals(2, recap.activeDays)
        assertEquals(3L, recap.total)
        assertEquals(listOf("A series" to 2, "A film" to 1), recap.top)
    }
}
