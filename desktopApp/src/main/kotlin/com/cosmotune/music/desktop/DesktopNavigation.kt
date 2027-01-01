package com.cosmotune.music.desktop

import androidx.compose.runtime.mutableStateOf
import com.cosmotune.design.AppMode
import com.cosmotune.music.data.model.HomeShelf
import com.cosmotune.music.data.model.MoodGenre
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal enum class DesktopDestination(val id: String, val label: String) {
    LISTEN_NOW("listen-now", "Home"),
    EXPLORE("explore", "Explore"),
    LIBRARY("library", "Library"),
    SEARCH("search", "Search"),
    HISTORY("history", "History"),
    DOWNLOADS("downloads", "Downloads"),
    LOCAL_MUSIC("local-music", "Local Music"),
    SETTINGS("settings", "Settings"),
    RELEASES("releases", "Releases"),
}

internal data class DesktopArtistTarget(val browseId: String, val name: String)

/** Music owns the global bar. Podio replaces it with its station or episode controls while visible. */
internal enum class DesktopPlayerTarget {
    MUSIC, STATION, EPISODE;

    fun usesMusicBar(mode: AppMode, pageCovered: Boolean): Boolean =
        this == MUSIC || mode != AppMode.PODIO || pageCovered

    companion object {
        fun of(id: String?): DesktopPlayerTarget = when {
            id?.startsWith("podio:radio:") == true -> STATION
            id?.startsWith("podio:episode:") == true -> EPISODE
            else -> MUSIC
        }
    }
}

/** A place in Music's history. Paging more tracks into a collection does not change its identity. */
internal data class DesktopNavEntry(
    val destination: DesktopDestination,
    val artist: DesktopArtistTarget?,
    val collection: DesktopCollection?,
    val mood: MoodGenre?,
    val showAll: HomeShelf?,
    val makingRadio: Boolean,
    val replay: Boolean,
    val settings: DesktopSettingsPage?,
) {
    val key: List<Any?>
        get() = listOf(destination, artist?.browseId, collection?.browseId, mood?.browseId, mood?.params, showAll?.title, makingRadio, replay, settings)
}

/** The selected tab outlives a visit to one of its results. A new search must reveal the tab even on Search itself. */
internal class DesktopNavigation(private val overlays: DesktopOverlays) {
    val destination = mutableStateOf(DesktopDestination.LISTEN_NOW)
    val artist = mutableStateOf<DesktopArtistTarget?>(null)
    val collection = mutableStateOf<DesktopCollection?>(null)
    val mood = mutableStateOf<MoodGenre?>(null)
    val showAll = mutableStateOf<HomeShelf?>(null)
    val makingRadio = mutableStateOf(false)
    val searchFocus = mutableStateOf(false)
    val pendingLink = DesktopLatestRequest()

    val atRoot: Boolean
        get() = !overlays.roomView && !overlays.nowPlaying && overlays.settingsPage == null && !overlays.replay &&
            artist.value == null && collection.value == null && mood.value == null && showAll.value == null && !makingRadio.value

    fun snapshot() = DesktopNavEntry(
        destination.value, artist.value, collection.value, mood.value, showAll.value, makingRadio.value,
        overlays.replay, overlays.settingsPage,
    )

    fun restore(entry: DesktopNavEntry) {
        destination.value = entry.destination
        artist.value = entry.artist
        collection.value = entry.collection
        mood.value = entry.mood
        showAll.value = entry.showAll
        makingRadio.value = entry.makingRadio
        overlays.replay = entry.replay
        overlays.settingsPage = entry.settings
    }

    fun revealPage() {
        pendingLink.cancel()
        searchFocus.value = false
        overlays.roomView = false
        overlays.nowPlaying = false
        overlays.settingsPage = null
    }

    fun showRoot(next: DesktopDestination, focusSearch: Boolean = false) {
        revealPage()
        overlays.replay = false
        artist.value = null
        collection.value = null
        mood.value = null
        showAll.value = null
        makingRadio.value = false
        destination.value = next
        searchFocus.value = next == DesktopDestination.SEARCH && focusSearch
    }
}

/** UI-thread owner. Even a provider that catches cancellation cannot publish an older answer. */
internal class DesktopLatestRequest {
    private var job: Job? = null

    fun cancel() {
        job?.cancel()
        job = null
    }

    fun <T> start(scope: CoroutineScope, load: suspend () -> T, publish: (T) -> Unit) {
        cancel()
        job = scope.launch {
            val value = load()
            if (isActive) publish(value)
        }
    }
}
