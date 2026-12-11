package com.cosmotune.music.playback

import androidx.media3.common.Player
import androidx.media3.session.MediaConstants
import com.cosmotune.music.playback.NotificationButtons.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

/** The notification always has two buttons of its own: Like (or Shuffle, Next chapter, the sleep timer) and Close. */
class NotificationButtonsTest {
    @Test
    fun likeAndCloseWhenTheSongCanBeLiked() {
        assertEquals(listOf(Kind.LIKE, Kind.CLOSE), NotificationButtons.pick(canLike = true))
    }

    @Test
    fun shuffleStandsInForLikeWhenItCannotBeUsed() {
        assertEquals(listOf(Kind.SHUFFLE, Kind.CLOSE), NotificationButtons.pick(canLike = false))
    }

    @Test
    fun chaptersAndTheSleepButtonTakeTheFirstPlace() {
        assertEquals(listOf(Kind.NEXT_CHAPTER, Kind.CLOSE), NotificationButtons.pick(canLike = true, chapters = true))
        assertEquals(listOf(Kind.SLEEP, Kind.CLOSE), NotificationButtons.pick(canLike = true, sleepButton = true))
        assertEquals(listOf(Kind.NEXT_CHAPTER, Kind.CLOSE), NotificationButtons.pick(canLike = false, chapters = true, sleepButton = true))
    }

    @Test
    fun closeIsAlwaysTheSecondButton() {
        for (like in listOf(true, false)) for (chapters in listOf(true, false)) for (sleep in listOf(true, false)) {
            val picked = NotificationButtons.pick(like, chapters, sleep)
            assertEquals(2, picked.size)
            assertEquals(Kind.CLOSE, picked.last())
        }
    }

    @Test
    fun repeatGoesOffAllOneOffAsInTheApp() {
        val seen = generateSequence(Player.REPEAT_MODE_OFF) { NotificationButtons.nextRepeat(it) }.take(4).toList()
        assertEquals(listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL, Player.REPEAT_MODE_ONE, Player.REPEAT_MODE_OFF), seen)
    }

    @Test
    fun backAndNextKeepTheirSlotsSoLikeNeverStandsWhereNextWas() {
        // Without both, Media3 moves Like into Next's slot on the last song (upstream 1.10's fix).
        assertEquals(
            setOf(MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_PREV, MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_NEXT),
            NotificationButtons.reservedSlots.toSet(),
        )
    }
}
