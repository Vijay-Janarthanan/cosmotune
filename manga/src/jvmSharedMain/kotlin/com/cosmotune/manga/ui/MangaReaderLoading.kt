package com.cosmotune.manga.ui

/**
 * The order the reader fetches pages around the one on screen (Mihon asks for the page it opens on first): the next page, then
 * the one before it so a step back is already there, then the rest ahead, up to [ahead] pages. Nothing when [ahead] is 0 (fetching
 * ahead is off, or the connection is metered), and never the page on screen itself, which has its own request.
 */
internal fun mangaPrefetchOrder(page: Int, count: Int, ahead: Int): List<Int> {
    if (ahead <= 0 || count <= 0) return emptyList()
    val forward = (page + 1..minOf(page + ahead, count - 1)).toList()
    val behind = (page - 1).takeIf { it in 0 until count }
    return if (behind == null) forward else forward.take(1) + behind + forward.drop(1)
}

/** The least solid the reader's card may be: any lower and its words are lost against the page. */
internal const val MANGA_CONTROLS_MIN_OPACITY = 0.4f

/** [stored] kept within what the card can show. */
internal fun readerControlsAlpha(stored: Float): Float = if (stored.isNaN()) 1f else stored.coerceIn(MANGA_CONTROLS_MIN_OPACITY, 1f)
