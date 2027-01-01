package com.cosmotune.manga.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** A language alone cannot identify a translation. A source can carry several groups in that language. */
@Serializable data class MangaTranslation(val language: String, val branch: String?, val scanlator: String?, val text: Boolean)
@Serializable data class MangaChapterHint(
    val number: Float, val volume: Int, val title: String, val translation: MangaTranslation,
    // Progress already stores this ID separately. It is meaningful only within the same series and translation.
    @Transient internal val chapterId: String? = null,
)

internal val MangaChapter.translation get() = MangaTranslation(language, branch, scanlator, text)
internal fun MangaChapter.hint() = MangaChapterHint(number, volume, title.take(500), translation, id)
internal fun MangaBook.savedHint(state: MangaLibraryState): MangaChapterHint? {
    val saved = state.progress[id] ?: return null
    return chapters.find { it.id == saved.chapterId }?.hint() ?: saved.chapter?.copy(chapterId = saved.chapterId)
}

/** Older libraries saved only an opaque chapter ID. Capture its number before replacing the source's list. */
internal fun MangaLibraryState.rememberChapter(book: MangaBook?): MangaLibraryState {
    book ?: return this
    val place = progress[book.id]?.takeIf { it.chapter == null } ?: return this
    val hint = book.savedHint(this) ?: return this
    return copy(progress = progress + (book.id to place.copy(chapter = hint)))
}

/** Missing whole chapters only. Avoid guessing across volumes, a decimal bonus chapter or two translations. */
internal fun MangaBook.firstGap(translation: MangaTranslation): MangaChapterHint? {
    val ordered = listedChapters().filter { it.translation == translation && it.number > 0f && it.number % 1f == 0f }
    for ((left, right) in ordered.zipWithNext()) {
        if (left.volume == right.volume && right.number > left.number + 1f)
            return MangaChapterHint(left.number + 1f, left.volume, "", translation)
    }
    return null
}

/** A refresh can withdraw a chapter that's still on disk. It stays available independently of the source. */
internal fun MangaLibraryState.retainOffline(detail: MangaBook): MangaBook {
    val old = books.find { it.id == detail.id } ?: return detail
    val listed = detail.chapters.mapTo(hashSetOf()) { it.id }
    val offline = old.chapters.filter { it.id !in listed && (it.id in downloads || it.id in incompleteDownloads) }
    return if (offline.isEmpty()) detail else detail.copy(chapters = detail.chapters + offline)
}

/** This goes through the same store and sync path whether the reader picked a chapter or switched in the review sheet. */
internal fun MangaLibraryState.withPlace(value: MangaProgress): MangaLibraryState {
    val id = value.bookId
    val book = books.find { it.id == id }
    val hint = book?.chapters?.find { it.id == value.chapterId }?.hint() ?: value.chapter
    val last = progress[id]
    val old = last?.chapter ?: book?.savedHint(this)
    val places = if (last != null && hint != null && old != null && old.translation != hint.translation) {
        val others = editionPlaces[id].orEmpty().filter { it.chapter?.translation != hint.translation && it.chapter?.translation != old.translation }
        editionPlaces + (id to (others + last.copy(chapter = old)).takeLast(24))
    } else editionPlaces
    return copy(progress = progress + (id to value.copy(chapter = hint)), editionPlaces = places)
}

internal fun MangaLibraryState.placeFor(chapter: MangaChapter): MangaProgress? =
    progress[chapter.bookId]?.takeIf { it.chapterId == chapter.id }
        ?: editionPlaces[chapter.bookId]?.firstOrNull { it.chapterId == chapter.id }

/** Match a unique number in the same volume. With no volume metadata, require a single candidate across all volumes. */
private class ChapterIndex(chapters: List<MangaChapter>, sameEdition: Boolean) {
    private val ids = if (sameEdition) chapters.groupBy { it.id } else null
    private val numbers = chapters.filter { it.number > 0f }.groupBy { it.number }
    private val titles = chapters.groupBy { it.title.trim().lowercase() }
    fun find(hint: MangaChapterHint): MangaChapter? {
        // Some sources publish several unnumbered chapters with identical titles. A withdrawn ID
        // must not silently turn into whichever of those chapters happens to remain.
        if (ids != null && hint.chapterId != null) return ids[hint.chapterId]?.singleOrNull()
        val candidates = when {
            hint.number > 0f -> numbers[hint.number]
            hint.title.isNotBlank() -> titles[hint.title.trim().lowercase()]
            else -> null
        }.orEmpty()
        return candidates.filter { it.volume == hint.volume || it.volume == 0 || hint.volume == 0 }.singleOrNull()
    }
}

