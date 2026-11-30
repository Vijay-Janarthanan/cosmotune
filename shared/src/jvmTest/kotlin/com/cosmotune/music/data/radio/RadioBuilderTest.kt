package com.cosmotune.music.data.radio

import com.cosmotune.music.data.model.Song
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class RadioBuilderTest {
    private val dir = Files.createTempDirectory("saved-radios").toFile()

    @AfterTest fun tearDown() { SavedRadios.reset(); dir.deleteRecursively() }

    private fun song(id: String, artist: String, title: String = "Song $id") = Song(id, title, artist, null, durationText = "3:00")
    private fun pool(artist: String, count: Int, prefix: String = artist.take(1).lowercase()) = (1..count).map { song("$prefix$it", artist) }
    private val allowAll: (Song) -> Boolean = { true }

    @Test fun picksTakeTurnsWhenVarietyIsZero() {
        val a = (1..4).map { song("a$it", "Artist A$it") }
        val b = (1..4).map { song("b$it", "Artist B$it") }
        val mixed = RadioBuilder.mix(listOf(a, b), 0f, limit = 8, allow = allowAll)
        assertEquals(listOf("a1", "b1", "a2", "b2", "a3", "b3", "a4", "b4"), mixed.map { it.videoId })
    }

    @Test fun oneArtistCannotFillTheQueueUnlessPicked() {
        val crowd = pool("Crowd", 20)
        val others = (1..20).map { song("o$it", "Other $it") }
        val unpicked = RadioBuilder.mix(listOf(crowd, others), 0.5f, limit = 20, allow = allowAll)
        assertTrue(unpicked.count { it.artist == "Crowd" } <= 3, "an artist nobody picked is capped")
        val picked = RadioBuilder.mix(listOf(crowd, others), 0.5f, picked = setOf("crowd"), limit = 20, allow = allowAll)
        assertTrue(picked.count { it.artist == "Crowd" } > 3, "a picked artist gets more room")
    }

    @Test fun theSameRecordingTwiceIsOnceAndBlockedSongsAreLeftOut() {
        val one = song("x1", "Singer", "Moon Road")
        val copy = song("x2", "Singer", "Moon Road")
        val other = song("y1", "Other")
        val blocked = song("z1", "Nope")
        val mixed = RadioBuilder.mix(listOf(listOf(one, other), listOf(copy, blocked)), 0f, allow = { it.videoId != "z1" })
        assertEquals(setOf("x1", "y1"), mixed.map { it.videoId }.toSet())
    }

    @Test fun moreVarietyLetsTheLocalRankerMoveSongsUp() {
        val a = (1..6).map { song("a$it", "Artist A$it") }
        val b = (1..6).map { song("b$it", "Artist B$it") }
        val liked = "a6"
        val score: (Song) -> Float = { if (it.videoId == liked) 1f else 0f }
        val close = RadioBuilder.mix(listOf(a, b), 0f, score = score, limit = 12, allow = allowAll).indexOfFirst { it.videoId == liked }
        val roaming = RadioBuilder.mix(listOf(a, b), 1f, score = score, limit = 12, allow = allowAll).indexOfFirst { it.videoId == liked }
        assertTrue(roaming < close, "the song the ranker likes comes sooner when roaming ($roaming vs $close)")
    }

    @Test fun theQueueIsNeverLongerThanAskedNorHoldsAVideo() {
        val many = (1..100).map { song("m$it", "Artist $it") } + song("v1", "Video").copy(isVideo = true)
        val mixed = RadioBuilder.mix(listOf(many), 0.3f, limit = 30, allow = allowAll)
        assertEquals(30, mixed.size)
        assertTrue(mixed.none { it.isVideo })
    }

    @Test fun pickedSongsOpenTheRadioAndAFailingPickIsLeftOut() = runBlocking {
        val seed = song("s1", "Seed Artist", "Moon Road")
        val picks = listOf(
            RadioPick(RadioPick.Kind.SONG, "Moon Road", "Seed Artist", "s1", song = seed),
            RadioPick(RadioPick.Kind.GENRE, "Lo-fi"),
            RadioPick(RadioPick.Kind.ARTIST, "Gone Artist", id = "UC1"),
        )
        val queue = RadioBuilder.build(picks, 0.4f, fetch = { pick ->
            when (pick.kind) {
                RadioPick.Kind.SONG -> listOf(seed) + (1..10).map { song("r$it", "Radio Artist $it") }
                RadioPick.Kind.GENRE -> (1..10).map { song("g$it", "Genre Artist $it") }
                RadioPick.Kind.ARTIST -> throw IllegalStateException("offline")
            }
        }, rank = { _, _ -> emptyMap() })
        assertEquals("s1", queue.first().videoId)
        assertTrue(queue.any { it.videoId.startsWith("g") } && queue.any { it.videoId.startsWith("r") })
        assertEquals(queue.size, queue.map { it.videoId }.toSet().size)
    }

    @Test fun noPicksNoRadio() = runBlocking { assertTrue(RadioBuilder.build(emptyList(), 0.5f).isEmpty()) }

    @Test fun nameSaysWhatItIsMadeOf() {
        assertEquals("Radio", RadioBuilder.name(emptyList()))
        val picks = listOf("Moon Road", "Test Artist", "Lo-fi").map { RadioPick(RadioPick.Kind.GENRE, it) }
        assertEquals("Radio · Moon Road, Test Artist +1", RadioBuilder.name(picks))
    }

    @Test fun savedRadiosSurviveARestartAndTheSamePicksReplaceTheOldOne() {
        val file = dir.resolve("saved-radios.json")
        SavedRadios.reset(file)
        val picks = listOf(RadioPick(RadioPick.Kind.ARTIST, "Test Artist", id = "UC9"), RadioPick(RadioPick.Kind.GENRE, "Jazz"))
        val first = assertNotNull(SavedRadios.save(picks, 0.3f, nowMs = 1))
        val again = assertNotNull(SavedRadios.save(picks.reversed(), 0.8f, nowMs = 2))
        assertEquals(first.id, again.id)
        assertEquals(1, SavedRadios.radios.value.size)
        SavedRadios.reset(null)
        SavedRadios.configure(file)
        assertEquals(0.8f, SavedRadios.radios.value.single().variety)
        SavedRadios.remove(first.id)
        SavedRadios.configure(file)
        assertTrue(SavedRadios.radios.value.isEmpty())
        assertEquals(null, SavedRadios.save(emptyList(), 0.5f))
    }
}
