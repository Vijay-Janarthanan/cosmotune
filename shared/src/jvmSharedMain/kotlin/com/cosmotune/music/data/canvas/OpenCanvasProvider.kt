package com.cosmotune.music.data.canvas

import com.cosmotune.music.data.DebugLog
import com.opencanvas.core.OpenCanvas
import com.opencanvas.core.OpenCanvasConfig
import com.opencanvas.core.models.OpenCanvasMode
import com.opencanvas.core.models.OpenCanvasResolution
import com.cosmotune.canvas.resolvedCanvas
import com.cosmotune.canvas.ManualCanvasPreview
import com.opencanvas.core.models.OpenCanvasTrack
import com.opencanvas.core.models.SyncStage
import com.opencanvas.core.stream.MusicVideoQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Dynamic OpenCanvas provider for Cosmotune.
 *
 * Finds the artist's official music video for a track when no label-published motion artwork
 * exists, and returns it as a [CanvasArtwork] that *follows the song*: it carries the map from the
 * song's timeline to the video's, so the player can keep the picture at the song's position, jump
 * when the user seeks or skips, and never loop.
 *
 * Everything happens inside the app: the library reads the headers of the song's and the video's
 * files (a few hundred kilobytes) and aligns them on the device, so no server and no helper is
 * involved. Automatic matches require a measured map. An explicitly chosen video may follow
 * the song clock with approximate timing if its exact alignment is unavailable.
 *
 * Attribution: Powered by OpenCanvas (Created by Vijay).
 */
object OpenCanvasProvider {
    enum class Lookup(val message: String) {
        SEARCHING("Looking for an eligible music video and checking its timing."),
        NO_PLAYABLE_VIDEO("Couldn’t get a playable music video and the audio needed to check its timing."),
        SELECTED_UNAVAILABLE("Your choice is saved. Its video stream is unavailable here. Retry or play it in Video mode."),
        VERIFICATION_REQUIRED("Your choice is saved. YouTube requested playback verification. Check your YouTube sign-in and try again."),
        PLAYBACK_FAILED("Your choice is saved. The video could not be opened. Retry or choose another video."),
        SELECTED_UNSYNCED("Your selected video follows the song clock. Exact timing is unavailable."),
        ALIGNMENT_UNCONFIRMED("Video timing couldn’t be verified. Choose a video to play it using the song clock."),
        MATCHED("A music video was aligned to this recording.");

        val selectionFailed: Boolean get() =
            this == SELECTED_UNAVAILABLE || this == VERIFICATION_REQUIRED || this == PLAYBACK_FAILED
    }

    private val lookups = MutableStateFlow<Map<String, Lookup>>(emptyMap())
    val status = lookups.asStateFlow()
    fun lookupKey(title: String, artist: String) = CanvasVideoPicks.key(title, artist)
    private fun report(title: String, artist: String, lookup: Lookup) {
        val key = lookupKey(title, artist) ?: return
        lookups.update { old -> ((old - key).toList() + (key to lookup)).takeLast(48).toMap() }
    }

    private const val TAG = "OpenCanvas"
    private val preview = ManualCanvasPreview()
    private val songCopy = SongAudioCopy { query ->
        com.cosmotune.music.data.YtMusicRepository.search(query, com.cosmotune.music.data.model.SearchFilter.SONGS).getOrThrow()
            .mapNotNull { (it as? com.cosmotune.music.data.model.SearchResult.Track)?.song }
    }
    @Volatile private var backend: CanvasStreamBackend? = null
    @Volatile private var maps: File? = null
    // Remember which in-memory engine response failed without retaining the media address.
    @Volatile private var failedAddress: Pair<String, Int>? = null
    fun unconfirmedChoice(trackId: String) = preview.choice(trackId)

    /** A compatible address can still fail when a player first opens it or seeks. */
    fun playbackFailed(canvas: CanvasArtwork) {
        val selected = canvas.selection?.takeIf { it.current } ?: return
        failedAddress = selected.id to canvas.url.hashCode()
        report(selected.title, selected.artist, failure(selected))
    }

