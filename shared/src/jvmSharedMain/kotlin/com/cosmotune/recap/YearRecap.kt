package com.cosmotune.recap

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * One mode's year at a glance (the yearly recap): the days used, the longest run of days in a row, the biggest day, and what
 * was used most. [days] holds each day's amount in that mode's own unit (time listened or read, songs heard, titles watched).
 */
data class YearRecap(
    val year: Int,
    val days: Map<LocalDate, Long>,
    val activeDays: Int,
    val longestStreak: Int,
    val biggestDay: LocalDate?,
    val biggestDayValue: Long,
    val total: Long,
    val top: List<Pair<String, Int>>,
) {
    val isEmpty: Boolean get() = activeDays == 0
}

object YearRecaps {
    /** The recap of [year] from daily amounts keyed `YYYY-MM-DD`; other years, unreadable keys and empty days are left out. */
    fun of(year: Int, daily: Map<String, Long>, top: List<Pair<String, Int>> = emptyList()): YearRecap {
        val days = daily.mapNotNull { (key, value) ->
            val date = runCatching { LocalDate.parse(key) }.getOrNull() ?: return@mapNotNull null
            if (date.year != year || value <= 0) null else date to value
        }.toMap().toSortedMap()
        var longest = 0
        var run = 0
        var previous: LocalDate? = null
        for (date in days.keys) {
            run = if (previous?.plusDays(1) == date) run + 1 else 1
            longest = maxOf(longest, run)
            previous = date
        }
        val biggest = days.maxByOrNull { it.value }
        return YearRecap(year, days, days.size, longest, biggest?.key, biggest?.value ?: 0L, days.values.sum(), top)
    }

    /** The year a recap is shown for on [today]: this year through December, last year in the first week of January. */
    fun season(today: LocalDate = LocalDate.now()): Int? = when {
        today.monthValue == 12 -> today.year
        today.monthValue == 1 && today.dayOfMonth <= 7 -> today.year - 1
        else -> null
    }

    /** How many of [times] (epoch ms) fall on each day, for modes that record events rather than time. */
    fun countByDay(times: List<Long>, zone: ZoneId = ZoneId.systemDefault()): Map<String, Long> =
        times.groupingBy { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toString() }.eachCount().mapValues { it.value.toLong() }
}
