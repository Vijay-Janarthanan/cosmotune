package com.cosmotune.music.data.recommendations

import com.cosmotune.music.data.model.ShelfItem
import java.io.File

/**
 * Which of the first shelf's songs Home's top card starts from. The shelf is ranked, so its first song is nearly always the same
 * favourite; the card takes the next one every time the app starts, and every half hour while it stays open.
 */
object HomeLead {
    /** How many of the shelf's best songs take turns. */
    const val ROTATION = 12
    private const val SLOT_MS = 30 * 60_000L
    @Volatile private var start = 0
    private val startedAtMs = System.currentTimeMillis()

    /** Counts this start of the app in [file]; called once as the app starts. */
    fun configure(file: File) { start = nextStart(file) }

    internal fun nextStart(file: File): Int {
        val next = (runCatching { file.readText().trim().toInt() }.getOrDefault(-1) + 1).coerceIn(0, 1_000_000)
        runCatching { file.parentFile?.mkdirs(); file.writeText(next.toString()) }
        return next
    }

    internal fun turn(start: Int, openForMs: Long): Int = start + (openForMs / SLOT_MS).toInt()

    /** This moment's turn. */
    fun turn(): Int = turn(start, System.currentTimeMillis() - startedAtMs)

    /** Where in [items] the card starts on [turn]; never the [loaded] song, which the mini player shows already. Null when empty. */
    fun index(items: List<ShelfItem>, turn: Int, loaded: String?): Int? {
        val count = items.size.coerceAtMost(ROTATION)
        if (count == 0) return null
        return (0 until count).map { Math.floorMod(turn + it, count) }.firstOrNull { loaded == null || items[it].videoId != loaded } ?: 0
    }
}
