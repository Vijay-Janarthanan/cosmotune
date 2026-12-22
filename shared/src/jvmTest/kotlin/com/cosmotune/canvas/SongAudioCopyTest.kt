package com.cosmotune.canvas

import com.cosmotune.music.data.canvas.SongAudioCopy
import com.cosmotune.music.data.model.Song
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

/** A song from a catalogue has no audio on YouTube under its own id: its video is lined up against the same recording there. */
class SongAudioCopyTest {
    private var searches = 0

    private fun copies(vararg rows: Song, fail: () -> Boolean = { false }) = SongAudioCopy { _ ->
        searches++
        if (fail()) throw IOException("offline")
        rows.toList()
    }

    private fun row(id: String, title: String, artist: String, length: String) = Song(id, title, artist, null, durationText = length)

    private suspend fun SongAudioCopy.find(id: String) = idFor(id, "Paper Lanterns", "Mira Vale", album = null, durationSec = 201L)

    @Test fun aYouTubeSongIsItsOwnCopyAndNothingIsSearched() = runTest {
        assertEquals("abcdefghijk", copies().find("abcdefghijk"))
        assertEquals(0, searches)
    }

    @Test fun aCatalogueSongIsFoundOnYouTubeOnceAndRemembered() = runTest {
        val copies = copies(row("wrongsong01", "Paper Boats", "Mira Vale", "3:21"), row("rightsong01", "Paper Lanterns", "Mira Vale", "3:21"))
        assertEquals("rightsong01", copies.find("src:sflx-tidal::42"))
        val asked = searches
        assertEquals("rightsong01", copies.find("src:sflx-tidal::42"))
        assertEquals(asked, searches)
        assertEquals("rightsong01", copies.known("src:sflx-tidal::42"))
    }

    @Test fun anotherSongOrAnotherLengthIsNeverTaken() = runTest {
        assertNull(copies(row("wrongsong01", "Paper Lantern Night", "Mira Vale", "3:21"), row("wrongsong02", "Paper Lanterns", "Mira Vale", "5:48"),
            row("wrongsong03", "Paper Lanterns", "Someone Else", "3:29")).find("jiosaavn:42"))
    }

    @Test fun aFailedSearchIsAskedAgainNextTime() = runTest {
        var offline = true
        val copies = copies(row("rightsong01", "Paper Lanterns", "Mira Vale", "3:21")) { offline }
        assertNull(copies.find("src:sflx-tidal::42"))
        offline = false
        assertEquals("rightsong01", copies.find("src:sflx-tidal::42"))
    }

    @Test fun rowsThatOnlyTheirOwnSourceMayServeAreLeftAlone() = runTest {
        assertEquals("addon:x:1", copies().find("addon:x:1"))
        assertEquals("content://media/1", copies().find("content://media/1"))
        assertEquals(0, searches)
    }
}
