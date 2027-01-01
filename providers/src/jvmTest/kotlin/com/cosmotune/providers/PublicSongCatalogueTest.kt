package com.cosmotune.providers

import com.cosmotune.music.data.sources.TrackMatcher
import java.io.File
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertNotNull

/** Public Apple catalogue search metadata only. Replays the same snapshot for each matcher. */
class PublicSongCatalogueTest {
    @Test fun ambiguousTitlesChooseTheRightRecording() {
        val path = System.getenv("COSMOTUNE_TEST_CATALOGUE") ?: return
        val songs = Json.parseToJsonElement(File(path).readText()).jsonArray.map { row ->
            val raw = row.jsonObject
            requireNotNull(ProviderCatalogue.track("apple-music", buildJsonObject {
                put("id", raw.getValue("trackId"))
                put("name", raw.getValue("trackName"))
                put("artist", raw.getValue("artistName"))
                put("album", raw.getValue("collectionName"))
                put("duration_ms", raw.getValue("trackTimeMillis"))
            })).song()
        }
        for ((title, artist, album) in listOf(
            Triple("Ilaya Nila", "S.P. Balasubrahmanyam", "Payanangal Mudivathillai"),
            Triple("Mazhai Nindra", "Vidyasagar", "Raman Thediya Seethai"),
            Triple("Dekho Na", "Sonu Nigam", "Fanaa"),
            Triple("Dekho Na", "Udit Narayan", "Swades"),
            Triple("Ayyo Ayyo", "Udit Narayan", "M. Kumaran S/O Mahalakshmi"),
        )) {
            val winner = assertNotNull(TrackMatcher.best(songs, TrackMatcher.Target(title, artist, album = album)), title)
            assertTrue(winner.albumName.orEmpty().contains(album, true), "$title chose ${winner.albumName} over $album")
            println("$title → ${winner.albumName}")
        }
    }
}