internal data class MangaEditionPlan(
    val from: MangaBook, val to: MangaBook, val wanted: MangaChapterHint?, val translation: MangaTranslation,
    val chapter: MangaChapter?, val place: MangaProgress?, val read: Set<String>, val readBefore: Int, val bookmarked: Set<String>,
)

/** Only the selected translation receives marks. An existing position in that edition wins when switching back. */
internal fun MangaLibraryState.planEdition(from: MangaBook, to: MangaBook, translation: MangaTranslation,
    wanted: MangaChapterHint? = null): MangaEditionPlan {
    val saved = from.savedHint(this)
    val original = wanted?.translation ?: saved?.translation ?: from.listedChapters().firstOrNull()?.translation
    val source = from.chapters.filter { it.translation == original && it.bookId == from.id && it.sourceId == from.sourceId }
    val target = to.listedChapters().filter { it.translation == translation && it.bookId == to.id && it.sourceId == to.sourceId }
    val index = ChapterIndex(target, from.id == to.id && from.sourceId == to.sourceId && original == translation)
    fun carry(ids: Set<String>) = source.filter { it.id in ids }.mapNotNull { index.find(it.hint())?.id }.toSet()
    val existing = (listOfNotNull(progress[to.id]) + editionPlaces[to.id].orEmpty()).firstOrNull { place ->
        target.any { it.id == place.chapterId }
    }
    val requested = wanted ?: saved
    val chapter = when {
        original != null && original.text != translation.text -> null
        wanted == null && existing != null -> target.find { it.id == existing.chapterId }
        requested != null -> index.find(requested)
        from.id in progress -> null
        else -> target.firstOrNull { it.id !in readChapters } ?: target.firstOrNull()
    }
    val place = existing?.takeIf { it.chapterId == chapter?.id }
        ?: progress[from.id]?.takeIf { saved != null && requested == saved && chapter != null }
    return MangaEditionPlan(from, to, wanted, translation, chapter, place, carry(readChapters),
        source.count { it.id in readChapters }, carry(bookmarks))
}

/** No source or download is removed. A failed lookup or an empty chapter leaves the library exactly as it was. */
internal suspend fun MangaRepository.switchEdition(plan: MangaEditionPlan): MangaBook {
    val chapter = requireNotNull(plan.chapter) { "Choose an edition with this chapter." }
    val count = if (chapter.text) chapterText(chapter).blocks.size else {
        val pages = pages(chapter)
        require(pages.isNotEmpty()) { "This chapter has no pages. Choose another edition." }
        val page = (plan.place?.page ?: 0).coerceIn(pages.indices)
        val file = pageFile(pages[page], chapter.sourceId)
        val size = withContext(Dispatchers.IO) { MangaPageImages.size(file) }
        check(size != null && size.first > 0 && size.second > 0) { "This page could not be opened. Choose another edition." }
        pages.size
    }
    check(count > 0) { "This chapter is empty. Choose another edition." }
    store.update { state ->
        val (from, to) = plan
        check(state.planEdition(from, to, plan.translation, plan.wanted) == plan) { "Your place changed. Review this edition again." }
        val current = state.books.find { it.id == to.id }
        val selected = state.retainOffline(to).copy(addedAtMs = current?.addedAtMs ?: from.addedAtMs,
            title = state.titleEdits[to.id] ?: to.title)
        val same = from.id == to.id
        val previous = plan.place
        val page = (previous?.page ?: 0).coerceIn(0, count - 1)
        val moved = MangaProgress(to.id, chapter.id, page, count, previous?.mode ?: state.readerMode,
            reachedEnd = previous?.finished == true, pageOffsetPx = previous?.takeIf { it.chapterId == chapter.id }?.pageOffsetPx ?: 0,
            chapter = chapter.hint())
        fun <T> Map<String, T>.carry(): Map<String, T> =
            if (same || to.id in this || from.id !in this) this else this + (to.id to getValue(from.id))
        val updated = state.copy(books = state.books.filterNot { it.id == to.id } + selected,
            collections = state.collections.map { if (from.id in it.bookIds) it.copy(bookIds = it.bookIds + to.id) else it },
            notes = state.notes.carry(), seriesMode = state.seriesMode.carry(), seriesFit = state.seriesFit.carry(), tracks = state.tracks.carry())
        if (state.incognito) updated else updated.copy(
            readChapters = state.readChapters + plan.read, bookmarks = state.bookmarks + plan.bookmarked,
            newChapters = state.newChapters - plan.read - chapter.id,
        ).withPlace(moved)
    }
    return store.state.value.books.first { it.id == plan.to.id }
}
