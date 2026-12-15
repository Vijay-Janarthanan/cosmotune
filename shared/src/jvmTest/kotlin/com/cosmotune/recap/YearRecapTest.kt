package com.cosmotune.recap

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YearRecapTest {
    private val days = mapOf(
        "2026-03-01" to 10L, "2026-03-02" to 40L, "2026-03-03" to 5L, // three days running
        "2026-07-10" to 90L,                                           // the biggest day
        "2025-12-30" to 500L,                                          // last year: not counted
        "2026-08-01" to 0L, "not a date" to 99L,
    )

    @Test fun theYearsDaysStreakAndBiggestDay() {
        val recap = YearRecaps.of(2026, days, top = listOf("A" to 3, "B" to 1))
        assertEquals(4, recap.activeDays)
        assertEquals(3, recap.longestStreak)
        assertEquals(LocalDate.parse("2026-07-10"), recap.biggestDay)
        assertEquals(90L, recap.biggestDayValue)
        assertEquals(145L, recap.total)
        assertEquals(listOf("A" to 3, "B" to 1), recap.top)
        assertTrue(recap.days.keys.all { it.year == 2026 })
    }

    @Test fun aYearWithNothingIsEmpty() {
        val recap = YearRecaps.of(2024, days)
        assertTrue(recap.isEmpty)
        assertNull(recap.biggestDay)
    }

    @Test fun theRecapShowsInDecemberAndTheFirstWeekOfJanuary() {
        assertEquals(2026, YearRecaps.season(LocalDate.parse("2026-12-01")))
        assertEquals(2026, YearRecaps.season(LocalDate.parse("2026-12-31")))
        assertEquals(2026, YearRecaps.season(LocalDate.parse("2027-01-07")))
        assertNull(YearRecaps.season(LocalDate.parse("2027-01-08")))
        assertNull(YearRecaps.season(LocalDate.parse("2026-11-30")))
    }

    @Test fun datedEventsBecomeDailyTotals() {
        val zone = java.time.ZoneOffset.UTC
        val at = { day: String -> LocalDate.parse(day).atStartOfDay(zone).toInstant().toEpochMilli() + 3_600_000L }
        assertEquals(mapOf("2026-05-01" to 2L, "2026-05-02" to 1L),
            YearRecaps.countByDay(listOf(at("2026-05-01"), at("2026-05-01"), at("2026-05-02")), zone))
    }
}