    private fun failure(selected: SelectedCanvasVideo, noStream: Boolean = false): Lookup = when {
        selected.verificationRequired || (noStream && !selected.hasSession && backend?.verificationRequired == true) ->
            Lookup.VERIFICATION_REQUIRED
        noStream -> Lookup.SELECTED_UNAVAILABLE
        else -> Lookup.PLAYBACK_FAILED
    }

    internal fun retry(videoId: String) {
        backend?.forget(videoId)
    }

    /**
     * Upper bound for the whole lookup: the searches' own budget (about 15 s on a slow line), the measuring of the
     * candidates and the stream. A lookup cut short here is abandoned with its search, so it must not be shorter.
     */
    private const val LOOKUP_TIMEOUT_MS = 30_000L

    @Volatile
    private var configured = false

    /**
     * Prepares the engine. [cacheDirectory] is where measured maps are kept so a song starts instantly
     * the next time; null keeps them in memory. Called once at startup; a lookup that comes before it
     * configures the engine with its defaults. Video mode can supply missing stream formats.
     */
    fun configure(cacheDirectory: File?) {
        preview.offer("", null)
        maps = cacheDirectory
        lookups.value = emptyMap()
        failedAddress = null
        OpenCanvas.configure(OpenCanvasConfig(
            cacheDirectory = cacheDirectory, streamBackend = CanvasStreamBackend().also { backend = it }, log = { DebugLog.d(TAG, it) },
        ))
        CanvasVideoPicks.keepIn(cacheDirectory)
        configured = true
    }

    /**
     * Starts the lookup for a track that has just begun, before anything asks for its canvas, so the
     * player screen (which may open seconds later, or never) finds the work done or well under way.
     * Takes the same arguments as [search] and returns at once.
     */
    fun prefetch(
        title: String,
        artist: String,
        trackVideoId: String?,
        resolutionLabel: String = "480p",
        durationSec: Long = 0L,
        album: String? = null,
    ) {
        if (trackVideoId.isNullOrBlank()) return
        if (!configured) configure(null)
        val picked = CanvasVideoPicks.pick(title, artist)
        if (picked == CanvasVideoPicks.NO_VIDEO) return
        if (picked != null && preview.choice(trackVideoId)?.videoId == picked) return
        // A catalogue song whose YouTube copy is not known yet is left to [search], which looks for it first.
        val songId = songCopy.known(trackVideoId) ?: return
        OpenCanvas.prefetch(
            title = title,
            artist = artist,
            durationSec = durationSec,
            mode = OpenCanvasMode.FULL_SYNCED_VIDEO,
            resolution = OpenCanvasResolution.fromLabel(resolutionLabel),
            trackVideoId = songId,
            videoId = picked,
            album = album,
        )
    }

