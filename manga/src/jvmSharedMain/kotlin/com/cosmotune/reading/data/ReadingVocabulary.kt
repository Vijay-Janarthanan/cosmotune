package com.cosmotune.reading.data

import java.text.Normalizer
import kotlinx.serialization.Serializable

@Serializable data class ReadingPassage(val bookId: String, val locator: ReadingLocator)
@Serializable data class ReadingWord(val word: String, val language: String, val meaning: String, val passages: List<ReadingPassage>)

/** Local only. Neither the sync document nor the notes export contains this deck. */
internal fun ReadingState.withWord(raw: String, language: String, place: ReadingPassage, meaning: String): ReadingState {
    val word = Normalizer.normalize(raw.trim(), Normalizer.Form.NFC)
    val lang = language.trim().lowercase().replace('_', '-').ifEmpty { "und" }
    require(word.length in 1..200 && lang.length <= 64 && books.any { it.id == place.bookId }) { "Choose a word from a book in your library." }
    val previous = vocabulary.firstOrNull { it.language == lang && it.word.equals(word, true) }
    val locations = (listOf(place) + previous?.passages.orEmpty()).distinctBy {
        Triple(it.bookId, it.locator.resourceHref, it.locator.textOffset ?: it.locator.progression)
    }
    val item = ReadingWord(previous?.word ?: word, lang, meaning.trim().take(1200).ifBlank { previous?.meaning.orEmpty() }, locations)
    return copy(vocabulary = listOf(item) + vocabulary.filterNot { it == previous })
}
