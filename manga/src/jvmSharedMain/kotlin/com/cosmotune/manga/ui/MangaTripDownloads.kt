package com.cosmotune.manga.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.cosmotune.ui.search.TripDownload

/** A saved shelf is the source for offline chapters. Respect the reader's privacy gate. */
@Composable
fun mangaTripDownloads(): List<TripDownload> {
    val repository = rememberMangaRepository().getOrNull() ?: return emptyList()
    val library by repository.store.state.collectAsState()
    if (library.lockManga || library.secureScreen || library.lockPin != null) return emptyList()
    return library.books.asSequence().flatMap { book ->
        book.chapters.asSequence().filter { chapter ->
            chapter.archiveFile == null && chapter.id !in library.downloads && chapter.id !in library.readChapters
        }.take(3).map { chapter ->
            TripDownload("manga:${chapter.id}", "${book.title} · ${chapter.title}", "Manga", null, null) {
                repository.downloads.enqueue(book, listOf(chapter))
                true
            }
        }
    }.take(100).toList()
}
