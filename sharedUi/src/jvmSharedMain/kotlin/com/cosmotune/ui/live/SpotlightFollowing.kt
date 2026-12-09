package com.cosmotune.ui.live

import com.cosmotune.listening.ListeningStore
import com.cosmotune.podio.PodioCatalogue
import com.cosmotune.podio.PodioLibrary
import com.cosmotune.podio.PodcastShow
import com.cosmotune.podio.YouTubePodcasts
import com.cosmotune.podio.ui.PodioFormat
import com.cosmotune.settings.CosmoLookSettings
import com.cosmotune.design.AppMode
import com.cosmotune.ui.watch.WatchNav
import com.cosmotune.ui.watch.WatchTab
import com.cosmotune.watch.WatchRepository
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

data class SpotlightUpdate(val title: String, val detail: String, val time: Long?, val link: String? = null, val open: (() -> Unit)? = null)

/** A followed podcast show waiting for Podio's existing show page. */
object SpotlightPodcast {
    val pending = MutableStateFlow<PodcastShow?>(null)
}

suspend fun spotlightFollowing(listening: File, podcasts: File, watch: WatchRepository, settings: CosmoLookSettings?): List<SpotlightUpdate> =
    withContext(Dispatchers.IO) {
        val music = ListeningStore(listening).state.value.inbox.asSequence().filterNot { it.read }.take(6).map { release ->
            val address = release.id.takeIf { it.matches(Regex("[A-Za-z0-9_-]{8,120}")) }?.let { "https://music.youtube.com/browse/$it" }
            SpotlightUpdate(release.title, "Music · ${release.artist}", release.discoveredAt, address)
        }.toList()
        val today = LocalDate.now().toString()
        val shows = async {
            if (!watch.profileUnlocked.value) emptyList() else
                withTimeoutOrNull(6_000) { watch.calendar(today, pastDays = 7, days = 14) }.orEmpty()
                    .filter { it.date > today || it.isNew }.takeLast(12).map { entry ->
                        SpotlightUpdate(entry.episode.name, "Watch · ${entry.summary.name} · ${entry.date}", null, open = settings?.let {
                            { WatchNav.go(WatchTab.HOME); WatchNav.openTitle(entry.summary); it.setMode(AppMode.WATCH) }
                        })
                    }
        }
        val episodes = async {
            val library = PodioLibrary(podcasts).state.value
            val catalogue = PodioCatalogue(youtubePodcasts = YouTubePodcasts())
            library.shows.take(5).map { show ->
                async {
                    val feed = try { withTimeoutOrNull(5_000) { catalogue.feed(show.feed) } }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { null }
                    feed?.episodes.orEmpty().asSequence().filterNot { "podio:episode:${it.id}" in library.seenEpisodes }.take(2)
                        .map { episode ->
                            SpotlightUpdate(episode.title, "Podio · ${show.title}", PodioFormat.publishedAt(episode.published), open = settings?.let {
                                { SpotlightPodcast.pending.value = show; it.setMode(AppMode.PODIO) }
                            })
                        }.toList()
                }
            }.awaitAll().flatten()
        }
        ((music + episodes.await()).sortedByDescending { it.time ?: 0 }.take(10) + shows.await().take(6))
    }
