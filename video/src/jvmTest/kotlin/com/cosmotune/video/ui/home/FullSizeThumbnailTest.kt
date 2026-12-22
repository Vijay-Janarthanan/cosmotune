package com.cosmotune.video.ui.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FullSizeThumbnailTest {
    private val id = "8-p0x-FYDTk"

    @Test fun onlyUpgradeTheSameVideosStandardStill() {
        val large = "https://i.ytimg.com/vi/$id/maxresdefault.jpg"
        assertEquals(large, fullSizeThumbnail(id, "https://i.ytimg.com/vi/$id/hqdefault.jpg?width=240"))
        assertEquals(large, fullSizeThumbnail(id, "https://i1.ytimg.com/vi_webp/$id/mqdefault.webp"))
        assertNull(fullSizeThumbnail(id, large))
        assertNull(fullSizeThumbnail(id, "https://i.ytimg.com/vi/$id/2.jpg"))
        assertNull(fullSizeThumbnail(id, "https://i.ytimg.com/vi/aYm91X8ZTGw/hqdefault.jpg"))
        assertNull(fullSizeThumbnail(id, "https://i.ytimg.com.example.org/vi/$id/hqdefault.jpg"))
        assertNull(fullSizeThumbnail(id, null))
    }
}
