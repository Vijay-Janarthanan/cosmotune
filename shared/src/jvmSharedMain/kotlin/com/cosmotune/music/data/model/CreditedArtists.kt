package com.cosmotune.music.data.model

/** The artists credited on a song that have a page to open, each once, in credit order: a song menu offers each by name. */
object CreditedArtists {
    fun openable(song: Song): List<ArtistRef> =
        song.artists.filter { !it.browseId.isNullOrBlank() && it.name.isNotBlank() }.distinctBy { it.browseId }
}