    /**
     * Searches for a synced music video for [title] and [artist].
     *
     * [trackVideoId] is the id of the song being played: the map is measured between its audio on YouTube (for a catalogue's song,
     * its copy there: [SongAudioCopy]) and the video's, so without it nothing can be aligned and the answer is null.
     * [durationSec] (0 when unknown) helps tell the music video from clips and live takes.
     * [background] marks a lookup for a song that is not playing yet (the next in the queue): it waits while the
     * playing song is searching, and is promoted when the same song is asked for without it.
     */
    suspend fun search(
        title: String,
        artist: String,
        album: String?,
        trackVideoId: String?,
        resolutionLabel: String = "480p",
        durationSec: Long = 0L,
        background: Boolean = false,
    ): CanvasArtwork? = withContext(Dispatchers.IO) {
        if (trackVideoId.isNullOrBlank()) return@withContext null
        if (!configured) configure(null)
        // A video picked by hand for this song is the one measured (the library then searches for nothing); "No video" is none.
        val picked = CanvasVideoPicks.pick(title, artist)
        if (picked == CanvasVideoPicks.NO_VIDEO) return@withContext null
        val query = MusicVideoQuery.from(title, album)
        val resolution = OpenCanvasResolution.fromLabel(resolutionLabel)
        val began = System.currentTimeMillis()
        if (!background) report(title, artist, Lookup.SEARCHING)
        val songId = songCopy.idFor(trackVideoId, title, artist, album, durationSec) ?: trackVideoId
        var candidate: OpenCanvasTrack? = null
        val approvedPreview = if (picked != null && !background) preview.take(trackVideoId, picked, resolution) else null

        val selected = SelectedCanvasVideo.forLookup(title, artist, picked, background)
        val original = approvedPreview ?: try {
            OpenCanvas.resolveFlow(
                title = query.title,
                artist = artist,
                durationSec = durationSec,
                mode = OpenCanvasMode.FULL_SYNCED_VIDEO,
                resolution = resolution,
                trackVideoId = songId,
                videoId = picked,
                album = query.album,
                background = background,
            ).resolvedCanvas(LOOKUP_TIMEOUT_MS, picked) { candidate = it }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            DebugLog.d(TAG, "Video lookup failed (${error.javaClass.simpleName})")
            null
        }
        // An engine session can still hold a URL the decoder rejected. Keep its timing when refreshing.
        val refreshed = if (selected != null && original != null && failedAddress == (selected.id to original.videoStreamUrl.hashCode())) {
            recoverCanvasStream(selected.id, original.videoStreamUrl)?.let {
                original.copy(videoStreamUrl = it.url, videoHeaders = it.headers)
            }
        } else original
        val track = refreshed ?: selected?.track(songId, resolution, maps)
        if (CanvasVideoPicks.pick(title, artist) != picked) return@withContext null
        if (!background && picked == null && CanvasVideoPicks.pick(title, artist) == null) {
            preview.offer(trackVideoId, candidate.takeIf { track == null })
        }
        if (!background && CanvasVideoPicks.pick(title, artist) == picked) report(title, artist, when {
            track?.syncStage == SyncStage.MEASURED -> Lookup.MATCHED
            track != null -> Lookup.SELECTED_UNSYNCED
            selected != null -> failure(selected, noStream = true)
            picked != null -> Lookup.SELECTED_UNAVAILABLE
            candidate != null -> Lookup.ALIGNMENT_UNCONFIRMED
            else -> Lookup.NO_PLAYABLE_VIDEO
        })
        if (track == null) return@withContext null

        DebugLog.d(TAG, "search for '$title' done in ${System.currentTimeMillis() - began} ms")

        CanvasArtwork(
            url = track.videoStreamUrl,
            title = query.title,
            artist = artist,
            album = album,
            source = CanvasSource.OTHER,
            syncMap = ForwardOnlySyncMap.of(track.syncMap()),
            videoDurationMs = track.videoDurationMs,
            headers = track.videoHeaders,
            videoId = track.videoId,
            trajectory = track.trajectory,
            selection = selected,
        )
    }

    // Keep only public search metadata here. Stream addresses and headers have their own, shorter lifetimes.
    private data class ChoiceQuery(val title: String, val artist: String, val album: String?, val durationSec: Long)
    private val lastChoices = LinkedHashMap<ChoiceQuery, Pair<Long, List<VideoChoice>>>()

    fun cachedChoices(title: String, artist: String, album: String?, durationSec: Long): List<VideoChoice>? =
        synchronized(lastChoices) {
            lastChoices[ChoiceQuery(title, artist, album, durationSec)]
                ?.takeIf { System.nanoTime() - it.first < 300_000_000_000L }?.second
        }

    /**
     * The music videos found for a song, best first, for "Choose the video": the search the automatic lookup makes, without
     * measuring any of them. Empty when nothing is found or the search gets no answer.
     */
    suspend fun videoChoices(title: String, artist: String, album: String?, durationSec: Long = 0L): List<VideoChoice> = withContext(Dispatchers.IO) {
        if (!configured) configure(null)
        cachedChoices(title, artist, album, durationSec)?.let { return@withContext it }
        val results = try {
            OpenCanvas.videoChoices(title, artist, durationSec, album)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return@withContext emptyList()
        }.map {
            VideoChoice(it.videoId, it.title, it.channelTitle, it.durationSec)
        }.distinctBy { it.videoId }
        if (results.isNotEmpty()) synchronized(lastChoices) {
            val key = ChoiceQuery(title, artist, album, durationSec)
            lastChoices.remove(key)
            lastChoices[key] = System.nanoTime() to results
            while (lastChoices.size > 24) lastChoices.remove(lastChoices.keys.first())
        }
        results
    }
}

