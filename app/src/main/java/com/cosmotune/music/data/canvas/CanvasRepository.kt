package com.cosmotune.music.data.canvas

import com.cosmotune.prefetchAllowed
import com.cosmotune.music.data.DebugLog as Log
import com.cosmotune.music.data.model.Song
import com.cosmotune.music.data.settings.AppSettings
import com.cosmotune.music.data.model.durationMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Finds the looping video that belongs behind a track's or a release's cover
 * art — Spotify's Canvas, Apple's motion artwork.
 *
 * Four sources, asked in turn until one answers. They cover genuinely
 * different ground rather than being four routes to the same catalogue:
 * Apple has the most, Tidal has square covers on a lot of what Apple misses,
 * the community index is the only one that reaches back catalogue, and
 * Spotify has the original Canvas but needs the listener's own session
 * cookie to reach (see [SpotifyCanvas]) and is a free no-op without one.
 * Spotify goes last by default even once it's set up: it's the heaviest of the
 * four to reach (an offscreen WebView, not just a request) and the other three
 * between them already cover most of what it would have answered. The Spotify
 * integration setting can deliberately put it first when its original Canvas
 * is more important to the listener than that lookup cost.
 *
 * Every one of them is a public endpoint belonging to someone else, reached
 * without an account, and all of them will confidently answer a search with
 * the wrong record. So the shape of this is: ask, then re-check the answer
 * against what was asked for ([CanvasArtwork.matches]), and treat any failure
 * — network, parse, mismatch — as simply no canvas. The still art is always
 * underneath, so nothing here can break the player or the album page.
 *
 * Results are cached, misses included: nothing having a canvas is the common
 * case, and without negative caching every revisit would pay for three
 * lookups again to learn the same thing.
 */
object CanvasRepository {

    private const val TAG = "CanvasRepository"
    private const val CACHE_SIZE = 64
    private const val ENTRY_TTL_MS = 3 * 60 * 60 * 1000L

    /**
     * How long a miss is believed when the music-video lookup took part in it. That lookup gives up
     * quietly on a slow or dropped connection (a few seconds on a weak cellular signal is enough), and
     * a failure looks exactly like "this song has no video", so remembering it for hours would hide a
     * video that is there until the app restarts. A minute keeps a revisit from paying again at once.
     */
    private const val MISS_RETRY_MS = 60_000L


    /**
     * A settled answer for one track or release.
     *
     * [withAlbum] records whether the album name was known when this was
     * worked out. It is the one thing that can turn a miss into a hit later:
     * the album is what makes the catalogue searches land, and on the player
     * it resolves a beat after the track starts. A miss reached without it, or an artwork result
     * for a different release, can be retried once the album arrives.
     */
    private class Entry(
        val artwork: CanvasArtwork?,
        val withAlbum: Boolean,
        val at: Long = System.currentTimeMillis(),
        private val lifetimeMs: Long = ENTRY_TTL_MS,
        /** Worked out for the queue's next song (a prefetch), whose music-video search yields to the playing song's. */
        val background: Boolean = false,
    ) {
        /** A stream URL is minted for a few hours; an older answer is looked up again rather than served dead. */
        val fresh: Boolean get() = System.currentTimeMillis() - at < lifetimeMs &&
            artwork?.url?.let { !com.opencanvas.core.stream.isMediaStreamExpired(it) } != false
    }

