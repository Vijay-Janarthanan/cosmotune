package com.cosmotune.reading.ui

import androidx.compose.ui.input.key.Key
import com.cosmotune.reading.data.ReadingLocator

internal enum class ReaderKey { PREVIOUS, NEXT, UP, DOWN, TOOLS }

internal fun readerKey(key: Key, volumeKeys: Boolean): ReaderKey? = when (key) {
    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> ReaderKey.TOOLS
    Key.DirectionLeft -> ReaderKey.PREVIOUS
    Key.DirectionRight -> ReaderKey.NEXT
    Key.DirectionUp, Key.PageUp -> ReaderKey.UP
    Key.DirectionDown, Key.PageDown, Key.Spacebar -> ReaderKey.DOWN
    Key.VolumeUp -> ReaderKey.UP.takeIf { volumeKeys }
    Key.VolumeDown -> ReaderKey.DOWN.takeIf { volumeKeys }
    else -> null
}

/** Left/right jump to chapter starts. Paging up across a boundary lands at the previous chapter's end. */
internal suspend fun ReadingPageControl.turnByKey(key: ReaderKey, spine: List<String>, section: Int): ReadingLocator? {
    if (key == ReaderKey.TOOLS || section !in spine.indices) return null
    val forward = key == ReaderKey.NEXT || key == ReaderKey.DOWN
    if (key == ReaderKey.UP || key == ReaderKey.DOWN) {
        if (href != spine[section]) return null
        val before = loads
        val result = run(ReadingEpubScripts.screenOrEdge(forward, slide, curl)) ?: return null
        if (loads != before) return null
        if (result != "edge") {
            onTurn?.invoke(forward)
            return null
        }
    }
    val next = spine.getOrNull(section + if (forward) 1 else -1) ?: return null
    onTurn?.invoke(forward)
    return ReadingLocator(next, progression = if (key == ReaderKey.UP) 1.0 else 0.0)
}
