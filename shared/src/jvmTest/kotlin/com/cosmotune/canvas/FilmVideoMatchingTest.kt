package com.cosmotune.canvas

import com.opencanvas.core.matcher.VideoCandidate
import com.opencanvas.core.matcher.VideoMatcher
import com.opencanvas.core.stream.MusicVideoQuery
import com.opencanvas.core.stream.SyncStore
import com.opencanvas.core.stream.SyncOffset
import java.nio.file.Files
import kotlin.test.*

class FilmVideoMatchingTest {
    @Test fun aShortPublisherTitleNeedsSeparateFilmArtistAndVideoCredits() {
        val title = "Mazhai Nindra Pinbum"
        val album = "Raman Thediya Seethai"
        val artist = "Vidyasagar, Kalyani Pradeep"
        val video = VideoCandidate("film", "$album - Mazhai Nindra Video | Vidyasagar", "SonyMusicSouthVEVO", 274, isVerifiedChannel = true)
        fun matches(candidate: VideoCandidate, track: String = title) =
            VideoMatcher.hasPublisherEvidence(candidate, track, artist, album) &&
                VideoMatcher.rank(listOf(candidate), track, artist, 288, album = album).isNotEmpty()
        assertTrue(matches(video))
        assertFalse(VideoMatcher.namesSong(video, title))
        assertFalse(matches(video.copy(isVerifiedChannel = false)))
        assertFalse(matches(video.copy(title = "Mazhai Nindra Video | Vidyasagar")))
        assertFalse(matches(video.copy(title = "$album - Mazhai Nindra Video | Another Artist")))
        assertFalse(matches(video.copy(title = "$album - Mazhai Nindra Again Video | Vidyasagar")))
        assertFalse(matches(video.copy(title = "$album - Mazhai Nindra Video | Vidyasagar | Reprise")))
        assertFalse(matches(video.copy(title = "$album - Mazhai Nindra Video | Vidyasagar | Hindi")))
        assertFalse(matches(video.copy(durationSec = 185)))
        for (edition in listOf("Reprise", "Remix", "Female", "Tamil", "Acoustic")) {
            assertFalse(matches(video, "Mazhai Nindra $edition"))
        }
    }

    @Test fun aPublisherNamingTheFilmTakesPrecedenceOverUnrelatedSameTitleUploads() {
        val film = VideoCandidate("film", "Dekho Na Song | Fanaa | Aamir Khan", "YRF", 185, isVerifiedChannel = true)
        val other = VideoCandidate("other", "Dekho Na - Video Song | Udit Narayan | Swades", "Label Music", 226, isVerifiedChannel = true)
        val unrelated = VideoCandidate("unrelated", "Dekho Na Dekho Na Zulfon Se (Official Video)", "Example Records", 347, true)
        val sameSinger = VideoCandidate("shared", "Tumhi Dekho Naa Official Video | Sonu Nigam | KANK", "Sony Music", 300, true)
        val artist = "Sonu Nigam, Sunidhi Chauhan"
        fun ranked(rows: List<VideoCandidate>) = VideoMatcher.rank(rows, "Dekho Na", artist, 322, album = "Fanaa")
        assertEquals(listOf(film), ranked(listOf(unrelated, other, sameSinger, film)))
        assertEquals(listOf(unrelated), ranked(listOf(unrelated)))
        assertEquals(listOf(unrelated), ranked(listOf(unrelated, film.copy(title = "Dekho Na Lyrics | Fanaa"))))
    }

    @Test fun repriseAndSingerEditionsDoNotReplaceTheOriginalOrEachOther() {
        val video = VideoCandidate("film", "Song (Female Version) Official Video", "Singer", 250, true, true)
        assertTrue(VideoMatcher.rank(listOf(video), "Song", "Singer", 250).isEmpty())
        assertTrue(VideoMatcher.rank(listOf(video), "Song (Male Version)", "Singer", 250).isEmpty())
        assertEquals(listOf(video), VideoMatcher.rank(listOf(video), "Song (Female Version)", "Singer", 250))
        val reprise = video.copy(title = "Song (Reprise) Official Video")
        assertTrue(VideoMatcher.rank(listOf(reprise), "Song", "Singer", 250).isEmpty())
        assertTrue(VideoMatcher.rank(listOf(video.copy(title = "Song Official Video | BGMI Gameplay")), "Song", "Singer", 250).isEmpty())
    }

    @Test fun descriptiveSubtitleDoesNotHideThePublisherVideoOrChangeTheRecordingIdentity() {
        val title = "Idhazhin Oram (The Innocence of Love)"
        assertEquals(listOf(title, "Idhazhin Oram"), VideoMatcher.searchTitleVariants(title))
        assertEquals(title, MusicVideoQuery.from(title, "3").title)
        val video = VideoCandidate("lZORMUufA_Y", "3 - Idhazhin Oram Video | Dhanush, Shruti | Anirudh", "SonyMusicSouthVEVO", 196, false, true)
        assertTrue(VideoMatcher.hasPublisherEvidence(video, title, "Anirudh Ravichander", "3"))
        assertFalse(VideoMatcher.hasPublisherEvidence(video.copy(isVerifiedChannel = false, channelTitle = "Fan Music"), title, "Anirudh Ravichander", "3"))
        for (edition in listOf("The Live Acoustic Session", "The Tamil Film Version", "The 2024 New Recording")) {
            val name = "Song ($edition)"
            assertEquals(listOf(name), VideoMatcher.searchTitleVariants(name))
        }
    }

