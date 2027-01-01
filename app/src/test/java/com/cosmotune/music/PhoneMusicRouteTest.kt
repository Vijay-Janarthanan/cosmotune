package com.cosmotune.music

import com.cosmotune.music.playback.LinkRequest
import com.cosmotune.music.playback.MusicLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneMusicRouteTest {
    @Test fun settingsAndItsChildrenCoverAnArtistOrLibraryGrid() {
        assertEquals(PhoneMusicRoute.SETTINGS, phoneMusicRoute(settings = true, history = true))
        assertEquals(PhoneMusicRoute.SETTINGS, phoneMusicRoute(settings = true, grid = true))
        assertEquals(PhoneMusicRoute.SETTINGS, phoneMusicRoute(settings = true, detail = true, shelf = true))
        assertEquals(PhoneMusicRoute.SPOTIFY, phoneMusicRoute(
            spotify = true, settings = true, account = true, detail = true, overlay = "account_scrobbling",
        ))
        assertEquals(PhoneMusicRoute.ACCOUNT, phoneMusicRoute(
            settings = true, account = true, detail = true, overlay = "account_scrobbling",
        ))
    }

    @Test fun settingsOverlayAndSeparateReplayHaveDifferentBackOrder() {
        assertEquals(PhoneMusicRoute.SETTINGS, phoneMusicRoute(settings = true, replay = true))
        assertEquals(PhoneMusicRoute.REPLAY, phoneMusicRoute(settings = true, replay = true, overlay = "replay"))
        assertEquals(PhoneMusicRoute.SOURCES, phoneMusicRoute(settings = true, overlay = "sources"))
    }

    @Test fun aGridYieldsToTheOpenedArtistThenToItsShelf() {
        assertEquals(PhoneMusicRoute.SHELF, phoneMusicRoute(grid = true, detail = true, shelf = true))
        assertEquals(PhoneMusicRoute.DETAIL, phoneMusicRoute(grid = true, detail = true))
        assertEquals(PhoneMusicRoute.GRID, phoneMusicRoute(grid = true))
        assertEquals(PhoneMusicRoute.TAB, phoneMusicRoute(shelf = true))
    }

    @Test fun finishingAnOlderArtistLinkCannotEraseANewSearch() {
        val artist = LinkRequest.Page("artist")
        val search = LinkRequest.Search("new query", play = false)
        try {
            MusicLink.offer(artist)
            MusicLink.offer(search)
            MusicLink.handled(artist)
            assertEquals(search, MusicLink.pending.value)
        } finally {
            MusicLink.handled(search)
        }
        assertNull(MusicLink.pending.value)
    }
}
