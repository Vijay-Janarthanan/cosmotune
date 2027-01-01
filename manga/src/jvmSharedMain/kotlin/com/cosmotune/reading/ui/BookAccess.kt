package com.cosmotune.reading.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.cosmotune.manga.ui.*
import com.cosmotune.reading.data.*
import com.cosmotune.ui.orbit.orbitLook
import java.text.Normalizer

private fun normalized(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
    .lowercase().filter(Char::isLetterOrDigit)

private fun ReadingPublication.matchesLibraryCopy(name: String, writers: List<String>): Boolean {
    val key = normalized(title)
    val candidate = name.removeSuffix(" (Unabridged)")
    if (key.isEmpty() || (key != normalized(candidate) && key != normalized(candidate.substringBefore(':')))) return false
    val names = writers.map(::normalized).filter(String::isNotBlank)
    return authors.any { normalized(it) in names }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BookAccess(scope: ReadScope, book: ReadingPublication, library: ReadingState) {
    val local = remember(book, library.books) {
        val copies = book.links.mapNotNull { library.ownedEdition(book, it) }.distinctBy { it.id }
        if (copies.isNotEmpty()) copies.singleOrNull()
        else library.books.singleOrNull {
            (book.sourceId == "openlibrary" || it.acquisition == null) && book.matchesLibraryCopy(it.title, it.authors)
        }
    }
    val recording = remember(book, library.audiobooks) {
        library.audiobooks.singleOrNull { it.tracks.isNotEmpty() && book.matchesLibraryCopy(it.title, listOf(it.author)) }
    }
    if (local == null && recording == null) return
    Column(Modifier.fillMaxWidth().padding(horizontal = ReadMargin, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("In your library", style = ReadType.rowTitle(), color = orbitLook().ink)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (local != null) ReadButton("Read your copy", { scope.open(local) }, Modifier.testTag("books:open-owned"))
            if (recording != null) ReadButton("Your audiobook", { scope.navigation.openRecording(recording.id) },
                Modifier.testTag("books:open-owned-audio"))
        }
    }
}
