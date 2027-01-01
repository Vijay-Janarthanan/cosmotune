package com.cosmotune.reading.ui

import com.cosmotune.reading.data.*
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeVisitor

/** Match against the exact HTML sent to both native renderers, counting UTF-16 offsets as a DOM Range does. */
internal fun ReadingEpubContent.chapterText(section: ReadingEpubSection): String {
    val resource = requireNotNull(resource(section.href)) { "A chapter could not be checked." }
    if (!resource.first.startsWith("text/html")) return ""
    val body = Jsoup.parse(resource.second.toString(Charsets.UTF_8)).body()
    body.select("script, style").remove()
    return buildString {
        body.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) { if (node is TextNode) append(node.wholeText) }
            override fun tail(node: Node, depth: Int) = Unit
        })
    }
}

private fun String.words() = buildString {
    var gap = false
    for (c in this@words) {
        if (c.isWhitespace()) gap = isNotEmpty()
        else { if (gap) append(' '); append(c); gap = false }
    }
}
private fun String.digest() = MessageDigest.getInstance("SHA-256").digest(toByteArray()).toList()

/** Converting runs of layout whitespace to one space must not change offsets into the rendered chapter. */
private class ChapterText(val raw: String) {
    val words = raw.words()
    private val offsets by lazy {
        val indices = IntArray(words.length)
        var n = 0
        var gap = false
        for (i in raw.indices) {
            if (raw[i].isWhitespace()) { if (n > 0) gap = true }
            else {
                if (gap) { indices[n++] = i - 1; gap = false }
                indices[n++] = i
            }
        }
        indices
    }
    fun range(at: Int, length: Int) = offsets[at]..offsets[at + length - 1]
}

internal data class BookEditionPlan(
    val original: ReadingBook,
    val target: ReadingBook,
    val highlights: Map<ReadingHighlight, ReadingHighlight>,
    val bookmarks: Map<ReadingBookmark, ReadingBookmark>,
    val place: ReadingProgress?,
    val originalPlace: ReadingProgress?,
    val unmatched: Int,
) {
    val count get() = highlights.size + bookmarks.size
    /** A jump from an old note must not replace an existing position on the destination edition. */
    fun destination(locator: ReadingLocator?, state: ReadingState): ReadingLocator? = when {
        locator == null || target.id in state.progress -> null
        locator.highlightId != null -> highlights.entries.find { it.key.id == locator.highlightId }?.value?.locator()
        else -> bookmarks.entries.find { it.key.locator == locator }?.value?.locator
    }
}

