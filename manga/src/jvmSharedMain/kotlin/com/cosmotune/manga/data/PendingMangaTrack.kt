package com.cosmotune.manga.data

import java.time.LocalDate
import kotlinx.serialization.Serializable

/** Bound to the original account and link. A server mark uses a chapter id in place of a list id. */
@Serializable
data class PendingMangaTrack(
    val bookId: String,
    val service: String,
    val remoteId: String,
    val user: String,
    val chapter: Int,
    val day: String,
    val complete: Boolean = false,
    val failed: Boolean = false,
)

/** Commit progress and its delivery records in the same atomic library write. No reading needs to happen after restart. */
internal fun MangaLibraryState.queueTracking(old: MangaLibraryState, day: LocalDate = LocalDate.now()): MangaLibraryState {
    val changed = readChapters !== old.readChapters && readChapters != old.readChapters
    if (pendingTracks.isEmpty() && !changed && trackFailures.isEmpty()) return this
    val series = books.associateBy { it.id }
    val pending = pendingTracks.filterTo(mutableListOf()) { item ->
        val book = series[item.bookId] ?: return@filterTo false
        if (item.service == MangaTrackers.KOMGA) {
            serverWriteBack && item.remoteId in readChapters && sources.any { it.id == book.sourceId && it.enabled && it.baseUrl == item.user }
        } else {
            trackerAccounts[item.service]?.user == item.user &&
                tracks[item.bookId].orEmpty().any { it.service == item.service && it.remoteId == item.remoteId && it.chapter < item.chapter } &&
                (!changed || mangaTrackedChapter(book, readChapters) >= item.chapter)
        }
    }
    if (changed && !incognito) {
        val added = readChapters - old.readChapters
        for (book in books) {
            if (isPrivate(book.id) || book.chapters.none { it.id in added }) continue
            val source = sources.find { it.id == book.sourceId && it.enabled && it.kind in setOf("komga", "suwayomi") }
            if (serverWriteBack && source != null) {
                book.chapters.filter { it.id in added }.forEach { chapter ->
                    pending += PendingMangaTrack(book.id, MangaTrackers.KOMGA, chapter.id, source.baseUrl, 0, day.toString())
                }
            }
            val count = mangaTrackedChapter(book, readChapters)
            val completed = book.parserData?.state == "FINISHED" && book.chapters.all { it.id in readChapters }
            for (track in tracks[book.id].orEmpty()) {
                val account = trackerAccounts[track.service] ?: continue
                if (count <= track.chapter) continue
                val previous = pending.find { it.bookId == book.id && it.service == track.service }
                if (previous != null && previous.chapter == count && previous.complete == completed) continue
                if (previous != null) pending.remove(previous)
                pending += PendingMangaTrack(book.id, track.service, track.remoteId, account.user, count, day.toString(), completed)
            }
        }
    }
    return copy(pendingTracks = pending, trackFailures = pending.filter { it.failed }.mapTo(mutableSetOf()) { it.bookId })
}
