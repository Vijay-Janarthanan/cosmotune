package com.cosmotune.music.desktop

import com.cosmotune.design.AppMode
import com.cosmotune.music.data.model.BrowseType
import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.MoodGenre
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopNavigationTest {
    private val overlays = DesktopOverlays()
    private val navigation = DesktopNavigation(overlays)

    @Test
    fun onlyPodioOwnsTheEpisodeOrStationBarOnItsPage() {
        val episode = DesktopPlayerTarget.of("podio:episode:daily")
        val station = DesktopPlayerTarget.of("podio:radio:live")
        assertEquals(DesktopPlayerTarget.EPISODE, episode)
        assertEquals(DesktopPlayerTarget.STATION, station)
        for (target in listOf(episode, station)) {
            assertFalse(target.usesMusicBar(AppMode.PODIO, pageCovered = false))
            assertTrue(target.usesMusicBar(AppMode.PODIO, pageCovered = true))
            assertTrue(target.usesMusicBar(AppMode.MUSIC, pageCovered = false))
            assertTrue(target.usesMusicBar(AppMode.READ, pageCovered = false))
        }
        assertTrue(DesktopPlayerTarget.of("song").usesMusicBar(AppMode.PODIO, pageCovered = false))
    }

    @Test
    fun aNewSearchFromAnArtistOpenedFromSearchRevealsResultsImmediately() {
        navigation.showRoot(DesktopDestination.SEARCH)
        navigation.artist.value = DesktopArtistTarget("UCexample", "Eminem")
        val from = navigation.snapshot()
        assertFalse(navigation.atRoot)
        navigation.showRoot(DesktopDestination.SEARCH)
        assertNull(navigation.artist.value)
        assertTrue(navigation.atRoot)
        assertEquals(DesktopDestination.SEARCH, navigation.destination.value)
        assertFalse(navigation.searchFocus.value, "an edit must not move focus between fields")
        navigation.restore(from)
        assertEquals("Eminem", navigation.artist.value?.name)
        assertEquals(DesktopDestination.SEARCH, navigation.destination.value)
    }

    @Test
    fun reselectingExploreClosesTheRadioMakerAndBackCanRestoreIt() {
        navigation.showRoot(DesktopDestination.EXPLORE)
        navigation.makingRadio.value = true
        val from = navigation.snapshot()
        navigation.showRoot(DesktopDestination.EXPLORE)
        assertTrue(navigation.atRoot)
        navigation.restore(from)
        assertTrue(navigation.makingRadio.value)
        assertFalse(navigation.atRoot)
    }

    @Test
    fun aShortcutCanReachSearchOverOtherPagesAndAChangeOfTabClearsTheRequest() {
        navigation.collection.value = DesktopCollection("album", "Album", "", null, BrowseType.ALBUM, emptyList())
        navigation.mood.value = MoodGenre("Focus", "mood", null)
        navigation.showAll.value = HomeShelf("Albums", emptyList())
        overlays.settingsPage = DesktopSettingsPage.AUDIO_OUTPUT
        overlays.replay = true
        overlays.roomView = true
        overlays.nowPlaying = true
        navigation.showRoot(DesktopDestination.SEARCH, focusSearch = true)
        assertTrue(navigation.atRoot)
        assertTrue(navigation.searchFocus.value)
        navigation.showRoot(DesktopDestination.HISTORY)
        assertFalse(navigation.searchFocus.value)
        assertEquals(DesktopDestination.HISTORY, navigation.destination.value)
    }

    @Test
    fun aSidebarClickInAnotherModeDismissesCommonOverlaysWithoutLosingMusic() {
        val artist = DesktopArtistTarget("UCexample", "Artist")
        navigation.artist.value = artist
        overlays.settingsPage = DesktopSettingsPage.MAIN
        overlays.roomView = true
        navigation.revealPage()
        assertFalse(overlays.roomView)
        assertNull(overlays.settingsPage)
        assertEquals(artist, navigation.artist.value)
    }

    @Test
    fun aSlowSearchThatIgnoresCancellationCannotReplaceANewerAnswer() = runBlocking {
        val request = DesktopLatestRequest()
        val results = mutableListOf<String>()
        val gate = CompletableDeferred<String>()
        request.start(this, { withContext(NonCancellable) { gate.await() } }) { results.add(it) }
        yield()
        request.start(this, { "new" }) { results.add(it) }
        yield()
        try {
            assertEquals(listOf("new"), results)
        } finally {
            gate.complete("old")
        }
        yield()
        assertEquals(listOf("new"), results)
    }

    @Test
    fun aLateArtistLookupCannotOpenOverTheNextPage() = runBlocking {
        val gate = CompletableDeferred<DesktopArtistTarget>()
        navigation.pendingLink.start(this, { withContext(NonCancellable) { gate.await() } }) {
            navigation.artist.value = it
        }
        yield()
        navigation.showRoot(DesktopDestination.SEARCH)
        gate.complete(DesktopArtistTarget("UCexample", "Late"))
        yield()
        assertTrue(navigation.atRoot)
    }
}
