package com.cosmotune.watch

import com.cosmotune.watch.model.Episode
import com.cosmotune.watch.model.PlayTarget
import com.cosmotune.watch.model.ProviderRef
import com.cosmotune.watch.model.Season
import com.cosmotune.watch.model.TitleSummary
import com.cosmotune.watch.model.TitleType
import com.cosmotune.watch.model.WatchKey
import com.cosmotune.watch.model.WatchProgress
import com.cosmotune.watch.plugin.PluginKind
import com.cosmotune.watch.plugin.WatchPlugin
import com.cosmotune.watch.plugins.servers.JellyfinPlugin
import com.cosmotune.watch.plugins.servers.PlexPlugin
import com.cosmotune.watch.plugins.servers.ServerSession
import com.cosmotune.watch.store.UnsealedWatchFiles
import com.cosmotune.watch.store.WatchStore
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WatchSeriesPlaybackTest {
    private val series = WatchKey.tmdbSeries(42)
    private val today = "2026-12-17"
    private fun episode(s: Int, n: Int, date: String? = today) =
        Episode(WatchKey.tmdbEpisode(42, s, n), series, s, n, "Episode $n", airDate = date)

    @Test fun aPremiereBecomesPlayableAtTheSameInstantInEveryZone() = runBlocking<Unit> {
        val e = episode(1, 1, "2026-12-17T02:00:00+05:30")
        val at = assertNotNull(e.premiereMs)
        assertEquals("2026-12-17 02:00", formatPremiere(at, java.time.ZoneId.of("Asia/Kolkata")))
        assertEquals("2026-12-16 20:30", formatPremiere(at, java.time.ZoneId.of("UTC")))
        suspend fun decide(time: Long) = resolveSeriesPlayback(emptyList(), emptyList(), today, nowMs = time) { listOf(e) }
        assertTrue(assertNotNull(decide(at - 1)).upcoming)
        assertFalse(assertNotNull(decide(at)).upcoming)
        assertTrue(episode(1, 2).isReleased(today, at - 1))
        assertTrue(episode(1, 3, null).isReleased(today, at - 1))
    }

    @Test fun activeEpisodeSkippedMarksSpecialsFutureAndEndOfSeriesAreDistinctDecisions() = runBlocking<Unit> {
        val seasons = listOf(Season(series, 0, "Specials", 1), Season(series, 1, "One", 3), Season(series, 2, "Two", 1))
        val rows = listOf(episode(0, 1), episode(1, 3), episode(1, 1, null), episode(1, 2), episode(2, 1, "2026-12-18"))
        val marks = mutableListOf<WatchProgress>()
        fun mark(s: Int, n: Int, done: Boolean = true) {
            marks += WatchProgress(WatchKey.episode("imdb", "tt01234", s, n), 80_000, 2_400_000, marks.size.toLong(), watched = done)
        }
        suspend fun decide(after: WatchKey? = null, date: String = today) = resolveSeriesPlayback(seasons, marks, date, after) { s ->
            rows.filter { it.season == s }
        }
        assertEquals(1, decide()?.episode?.number)
        mark(1, 2)
        mark(1, 1, done = false)
        mark(0, 1)
        assertTrue(assertNotNull(decide()).resume)
        assertEquals(3, decide(episode(1, 1).key)?.episode?.number)
        assertNull(decide(episode(0, 1).key))
        mark(1, 3)
        assertTrue(assertNotNull(decide()).upcoming)
        assertTrue(assertNotNull(decide()).label.contains("2026-12-18"))
        assertNull(decide(episode(1, 3).key))
        assertEquals(2, decide(episode(1, 3).key, "2026-12-18")?.episode?.season)
        mark(2, 1)
        assertEquals("Watch again", decide(date = "2026-12-18")?.label)
        assertNull(decide(episode(2, 1).key, "2026-12-18"))
    }

    private fun repository(s: TestServer, root: File, vararg plugins: WatchPlugin): DefaultWatchRepository {
        val config = WatchConfig(OkHttpClient(), root, null, tmdbKey = "test", timeoutMs = 2_000,
            endpoints = Endpoints(tmdb = s.url("/3")), now = { java.time.LocalDate.parse(today).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() })
        return DefaultWatchRepository(config, WatchStore(root.resolve("watch.json"), UnsealedWatchFiles), builtIns = { _, _ -> plugins.toList() })
    }

    @Test fun shortResumeAndSourcePreferencesSurviveRestartAndRemainLocalToAViewer() = runBlocking<Unit> {
        TestServer().use { server ->
            val root = Files.createTempDirectory("watch-profile").toFile()
            val prefs = WatchSourcePreferences("Tamil", 1080, "English", listOf("two", "one"))
            val title = TitleSummary(WatchKey.tmdbFilm(31), TitleType.FILM, "Short")
            val before = repository(server, root)
            try {
                before.setSourcePreferences(prefs, before.sessionRevision.value)
                before.saveProgress(WatchProgress(title.key, 40_000L, 120_000L, before.nowMs(), title))
            } finally { before.close() }
            val after = repository(server, root)
            try {
                assertEquals(prefs, after.preferences.value.sources)
                assertEquals(title.key, after.continueWatching.value.single().summary.key)
                assertTrue(after.selectProfile(assertNotNull(after.addProfile("Another"))))
                assertTrue(after.continueWatching.value.isEmpty())
                assertEquals(WatchSourcePreferences(), after.preferences.value.sources)
            } finally { after.close() }
        }
    }

    @Test fun aSavedImdbCardAndProgressFollowTmdbEnrichmentAcrossRestart() = runBlocking<Unit> {
        TestServer().use { s ->
            s.json("/3/find/tt0010010", """{"movie_results":[{"title":"Harbour","id":42}]}""")
            s.json("/3/movie/42", """{"title":"Harbour","id":42,"release_date":"1989-01-01"}""")
            val root = Files.createTempDirectory("watch-identity").toFile()
            val card = TitleSummary(WatchKey.film("imdb", "tt0010010"), TitleType.FILM, "Harbour",
                providerRefs = listOf(ProviderRef("addon", "native-501", "feature")))
            val tmdb = WatchKey.tmdbFilm(42)
            val before = repository(s, root)
            try {
                before.setInMyList(card, true)
                before.saveProgress(WatchProgress(card.key, 120_000, 2_400_000, 1_000, card))
                val enriched = assertNotNull(before.title(card)).summary
                assertEquals(tmdb, enriched.key)
                assertTrue(before.isInMyList(enriched.key))
                assertTrue(before.isInMyList(card.key))
                assertEquals("native-501", before.targetOf(enriched).forProvider("addon").key.id)
            } finally { before.close() }
            val after = repository(s, root)
            try {
                assertTrue(after.isInMyList(card.key))
                assertEquals(tmdb, after.targetOf(card).key)
                assertEquals(120_000L, after.progress(tmdb)?.positionMs)
                assertEquals(120_000L, after.progress(card.key)?.positionMs)
                assertNull(after.progress(WatchKey.tmdbFilm(99)))
                after.setInMyList(card.copy(key = tmdb), true)
                assertEquals(1, after.myList.value.size)
                after.setInMyList(card, false)
                assertTrue(after.myList.value.isEmpty())
                after.clearProgress(card.key)
                assertNull(after.progress(tmdb))
            } finally { after.close() }
        }
    }

    @Test fun jellyfinWithoutPublicMetadataUsesServerSeasonsAndMarksOnlyTheSelectedEpisode() = runBlocking<Unit> {
        TestServer().use { s ->
            s.json("/Users/u/Items/show", """{"Id":"show","Type":"Series","Name":"Harbour"}""")
            s.json("/Shows/show/Seasons", """{"Items":[{"IndexNumber":0,"ChildCount":1},{"IndexNumber":1,"ChildCount":4}]}""")
            s.json("/Shows/show/Episodes", """{"Items":[
                {"Id":"four","ParentIndexNumber":1,"IndexNumber":4,"PremiereDate":"2026-12-18T12:00:00Z"},
                {"Id":"three","ParentIndexNumber":1,"IndexNumber":3,"PremiereDate":"2026-12-17T12:00:00Z","MediaSources":[{"Id":"v"}]},
                {"Id":"one","ParentIndexNumber":1,"IndexNumber":1},
                {"Id":"two","ParentIndexNumber":1,"IndexNumber":2}]}""")
            val plugin = JellyfinPlugin("home", "Home", s.http(), s.base, ServerSession("token", "u"))
            val repo = repository(s, Files.createTempDirectory("watch-series").toFile(), plugin)
            try {
                val page = assertNotNull(repo.title(WatchKey.series("home", "show")))
                assertEquals(listOf(1, 0), page.seasons.map { it.number })
                val episodes = repo.episodes(page.key, 1)
                assertEquals(listOf(1, 2, 3, 4), episodes.map { it.number })
                assertEquals("three", plugin.streams(repo.targetOf(page, episodes[2])).first().serverItemId)
                repo.setWatched(episodes[2].key, page.summary, true, 200)
                assertNull(repo.progress(episodes[0].key))
                assertNull(repo.progress(episodes[1].key))
                assertTrue(assertNotNull(repo.nextUp(page.key)).upcoming)
                assertNull(repo.nextEpisode(episodes[2].key))
                assertTrue(repo.calendar(today).none { it.isNew })
                val revision = repo.progressRevision.value
                repo.clearProgress(episodes[2].key)
                assertTrue(repo.progressRevision.value > revision)
                assertEquals(1, repo.nextUp(page.key)?.episode?.number)
                assertTrue(s.requests.all { it.getHeader("X-Emby-Token") == "token" })
            } finally { repo.close() }
        }
    }

    @Test fun plexImdbAliasAndNativeVideoIdSurvivePublicMetadataOutage() = runBlocking<Unit> {
        TestServer().use { s ->
            val show = """{"type":"show","title":"Harbour","ratingKey":"77","Guid":[{"id":"imdb://tt0010010"}]}"""
            s.json("/library/metadata/77?", """{"MediaContainer":{"Metadata":[$show]}}""")
            s.json("/library/metadata/77/children", """{"MediaContainer":{"Metadata":[{"index":1,"ratingKey":"170","leafCount":1}]}}""")
            s.json("/library/metadata/170/children", """{"MediaContainer":{"Metadata":[{"index":3,"ratingKey":"171","title":"Pilot"}]}}""")
            s.json("/library/metadata/171", """{"MediaContainer":{"Metadata":[{"ratingKey":"171","Media":[{"Part":[{"key":"/pilot.mp4"}]}]}]}}""")
            val plugin = PlexPlugin("home", "Home", "PLEX", PluginKind.PLEX_SERVER, s.http(), s.base, { "token" }, "client")
            val repo = repository(s, Files.createTempDirectory("watch-plex").toFile(), plugin)
            try {
                val card = assertNotNull(plugin.summaryOf(kotlinx.serialization.json.Json.parseToJsonElement(show)))
                val title = assertNotNull(repo.title(card))
                val choice = assertNotNull(repo.nextUp(card.key))
                assertFalse(choice.upcoming)
                val target = repo.targetOf(title, choice.episode) as PlayTarget.EpisodeOf
                assertEquals("171", target.providerRefs.single().videoId)
                assertEquals("171", plugin.streams(target).single().serverItemId)
                assertTrue(s.paths().none { "/allLeaves" in it })
                assertTrue(s.requests.filter { it.path?.startsWith("/library/") == true }.all { it.getHeader("X-Plex-Token") == "token" })
            } finally { repo.close() }
        }
    }
}