    private val cache = object : LinkedHashMap<String, Entry>(CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) =
            size > CACHE_SIZE
    }

    /** Counts the times [forgetAll] ran; read and written under `synchronized(cache)`. */
    private var generation = 0

    // Skipping through a queue fires a lookup per track. Serialising them
    // keeps three providers' worth of requests off the wire at once, and means
    // a track that was already resolved by the time its turn comes up is
    // answered from the cache instead of fetched again.
    private val lock = Mutex()

    /**
     * The canvas for [song], or null when there isn't one. Never throws.
     *
     * A local file with no catalogue identity (no [Song.videoId]) is answered
     * as a miss without a request — there is nothing to search on.  Downloaded
     * tracks carry a videoId and full metadata, so they get the same canvas
     * lookup as streaming ones; network guards live in the caller
     * ([NowPlayingScreen], which checks [AppSettings.canvasOverCellular]).
     */
    suspend fun canvasFor(song: Song, provisional: ((CanvasArtwork) -> Unit)? = null, background: Boolean = false): CanvasArtwork? {
        if (song.videoId.startsWith("podio:")) return null
        // Only skip when there is no catalogue identity to search on.
        if (song.videoId.isBlank() && (song.localUri != null || song.localPath != null)) return null

        val title = song.title.cleaned()
        val artist = song.artist.cleaned()
        if (title.isBlank() || artist.isBlank()) return null

        // Keyed on the track alone. The album is deliberately not part of
        // this: it arrives after the player opens, and keying on it made the
        // late arrival look like a different question and run the whole chain
        // a second time. [reusable] decides when the earlier answer still
        // stands instead.
        val album = song.albumName
        val withAlbum = !album.isNullOrBlank()
        val acceptCached: (CanvasArtwork) -> Boolean = { it.matches("", "", album) }
        val spotifyFirst = AppSettings.prioritizeSpotifyCanvas.value

        val openCanvasActive = AppSettings.openCanvasEnabled.value
        val openCanvasRes = AppSettings.openCanvasRequestLabel()
        val picked = CanvasVideoPicks.pick(song.title, song.artist).takeIf { openCanvasActive }
        if (picked == CanvasVideoPicks.NO_VIDEO) return null
        val key = cacheKey(com.cosmotune.canvas.canvasSongKey(song.videoId, openCanvasActive, openCanvasRes, picked), spotifyFirst)

        val seconds = song.durationMillis() / 1_000L

        // An answer that already stands needs neither the lock nor any lookup.
        // A miss from the early look (the song was next in the queue) is not the answer once the song plays: it is asked again,
        // once; the playing song's own miss then stands for MISS_RETRY_MS.
        settled(key, withAlbum, acceptCached, background)?.let { entry ->
            if (entry.artwork == null && !background) Log.d(TAG, "no video for '$title' (looked up ${(System.currentTimeMillis() - entry.at) / 1000} s ago)")
            return entry.artwork
        }

        return coroutineScope {
            // The music video is looked up from the moment the question is asked, not when the label
            // sources get their turn: it is the last resort, so its answer should already be there when
            // they come up empty, and a lookup queued behind another one must not hold it back.
            // [background] is the queue's next song: its search waits while the playing song's runs.
            val musicVideo = if (openCanvasActive) async(Dispatchers.IO) {
                OpenCanvasProvider.search(song.title, song.artist, album, trackVideoId = song.videoId, resolutionLabel = openCanvasRes,
                    durationSec = seconds, background = background)
            } else null
            // A music video that lines up with the song beats a label's short loop, so it is asked first; the label
            // sources are only the fallback for songs without one. It is awaited before taking the lock, not under it:
            // a queued song's search that is waiting for the playing song's must not hold the playing song's lookup back.
            val video = musicVideo?.let { pending ->
                runCatching { pending.await() }
                    .onFailure { Log.d(TAG, "music video lookup failed: ${it.message}") }
                    .getOrNull()
                    ?.takeIf { if (picked != null) it.videoId == picked else it.matches(title, artist, album) }
            }

            // A manual result belongs to the active selection and session, outside the long-lived artwork cache.
            if (picked != null) return@coroutineScope video
            val answer = resolve(key, withAlbum, missLifetimeMs = if (openCanvasActive) MISS_RETRY_MS else ENTRY_TTL_MS, acceptCached = acceptCached,
                background = background) {
                Log.d(TAG, "lookup start '$title' (album=${album != null})")
                video ?: if (spotifyFirst) {
                    firstHit(
                        { SpotifyCanvas.search(title, artist, album) },
                        { AppleMusicCanvas.search(title, artist, album) },
                        { TidalCanvas.search(title, artist, album) },
                        { CommunityCanvas.search(title, artist, album) },
                    ) { it.matches(title, artist, album) }
                } else {
                    firstHit(
                        { AppleMusicCanvas.search(title, artist, album) },
                        { TidalCanvas.search(title, artist, album) },
                        { CommunityCanvas.search(title, artist, album) },
                        { SpotifyCanvas.search(title, artist, album) },
                    ) { it.matches(title, artist, album) }
                }
            }
            musicVideo?.cancel()
            answer
        }
    }

    /** The entry for [key] if it is fresh and still answers the question as asked now. */
    private fun settled(key: String, withAlbum: Boolean, acceptCached: (CanvasArtwork) -> Boolean, background: Boolean = false): Entry? =
        synchronized(cache) { cache[key]?.takeIf { it.fresh && it.reusable(withAlbum, acceptCached, background) } }

    /**
     * Gets the music-video lookup going the moment [song] starts playing, rather than when its player
     * screen opens and the label sources have had their say: the video, its alignment and the sharper
     * stream are then usually ready by the time anyone looks. The lookup that follows asks the same
     * question and picks up the work in flight.
     *
     * Honours the player's two switches, and is stricter than the player on a metered connection: it
     * never runs there, even when "play over cellular" is on. This is called on every track change, screen
     * off included, and each call reads a search page and up to seven file headers; on mobile data that is
     * paid for songs nobody looks at. A song that is allowed over cellular is looked up when the player is
     * on screen instead (see [canvasFor]).
     */
    fun prefetch(song: Song) {
        if (song.videoId.startsWith("podio:")) return
        val title = song.title.cleaned()
        val artist = song.artist.cleaned()
        if (!prefetchAllowed(
                animatedCanvas = AppSettings.animatedCanvas.value,
                openCanvasEnabled = AppSettings.openCanvasEnabled.value,
                metered = AppSettings.meteredConnection.value == true,
                hasIds = song.videoId.isNotBlank() && title.isNotBlank() && artist.isNotBlank(),
            )
        ) return
        OpenCanvasProvider.prefetch(
            title = song.title,
            artist = song.artist,
            trackVideoId = song.videoId,
            resolutionLabel = AppSettings.openCanvasRequestLabel(),
            durationSec = song.durationMillis() / 1_000L,
            album = song.albumName,
        )
    }

    /**
     * A canvas already worked out for [song], without going near the network.
     *
     * Lets a caller paint what it knows before it starts waiting on anything —
     * reopening the player on a track resolved a minute ago should not go
     * through the settling delay again to arrive back at the same clip.
     */
    fun cached(song: Song): CanvasArtwork? {
        val key = cacheKey(
            base = com.cosmotune.canvas.canvasSongKey(song.videoId,
                AppSettings.openCanvasEnabled.value, AppSettings.openCanvasRequestLabel(), CanvasVideoPicks.pick(song.title, song.artist)),
            spotifyFirst = AppSettings.prioritizeSpotifyCanvas.value,
        )
        return synchronized(cache) { cache[key]?.takeIf { it.fresh }?.artwork?.takeIf { it.matches("", "", song.albumName) } }
    }

    /**
     * The canvas for a release, for the album page's header artwork.
     *
     * A separate lookup rather than the first track's: the services hang
     * motion artwork off the album, so asking for it directly is both fewer
     * requests and a better match than picking a song and hoping it sits on
     * the right edition.
     */
    suspend fun canvasForAlbum(album: String, artist: String): CanvasArtwork? {
        val name = album.cleaned()
        val credit = artist.cleaned()
        if (name.isBlank() || credit.isBlank()) return null

        val spotifyFirst = AppSettings.prioritizeSpotifyCanvas.value
        return resolve(cacheKey("album|$name|$credit", spotifyFirst), withAlbum = true) {
            if (spotifyFirst) {
                firstHit(
                    { SpotifyCanvas.searchAlbum(name, credit) },
                    { AppleMusicCanvas.searchAlbum(name, credit) },
                    { TidalCanvas.searchAlbum(name, credit) },
                    { CommunityCanvas.searchAlbum(name, credit) },
                ) { it.matches(name, credit, name) }
            } else {
                firstHit(
                    { AppleMusicCanvas.searchAlbum(name, credit) },
                    { TidalCanvas.searchAlbum(name, credit) },
                    { CommunityCanvas.searchAlbum(name, credit) },
                    { SpotifyCanvas.searchAlbum(name, credit) },
                ) { it.matches(name, credit, name) }
            }
        }
    }

    /** Priority is part of the question, so a toggle never reuses the other order's answer. */
    private fun cacheKey(base: String, spotifyFirst: Boolean): String =
        "$base|spotifyFirst=$spotifyFirst"

    internal suspend fun resolve(
        key: String,
        withAlbum: Boolean,
        missLifetimeMs: Long = ENTRY_TTL_MS,
        acceptCached: (CanvasArtwork) -> Boolean = { true },
        background: Boolean = false,
        lookUp: suspend () -> CanvasArtwork?,
    ): CanvasArtwork? = lock.withLock {
        val began = synchronized(cache) {
            cache[key]?.let { if (it.fresh && it.reusable(withAlbum, acceptCached, background)) return@withLock it.artwork }
            generation
        }
        val found = withContext(Dispatchers.IO) { lookUp() }
        synchronized(cache) {
            // an answer worked out under settings that have changed since is not remembered
            if (generation == began) cache[key] = Entry(found, withAlbum, lifetimeMs = if (found == null) missLifetimeMs else ENTRY_TTL_MS,
                background = background)
        }
        found
    }

    /**
     * Forgets every remembered miss. Called when the connection changes (Wi-Fi to mobile data or back):
     * a lookup that came up empty on the old connection may well succeed on the new one.
     */
    fun forgetMisses() {
        synchronized(cache) { cache.values.removeAll { it.artwork == null } }
    }

    /**
     * Forgets every remembered answer, hits included, and any lookup still under way will not store
     * its answer. Called when the OpenCanvas switch or its stream resolution changes: what was found
     * (or missed) under the old setting must not be served under the new one. With the switch off, a
     * remembered music video would otherwise keep coming back for up to three hours.
     */
    fun forgetAll() {
        synchronized(cache) {
            cache.clear()
            generation++
        }
    }

    fun forgetSong(videoId: String) {
        synchronized(cache) {
            cache.keys.removeAll { it.startsWith("song|$videoId|opencanvas=") }
            generation++
        }
    }

    private fun Entry.reusable(withAlbum: Boolean, accept: (CanvasArtwork) -> Boolean, nowBackground: Boolean = false): Boolean =
        artwork?.let(accept) ?: ((this.withAlbum || !withAlbum) && (nowBackground || !background))

    /**
     * The first source that answers with something that survives [accept].
     *
     * Sources are passed unevaluated so each is only reached — and only paid
     * for — if the ones before it came up empty. One that throws is treated as
     * one that found nothing: none of these hosts are ours, and a missing
     * canvas is not worth surfacing as an error.
     */
    private suspend fun firstHit(
        vararg sources: suspend () -> CanvasArtwork?,
        accept: (CanvasArtwork) -> Boolean,
    ): CanvasArtwork? {
        for (source in sources) {
            // A lookup that has been given up on (the album arrived and asked the question again) stops
            // here instead of working through the rest of the sources while holding everyone else up.
            currentCoroutineContext().ensureActive()
            val found = try {
                source()
            } catch (failure: Throwable) {
                if (failure is CancellationException) throw failure
                Log.d(TAG, "source failed: ${failure.message}")
                null
            } ?: continue
            if (!accept(found)) {
                Log.d(TAG, "rejected '${found.title}' by '${found.artist}'")
                continue
            }
            return found
        }
        return null
    }

    /**
     * YouTube Music titles carry packaging the catalogue services never see —
     * "| Official Video", bracketed tags, "(Lyrical)". Searching with it finds
     * nothing and matching against it rejects everything, so it comes off
     * before either. Same treatment as the lyrics lookup gives it.
     */
    private fun String.cleaned(): String = replace(NOISE, " ")
        .substringBefore(" | ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .ifBlank { this }

    private val NOISE = Regex(
        """\((?:from|official|lyrical|video|audio)[^)]*\)|\[[^]]*]|""" +
            """\b(?:official (?:video|audio|music video)|lyrical|full song|4k video)\b""",
        RegexOption.IGNORE_CASE,
    )
}
