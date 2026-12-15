package com.cosmotune.music.data.model

import kotlin.test.Test
import kotlin.test.assertEquals

class CreditedArtistsTest {
    private fun song(vararg refs: ArtistRef, artistId: String? = null) = Song("v", "T", "Credits", null, artists = refs.toList(), artistId = artistId)

    @Test fun eachArtistThatCanBeOpenedOnce() {
        val song = song(ArtistRef("One", "UC1"), ArtistRef("Two", "UC2"), ArtistRef("Again", "UC1"), ArtistRef("No page"))
        assertEquals(listOf("One" to "UC1", "Two" to "UC2"), CreditedArtists.openable(song).map { it.name to it.browseId })
    }

    @Test fun aSongWithOneArtistKeepsItsSingleEntry() {
        assertEquals(1, CreditedArtists.openable(song(ArtistRef("One", "UC1"))).size)
        assertEquals(emptyList(), CreditedArtists.openable(song(ArtistRef("No page"))))
    }
}