/** One video found for a song: its id, title, channel and length (0 when the search did not say). */
data class VideoChoice(val videoId: String, val title: String, val channel: String, val durationSec: Long) {
    /** The video's small 16:9 still. */
    val thumbnailUrl: String get() = "https://i.ytimg.com/vi/$videoId/mqdefault.jpg"
}

/**
 * The videos picked by hand for songs ("Choose the video" on Now Playing), kept for each song (by its name and artists, so
 * another copy or stream of the same song keeps the pick): a video id, or [NO_VIDEO] for the song with its cover. A song
 * without a pick is looked up as usual. Kept in a small file beside OpenCanvas's maps, or only in memory without a folder.
 * [revision] moves on every change, so a player showing the song looks it up again.
 */
object CanvasVideoPicks {
    /** The pick that means "play the song with its cover". */
    const val NO_VIDEO = "-"

    private val lock = Any()
    private val picks = java.util.Properties()
    private val descriptions = LinkedHashMap<String, VideoChoice>()
    @Volatile private var file: File? = null
    private val revisionFlow = kotlinx.coroutines.flow.MutableStateFlow(0)
    val revision: kotlinx.coroutines.flow.StateFlow<Int> = revisionFlow

    /** Reads the picks kept in [directory] (once, at configure), and keeps new ones there. */
    fun keepIn(directory: File?) {
        val kept = directory?.let { File(it, FILE_NAME) }
        synchronized(lock) {
            if (file != kept) {
                picks.clear()
                descriptions.clear()
            }
            file = kept
            if (kept != null && kept.isFile) runCatching { kept.inputStream().use { picks.load(it) } }
        }
    }

    /** The pick for the song, or null when it is looked up as usual. */
    fun pick(title: String, artist: String): String? {
        val key = key(title, artist) ?: return null
        return synchronized(lock) { picks.getProperty(key) }
    }

    fun retryLookup(title: String, artist: String) {
        pick(title, artist)?.takeUnless { it == NO_VIDEO }?.let(OpenCanvasProvider::retry)
        revisionFlow.update { it + 1 }
    }

    /** Keeps [videoId] (a video id, [NO_VIDEO], or null for "look it up as usual") as the song's pick. */
    fun set(title: String, artist: String, videoId: String?, choice: VideoChoice? = null) {
        val key = key(title, artist) ?: return
        synchronized(lock) {
            if (videoId == null) picks.remove(key) else picks.setProperty(key, videoId)
            if (choice != null && choice.videoId == videoId) {
                descriptions[choice.videoId] = choice
                while (descriptions.size > 48) descriptions.remove(descriptions.keys.first())
            }
            file?.let { target ->
                runCatching {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { picks.store(it, "Videos picked by hand, per song") }
                }.onFailure { DebugLog.d("OpenCanvas", "could not keep the video pick: ${it.message}") }
            }
        }
        retryLookup(title, artist)
    }

    /** The saved choice takes precedence over a frame left from the previous selection and over fresh search order. */
    fun rows(picked: String?, current: String?, results: List<VideoChoice>?): List<VideoChoice> {
        val rows = results.orEmpty().distinctBy { it.videoId }
        val id = (picked ?: current)?.takeUnless { it == NO_VIDEO } ?: return rows
        val first = rows.find { it.videoId == id } ?: synchronized(lock) { descriptions[id] }
            ?: VideoChoice(id, if (picked == null) "The video playing now" else "Your selected video", "", 0L)
        return listOf(first) + rows.filterNot { it.videoId == id }
    }

    /** The song's name and artists, cleaned as the lookup cleans them; its length is left out (services round it differently). */
    internal fun key(title: String, artist: String): String? =
        com.opencanvas.core.stream.SongIdentity.of(MusicVideoQuery.from(title, null).title, artist, 0L)?.key

    private const val FILE_NAME = "video-picks.properties"
}