    @Test fun aSingersTagInCapitalsDoesNotHideTheFilmVideo() {
        // The catalogue names a singer's recording "Song(KJY)"; the film's video names the song alone.
        val title = "Malai Kaatru(ABK)"
        assertEquals(listOf(title, "Malai Kaatru"), VideoMatcher.searchTitleVariants(title))
        val video = VideoCandidate("vid00000001", "Malai Kaatru Veesum | Video Song | Example Film", "Example Films", 300, false, true)
        assertTrue(VideoMatcher.namesSong(video, title))
        // Edition and language tags in capitals stay: they name another recording.
        for (tag in listOf("LIVE", "TAMIL", "REMIX", "2024")) assertEquals(listOf("Song ($tag)"), VideoMatcher.searchTitleVariants("Song ($tag)"))
    }

    @Test fun shortNumericMovieNamesMatchOnlyAnEntireToken() {
        assertTrue(VideoMatcher.hasFilmContext("3 - Song Video", "3"))
        assertFalse(VideoMatcher.hasFilmContext("Song 2023 Video", "3"))
        assertFalse(VideoMatcher.hasFilmContext("Song 3D Video", "3"))
        assertFalse(VideoMatcher.hasFilmContext("Song 13 Video", "3"))
        assertFalse(VideoMatcher.hasFilmContext("A Different Film", "A"))
    }
    @Test fun filmCreditSurvivesCatalogueCleanupAndOverridesACompilationAlbum() {
        val query = MusicVideoQuery.from("Nilaave Vaa (From \"Mouna Ragam\")", "Presenting S. P. Balasubrahmanyam (Tamil)")
        assertEquals("Nilaave Vaa", query.title)
        assertEquals("Mouna Ragam", query.album)
        assertEquals(query, MusicVideoQuery.from("Nilaave Vaa (From &quot;Mouna Ragam&quot;)", null))
        assertEquals("Ullasa Paravaigal", MusicVideoQuery.from(
            "Germaniyin Senthen Malare | Ullasa Paravaigal Movie Songs| Kamal Haasan | Rati", null).album)
        assertEquals("From The Start", MusicVideoQuery.from("From The Start (Official Video)", null).title)
    }

    @Test fun aReusedSoundtrackAndAnArtworkUploadDoNotEstablishAnOriginalVideo() {
        val title = "Andhi Mazhai Pozhikaruthu"
        val artists = "S.p. Balasubrahmanyam, S. Janaki"
        assertFalse(VideoMatcher.hasPublisherEvidence(VideoCandidate("jMZTiRcq0AI", "$title - Raaja Paarvai", "Ilaiyaraaja Innisai", 277), title, artists, "Raaja Paarvai"))
        assertFalse(VideoMatcher.hasPublisherEvidence(VideoCandidate("66yaoWv6Cuw", "$title | Raaja Paarvai", "S.Janaki Hits", 282), title, artists, "Raaja Paarvai"))
        // INRECO is a publisher, but the animated artwork must also pass visual-content checks.
        assertTrue(VideoMatcher.hasPublisherEvidence(VideoCandidate("rPp9eSV4H0M", "Germaniyin Senthen Malare | Ullasa Paravaigal Movie Songs", "INRECO Tamil Songs", 339, false, true),
            "Germaniyin Senthen Malare", artists, "Ullasa Paravaigal"))
        assertFalse(VideoMatcher.hasPublisherEvidence(VideoCandidate("GiUoiyF2Rms", "Germaniyin Senthen Malare | 4K Video Song 5.1", "Leo Music Tamil", 309),
            "Germaniyin Senthen Malare", artists, "Ullasa Paravaigal"))
    }

    @Test fun anOldAutomaticSelectionMustBeSearchedAgainUnderTheStricterPolicy() {
        val folder = Files.createTempDirectory("canvas-selection").toFile()
        try {
            folder.resolve("song_old.json").writeText(SyncStore.encode("song", "old", SyncOffset(0, 0.9)).dropLast(1) + ",\"selectionPolicy\":2}")
            val store = SyncStore(folder)
            assertNull(store.verifiedVideoFor("song"))
            store.put("song", "new", SyncOffset(0, 0.9), verifiedSelection = true)
            assertEquals("new", SyncStore(folder).verifiedVideoFor("song"))
        } finally { folder.deleteRecursively() }
    }

    @Test fun aFullFilmDoesNotBecomeASongVideoThroughItsAlbumCredit() {
        val fullMovie = VideoCandidate("CAuf_SKP5bs", "Ullasa Paravaigal Full Movie HD", "PA Art Productions", 6900, false, true)
        assertTrue(VideoMatcher.rank(listOf(fullMovie), "Germaniyin Senthen Malare", "S. P. Balasubrahmanyam", 338, album = "Ullasa Paravaigal").isEmpty())
    }
}
