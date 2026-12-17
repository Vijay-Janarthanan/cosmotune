package com.cosmotune.providers

import kotlinx.serialization.json.*
import org.junit.Test
import kotlin.test.*

class ProviderCatalogueTest {
    @Test fun bestArtworkRemainsBehindTheArtworkPermissionAndEmptyTracksUseTopTracks() {
        val page = Json.parseToJsonElement("""{"id":"p","name":"Playlist","tracks":[],"top_tracks":[
            {"id":"s","title":"Test","images":[{"url":"https://example.org/s","width":64},
              {"url":"file:///secret","width":2000},{"url":"https://example.org/l","width":1280}]}
        ]}""").jsonObject
        val track = assertNotNull(ProviderCatalogue.collection("fixture", "playlist", page)).tracks.single()
        assertEquals("https://example.org/l", track.artwork)
        assertNull(track.song().thumbnailUrl)
    }

    @Test fun exactPageRequestsRejectNamesakesAndTranslatedLabelsRetainTheirOriginalIds() {
        val wrong = Json.parseToJsonElement("""{"id":"other-singer","name":"Same Name"}""").jsonObject
        assertNull(ProviderCatalogue.collection("fixture", "artist", wrong, "chosen-singer"))
        val translated = Json.parseToJsonElement("""{"id":"chosen-album","name":"翻訳された題名","tracks":[{"id":"recording","title":"Song","artists":[{"id":"chosen-singer","name":"Same Name"}]}]}""").jsonObject
        val page = assertNotNull(ProviderCatalogue.collection("fixture", "album", translated, "chosen-album"))
        val song = page.tracks.single().song()
        assertEquals("chosen-album", ProviderBrowseKey.parse(assertNotNull(song.albumId))?.id)
        assertEquals("chosen-singer", ProviderBrowseKey.parse(assertNotNull(song.artistId))?.id)
        assertEquals("src:sflx-fixture::recording", song.videoId)
    }
    @Test fun structuredArtistIdentityWinsOverAConflictingFlatCreditAndArtworkCannotEscapeToTheImageLoader() {
        val raw = Json.parseToJsonElement("""{"id":"song","name":"A recording","artist":"Wrong artist","artists":[{"id":"artist","name":"Tyler, the Creator"}],"cover_url":"file:///private/secret.png"}""").jsonObject
        val track = requireNotNull(ProviderCatalogue.track("fixture", raw))
        assertEquals("Tyler, the Creator", track.artist)
        assertEquals("artist", ProviderBrowseKey.parse(requireNotNull(track.artists.single().browseId))?.id)
        assertNull(track.song().thumbnailUrl)
    }

    @Test fun duplicateArtistAlbumsCannotCreateDuplicateKeysInTheCatalogueList() {
        val raw = Json.parseToJsonElement("""{"id":"artist","name":"Singer","albums":[{"id":"album","name":"One edition"},{"id":"album","name":"One edition"}]}""").jsonObject
        assertEquals(1, ProviderCatalogue.collection("fixture", "artist", raw)?.collections?.size)
    }

    @Test fun malformedAndOversizedIdentitiesDoNotBecomeNativeBrowseLinks() {
        assertNull(ProviderBrowseKey.parse("provider:fixture:unknown:YQ"))
        assertNull(ProviderBrowseKey.parse("provider:fixture:album:" + "A".repeat(50_000)))
        assertFailsWith<IllegalArgumentException> { ProviderBrowseKey("../outside", "album", "one") }
        assertFailsWith<IllegalArgumentException> { ProviderBrowseKey("fixture", "album", "") }
        assertNull(ProviderCatalogue.track("fixture", buildJsonObject { put("id", "a".repeat(10_000)); put("name", "Oversized identity") }))
    }
}