/** Identical chapters can carry ordinary bookmarks. Only a unique quote can carry a highlight across changed chapters. */
internal suspend fun ReadingRepository.reviewEdition(original: ReadingBook, target: ReadingBook): BookEditionPlan = withContext(Dispatchers.IO) {
    require(original.id != target.id)
    val state = state.value
    val marks = state.highlights.filter { it.bookId == original.id }
    val bookmarks = state.bookmarks.filter { it.bookId == original.id }
    val oldPlace = state.progress[original.id]
    val newBook = inspectDocument(target.id)
    if (newBook !is ReadingDocument.Epub || original.format != ReadingFormat.EPUB)
        return@withContext BookEditionPlan(original, target, emptyMap(), emptyMap(), null, oldPlace, marks.size + bookmarks.size)
    val needed = (bookmarks.map { it.locator } + listOfNotNull(oldPlace?.locator))
        .mapNotNull { it.resourceHref?.substringBefore('#') }.toSet()
    val originalDigests = mutableMapOf<String, List<Byte>>()
    if (needed.isNotEmpty() && java.io.File(original.filePath).isFile) {
        try {
            val previous = inspectDocument(original.id) as ReadingDocument.Epub
            val content = ReadingEpubContent(previous, "https://publication.invalid/")
            for (section in previous.spine.filter { it.href in needed }) {
                currentCoroutineContext().ensureActive()
                val words = content.chapterText(section).words()
                if (words.isNotBlank()) originalDigests[section.href] = words.digest()
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { originalDigests.clear() } // Changed or unreadable file. Only use the saved quotes.
    }
    val content = ReadingEpubContent(newBook, "https://publication.invalid/")
    val identical = mutableMapOf<List<Byte>, MutableList<ReadingEpubSection>>()
    val phrases = marks.groupingBy { it.text.words() }.eachCount()
        .filter { (words, count) -> count == 1 && words.isNotBlank() && words.length < 4_000 }.keys.toMutableSet()
    data class Hit(val index: Int, val section: ReadingEpubSection, val range: IntRange, val fraction: Double)
    val found = mutableMapOf<String, Hit>()
    for ((index, section) in newBook.spine.withIndex()) {
        currentCoroutineContext().ensureActive()
        if (phrases.isEmpty() && originalDigests.isEmpty()) break
        val text = ChapterText(content.chapterText(section))
        if (originalDigests.isNotEmpty()) identical.getOrPut(text.words.digest()) { mutableListOf() }.add(section)
        val iterator = phrases.iterator()
        while (iterator.hasNext()) {
            currentCoroutineContext().ensureActive()
            val quote = iterator.next()
            val at = text.words.indexOf(quote)
            if (at < 0) continue
            if (quote in found || text.words.indexOf(quote, at + 1) >= 0) {
                found.remove(quote)
                iterator.remove() // Ambiguous anywhere in this edition.
            } else {
                val range = text.range(at, quote.length)
                found[quote] = Hit(index, section, range, range.first.toDouble() / text.raw.length)
            }
        }
    }
    // Stable ids deduplicate copies if the same move is made on two devices.
    fun id(old: String) = UUID.nameUUIDFromBytes(("${target.id}/$old").toByteArray()).toString()
    val existing = state.highlights.filter { it.bookId == target.id }.toMutableList()
    val copies = linkedMapOf<ReadingHighlight, ReadingHighlight>()
    for (mark in marks) {
        if (mark.text.length >= 4_000) continue // A truncated excerpt cannot verify the original selection.
        val hit = found[mark.text.words()] ?: continue
        val newId = id(mark.id)
        if (existing.any { it.id == newId || (it.href == hit.section.href && it.start <= hit.range.last && it.end > hit.range.first) }) continue
        val copy = mark.copy(id = newId, bookId = target.id, section = hit.index, chapter = hit.section.title.take(200),
            href = hit.section.href, start = hit.range.first, end = hit.range.last + 1, progression = hit.fraction)
        existing.add(copy)
        copies[mark] = copy
    }
    fun destination(old: ReadingLocator): ReadingLocator? {
        old.highlightId?.let { key -> copies.entries.find { it.key.id == key }?.let { return it.value.locator() } }
        val digest = originalDigests[old.resourceHref?.substringBefore('#') ?: return null] ?: return null
        val section = identical[digest]?.singleOrNull() ?: return null
        return ReadingLocator(section.href, old.progression)
    }
    val bookmarkCopies = bookmarks.mapNotNull { mark ->
        val locator = destination(mark.locator) ?: return@mapNotNull null
        val newId = id(mark.id)
        if (state.bookmarks.any { it.id == newId || (it.bookId == target.id && it.name == mark.name && it.locator == locator) }) return@mapNotNull null
        mark to mark.copy(id = newId, bookId = target.id, locator = locator)
    }.toMap()
    val place = oldPlace?.takeIf { target.id !in state.progress }?.locator?.let(::destination)?.let { locator ->
        val section = newBook.spine.first { it.href == locator.resourceHref }
        ReadingProgress(target.id, locator, chapterTitle = section.title.take(300),
            overall = ReadingProgressMath.overall(locator, newBook.spine.map { it.href }, newBook.spine.map { it.file.length() }))
    }
    BookEditionPlan(original, target, copies, bookmarkCopies, place, oldPlace, marks.size + bookmarks.size - copies.size - bookmarkCopies.size)
}

/** Revalidate the file and both sets of annotations before one atomic, additive write. */
internal suspend fun ReadingRepository.copyEdition(plan: BookEditionPlan) {
    check(plan.count > 0 || plan.place != null)
    val checked = reviewEdition(plan.original, plan.target)
    val changed = "The book or notes changed. Check the edition again."
    check(checked.copy(place = checked.place?.copy(updatedAtMs = plan.place?.updatedAtMs ?: 0L)) == plan) { changed }
    store.update { state ->
        check(plan.original in state.books && plan.target in state.books) { changed }
        check(state.highlights.containsAll(plan.highlights.keys) && state.bookmarks.containsAll(plan.bookmarks.keys)) { changed }
        val marks = plan.highlights.values
        val bookmarks = plan.bookmarks.values
        check(state.highlights.size + marks.size <= 50_000 && state.bookmarks.size + bookmarks.size <= 10_000) { "The notes limit would be exceeded." }
        check(state.highlights.none { old -> marks.any { old.id == it.id ||
            (old.bookId == it.bookId && old.href == it.href && old.start < it.end && it.start < old.end) } }) { changed }
        check(state.bookmarks.none { old -> bookmarks.any { it.id == old.id } }) { changed }
        val now = System.currentTimeMillis()
        val place = plan.place
        check(place == null || (plan.target.id !in state.progress && state.progress[plan.original.id] == plan.originalPlace)) { changed }
        state.copy(highlights = state.highlights + marks.map { it.copy(updatedAtMs = now) },
            bookmarks = state.bookmarks + bookmarks.map { it.copy(createdAtMs = now) },
            removed = state.removed - marks.map { it.id }.toSet() - bookmarks.map { it.id }.toSet(),
            progress = if (place == null) state.progress else state.progress + (place.bookId to place.copy(updatedAtMs = now)))
    }
}
