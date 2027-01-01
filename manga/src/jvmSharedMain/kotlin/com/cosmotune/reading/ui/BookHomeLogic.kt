package com.cosmotune.reading.ui

import com.cosmotune.reading.data.*

/** The label describes a provider's offer. A catalogue record or a protected licence alone says nothing about full text. */
internal fun ReadingPublication.accessLabel(): String = when {
    sourceId == ArchiveBookCatalogue.COMMUNITY -> "Check edition"
    links.any { it.downloadFormat != null } -> "Full text"
    links.any { it.kind == ReadingLinkKind.STREAM && it.count > 0 } -> "Page stream"
    links.any { it.kind == ReadingLinkKind.BORROW } -> "Library loan"
    links.any { it.kind == ReadingLinkKind.SAMPLE } -> "Sample"
    links.any { it.kind == ReadingLinkKind.BUY } -> "Buy at source"
    links.any { it.requiresExternalReader } -> "Protected"
    sourceId == "gutenberg" -> "Check edition"
    else -> "Catalogue"
}

/** Show the source's scan count as such. It cannot establish the length or completeness of an EPUB. */
internal fun ReadingPublication.editionLine(compact: Boolean = false): String {
    val credit = if (compact) authors.firstOrNull().orEmpty() else authors.joinToString(", ")
    if (sourceId != ArchiveBookCatalogue.COMMUNITY) return credit
    val scans = scanImages?.let { if (it == 1) "1 scan image" else "$it scan images" }
    return listOfNotNull(credit, scans, publishedDate, languages.firstOrNull()).filter(String::isNotBlank).joinToString(" · ")
}

/** A single Archive record may contain a whole series. Reopen only an unambiguous file of that record. */
internal fun ReadingState.ownedEdition(publication: ReadingPublication, link: ReadingLink): ReadingBook? {
    val format = link.downloadFormat ?: return null
    val acquisition = ReadingAcquisition(publication.sourceId, publication.id, link.url)
    return books.singleOrNull { it.format == format && it.acquisition == acquisition }
}

/** Do not repeat a downloaded publication on the shelf. A shared title or author cannot identify an edition. */
internal fun ReadingState.savedForShelf(): List<ReadingPublication> {
    val downloaded = books.mapNotNull { it.sourceUrl?.takeIf(String::isNotBlank) }.toSet()
    val acquired = books.mapNotNull { it.acquisition }.toSet()
    return saved.filterNot { publication ->
        if (publication.sourceId == ArchiveBookCatalogue.COMMUNITY) {
            val offers = publication.links.filter { it.downloadFormat != null }
            offers.isNotEmpty() && offers.all { ReadingAcquisition(publication.sourceId, publication.id, it.url) in acquired }
        } else publication.links.any { it.kind == ReadingLinkKind.DETAILS && it.url in downloaded }
    }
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
