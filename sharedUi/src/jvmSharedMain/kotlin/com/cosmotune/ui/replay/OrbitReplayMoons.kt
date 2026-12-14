package com.cosmotune.ui.replay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cosmotune.ui.orbit.OrbitMoon
import com.cosmotune.ui.orbit.orbitFonts
import com.cosmotune.ui.orbit.orbitLook
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/** One day of the month of moons: its number, how full its moon is (0 new to 1 full), and whether it is still to come. */
data class ReplayMoon(val day: Int, val fraction: Float, val toCome: Boolean)

/**
 * The month of moons for [month] from the listening per day ([dailyMs], keyed "YYYY-MM-DD"): the day with the most listening is the
 * full moon and the others are measured against it, with at least a thin crescent for a day that had any; days after [today] are to come.
 */
fun replayMoons(dailyMs: Map<String, Long>, month: YearMonth, today: LocalDate): List<ReplayMoon> {
    val days = (1..month.lengthOfMonth()).map { month.atDay(it) }
    val most = days.maxOf { dailyMs[it.toString()] ?: 0L }
    return days.map { day ->
        val ms = dailyMs[day.toString()] ?: 0L
        ReplayMoon(day.dayOfMonth, if (ms <= 0 || most <= 0) 0f else (ms.toFloat() / most).coerceIn(0.14f, 1f), day.isAfter(today))
    }
}

/**
 * The month a Replay shows as moons: the latest one with any listening in [dailyMs], or null when there is none.
 */
fun replayMonth(dailyMs: Map<String, Long>): YearMonth? =
    dailyMs.filterValues { it > 0 }.keys.mapNotNull { runCatching { YearMonth.from(LocalDate.parse(it)) }.getOrNull() }.maxOrNull()

/**
 * A month of listening as a month of moons (the Moonlight board's "Replay"): the month's name, how many of its days had music, and a
 * moon for every day, the fuller the longer. Under them the [figures] (hours, songs, new artists) in the wide face.
 */
@Composable
fun OrbitReplayMoons(dailyMs: Map<String, Long>, figures: List<OrbitReplayStat>, side: Dp, modifier: Modifier = Modifier, today: LocalDate = LocalDate.now()) {
    val month = remember(dailyMs) { replayMonth(dailyMs) } ?: return
    val moons = remember(dailyMs, month, today) { replayMoons(dailyMs, month, today) }
    val fonts = orbitFonts()
    val look = orbitLook()
    val name = month.month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault())
    val past = moons.count { !it.toCome }
    val heard = moons.count { it.fraction > 0f }
    Column(modifier.fillMaxWidth().padding(horizontal = side + 4.dp).testTag("replay:moons")) {
        Text(name, style = fonts.section, color = look.ink, modifier = Modifier.semantics { heading() })
        Text("$heard of $past days. The fuller the moon, the longer you played.", style = fonts.body, color = look.dim, modifier = Modifier.padding(top = 4.dp))
        Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 420.dp).padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
                for (letter in listOf("M", "T", "W", "T", "F", "S", "S")) Text(letter, style = fonts.label, color = look.dim, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
            val lead = month.atDay(1).dayOfWeek.value - 1
            (List<ReplayMoon?>(lead) { null } + moons).chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth()) {
                    for (slot in 0 until 7) {
                        val moon = week.getOrNull(slot)
                        if (moon == null) { Box(Modifier.weight(1f)); continue }
                        val now = month.atDay(moon.day) == today
                        Column(
                            Modifier.weight(1f).alpha(if (moon.toCome) 0.4f else 1f).clearAndSetSemantics {
                                contentDescription = "$name ${moon.day}, " + when { moon.toCome -> "still to come"; moon.fraction <= 0f -> "nothing played"; else -> "${(moon.fraction * 100).toInt()} percent of your longest day" }
                            },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            OrbitMoon(moon.fraction, look, size = 25.dp, spoken = false)
                            Text("${moon.day}", style = fonts.label.copy(fontSize = 11.sp, fontWeight = if (now) FontWeight(800) else FontWeight(500)), color = if (now) look.ink else look.dim)
                        }
                    }
                }
            }
        }
        if (figures.isNotEmpty()) Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            figures.forEach { figure ->
                Column(Modifier.semantics(mergeDescendants = true) { }) {
                    Text(figure.value, style = fonts.greeting.copy(fontSize = 28.sp, lineHeight = 32.sp), color = look.ink, maxLines = 1)
                    Text(figure.label, style = fonts.body, color = look.dim, maxLines = 1)
                }
            }
        }
    }
}
