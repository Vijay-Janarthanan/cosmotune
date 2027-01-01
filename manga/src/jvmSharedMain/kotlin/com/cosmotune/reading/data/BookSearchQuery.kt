package com.cosmotune.reading.data

import java.text.Normalizer

/** A catalogue hit must match the title or one contributor, even if the index merged the credits. */
internal class BookSearchQuery(query: String) {
    private val browse = query.isBlank()
    private val terms = words(query)

    fun matches(title: String, authors: List<String>): Boolean {
        if (browse) return true
        if (terms.isEmpty()) return false
        if (words(title).containsAll(terms)) return true
        return authors.any { credit -> contributors.split(credit).any(::matchesCredit) }
    }

    private fun matchesCredit(credit: String): Boolean {
        // Archive sometimes returns "Surname, First, Surname, First" as a single creator.
        // Preserve inverted names and ignore catalogue dates without joining adjacent people.
        val parts = credit.split(',').map(::words).filter { part -> part.any { it.any(Char::isLetter) } }
        if (parts.any { it.containsAll(terms) }) return true
        return parts.chunked(2).any { pair ->
            pair.size == 2 && (pair[0].size == 1 || pair[1].size == 1) &&
                (pair[0] + pair[1]).containsAll(terms)
        }
    }

    private companion object {
        val contributors = Regex("""[;|&/\n]|\s+and\s+""", RegexOption.IGNORE_CASE)
        val word = Regex("""[\p{L}\p{M}\p{N}]+""")
        fun words(text: String) = word.findAll(Normalizer.normalize(text, Normalizer.Form.NFC).lowercase())
            .map { it.value }.toSet()
    }
}
