package com.cosmotune.manga.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.cosmotune.ui.search.TripDownload
import com.cosmotune.manga.data.collectionBooks
import com.cosmotune.manga.data.listedChapters
import com.cosmotune.manga.data.translation

/** A saved shelf is the source for offline chapters. Respect the reader's privacy gate. */
@Composable
fun mangaTripDownloads(): List<TripDownload> {
    val repository = rememberMangaRepository().getOrNull() ?: return emptyList()
    val library by repository.store.state.collectAsState()
    if (library.lockManga || library.secureScreen || library.lockPin != null) return emptyList()
    return library.collectionBooks("").asSequence().flatMap { book ->
        val current = mangaContinue(book, library).chapter ?: return@flatMap emptySequence()
        book.listedChapters().asSequence().dropWhile { it.id != current.id }.filter { chapter ->
            chapter.translation == current.translation && chapter.sourceId != "local" &&
                chapter.archiveFile == null && chapter.id !in library.downloads && chapter.id !in library.readChapters
        }.take(3).map { chapter ->
            TripDownload("manga:${chapter.id}", "${book.title}, ${chapter.title}", "Manga", null, null) {
                repository.downloads.enqueue(book, listOf(chapter))
                true
            }
        }
    }.take(100).toList()
}
