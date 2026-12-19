package com.cosmotune.reading.ui

import com.cosmotune.reading.data.*

/** The label describes a provider's offer. A catalogue record or a protected licence alone says nothing about full text. */
internal fun ReadingPublication.accessLabel(): String = when {
    links.any { it.downloadFormat != null } -> "Full text"
    links.any { it.kind == ReadingLinkKind.STREAM && it.count > 0 } -> "Page stream"
    links.any { it.kind == ReadingLinkKind.BORROW } -> "Library loan"
    links.any { it.kind == ReadingLinkKind.SAMPLE } -> "Sample"
    links.any { it.kind == ReadingLinkKind.BUY } -> "Buy at source"
    links.any { it.requiresExternalReader } -> "Protected"
    else -> "Catalogue"
}

/** Do not repeat a downloaded publication on the shelf. A shared title or author cannot identify an edition. */
internal fun ReadingState.savedForShelf(): List<ReadingPublication> {
    val downloaded = books.mapNotNull { it.sourceUrl?.takeIf(String::isNotBlank) }.toSet()
    return saved.filterNot { publication -> publication.links.any { it.kind == ReadingLinkKind.DETAILS && it.url in downloaded } }
}

/** One item in Notes, whether opened from the whole library or a single chapter. */
internal class Kept(val key: String, val at: Long, val book: ReadingBook, val highlight: ReadingHighlight? = null, val bookmark: ReadingBookmark? = null)

internal fun ReadingState.keptNotes(booksById: Map<String, ReadingBook>): List<Kept> =
    (highlights.mapNotNull { mark -> booksById[mark.bookId]?.let { Kept("highlight:${mark.id}", mark.updatedAtMs, it, highlight = mark) } } +
        bookmarks.mapNotNull { mark -> booksById[mark.bookId]?.let { Kept("mark:${mark.id}", mark.createdAtMs, it, bookmark = mark) } }).sortedByDescending { it.at }

internal class ChapterNotes(val place: String, val items: List<Kept>, val bookWide: Boolean) {
    val count = if (items.size == 1) "1 note" else "${items.size} notes"
}

/** The resource, not its display title or the fragment within it, identifies the chapter in this book. */
internal fun ReadingState.chapterNotes(book: ReadingBook): ChapterNotes {
    val saved = progress.getValue(book.id)
    val here = saved.locator
    val href = here.resourceHref?.substringBefore('#')?.takeIf(String::isNotBlank)
    val pdf = book.format == ReadingFormat.PDF
    val bookWide = !pdf && href == null
    val items = keptNotes(mapOf(book.id to book)).filter { item ->
        when {
            pdf -> item.bookmark?.locator?.page == here.page
            bookWide -> true
            else -> (item.highlight?.href ?: item.bookmark?.locator?.resourceHref)?.substringBefore('#') == href
        }
    }
    val place = when {
        pdf -> "Page ${here.page + 1}"
        !bookWide && saved.chapterTitle.isNotBlank() -> saved.chapterTitle
        else -> items.firstNotNullOfOrNull { it.highlight?.chapter?.takeIf { title -> !bookWide && title.isNotBlank() } }
            ?: "${((fraction(book) ?: 0f) * 100).toInt()}% read"
    }
    return ChapterNotes(place, items, bookWide)
}
