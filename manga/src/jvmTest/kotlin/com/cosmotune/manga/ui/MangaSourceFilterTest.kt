package com.cosmotune.manga.ui

import com.cosmotune.manga.data.MangaSourceDescriptor
import kotlin.test.Test
import kotlin.test.assertEquals

class MangaSourceFilterTest {
    @Test fun pinnedSourcesComeFirstAndMatchingNamesKeepTheirOwnLanguageAndIdentity() {
        val books = listOf(MangaSourceDescriptor("a", "Library", "en"), MangaSourceDescriptor("b", "Library", "ta"),
            MangaSourceDescriptor("c", "Library", "ta", "wikisource"))
        fun ids(filter: MangaSourceFilter, language: String = "") =
            filterSources(books, setOf("b"), setOf("c"), " library ", language, filter).map { it.id }
        assertEquals(listOf("c", "b", "a"), ids(MangaSourceFilter.ALL))
        assertEquals(listOf("b"), ids(MangaSourceFilter.MANGA, "TA"))
        assertEquals(listOf("c"), ids(MangaSourceFilter.NOVELS))
        assertEquals(listOf("b"), ids(MangaSourceFilter.ENABLED))
        assertEquals(emptyList(), ids(MangaSourceFilter.PINNED, "en"))
    }
}
