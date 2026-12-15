package com.cosmotune.music.data.recommendations

import com.cosmotune.music.data.model.ArtistRef
import com.cosmotune.music.data.model.Song
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class AiArtistsTest {
    private val list = """
        ! Title: AISList - Blocklist (Channel IDs)
        ! License: CC BY-NC 4.0
        !
        UC---VSS6clgbT9mXRPqzzZA
        UCaiMadeChannel000000000
        not a channel
    """.trimIndent()

    private fun song(vararg ids: String?) = Song("v", "T", "Same Name", null,
        artists = ids.map { ArtistRef("Same Name", it) })

    @AfterTest fun clear() = AiArtists.clear()

    @Test fun onlyChannelIdsAreRead() {
        assertEquals(setOf("UC---VSS6clgbT9mXRPqzzZA", "UCaiMadeChannel000000000"), AiArtists.parse(list))
    }

    @Test fun anArtistIsLeftOutByItsChannelNotItsName() = runBlocking<Unit> {
        AiArtists.enable(true, createTempDirectory().toFile()) { list }
        assertFalse(MusicBlocks.allows(song("UCaiMadeChannel000000000")))
        // The same name on another channel is a different artist.
        assertTrue(MusicBlocks.allows(song("UCrealArtistChannel00000")))
        assertTrue(MusicBlocks.allows(song(null)))
    }

    @Test fun nothingIsLeftOutOrFetchedWhileTheSwitchIsOff() = runBlocking<Unit> {
        var fetched = 0
        AiArtists.enable(false, createTempDirectory().toFile()) { fetched++; list }
        assertEquals(0, fetched)
        assertTrue(MusicBlocks.allows(song("UCaiMadeChannel000000000")))
    }

    @Test fun aFreshCopyOnDiskIsUsedInsteadOfFetchingAgain() = runBlocking<Unit> {
        val folder = createTempDirectory().toFile()
        var fetched = 0
        AiArtists.enable(true, folder) { fetched++; list }
        AiArtists.clear()
        AiArtists.enable(true, folder) { fetched++; error("offline") }
        assertEquals(1, fetched)
        assertFalse(MusicBlocks.allows(song("UCaiMadeChannel000000000")))
    }

    @Test fun aFailedFetchLeavesEverythingPlayable() = runBlocking<Unit> {
        AiArtists.enable(true, File(createTempDirectory().toFile(), "missing")) { error("offline") }
        assertTrue(MusicBlocks.allows(song("UCaiMadeChannel000000000")))
    }

    @Test fun turningTheSwitchOffWhileTheListIsComingLeavesNothingOut() = runBlocking<Unit> {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val on = launch { AiArtists.enable(true, createTempDirectory().toFile()) { gate.await(); list } }
        kotlinx.coroutines.yield()
        AiArtists.enable(false, createTempDirectory().toFile()) { list }
        gate.complete(Unit)
        on.join()
        assertTrue(MusicBlocks.allows(song("UCaiMadeChannel000000000")))
    }

    @Test fun screensHearWhenTheListArrives() = runBlocking<Unit> {
        val before = AiArtists.loaded.value
        AiArtists.enable(true, createTempDirectory().toFile()) { list }
        assertTrue(AiArtists.loaded.value != before)
    }
}
