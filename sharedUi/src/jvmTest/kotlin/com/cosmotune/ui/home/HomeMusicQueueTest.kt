package com.cosmotune.ui.home

import com.cosmotune.music.data.model.QueueTier
import com.cosmotune.music.data.model.Song
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class HomeMusicQueueTest {
    private val playing = Song("current", "Current", "Artist", null)
    private val manual = Song("same", "Chosen", "One", null, queueTier = QueueTier.USER_QUEUE)
    private val suggested = manual.copy(queueTier = QueueTier.AUTOPLAY)

    @Test fun duplicateSongsKeepTheirOriginsAndTheirAbsoluteQueuePositions() {
        var selected = -1
        val album = playing.copy(videoId = "album", playbackSource = "My album")
        val queue = assertNotNull(HomeMusicQueue.from(listOf(suggested, playing, manual, suggested, album), 1, false) { selected = it })
        assertEquals(listOf(manual, suggested, album), queue.upcoming)
        assertEquals(listOf("Added by you", "Suggested", "My album"), queue.upcoming.map(queue::origin))
        queue.jump(1)
        assertEquals(3, selected)
        val room = assertNotNull(HomeMusicQueue.from(listOf(playing, manual), 0, true) {})
        assertEquals("Added in room", room.origin(manual))
    }

    @Test fun noPreviewWithoutUpcomingMusic() {
        assertNull(HomeMusicQueue.from(emptyList(), 0, false) {})
        assertNull(HomeMusicQueue.from(listOf(playing), 0, false) {})
        assertNull(HomeMusicQueue.from(listOf(playing, manual), -1, false) {})
        for (id in listOf("podio:radio:one", "read:audio:book")) {
            val other = playing.copy(videoId = id)
            assertNull(HomeMusicQueue.from(listOf(other, manual), 0, false) {})
            assertNull(HomeMusicQueue.from(listOf(playing, other), 0, false) {})
        }
    }
}
