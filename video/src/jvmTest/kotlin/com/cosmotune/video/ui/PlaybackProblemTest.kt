package com.cosmotune.video.ui

import com.cosmotune.video.model.PlaylistRef
import com.cosmotune.video.model.StreamSet
import com.cosmotune.video.player.PlaybackUiState
import com.cosmotune.video.player.PlayerStatus
import com.cosmotune.video.player.VideoUiError
import com.cosmotune.video.source.FakeVideoSource
import com.cosmotune.video.ui.player.publicWatchLink
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlaybackProblemTest {
    private val item = FakeVideoSource.videos.first().copy(id = "A-b_Cd09XyZ")
    private val failed = PlaybackUiState.Idle.copy(
        item = item, status = PlayerStatus.ERROR, error = VideoUiError.BOT, failedPositionMs = 42_999,
    )
    private val watch = "https://www.youtube.com/watch?v=A-b_Cd09XyZ"

    @Test fun aPublicWatchLinkUsesTheFailedLoadEvenBeforeMetadataArrives() {
        assertEquals("$watch&t=42s", publicWatchLink(failed))
        assertEquals("$watch&t=42s", publicWatchLink(failed.copy(item = null, failedVideoId = item.id)))
        for (error in listOf(VideoUiError.PARSING, VideoUiError.STOPPED)) {
            assertEquals("$watch&t=42s", publicWatchLink(failed.copy(error = error)))
        }
        for (position in listOf(null, -1L, 0L, 999L)) {
            assertEquals(watch, publicWatchLink(failed.copy(failedPositionMs = position)))
        }
        assertEquals(watch, publicWatchLink(failed.copy(live = true)))
        assertEquals(watch, publicWatchLink(failed.copy(item = item.copy(isLive = true))))
        assertEquals(watch, publicWatchLink(failed.copy(short = true)))
    }

    @Test fun thePublicWatchLinkIsAvailableAfterAnEmbedRestrictionButNeverForPrivateOrPaidVideos() {
        for (code in listOf(101, 150, null)) {
            val blocked = failed.copy(embeddedFailed = true, embeddedErrorCode = code)
            assertEquals("$watch&t=42s", publicWatchLink(blocked))
            assertNull(publicWatchLink(blocked.copy(item = item.copy(isPaid = true))))
            assertNull(publicWatchLink(blocked.copy(error = VideoUiError.PRIVATE)))
        }
        assertNull(publicWatchLink(failed.copy(embeddedFailed = true, embeddedErrorCode = 100)))
    }

    @Test fun neverOpensProviderUrlsOtherItemsOrPrivateMedia() {
        for (id in listOf(null, "", "local:/clip", "1234567890&", "abcdefghijk&t=5", "https://example.org/watch?v=abcdefghijk")) {
            assertNull(publicWatchLink(failed.copy(item = null, failedVideoId = id)))
        }
        assertNull(publicWatchLink(failed.copy(failedVideoId = "abcdefghijk")))
        assertNull(publicWatchLink(failed.copy(item = item.copy(isPaid = true))))
        assertNull(publicWatchLink(failed.copy(item = item.copy(isUpcoming = true))))
        assertNull(publicWatchLink(failed.copy(item = item.copy(playlist = PlaylistRef("mix", "Mix")))))
        for (error in listOf(null, VideoUiError.PRIVATE, VideoUiError.PAID, VideoUiError.GEO, VideoUiError.NETWORK)) {
            assertNull(publicWatchLink(failed.copy(error = error)))
        }
    }

    @Test fun aBrokenDownloadNeverOpensAWatchLink() = runBlocking {
        val video = FakeVideoSource.videos.first()
        val details = FakeVideoSource().details(video.id).copy(
            streams = StreamSet(emptyList(), emptyList(), emptyList(), null, null, null, emptyMap(), null),
        )
        assertNull(publicWatchLink(failed.copy(item = video, details = details, error = VideoUiError.STOPPED)))
    }
}
