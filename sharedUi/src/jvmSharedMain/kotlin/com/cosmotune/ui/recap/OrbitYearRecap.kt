package com.cosmotune.ui.recap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cosmotune.recap.YearRecap
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * A mode's year at a glance: every day of [recap]'s year as a square (Monday at the top, a week to a column) shaded by how much
 * was used, then the days used, the longest run, the biggest day, and what was used most. [amount] words a day's or the year's
 * amount in the mode's unit ("3 h 20 min", "12 songs").
 */
@Composable
fun OrbitYearRecapCard(title: String, recap: YearRecap, amount: (Long) -> String, modifier: Modifier = Modifier, topLabel: String = "Most of all",
    /** Words a top entry's figure (its plays, chapters, minutes). */
    topAmount: (Int) -> String = { "$it" }) {
    val fonts = orbitFonts()
    val look = orbitLook()
    val first = remember(recap.year) { LocalDate.of(recap.year, 1, 1) }
    val weeks = remember(recap.year) { (ChronoUnit.DAYS.between(first, LocalDate.of(recap.year, 12, 31)) + first.dayOfWeek.value - 1) / 7 + 1 }
    val high = remember(recap) { recap.days.values.maxOrNull()?.coerceAtLeast(1L) ?: 1L }
    val summary = buildString {
        append("${recap.activeDays} ${if (recap.activeDays == 1) "day" else "days"}")
        if (recap.longestStreak > 1) append(", longest run ${recap.longestStreak} days in a row")
    }
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(look.row).padding(18.dp)
        .testTag("recap:${recap.year}"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = fonts.section, color = look.ink)
        Text("${amount(recap.total)} in ${recap.year}", style = fonts.title, color = look.ink)
        Canvas(Modifier.fillMaxWidth().aspectRatio(weeks.toFloat() / 7f).semantics { contentDescription = "$summary in ${recap.year}" }) {
            val cell = size.width / weeks
            val gap = cell * 0.18f
            var day = first
            while (day.year == recap.year) {
                val index = ChronoUnit.DAYS.between(first, day) + first.dayOfWeek.value - 1
                val value = recap.days[day] ?: 0L
                val tint = if (value <= 0L) look.ink.copy(alpha = 0.07f) else look.accent.copy(alpha = 0.25f + 0.75f * value.toFloat() / high)
                drawRoundRect(tint, Offset((index / 7) * cell + gap / 2, (index % 7) * cell + gap / 2), Size(cell - gap, cell - gap),
                    CornerRadius(cell * 0.22f))
                day = day.plusDays(1)
            }
        }
        Text(summary, style = fonts.body, color = look.dim)
        recap.biggestDay?.let { day ->
            Text("Biggest day ${day.format(DateTimeFormatter.ofPattern("d MMMM"))}, ${amount(recap.biggestDayValue)}", style = fonts.body, color = look.dim)
        }
        if (recap.top.isNotEmpty()) {
            Text(topLabel, style = fonts.label, color = look.dim, modifier = Modifier.padding(top = 4.dp))
            recap.top.take(3).forEachIndexed { index, (name, count) ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("${index + 1}", style = fonts.title, color = look.accent)
                    Text(name, style = fonts.title, color = look.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(topAmount(count), style = fonts.label, color = look.dim)
                }
            }
        }
    }
}

/** Watch's year for the yearly recap: titles and episodes played each day, and the titles played most that year. */
fun watchYearRecap(items: List<com.cosmotune.watch.model.WatchProgress>, year: Int, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): YearRecap {
    val thatYear = items.filter { java.time.Instant.ofEpochMilli(it.updatedAtMs).atZone(zone).year == year }
    val top = thatYear.mapNotNull { it.summary?.name }.groupingBy { it }.eachCount().entries
        .sortedByDescending { it.value }.take(3).map { it.key to it.value }
    return com.cosmotune.recap.YearRecaps.of(year, com.cosmotune.recap.YearRecaps.countByDay(thatYear.map { it.updatedAtMs }, zone), top)
}
