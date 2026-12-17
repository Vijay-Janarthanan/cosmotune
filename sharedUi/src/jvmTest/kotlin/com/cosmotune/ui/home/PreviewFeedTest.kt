package com.cosmotune.ui.home

import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.ShelfItem
import com.cosmotune.music.data.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals

class PreviewFeedTest {
    @Test fun keepsRankingSkipsUnsupportedMediaAndDeduplicates() {
        val first = Song("Abcdef12345", "First", "Artist", null)
        val shelf = HomeShelf("Personal", listOf(
            ShelfItem(first.title, first.artist, null, first.videoId, null, first),
            ShelfItem("Local", "Artist", null, "local:12345", null),
            ShelfItem("Album", "Artist", null, null, "album1234"),
        ))
        val extras = List(40) { first.copy(videoId = "abcde" + it.toString().padStart(6, '0')) }
        assertEquals(listOf(first) + extras.take(29), previewSongs(listOf(shelf), listOf(first) + extras))
        assertEquals(30_000L, PREVIEW_DURATION_MS)
    }
}
